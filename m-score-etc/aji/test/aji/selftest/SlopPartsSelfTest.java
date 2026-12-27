package aji.selftest;

import aji.deps.JavaDeps;
import aji.deps.SourceUnit;
import aji.extract.GitHistory;
import aji.io.ProvenanceFiles;
import aji.io.SlopWriter;
import aji.io.UnifiedDiff;
import aji.io.XmlFiles;
import aji.lex.Lexer;
import aji.lex.Token;
import aji.measure.Grouping;
import aji.measure.Move;
import aji.model.Dep;
import aji.model.FileNode;
import aji.model.Params;
import aji.model.SystemModel;
import aji.moves.FixTrials;
import aji.moves.Trials;
import aji.score.MScore;
import aji.shape.CommentBlock;
import aji.shape.Corpus;
import aji.shape.Function;
import aji.shape.Provenance;
import aji.shape.SourceFile;
import aji.slop.Finding;
import aji.slop.Findings;
import aji.slop.Fix;
import aji.slop.Rule;
import aji.slop.Rules;
import aji.slop.cuts.Extract;
import aji.slop.edits.Edits;
import aji.slop.grades.Calibration;
import aji.slop.grades.Engine;
import aji.slop.grades.Origin;
import aji.slop.grades.Rulebook;
import aji.slop.grades.Slop;
import aji.spec.ProjectSpec;
import aji.spec.Settings;
import aji.testing.Checks;
import aji.text.Words;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The self-test of the parts built on the units: edits and diffs, the engine with its
 * suppressions and its switch for the style of the house, the trials of patches and moves, the
 * three text grades, the provenance, the calibration and the estimate of the origin.
 *
 * <p>No rule of the plan exists yet, so the test brings four small rules of its own.
 */
final class SlopPartsSelfTest {

    private final Path fixtures;
    private final Checks checks;

    SlopPartsSelfTest(Path fixtures, Checks checks) {
        this.fixtures = fixtures;
        this.checks = checks;
    }

    void run() throws IOException {
        System.out.println();
        System.out.println("Edits, diffs, the engine and the trials of fixes, worked by hand");
        editsAndDiffs();
        engine();
        trialsOfPatches();
        trialsOfMoves();
        System.out.println();
        System.out.println("The text grades, the provenance and the origin, worked by hand");
        grades();
        provenance();
        origin();
        outputs();
        settings();
    }

    private void check(String name, boolean ok, String detail) {
        checks.check(name, ok, detail);
    }

    // ---- four rules for the test ------------------------------------------------------------

    private static Rule.Info info(String id, Rule.House house) {
        return new Rule.Info(0, id, Rule.Family.COMMENTS, Rule.Tier.STYLE, 10, true, true, true,
                house, "a rule of the self-test");
    }

    /** Finds a comment that holds the word XYZZY; the fix deletes the comment. */
    private static final Rule MARKER = new Rule() {
        @Override
        public Info info() {
            return SlopPartsSelfTest.info("test-marker", new House(2.0, 0.5));
        }

        @Override
        public void find(Context context, SourceFile file, Sink sink) {
            for (CommentBlock b : file.shape().comments()) {
                if (b.joined().contains("XYZZY")) {
                    sink.report(new Finding("test-marker", file.path(), b.fromLine(), b.toLine(),
                                    "", 1.0, "the comment holds the marker"),
                            Fix.patch(List.of(Edits.deleteComment(file, b)), "delete the comment",
                                    List.of("the comment holds no code"), List.of()));
                }
            }
        }
    };

    /** Finds a token; the fix replaces it by a text. */
    private static Rule replace(String id, String token, String by, boolean changesDependencies) {
        return new Rule() {
            @Override
            public Info info() {
                return SlopPartsSelfTest.info(id, null);
            }

            @Override
            public void find(Context context, SourceFile file, Sink sink) {
                for (int k = 0; k < file.code().size(); k++) {
                    Token t = file.code().get(k);
                    if (t.text().equals(token)) {
                        Fix fix = Fix.patch(List.of(Edits.replaceTokens(file, k, k, by)),
                                "replace " + token, List.of(), List.of("the build"));
                        sink.report(new Finding(id, file.path(), t.line(), t.line(), "", 1.0,
                                "the token " + token), changesDependencies
                                ? fix.changingDependencies() : fix);
                    }
                }
            }
        };
    }

    private static final String A = """
            package demo.a;

            import demo.b.Other;

            // XYZZY remove me
            class A {
                int f() {
                    return 42; // XYZZY trailing
                }
            }
            """;
    private static final String OTHER = """
            package demo.b;

            public class Other {
            }
            """;

    private static Corpus corpus(String... pathsAndTexts) {
        List<SourceFile> files = new ArrayList<>();

        for (int k = 0; k < pathsAndTexts.length; k += 2) {
            files.add(SourceFile.of(pathsAndTexts[k], pathsAndTexts[k + 1], Lexer.Dialect.JAVA,
                    pathsAndTexts[k].contains("Test"), false, false, false));
        }

        return new Corpus(Lexer.Dialect.JAVA, files);
    }

    private static Rule.Context context(Corpus corpus, Provenance provenance) {
        List<FileNode> nodes = new ArrayList<>();
        corpus.files().stream().filter(f -> !f.test()).forEach(f -> nodes.add(new FileNode(f.path(), 1)));
        return new Rule.Context(new SystemModel("demo", nodes, Set.of()), corpus, Map.of(),
                provenance);
    }

    private static Set<Dep> javaDeps(Corpus corpus) {
        List<SourceUnit> units = new ArrayList<>();
        corpus.files().forEach(f -> units.add(new SourceUnit(f.path(), f.text())));
        return JavaDeps.find(units).deps();
    }

    // ---- edits and diffs --------------------------------------------------------------------

