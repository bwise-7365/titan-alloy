package aji.selftest;

import aji.lex.Lexer;
import aji.lex.Token;
import aji.shape.CommentBlock;
import aji.shape.FileShape;
import aji.shape.Function;
import aji.shape.Shapes;
import aji.testing.Checks;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * The self-test of the infrastructure for findings and fixes (PLAN-slop.md, Sections 1 and 2):
 * the lexer with comments, the units of a file, and the parts built on them. The expected
 * values were worked out by hand from the fixture files in {@code fixtures/slop}.
 */
final class SlopSelfTest {

    private final Path fixtures;
    private final Checks checks;

    private SlopSelfTest(Path fixtures, Checks checks) {
        this.fixtures = fixtures.resolve("slop");
        this.checks = checks;
    }

    static void run(Path fixtures, Checks checks) throws IOException {
        SlopSelfTest t = new SlopSelfTest(fixtures, checks);
        System.out.println();
        System.out.println("Comments, functions and line counts, worked by hand");
        t.lexer();
        t.javaUnits();
        t.cppUnits();
        t.comments();
        new SlopPartsSelfTest(fixtures, checks).run();
        new SlopRulesSelfTest(fixtures, checks).run();
        new StyleSelfTest(fixtures, checks).run();
    }

    private void check(String name, boolean ok, String detail) {
        checks.check(name, ok, detail);
    }

    private String read(String file) throws IOException {
        return Files.readString(fixtures.resolve(file), StandardCharsets.UTF_8).replace("\r\n", "\n");
    }

    private FileShape shape(String file) throws IOException {
        String text = read(file);
        Lexer.Dialect d = file.endsWith(".java") ? Lexer.Dialect.JAVA : Lexer.Dialect.CPP;
        return Shapes.of(text, Lexer.all(text, d), d);
    }

    /** A function in one line: its name, complexity, nesting, statements and parameters. */
    private static String line(Function f) {
        return f.name() + " cc" + f.complexity() + " n" + f.nesting() + " s"
                + f.statements().size() + " " + f.params() + (f.test() ? " test" : "");
    }

    private static List<String> lines(FileShape s) {
        List<String> out = new ArrayList<>();
        s.functions().forEach(f -> out.add(line(f)));
        return out;
    }

    /** A comment block in one line: form, lines, flags and the line of the next code. */
    private static String line(CommentBlock b) {
        return b.form() + " " + b.fromLine() + "-" + b.toLine() + (b.header() ? " header" : "")
                + (b.trailing() ? " trailing" : "") + " next" + b.nextCodeLine();
    }

    private void functions(String file, String... expected) throws IOException {
        List<String> found = lines(shape(file));
        check(file + ": the functions, with complexity, nesting, statements and parameters",
                found.equals(List.of(expected)), found.toString());
    }

    // ---- A1: the lexer ----------------------------------------------------------------------

    private void lexer() throws IOException {
        boolean same = true;
        boolean offsets = true;
        boolean comments = true;

        for (String file : List.of("java/Named.java", "java/Counter.java", "cpp/comments6.cpp",
                "cpp/shapes1.cpp", "cpp/shapes2.h")) {
            String text = read(file);
            Lexer.Dialect d = file.endsWith(".java") ? Lexer.Dialect.JAVA : Lexer.Dialect.CPP;
            List<Token> all = Lexer.all(text, d);
            same &= Shapes.code(all).equals(Lexer.tokens(text, d));
            for (Token t : all) {
                String span = text.substring(t.start(), t.end());
                switch (t.kind()) {
                    case IDENT, NUMBER, PUNCT, COMMENT -> offsets &= span.equals(t.text());
                    default -> offsets &= !span.isEmpty();
                }
                comments &= !t.isComment() || t.text().startsWith("//") || t.text().startsWith("/*");
            }
        }

        check("lexer: without its comments, the list with comments equals the list without",
                same, "");
        check("lexer: the offsets of an identifier, number, mark or comment give back its text",
                offsets, "");
        check("lexer: every comment token is a line comment or a block comment", comments, "");
        String text = "a = 1; // one\n#define X 2 /* in a line */ // after\n/** doc */ b();\n";
        List<String> kept = new ArrayList<>();

        for (Token t : Lexer.all(text, Lexer.Dialect.CPP)) {
            if (t.isComment()) {
                kept.add(t.line() + (t.isDocComment() ? " doc " : " ") + t.text());
            }
        }

        check("lexer: a comment inside a preprocessor line is kept, after the line's token",
                kept.equals(List.of("1 // one", "2 /* in a line */", "2 // after", "3 doc /** doc */")),
                kept.toString());
    }

