package aji.selftest;

import aji.lex.Lexer;
import aji.measure.Move;
import aji.model.Dep;
import aji.model.FileNode;
import aji.model.SystemModel;
import aji.moves.FixTrials;
import aji.shape.Conditions;
import aji.shape.Corpus;
import aji.shape.Provenance;
import aji.shape.SourceFile;
import aji.slop.Findings;
import aji.slop.Fix;
import aji.slop.Rule;
import aji.slop.Rules;
import aji.slop.cuts.Slice;
import aji.slop.edits.Edits;
import aji.slop.grades.Engine;
import aji.slop.grades.Rulebook;
import aji.spec.Settings;
import aji.testing.Checks;
import aji.text.Words;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * The self-test of the rules of PLAN-slop.md, Sections 3 to 8. Each rule has a fixture file in
 * which it must find what is listed here, a fixture file in which it must find nothing, and
 * the text that its patches must leave. The expected findings were worked out by hand from
 * the fixture files in {@code fixtures/slop}.
 *
 * <p>Every fixture is read by all the implemented rules, so a check also shows that no other
 * rule fires on it.
 */
final class SlopRulesSelfTest {

    private final Path fixtures;
    private final Checks checks;

    SlopRulesSelfTest(Path fixtures, Checks checks) {
        this.fixtures = fixtures.resolve("slop");
        this.checks = checks;
    }

    void run() throws IOException {
        System.out.println();
        System.out.println("The rules, each on a file it must find and a file it must not");
        rulebook();
        words();
        processComment();
        restatingComment();
        narrationComment();
        sectionDecoration();
        docRestatesName();
        placeholderRemark();
        cpp();
        stageTwo();
        stageThree();
        stageFour();
        slices();
        misplaced();
        styleRules();
        qualifiedNames();
        usingNames();
    }

    private void check(String name, boolean ok, String detail) {
        checks.check(name, ok, detail);
    }

    private String read(String file) throws IOException {
        return Files.readString(fixtures.resolve(file), StandardCharsets.UTF_8).replace("\r\n", "\n");
    }

    /** What the implemented rules find in one fixture file, after the trial of every patch. */
    private FixTrials.Result findings(String file, Settings settings) throws IOException {
        return findings(file, read(file), settings, Set.of());
    }

    /**
     * What the implemented rules find in one text.
     *
     * @param deps the dependencies of the model, which may name files that have no text
     */
    private static FixTrials.Result findings(String file, String text, Settings settings,
                                             Set<Dep> deps) {
        return findings(file, text, settings, deps, null);
    }

    /**
     * @param baseline the style of the author's own code, or null for none
     */
    private static FixTrials.Result findings(String file, String text, Settings settings,
                                             Set<Dep> deps, aji.style.Tally baseline) {
        Lexer.Dialect d = file.endsWith(".java") ? Lexer.Dialect.JAVA : Lexer.Dialect.CPP;
        SourceFile source = SourceFile.of(file, text, d, false, false, false, false);
        Corpus corpus = new Corpus(d, List.of(source));
        List<FileNode> nodes = new ArrayList<>(List.of(new FileNode(file, 1)));
        Set<String> others = new java.util.TreeSet<>();
        deps.forEach(dep -> others.addAll(List.of(dep.from(), dep.to())));
        others.remove(file);
        others.forEach(other -> nodes.add(new FileNode(other, 2)));
        Rule.Context context = new Rule.Context(new SystemModel("fixture", nodes, deps), corpus,
                settings.options(), Provenance.none(""), baseline);
        List<Rule> rules = together(Engine.enabled(Rulebook.implemented(), settings, d, null));
        return FixTrials.tryPatches(context, rules, Engine.run(context, rules), c -> Set.of());
    }

    /**
     * The rules without the one on orphan files. A fixture is read alone or with one other
     * file, so that nothing depends on it; the checks of that rule give it a model of its own.
     */
    private static List<Rule> together(List<Rule> rules) {
        return rules.stream().filter(r -> !r.info().id().equals("orphan-file")).toList();
    }

    private static Settings option(String rule, String name, String value) {
        return new Settings(List.of(), List.of(), List.of(), "", List.of(),
                List.of(new Settings.RuleSetting(rule, null, Map.of(name, value))));
    }

    /** Each finding in one line: its first line, its rule, the class of its fix, its strength. */
    private static List<String> lines(FixTrials.Result r) {
        List<String> out = new ArrayList<>();

        for (Findings.Found x : r.findings().found()) {
            out.add(String.format(Locale.ROOT, "%d %s %s %.3f", x.finding().fromLine(),
                    x.finding().rule(), x.fix().kind(), x.finding().strength()));
        }

        return out;
    }

    /** The text of a fixture after every patch offered for it. */
    private String patched(String file, FixTrials.Result r) throws IOException {
        List<Fix.Edit> edits = new ArrayList<>();
        for (Findings.Found x : r.findings().found()) {
            edits.addAll(x.fix().edits());
        }
        return Edits.apply(read(file), edits);
    }

    private void found(String rule, String file, String after, String... expected)
            throws IOException {
        FixTrials.Result r = findings(file, Settings.NONE);
        List<String> lines = lines(r);
        check(rule + ": " + file + " holds the findings worked out by hand",
                lines.equals(List.of(expected)), lines.toString());
        long patches = r.findings().found().stream()
                .filter(x -> x.fix().kind() == Fix.Kind.PATCH).count();
        check(rule + ": every patch for " + file + " is proved safe, and together they leave "
                        + after,
                r.count(FixTrials.Status.PROVED_SAFE) == patches
                        && r.count(FixTrials.Status.DEMOTED) == 0
                        && patched(file, r).equals(read(after)), patched(file, r));
    }

    private void clean(String rule, String file) throws IOException {
        List<String> lines = lines(findings(file, Settings.NONE));
        check(rule + ": " + file + " holds no finding", lines.isEmpty(), lines.toString());
    }

    // ---- the list of rules ------------------------------------------------------------------

    private void rulebook() {
        List<String> ids = new ArrayList<>();
        boolean inTable = true;
        int last = 0;

        for (Rule r : Rulebook.implemented()) {
            ids.add(r.info().id());
            inTable &= Rules.info(r.info().id()) == r.info() && r.info().number() != last;
            last = r.info().number();
        }

        check("the implemented rules are entries of the rule table, in its order",
                inTable && ids.equals(List.of("process-comment", "restating-comment",
                        "narration-comment", "section-decoration", "doc-restates-name",
                        "placeholder-remark", "empty-catch", "catch-without-cause",
                        "catch-returns-default", "catch-only-rethrows", "broad-throws-or-catch",
                        "redundant-guard", "thin-wrapper", "local-returned-at-once",
                        "duplicate-across-files", "duplicate-block",
                        "literal-only-repetition", "dispatch-ladder",
                        "wrapping-condition", "eroded-function", "stub",
                        "unused-function-or-import", "orphan-file", "console-output",
                        "ineffective-test", "no-blank-lines", "bare-operands",
                        "unbraced-body", "misplaced-function", "repeated-outer-name",
                        "package-qualified-name", "repeated-namespace-name")),
                ids.toString());
    }

    // ---- the word lists ---------------------------------------------------------------------

    private static String phrase(java.util.regex.Pattern list, String sentence) {
        Words.Phrase p = Words.phrase(list, sentence);
        return p == null ? null : p.text() + "@" + p.wordsBefore();
    }

    private void words() {
        check("words: a comment is cut into sentences at a full stop, a question mark or a"
                        + " semicolon, and not at a colon",
                Words.sentences("One thing. Two: still two; three?").equals(
                        List.of("One thing.", "Two: still two;", "three?")),
                Words.sentences("One thing. Two: still two; three?").toString());
        check("words: a phrase is found with the number of words before it",
                "used to be@3".equals(phrase(Words.HISTORY, "The queue here used to be a heap."))
                        && "as per the requirements".equals(Words.phrase(Words.PROMPT,
                        "Sorted as per the requirements.").text())
                        && "per the spec@1".equals(phrase(Words.PROMPT_WEAK, "Padded per the spec."))
                        && "Fixed the@0".equals(phrase(Words.HISTORY_WEAK, "Fixed the rounding.")),
                phrase(Words.HISTORY, "The queue here used to be a heap."));
        check("words: a phrase between quotation marks, or \"no longer needed\" after \"when\","
                        + " is not found",
                Words.phrase(Words.HISTORY, "The words \"was renamed\" are matched.") == null
                        && Words.phrase(Words.HISTORY, "Free it when it is no longer needed.") == null
                        && "is no longer needed@2".equals(phrase(Words.HISTORY,
                        "The cache is no longer needed.")),
                String.valueOf(phrase(Words.HISTORY, "Free it when it is no longer needed.")));
        check("words: \"previously\" tells history at the start of a sentence or before a past"
                        + " verb, and not before a participle that describes a thing",
                "previously had@2".equals(phrase(Words.HISTORY, "The loop previously had no bound."))
                        && "Previously@0".equals(phrase(Words.HISTORY, "Previously unbounded."))
                        && Words.phrase(Words.HISTORY, "Skip the previously visited nodes.") == null
                        && Words.phrase(Words.HISTORY, "A file was previously chosen.") == null,
                String.valueOf(phrase(Words.HISTORY, "The loop previously had no bound.")));
        check("words: \"the old code\" tells history, and \"the old code for Germany\" names a"
                        + " number",
                "old code@3".equals(phrase(Words.HISTORY, "Faster than the old code."))
                        && "original code@5".equals(phrase(Words.HISTORY,
                        "A no-op in the original code?"))
                        && Words.phrase(Words.HISTORY, "(old code for Germany)") == null
                        && Words.phrase(Words.HISTORY, "The old code of the port.") == null,
                String.valueOf(phrase(Words.HISTORY, "(old code for Germany)")));
        Words.Verb setting = Words.restatingVerb("Setting the flag");
        Words.Verb copies = Words.restatingVerb("Copies the list");
        check("words: a restating verb is known in its base form and in -s and -ing",
                setting != null && setting.base().equals("set") && setting.written().equals("Setting")
                        && copies != null && copies.base().equals("copy")
                        && Words.restatingVerb("initializing x").base().equals("initialize")
                        && Words.restatingVerb("Processes the queue").base().equals("process")
                        && Words.restatingVerb("Sorted list") == null
                        && Words.restatingVerb("The list") == null
                        && Words.restatingVerb("Set-up of the board") == null, "");
        check("words: a name gives its words, and two words are the same but for a final s or"
                        + " when one starts the other with four letters or more",
                Words.words("maxRetryCount, HTTP_server2").equals(
                        List.of("max", "retry", "count", "http", "server"))
                        && Words.sameWord("names", "name") && Words.sameWord("start", "starting")
                        && !Words.sameWord("for", "format") && !Words.sameWord("item", "time"),
                Words.words("maxRetryCount, HTTP_server2").toString());
    }

    // ---- rule 1 -----------------------------------------------------------------------------

    private void processComment() throws IOException {
        found("process-comment", "java/ProcessNotes.java", "java/ProcessNotes.after.txt",
                "6 process-comment PATCH 1.000", "8 process-comment ADVICE 1.000",
                "17 process-comment PATCH 1.000", "19 process-comment PATCH 1.000",
                "21 process-comment ADVICE 1.000", "23 process-comment PATCH 0.600",
                "28 process-comment PATCH 1.000");
        FixTrials.Result r = findings("java/ProcessNotes.java", Settings.NONE);
        Findings.Found first = r.findings().found().get(0);
        Findings.Found doc = r.findings().found().get(1);
        Findings.Found trailing = r.findings().found().get(4);
        check("process-comment: the reason names the phrase, and the fix says where the matter"
                        + " belongs",
                first.finding().why().equals("it refers to a prompt, a plan or a review"
                        + " (\"As per the requirements\")")
                        && first.fix().advice().equals("delete the comment; a reader of the code"
                        + " has no use for the process that produced it")
                        && doc.finding().why().equals("it tells the history of a change"
                        + " (\"It was previously\")") && doc.finding().toLine() == 12
                        && doc.fix().advice().startsWith("take the history out of the comment")
                        && trailing.finding().why().contains("\"review comments\"")
                        && r.findings().found().get(2).finding().function().isEmpty()
                        && r.findings().found().get(3).finding().function().equals("total"),
                first.finding().why() + " | " + doc.fix().advice());
        clean("process-comment", "java/ProcessNotesClean.java");
    }

    // ---- rule 2 -----------------------------------------------------------------------------

