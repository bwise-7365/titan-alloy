package aji.selftest;

import aji.extract.GitTree;
import aji.io.EstimateWriter;
import aji.io.StyleFiles;
import aji.io.StyleWriter;
import aji.lex.Lexer;
import aji.shape.Corpus;
import aji.shape.Provenance;
import aji.shape.SourceFile;
import aji.slop.Findings;
import aji.slop.grades.CommitEvidence;
import aji.slop.grades.Evidence;
import aji.slop.grades.Origin;
import aji.spec.Glob;
import aji.spec.Language;
import aji.spec.ProjectSpec;
import aji.style.Difference;
import aji.style.Feature;
import aji.style.Profile;
import aji.style.Style;
import aji.style.Tally;
import aji.testing.Checks;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * The self-test of the style profile: the counts of every feature in a Java file and in a C++
 * file, worked out by hand from the fixture files; the counts kept apart by who wrote the
 * lines; the distance between two profiles; and the profile as a file.
 */
final class StyleSelfTest {

    private final Path fixtures;
    private final Checks checks;

    StyleSelfTest(Path fixtures, Checks checks) {
        this.fixtures = fixtures.resolve("slop");
        this.checks = checks;
    }

    void run() throws IOException {
        System.out.println();
        System.out.println("The style profile, worked by hand");
        counts();
        buckets();
        differences();
        files();
        section();
        chosen();
        evidence();
        commits();
    }

    private void check(String name, boolean ok, String detail) {
        checks.check(name, ok, detail);
    }

    private SourceFile file(String name) throws IOException {
        String text = Files.readString(fixtures.resolve(name), StandardCharsets.UTF_8)
                .replace("\r\n", "\n");
        return SourceFile.of(name, text, name.endsWith(".java") ? Lexer.Dialect.JAVA
                : Lexer.Dialect.CPP, false, false, false, false);
    }

    /** Every feature of a tally as "id hits/base". */
    private static List<String> counts(Tally t) {
        List<String> out = new ArrayList<>();
        for (Feature f : Feature.values()) {
            out.add(f.id() + " " + Math.round(t.hits(f)) + "/" + Math.round(t.base(f)));
        }
        return out;
    }

    private static Tally whole(SourceFile f, boolean java) {
        Tally t = new Tally();
        Style.count(f, java, line -> 0, new Tally[] {t});
        return t;
    }

    // ---- the counts -------------------------------------------------------------------------

