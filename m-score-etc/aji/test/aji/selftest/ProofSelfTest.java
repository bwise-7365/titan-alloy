package aji.selftest;

import aji.clang.Build;
import aji.lex.Lexer;
import aji.moves.FixTrials;
import aji.moves.FixTrials.Status;
import aji.moves.Proof;
import aji.shape.Corpus;
import aji.shape.SourceFile;
import aji.slop.Finding;
import aji.slop.Findings;
import aji.slop.Findings.Found;
import aji.slop.Fix;
import aji.testing.Checks;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * Checks how the proof of the patches finds the ones at fault, with a build that only looks at
 * the text: "bad" does not compile, "other" gives other machine code, "stored" gives other
 * text in it, and a changed number of lines gives other machine code as well.
 */
final class ProofSelfTest {

    private static final String HEADER = "int one();\nint two();\n";
    private static final String SOURCE =
            "int one() {\n  return 1;\n}\nint two() {\n  return 2;\n}\n";

    private ProofSelfTest() {
    }

    static void run(Checks c) throws IOException {
        sound(c);
        faulty(c);
        together(c);
        storedText(c);
        refused(c);
    }

    /** Both sources include the header; b.cpp is also a source of its own, and c.h has none. */
    private static final class TextBuild implements Build {

        private final Map<String, String> own;

        private TextBuild(Map<String, String> own) {
            this.own = own;
        }

        @Override
        public Set<String> sourcesOf(Collection<String> files) {
            Set<String> out = new TreeSet<>();
            files.forEach(f -> out.addAll(f.equals("a.h") ? List.of("a.cpp", "b.cpp")
                    : f.endsWith(".cpp") ? List.of(f) : List.of()));
            return out;
        }

        @Override
        public Map<String, Compiled> compile(Collection<String> sources,
                                             Map<String, String> texts) {
            Map<String, Compiled> out = new LinkedHashMap<>();

            for (String s : sources) {
                String all = texts.getOrDefault("a.h", own.get("a.h"))
                        + texts.getOrDefault(s, own.get(s));
                boolean pair = all.contains("left") && all.contains("right");
                String code = all.lines().count() + (all.contains("other") ? " other" : "")
                        + (all.contains("stored") ? " stored" : "");
                out.put(s, all.contains("bad") || pair ? new Compiled("", "error in " + s)
                        : new Compiled(code, ""));
            }

            return out;
        }

        @Override
        public Set<String> sameButForStoredText(Collection<String> sources,
                                                Map<String, String> before,
                                                Map<String, String> after) {
            Map<String, Compiled> old = compile(sources, before);
            Map<String, Compiled> now = compile(sources, after);
            Set<String> out = new TreeSet<>(sources);
            out.removeIf(s -> !now.get(s).code().replace(" stored", "").equals(old.get(s).code()));
            return out;
        }
    }

    private static Found patch(String rule, String file, int line, Fix.Edit... edits) {
        return new Found(new Finding(rule, file, line, line, "", 1.0, "why"),
                Fix.patch(List.of(edits), "do it", List.of(), List.of("that it builds")));
    }

    private static Fix.Edit insert(int at, String text) {
        return new Fix.Edit(at, at, text);
    }

    private static Proof.Result prove(Found... patches) throws IOException {
        return prove(SOURCE, patches);
    }

    private static Proof.Result prove(String source, Found... patches) throws IOException {
        Map<String, String> texts = new LinkedHashMap<>(Map.of("a.h", HEADER, "a.cpp", source,
                "b.cpp", source, "c.h", HEADER));
        List<SourceFile> files = new ArrayList<>();
        texts.forEach((path, text) -> files.add(SourceFile.of(path, text, Lexer.Dialect.CPP,
                false, false, false, false)));
        Findings findings = Findings.none().withFixes(List.of(patches));
        List<FixTrials.Outcome> outcomes = findings.found().stream().map(f ->
                new FixTrials.Outcome(f, Status.PASSED, "checked on tokens")).toList();
        return Proof.of(new Corpus(Lexer.Dialect.CPP, files),
                new FixTrials.Result(findings, outcomes), new TextBuild(texts), line -> { });
    }

    private static List<Status> statuses(Proof.Result r) {
        return r.trials().outcomes().stream().map(FixTrials.Outcome::status).toList();
    }