    private void restatingComment() throws IOException {
        found("restating-comment", "java/RestatingNotes.java", "java/RestatingNotes.after.txt",
                "12 restating-comment PATCH 1.000", "14 restating-comment PATCH 1.000",
                "16 restating-comment PATCH 1.000", "20 restating-comment PATCH 1.000",
                "24 restating-comment PATCH 0.500", "29 restating-comment PATCH 0.667",
                "31 restating-comment PATCH 1.000");
        FixTrials.Result r = findings("java/RestatingNotes.java", Settings.NONE);
        check("restating-comment: the reason lists the words that the statement holds",
                r.findings().found().get(2).finding().why().equals("it says what the statement"
                        + " below it does: 3 of its 3 words are in that statement (\"Check\","
                        + " item, empty)")
                        && r.findings().found().get(4).finding().why().contains("1 of its 2 words")
                        && r.findings().found().get(5).finding().why().endsWith("(\"Add\", name)"),
                r.findings().found().get(2).finding().why());
        clean("restating-comment", "java/RestatingNotesClean.java");

        Settings strict = new Settings(List.of(), List.of(), List.of(), "", List.of(),
                List.of(new Settings.RuleSetting("restating-comment", null,
                        Map.of("overlap", "0.6"))));
        Settings dense = new Settings(List.of(), List.of(), List.of(), "", List.of(),
                List.of(new Settings.RuleSetting("restating-comment", null,
                        Map.of("share", "0.5"))));
        Settings brief = new Settings(List.of(), List.of(), List.of(), "", List.of(),
                List.of(new Settings.RuleSetting("restating-comment", null,
                        Map.of("maxLength", "22"))));
        List<String> atSix = lines(findings("java/RestatingNotes.java", strict));
        List<String> atTwentyTwo = lines(findings("java/RestatingNotes.java", brief));
        check("restating-comment: the project file sets the share of words, the length and the"
                        + " share of code lines above which a file's findings are reported",
                atSix.size() == 6 && atSix.stream().noneMatch(s -> s.startsWith("24 "))
                        && lines(findings("java/RestatingNotes.java", dense)).isEmpty()
                        && atTwentyTwo.equals(List.of("12 restating-comment PATCH 1.000",
                        "14 restating-comment PATCH 1.000", "20 restating-comment PATCH 1.000",
                        "24 restating-comment PATCH 0.500", "29 restating-comment PATCH 0.667",
                        "31 restating-comment PATCH 1.000")), atSix + " " + atTwentyTwo);
    }

    // ---- rule 3 -----------------------------------------------------------------------------

    private void narrationComment() throws IOException {
        check("words: a step mark is \"Step 2:\", \"Then,\" or a number, and not a number with"
                        + " a fraction or \"Step 2 of the plan\"",
                Words.stepMark("Step 2: sort") == 8 && Words.stepMark("Step 2") == 6
                        && Words.stepMark("Then, sort") == 6 && Words.stepMark("3) sort") == 3
                        && Words.stepMark("2. sort") == 3 && Words.stepMark("2.5 is the limit") == 0
                        && Words.stepMark("Step 2 of the plan: sort") == 0
                        && Words.stepMark("First the rest") == 0,
                Words.stepMark("Step 2: sort") + " " + Words.stepMark("Then, sort"));
        found("narration-comment", "java/NarrationNotes.java", "java/NarrationNotes.after.txt",
                "6 narration-comment ADVICE 1.000", "11 narration-comment ADVICE 1.000",
                "16 narration-comment ADVICE 1.000", "20 narration-comment PATCH 1.000",
                "22 narration-comment PATCH 1.000", "24 narration-comment PATCH 0.600",
                "26 narration-comment PATCH 1.000");
        List<Findings.Found> f = findings("java/NarrationNotes.java", Settings.NONE)
                .findings().found();
        check("narration-comment: the reason quotes the opener or the step mark, and a step"
                        + " header names its function",
                f.get(0).finding().why().equals("it opens by narrating what the declaration is"
                        + " (\"This class\")")
                        && f.get(1).finding().why().contains("\"Helper method\"")
                        && f.get(2).finding().why().contains("\"It handles\"")
                        && f.get(2).finding().toLine() == 18
                        && f.get(3).finding().why().equals("it opens with the mark of a step"
                        + " (\"Step 1:\")") && f.get(3).finding().function().equals("run")
                        && f.get(5).finding().why().contains("\"Then,\"")
                        && f.get(6).finding().why().contains("\"3)\"")
                        && f.get(4).fix().advice().equals("delete the step mark")
                        && f.get(3).fix().advice().startsWith("take the step mark out"),
                f.get(0).finding().why() + " | " + f.get(3).finding().why());
        List<String> complex = lines(findings("java/NarrationNotesClean.java", Settings.NONE));
        check("narration-comment: java/NarrationNotesClean.java holds no finding but that its"
                        + " function of complexity 11 is eroded",
                complex.equals(List.of("23 eroded-function ADVICE 1.000")), complex.toString());

        String both = """
                class Both {
                    int count() {
                        // Step 2: Initialize the counter
                        int counter = 0;
                        return counter + 1;
                    }
                }
                """;
        FixTrials.Result r = findings("Both.java", both, Settings.NONE, Set.of());
        check("rules 2 and 3: a restating comment behind a step mark is found by both, and"
                        + " both patches are proved safe",
                lines(r).equals(List.of("3 narration-comment PATCH 1.000",
                        "3 restating-comment PATCH 1.000"))
                        && r.count(FixTrials.Status.PROVED_SAFE) == 2, lines(r).toString());
    }

    // ---- rule 4 -----------------------------------------------------------------------------

    private void sectionDecoration() throws IOException {
        found("section-decoration", "java/DecorationNotes.java", "java/DecorationNotes.after.txt",
                "3 section-decoration PATCH 1.000", "10 section-decoration PATCH 1.000",
                "15 section-decoration PATCH 1.000", "17 section-decoration PATCH 1.000",
                "22 section-decoration PATCH 1.000", "24 section-decoration PATCH 1.000",
                "27 section-decoration ADVICE 1.000");
        List<Findings.Found> f = findings("java/DecorationNotes.java", Settings.NONE)
                .findings().found();
        check("section-decoration: the reason tells a rule from a framed title, and a rule on"
                        + " the first or last line of a block comment gets advice",
                f.get(0).finding().why().equals("it frames a title with rules of dashes or like"
                        + " characters") && f.get(0).finding().toLine() == 5
                        && f.get(1).finding().why().equals("it frames or numbers a title")
                        && f.get(2).finding().why().equals("it is a rule of dashes or like"
                        + " characters and nothing else")
                        && f.get(4).finding().why().equals("it frames or numbers a title")
                        && f.get(6).fix().advice().contains("no patch is offered")
                        && f.get(6).finding().toLine() == 29,
                f.get(0).finding().why() + " | " + f.get(6).fix().advice());
        clean("section-decoration", "java/DecorationNotesClean.java");
    }

    // ---- rule 5 -----------------------------------------------------------------------------

    private void docRestatesName() throws IOException {
        found("doc-restates-name", "java/DocNotes.java", "java/DocNotes.after.txt",
                "3 doc-restates-name PATCH 1.000", "9 doc-restates-name PATCH 1.000",
                "18 doc-restates-name PATCH 0.500", "27 doc-restates-name ADVICE 0.500",
                "36 doc-restates-name PATCH 0.500");
        List<Findings.Found> f = findings("java/DocNotes.java", Settings.NONE).findings().found();
        check("doc-restates-name: the reason names the declaration or the tags that restate",
                f.get(0).finding().why().equals("it says only what the name Unit says")
                        && f.get(1).finding().why().equals("it says only what the name getName"
                        + " says, its tags included")
                        && f.get(1).finding().function().equals("getName")
                        && f.get(2).finding().why().equals("1 tag says only what the names say"
                        + " (@param strength)")
                        && f.get(3).finding().why().equals("its summary says only what the name"
                        + " move says")
                        && f.get(4).finding().why().equals("2 tags say only what the names say"
                        + " (@param loss, @return)"),
                f.get(1).finding().why() + " | " + f.get(4).finding().why());
        clean("doc-restates-name", "java/DocNotesClean.java");
        List<String> kept = lines(findings("java/DocNotes.java",
                option("doc-restates-name", "keepDocBlocks", "true")));
        check("doc-restates-name: with keepDocBlocks no block is deleted, and the tags still are",
                kept.equals(List.of("3 doc-restates-name ADVICE 1.000",
                        "9 doc-restates-name ADVICE 1.000", "18 doc-restates-name PATCH 0.500",
                        "27 doc-restates-name ADVICE 0.500", "36 doc-restates-name PATCH 0.500")),
                kept.toString());
    }

    // ---- rule 6 -----------------------------------------------------------------------------

    private void placeholderRemark() throws IOException {
        found("placeholder-remark", "java/PlaceholderNotes.java", "java/PlaceholderNotes.java",
                "5 placeholder-remark ADVICE 0.500", "9 placeholder-remark ADVICE 1.000",
                "13 placeholder-remark ADVICE 1.000", "18 placeholder-remark ADVICE 0.500",
                "22 placeholder-remark ADVICE 1.000");
        Set<Dep> users = Set.of(new Dep("a/One.java", "java/PlaceholderNotes.java"),
                new Dep("a/Two.java", "java/PlaceholderNotes.java"),
                new Dep("a/One.java", "a/Two.java"));
        List<Findings.Found> f = findings("java/PlaceholderNotes.java",
                read("java/PlaceholderNotes.java"), Settings.NONE, users).findings().found();
        check("placeholder-remark: the reason quotes the phrase or the mark, and the advice"
                        + " gives the number of files that depend on the file",
                f.get(0).finding().why().equals("it marks work left to do and cites no ticket"
                        + " (\"TODO\")")
                        && f.get(1).finding().why().equals("it says that the code is not finished"
                        + " (\"For now\")")
                        && f.get(2).finding().why().contains("\"In a real implementation\"")
                        && f.get(2).finding().toLine() == 16
                        && f.get(3).finding().why().contains("\"FIXME\"")
                        && f.get(4).finding().why().contains("\"is a placeholder\"")
                        && f.get(0).fix().advice().endsWith("; 2 files depend on this file")
                        && findings("java/PlaceholderNotes.java", Settings.NONE).findings().found()
                        .get(0).fix().advice().endsWith("; 0 files depend on this file"),
                f.get(1).finding().why() + " | " + f.get(0).fix().advice());
        clean("placeholder-remark", "java/PlaceholderNotesClean.java");
    }

    // ---- the rules on C++ -------------------------------------------------------------------

    private void cpp() throws IOException {
        found("rules 3 to 6", "cpp/comments8.cpp", "cpp/comments8.after.txt",
                "5 section-decoration PATCH 1.000", "9 doc-restates-name PATCH 1.000",
                "12 narration-comment PATCH 1.000", "16 doc-restates-name PATCH 0.500",
                "21 placeholder-remark ADVICE 0.500");
        found("rules 1 and 2", "cpp/comments7.cpp", "cpp/comments7.after.txt",
                "1 process-comment PATCH 1.000", "6 restating-comment PATCH 1.000",
                "8 restating-comment PATCH 1.000", "10 process-comment PATCH 1.000",
                "12 restating-comment PATCH 1.000");
    }

    // ---- rules 7 to 12 and 14 ---------------------------------------------------------------

    /** The findings of a fixture whose patches change code, and the text they leave. */
    private List<Findings.Found> tried(String rules, String file, String after,
                                       String... expected) throws IOException {
        FixTrials.Result r = findings(file, Settings.NONE);
        List<String> lines = lines(r);
        check(rules + ": " + file + " holds the findings worked out by hand",
                lines.equals(List.of(expected)), lines.toString());
        check(rules + ": no patch for " + file + " fails its trial, and together they leave "
                        + after,
                r.count(FixTrials.Status.DEMOTED) == 0 && patched(file, r).equals(read(after)),
                patched(file, r));
        return r.findings().found();
    }