    private void counts() throws IOException {
        List<String> java = counts(whole(file("java/StyleNotes.java"), true));
        check("style: the 35 features of StyleNotes.java, each as hits over base",
                java.equals(List.of("braced-bodies 4/8", "function-brace-own-line 1/2",
                        "control-brace-own-line 1/4", "cuddled-else 1/1",
                        "space-after-keyword 5/6", "blank-lines-in-bodies 1/25",
                        "functions-with-blank 1/2", "long-lines 0/40", "tab-indent 0/34",
                        "comment-lines 4/36", "trailing-comments 1/5", "block-comments 1/4",
                        "lower-case-comments 3/4", "commented-functions 1/2",
                        "comments-in-bodies 2/25", "name-length 29/7", "short-names 4/7",
                        "underscore-names 1/7", "camel-names 1/7", "parenthesized-operands 1/2",
                        "return-parenthesized 1/3", "ternaries 1/36", "complex-functions 0/2",
                        "erosion 0/46", "decisions 10/30", "long-functions 0/2", "deep-functions 0/2",
                        "function-length 30/2", "early-exits 1/36", "null-checks 1/36",
                        "catch-blocks 1/36", "qualified-names 2/36", "repeated-qualifier 0/2",
                        "repeated-outer-names 0/0", "wildcard-imports 1/2")), java.toString());
        List<String> cpp = counts(whole(file("cpp/style9.cpp"), false));
        check("style: the 35 features of style9.cpp, each as hits over base",
                cpp.equals(List.of("braced-bodies 1/3", "function-brace-own-line 1/1",
                        "control-brace-own-line 0/1", "cuddled-else 0/0",
                        "space-after-keyword 3/3", "blank-lines-in-bodies 1/9",
                        "functions-with-blank 1/1", "long-lines 0/18", "tab-indent 0/9",
                        "comment-lines 2/16", "trailing-comments 1/3", "block-comments 0/3",
                        "lower-case-comments 2/3", "commented-functions 1/1",
                        "comments-in-bodies 0/9", "name-length 10/4", "short-names 3/4",
                        "underscore-names 0/4", "camel-names 0/4", "parenthesized-operands 1/1",
                        "return-parenthesized 1/2", "ternaries 0/16", "complex-functions 0/1",
                        "erosion 0/17", "decisions 4/12", "long-functions 0/1", "deep-functions 0/1",
                        "function-length 12/1", "early-exits 2/16", "null-checks 1/16",
                        "catch-blocks 0/16", "qualified-names 3/16", "repeated-qualifier 0/1",
                        "repeated-outer-names 0/0", "wildcard-imports 0/0")), cpp.toString());

        StringBuilder eleven = new StringBuilder("class G {\n    int g(int x) {\n");
        for (int k = 0; k < 10; k++) {
            eleven.append("        if (x > ").append(k).append(") x--;\n");
        }
        eleven.append("        return x;\n    }\n    int h() {\n        return 1;\n    }\n}\n");
        Tally heavy = whole(SourceFile.of("G.java", eleven.toString(), Lexer.Dialect.JAVA, false,
                false, false, false), true);
        check("style: the mass of a function is its complexity times the root of its code"
                        + " lines: 6 root 14 + 6 root 16 = 46.45 in StyleNotes.java, none of it"
                        + " above complexity 10; a function of complexity 11 and 13 lines beside"
                        + " one of complexity 1 and 3 lines has an erosion of 11 root 13 over"
                        + " 11 root 13 + root 3 = 95.8 %",
                Math.abs(whole(file("java/StyleNotes.java"), true).base(Feature.EROSION)
                        - (6 * Math.sqrt(14) + 24)) < 1e-9
                        && Math.abs(heavy.hits(Feature.EROSION) - 11 * Math.sqrt(13)) < 1e-9
                        && Math.abs(heavy.base(Feature.EROSION) - 11 * Math.sqrt(13)
                        - Math.sqrt(3)) < 1e-9 && heavy.text(Feature.EROSION).equals("95.8 %"),
                heavy.hits(Feature.EROSION) + "/" + heavy.base(Feature.EROSION));

        StringBuilder six = new StringBuilder("void f() {\n");
        for (int k = 0; k < 6; k++) {
            six.append("  std::puts(\"x\");\n").append(k < 2 ? "  io::flush();\n" : "");
        }
        six.append("}\n");
        Tally t = whole(SourceFile.of("six.cpp", six.toString(), Lexer.Dialect.CPP, false, false,
                false, false), false);
        check("style: a namespace written out six times in a file is one that is repeated; one"
                        + " written out twice is not",
                t.hits(Feature.REPEATED_QUALIFIER) == 1 && t.base(Feature.REPEATED_QUALIFIER) == 2
                        && t.hits(Feature.QUALIFIED_NAMES) == 8,
                t.hits(Feature.REPEATED_QUALIFIER) + "/" + t.base(Feature.REPEATED_QUALIFIER)
                        + ", " + t.hits(Feature.QUALIFIED_NAMES) + " qualified names");
        StringBuilder outer = new StringBuilder("import java.util.Map;\nclass O {\n");
        for (int k = 0; k < 6; k++) {
            outer.append("    Map.Entry<String, String> e").append(k).append(";\n")
                    .append(k < 2 ? "    Thread.State s" + k + " = Thread.State.valueOf(\"NEW\");\n"
                            : "");
        }
        outer.append("    double most = Double.MAX_VALUE;\n}\n");
        Tally o = whole(SourceFile.of("O.java", outer.toString(), Lexer.Dialect.JAVA, false,
                false, false, false), true);
        check("style: of ten names written with their outer class, the six of a name written"
                        + " so six times are counted, and the four of a name written so four"
                        + " times are not; a constant and a call are no such name",
                o.hits(Feature.REPEATED_OUTER_NAMES) == 6
                        && o.base(Feature.REPEATED_OUTER_NAMES) == 10,
                o.hits(Feature.REPEATED_OUTER_NAMES) + "/"
                        + o.base(Feature.REPEATED_OUTER_NAMES));
        Tally shares = new Tally();
        shares.add(Feature.BRACED_BODIES, 4, 8);
        shares.add(Feature.NULL_CHECKS, 1, 36);
        shares.add(Feature.NAME_LENGTH, 29, 7);
        check("style: a share is hits over base, a rate is given in its lines, a mean is the"
                        + " sum over the count; nothing counted gives no value",
                shares.value(Feature.BRACED_BODIES) == 0.5
                        && Math.abs(shares.value(Feature.NULL_CHECKS) - 1000.0 / 36) < 1e-9
                        && Math.abs(shares.value(Feature.NAME_LENGTH) - 29.0 / 7) < 1e-9
                        && Double.isNaN(shares.value(Feature.TERNARIES))
                        && shares.text(Feature.BRACED_BODIES).equals("50.0 %")
                        && shares.text(Feature.NULL_CHECKS).equals("27.78")
                        && shares.text(Feature.TERNARIES).equals("n/a"),
                shares.text(Feature.BRACED_BODIES) + " " + shares.text(Feature.NULL_CHECKS));
    }

    // ---- by who wrote the lines -------------------------------------------------------------

    private void buckets() throws IOException {
        SourceFile f = file("java/StyleNotes.java");
        Tally[] two = {new Tally(), new Tally()};
        Style.count(f, true, line -> line >= 29 && line <= 45 ? 1 : 0, two);
        Tally sum = new Tally();
        sum.add(two[0]);
        sum.add(two[1]);
        check("style: with lines 29 to 45 counted apart, each count goes with its line, a"
                        + " function goes with the greater part of its lines, and the two"
                        + " tallies add up to the whole",
                two[1].hits(Feature.BRACED_BODIES) == 1 && two[1].base(Feature.BRACED_BODIES) == 4
                        && two[0].hits(Feature.BRACED_BODIES) == 3
                        && two[1].hits(Feature.FUNCTION_LENGTH) == 16
                        && two[1].base(Feature.FUNCTION_LENGTH) == 1
                        && two[0].hits(Feature.FUNCTION_LENGTH) == 14
                        && two[1].hits(Feature.COMMENT_LINES) == 1
                        && two[1].base(Feature.COMMENT_LINES) == 16
                        && two[0].base(Feature.COMMENT_LINES) == 20
                        && two[1].hits(Feature.NAME_LENGTH) == 2
                        && two[1].base(Feature.NAME_LENGTH) == 2
                        && counts(sum).equals(counts(whole(f, true))),
                counts(two[1]).toString());
    }