    private void editsAndDiffs() throws IOException {
        String text = Files.readString(fixtures.resolve("slop/java/Named.java"),
                StandardCharsets.UTF_8).replace("\r\n", "\n");
        SourceFile named = SourceFile.of("Named.java", text, Lexer.Dialect.JAVA, false, false,
                false, false);
        List<CommentBlock> blocks = named.shape().comments();
        String whole = Edits.apply(text, List.of(Edits.deleteComment(named, blocks.get(2))));
        String trailing = Edits.apply(text, List.of(Edits.deleteComment(named, blocks.get(3))));
        String leading = Edits.apply(text, List.of(Edits.deleteComment(named, blocks.get(4))));
        check("edits: a comment that fills its lines goes with the lines; one behind code goes"
                        + " with the blanks before it; one in front of code with the blanks after",
                whole.lines().count() == 24 && whole.contains("class Named {\n\n    private String name;")
                        && trailing.contains("    private String name;\n")
                        && leading.contains("\n    int n;\n"),
                whole.lines().count() + " lines");
        boolean overlap = false;
        try {
            Edits.apply("abcdef", List.of(new Fix.Edit(1, 4, "x"), new Fix.Edit(3, 5, "y")));
        } catch (IllegalArgumentException ex) {
            overlap = true;
        }
        check("edits: two edits in any order are applied; overlapping edits are refused",
                Edits.apply("abcdef", List.of(new Fix.Edit(4, 6, "Z"), new Fix.Edit(0, 1, "")))
                        .equals("bcdZ") && overlap, "");

        String eight = "a\nb\nc\nd\ne\nf\ng\nh\n";
        String diff = UnifiedDiff.of("x.txt", eight, List.of(new Fix.Edit(4, 6, "")));
        check("diff: deleting the third of eight lines gives one hunk of six old and five new lines",
                diff.equals("--- a/x.txt\n+++ b/x.txt\n@@ -1,6 +1,5 @@\n a\n b\n-c\n d\n e\n f\n"),
                diff.replace("\n", "|"));
        StringBuilder many = new StringBuilder();
        for (int k = 1; k <= 40; k++) {
            many.append("line ").append(k).append('\n');
        }
        String forty = many.toString();
        List<Fix.Edit> far = List.of(new Fix.Edit(forty.indexOf("line 3\n"), forty.indexOf("line 4\n"), ""),
                new Fix.Edit(forty.indexOf("line 30"), forty.indexOf("line 30") + 7, "LINE 30\nextra"),
                new Fix.Edit(forty.length(), forty.length(), "tail"));
        String two = UnifiedDiff.of("many.txt", forty, far);
        check("diff: three edits far apart give three hunks, and applying the diff gives the"
                        + " edited text",
                two.split("\n@@ ").length == 4 && UnifiedDiff.apply(forty, two)
                        .equals(Edits.apply(forty, far)), two.replace("\n", "|"));
        String bare = "x\r\ny";
        List<Fix.Edit> last = List.of(new Fix.Edit(3, 4, "z"));
        String crlf = UnifiedDiff.of("bare.txt", bare, last);
        check("diff: a last line without a line end is marked, and CRLF line ends are kept",
                crlf.contains("\\ No newline at end of file") && crlf.contains(" x\r\n")
                        && UnifiedDiff.apply(bare, crlf).equals("x\r\nz"), crlf.replace("\n", "|"));
        check("diff: an edit that changes nothing gives no diff, and text can be put into an"
                        + " empty file",
                UnifiedDiff.of("x.txt", eight, List.of(new Fix.Edit(2, 3, "b"))).isEmpty()
                        && UnifiedDiff.apply("", UnifiedDiff.of("new.txt", "",
                        List.of(new Fix.Edit(0, 0, "one\ntwo\n")))).equals("one\ntwo\n"), "");
    }

    // ---- the engine -------------------------------------------------------------------------