    private static void sound(Checks c) throws IOException {
        Proof.Result same = prove(patch("bare-operands", "a.cpp", 2, insert(21, "("),
                insert(22, ")")), patch("unbraced-body", "a.h", 1, insert(10, "\n"),
                insert(21, "\n")));
        c.check("proof: patches of style that leave the machine code alone are proved, also when"
                        + " they add lines, and leave nothing to the reader",
                statuses(same).equals(List.of(Status.SAME_CODE, Status.SAME_CODE))
                        && same.faults().isEmpty() && same.sources() == 2
                        && same.trials().findings().found().stream()
                        .allMatch(f -> f.fix().unchecked().isEmpty()), same.toString());
        Proof.Result fewer = prove(patch("unbraced-body", "a.cpp", 1, new Fix.Edit(11, 12, " ")));
        c.check("proof: a patch that takes a line out is compared with the lines level",
                statuses(fewer).equals(List.of(Status.SAME_CODE)), fewer.toString());
        Proof.Result changed = prove(patch("console-output", "a.cpp", 2, insert(12, "other ")));
        c.check("proof: a patch of a rule that is not one of style may change the machine code",
                statuses(changed).equals(List.of(Status.COMPILED)) && changed.faults().isEmpty(),
                changed.toString());
    }

    private static void faulty(Checks c) throws IOException {
        Proof.Result r = prove(patch("bare-operands", "a.cpp", 1, insert(0, "bad ")),
                patch("bare-operands", "a.cpp", 2, insert(12, "fine ")),
                patch("bare-operands", "b.cpp", 5, insert(12, "other ")),
                patch("bare-operands", "a.h", 1, insert(0, "fine ")));
        c.check("proof: of four patches together, the one that does not compile and the one that"
                        + " changes the machine code are named, and the other two are proved",
                statuses(r).equals(List.of(Status.FAULTY, Status.SAME_CODE, Status.FAULTY,
                        Status.SAME_CODE)) && r.faults().size() == 2
                        && r.faults().get(0).reason().equals("a.cpp: error in a.cpp")
                        && r.faults().get(1).reason().equals("b.cpp: the machine code is not the"
                        + " same"), r.toString());
        c.check("proof: a patch at fault becomes advice that says so",
                r.trials().findings().found().get(0).fix().kind() == Fix.Kind.ADVICE
                        && r.trials().findings().found().get(0).fix().advice()
                        .contains("aji's patch is at fault: a.cpp: error in a.cpp"), "");
        Proof.Result header = prove(patch("console-output", "a.h", 1, insert(0, "bad ")));
        c.check("proof: a patch of a header is tried in every source that includes it, and any"
                        + " rule is at fault when the project no longer compiles",
                statuses(header).equals(List.of(Status.FAULTY)) && header.sources() == 2,
                header.toString());
    }

    private static void together(Checks c) throws IOException {
        Proof.Result inFile = prove(patch("bare-operands", "a.cpp", 1, insert(0, "left ")),
                patch("bare-operands", "a.cpp", 2, insert(12, "right ")));
        Proof.Result across = prove(patch("bare-operands", "a.h", 1, insert(0, "left ")),
                patch("bare-operands", "a.cpp", 2, insert(12, "right ")),
                patch("bare-operands", "b.cpp", 2, insert(12, "fine ")));
        c.check("proof: patches that fail only together are all named, in one file and across"
                        + " files",
                statuses(inFile).equals(List.of(Status.FAULTY, Status.FAULTY))
                        && inFile.faults().get(0).reason().startsWith("together with the other")
                        && statuses(across).equals(List.of(Status.FAULTY, Status.FAULTY,
                        Status.SAME_CODE)), inFile + " | " + across);
    }

    private static void storedText(Checks c) throws IOException {
        Proof.Result r = prove(patch("bare-operands", "a.cpp", 1, insert(0, "stored ")),
                patch("bare-operands", "b.cpp", 1, insert(0, "stored other ")));
        c.check("proof: a patch that changes only the text that a macro stores is proved, and the"
                        + " result names the source; one that changes more is at fault",
                statuses(r).equals(List.of(Status.SAME_CODE, Status.FAULTY))
                        && r.stored().equals(Set.of("a.cpp")) && r.trials().outcomes().get(0)
                        .note().endsWith("is the same but for the text of code that a macro stores"),
                r.toString());
    }

    private static void refused(Checks c) throws IOException {
        Proof.Result r = prove(patch("bare-operands", "c.h", 1, insert(0, "fine ")),
                patch("bare-operands", "a.cpp", 1, new Fix.Edit(0, 3, "int")),
                patch("bare-operands", "a.cpp", 1, new Fix.Edit(1, 3, "nt")));
        c.check("proof: a patch of a file that nothing compiles, and one that overlaps another,"
                        + " become advice",
                statuses(r).equals(List.of(Status.DEMOTED, Status.SAME_CODE, Status.DEMOTED))
                        && r.faults().isEmpty(), r.toString());
        String message = "";

        try {
            prove(SOURCE + "bad\n", patch("bare-operands", "a.cpp", 1, insert(0, "fine ")));
        } catch (IOException ex) {
            message = ex.getMessage();
        }

        c.check("proof: a project that does not compile as it stands stops the run",
                message.startsWith("the project does not compile as it stands"), message);
    }
}