    // ---- the distance between two profiles --------------------------------------------------

    private static Difference between(Feature f, double hits, double base, double refHits,
                                      double refBase) {
        Tally a = new Tally();
        Tally b = new Tally();
        a.add(f, hits, base);
        b.add(f, refHits, refBase);
        return Difference.between(f, a, b);
    }

    private void differences() {
        Difference share = between(Feature.BRACED_BODIES, 90, 100, 50, 100);
        Difference less = between(Feature.BRACED_BODIES, 50, 100, 90, 100);
        Difference rate = between(Feature.NULL_CHECKS, 10, 1000, 5, 1000);
        Difference mean = between(Feature.NAME_LENGTH, 520, 100, 500, 100);
        check("style: shares of 90 % and 50 % lie 0.927 apart by Cohen's h, which is strong;"
                        + " rates of 10 and 5 in 1000 lines have the log ratio 0.647, which is"
                        + " clear; means of 5.2 and 5.0 are the same",
                Math.abs(share.effect() - 0.927295) < 1e-6
                        && share.words().equals("strongly more")
                        && less.words().equals("strongly less")
                        && Math.abs(rate.effect() - Math.log(10.5 / 5.5)) < 1e-12
                        && rate.words().equals("clearly more") && mean.words().equals("the same"),
                share.effect() + " " + rate.effect() + " " + mean.words());
        check("style: a share counted fewer than 30 times, or a rate over fewer than 300 lines,"
                        + " is not compared",
                between(Feature.BRACED_BODIES, 20, 29, 50, 100).level() == Difference.Level.TOO_FEW
                        && between(Feature.NULL_CHECKS, 3, 299, 5, 1000).level()
                        == Difference.Level.TOO_FEW
                        && between(Feature.BRACED_BODIES, 27, 30, 27, 30).level()
                        == Difference.Level.SAME, "");
    }

    // ---- the profile as a file --------------------------------------------------------------

    private void files() throws IOException {
        SourceFile f = file("java/StyleNotes.java");
        SourceFile test = SourceFile.of("StyleTest.java", f.text(), Lexer.Dialect.JAVA, true,
                false, false, false);
        Profile p = Profile.of("demo", new Corpus(Lexer.Dialect.JAVA, List.of(f, test)),
                "2026-07-01", "abc123").withRules(java.util.Map.of("some-rule",
                new double[] {2, 40}));
        String csv = StyleFiles.profileCsv(p);
        Path file = Files.createTempFile("aji-profile", ".csv");

        try {
            Files.writeString(file, csv, StandardCharsets.UTF_8);
            Profile back = StyleFiles.readProfile(file);
            check("profile: it counts the production files alone, and is written and read back"
                            + " with where it came from",
                    p.files() == 1 && p.lines() == 40 && csv.startsWith("aji-profile,1\n"
                            + "project,demo\nlanguage,java\nas_of,2026-07-01\nrevision,abc123\n"
                            + "files,1\nlines,40\nfeature,hits,base\nbraced-bodies,4,8\n")
                            && back.project().equals("demo") && back.language().equals("java")
                            && back.asOf().equals("2026-07-01") && back.files() == 1
                            && back.lines() == 40 && csv.endsWith("\nrule:some-rule,2,40\n")
                            && back.rules().get("some-rule")[0] == 2
                            && back.rules().get("some-rule")[1] == 40
                            && counts(back.tally()).equals(counts(p.tally()))
                            && p.label().equals("demo as of 2026-07-01 (Java, 1 files, 40 lines)"),
                    csv.replace("\n", "|").substring(0, 120));
            Files.writeString(file, "feature,hits,base\n", StandardCharsets.UTF_8);
            boolean refused = false;
            try {
                StyleFiles.readProfile(file);
            } catch (IOException ex) {
                refused = true;
            }
            Files.writeString(file, csv.replace("braced-bodies", "no-such"),
                    StandardCharsets.UTF_8);
            boolean unknown = false;
            try {
                StyleFiles.readProfile(file);
            } catch (IOException ex) {
                unknown = ex.getMessage().contains("no feature is called no-such");
            }
            check("profile: a file that is no profile, or names an unknown feature, is refused",
                    refused && unknown, "");
        } finally {
            Files.deleteIfExists(file);
        }

        Tally twice = Profile.sum(List.of(p, p));
        check("profile: the counts of two profiles add",
                twice.hits(Feature.BRACED_BODIES) == 8 && twice.base(Feature.BRACED_BODIES) == 16,
                "");
    }

    // ---- the report section -----------------------------------------------------------------