    private void engine() {
        Corpus corpus = corpus("demo/a/A.java", A, "demo/b/Other.java", OTHER);
        Findings found = Engine.run(context(corpus, Provenance.none("")), List.of(MARKER));
        List<String> lines = new ArrayList<>();
        found.found().forEach(x -> lines.add(x.finding().file() + ":" + x.finding().fromLine()));
        check("engine: a one-file rule reports its two findings, in the order of the lines",
                lines.equals(List.of("demo/a/A.java:5", "demo/a/A.java:8")), lines.toString());

        String suppressed = """
                class S {
                    // aji:ignore test-marker kept for the demonstration
                    // XYZZY stays
                    int a; // XYZZY aji:ignore test-marker
                    int b; // XYZZY aji:ignore no-such-rule because
                    int c; // XYZZY plain
                    int d; // written as {@code aji:ignore RULE reason} or "aji:ignore RULE reason"
                }
                """;
        Findings s = Engine.run(context(corpus("S.java", suppressed), Provenance.none("")),
                List.of(MARKER));
        List<String> kept = new ArrayList<>();
        s.found().forEach(x -> kept.add(x.finding().rule() + ":" + x.finding().fromLine()));
        check("engine: a suppression with a reason removes its finding; one without a reason,"
                        + " or for an unknown rule, removes nothing and is reported; a comment"
                        + " that mentions the form in code marks or quotation marks is none",
                kept.equals(List.of("suppression-without-reason:4", "test-marker:4",
                        "suppression-without-reason:5", "test-marker:5", "test-marker:6"))
                        && s.suppressed() == 1, kept + ", suppressed " + s.suppressed());

        String with = "class W {\n    // XYZZY\n}\n";
        Corpus house = corpus("a/W1.java", with, "a/W2.java", with, "a/W3.java", with,
                "a/Plain.java", "class Plain {\n}\n");
        Findings h = Engine.run(context(house, Provenance.none("")), List.of(MARKER));
        Corpus few = corpus("a/W1.java", with, "a/P1.java", "class P1 {\n}\n", "a/P2.java",
                "class P2 {\n}\n", "a/P3.java", "class P3 {\n}\n");
        check("engine: a rule that three of four files break is the style of the house and is"
                        + " switched off; one of four leaves it on",
                h.found().isEmpty() && h.switchedOff().size() == 1
                        && h.switchedOff().get(0).startsWith("test-marker: 3 of the 4 files")
                        && Engine.run(context(few, Provenance.none("")), List.of(MARKER))
                        .found().size() == 1, h.switchedOff().toString());

        StringBuilder old = new StringBuilder("class Old {\n");
        for (int k = 0; k < 600; k++) {
            old.append("    int v").append(k).append(k % 300 == 0 ? "; // XYZZY\n" : ";\n");
        }
        old.append("}\n");
        Corpus aged = corpus("Old.java", old.toString());
        byte[] labels = new byte[aged.files().get(0).shape().lines()];
        java.util.Arrays.fill(labels, Provenance.PERSON);
        Provenance byDate = new Provenance(Map.of("Old.java", labels), "test", List.of(), 0);
        Findings agedFound = Engine.run(context(aged, byDate), List.of(MARKER));
        check("engine: with provenance, a rule that fires 3.3 times in 1000 of the lines from"
                        + " before the adoption date is switched off (the limit is 2.0)",
                agedFound.found().isEmpty() && agedFound.switchedOff().size() == 1
                        && agedFound.switchedOff().get(0).contains("3.3 times in 1000 lines"),
                agedFound.switchedOff().toString());

        String quiet = old.toString().replace(" // XYZZY", "");
        Corpus late = corpus("Old.java", quiet, "a/W1.java", with, "a/W2.java", with, "a/W3.java",
                with);
        Corpus rare = corpus("Old.java", quiet, "a/W1.java", with, "a/P2.java",
                "class P2 {\n}\n", "a/P3.java", "class P3 {\n}\n");
        Findings lateFound = Engine.run(context(late, byDate), List.of(MARKER));
        check("engine: with provenance, a rule that the old lines never break is still switched"
                        + " off when three of four files break it, and stays on for one of four",
                lateFound.found().isEmpty() && lateFound.switchedOff().size() == 1
                        && lateFound.switchedOff().get(0).startsWith("test-marker: 3 of the 4 files")
                        && Engine.run(context(rare, byDate), List.of(MARKER)).found().size() == 1,
                lateFound.switchedOff().toString());

        Settings off = new Settings(List.of(), List.of(), List.of(), "", List.of(),
                List.of(new Settings.RuleSetting("test-marker", false, Map.of())));
        check("engine: a project file switches a rule off; --rule runs the named rules alone",
                Engine.enabled(List.of(MARKER), off, Lexer.Dialect.JAVA, null).isEmpty()
                        && Engine.enabled(List.of(MARKER), Settings.NONE, Lexer.Dialect.JAVA,
                        Set.of("other")).isEmpty()
                        && Engine.enabled(List.of(MARKER), Settings.NONE, Lexer.Dialect.JAVA,
                        Set.of("test-marker")).size() == 1, "");
        check("the rule table: 32 rules with distinct identifiers, numbered 1 to 32",
                Rules.table().size() == 32 && Rules.table().stream().map(Rule.Info::id)
                        .distinct().count() == 32 && Rules.table().get(31).number() == 32
                        && Rules.info("eroded-function").number() == 20, "");
        check("the reason test: a reason word, a ticket or a doc tag makes a comment exempt",
                Words.statesReason(List.of("Sorted because the caller searches it."))
                        && Words.statesReason(List.of("See #412."))
                        && Words.statesReason(List.of("@param n the count"))
                        && !Words.statesReason(List.of("Sort the list."))
                        && Words.namesLicense(List.of("Copyright 2026 Example Ltd.")), "");
    }

    // ---- the trial of patches ---------------------------------------------------------------

    private void trialsOfPatches() {
        Corpus corpus = corpus("demo/a/A.java", A, "demo/b/Other.java", OTHER);
        Rule.Context context = context(corpus, Provenance.none(""));
        List<Rule> rules = List.of(MARKER, replace("test-magic", "42", "ANSWER", false),
                replace("test-brace", "f", "{", false),
                replace("test-import", "import", "// import", false));
        FixTrials.Result r = FixTrials.tryPatches(context, rules, Engine.run(context, rules),
                SlopPartsSelfTest::javaDeps);
        Map<String, String> status = new HashMap<>();
        r.outcomes().forEach(o -> status.merge(o.found().finding().rule(),
                o.status() + " (" + o.note() + ")", (a, b) -> a + " | " + b));
        check("trial: a patch that deletes a comment is proved safe, since the code tokens stay",
                r.count(FixTrials.Status.PROVED_SAFE) == 2
                        && status.get("test-marker").startsWith("PROVED_SAFE"),
                String.valueOf(status.get("test-marker")));
        check("trial: a patch that changes one token passes, checked on tokens and not compiled",
                status.get("test-magic").equals("PASSED (checked on tokens, not compiled)"),
                String.valueOf(status.get("test-magic")));
        check("trial: a patch that unbalances the braces becomes advice",
                status.get("test-brace").equals("DEMOTED (the braces no longer match)"),
                String.valueOf(status.get("test-brace")));
        check("trial: a patch that changes the dependencies of its file becomes advice",
                status.get("test-import")
                        .equals("DEMOTED (the dependencies of the file would change)"),
                String.valueOf(status.get("test-import")));
        long patches = r.findings().found().stream()
                .filter(x -> x.fix().kind() == Fix.Kind.PATCH).count();
        check("trial: the findings keep three patches and gain two pieces of advice, each with"
                        + " its reason",
                patches == 3 && r.findings().found().size() == 5 && r.findings().found().stream()
                        .filter(x -> x.fix().kind() == Fix.Kind.ADVICE)
                        .allMatch(x -> x.fix().advice().contains("no patch is offered")), "");

        List<Rule> allowed = List.of(replace("test-import", "import", "// import", true));
        FixTrials.Result a = FixTrials.tryPatches(context, allowed, Engine.run(context, allowed),
                SlopPartsSelfTest::javaDeps);
        List<Rule> stuck = List.of(replace("test-stuck", "42", "42 + 42", false));
        FixTrials.Result st = FixTrials.tryPatches(context, stuck, Engine.run(context, stuck),
                SlopPartsSelfTest::javaDeps);
        check("trial: a fix may say that it changes the dependencies, and then passes; a patch"
                        + " that leaves its finding in place becomes advice",
                a.count(FixTrials.Status.PASSED) == 1 && st.count(FixTrials.Status.DEMOTED) == 1
                        && st.outcomes().get(0).note().contains("still there"),
                a.outcomes() + " " + st.outcomes());
    }