    private void stageTwo() throws IOException {
        List<Findings.Found> f = tried("rules 7 to 11", "java/CatchNotes.java",
                "java/CatchNotes.after.txt", "12 empty-catch ADVICE 1.000",
                "19 catch-without-cause ADVICE 1.000", "27 catch-without-cause PATCH 1.000",
                "35 catch-returns-default ADVICE 1.000", "44 catch-only-rethrows PATCH 1.000",
                "49 broad-throws-or-catch ADVICE 1.000", "55 broad-throws-or-catch ADVICE 1.000");
        check("rules 7 to 11: each reason says what the catch does, and the advice for a broad"
                        + " throws or catch lists the failures found by name",
                f.get(0).finding().why().equals("the catch of IOException has no statement, so"
                        + " the failure leaves no trace")
                        && f.get(1).finding().why().startsWith("the catch only writes to the"
                        + " console")
                        && f.get(2).finding().why().startsWith("the catch only logs a message")
                        && f.get(2).fix().advice().equals("give the caught failure to the logger"
                        + " as the last argument")
                        && f.get(3).finding().why().startsWith("the catch returns null and"
                        + " reports nothing")
                        && f.get(4).finding().why().equals("the catch only throws what it"
                        + " caught, so the try does nothing")
                        && f.get(5).fix().advice().equals("declare the failures that the code"
                        + " can raise: by name, aji found IOException, IllegalStateException"
                        + " (the list may be incomplete)")
                        && f.get(5).finding().function().equals("broad")
                        && f.get(6).finding().why().equals("it catches Exception, and its body"
                        + " neither throws nor names what it caught")
                        && f.get(6).fix().advice().startsWith("catch the failures that the code"
                        + " can raise: by name, aji found IOException "),
                f.get(5).fix().advice() + " | " + f.get(6).fix().advice());
        List<Findings.Found> g = tried("rules 12 and 14", "java/GuardNotes.java",
                "java/GuardNotes.after.txt", "10 redundant-guard PATCH 1.000",
                "18 redundant-guard PATCH 1.000", "27 local-returned-at-once PATCH 1.000",
                "27 redundant-guard PATCH 1.000", "32 local-returned-at-once PATCH 1.000");
        check("rules 12 and 14: each reason names the variable and why the test, the cast or"
                        + " the local is not needed",
                g.get(0).finding().why().equals("names was assigned from new in the statement"
                        + " before, so it is not null")
                        && g.get(1).finding().why().equals("the loop over names does nothing"
                        + " when it is empty, so the test is not needed")
                        && g.get(3).finding().why().equals("text is declared as String in this"
                        + " function, so the cast to that type does nothing")
                        && g.get(4).finding().why().equals("twice is declared and returned in"
                        + " the next statement, and named nowhere else")
                        && g.get(4).finding().toLine() == 33,
                g.get(0).finding().why() + " | " + g.get(3).finding().why());
        clean("rules 7 to 12 and 14", "java/StageTwoClean.java");
        tried("rules 7 to 12 on C++", "cpp/catches11.cpp", "cpp/catches11.after.txt",
                "7 broad-throws-or-catch ADVICE 1.000", "7 empty-catch ADVICE 1.000",
                "12 catch-only-rethrows PATCH 1.000", "15 redundant-guard PATCH 1.000",
                "19 catch-returns-default ADVICE 1.000");
    }

    // ---- rules 13, 15, 16, 17 and 20: wrappers, copies and eroded functions ------------------

    /** What the implemented rules find in several Java texts, each file in the layer given. */
    private static Findings across(Map<String, String> texts, Map<String, Integer> layers,
                                   Set<Dep> deps) {
        Lexer.Dialect d = Lexer.Dialect.JAVA;
        List<SourceFile> sources = new ArrayList<>();
        List<FileNode> nodes = new ArrayList<>();
        texts.forEach((file, text) -> {
            sources.add(SourceFile.of(file, text, d, false, false, false, false));
            nodes.add(new FileNode(file, layers.get(file)));
        });
        Rule.Context context = new Rule.Context(new SystemModel("fixture", nodes, deps),
                new Corpus(d, sources), Map.of(), Provenance.none(""), null);
        return Engine.run(context, together(Engine.enabled(Rulebook.implemented(),
                Settings.NONE, d, null)));
    }

    /** The findings of one rule. */
    private static List<Findings.Found> of(List<Findings.Found> found, String rule) {
        return found.stream().filter(x -> x.finding().rule().equals(rule)).toList();
    }

    private void stageThree() throws IOException {
        String notes = "java/StructureNotes.java";
        FixTrials.Result r = findings(notes, Settings.NONE);
        List<String> lines = lines(r);
        check("rules 13, 16, 17 and 20: " + notes + " holds the findings worked out by hand",
                lines.equals(List.of("16 thin-wrapper MOVE 1.000",
                        "25 literal-only-repetition ADVICE 1.000",
                        "32 eroded-function MOVE 1.000", "72 duplicate-block ADVICE 1.000")),
                lines.toString());
        List<Findings.Found> all = r.findings().found();
        Findings.Found wrapper = of(all, "thin-wrapper").get(0);
        check("thin-wrapper: the reason names the inner function, and the move is to inline the"
                        + " wrapper, which takes its 3 code lines away",
                wrapper.finding().why().equals("it only passes its 2 parameters to sum")
                        && wrapper.fix().advice().equals("let the callers call sum and delete"
                        + " total")
                        && wrapper.fix().move().kind() == Move.Kind.INLINE
                        && wrapper.fix().move().delta().text().lines() == -3
                        && wrapper.fix().move().delta().addDeps().isEmpty(),
                wrapper.finding().why() + " | " + wrapper.fix().advice());
        Findings.Found table = of(all, "literal-only-repetition").get(0);
        String rows = "the table, one row for each statement:\n  \"ale\", 3\n  \"bread\", 2\n"
                + "  \"cheese\", 7\n  \"dates\", 5\n  \"eggs\", 4\n"
                + "the statement of the loop, with S for a string and 0 for a number of the"
                + " row:\n  prices . put ( S , 0 ) ;\n";
        check("literal-only-repetition: the five statements of lines 25 to 29 are one finding,"
                        + " and the sketch is the table of their literals and the one statement",
                table.finding().toLine() == 29 && table.finding().function().equals("fill")
                        && table.finding().why().equals("5 statements in a row differ only in"
                        + " their literals") && table.fix().sketch().equals(rows),
                table.fix().sketch());
        Findings.Found eroded = of(all, "eroded-function").get(0);
        Move.TextChange cut = eroded.fix().move().delta().text();
        check("eroded-function: grade has complexity 12 in 22 code lines; the two runs that can"
                        + " be cut out are ranked, each with its complexity, what it leaves and"
                        + " what it takes; the first takes the function out of the eroded mass",
                eroded.finding().why().equals("its cyclomatic complexity is 12, above 10, in 22"
                        + " code lines")
                        && eroded.fix().advice().equals("extract a function from one of these"
                        + " runs of statements, the best first: lines 33 to 41 (complexity 6,"
                        + " leaving 7; takes marks); lines 43 to 51 (complexity 7, leaving 6;"
                        + " takes bonus, scaled)")
                        && eroded.fix().move().kind() == Move.Kind.EXTRACT
                        && cut.lines() == 3
                        && Math.abs(cut.erodedMass() + 12 * Math.sqrt(22)) < 1e-9
                        && Math.abs(cut.mass() - (6 * Math.sqrt(11) + 7 * Math.sqrt(14)
                        - 12 * Math.sqrt(22))) < 1e-9,
                eroded.finding().why() + " | " + eroded.fix().advice() + " | " + cut);
        check("eroded-function: the candidates are ranked by the Kulczynski distance of"
                        + " Silva, Terra and Valente: 1 less the mean of the shares of each"
                        + " set that the other holds; lines 33 to 41 score 2/3 on their"
                        + " variables against 5/8 for lines 33 to 42",
                Math.abs(aji.slop.rules.ErodedFunction.distance(Set.of("best", "m", "marks"),
                        Set.of("scaled", "best", "bonus")) - 2.0 / 3) < 1e-12
                        && aji.slop.rules.ErodedFunction.distance(Set.of("best", "m", "marks",
                        "scaled"), Set.of("bonus", "scaled")) == 0.625
                        && aji.slop.rules.ErodedFunction.distance(Set.of(), Set.of()) == 1.0
                        && aji.slop.rules.ErodedFunction.distance(Set.of("a"), Set.of("a")) == 0.0,
                "");
        Findings.Found block = of(all, "duplicate-block").get(0);
        String one = "one function for lines 56 to 66 and lines 72 to 82\n"
                + "one parameter for each place where the copies differ:\n"
                + "  \"north\" at line 57, \"south\" at line 73\n"
                + "  12 at line 58, 20 at line 74\n";
        check("duplicate-block: the eleven lines 72 to 82 repeat lines 56 to 66; both count as"
                        + " duplicated, 22 lines; the sketch names the two literals that differ",
                block.finding().toLine() == 82 && block.finding().function().equals("south")
                        && block.finding().why().equals("these 11 code lines repeat lines 56 to"
                        + " 66, literals aside") && block.fix().sketch().equals(one)
                        && r.findings().duplicateLines().get(notes).cardinality() == 22
                        && r.findings().duplicateLines().get(notes).get(56)
                        && !r.findings().duplicateLines().get(notes).get(67),
                block.finding().why() + " | " + block.fix().sketch() + " | "
                        + r.findings().duplicateLines());
        clean("rules 13, 16, 17 and 20", "java/StageThreeClean.java");

        String clean = "java/StageThreeClean.java";
        List<String> nine = lines(findings(clean, option("eroded-function", "complexity", "9")));
        aji.style.Tally many = new aji.style.Tally();
        many.add(aji.style.Feature.COMPLEX_FUNCTIONS, 20, 100);
        aji.style.Tally few = new aji.style.Tally();
        few.add(aji.style.Feature.COMPLEX_FUNCTIONS, 4, 100);
        List<String> ordinary = lines(findings(notes, read(notes), Settings.NONE, Set.of(), many));
        List<String> rare = lines(findings(notes, read(notes), Settings.NONE, Set.of(), few));
        check("eroded-function: with the limit set to 9 the function of complexity 10 is found;"
                        + " where a fifth of the author's own functions are above the limit the"
                        + " rule gives way, and where 4 in 100 are it does not",
                nine.equals(List.of("61 eroded-function MOVE 1.000"))
                        && ordinary.stream().noneMatch(x -> x.contains("eroded-function"))
                        && rare.contains("32 eroded-function MOVE 1.000"),
                nine + " | " + ordinary + " | " + rare);

        List<String> cpp = lines(findings("cpp/structure12.cpp", Settings.NONE));
        check("rules 13, 17 and 20 on C++: cpp/structure12.cpp holds the findings worked out by"
                        + " hand; the call operator, the maker of an object and the call on a"
                        + " part are left alone",
                cpp.equals(List.of("13 thin-wrapper MOVE 1.000", "18 thin-wrapper MOVE 1.000",
                        "44 literal-only-repetition ADVICE 1.000",
                        "51 eroded-function ADVICE 1.000")), cpp.toString());
        Findings.Found heavy = of(findings("cpp/structure12.cpp", Settings.NONE).findings()
                .found(), "eroded-function").get(0);
        check("eroded-function: where every statement returns, the advice names the heaviest"
                        + " statement",
                heavy.fix().advice().endsWith("; its heaviest statement is at lines 53 to 55,"
                        + " with 3 of its 10 decisions"), heavy.fix().advice());

        // Rule 13 across files: the callers of the wrapper come to depend on the inner file.
        Map<String, String> three = new java.util.LinkedHashMap<>();
        three.put("W.java", "class W {\n    static int area(int w, int h) {\n"
                + "        return H.multiply(w, h);\n    }\n}\n");
        three.put("H.java", "class H {\n    static int multiply(int a, int b) {\n"
                + "        return a * b;\n    }\n}\n");
        three.put("U.java", "class U {\n    int use() {\n        return W.area(2, 3);\n"
                + "    }\n}\n");
        Set<Dep> uses = Set.of(new Dep("U.java", "W.java"), new Dep("W.java", "H.java"));
        List<Findings.Found> down = of(across(three, Map.of("U.java", 3, "W.java", 2, "H.java",
                1), uses).found(), "thin-wrapper");
        List<Findings.Found> up = of(across(three, Map.of("U.java", 1, "W.java", 2, "H.java",
                3), uses).found(), "thin-wrapper");
        check("thin-wrapper: the file that calls the wrapper gains the dependency on the file"
                        + " of the inner function; where that would point to a lower layer the"
                        + " wrapper is an interface and is not reported",
                down.size() == 1 && down.get(0).finding().file().equals("W.java")
                        && down.get(0).finding().fromLine() == 2
                        && down.get(0).fix().move().delta().addDeps().equals(List.of(
                        new Dep("U.java", "H.java")))
                        && down.get(0).fix().advice().equals("let the callers call multiply and"
                        + " delete area; 1 file gains a dependency on H.java") && up.isEmpty(),
                down.size() + " | " + (down.isEmpty() ? "" : down.get(0).fix().advice()) + " | "
                        + up.size());

        // Rule 15: the same function in two files, and where the one copy should be.
        String a = "java/CopyA.java";
        String b = "java/CopyB.java";
        String c = "java/CopyC.java";
        Map<String, String> two = new java.util.LinkedHashMap<>();
        two.put(a, read(a));
        two.put(b, read(b));
        Findings level = across(two, Map.of(a, 1, b, 1), Set.of());
        List<Findings.Found> copies = of(level.found(), "duplicate-across-files");
        Findings.Found copy = copies.isEmpty() ? null : copies.get(0);
        check("duplicate-across-files: glue of CopyB is join of CopyA with other names, 85"
                        + " tokens; the function too short and the one with another operator"
                        + " are not found; the 11 lines of each copy count as duplicated",
                copies.size() == 1 && level.found().size() == 1
                        && copy.finding().file().equals(b) && copy.finding().fromLine() == 14
                        && copy.finding().toLine() == 24
                        && copy.finding().why().equals("its body is the same as that of join at"
                        + " java/CopyA.java:10, once literals and local names are set aside (85"
                        + " tokens)")
                        && level.duplicateLines().get(a).cardinality() == 11
                        && level.duplicateLines().get(b).cardinality() == 11,
                level.found().size() + " | " + (copy == null ? "" : copy.finding().why()) + " | "
                        + level.duplicateLines());
        Move merge = copy == null ? null : copy.fix().move();
        check("duplicate-across-files: with both files in one layer and no dependency between"
                        + " them, CopyB uses the copy of CopyA: it gains that dependency, loses"
                        + " its 11 lines, and no line stays duplicated; the advice names the"
                        + " field that becomes a parameter",
                merge != null && merge.kind() == Move.Kind.MERGE && merge.file().equals(b)
                        && merge.target().equals(a)
                        && merge.delta().addDeps().equals(List.of(new Dep(b, a)))
                        && merge.delta().text().lines() == -11
                        && merge.delta().text().duplicateLines() == -22
                        && copy.fix().advice().equals("the two are members of CopyB and of"
                        + " CopyA: give both one function, in a base they share or as a helper;"
                        + " as to the files, use the copy in java/CopyA.java and delete this"
                        + " one; the copy uses without declaring: limit; each of these that is"
                        + " a field of its class becomes a parameter"),
                copy == null ? "" : copy.fix().advice() + " | " + merge.delta());
        String scan = "class P {\n    int total;\n\n    int scan(int[] values) {\n"
                + "        int n = 0;\n        for (int i = 0; i < values.length; i++) {\n"
                + "            if (values[i] > 10) {\n                n += values[i];\n"
                + "            } else {\n                n -= 1;\n            }\n        }\n"
                + "        total = n;\n        return n * 2 + values.length;\n    }\n}\n";
        Map<String, String> pq = new java.util.LinkedHashMap<>();
        pq.put("P.java", scan);
        pq.put("Q.java", scan.replace("class P", "class Q").replace("> 10", "> 20")
                .replace("values", "marks").replace(" n ", " sum ").replace("n +=", "sum +=")
                .replace("n -=", "sum -=").replace("= n;", "= sum;"));
        List<Findings.Found> twins = of(across(pq, Map.of("P.java", 1, "Q.java", 1), Set.of())
                .found(), "duplicate-across-files");
        check("duplicate-across-files: the fix counts the literals at which the copies differ,"
                        + " which become parameters, and names a field that the copy assigns,"
                        + " which cannot be passed as one",
                twins.size() == 1 && twins.get(0).fix().advice().endsWith("use the copy in"
                        + " P.java and delete this one; the copies differ in 1 literal, which"
                        + " becomes a parameter; the copy uses without declaring: total; each"
                        + " of these that is a field of its class becomes a parameter, but"
                        + " total is assigned, and a field that is assigned cannot be passed"
                        + " so"),
                twins.isEmpty() ? "none" : twins.get(0).fix().advice());
        Findings.Found below = of(across(two, Map.of(a, 2, b, 1), Set.of()).found(),
                "duplicate-across-files").get(0);
        two.put(c, "class CopyC {\n}\n");
        Findings.Found knot = of(across(two, Map.of(a, 1, b, 1, c, 1), Set.of(new Dep(a, b),
                new Dep(b, a), new Dep(a, c), new Dep(b, c))).found(),
                "duplicate-across-files").get(0);
        check("duplicate-across-files: where CopyB is in the layer above, CopyA uses the copy of"
                        + " CopyB; where each already reaches the other, the function goes to"
                        + " the file both depend on, and the model is left as it is",
                below.fix().advice().contains("keep this copy and let java/CopyA.java use it")
                        && below.fix().move().delta().addDeps().equals(List.of(new Dep(a, b)))
                        && knot.fix().advice().contains("move the function to java/CopyC.java,"
                        + " which both files already depend on")
                        && knot.fix().move().delta().addDeps().isEmpty(),
                below.fix().advice() + " | " + knot.fix().advice());
    }