    // ---- A2: the units ----------------------------------------------------------------------

    private void javaUnits() throws IOException {
        functions("java/Counter.java", "Counter cc1 n0 s1 [start]", "toString cc1 n0 s1 []",
                "add cc3 n1 s4 [item, f]", "done cc1 n0 s0 []");
        FileShape counter = shape("java/Counter.java");
        Function add = counter.functions().get(2);
        check("Counter.java: add keeps its annotation and modifiers, and done belongs to Visitor",
                add.marks().contains("@SuppressWarnings") && add.marks().contains("public")
                        && add.marks().contains("throws") && add.fromLine() == 27
                        && add.toLine() == 35 && counter.functions().get(1).marks().contains("@Override")
                        && counter.functions().get(3).owner().equals("Visitor")
                        && counter.functions().get(0).owner().equals("Counter"),
                add.marks() + " lines " + add.fromLine() + "-" + add.toLine());

        functions("java/Op.java", "applyAsInt cc1 n0 s1 [a, b]", "applyAsInt cc1 n0 s1 [a, b]",
                "Op cc1 n0 s1 []", "Op cc1 n0 s1 [sign]", "Pair cc2 n1 s1 []", "sum cc1 n0 s1 []",
                "run cc1 n0 s1 []", "twice cc2 n1 s3 [x]");

        functions("java/Decide.java", "grade cc12 n2 s8 [score, extra, notes]",
                "plain cc1 n0 s1 [a]");
        FileShape decide = shape("java/Decide.java");
        Function grade = decide.functions().get(0);
        check("Decide.java: grade has 35 code lines on lines 8 to 42, and mass 12 times root 35",
                grade.fromLine() == 8 && grade.toLine() == 42 && grade.codeLines() == 35
                        && Math.abs(grade.mass() - 12 * Math.sqrt(35)) < 1e-12
                        && decide.functions().get(1).codeLines() == 1,
                grade.fromLine() + "-" + grade.toLine() + ", " + grade.codeLines() + " lines");
        check("Decide.java: 45 lines are 41 of code and 4 blank",
                decide.lines() == 45 && decide.codeLines() == 41 && decide.commentLines() == 0
                        && decide.blankLines() == 4, counts(decide));

        functions("java/CounterTest.java", "addsOne cc1 n0 s1 [] test",
                "qualified cc1 n0 s0 [] test", "helper cc1 n0 s0 [values, names]");

        FileShape broken = shape("java/Broken.java");
        check("Broken.java: unmatched braces give no functions; comments and lines are still read",
                !broken.unitsFound() && broken.functions().isEmpty() && broken.comments().size() == 1
                        && broken.lines() == 8 && broken.codeLines() == 6
                        && broken.commentLines() == 1 && broken.blankLines() == 1, counts(broken));
    }

    private void cppUnits() throws IOException {
        functions("cpp/shapes1.cpp", "helper cc1 n0 s1 [a, b]", "Point cc1 n0 s0 [x, y]",
                "norm cc3 n1 s2 []", "operator== cc2 n0 s1 [a, b]", "twice cc1 n0 s2 [v]",
                "c_entry cc2 n1 s1 []");
        FileShape s1 = shape("cpp/shapes1.cpp");
        Function norm = s1.functions().get(2);
        Function twice = s1.functions().get(4);
        check("shapes1.cpp: norm belongs to Point and is const noexcept; twice starts at its template line",
                norm.owner().equals("Point") && norm.marks().contains("const")
                        && norm.marks().contains("noexcept") && s1.functions().get(1).owner().equals("Point")
                        && twice.fromLine() == 30 && twice.toLine() == 34 && twice.codeLines() == 5,
                norm.owner() + " " + norm.marks() + ", twice " + twice.fromLine() + "-" + twice.toLine());
        check("shapes1.cpp: 46 lines are 34 of code, 1 of comment and 11 blank",
                s1.lines() == 46 && s1.codeLines() == 34 && s1.commentLines() == 1
                        && s1.blankLines() == 11, counts(s1));

        functions("cpp/shapes2.h", "area cc1 n0 s1 []", "Widget cc1 n0 s0 [name]",
                "~Widget cc1 n0 s0 []", "name cc1 n0 s1 []", "as cc1 n0 s1 []",
                "refresh cc2 n1 s1 []");
        FileShape s2 = shape("cpp/shapes2.h");
        check("shapes2.h: the methods belong to Size and Widget, and the constructor is explicit",
                s2.functions().get(0).owner().equals("Size")
                        && s2.functions().get(1).owner().equals("Widget")
                        && s2.functions().get(1).marks().contains("explicit")
                        && s2.functions().get(5).owner().equals("Widget"),
                s2.functions().get(0).owner() + ", " + s2.functions().get(1).owner());

        functions("cpp/tests3.cpp", "Geometry.Norm cc1 n0 s1 [] test",
                "GeometryFixture.Moves cc2 n0 s2 [] test",
                "\"parses numbers\".\"[parse]\" cc1 n0 s1 [] test", "count_calls cc1 n0 s1 [n]");

        FileShape s4 = shape("cpp/shapes4.cpp");
        check("shapes4.cpp: braces split by conditional compilation give no functions",
                !s4.unitsFound() && s4.functions().isEmpty() && s4.lines() == 10
                        && s4.codeLines() == 10, counts(s4));

        functions("cpp/shapes5.cpp", "run cc7 n2 s5 [f, n]");
        Function run = shape("cpp/shapes5.cpp").functions().get(0);
        check("shapes5.cpp: a function with a try block ends at the brace before its catch",
                run.fromLine() == 3 && run.toLine() == 21 && run.codeLines() == 19,
                run.fromLine() + "-" + run.toLine() + ", " + run.codeLines() + " lines");
    }