    // ---- the trial of moves -----------------------------------------------------------------

    private void trialsOfMoves() {
        List<FileNode> nodes = List.of(new FileNode("P/a", 2), new FileNode("P/b", 2),
                new FileNode("Q/c", 1), new FileNode("Q/orphan", 1));
        Set<Dep> deps = new LinkedHashSet<>(List.of(new Dep("P/a", "P/b"), new Dep("P/b", "Q/c")));
        SystemModel m = new SystemModel("moves", nodes, deps);
        Move.Delta gone = new Move.Delta(List.of(), List.of("Q/orphan"), List.of(), List.of(),
                new Move.TextChange(-10, 0, 0, 0, 0));
        Move.Delta merged = new Move.Delta(List.of(new FileNode("Q/helper", 1)), List.of(),
                List.of(new Dep("P/a", "Q/helper"), new Dep("P/b", "Q/helper"),
                        new Dep("P/a", "nowhere")), List.of(new Dep("P/a", "P/b")),
                new Move.TextChange(-10, -20, 0, 0, 0));
        SystemModel without = Trials.apply(m, gone);
        SystemModel helped = Trials.apply(m, merged);
        check("moves: a delta removes a file with its dependencies, or adds a file and the"
                        + " dependencies whose ends exist",
                without.files().size() == 3 && without.deps().equals(deps)
                        && helped.files().size() == 5 && helped.deps().equals(Set.of(
                        new Dep("P/b", "Q/c"), new Dep("P/a", "Q/helper"), new Dep("P/b", "Q/helper"))),
                helped.deps().toString());

        Slop.Totals totals = new Slop.Totals(100, 20, 0, 30, 60);
        List<Move> suggested = List.of(
                new Move(Move.Kind.DELETE, "Q/orphan", "", "orphan-file", "no users", gone),
                new Move(Move.Kind.MERGE, "P/a", "Q/helper", "duplicate-across-files", "", merged),
                new Move(Move.Kind.EXTRACT, "P/a", "f@1", "eroded-function", "",
                        Move.Delta.ofText(new Move.TextChange(3, 0, 0, -30, -10))),
                new Move(Move.Kind.INLINE, "P/a", "g@9", "thin-wrapper", "no delta given"),
                new Move(Move.Kind.CUT, "P/b", "Q/c", "reach", ""),
                new Move(Move.Kind.CUT, "P/b", "Q/c", "direction", ""));
        Trials nine = Trials.of(m, Params.defaults(), Grouping.FOLDER, false, suggested, totals);
        Trials.Trial extract = nine.trials().stream()
                .filter(x -> x.move().kind() == Move.Kind.EXTRACT).findFirst().orElseThrow();
        Trials.Trial merge = nine.trials().stream()
                .filter(x -> x.move().kind() == Move.Kind.MERGE).findFirst().orElseThrow();
        Trials.Trial cut = nine.trials().stream()
                .filter(x -> x.move().kind() == Move.Kind.CUT).findFirst().orElseThrow();
        check("moves: with the text read there are nine grades; the base has erosion 30/60 and"
                        + " duplication 20/100",
                nine.columns() == 9 && nine.base().erosion() == 0.5
                        && nine.base().duplication() == 0.2 && nine.base().findings() == 0, "");
        check("moves: an extraction takes the erosion from 0.5 to 0 and, by its three new lines,"
                        + " the duplication from 20/100 to 20/103; no grade of the model changes",
                extract.after().erosion() == 0 && extract.after().duplication() == 20.0 / 103
                        && extract.after().mScore() == nine.base().mScore()
                        && extract.after().nccd() == nine.base().nccd()
                        && extract.improved() == 2 && extract.worsened() == 0,
                extract.after().toString());
        check("moves: a merge is tried on the model and on the text: duplication falls from"
                        + " 0.2 to 0, and the grades of the model are those of the changed model",
                merge.after().duplication() == 0
                        && merge.after().mScore() == MScore.evaluate(helped, Params.defaults()).mScore(),
                merge.after().toString());
        check("moves: a rule's move without a delta is advice; a cut asked for twice is tried"
                        + " once, and its askers are listed in alphabetical order",
                nine.advice().size() == 1 && nine.advice().get(0).kind() == Move.Kind.INLINE
                        && nine.trials().size() == 4
                        && List.copyOf(cut.askedBy()).equals(List.of("direction", "reach")),
                nine.advice() + " " + cut.askedBy());
        Trials six = Trials.of(m, Params.defaults(), Grouping.FOLDER, false, suggested);
        check("moves: without the text there are six grades; a move that changes the text"
                        + " alone is advice, and one that changes the model is still tried",
                six.columns() == 6 && Double.isNaN(six.base().erosion()) && six.trials().size() == 3
                        && six.advice().size() == 2, six.trials().size() + " tried");
    }