    // ---- rules 18, 19 and 21 to 25: ladders, nesting, unfinished code and tests -------------

    /**
     * What every implemented rule finds in a small project.
     *
     * @param texts the files, production and test, each with its text
     * @param tests the files among them that are tests
     * @param deps  the dependencies; those from a test are kept apart, as the model does
     */
    private static Findings project(Map<String, String> texts, Set<String> tests, Set<Dep> deps) {
        Lexer.Dialect d = Lexer.Dialect.JAVA;
        List<SourceFile> sources = new ArrayList<>();
        List<FileNode> nodes = new ArrayList<>();
        texts.forEach((file, text) -> {
            sources.add(SourceFile.of(file, text, d, tests.contains(file), false, false, false));
            if (!tests.contains(file)) {
                nodes.add(new FileNode(file, 1));
            }
        });
        Set<Dep> production = new java.util.LinkedHashSet<>();
        Set<Dep> fromTests = new java.util.LinkedHashSet<>();
        deps.forEach(x -> (tests.contains(x.from()) ? fromTests : production).add(x));
        SystemModel model = new SystemModel("fixture", nodes, production, Map.of(),
                List.copyOf(tests), fromTests);
        Rule.Context context = new Rule.Context(model, new Corpus(d, sources), Map.of(),
                Provenance.none(""), null);
        return Engine.run(context, Engine.enabled(Rulebook.implemented(), Settings.NONE, d, null));
    }

    private void stageFour() throws IOException {
        FixTrials.Result ladders = findings("java/LadderNotes.java", Settings.NONE);
        List<String> rungs = lines(ladders);
        check("dispatch-ladder: java/LadderNotes.java holds the findings worked out by hand;"
                        + " three branches, and branches that test different things, are no"
                        + " ladder",
                rungs.equals(List.of("15 dispatch-ladder ADVICE 1.000",
                        "29 dispatch-ladder ADVICE 1.000", "45 dispatch-ladder ADVICE 1.000")),
                rungs.toString());
        List<Findings.Found> l = ladders.findings().found();
        check("dispatch-ladder: a ladder of comparisons gets the sketch of a switch, with the"
                        + " constants of each branch and the else as its default; a ladder of"
                        + " type tests gets the types in order",
                l.size() == 3 && l.get(0).finding().why().equals("4 branches in a row compare"
                        + " state with constants") && l.get(0).finding().toLine() == 25
                        && l.get(0).fix().sketch().equals("switch (state) {\n"
                        + "    case OPEN:    the branch at line 15\n"
                        + "    case SHUT: case LOCKED:    the branch at line 17\n"
                        + "    case AJAR:    the branch at line 19\n"
                        + "    case 9:    the branch at line 21\n"
                        + "    default:    the else that ends at line 25\n}\n")
                        && l.get(1).finding().why().equals("4 branches in a row test the type"
                        + " of shape") && l.get(1).finding().toLine() == 40
                        && l.get(1).fix().advice().equals("give the tested types one function"
                        + " that does what each branch does, and call it on shape")
                        && l.get(1).fix().sketch().equals("the types tested, in the order of the"
                        + " branches:\n  Circle    the branch at line 29\n"
                        + "  Square    the branch at line 32\n  Strip    the branch at line 35\n"
                        + "  Dot    the branch at line 38\n")
                        && l.get(2).finding().why().equals("4 branches in a row compare key"
                        + " with constants")
                        && l.get(2).fix().sketch().startsWith("switch (key) {\n    case \"a\":"),
                l.size() < 3 ? "" : l.get(0).fix().sketch() + " | " + l.get(1).fix().sketch()
                        + " | " + l.get(1).fix().advice());
        String strings = "void f(const std::string& key) {\n  if (key == \"a\") {\n    one();\n"
                + "  } else if (key == \"b\") {\n    two();\n  } else if (key == \"c\") {\n"
                + "    three();\n  } else if (key == \"d\") {\n    four();\n  }\n}\n";
        List<String> cppStrings = lines(findings("ladder.cpp", strings, Settings.NONE, Set.of()));
        List<String> cppKinds = lines(findings("ladder.cpp", strings.replace("\"a\"", "Kind::A")
                .replace("\"b\"", "Kind::B").replace("\"c\"", "Kind::C")
                .replace("\"d\"", "Kind::D"), Settings.NONE, Set.of()));
        check("dispatch-ladder: in C++ a ladder of strings is left alone, since no switch takes"
                        + " a string, and a ladder of scoped constants is found",
                cppStrings.isEmpty() && cppKinds.equals(List.of("2 dispatch-ladder ADVICE"
                        + " 1.000")), cppStrings + " | " + cppKinds);

        List<Findings.Found> n = tried("wrapping-condition", "java/NestingNotes.java",
                "java/NestingNotes.after.txt", "15 wrapping-condition PATCH 1.000",
                "31 wrapping-condition PATCH 1.000", "86 wrapping-condition PATCH 1.000",
                "100 wrapping-condition PATCH 1.000", "114 wrapping-condition PATCH 1.000");
        check("wrapping-condition: the reason gives the number of conditions and the depth; a"
                        + " function that returns a value, an if with an else and a function"
                        + " nested three deep are left alone",
                n.get(0).finding().why().equals("the rest of the function stands inside 2"
                        + " conditions that have no else, in a function nested 5 deep")
                        && n.get(0).finding().toLine() == 26
                        && n.get(1).finding().why().equals("the rest of the function stands"
                        + " inside 1 condition that has no else, in a function nested 4 deep")
                        && n.get(1).fix().advice().equals("turn the condition round and return"
                        + " early, so that the block stands at the level of the function"),
                n.get(0).finding().why() + " | " + n.get(1).finding().why());

        List<Findings.Found> u = tried("rules 21, 22 and 24", "java/UnfinishedNotes.java",
                "java/UnfinishedNotes.after.txt", "4 unused-function-or-import PATCH 1.000",
                "6 unused-function-or-import PATCH 1.000", "17 stub PATCH 1.000",
                "22 stub PATCH 1.000", "25 stub ADVICE 1.000",
                "28 unused-function-or-import PATCH 1.000", "37 console-output PATCH 1.000",
                "45 console-output ADVICE 1.000");
        check("rules 21, 22 and 24: each reason says what was found; a stub that its file calls"
                        + " gets advice, and output whose arguments call something gets advice",
                u.get(0).finding().why().equals("the file names HashMap in no code and no"
                        + " comment")
                        && u.get(1).finding().why().equals("the file has this import already,"
                        + " at line 5")
                        && u.get(2).finding().why().equals("its body only says that it is not"
                        + " implemented")
                        && u.get(3).finding().why().equals("its body is empty and says nothing"
                        + " about why")
                        && u.get(4).fix().advice().equals("write the body, or delete the"
                        + " function and what calls it; its own file names it 1 more time")
                        && u.get(5).finding().why().equals("only this file can call it, and the"
                        + " file names it nowhere else")
                        && u.get(6).finding().why().equals("2 statements write to the console,"
                        + " in a file that has no main function")
                        && u.get(6).finding().toLine() == 38
                        && u.get(7).fix().advice().equals("write it through the logger of the"
                        + " project, or take it out"),
                u.get(4).fix().advice() + " | " + u.get(6).finding().why());
        clean("rules 21, 22 and 24", "java/StageFourClean.java");
        tried("rules 21, 22 and 24 on C++", "cpp/unfinished13.cpp", "cpp/unfinished13.after.txt",
                "4 unused-function-or-import PATCH 1.000",
                "8 unused-function-or-import PATCH 1.000",
                "19 unused-function-or-import PATCH 1.000", "24 stub ADVICE 1.000",
                "34 console-output PATCH 1.000");

        List<Findings.Found> t = tried("ineffective-test", "java/NotesTest.java",
                "java/NotesTest.after.txt", "11 ineffective-test ADVICE 1.000",
                "19 ineffective-test PATCH 1.000", "21 ineffective-test PATCH 1.000");
        check("ineffective-test: a test that calls a function of its file that asserts, one"
                        + " that is declared to expect a failure, and an assertion that fails"
                        + " on purpose are left alone",
                t.get(0).finding().why().equals("the test calls no assertion, and no function"
                        + " of its file that holds one") && t.get(0).finding().function()
                        .equals("runs")
                        && t.get(1).finding().why().equals("the assertion compares literals, so"
                        + " it says nothing about the code"),
                t.get(0).finding().why() + " | " + t.get(0).finding().function());

        // A small project: what nothing uses, a variant by name, and a test that asserts nothing.
        Map<String, String> p = new java.util.LinkedHashMap<>();
        p.put("A.java", "class A {\n    int f() {\n        return new Board().g() + new D().d();\n"
                + "    }\n}\n");
        p.put("Board.java", "class Board {\n    int g() {\n        return 1;\n    }\n\n    int k() {\n"
                + "        return 2;\n    }\n}\n");
        p.put("BoardNew.java", "class BoardNew {\n    int g() {\n        return 3;\n    }\n\n"
                + "    int k() {\n        return 4;\n    }\n}\n");
        p.put("C.java", "class C {\n    int h() {\n        return 5;\n    }\n}\n");
        p.put("D.java", "class D {\n    int d() {\n        return 6;\n    }\n}\n");
        p.put("E.java", "class E {\n    int e() {\n        return 7;\n    }\n}\n");
        p.put("M.java", "class M {\n    public static void main(String[] args) {\n"
                + "        new A().f();\n    }\n}\n");
        p.put("ETest.java", "class ETest {\n    @Test\n    void runs() {\n"
                + "        new E().e();\n        new D().d();\n    }\n}\n");
        Findings small = project(p, Set.of("ETest.java"), Set.of(new Dep("A.java", "Board.java"),
                new Dep("A.java", "D.java"), new Dep("M.java", "A.java"),
                new Dep("ETest.java", "E.java"), new Dep("ETest.java", "D.java")));
        List<Findings.Found> orphans = of(small.found(), "orphan-file");
        List<String> where = new ArrayList<>();
        orphans.forEach(x -> where.add(x.finding().file() + " " + x.fix().kind()));
        check("orphan-file: C and BoardNew have no user; A, Board and D are used, E is used by a test"
                        + " alone, and M declares main; BoardNew is also a variant of Board by its name",
                where.equals(List.of("BoardNew.java MOVE", "BoardNew.java ADVICE", "C.java MOVE")),
                where.toString());
        Findings.Found gone = orphans.isEmpty() ? null : orphans.get(orphans.size() - 1);
        check("orphan-file: the move deletes the file from the model and takes its 5 code"
                        + " lines away; the advice for the variant says which of the two has"
                        + " users and what they share",
                gone != null && orphans.size() == 3
                        && gone.fix().move().kind() == Move.Kind.DELETE
                        && gone.fix().move().delta().removeFiles().equals(List.of("C.java"))
                        && gone.fix().move().delta().text().lines() == -5
                        && orphans.get(1).finding().why().equals("its name is that of Board.java"
                        + " with a word added, and the two declare 2 functions of the same name")
                        && orphans.get(1).fix().advice().equals("keep one of the two: 0 files"
                        + " depend on this one and 1 on Board.java; they share g, k"),
                orphans.size() < 3 ? "" : orphans.get(1).finding().why() + " | "
                        + orphans.get(1).fix().advice());
        List<Findings.Found> idle = of(small.found(), "ineffective-test");
        check("ineffective-test: with the dependencies of the test file known, the fix is a"
                        + " move that names the production files it depends on, the most used"
                        + " first",
                idle.size() == 1 && idle.get(0).fix().kind() == Fix.Kind.MOVE
                        && idle.get(0).fix().move().kind() == Move.Kind.TEST
                        && idle.get(0).fix().move().file().equals("D.java")
                        && idle.get(0).fix().advice().equals("assert what the test is to"
                        + " establish; its file depends on D.java, E.java"),
                idle.isEmpty() ? "" : idle.get(0).fix().advice());
    }