    private static String counts(FileShape s) {
        return s.lines() + " lines: " + s.codeLines() + " code, " + s.commentLines()
                + " comment, " + s.blankLines() + " blank";
    }

    private void comments() throws IOException {
        FileShape named = shape("java/Named.java");
        List<String> found = new ArrayList<>();
        named.comments().forEach(b -> found.add(line(b)));
        check("Named.java: nine comment blocks with their forms, lines and flags",
                found.equals(List.of("LINE 1-2 header next4", "DOC 6-10 next11", "LINE 13-14 next15",
                        "LINE 15-15 trailing next17", "BLOCK 17-17 next17", "LINE 19-19 next22",
                        "DOC 20-21 next22", "BLOCK 23-23 trailing next23", "LINE 24-24 next25")),
                found.toString());
        check("Named.java: the prose of a block is its text without the comment markers",
                named.comments().get(1).prose().equals(List.of("Holds a name.", "", "@since 1.0"))
                        && named.comments().get(2).joined()
                        .equals("The name, never null because callers print it.")
                        && named.comments().get(5).prose().equals(List.of("a divider, not documentation"))
                        && named.comments().get(6).prose()
                        .equals(List.of("documentation in line form", "second line")),
                named.comments().get(1).prose() + " " + named.comments().get(5).prose());
        check("Named.java: 26 lines are 8 of code, 13 of comment and 5 blank",
                named.lines() == 26 && named.codeLines() == 8 && named.commentLines() == 13
                        && named.blankLines() == 5, counts(named));
        functions("java/Named.java", "set cc1 n0 s2 [name]");

        FileShape c6 = shape("cpp/comments6.cpp");
        List<String> blocks = new ArrayList<>();
        c6.comments().forEach(b -> blocks.add(line(b) + " " + b.prose()));
        check("comments6.cpp: seven comment blocks; a raw string holds no comment",
                blocks.equals(List.of(
                        "BLOCK 1-2 header next3 [Copyright (c) 2026 Example., SPDX-License-Identifier: MIT]",
                        "BLOCK 3-3 trailing next7 [why]", "LINE 3-3 trailing next7 [and more]",
                        "DOC 4-5 next7 [Module documentation., Second line.]",
                        "DOC 7-7 trailing next8 [trailing doc]",
                        "LINE 11-13 next14 [=========================, Section: helpers,"
                                + " =========================]",
                        "LINE 14-14 trailing next0 [done]")), blocks.toString());
        check("comments6.cpp: 14 lines are 6 of code, 7 of comment and 1 blank",
                c6.lines() == 14 && c6.codeLines() == 6 && c6.commentLines() == 7
                        && c6.blankLines() == 1, counts(c6));
        functions("cpp/comments6.cpp", "f cc1 n0 s0 []");
        FileShape s2 = shape("cpp/shapes2.h");
        check("shapes2.h: a documentation block after a directive is no file header",
                s2.comments().size() == 1 && !s2.comments().get(0).header()
                        && s2.comments().get(0).form() == CommentBlock.Form.DOC
                        && s2.comments().get(0).prose().equals(List.of("\\file shapes2.h", "A widget.")),
                s2.comments().toString());
    }
}