    private void section() {
        Tally ai = new Tally();
        ai.add(Feature.BRACED_BODIES, 30, 100);
        ai.add(Feature.NULL_CHECKS, 4, 400);
        Tally person = new Tally();
        person.add(Feature.BRACED_BODIES, 85, 100);
        Tally base = new Tally();
        base.add(Feature.BRACED_BODIES, 90, 100);
        base.add(Feature.NULL_CHECKS, 5, 500);
        Tally[] byLabel = new Tally[3];
        byLabel[Provenance.NONE] = new Tally();
        byLabel[Provenance.PERSON] = person;
        byLabel[Provenance.AI] = ai;
        long[] lines = new long[3];
        lines[Provenance.AI] = 400;
        lines[Provenance.PERSON] = 500;
        Profile baseline = new Profile("old", "cpp", "2026-07-01", "abc", 3, 500, base);
        StyleWriter.Input with = new StyleWriter.Input(byLabel, lines, List.of(baseline), null,
                List.of());
        String text = StyleWriter.text(with).replace("\r", "");
        String csv = StyleWriter.csv(with);
        check("STYLE: the AI-written lines are compared with the baseline, and the feature"
                        + " that differs comes first",
                text.contains("Compared: the lines recorded as AI-written with the baseline."
                        + " 1 of the 35 features differ.")
                        && text.contains("    old as of 2026-07-01 (C++, 3 files, 500 lines)\n")
                        && text.contains("  baseline  AI-written  a person's       all  compared\n"
                        + "    braced-bodies ")
                        && text.matches("(?s).*\n    braced-bodies +90\\.0 % +30\\.0 % +85\\.0 %"
                        + " +57\\.5 %  strongly less \\(h -1\\.34\\)\n.*")
                        && text.matches("(?s).*\n    null-checks +10\\.00 +10\\.00 +n/a +10\\.00"
                        + "  the same \\(log ratio \\+0\\.02\\)\n.*")
                        && csv.contains("\nbraced-bodies,share,1,90,100,0.900000,30,100,0.300000,"
                        + "85,100,0.850000,0,0,,0.575000,-1.3388,strongly less,"),
                text);
        Tally then = new Tally();
        then.add(Feature.EROSION, 30, 100);
        then.add(Feature.COMPLEX_FUNCTIONS, 2, 20);
        StyleWriter.Input timed = new StyleWriter.Input(byLabel, lines, List.of(baseline), null,
                List.of(), new Profile("old", "cpp", "2026-07-01", "abcdef0123456789", 3, 500,
                then));
        String erosion = StyleWriter.text(timed).replace("\r", "");
        check("STYLE: erosion is set out by itself, for the project as it stands, as it stood"
                        + " before the adoption date, by who wrote the lines and for the"
                        + " baseline; the figure before the date goes to measures.csv",
                erosion.contains("  Erosion beside the share of ORIGIN:")
                        && erosion.matches("(?s).*\n    the project as it stands +n/a   0 functions\n"
                        + "    as it stood before 2026-07-01 +30\\.0 %   20 functions, commit"
                        + " abcdef0123\n    the lines recorded as AI-written +n/a   0 functions\n.*")
                        && erosion.matches("(?s).*\n    the baseline +n/a   0 functions\n.*")
                        && !text.contains("as it stood before")
                        && StyleWriter.measuresRows(timed).startsWith(
                        "erosion_before_adoption,0.300000000,")
                        && StyleWriter.measuresRows(with).isEmpty(),
                erosion + StyleWriter.measuresRows(timed));
        Tally aiMore = new Tally();
        aiMore.add(ai);
        aiMore.add(Feature.TERNARIES, 8, 400);
        aiMore.add(Feature.TAB_INDENT, 0, 100);
        aiMore.add(Feature.CUDDLED_ELSE, 100, 100);
        aiMore.add(Feature.DEEP_FUNCTIONS, 2, 100);
        Tally baseMore = new Tally();
        baseMore.add(base);
        baseMore.add(Feature.TERNARIES, 1, 1000);
        baseMore.add(Feature.TAB_INDENT, 8, 100);
        baseMore.add(Feature.CUDDLED_ELSE, 10, 100);
        baseMore.add(Feature.DEEP_FUNCTIONS, 40, 100);
        StyleWriter.Input briefed = new StyleWriter.Input(new Tally[] {new Tally(), person,
                aiMore}, lines, List.of(new Profile("old", "cpp", "2026-07-01", "abc", 3, 500,
                baseMore)), null, List.of());
        String brief = aji.io.StyleBrief.text(briefed, "demo").replace("\r", "");
        check("style brief: a habit that the code leaves becomes an instruction with both"
                        + " figures: braces, where the author has them in 90 % of bodies and"
                        + " the code in 30 %; if and else for the conditional operator, which"
                        + " the code has 20 times as often; else on a line of its own, since"
                        + " the author joins it to the brace in 10 % of cases and the code"
                        + " always. Nothing is asked where the code is on the author's side"
                        + " (no tabs, where the author has few), where the two are the same,"
                        + " or where it would ask for deeper nesting; and without a baseline"
                        + " there is no brief",
                brief.contains("\n## Where the code departs clearly from the author\n")
                        && brief.contains("\n- Put the body of every if, else, for, while and do"
                        + " in braces. The author: 90.0 %; the lines recorded as AI-written:"
                        + " 30.0 %. (`braced-bodies`, strongly less)\n")
                        && brief.contains("\n- Write if and else in place of the conditional"
                        + " operator. The author: 1.00 in 1000 lines; the lines recorded as"
                        + " AI-written: 20.00 in 1000 lines. (`ternaries`, strongly more)\n")
                        && brief.contains("\n- Put else on a line of its own, under the closing"
                        + " brace. The author: 10.0 %; ")
                        && !brief.contains("tabs") && !brief.contains("null")
                        && !brief.contains("nest")
                        && brief.contains("- old as of 2026-07-01 (C++, 3 files, 500 lines)\n")
                        && aji.io.StyleBrief.text(new StyleWriter.Input(byLabel, lines, List.of(),
                        null, List.of()), "demo").isEmpty(), brief);
        StyleWriter.Input own = new StyleWriter.Input(byLabel, lines, List.of(), null, List.of());
        StyleWriter.Input bare = new StyleWriter.Input(new Tally[] {ai, new Tally(), new Tally()},
                new long[] {400, 0, 0}, List.of(), null, List.of());
        String ownText = StyleWriter.text(own).replace("\r", "");
        String bareText = StyleWriter.text(bare).replace("\r", "");
        check("STYLE: without a baseline the AI-written lines are compared with the project's"
                        + " own older lines, and with neither nothing is compared",
                ownText.contains("Compared: the lines recorded as AI-written with"
                        + " the lines that are a person's by the date.")
                        && ownText.contains("strongly less (h -1.19)")
                        && bareText.contains("Compared: nothing.")
                        && bareText.matches("(?s).*\n    braced-bodies +30\\.0 %  \n.*"),
                bareText);
    }