    // ---- rules 26 and 27: the author's style -------------------------------------------------

    /** The findings of a fixture with one rule of style made to run, and its patched text. */
    private void styled(String rule, String file, String after, FixTrials.Status status,
                        String... expected) throws IOException {
        FixTrials.Result r = findings(file, option(rule, "always", "true"));
        List<String> lines = lines(r);
        check(rule + ": " + file + " holds the findings worked out by hand",
                lines.equals(List.of(expected)), lines.toString());
        long patches = r.findings().found().stream()
                .filter(x -> x.fix().kind() == Fix.Kind.PATCH).count();
        check(rule + ": every patch for " + file + (status == FixTrials.Status.PROVED_SAFE
                        ? " is proved safe" : " passes its trial on tokens")
                        + ", and together they leave " + after,
                r.count(status) == patches && r.count(FixTrials.Status.DEMOTED) == 0
                        && patched(file, r).equals(read(after)), patched(file, r));
    }

    private void styleRules() throws IOException {
        styled("no-blank-lines", "java/BlankNotes.java", "java/BlankNotes.after.txt",
                FixTrials.Status.PROVED_SAFE, "7 no-blank-lines PATCH 1.000",
                "19 no-blank-lines ADVICE 1.000");
        List<Findings.Found> blank = findings("java/BlankNotes.java",
                option("no-blank-lines", "always", "true")).findings().found();
        check("no-blank-lines: the reason gives the code lines, and the patch says how many"
                        + " places it finds",
                blank.get(0).finding().why().equals("its 10 code lines have no blank line"
                        + " between them") && blank.get(0).finding().function().equals("total")
                        && blank.get(0).fix().advice().equals("put a blank line where a phase"
                        + " begins: 2 places") && blank.get(0).fix().edits().size() == 2
                        && blank.get(1).finding().why().startsWith("its 8 code lines"),
                blank.get(0).finding().why() + " | " + blank.get(0).fix().advice());

        aji.style.Tally habit = new aji.style.Tally();
        habit.add(aji.style.Feature.FUNCTIONS_WITH_BLANK, 70, 100);
        aji.style.Tally bare20 = new aji.style.Tally();
        bare20.add(aji.style.Feature.PARENTHESIZED_OPERANDS, 20, 100);
        aji.style.Tally none = new aji.style.Tally();
        none.add(aji.style.Feature.FUNCTIONS_WITH_BLANK, 40, 100);
        aji.style.Tally few = new aji.style.Tally();
        few.add(aji.style.Feature.FUNCTIONS_WITH_BLANK, 20, 20);
        String text = read("java/BlankNotes.java");
        check("rules of style: one runs when the baseline shows the habit in at least half of"
                        + " 30 cases or more, and not otherwise; without a baseline neither runs",
                lines(findings("java/BlankNotes.java", text, Settings.NONE, Set.of(), habit))
                        .equals(List.of("7 no-blank-lines PATCH 1.000",
                                "19 no-blank-lines ADVICE 1.000"))
                        && lines(findings("java/BlankNotes.java", text, Settings.NONE, Set.of(),
                        none)).isEmpty()
                        && lines(findings("java/BlankNotes.java", text, Settings.NONE, Set.of(),
                        few)).isEmpty()
                        && lines(findings("java/OperandNotes.java", read("java/OperandNotes.java"),
                        Settings.NONE, Set.of(), bare20)).isEmpty()
                        && lines(findings("java/BlankNotes.java", Settings.NONE)).isEmpty(), "");

        styled("bare-operands", "java/OperandNotes.java", "java/OperandNotes.after.txt",
                FixTrials.Status.PASSED, "8 bare-operands PATCH 1.000",
                "11 bare-operands PATCH 1.000", "13 bare-operands PATCH 1.000",
                "17 bare-operands PATCH 1.000");
        List<Findings.Found> bare = findings("java/OperandNotes.java",
                option("bare-operands", "always", "true")).findings().found();
        check("bare-operands: the reason counts the comparisons, and the fix names what it"
                        + " leaves to the reader",
                bare.get(0).finding().why().equals("2 comparisons stand bare beside && or ||")
                        && bare.get(1).finding().why().equals("1 comparison stands bare beside"
                        + " && or ||") && bare.get(2).finding().why().startsWith("2 comparisons")
                        && bare.get(0).finding().function().equals("inside")
                        && bare.get(0).fix().unchecked().equals(List.of("that the project builds"
                        + " and its tests pass")), bare.get(0).finding().why());
        cppOperands();

        styled("unbraced-body", "java/BraceNotes.java", "java/BraceNotes.after.txt",
                FixTrials.Status.PASSED, "7 unbraced-body PATCH 1.000",
                "14 unbraced-body PATCH 1.000", "23 unbraced-body PATCH 1.000",
                "24 unbraced-body PATCH 1.000", "31 unbraced-body PATCH 1.000",
                "32 unbraced-body PATCH 1.000");
        List<Findings.Found> braces = findings("java/BraceNotes.java",
                option("unbraced-body", "always", "true")).findings().found();
        aji.style.Tally braced = new aji.style.Tally();
        braced.add(aji.style.Feature.BRACED_BODIES, 56, 100);
        aji.style.Tally seldom = new aji.style.Tally();
        seldom.add(aji.style.Feature.BRACED_BODIES, 40, 100);
        String loose = read("java/BraceNotes.java");
        check("unbraced-body: one finding covers an if with its chain of else and a body under"
                        + " a body; an empty body and a body in braces are left alone; the rule"
                        + " runs where the baseline has braces in half of the cases or more",
                braces.get(0).finding().why().equals("3 bodies stand without braces")
                        && braces.get(0).finding().toLine() == 9
                        && braces.get(1).finding().why().equals("3 bodies stand without braces")
                        && braces.get(1).finding().toLine() == 18
                        && braces.get(1).fix().edits().size() == 5
                        && braces.get(2).finding().why().equals("1 body stands without braces")
                        && lines(findings("java/BraceNotes.java", loose, Settings.NONE, Set.of(),
                        braced)).size() == 6
                        && lines(findings("java/BraceNotes.java", loose, Settings.NONE, Set.of(),
                        seldom)).isEmpty()
                        && lines(findings("java/BraceNotes.java", Settings.NONE)).isEmpty(),
                braces.get(0).finding().why() + " | " + braces.get(1).fix().edits().size());
        String chain = "class A {\n    int f(int a) {\n        if (a > 0) return 1; else return 0;"
                + "\n    }\n}\n";
        aji.style.Tally behind = new aji.style.Tally();
        behind.add(aji.style.Feature.BRACED_BODIES, 56, 100);
        behind.add(aji.style.Feature.CUDDLED_ELSE, 27, 37);
        aji.style.Tally below = new aji.style.Tally();
        below.add(aji.style.Feature.BRACED_BODIES, 73, 100);
        below.add(aji.style.Feature.CUDDLED_ELSE, 10, 100);
        String sameLine = Edits.apply(chain, findings("A.java", chain, Settings.NONE, Set.of(),
                behind).findings().found().get(0).fix().edits());
        String ownLine = Edits.apply(chain, findings("A.java", chain, Settings.NONE, Set.of(),
                below).findings().found().get(0).fix().edits());
        String open = "class A {\n    int f(int a) {\n        if (a > 0) {\n"
                + "            return 1;\n        }";
        String close = "else {\n            return 0;\n        }\n    }\n}\n";
        check("unbraced-body: a body of one word stays on the line of its head, and any other"
                        + " gets a line of its own; an else that stood on the body's line goes"
                        + " behind the closing brace or under it, as the baseline has it",
                braces.get(4).fix().edits().size() == 2
                        && sameLine.equals(open + " " + close)
                        && ownLine.equals(open + "\n        " + close),
                sameLine + " | " + ownLine);
        List<String> cppBraces = lines(findings("cpp/unfinished13.cpp",
                option("unbraced-body", "always", "true")));
        check("unbraced-body on C++: the loop of cpp/unfinished13.cpp and the if under it are"
                        + " one finding beside the others",
                cppBraces.contains("31 unbraced-body PATCH 1.000") && cppBraces.size() == 6,
                cppBraces.toString());
    }