    // ---- the grades -------------------------------------------------------------------------

    private void grades() throws IOException {
        String decide = Files.readString(fixtures.resolve("slop/java/Decide.java"),
                StandardCharsets.UTF_8).replace("\r\n", "\n");
        Corpus corpus = corpus("Decide.java", decide);
        Slop none = Slop.of(corpus, Findings.none());
        double heavy = 12 * Math.sqrt(35);
        check("grades: one function of complexity 12 on 35 lines and one of complexity 1 on 1"
                        + " line give erosion 12 root 35 over (12 root 35 + 1)",
                Math.abs(none.totals().erosion() - heavy / (heavy + 1)) < 1e-12
                        && none.eroded().size() == 1 && none.functions() == 2
                        && none.totals().codeLines() == 41 && none.totals().density() == 0
                        && none.totals().duplication() == 0, String.valueOf(none.totals()));

        SourceFile file = corpus.files().get(0);
        Function grade = file.shape().functions().get(0);
        Extract e = Extract.of(file, grade, 2, 2, true);
        check("grades: extracting the if chain of grade (5 decisions on 7 lines) leaves"
                        + " complexity 7 on 29 lines and makes a function of complexity 6 on 9",
                e.complexityNew() == 6 && e.linesNew() == 9 && e.complexityRest() == 7
                        && e.linesRest() == 29
                        && Math.abs(e.change().erodedMass() + heavy) < 1e-12
                        && Math.abs(e.change().mass() - (18 + 7 * Math.sqrt(29) - heavy)) < 1e-12,
                e.toString());
        check("grades: after that extraction no function is above complexity 10, so erosion is 0",
                none.totals().plus(e.change()).erosion() == 0, "");

        StringBuilder noisy = new StringBuilder("class Noisy {\n");
        for (int k = 0; k < 30; k++) {
            noisy.append("    int v").append(k).append("; // XYZZY\n");
        }
        noisy.append("}\n");
        Corpus loud = corpus("Noisy.java", noisy.toString(), "NoisyTest.java",
                "class NoisyTest {\n    // XYZZY\n}\n");
        Findings found = Engine.run(context(loud, Provenance.none("")), List.of(MARKER));
        Slop s = Slop.of(loud, found);
        check("grades: 30 findings of a style rule weigh 15 and count as the cap of 10, so the"
                        + " density is 10 in 32 code lines; a finding in a test is counted apart",
                s.byRule().size() == 1 && s.byRule().get(0).count() == 30
                        && s.byRule().get(0).weighted() == 15 && s.byRule().get(0).counted() == 10
                        && Math.abs(s.totals().density() - 1000 * 10.0 / 32) < 1e-9
                        && s.inTests() == 1 && s.production() == 1 && s.tests() == 1,
                s.byRule() + " density " + s.totals().density());
        Corpus scoped = new Corpus(Lexer.Dialect.JAVA, List.of(SourceFile.of("gen/Made.java",
                        "// @generated by a tool\nclass Made {\n    // XYZZY\n}\n", Lexer.Dialect.JAVA,
                        false, false, false, false),
                SourceFile.of("lib/Copied.java", "class Copied {\n    // XYZZY\n}\n",
                        Lexer.Dialect.JAVA, false, false, true, false)));
        Slop out = Slop.of(scoped, Engine.run(context(scoped, Provenance.none("")), List.of(MARKER)));
        check("scope: a generated file and a vendored file are left out of the findings",
                out.outOfScope() == 2 && out.production() == 0 && out.byRule().get(0).count() == 0
                        && scoped.files().get(0).generated() && !scoped.files().get(1).generated(),
                out.outOfScope() + " out of scope");
    }

    // ---- provenance -------------------------------------------------------------------------