    // ---- the files of a commit --------------------------------------------------------------

    private void chosen() {
        ProjectSpec spec = new ProjectSpec("demo", Path.of("."), Language.JAVA, List.of("src"),
                List.of(), List.of(Glob.of("src/gen/**")), true, List.of(Glob.of("src/test/**")),
                List.of());
        List<String> kept = new ArrayList<>();

        for (String path : List.of("src/a/A.java", "lib/B.java", "src/gen/C.java",
                "src/test/T.java", "src/a/readme.md", "src/build/X.java", "src/Main.java")) {
            if (GitTree.chosen(spec, path)) {
                kept.add(path);
            }
        }

        check("as of a date: the files of a commit are chosen as the files on disk are, by"
                        + " language, source directory, exclusion and test pattern",
                kept.equals(List.of("src/a/A.java", "src/Main.java")), kept.toString());
        GitTree.Snapshot none = GitTree.asOf(new ProjectSpec("nowhere",
                Path.of(System.getProperty("java.io.tmpdir")), Language.JAVA, List.of(), List.of(),
                List.of(), true, List.of(), List.of()), "1990-01-01");
        check("as of a date: a folder outside git, or a date before the first commit, gives no"
                        + " files and says why",
                none.corpus().files().isEmpty() && none.notes().size() == 1, none.notes().toString());
    }

    // ---- the evidence of a function ---------------------------------------------------------