    // ---- names written with their outer class or with their package -------------------------

    /**
     * What rules 30 and 31 find in a project of several files: for each finding its file, its
     * reason and the text of the file after its patch.
     */
    private static List<String[]> qualified(Map<String, String> texts) {
        Lexer.Dialect d = Lexer.Dialect.JAVA;
        List<SourceFile> sources = new ArrayList<>();
        List<FileNode> nodes = new ArrayList<>();
        texts.forEach((file, text) -> {
            sources.add(SourceFile.of(file, text, d, false, false, false, false));
            nodes.add(new FileNode(file, 1));
        });
        Settings settings = new Settings(List.of(), List.of(), List.of(), "", List.of(), List.of(
                new Settings.RuleSetting("repeated-outer-name", null, Map.of("always", "true")),
                new Settings.RuleSetting("package-qualified-name", null,
                        Map.of("always", "true"))));
        Rule.Context context = new Rule.Context(new SystemModel("fixture", nodes, Set.of()),
                new Corpus(d, sources), settings.options(), Provenance.none(""));
        List<Rule> rules = Rulebook.implemented().stream()
                .filter(r -> r.info().number() >= 30).toList();
        List<String[]> out = new ArrayList<>();

        for (Findings.Found x : FixTrials.tryPatches(context, rules, Engine.run(context, rules),
                c -> Set.of()).findings().found()) {
            out.add(new String[] {x.finding().file(), x.finding().why(),
                    x.fix().kind() == Fix.Kind.PATCH
                            ? Edits.apply(texts.get(x.finding().file()), x.fix().edits()) : ""});
        }

        return out;
    }

    private void qualifiedNames() throws IOException {
        styled("repeated-outer-name", "java/OuterNotes.java", "java/OuterNotes.after.txt",
                FixTrials.Status.PASSED, "13 repeated-outer-name PATCH 1.000");
        styled("package-qualified-name", "java/PackageNotes.java", "java/PackageNotes.after.txt",
                FixTrials.Status.PASSED, "8 package-qualified-name PATCH 1.000");
        List<Findings.Found> outer = findings("java/OuterNotes.java",
                option("repeated-outer-name", "always", "true")).findings().found();
        List<Findings.Found> pack = findings("java/PackageNotes.java",
                option("package-qualified-name", "always", "true")).findings().found();
        check("repeated-outer-name: a member type of the JDK written six times is imported, a"
                        + " constant of the file's own class written six times inside it loses"
                        + " its class with no import, and a name written five times, a constant"
                        + " of the JDK and the file's other names are left",
                outer.get(0).finding().why().equals("2 names are written with their outer class"
                        + " more than 5 times each: OuterNotes.WIDTH (6), Map.Entry (6)"),
                outer.get(0).finding().why());
        check("package-qualified-name: a type the file imports already loses its package with"
                        + " no new import; of two types of one name, the one that the file"
                        + " imports has the name and the other keeps its package, and two that"
                        + " are written equally often both keep it",
                pack.get(0).finding().why().equals("5 types are written with their package:"
                        + " java.util.Set (1), java.util.TreeSet (1), java.util.ArrayList (2),"
                        + " java.util.List (1), java.util.Map (1)"), pack.get(0).finding().why());

        aji.style.Tally seldom = new aji.style.Tally();
        seldom.add(aji.style.Feature.REPEATED_OUTER_NAMES, 10, 100);
        seldom.add(aji.style.Feature.QUALIFIED_NAMES, 5, 8250);
        aji.style.Tally often = new aji.style.Tally();
        often.add(aji.style.Feature.REPEATED_OUTER_NAMES, 315, 567);
        often.add(aji.style.Feature.QUALIFIED_NAMES, 30, 8250);
        String outerText = read("java/OuterNotes.java");
        String packText = read("java/PackageNotes.java");
        check("rules 30 and 31: each runs where the baseline shows the habit, at most half of"
                        + " the names written with an outer class in a name written so more than"
                        + " five times, and at most 2 types with their package in 1000 lines;"
                        + " not otherwise, and not without a baseline",
                lines(findings("java/OuterNotes.java", outerText, Settings.NONE, Set.of(), seldom))
                        .equals(List.of("13 repeated-outer-name PATCH 1.000"))
                        && lines(findings("java/PackageNotes.java", packText, Settings.NONE,
                        Set.of(), seldom)).equals(List.of("8 package-qualified-name PATCH 1.000"))
                        && lines(findings("java/OuterNotes.java", outerText, Settings.NONE,
                        Set.of(), often)).isEmpty()
                        && lines(findings("java/PackageNotes.java", packText, Settings.NONE,
                        Set.of(), often)).isEmpty()
                        && lines(findings("java/OuterNotes.java", Settings.NONE)).isEmpty()
                        && lines(findings("java/PackageNotes.java", Settings.NONE)).isEmpty(), "");

        String limits = "package p;\npublic class Limits {\n"
                + "    public static final double TOL = 0.5;\n"
                + "    public enum Mode { FAST, SLOW }\n    public static class Span { }\n}\n";
        String user = "package p;\n\nclass User {\n"
                + "    double a() { return Limits.TOL + Limits.TOL + Limits.TOL; }\n"
                + "    double b() { return Limits.TOL * Limits.TOL - Limits.TOL; }\n"
                + "    boolean c(Limits.Mode m) { return m == Limits.Mode.FAST"
                + " || m == Limits.Mode.SLOW; }\n"
                + "    Limits.Mode d() { return Limits.Mode.FAST; }\n"
                + "    Limits.Mode e(Limits.Mode m) { return m; }\n"
                + "    Limits.Span f(Limits.Span s) { return s; }\n}\n";
        List<String[]> both = qualified(Map.of("p/Limits.java", limits, "p/User.java", user));
        check("repeated-outer-name: a static final field of a class of the project is imported"
                        + " with import static, and the constant of an enum keeps its enum, which"
                        + " is imported as the member type it is; a name written twice is left",
                both.size() == 1 && both.get(0)[1].equals("2 names are written with their outer"
                        + " class more than 5 times each: Limits.TOL (6), Limits.Mode (7)")
                        && both.get(0)[2].equals("package p;\n\nimport p.Limits.Mode;\n"
                        + "\nimport static p.Limits.TOL;\n\nclass User {\n"
                        + "    double a() { return TOL + TOL + TOL; }\n"
                        + "    double b() { return TOL * TOL - TOL; }\n"
                        + "    boolean c(Mode m) { return m == Mode.FAST || m == Mode.SLOW; }\n"
                        + "    Mode d() { return Mode.FAST; }\n"
                        + "    Mode e(Mode m) { return m; }\n"
                        + "    Limits.Span f(Limits.Span s) { return s; }\n}\n"),
                both.isEmpty() ? "" : both.get(0)[1] + " | " + both.get(0)[2]);

        StringBuilder six = new StringBuilder();
        for (int k = 0; k < 6; k++) {
            six.append("    A.Field f").append(k).append(";\n");
        }
        String a = "package p;\nclass A {\n    static class Field { }\n}\n";
        String b = "package p;\nclass B {\n    static class Field { }\n}\n";
        String c = "package p;\nclass C {\n" + six + "}\n";
        String own = "package p;\nclass C {\n    static class Field { }\n"
                + six.toString().replace("A.Field", "Other.Part") + "}\n"
                + "class Other {\n    static class Part { }\n}\n";
        String used = "package p;\nclass C {\n    int Field;\n" + six + "}\n";
        String point = "package p;\nimport java.awt.geom.Point2D;\nclass C {\n"
                + six.toString().replace("A.Field", "Point2D.Double") + "}\n";
        check("repeated-outer-name: no finding for a last name that two types of the project"
                        + " give to a member, for a name written in the file of its class and"
                        + " outside that class, where the file writes the bare name already, or"
                        + " for a member type with the name of a class of java.lang",
                qualified(Map.of("p/A.java", a, "p/B.java", b, "p/C.java", c)).isEmpty()
                        && qualified(Map.of("p/C.java", point)).isEmpty()
                        && qualified(Map.of("p/C.java", own)).isEmpty()
                        && qualified(Map.of("p/A.java", a, "p/C.java", used)).isEmpty()
                        && qualified(Map.of("p/A.java", a, "p/C.java", c)).size() == 1, "");

        String reg = "package q;\npublic class Reg {\n    public static class Entry { }\n}\n";
        StringBuilder mixed = new StringBuilder("package p;\n\nimport java.util.Map;\n"
                + "import q.Reg;\n\nclass D {\n");
        for (int k = 0; k < 7; k++) {
            mixed.append("    Reg.Entry r").append(k).append(";\n")
                    .append(k < 6 ? "    Map.Entry<String, String> m" + k + ";\n" : "");
        }
        mixed.append("}\n");
        List<String[]> clash = qualified(Map.of("q/Reg.java", reg, "p/D.java", mixed.toString()));
        check("repeated-outer-name: of two names with one last part, the one written more often"
                        + " is imported and the other keeps its class; an import that the patch"
                        + " leaves unused goes with it",
                clash.size() == 1 && clash.get(0)[1].equals("a name is written with its outer"
                        + " class more than 5 times: Reg.Entry (7)")
                        && clash.get(0)[2].startsWith("package p;\n\nimport java.util.Map;\n"
                        + "import q.Reg.Entry;\n\nclass D {\n    Entry r0;\n"
                        + "    Map.Entry<String, String> m0;\n"),
                clash.isEmpty() ? "" : clash.get(0)[1] + " | " + clash.get(0)[2]);

        String units = "package groupw.Net;\npublic class Units {\n"
                + "    public static double nm(double x) {\n        return x;\n    }\n}\n";
        String app = "package groupw.App;\n\nimport java.util.List;\n\nclass App {\n"
                + "    Cfg cfg;\n    List<String> names;\n"
                + "    double far() {\n        return groupw.Net.Units.nm(cfg.limits.Max);\n"
                + "    }\n}\n";
        List<String[]> pk = qualified(Map.of("groupw/Net/Units.java", units,
                "groupw/App/App.java", app));
        check("package-qualified-name: a package of the project is known though a part of its"
                        + " name begins with a capital; a field of a field is no type with its"
                        + " package",
                pk.size() == 1 && pk.get(0)[1].equals("a type is written with its package:"
                        + " groupw.Net.Units (1)")
                        && pk.get(0)[2].equals("package groupw.App;\n\nimport java.util.List;\n"
                        + "import groupw.Net.Units;\n\nclass App {\n    Cfg cfg;\n"
                        + "    List<String> names;\n    double far() {\n"
                        + "        return Units.nm(cfg.limits.Max);\n    }\n}\n"),
                pk.isEmpty() ? "" : pk.get(0)[1] + " | " + pk.get(0)[2]);
    }

    // ---- C++ names written with their namespace ---------------------------------------------

    /**
     * What rule 32 finds in a C++ project of several files: for each finding its file, its
     * function, its reason and the text of the file after its patch ("" for advice).
     */
    private static List<String[]> withNamespace(Map<String, String> texts) {
        Lexer.Dialect d = Lexer.Dialect.CPP;
        List<SourceFile> sources = new ArrayList<>();
        List<FileNode> nodes = new ArrayList<>();
        new java.util.TreeMap<>(texts).forEach((file, text) -> {
            sources.add(SourceFile.of(file, text, d, false, false, false, false));
            nodes.add(new FileNode(file, 1));
        });
        Settings settings = option("repeated-namespace-name", "always", "true");
        Rule.Context context = new Rule.Context(new SystemModel("fixture", nodes, Set.of()),
                new Corpus(d, sources), settings.options(), Provenance.none(""));
        List<Rule> rules = Rulebook.implemented().stream()
                .filter(r -> r.info().number() == 32).toList();
        List<String[]> out = new ArrayList<>();

        for (Findings.Found x : FixTrials.tryPatches(context, rules, Engine.run(context, rules),
                c -> Set.of()).findings().found()) {
            out.add(new String[] {x.finding().file(), x.finding().function(), x.finding().why(),
                    x.fix().kind() == Fix.Kind.PATCH
                            ? Edits.apply(texts.get(x.finding().file()), x.fix().edits()) : ""});
        }

        return out;
    }