    private void provenance() throws IOException {
        String a = "a".repeat(40);
        String b = "b".repeat(40);
        String c = "c".repeat(40);
        String d = "d".repeat(40);
        String log = "\u001e" + d + "\u001f1750000500\u001fDee\u001fdee@example.org\u001fAn old one\n"
                + "\u001e" + a + "\u001f1750000000\u001fAnn\u001fann@example.org\u001fFix it\n\n"
                + "Co-Authored-By: Claude <noreply@anthropic.com>\n"
                + "\u001e" + b + "\u001f1790000000\u001fBob\u001fbob@example.org\u001fA plain commit\n"
                + "\u001e" + c + "\u001f1790000100\u001fCy\u001fcy@example.org\u001fMore\n\n"
                + "co-authored-by: Copilot <copilot@github.com>\n";
        Map<String, GitHistory.Commit> commits = GitHistory.parseLog(log, Words.AI_COMMIT_MARKS);
        check("git: the log gives each commit its time and whether a mark names an AI tool",
                commits.size() == 4 && commits.get(a).ai() && !commits.get(b).ai()
                        && commits.get(c).ai() && !commits.get(d).ai()
                        && commits.get(b).time() == 1790000000L,
                commits.toString());
        String blame = a + " 1 1 2\nauthor Ann\nfilename A.java\n" + b + " 3 3 1\nfilename A.java\n"
                + c + " 4 4 3\nfilename A.java\n" + "0".repeat(40) + " 7 7 1\nfilename A.java\n"
                + d + " 8 8 1\nfilename A.java\n";
        List<GitHistory.Lines> runs = GitHistory.parseBlame(blame);
        long adopted = LocalDate.parse("2026-08-01").atStartOfDay(ZoneOffset.UTC).toEpochSecond();
        int[] conflicts = new int[1];
        byte[] labels = GitHistory.label(runs, commits, adopted, 8, conflicts);
        check("git: a line is AI-written when its commit is marked, a person's when its unmarked"
                        + " commit precedes the adoption date, and unrecorded otherwise; a marked"
                        + " commit before the date is AI-written and counts as a conflict",
                runs.size() == 5 && java.util.Arrays.equals(labels, new byte[] {Provenance.AI,
                        Provenance.AI, Provenance.NONE, Provenance.AI, Provenance.AI,
                        Provenance.AI, Provenance.NONE, Provenance.PERSON}) && conflicts[0] == 2,
                java.util.Arrays.toString(labels) + ", conflicts " + conflicts[0]);
        byte[] undated = GitHistory.label(runs, commits, Long.MIN_VALUE, 8, new int[1]);
        check("git: without an adoption date no line is a person's, and a marked commit is"
                        + " AI-written whenever it was made",
                java.util.Arrays.equals(undated, new byte[] {Provenance.AI, Provenance.AI,
                        Provenance.NONE, Provenance.AI, Provenance.AI, Provenance.AI,
                        Provenance.NONE, Provenance.NONE}), java.util.Arrays.toString(undated));

        Map<String, Integer> index = new HashMap<>();
        List<Provenance.Commit> listed = new ArrayList<>();
        int[] commitOf = GitHistory.commitOf(runs, commits, adopted, 8, index, listed);
        check("git: every line gets the commit that last changed it, in the order the commits"
                        + " are met, and a commit carries the label of its lines; a line that"
                        + " is not committed has none",
                java.util.Arrays.equals(commitOf, new int[] {1, 1, 2, 3, 3, 3, 0, 4})
                        && listed.equals(List.of(new Provenance.Commit(a, 1750000000L, Provenance.AI),
                        new Provenance.Commit(b, 1790000000L, Provenance.NONE),
                        new Provenance.Commit(c, 1790000100L, Provenance.AI),
                        new Provenance.Commit(d, 1750000500L, Provenance.PERSON))),
                java.util.Arrays.toString(commitOf) + " " + listed);

        Corpus corpus = corpus("A.java", "1\n2\n3\n4\n5\n6\n7\n8\n");
        Provenance withCommits = Provenance.ordered(Map.of("A.java", labels), "test",
                List.of(), 2, Map.of("A.java", commitOf), listed);
        String wide = ProvenanceFiles.csv(withCommits, corpus);
        Path wideFile = Files.createTempFile("aji-provenance", ".csv");
        try {
            Files.writeString(wideFile, wide, StandardCharsets.UTF_8);
            Provenance back = ProvenanceFiles.read(wideFile, corpus);
            boolean same = back.commits().equals(withCommits.commits());
            for (int line = 0; line <= 9; line++) {
                same &= back.label("A.java", line) == withCommits.label("A.java", line)
                        && back.commit("A.java", line) == withCommits.commit("A.java", line);
            }
            check("provenance: a record with commits is written with the commit and its time"
                            + " in each row and a row for the lines of a commit with no record;"
                            + " its commits are numbered by their time, so reading it back gives"
                            + " the same labels, commits and numbers",
                    wide.equals("file,from_line,to_line,label,commit,time\n"
                            + "\"A.java\",1,2,ai," + a + ",1750000000\n"
                            + "\"A.java\",3,3,none," + b + ",1790000000\n"
                            + "\"A.java\",4,6,ai," + c + ",1790000100\n"
                            + "\"A.java\",8,8,person," + d + ",1750000500\n") && same
                            && withCommits.commit("A.java", 7) == -1
                            && withCommits.commit("A.java", 8) == 1
                            && withCommits.commit("A.java", 3) == 2
                            && withCommits.commits().get(1).id().equals(d),
                    wide.replace("\n", "|"));
        } finally {
            Files.deleteIfExists(wideFile);
        }
        Provenance p = new Provenance(Map.of("A.java", labels), "test", List.of(), 2);
        String table = ProvenanceFiles.csv(p, corpus);
        Path file = Files.createTempFile("aji-provenance", ".csv");
        try {
            Files.writeString(file, table, StandardCharsets.UTF_8);
            Provenance back = ProvenanceFiles.read(file, corpus);
            boolean same = true;
            for (int line = 0; line <= 9; line++) {
                same &= back.label("A.java", line) == p.label("A.java", line);
            }
            check("provenance: the table has one row for each run of labelled lines, and reading"
                            + " it back gives the same labels",
                    table.equals("file,from_line,to_line,label\n\"A.java\",1,2,ai\n"
                            + "\"A.java\",4,6,ai\n\"A.java\",8,8,person\n") && same && back.recorded()
                            && !Provenance.none("").recorded(), table.replace("\n", "|"));
        } finally {
            Files.deleteIfExists(file);
        }
    }

    // ---- calibration and origin -------------------------------------------------------------