    private void evidence() {
        Tally author = new Tally();
        author.add(Feature.BRACED_BODIES, 90, 100);
        author.add(Feature.BLANK_LINES_IN_BODIES, 200, 1000);
        author.add(Feature.TERNARIES, 1, 200);              // too few lines to be evidence
        Tally ai = new Tally();
        ai.add(Feature.BRACED_BODIES, 30, 100);
        ai.add(Feature.BLANK_LINES_IN_BODIES, 4, 1000);
        ai.add(Feature.TERNARIES, 9, 200);
        Profile authorSide = new Profile("mine", "java", "2026-07-01", "abc", 9, 1000, author,
                java.util.Map.of("some-rule", new double[] {1, 1000}));
        Profile aiSide = new Profile("theirs", "java", Profile.AI_LINES, "", 9, 1000, ai,
                java.util.Map.of("some-rule", new double[] {9, 1000}));
        Evidence.Model model = Evidence.Model.of(List.of(authorSide), List.of(aiSide));
        Tally one = new Tally();
        one.add(Feature.BRACED_BODIES, 1, 1);
        one.add(Feature.BLANK_LINES_IN_BODIES, 3, 10);
        double braced = Math.log((31.0 / 102) / (91.0 / 102));
        double blank = 3 * Math.log(4.5 / 200.5) - 10 * (0.0045 - 0.2005);
        check("evidence: one braced body counts ln(0.304 / 0.892) = -1.077 toward the author"
                        + " whose bodies are in braces; three blank lines in ten count"
                        + " 3 ln(0.0045 / 0.2005) + 10 * 0.196 = -9.430; a rule found 9 times in"
                        + " 1000 AI-written lines and once in the author's counts ln(9.5 / 1.5)"
                        + " for each finding",
                Math.abs(Evidence.part(Feature.BRACED_BODIES, one, model) - braced) < 1e-12
                        && Math.abs(braced + 1.076872) < 1e-6
                        && Math.abs(Evidence.part(Feature.BLANK_LINES_IN_BODIES, one, model)
                        - blank) < 1e-12 && Math.abs(blank + 9.430211) < 1e-6
                        && Math.abs(Evidence.poisson(1, 10, 0.0095, 0.0015)
                        - (Math.log(9.5 / 1.5) - 0.08)) < 1e-12
                        && model.used().equals(List.of("braced-bodies", "blank-lines-in-bodies",
                        "some-rule")),
                braced + " " + blank + " " + model.used());

        String text = """
                class E {
                    int a(int x) {
                        if (x > 1) x--;
                        if (x > 2) x--;
                        if (x > 3) x--;
                        x += 1;
                        x += 2;
                        x += 3;
                        x += 4;
                        x += 5;
                        x += 6;
                        x += 7;
                        x += 8;
                        return x;
                    }
                    int b(int x) {
                        if (x > 1) {
                            x--;
                        }

                        if (x > 2) {
                            x--;
                        }

                        x += 1;
                        x += 2;
                        return x;
                    }
                    int c() {
                        return 1;
                    }
                }
                """;
        Corpus corpus = new Corpus(Lexer.Dialect.JAVA, List.of(SourceFile.of("E.java", text,
                Lexer.Dialect.JAVA, false, false, false, false)));
        Evidence.Model plain = Evidence.Model.of(
                List.of(new Profile("mine", "java", "2026-07-01", "abc", 9, 1000, author)),
                List.of(new Profile("theirs", "java", Profile.AI_LINES, "", 9, 1000, ai)));
        List<Evidence.Judgment> judged = Evidence.judge(corpus, Findings.none(), plain, 4.0);
        Evidence.Judgment withRule = Evidence.judge(corpus, Findings.none(), model, 4.0).get(0);
        Evidence.Judgment a = judged.get(0);
        Evidence.Judgment b = judged.get(1);
        check("evidence: a function with three bare bodies and no blank line in twelve is"
                        + " judged AI-written at +4.0, each part at its limit of 2.0; one with"
                        + " braces and blank lines is the author's at -4.0; one of three lines"
                        + " is not judged",
                judged.size() == 3 && a.verdict() == 1 && a.evidence() == 4.0
                        && a.parts().size() == 2 && a.parts().get(0).value() == 2.0
                        && b.verdict() == -1 && b.evidence() == -4.0
                        && judged.get(2).verdict() == 0 && judged.get(2).parts().isEmpty()
                        && Evidence.judge(corpus, Findings.none(), plain, 4.5).get(0).verdict() == 0,
                a.evidence() + " " + b.evidence());
        check("evidence: a rule that the AI-written lines break more often takes 14 * 0.008 ="
                        + " 0.112 from a function of 14 lines in which it finds nothing, and"
                        + " the function falls below the threshold",
                Math.abs(withRule.evidence() - 3.888) < 1e-9 && withRule.verdict() == 0
                        && withRule.parts().get(2).id().equals("some-rule"),
                String.valueOf(withRule.evidence()));
        EstimateWriter.Input in = new EstimateWriter.Input(List.of(authorSide), List.of(aiSide),
                plain, judged, List.of(), 4.0, 10);
        String section = EstimateWriter.text(in, Findings.none()).replace("\r", "");
        String csv = EstimateWriter.csv(in, Findings.none(), Provenance.none(""));
        check("ESTIMATE: the section names both sides and the function judged AI-written with"
                        + " what says so, and the table has a row for each function",
                section.contains("  Judged: 3 functions; 1 AI-written, 1 the author's, 1 not"
                        + " judged.\n")
                        && section.contains("    mine as of 2026-07-01 (Java, 9 files, 1000 lines)\n")
                        && section.contains("    theirs, the lines recorded as AI-written (Java,"
                        + " 9 files, 1000 lines)\n")
                        && section.matches("(?s).*\n +\\+4\\.0 +14  none +a, line 2 of E\\.java\n"
                        + " +braced-bodies \\+2\\.0, blank-lines-in-bodies \\+2\\.0\n.*")
                        && csv.lines().count() == 4
                        && csv.contains("\"E.java\",2,\"a\",14,4.000,ai,0,0,")
                        && csv.contains("\"E.java\",16,\"b\",11,-4.000,author,0,0,")
                        && csv.contains("\"E.java\",29,\"c\",3,0.000,,0,0,"),
                section + csv);
    }

    // ---- the evidence of a commit -----------------------------------------------------------

    /** Functions of 7 code lines each: with braces and a blank line, or with neither. */
    private static void functions(StringBuilder text, List<Integer> commitOf, int commit,
                                  int count, boolean braces) {
        for (int k = 0; k < count; k++) {
            String body = braces
                    ? "    int f(int x) {\n        if (x > 1) {\n            x--;\n        }\n\n"
                    + "        x += 1;\n        return x;\n    }\n"
                    : "    int f(int x) {\n        if (x > 1) x--;\n        x += 1;\n"
                    + "        x += 2;\n        x += 3;\n        return x;\n    }\n";
            text.append(body);
            body.lines().forEach(l -> commitOf.add(commit));
        }
    }