    /** In C++ the rule judges by what the parser said of each operand, and by nothing else. */
    private void cppOperands() {
        String text = "bool f(int a, int b) {\n    return one<a, b> || a < b || b > a;\n}\n";
        int from = text.indexOf("one<a, b>");
        Conditions read = new Conditions(Map.of("a.cpp", List.of(new Conditions.Chain(List.of(
                new Conditions.Operand(from, from + 9, false),
                new Conditions.Operand(from + 13, from + 18, true),
                new Conditions.Operand(from + 22, from + 27, true))))), Map.of(), Map.of());
        SourceFile file = SourceFile.of("a.cpp", text, Lexer.Dialect.CPP, false, false, false,
                false);
        Settings settings = option("bare-operands", "always", "true");
        Rule.Context context = new Rule.Context(new SystemModel("cpp", List.of(
                new FileNode("a.cpp", 1)), Set.of()), new Corpus(Lexer.Dialect.CPP, List.of(file)),
                settings.options(), Provenance.none(""));
        List<Rule> rules = Engine.enabled(Rulebook.implemented(), settings, Lexer.Dialect.CPP,
                Set.of("bare-operands"));
        Rule.Context known = context.withConditions(read);
        FixTrials.Result r = FixTrials.tryPatches(known, rules, Engine.run(known, rules),
                c -> Set.of());
        check("bare-operands: in C++ the operands and what they are come from the parser, and the"
                        + " trial sees that a patched operand is no longer bare",
                r.outcomes().size() == 1 && r.outcomes().get(0).status() == FixTrials.Status.PASSED
                        && Edits.apply(text, r.findings().found().get(0).fix().edits()).equals(
                        "bool f(int a, int b) {\n    return one<a, b> || (a < b) || (b > a);\n}\n"),
                r.toString());
        String refusal = "";

        try {
            Engine.run(context.withConditions(new Conditions(Map.of(), Map.of(), Map.of())), rules);
        } catch (IllegalStateException ex) {
            refusal = ex.getMessage();
        }

        check("bare-operands: a C++ file that the parser has not read is an error, not a file"
                        + " without findings",
                rules.get(0).readsConditions(context)
                        && refusal.equals("the C++ parser has not read a.cpp"), refusal);
    }

    private void usingNames() throws IOException {
        styled("repeated-namespace-name", "cpp/using14.cpp", "cpp/using14.after.txt",
                FixTrials.Status.PASSED, "15 repeated-namespace-name PATCH 1.000",
                "34 repeated-namespace-name ADVICE 1.000",
                "49 repeated-namespace-name PATCH 1.000");
        styled("repeated-namespace-name", "cpp/using15.h", "cpp/using15.after.txt",
                FixTrials.Status.PASSED, "8 repeated-namespace-name PATCH 1.000");
        List<Findings.Found> source = findings("cpp/using14.cpp",
                option("repeated-namespace-name", "always", "true")).findings().found();
        List<Findings.Found> header = findings("cpp/using15.h",
                option("repeated-namespace-name", "always", "true")).findings().found();
        check("repeated-namespace-name: in a source file a type written with its namespace"
                        + " eight times is declared behind the using statement that is there; a"
                        + " function called six times gets advice and no patch; a name that the"
                        + " file also writes bare is no finding",
                source.get(0).finding().why().equals("a name is written with its namespace more"
                        + " than 5 times in this file: std::vector (8)")
                        && source.get(0).fix().advice().equals("declare the name with using at"
                        + " the top of the file and write it bare (compile afterwards: what a"
                        + " library outside the project declares is not seen)")
                        && source.get(0).fix().unchecked().size() == 2
                        && source.get(0).fix().unchecked().get(0).startsWith("that no library"
                        + " outside the project declares the last name")
                        && source.get(1).finding().why().equals("called with the namespace more"
                        + " than 5 times in this file: std::max (6)"),
                source.get(0).finding().why() + " | " + source.get(1).finding().why());
        check("repeated-namespace-name: a name that a using declaration of the file covers"
                        + " loses its namespace, though it is written so once",
                source.get(2).finding().why().equals("a name is written with its namespace"
                        + " where a using statement of the file covers it: std::map (1)")
                        && source.get(2).fix().edits().size() == 1,
                source.get(2).finding().why());
        check("repeated-namespace-name: a header gets no declaration at its top; a function of"
                        + " it with six uses in its body gets one at its start, and the use in"
                        + " the head of the function keeps its namespace",
                header.size() == 1 && header.get(0).finding().function().equals("joined")
                        && header.get(0).finding().why().equals("a name is written with its"
                        + " namespace more than 5 times in this function: std::string (6)"),
                header.isEmpty() ? "" : header.get(0).finding().why());

        aji.style.Tally seldom = new aji.style.Tally();
        seldom.add(aji.style.Feature.REPEATED_QUALIFIER, 522, 1849);
        aji.style.Tally often = new aji.style.Tally();
        often.add(aji.style.Feature.REPEATED_QUALIFIER, 80, 100);
        String text = read("cpp/using14.cpp");
        check("repeated-namespace-name: the rule runs where at most half of the namespaces"
                        + " that a file of the baseline writes out are written out more than"
                        + " five times; not otherwise, and not without a baseline",
                lines(findings("cpp/using14.cpp", text, Settings.NONE, Set.of(), seldom)).size() == 3
                        && lines(findings("cpp/using14.cpp", text, Settings.NONE, Set.of(), often))
                        .isEmpty()
                        && lines(findings("cpp/using14.cpp", Settings.NONE)).isEmpty(), "");

        String grid = "namespace grid {\nstruct Cell {\n    int row;\n};\n"
                + "int area(const Cell& c);\n}\n";
        StringBuilder six = new StringBuilder();
        for (int k = 0; k < 3; k++) {
            six.append("int f").append(k).append("(const grid::Cell& a, const grid::Cell& b) {\n"
                    + "    return a.row + b.row;\n}\n");
        }
        String use = "#include \"grid.h\"\n\nint grid::area(const grid::Cell& c) {\n"
                + "    return c.row;\n}\n" + six;
        List<String[]> plain = withNamespace(Map.of("grid.h", grid, "use.cpp", use));
        check("repeated-namespace-name: a type of the project written with its namespace seven"
                        + " times is declared behind the include, with a blank line between; the"
                        + " definition of a function keeps the namespace of its name",
                plain.size() == 1 && plain.get(0)[2].equals("a name is written with its namespace"
                        + " more than 5 times in this file: grid::Cell (7)")
                        && plain.get(0)[3].startsWith("#include \"grid.h\"\n\nusing grid::Cell;\n"
                        + "\nint grid::area(const Cell& c) {\n    return c.row;\n}\n"
                        + "int f0(const Cell& a, const Cell& b) {\n"),
                plain.isEmpty() ? "" : plain.get(0)[2] + " | " + plain.get(0)[3]);

        String other = "namespace other {\nstruct Cell {\n    int row;\n};\n}\n";
        String inside = "#include \"grid.h\"\n#include \"other.h\"\n\nnamespace other {\n" + six
                + "}\n";
        String both = "#include \"grid.h\"\n#include \"other.h\"\n\n" + six
                + six.toString().replace("grid::", "other::").replace("int f", "int g");
        String legacy = "struct Cell {\n    int old;\n};\n";
        String seen = "#include \"legacy.h\"\n" + use;
        check("repeated-namespace-name: no finding where a use stands in a namespace that"
                        + " declares the last name itself, where two names of the file have the"
                        + " same last part, or where the file includes a declaration of the last"
                        + " name outside every namespace; a file that does not include it is"
                        + " not held back by it",
                withNamespace(Map.of("grid.h", grid, "other.h", other, "use.cpp", inside)).isEmpty()
                        && withNamespace(Map.of("grid.h", grid, "other.h", other, "use.cpp", both))
                        .isEmpty()
                        && withNamespace(Map.of("grid.h", grid, "legacy.h", legacy, "use.cpp",
                        seen)).isEmpty()
                        && withNamespace(Map.of("grid.h", grid, "legacy.h", legacy, "use.cpp",
                        use)).size() == 1, "");

        String shape = "#include <vector>\n\nclass Shape {\n    int vector;\n"
                + "public:\n    int sum();\n};\n";
        String shapeCpp = "#include \"shape.h\"\n\nint Shape::sum() {\n"
                + "    std::vector<int> a;\n    std::vector<int> b;\n    std::vector<int> c;\n"
                + "    std::vector<int> d;\n    std::vector<int> e;\n    std::vector<int> f;\n"
                + "    return static_cast<int>(a.size() + b.size() + c.size() + d.size()"
                + " + e.size() + f.size());\n}\n";
        List<String[]> member = withNamespace(Map.of("shape.h", shape, "shape.cpp", shapeCpp));
        check("repeated-namespace-name: where a class of the project has a member of the last"
                        + " name, a use in a function of a class gets no declaration at the top"
                        + " of the file; one at the start of the function is found before the"
                        + " member, and is offered",
                member.size() == 1 && member.get(0)[1].equals("sum")
                        && member.get(0)[2].equals("a name is written with its namespace more"
                        + " than 5 times in this function: std::vector (6)")
                        && member.get(0)[3].startsWith("#include \"shape.h\"\n\nint Shape::sum() {\n"
                        + "    using std::vector;\n    vector<int> a;\n"),
                member.isEmpty() ? "" : member.get(0)[2] + " | " + member.get(0)[3]);

        String directed = "#include <string>\nusing namespace std;\n\n"
                + "int size(const std::string& a) {\n    string b = a;\n"
                + "    return static_cast<int>(b.size());\n}\n";
        List<String[]> under = withNamespace(Map.of("size.cpp", directed));
        String shadowed = "#include <algorithm>\nusing std::max;\n\n"
                + "int top(int a, int b) {\n    int max = a;\n    return std::max(max, b);\n}\n";
        String onlyCalled = "#include <algorithm>\nusing std::max;\n\n"
                + "int top(int a, int b) {\n    return std::max(a, b);\n}\n";
        List<String[]> call = withNamespace(Map.of("top.cpp", onlyCalled));
        String nsA = "namespace A {\nstruct T {\n    int v;\n};\n}\n";
        String nsB = "namespace B {\nstruct T {\n    int w;\n};\n}\n";
        String twoWays = "#include \"a.h\"\n#include \"b.h\"\nusing namespace A;\n"
                + "using namespace B;\n\nint v(const A::T& t) {\n    return t.v;\n}\n";
        String oneWay = twoWays.replace("#include \"b.h\"\n", "").replace("using namespace B;\n", "");
        check("repeated-namespace-name: a using directive covers the names of its namespace;"
                        + " the namespace stays where the function declares the last name"
                        + " itself, and where the file has a directive for another namespace"
                        + " that declares it; a name that is only called gets advice",
                under.size() == 1 && under.get(0)[2].equals("a name is written with its"
                        + " namespace where a using statement of the file covers it:"
                        + " std::string (1)")
                        && under.get(0)[3].contains("int size(const string& a) {\n")
                        && withNamespace(Map.of("top.cpp", shadowed)).isEmpty()
                        && call.size() == 1 && call.get(0)[3].isEmpty()
                        && call.get(0)[2].equals("called with the namespace where a using"
                        + " statement of the file covers the name: std::max (1)")
                        && withNamespace(Map.of("a.h", nsA, "b.h", nsB, "v.cpp", twoWays)).isEmpty()
                        && withNamespace(Map.of("a.h", nsA, "b.h", nsB, "v.cpp", oneWay))
                        .size() == 1,
                under.isEmpty() ? "" : under.get(0)[2] + " | " + under.get(0)[3]);

        String chrono = "#include <chrono>\n\nlong span(long n) {\n"
                + "    std::chrono::seconds a(n);\n    std::chrono::seconds b(n);\n"
                + "    std::chrono::seconds c(n);\n    std::chrono::seconds d(n);\n"
                + "    std::chrono::seconds e(n);\n    std::chrono::seconds f(n);\n"
                + "    return (a + b + c + d + e + f).count();\n}\n";
        List<String[]> nested = withNamespace(Map.of("span.cpp", chrono));
        check("repeated-namespace-name: a namespace inside std belongs to the name, so that the"
                        + " declaration names a type and not a namespace",
                nested.size() == 1 && nested.get(0)[3].startsWith("#include <chrono>\n"
                        + "\nusing std::chrono::seconds;\n\nlong span(long n) {\n"
                        + "    seconds a(n);\n"),
                nested.isEmpty() ? "" : nested.get(0)[2] + " | " + nested.get(0)[3]);

        String app = "namespace app {\nnamespace detail {\nstruct Arg {\n    int row;\n};\n}\n}\n";
        String six2 = six.toString().replace("grid::Cell", "detail::Arg");
        List<String[]> relative = withNamespace(Map.of("arg.h", app, "use.cpp",
                "#include \"arg.h\"\n\nnamespace app {\n" + six2 + "}\n"));
        List<String[]> aliased = withNamespace(Map.of("grid.h", grid, "use.cpp",
                "#include \"grid.h\"\n\nnamespace g = grid;\n\n"
                        + six.toString().replace("grid::", "g::")));
        List<String[]> covering = withNamespace(Map.of("arg.h", app, "use.cpp",
                "#include \"arg.h\"\n\nusing app::detail::Arg;\n\nnamespace app {\n"
                        + "int f(const detail::Arg& a) {\n    return a.row;\n}\n}\n"));
        check("repeated-namespace-name: a declaration at the top of the file writes the full"
                        + " name, with the namespaces around the uses in front and an alias"
                        + " replaced by the namespace it names; a declaration with the full name"
                        + " covers a use that writes it from inside a namespace",
                relative.size() == 1 && relative.get(0)[3].startsWith("#include \"arg.h\"\n\n"
                        + "using app::detail::Arg;\n\nnamespace app {\n"
                        + "int f0(const Arg& a, const Arg& b) {\n")
                        && aliased.size() == 1 && aliased.get(0)[3].startsWith("#include"
                        + " \"grid.h\"\n\nusing grid::Cell;\n\nnamespace g = grid;\n\n"
                        + "int f0(const Cell& a, const Cell& b) {\n")
                        && covering.size() == 1 && covering.get(0)[3].contains(
                        "int f(const Arg& a) {\n"),
                (relative.isEmpty() ? "" : relative.get(0)[3]) + " | "
                        + (aliased.isEmpty() ? "" : aliased.get(0)[3]));

        String own = "#include <vector>\n\nnamespace local {\nstruct Cell {\n    int row;\n};\n}\n\n"
                + six.toString().replace("grid::", "local::");
        StringBuilder body = new StringBuilder("int f(int n) {\n    namespace g = grid;\n");
        for (int k = 0; k < 6; k++) {
            body.append("    g::Cell c").append(k).append("{n};\n");
        }
        body.append("    return c0.row + c5.row;\n}\n");
        String elsewhere = "#include \"other.h\"\n\nnamespace g = other;\n";
        List<String[]> local = withNamespace(Map.of("grid.h", grid, "other.h", other,
                "other.cpp", elsewhere, "use.cpp", "#include \"grid.h\"\n\n" + body));
        check("repeated-namespace-name: an alias inside a function gives way to its target, and"
                        + " an alias of a file that is not included is not seen; no declaration"
                        + " at the top of the file for a name that only the file itself"
                        + " declares, and none at the start of a function for a name whose"
                        + " namespace is an alias that the function declares",
                local.size() == 1 && local.get(0)[3].startsWith("#include \"grid.h\"\n\n"
                        + "using grid::Cell;\n\nint f(int n) {\n    namespace g = grid;\n"
                        + "    Cell c0{n};\n")
                        && withNamespace(Map.of("use.cpp", own)).isEmpty()
                        && withNamespace(Map.of("grid.h", grid, "use.cpp", body.toString()))
                        .isEmpty(),
                local.isEmpty() ? "" : local.get(0)[3]);
    }

