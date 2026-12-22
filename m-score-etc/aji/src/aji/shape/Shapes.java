package aji.shape;

import aji.lex.Lexer;
import aji.lex.Token;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Set;

/**
 * Finds the comment blocks, the functions and the line counts of one file from its tokens.
 *
 * <p>No parser is used. A function is recognized by its form: outside any function body, a
 * name followed by a parameter list and then an opening brace. The rules are stated at
 * {@link Finder}. Where the braces of a file do not match, the functions are not reported and
 * {@link FileShape#unitsFound} is false.
 */
public final class Shapes {

    private Shapes() {
    }

    /** The tokens without the comments. */
    public static List<Token> code(List<Token> all) {
        List<Token> code = new ArrayList<>(all.size());

        for (Token t : all) {
            if (!t.isComment()) {
                code.add(t);
            }
        }

        return code;
    }

    /**
     * @param text    the source text
     * @param all     its tokens with the comments, from {@link Lexer#all}
     * @param dialect the language
     */
    public static FileShape of(String text, List<Token> all, Lexer.Dialect dialect) {
        List<Token> code = code(all);
        int lines = countLines(text);
        byte[] kind = new byte[lines + 2];            // 0 blank, 1 comment, 2 code
        int[] firstCode = new int[lines + 2];         // Offset of the first code on the line
        Arrays.fill(firstCode, Integer.MAX_VALUE);

        for (Token t : code) {
            for (int l = t.line(); l <= Math.min(t.endLine(), lines); l++) {
                kind[l] = 2;
                firstCode[l] = Math.min(firstCode[l], t.start());
            }
        }

        List<Token> comments = new ArrayList<>();

        for (Token t : all) {
            if (t.isComment()) {
                comments.add(t);
                for (int l = t.line(); l <= Math.min(t.endLine(), lines); l++) {
                    if (kind[l] == 0) {
                        kind[l] = 1;
                    }
                }
            }
        }

        comments.sort(Comparator.comparingInt(Token::start));
        int codeLines = 0;
        int commentLines = 0;

        for (int l = 1; l <= lines; l++) {
            codeLines += kind[l] == 2 ? 1 : 0;
            commentLines += kind[l] == 1 ? 1 : 0;
        }

        Finder finder = functions(code, dialect == Lexer.Dialect.JAVA);
        return new FileShape(blocks(comments, code, firstCode, lines),
                finder.ok() ? finder.functions() : List.of(), lines, codeLines, commentLines,
                lines - codeLines - commentLines, finder.ok());
    }

    /** The number of lines: the line ends, and one more for a last line without one. */
    static int countLines(String text) {
        int n = 0;

        for (int k = 0; k < text.length(); k++) {
            if (text.charAt(k) == '\n') {
                n++;
            }
        }

        return !text.isEmpty() && text.charAt(text.length() - 1) != '\n' ? n + 1 : n;
    }

    // ---- comment blocks ---------------------------------------------------------------------

    private static List<CommentBlock> blocks(List<Token> comments, List<Token> code,
                                             int[] firstCode, int lines) {
        List<CommentBlock> out = new ArrayList<>();
        List<Token> run = new ArrayList<>();

        for (Token c : comments) {
            boolean trailing = c.line() <= lines && firstCode[c.line()] < c.start();
            boolean joins = false;
            if (!run.isEmpty() && c.isLineComment() && !trailing) {
                Token last = run.get(run.size() - 1);
                joins = last.isLineComment() && last.line() == c.line() - 1
                        && last.isDocComment() == c.isDocComment()
                        && !(firstCode[last.line()] < last.start());
            }
            if (!joins) {
                flush(run, out, code, firstCode, lines);
            }
            run.add(c);
            if (!c.isLineComment() || trailing) {
                flush(run, out, code, firstCode, lines);
            }
        }

        flush(run, out, code, firstCode, lines);
        return out;
    }