    private void commits() {
        Tally author = new Tally();
        author.add(Feature.BRACED_BODIES, 90, 100);
        author.add(Feature.BLANK_LINES_IN_BODIES, 200, 1000);
        Tally ai = new Tally();
        ai.add(Feature.BRACED_BODIES, 30, 100);
        ai.add(Feature.BLANK_LINES_IN_BODIES, 4, 1000);
        Evidence.Model model = Evidence.Model.of(
                List.of(new Profile("mine", "java", "2026-07-01", "abc", 9, 1000, author)),
                List.of(new Profile("theirs", "java", Profile.AI_LINES, "", 9, 1000, ai)));
        Evidence.Model pooled = model.forCommits();
        Tally one = new Tally();
        one.add(Feature.BRACED_BODIES, 1, 1);
        one.add(Feature.BLANK_LINES_IN_BODIES, 3, 10);
        double braced = Math.log(31.2 / 91.2);
        double lines = 1000 + 0.5 / 0.102;
        double blank = 3 * Math.log(4.5 / 200.5) - 10 * (4.5 - 200.5) / lines;
        check("commits: the smoothing for a commit adds the two cases of a share at the share"
                        + " of both sides together, 120 of 200, so one braced body counts"
                        + " ln(31.2 / 91.2) = -1.073; and the half occurrence of a rate over"
                        + " 0.5 / 0.102 = 4.9 more lines, so three blank lines in ten count"
                        + " -9.440",
                Math.abs(Evidence.part(Feature.BRACED_BODIES, one, pooled) - braced) < 1e-12
                        && Math.abs(braced + 1.072637) < 1e-6
                        && Math.abs(Evidence.part(Feature.BLANK_LINES_IN_BODIES, one, pooled)
                        - blank) < 1e-12 && Math.abs(blank + 9.439772) < 1e-6,
                braced + " " + blank);
        Tally small = new Tally();
        small.add(Feature.BRACED_BODIES, 10, 100);
        small.add(Feature.TERNARIES, 0, 300);
        Tally large = new Tally();
        large.add(Feature.BRACED_BODIES, 100, 1000);
        large.add(Feature.TERNARIES, 0, 3000);
        Evidence.Model same = new Evidence.Model(small, java.util.Map.of(), large,
                java.util.Map.of());
        Tally big = new Tally();
        big.add(Feature.BRACED_BODIES, 0, 500);
        big.add(Feature.TERNARIES, 0, 1000);
        check("commits: two sides of different sizes that show the same give a commit no"
                        + " evidence, and a feature that neither side has a case of gives none;"
                        + " with the smoothing for a function, 1000 lines without a conditional"
                        + " operator would count 1000 * (0.5 / 300 - 0.5 / 3000) = 1.5",
                Math.abs(Evidence.part(Feature.BRACED_BODIES, big, same.forCommits())) < 1e-9
                        && Evidence.part(Feature.TERNARIES, big, same.forCommits()) == 0
                        && Math.abs(Evidence.part(Feature.TERNARIES, big, same) - 1.5) < 1e-9,
                Evidence.part(Feature.BRACED_BODIES, big, same.forCommits()) + " "
                        + Evidence.part(Feature.TERNARIES, big, same));

        StringBuilder text = new StringBuilder("class C {\n");
        List<Integer> of = new ArrayList<>(List.of(0));
        functions(text, of, 1, 70, true);                   // a person's, 490 code lines
        functions(text, of, 2, 70, true);                   // a person's
        functions(text, of, 3, 70, false);                  // AI-written
        functions(text, of, 4, 70, false);                  // AI-written
        functions(text, of, 5, 10, false);                  // no record, written like the AI's
        functions(text, of, 6, 10, true);                   // no record, written like the person's
        text.append("    int t() {\n        return 1;\n    }\n}\n");
        of.addAll(List.of(7, 7, 7, 0));
        Corpus corpus = new Corpus(Lexer.Dialect.JAVA, List.of(SourceFile.of("C.java",
                text.toString(), Lexer.Dialect.JAVA, false, false, false, false)));
        byte[] recorded = {Provenance.PERSON, Provenance.PERSON, Provenance.AI, Provenance.AI,
                Provenance.NONE, Provenance.NONE, Provenance.NONE};
        List<Provenance.Commit> list = new ArrayList<>();
        for (int k = 0; k < recorded.length; k++) {
            list.add(new Provenance.Commit(String.valueOf((char) ('a' + k)).repeat(40),
                    1790000000L + 86400L * k, recorded[k]));
        }
        int[] commitOf = of.stream().mapToInt(Integer::intValue).toArray();
        byte[] labels = new byte[commitOf.length];
        for (int l = 0; l < labels.length; l++) {
            labels[l] = commitOf[l] == 0 ? Provenance.NONE : recorded[commitOf[l] - 1];
        }
        Provenance record = new Provenance(java.util.Map.of("C.java", labels), "test", List.of(),
                0, java.util.Map.of("C.java", commitOf), list);
        List<CommitEvidence.Judgment> own = CommitEvidence.judge(corpus, record,
                Findings.none(), null, 2.0);
        StringBuilder seen = new StringBuilder();
        own.forEach(j -> seen.append(j.codeLines()).append(':').append(j.evidence()).append(':')
                .append(j.verdict()).append(' '));
        boolean exact = true;
        int[] verdicts = {-1, -1, 1, 1, 1, -1, 0};
        int[] code = {490, 490, 490, 490, 70, 70, 3};
        for (int k = 0; k < own.size(); k++) {
            exact &= own.get(k).verdict() == verdicts[k] && own.get(k).codeLines() == code[k]
                    && Math.abs(own.get(k).evidence() - 4.0 * verdicts[k]) < 1e-9
                    && own.get(k).files() == 1 && (k == 6 || Double.isNaN(own.get(k).outside()));
        }
        check("commits: with the project's own record as the two sides, a commit written"
                        + " without braces and blank lines counts +2.0 for each and is judged"
                        + " AI-written at twice the threshold of 2.0, one written with them is"
                        + " the author's, a recorded commit is judged by the rest of the record,"
                        + " and a commit of three code lines is not judged",
                own.size() == 7 && exact && own.get(4).parts().get(0).value() == 2.0, seen.toString());
        byte[] fewer = recorded.clone();
        fewer[1] = Provenance.NONE;
        List<Provenance.Commit> other = new ArrayList<>();
        for (int k = 0; k < fewer.length; k++) {
            other.add(new Provenance.Commit(list.get(k).id(), list.get(k).time(), fewer[k]));
        }
        Provenance thin = new Provenance(java.util.Map.of("C.java", labels), "test", List.of(), 0,
                java.util.Map.of("C.java", commitOf), other);
        List<CommitEvidence.Judgment> alone = CommitEvidence.judge(corpus, thin,
                Findings.none(), null, 2.0);
        check("commits: the only commit of a person cannot be judged by the project's own"
                        + " record, since without it no line of a person is left; the others"
                        + " are judged with it as the author's side",
                alone.get(0).verdict() == 0 && Double.isNaN(alone.get(0).own())
                        && alone.get(1).verdict() == -1 && alone.get(4).verdict() == 1,
                alone.get(0).own() + " " + alone.get(1).evidence());
        List<CommitEvidence.Judgment> both = CommitEvidence.judge(corpus, record,
                Findings.none(), model, 4.0);
        check("commits: with references from other code as well, the two sums are added:"
                        + " +4.0 and +4.0 reach twice the threshold of 4.0; one pair alone does"
                        + " not; and a record without commits judges none",
                both.get(4).verdict() == 1 && Math.abs(both.get(4).evidence() - 8.0) < 1e-9
                        && Math.abs(both.get(4).outside() - 4.0) < 1e-9
                        && Math.abs(both.get(4).own() - 4.0) < 1e-9
                        && both.get(5).verdict() == -1 && both.get(6).verdict() == 0
                        && CommitEvidence.judge(corpus, record, Findings.none(), null, 4.0)
                        .get(4).verdict() == 0
                        && CommitEvidence.judge(corpus, Provenance.none(""), Findings.none(),
                        model, 4.0).isEmpty(),
                both.get(4).outside() + " " + both.get(4).own());

        Origin.LineVerdicts byCommit = (f, line) -> CommitEvidence.verdict(both, record,
                f.path(), line);
        Origin plain = Origin.of(corpus, record, (f, fn) -> 0, byCommit, true);
        Origin.Counts c = plain.total();
        Origin over = Origin.of(corpus, record, (f, fn) -> 1, byCommit, true);
        check("ORIGIN: the lines of a commit judged AI-written are AI-written by estimate and"
                        + " those of one judged the author's are a person's; the trial counts"
                        + " every recorded line under the verdict of its commit",
                c.code() == 2105 && c.aiRecorded() == 980 && c.personRecorded() == 980
                        && c.aiEstimated() == 70 && c.personEstimated() == 70 && c.unknown() == 5
                        && plain.tried().equals(new Origin.Tried(980, 980, 0, 980, 0, 980))
                        && plain.tried().falsePositiveRate() == 0
                        && plain.tried().foundRate() == 1
                        && Origin.of(corpus, record, (f, fn) -> 0, true).tried() == null,
                c + " " + plain.tried());
        check("ORIGIN: the verdict of a commit goes before that of a function, which decides"
                        + " only where the commit is not judged; a line outside every function"
                        + " and every commit stays unknown",
                over.total().personEstimated() == 70 && over.total().aiEstimated() == 73
                        && over.total().unknown() == 2, over.total().toString());

        EstimateWriter.Input in = new EstimateWriter.Input(List.of(), List.of(), null, List.of(),
                own, 2.0, 10);
        String section = EstimateWriter.text(in, Findings.none()).replace("\r", "");
        String csv = EstimateWriter.commitsCsv(in);
        check("ESTIMATE: the section counts the commits by their record and their verdict,"
                        + " lists the judged commits that have no record, and the table has a"
                        + " row for each commit",
                section.contains("  No function is judged:")
                        && section.contains("A commit is judged at 4.0 or more either way")
                        && section.matches("(?s).*\n    recorded as AI-written +2 +2 \\( +980\\) +0"
                        + " \\( +0\\) +0 \\( +0\\)\n    a person's by the date +2 +0 \\( +0\\) +2"
                        + " \\( +980\\) +0 \\( +0\\)\n    with no record +3 +1 \\( +70\\) +1"
                        + " \\( +70\\) +1 \\( +3\\)\n.*")
                        && section.matches("(?s).*\n    AI-written +\\+4\\.0 +n/a +\\+4\\.0 +70 +1"
                        + "  2026-09-25  eeeeeeeeee\n.*")
                        && csv.lines().count() == 8
                        && csv.contains("\n" + "e".repeat(40) + ",2026-09-25,,70,1,,4.000,4.000,ai,")
                        && csv.contains("\n" + "a".repeat(40) + ",2026-09-21,person,490,1,,-4.000,"
                        + "-4.000,author,"),
                section + csv);
    }
}