    private void origin() {
        StringBuilder text = new StringBuilder();

        for (int k = 1; k <= 1100; k++) {
            text.append("int v").append(k).append(";\n");
        }

        text.append("void g() {\n");                        // line 1101

        for (int k = 0; k < 8; k++) {
            text.append("    step").append(k).append("();\n");
        }

        text.append("}\n");                                 // line 1110

        for (int k = 1111; k <= 1200; k++) {
            text.append("int w").append(k).append(";\n");
        }

        Corpus corpus = new Corpus(Lexer.Dialect.CPP, List.of(SourceFile.of("big.cpp",
                text.toString(), Lexer.Dialect.CPP, false, false, false, false)));
        byte[] labels = new byte[1200];

        for (int line = 1; line <= 1100; line++) {
            labels[line - 1] = line <= 600 ? Provenance.AI : Provenance.PERSON;
        }

        Provenance p = new Provenance(Map.of("big.cpp", labels), "test", List.of(), 0);
        List<Findings.Found> found = new ArrayList<>();

        for (int line : new int[] {10, 20, 30, 40, 50, 60, 700, 1102}) {
            found.add(new Findings.Found(new Finding("test-marker", "big.cpp", line, line, "", 1.0,
                    ""), Fix.advice("", "")));
        }

        Findings findings = new Findings(found, Map.of(), List.of(MARKER.info()), List.of(), 0);
        Calibration cal = Calibration.of(corpus, p, findings);
        Calibration.Row row = cal.rows().get(0);
        double weight = Math.log((10 + 0.05) / (2 + 0.05));
        check("calibration: 6 findings in 600 AI lines and 1 in 500 of a person's give the rates"
                        + " 10 and 2 in 1000, and the weight ln(10.05 / 2.05)",
                cal.aiLines() == 600 && cal.personLines() == 500 && cal.otherLines() == 100
                        && row.inAi() == 6 && row.inPerson() == 1 && row.inOther() == 1
                        && Math.abs(row.ratePer1000Ai() - 10) < 1e-12
                        && Math.abs(row.ratePer1000Person() - 2) < 1e-12
                        && Math.abs(row.weight() - weight) < 1e-12, row.toString());
        Origin o = Origin.of(corpus, p, findings, cal);
        Origin.Counts c = o.total();
        check("origin: 600 lines recorded as AI, 500 a person's by date, the 10 lines of a"
                        + " function with a weighted finding estimated as AI, 90 unknown: the"
                        + " share is 610/1200 to 700/1200",
                c.code() == 1200 && c.aiRecorded() == 600 && c.personRecorded() == 500
                        && c.aiEstimated() == 10 && c.personEstimated() == 0 && c.unknown() == 90
                        && c.low() == 610.0 / 1200 && c.high() == 700.0 / 1200 && o.calibrated(),
                c.toString());
        Origin bare = Origin.of(corpus, Provenance.none(""), findings, Calibration.none());
        Calibration thin = Calibration.of(corpus, p, new Findings(found.subList(0, 3), Map.of(),
                List.of(MARKER.info()), List.of(), 0));
        check("origin: without a record and without weights every line is unknown, 0 to 100 %;"
                        + " a rule with fewer than 5 labelled findings has the weight 0",
                bare.total().unknown() == 1200 && bare.total().low() == 0
                        && bare.total().high() == 1 && !bare.recorded() && !bare.calibrated()
                        && thin.rows().get(0).weight() == 0, bare.total().toString());
        check("origin: the one function has no recorded line, so the trial of the estimate has"
                        + " no function to count",
                o.judged().aiFunctions() == 0 && o.judged().personFunctions() == 0
                        && Double.isNaN(o.judged().falsePositiveRate()), o.judged().toString());
        judged();
    }

    /** The estimate tried on four functions of four lines whose author is recorded. */
    private void judged() {
        String four = """
                void a() {
                    one();
                    two();
                }
                void b() {
                    one();
                    two();
                }
                void c() {
                    one();
                    two();
                }
                void d() {
                    one();
                    two();
                }
                int x;
                """;
        Corpus corpus = new Corpus(Lexer.Dialect.CPP, List.of(SourceFile.of("four.cpp", four,
                Lexer.Dialect.CPP, false, false, false, false)));
        byte[] labels = new byte[17];

        for (int line = 1; line <= 16; line++) {
            labels[line - 1] = line <= 4 || line >= 13 ? Provenance.AI : Provenance.PERSON;
        }

        Provenance p = new Provenance(Map.of("four.cpp", labels), "test", List.of(), 0);
        List<Findings.Found> found = new ArrayList<>();

        for (int line : new int[] {2, 6}) {
            found.add(new Findings.Found(new Finding("test-marker", "four.cpp", line, line, "", 1.0,
                    ""), Fix.advice("", "")));
        }

        Findings findings = new Findings(found, Map.of(), List.of(MARKER.info()), List.of(), 0);
        Calibration own = Calibration.of(corpus, p, findings);
        Path table = null;

        try {
            table = Files.createTempFile("aji-calibration", ".csv");
            Files.writeString(table, "rule,in_ai_lines,in_person_lines,in_other_lines,"
                    + "per_1000_ai_lines,per_1000_person_lines,weight\n"
                    + "(non-blank lines),600,500,100,,,\n"
                    + "test-marker,6,1,1,10.000000,2.000000,2.000000\n"
                    + "other-rule,0,0,0,,,-1.000000\n", StandardCharsets.UTF_8);
            Calibration read = aji.io.CalibrationFiles.read(table);
            Calibration with = own.withWeights(read, "elsewhere");
            Origin.Judged j = Origin.of(corpus, p, findings, with).judged();
            check("calibration: the table of another run is read, and its weights replace this"
                            + " project's own, which are 0 for want of lines",
                    own.weight("test-marker") == 0 && read.aiLines() == 600
                            && read.weight("test-marker") == 2 && read.weight("other-rule") == -1
                            && with.weight("test-marker") == 2 && with.source().equals("elsewhere")
                            && with.rows().get(0).inAi() == 1 && with.rows().get(0).inPerson() == 1,
                    with.toString());
            check("origin: of 2 functions recorded as AI-written the estimate finds the one with"
                            + " a finding, and of 2 that are a person's it calls one AI-written:"
                            + " half found and half false positives, by functions and by lines",
                    j.aiFunctions() == 2 && j.aiFunctionsAsAi() == 1
                            && j.aiFunctionsAsPerson() == 0 && j.aiLines() == 8
                            && j.aiLinesAsAi() == 4 && j.personFunctions() == 2
                            && j.personFunctionsAsAi() == 1 && j.personLines() == 8
                            && j.personLinesAsAi() == 4 && j.foundRate() == 0.5
                            && j.functionFoundRate() == 0.5 && j.falsePositiveRate() == 0.5
                            && j.functionFalsePositiveRate() == 0.5, j.toString());
            String mixed = four.replace("void b() {", "void b() { // changed");
            Corpus one = new Corpus(Lexer.Dialect.CPP, List.of(SourceFile.of("four.cpp", mixed,
                    Lexer.Dialect.CPP, false, false, false, false)));
            byte[] changed = labels.clone();
            changed[5] = Provenance.AI;                     // line 6, where b's finding is
            Origin.Judged m = Origin.of(one, new Provenance(Map.of("four.cpp", changed), "test",
                    List.of(), 0), findings, with).judged();
            check("origin: a person's function with one line recorded as AI-written is still a"
                            + " person's, by the greater part of its lines",
                    m.personFunctions() == 2 && m.personFunctionsAsAi() == 1
                            && m.personLines() == 8 && m.aiFunctions() == 2, m.toString());
            Files.writeString(table, "rule,weight\n", StandardCharsets.UTF_8);
            boolean refused = false;
            try {
                aji.io.CalibrationFiles.read(table);
            } catch (IOException ex) {
                refused = true;
            }
            check("calibration: a file that is no calibration table is refused", refused, "");
        } catch (IOException ex) {
            check("calibration: the table of another run is read", false, String.valueOf(ex));
        } finally {
            try {
                if (table != null) {
                    Files.deleteIfExists(table);
                }
            } catch (IOException ex) {
                // the temporary file stays
            }
        }
    }