    private static void flush(List<Token> run, List<CommentBlock> out, List<Token> code,
                              int[] firstCode, int lines) {
        if (run.isEmpty()) {
            return;
        }

        Token first = run.get(0);
        Token last = run.get(run.size() - 1);
        CommentBlock.Form form;

        if (first.isDocComment()) {
            form = CommentBlock.Form.DOC;
        } else if (first.isLineComment()) {
            form = CommentBlock.Form.LINE;
        } else {
            form = CommentBlock.Form.BLOCK;
        }

        List<String> prose = new ArrayList<>();

        for (Token c : run) {
            if (c.isLineComment()) {
                prose.add(lineProse(c));
            } else {
                prose.addAll(blockProse(c));
            }
        }

        boolean trailing = first.line() <= lines && firstCode[first.line()] < first.start();
        boolean header = out.isEmpty() && (code.isEmpty() || code.get(0).start() > first.start());
        int next = 0;

        for (Token t : code) {            // The code is in the order of the text
            if (t.start() >= last.end()) {
                next = t.line();
                break;
            }
        }

        out.add(new CommentBlock(form, first.line(), last.endLine(), first.start(), last.end(),
                prose, header, trailing, next));
        run.clear();
    }

    private static String lineProse(Token c) {
        String s = c.text().substring(2);

        if (c.isDocComment()) {
            s = s.substring(s.startsWith("/<") || s.startsWith("!<") ? 2 : 1);
        } else {
            while (s.startsWith("/")) {
                s = s.substring(1);
            }
        }

        if (s.startsWith(" ")) {
            s = s.substring(1);
        }

        return s.stripTrailing();
    }

    private static List<String> blockProse(Token c) {
        String s = c.text();
        s = s.substring(c.isDocComment() ? 3 : 2);

        if (s.endsWith("*/")) {
            s = s.substring(0, s.length() - 2);
        }

        List<String> out = new ArrayList<>();

        for (String line : s.split("\n", -1)) {
            String p = line.replace("\r", "").stripLeading();
            if (p.startsWith("*")) {
                p = p.substring(1);
            }
            out.add(p.strip());
        }

        while (!out.isEmpty() && out.get(0).isEmpty()) {
            out.remove(0);
        }

        while (!out.isEmpty() && out.get(out.size() - 1).isEmpty()) {
            out.remove(out.size() - 1);
        }

        return out;
    }

    // ---- decisions --------------------------------------------------------------------------

    private static final Set<String> DECISION_WORDS = Set.of("if", "for", "while", "case", "catch");

    /**
     * The number of decisions among the code tokens from {@code from} to {@code to}, both
     * included: each {@code if}, {@code for}, {@code while}, {@code case} and {@code catch},
     * each {@code &&} and {@code ||}, and each {@code ?}. The {@code &&} of a C++ rvalue
     * reference and the {@code ?} of a Java wildcard are not decisions; they are told apart
     * by their neighbors, which is right for the common forms and not for all.
     */
    public static int decisions(List<Token> code, int from, int to, boolean java) {
        int n = 0;

        for (int k = Math.max(from, 0); k <= to && k < code.size(); k++) {
            Token a = code.get(k);
            if (a.isIdent()) {
                n += DECISION_WORDS.contains(a.text()) ? 1 : 0;
            } else if ((a.isPunct("&") || a.isPunct("|")) && k + 1 < code.size()) {
                Token b = code.get(k + 1);
                if (b.isPunct(a.text()) && b.start() == a.end()) {
                    n += a.isPunct("|") || java || !rvalueReference(code, k) ? 1 : 0;
                    k++;
                }
            } else if (a.isPunct("?") && !(java && wildcard(code, k))) {
                n++;
            }
        }

        return n;
    }

    /** In C++, whether the {@code &&} at {@code k} declares an rvalue reference. */
    public static boolean rvalueReference(List<Token> t, int k) {
        Token before = k > 0 ? t.get(k - 1) : null;
        Token after = k + 2 < t.size() ? t.get(k + 2) : null;
        return (before != null && (before.isIdent("auto") || before.isIdent("const")
                || before.isPunct(">")))
                || (after != null && (after.isPunct(")") || after.isPunct(",")
                || after.isPunct(">")));
    }

    /** In Java, whether the {@code ?} at {@code k} is a wildcard of a generic type. */
    public static boolean wildcard(List<Token> t, int k) {
        Token before = k > 0 ? t.get(k - 1) : null;
        Token after = k + 1 < t.size() ? t.get(k + 1) : null;
        return (before != null && (before.isPunct("<") || before.isPunct(",")))
                || (after != null && (after.isPunct(">") || after.isPunct(",")
                || after.isIdent("extends") || after.isIdent("super")));
    }

    // ---- functions --------------------------------------------------------------------------

    /** The functions of the file, found by following the braces; see {@link Finder}. */
    static Finder functions(List<Token> code, boolean java) {
        Finder finder = new Finder(code, java);
        finder.run();
        return finder;
    }
}