    // ---- the whole computation of a variable ------------------------------------------------

    /** The best computation that can be cut out of the function f of a class with a body. */
    private static Slice slice(String body) {
        String text = "class T {\n    int f(int[] values, int n) {\n" + body + "    }\n}\n";
        SourceFile f = SourceFile.of("T.java", text, Lexer.Dialect.JAVA, false, false, false,
                false);
        return Slice.best(f, f.shape().functions().get(0), true, 10);
    }

    private void slices() throws IOException {
        String notes = "java/SliceNotes.java";
        SourceFile f = SourceFile.of(notes, read(notes), Lexer.Dialect.JAVA, false, false, false,
                false);
        Slice author = Slice.best(f, f.shape().functions().get(0), true, 10);
        check("slice: in the example of Tsantalis and Chatzigeorgiou (CSMR 2009, Figures 6 and"
                        + " 7) the whole computation of author is cut out as they cut it: the"
                        + " statements of lines 10, 14 to 20 and 30 to 31 leave, the declaration"
                        + " of the two positions and the outer condition stay in both, the new"
                        + " function has complexity 5 and leaves 4; title is refused by their"
                        + " rule A3, since line 15 reads startPos before line 21 gives it a new"
                        + " value",
                author != null && author.variable().equals("author")
                        && author.lines().equals("10, 14 to 20, 30 to 31")
                        && author.stayingLines().equals(List.of(12, 13))
                        && author.statements() == 9 && author.staying() == 2
                        && author.extract().complexityNew() == 5
                        && author.extract().complexityRest() == 4
                        && author.takes().equals(List.of("document")),
                author == null ? "none" : author.variable() + " " + author.lines() + " "
                        + author.stayingLines());
        check("slice: a result that is read before its last assignment cannot be cut out (rule"
                        + " A3), and the variable that the function returns is not tried (B1)",
                Slice.best(f, f.shape().functions().get(1), true, 10) == null, "found one");

        String loop = "        for (int v : values) {\n            if (v > 0) {\n"
                + "                sum += v;\n            }\n"
                + "            most = Math.max(most, v);\n        }\n";
        String tail = "        System.out.println(most);\n        return sum * 2;\n";
        String head = "        int sum = 0;\n        int most = 0;\n";
        Slice sum = slice(head + loop + tail);
        check("slice: of a loop that computes two things, one is cut out with the loop's head"
                        + " left in both: three statements leave, one stays, and the new"
                        + " function has the loop and the condition, complexity 3",
                sum != null && sum.variable().equals("sum") && sum.lines().equals("3, 6 to 8")
                        && sum.stayingLines().equals(List.of(5)) && sum.statements() == 4
                        && sum.extract().complexityNew() == 3
                        && sum.extract().complexityRest() == 2,
                sum == null ? "none" : sum.variable() + " " + sum.lines());
        check("slice: refused after a conditional return, since what follows depends on it; in"
                        + " a try block that stays; where a while loop would stay in both; and"
                        + " where a call that stands alone is given what the loop reads",
                slice(head + "        if (n < 0) {\n            return 0;\n        }\n" + loop
                        + tail) == null
                        && slice(head + "        try {\n" + loop
                        + "        } catch (RuntimeException e) {\n            n = 0;\n"
                        + "        }\n" + tail) == null
                        && slice(head + "        int i = 0;\n"
                        + "        while (i < values.length) {\n"
                        + "            if (values[i] > 0) {\n                sum += values[i];\n"
                        + "            }\n            most = Math.max(most, values[i]);\n"
                        + "            i++;\n        }\n" + tail) == null
                        && slice(head + "        java.util.Arrays.sort(values);\n" + loop + tail)
                        == null, "one of the four was not refused");
        Findings.Found eroded = of(findings(notes, option("eroded-function", "complexity", "6"))
                .findings().found(), "eroded-function").get(0);
        check("eroded-function: the whole computation of a variable is named after the runs,"
                        + " with the lines that leave, those that stay in both, and what is"
                        + " left to the reader",
                eroded.fix().kind() == Fix.Kind.MOVE && eroded.fix().advice().endsWith("; or the"
                        + " whole computation of author, which is not one run: lines 10, 14 to"
                        + " 20, 30 to 31 (complexity 5, leaving 4; the statements at lines 12"
                        + " and 13 stay in both; takes document)")
                        && eroded.fix().unchecked().size() == 2, eroded.fix().advice());
    }

    // ---- a function in the wrong file -------------------------------------------------------

    private void misplaced() {
        String shape = "class Shape {\n    int w;\n    int h;\n"
                + "    Shape grown(Shape by) {\n        Shape s = new Shape();\n"
                + "        s.w = w + by.w;\n        s.h = h + by.h;\n        return s;\n    }\n"
                + "    boolean covers(Shape other) {\n        return w >= other.w && h >= other.h;\n"
                + "    }\n}\n";
        String report = "class Report {\n    static String title(String name) {\n"
                + "        return rule() + name + rule();\n    }\n"
                + "    static String rule() {\n        return \"----\";\n    }\n"
                + "    static String foot(String name) {\n        return rule() + title(name);\n"
                + "    }\n"
                + "    static int diagonal(Shape a, Shape b) {\n        int w = a.w + b.w;\n"
                + "        int h = a.h + b.h;\n        int square = w * w + h * h;\n"
                + "        return square;\n    }\n}\n";
        String client = "class Client {\n    int run(Shape a, Shape b) {\n"
                + "        return Report.diagonal(a, b) + Report.title(\"x\").length();\n    }\n}\n";
        Map<String, String> three = new java.util.LinkedHashMap<>();
        three.put("Shape.java", shape);
        three.put("Report.java", report);
        three.put("Client.java", client);
        Set<Dep> deps = Set.of(new Dep("Report.java", "Shape.java"),
                new Dep("Client.java", "Report.java"), new Dep("Client.java", "Shape.java"));
        Map<String, Integer> layers = Map.of("Shape.java", 1, "Report.java", 2, "Client.java", 3);
        List<Findings.Found> found = of(across(three, layers, deps).found(),
                "misplaced-function");
        Move move = found.isEmpty() ? null : found.get(0).fix().move();
        check("misplaced-function: diagonal stands in Report and uses Shape alone, as both"
                        + " functions of Shape.java do (similarity 1.00), where the three other"
                        + " functions of Report.java use Report alone (0.00); Report neither"
                        + " calls it nor is named by it, and Client calls it. The move takes"
                        + " the dependency of Report on Shape away and adds none, since Client"
                        + " depends on Shape already",
                found.size() == 1 && found.get(0).finding().function().equals("diagonal")
                        && found.get(0).finding().why().equals("it uses what the functions of"
                        + " Shape.java use (similarity 1.00) more than what the functions of"
                        + " its own file use (0.00)")
                        && move != null && move.kind() == Move.Kind.RELOCATE
                        && move.label().equals("move function diagonal:11 of Report.java to"
                        + " Shape.java")
                        && move.delta().addDeps().isEmpty()
                        && move.delta().removeDeps().equals(List.of(new Dep("Report.java",
                        "Shape.java")))
                        && found.get(0).fix().advice().equals("move diagonal to Shape.java and"
                        + " 1 lost"),
                found.isEmpty() ? "none" : found.get(0).finding().why() + " | "
                        + found.get(0).fix().advice() + " | " + move.label());
        Map<String, String> used = new java.util.LinkedHashMap<>(three);
        used.put("Report.java", report.replace("return rule() + title(name);",
                "return rule() + title(name) + diagonal(null, null);"));
        Map<String, String> bound = new java.util.LinkedHashMap<>(three);
        bound.put("Report.java", report.replace("static int diagonal", "int diagonal"));
        Map<String, String> uncalled = new java.util.LinkedHashMap<>(three);
        uncalled.put("Client.java", client.replace("Report.diagonal(a, b) + ", ""));
        Map<String, String> typed = new java.util.LinkedHashMap<>(three);
        typed.put("Report.java", report.replace("int square = w * w + h * h;",
                "int square = new Report().hashCode() + w * w + h * h;"));
        check("misplaced-function: nothing is reported where the function's own file calls it,"
                        + " where it is no static function, where no other file calls it, where"
                        + " it names its own class, or where the move would make a file depend"
                        + " on a lower layer",
                of(across(used, layers, deps).found(), "misplaced-function").isEmpty()
                        && of(across(bound, layers, deps).found(), "misplaced-function")
                        .isEmpty()
                        && of(across(uncalled, layers, deps).found(), "misplaced-function")
                        .isEmpty()
                        && of(across(typed, layers, deps).found(), "misplaced-function").isEmpty()
                        && of(across(three, Map.of("Shape.java", 2, "Report.java", 3,
                        "Client.java", 1), Set.of(new Dep("Report.java", "Shape.java"),
                        new Dep("Client.java", "Report.java"))).found(), "misplaced-function")
                        .isEmpty(), "one of the five was reported");
        check("misplaced-function: the Jaccard coefficient of {A, B} and {B, C} is 1/3, and of"
                        + " two empty sets 0",
                Math.abs(aji.slop.rules.MisplacedFunction.jaccard(Set.of("A", "B"),
                        Set.of("B", "C")) - 1.0 / 3) < 1e-12
                        && aji.slop.rules.MisplacedFunction.jaccard(Set.of(), Set.of()) == 0, "");
    }
}