    // ---- the outputs ------------------------------------------------------------------------

    private void outputs() {
        Corpus corpus = corpus("demo/a/A.java", A, "demo/b/Other.java", OTHER);
        Rule.Context context = context(corpus, Provenance.none(""));
        List<Rule> rules = List.of(MARKER, replace("test-magic", "42", "ANSWER", false),
                replace("test-brace", "f", "{", false));
        FixTrials.Result trials = FixTrials.tryPatches(context, rules, Engine.run(context, rules),
                SlopPartsSelfTest::javaDeps);
        Slop slop = Slop.of(corpus, trials.findings());
        SlopWriter.Input in = new SlopWriter.Input(corpus, trials, slop, null, Calibration.none(),
                Provenance.none(""), context.model(), MScore.evaluate(context.model(),
                Params.defaults()), 10, Rulebook.implemented().size(), List.of());
        Map<String, String> patches = SlopWriter.patches(in);
        String marker = patches.getOrDefault("test-marker", "");
        String diff = marker.lines().filter(l -> !l.startsWith("#"))
                .reduce("", (x, y) -> x + y + "\n");
        String cleaned = UnifiedDiff.apply(A, diff);
        check("outputs: the patch file of a comment rule says that it changes comments alone,"
                        + " and applying it removes both comments and nothing else",
                marker.contains("changes comments or spacing alone") && !cleaned.contains("XYZZY")
                        && cleaned.contains("        return 42;\n") && cleaned.lines().count() == 9
                        && patches.get("test-magic").contains("NOT COMPILED")
                        && !patches.containsKey("test-brace"), marker.replace("\n", "|"));
        String report = SlopWriter.text(in);
        String brief = SlopWriter.brief(in);
        check("outputs: the report section gives the grades and the fixes; the brief holds the"
                        + " one finding that has no patch, with its lines of context",
                report.startsWith("FINDINGS: ") && report.contains("2 patches proved safe, 1 patches"
                        + " that passed their trial") && report.contains("demo/a/A.java:5  test-marker")
                        && !report.contains("ORIGIN") && brief.contains("**test-brace**, line 7")
                        && brief.contains(">    7 |     int f() {") && !brief.contains("test-magic"),
                brief.replace("\n", "|"));
        check("outputs: findings.csv and fixes.csv have a row for each finding, and"
                        + " measures.csv gains three rows",
                SlopWriter.findingsCsv(in).lines().count() == 5
                        && SlopWriter.fixesCsv(in).lines().count() == 5
                        && SlopWriter.fixesCsv(in).contains("PROVED_SAFE")
                        && SlopWriter.measuresRows(in).lines().count() == 3, "");
    }

    // ---- the project file -------------------------------------------------------------------

    private void settings() throws IOException {
        Path file = Files.createTempFile("aji-settings", ".aji.xml");

        try {
            Files.writeString(file, """
                    <aji-project name="s" root="." language="java">
                      <generated glob="gen/**"/>
                      <vendored glob="third_party/**"/>
                      <entry glob="tools/**"/>
                      <provenance adopted="2026-08-01" ai="written by our bot"/>
                      <rule id="eroded-function" enabled="false"/>
                      <rule id="restating-comment" share="0.05"/>
                    </aji-project>
                    """, StandardCharsets.UTF_8);
            ProjectSpec spec = XmlFiles.readProject(file);
            Settings s = spec.settings();
            check("project file: the lines for generated, vendored and entry files, the"
                            + " adoption date, an AI mark and two rule settings are read",
                    s.isGenerated("gen/x/Made.java") && s.isVendored("third_party/z.h")
                            && s.isEntry("tools/Run.java") && !s.isEntry("src/Run.java")
                            && s.adopted().equals("2026-08-01")
                            && s.aiPatterns().equals(List.of("written by our bot"))
                            && Boolean.FALSE.equals(s.rule("eroded-function").enabled())
                            && s.rule("restating-comment").enabled() == null
                            && s.rule("restating-comment").options().equals(Map.of("share", "0.05"))
                            && s.rule("no-such") == null, s.toString());
            boolean refused = false;
            Files.writeString(file, "<aji-project root=\".\" language=\"java\">"
                    + "<provenance adopted=\"August\"/></aji-project>", StandardCharsets.UTF_8);
            try {
                XmlFiles.readProject(file);
            } catch (IOException ex) {
                refused = ex.getMessage().contains("is not a date");
            }
            check("project file: an adoption date that is no date is refused", refused, "");
        } finally {
            Files.deleteIfExists(file);
        }
    }
}
