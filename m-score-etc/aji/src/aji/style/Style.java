package aji.style;

import aji.lex.Token;
import aji.shape.CommentBlock;
import aji.shape.Function;
import aji.shape.Shapes;
import aji.shape.SourceFile;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Counts the features of {@link Feature} in one file, from its tokens, its comment blocks, its
 * functions and its lines. No parser is used, so each count is defined by the tokens around a
 * place and is right for the common forms of Java and C++.
 *
 * <p>Every count belongs to a line, and the caller says which tally the line goes to, so that
 * the lines of a file can be counted apart by who wrote them. What belongs to a whole function
 * goes with the greater part of the function's lines, and what belongs to a whole file with
 * the greater part of the file's.
 */
public final class Style {

    private Style() {
    }

    /** Says which tally a line belongs to: an index into the tallies given to {@link #count}. */
    public interface Buckets {
        int of(int line);
    }

    static final int LONG_LINE = 100;
    static final int LONG_FUNCTION = 50;
    static final int DEEP = 4;
    static final int COMPLEX = 10;
    static final int PHASES_FROM = 8;
    static final int SHORT_NAME = 3;
    static final int REPEATED = 5;

    private static final Set<String> CONTROL = Set.of("if", "for", "while", "switch");
    private static final Set<String> EXITS = Set.of("return", "continue", "break", "throw");
    private static final Set<String> NULLS = Set.of("null", "nullptr", "NULL");

    /** The words of Java and C++ that are no names. */
    static final Set<String> KEYWORDS = Set.of("abstract", "alignas", "alignof", "assert", "auto",
            "bool", "boolean", "break", "byte", "case", "catch", "char", "class", "const",
            "constexpr", "continue", "decltype", "default", "delete", "do", "double", "else",
            "enum", "explicit", "extends", "extern", "false", "final", "finally", "float", "for",
            "friend", "goto", "if", "implements", "import", "inline", "instanceof", "int",
            "interface", "long", "mutable", "namespace", "native", "new", "noexcept", "null",
            "nullptr", "operator", "override", "package", "private", "protected", "public",
            "record", "register", "return", "short", "signed", "sizeof", "static", "struct",
            "super", "switch", "synchronized", "template", "this", "throw", "throws", "transient",
            "true", "try", "typedef", "typename", "union", "unsigned", "using", "var", "virtual",
            "void", "volatile", "while", "static_cast", "dynamic_cast", "const_cast",
            "reinterpret_cast");

    /**
     * Adds the counts of one file to the tallies.
     *
     * @param java    whether the file is Java; otherwise it is C++
     * @param buckets which tally each line goes to
     * @param tallies the tallies, indexed as {@code buckets} answers
     */
    public static void count(SourceFile f, boolean java, Buckets buckets, Tally[] tallies) {
        new Counter(f, java, buckets, tallies).run();
    }

    private static final class Counter {

        private final SourceFile f;
        private final boolean java;
        private final Buckets buckets;
        private final Tally[] tallies;
        private final List<Token> c;
        private final int lines;
        private final int[] match;              // For "(", the index of its ")"; -1 otherwise
        private final boolean[] code;           // Lines that hold code
        private final boolean[] inBody;         // Lines strictly inside a function body
        private final boolean[] inHead;         // Tokens from a function's first to its brace
        private final int[] labelOfLine;
        private final int[] perTally;

        Counter(SourceFile file, boolean java, Buckets buckets, Tally[] tallies) {
            this.f = file;
            this.java = java;
            this.buckets = buckets;
            this.tallies = tallies;
            this.c = file.code();
            this.lines = file.shape().lines();
            this.match = new int[c.size()];
            this.code = new boolean[lines + 2];
            this.inBody = new boolean[lines + 2];
            this.inHead = new boolean[c.size()];
            this.labelOfLine = new int[lines + 2];
            this.perTally = new int[tallies.length];

            for (int n = 1; n <= lines; n++) {
                labelOfLine[n] = buckets.of(n);
            }

            Deque<Integer> open = new ArrayDeque<>();

            for (int k = 0; k < c.size(); k++) {
                Token t = c.get(k);
                match[k] = -1;
                for (int n = t.line(); n <= Math.min(t.endLine(), lines); n++) {
                    code[n] = true;
                }
                if (t.isPunct("(")) {
                    open.push(k);
                } else if (t.isPunct(")") && !open.isEmpty()) {
                    match[open.pop()] = k;
                }
            }

            for (Function fn : file.shape().functions()) {
                for (int n = c.get(fn.bodyOpen()).line() + 1; n < fn.toLine(); n++) {
                    inBody[n] = true;
                }
                for (int k = fn.head(); k <= fn.bodyOpen(); k++) {
                    inHead[k] = true;
                }
            }
        }

        private void add(Feature feature, int line, double hits, double base) {
            tallies[labelOfLine[Math.max(1, Math.min(line, lines))]].add(feature, hits, base);
        }

        /** The tally that holds the greater part of the non-blank lines of a range. */
        private Tally majority(int fromLine, int toLine) {
            int[] n = perTally;
            int from = Math.max(1, fromLine);
            int to = Math.min(toLine, lines);

            for (int line = from; line <= to; line++) {
                if (!f.line(line).isBlank()) {
                    n[labelOfLine[line]]++;
                }
            }

            int best = 0;                                   // Of equals, the lowest number

            for (int line = from; line <= to; line++) {
                int k = labelOfLine[line];
                best = n[k] > n[best] || (n[k] == n[best] && k < best) ? k : best;
            }

            for (int line = from; line <= to; line++) {
                n[labelOfLine[line]] = 0;
            }

            return tallies[best];
        }

        private boolean firstOnLine(int k) {
            return k == 0 || c.get(k - 1).endLine() < c.get(k).line();
        }

        /** Whether the tokens at k and k + 1 are the two marks of one operator. */
        private boolean pair(int k, String a, String b) {
            return k >= 0 && k + 1 < c.size() && c.get(k).isPunct(a) && c.get(k + 1).isPunct(b)
                    && c.get(k).end() == c.get(k + 1).start();
        }

        void run() {
            perLine();
            controlStatements();
            comments();
            functions();
            expressions();
            qualifiers();
        }

        // ---- lines --------------------------------------------------------------------------

        private void perLine() {
            boolean[] comment = new boolean[lines + 2];

            for (Token t : f.tokens()) {
                if (t.isComment()) {
                    for (int n = t.line(); n <= Math.min(t.endLine(), lines); n++) {
                        comment[n] = true;
                    }
                }
            }

            for (int n = 1; n <= lines; n++) {
                String text = f.line(n);
                boolean blank = text.isBlank();
                if (code[n]) {
                    add(Feature.COMMENT_LINES, n, 0, 1);
                    add(Feature.TERNARIES, n, 0, 1);
                    add(Feature.EARLY_EXITS, n, 0, 1);
                    add(Feature.NULL_CHECKS, n, 0, 1);
                    add(Feature.CATCH_BLOCKS, n, 0, 1);
                    add(Feature.QUALIFIED_NAMES, n, 0, 1);
                } else if (comment[n]) {
                    add(Feature.COMMENT_LINES, n, 1, 0);
                }
                if (!blank) {
                    add(Feature.LONG_LINES, n, text.length() > LONG_LINE ? 1 : 0, 1);
                    char first = text.charAt(0);
                    if (first == ' ' || first == '\t') {
                        add(Feature.TAB_INDENT, n, first == '\t' ? 1 : 0, 1);
                    }
                }
                if (inBody[n]) {
                    add(Feature.BLANK_LINES_IN_BODIES, n, blank ? 1 : 0, code[n] ? 1 : 0);
                    add(Feature.COMMENTS_IN_BODIES, n, 0, code[n] ? 1 : 0);
                }
            }
        }

        // ---- if, else, for, while, do -------------------------------------------------------

        private void controlStatements() {
            for (int k = 0; k + 1 < c.size(); k++) {
                Token t = c.get(k);
                int body = t.isIdent() ? bodyOf(k) : -1;
                if (body < 0) {
                    continue;
                }
                boolean braced = c.get(body).isPunct("{");
                add(Feature.BRACED_BODIES, t.line(), braced ? 1 : 0, 1);
                if (braced) {
                    add(Feature.CONTROL_BRACE_OWN_LINE, t.line(), firstOnLine(body) ? 1 : 0, 1);
                }
            }
        }

        /**
         * The first token of the body that the word at k leads, or -1 when the word leads
         * none; what is counted on the word itself is counted on the way.
         */
        private int bodyOf(int k) {
            Token t = c.get(k);

            if (CONTROL.contains(t.text())) {
                return bodyAfterCondition(k);
            }

            if (t.text().equals("else")) {
                if (k > 0 && c.get(k - 1).isPunct("}")) {
                    add(Feature.CUDDLED_ELSE, t.line(),
                            c.get(k - 1).endLine() == t.line() ? 1 : 0, 1);
                }
                return c.get(k + 1).isIdent("if") ? -1 : k + 1; // The if is counted by itself
            }

            return t.text().equals("do") ? k + 1 : -1;
        }

        /** The same for a word with a condition: if, for, while or switch. */
        private int bodyAfterCondition(int k) {
            Token t = c.get(k);
            int open = c.get(k + 1).isIdent("constexpr") ? k + 2 : k + 1;

            if (open >= c.size() || !c.get(open).isPunct("(") || match[open] < 0) {
                return -1;
            }

            add(Feature.SPACE_AFTER_KEYWORD, t.line(),
                    c.get(open - 1).end() < c.get(open).start() ? 1 : 0, 1);
            int body = match[open] + 1;

            if (t.text().equals("switch") || body >= c.size() || c.get(body).isPunct(";")) {
                return -1;                      // No body, or the end of a do-while
            }

            if (t.text().equals("if")) {
                int first = c.get(body).isPunct("{") ? body + 1 : body;
                boolean exits = first < c.size() && c.get(first).isIdent()
                        && EXITS.contains(c.get(first).text());
                add(Feature.EARLY_EXITS, t.line(), exits ? 1 : 0, 0);
            }

            return body;
        }

        // ---- comments -----------------------------------------------------------------------

        private void comments() {
            for (CommentBlock block : f.shape().comments()) {
                int line = block.fromLine();
                add(Feature.TRAILING_COMMENTS, line, block.trailing() ? 1 : 0, 1);
                if (block.form() != CommentBlock.Form.DOC) {
                    boolean inBlock = block.form() == CommentBlock.Form.BLOCK;
                    add(Feature.BLOCK_COMMENTS, line, inBlock ? 1 : 0, 1);
                    String text = block.joined();
                    if (!text.isEmpty() && Character.isLetter(text.charAt(0))) {
                        add(Feature.LOWER_CASE_COMMENTS, line,
                                Character.isLowerCase(text.charAt(0)) ? 1 : 0, 1);
                    }
                }
                if (!block.trailing() && inBody[Math.min(line, lines)]) {
                    add(Feature.COMMENTS_IN_BODIES, line, 1, 0);
                }
            }
        }

        // ---- functions ----------------------------------------------------------------------

        private void functions() {
            Set<Integer> commentedLines = new HashSet<>();

            for (CommentBlock b : f.shape().comments()) {
                if (!b.trailing() && b.nextCodeLine() == b.toLine() + 1) {
                    commentedLines.add(b.nextCodeLine());
                }
            }

            for (Function fn : f.shape().functions()) {
                Tally tally = majority(fn.fromLine(), fn.toLine());
                int openLine = c.get(fn.bodyOpen()).line();
                boolean blankInside = false;
                for (int n = openLine + 1; n < fn.toLine(); n++) {
                    blankInside |= f.line(n).isBlank();
                }
                tally.add(Feature.FUNCTION_BRACE_OWN_LINE, firstOnLine(fn.bodyOpen()) ? 1 : 0, 1);
                if (fn.codeLines() >= PHASES_FROM) {
                    tally.add(Feature.FUNCTIONS_WITH_BLANK, blankInside ? 1 : 0, 1);
                }
                boolean commented = commentedLines.contains(fn.fromLine());
                tally.add(Feature.COMMENTED_FUNCTIONS, commented ? 1 : 0, 1);
                tally.add(Feature.COMPLEX_FUNCTIONS, fn.complexity() > COMPLEX ? 1 : 0, 1);
                tally.add(Feature.EROSION, fn.complexity() > COMPLEX ? fn.mass() : 0, fn.mass());
                tally.add(Feature.DECISIONS, fn.complexity() - 1, fn.codeLines());
                tally.add(Feature.LONG_FUNCTIONS, fn.codeLines() > LONG_FUNCTION ? 1 : 0, 1);
                tally.add(Feature.DEEP_FUNCTIONS, fn.nesting() >= DEEP ? 1 : 0, 1);
                tally.add(Feature.FUNCTION_LENGTH, fn.codeLines(), 1);
                names(fn, tally);
            }
        }

        /** The names of a function: each identifier that begins with a small letter, once. */
        private void names(Function fn, Tally tally) {
            Set<String> seen = new HashSet<>();

            for (int k = fn.head(); k <= fn.bodyClose(); k++) {
                Token tok = c.get(k);
                if (!tok.isIdent() || !Character.isLowerCase(tok.text().charAt(0))
                        || KEYWORDS.contains(tok.text()) || !seen.add(tok.text())) {
                    continue;
                }
                boolean call = k + 1 < c.size() && c.get(k + 1).isPunct("(");
                boolean qualifier = k + 1 < c.size() && c.get(k + 1).isPunct("::");
                boolean member = k > 0 && (c.get(k - 1).isPunct(".") || pair(k - 2, "-", ">")
                        || c.get(k - 1).isPunct("::"));
                if (call || qualifier || member || (java && javaQualifier(k) != null)) {
                    seen.remove(tok.text());    // Another use of the word may still be a name
                    continue;
                }
                String name = tok.text();
                String inner = name.replaceAll("^_+|_+$", "");
                tally.add(Feature.NAME_LENGTH, name.length(), 1);
                tally.add(Feature.SHORT_NAMES, name.length() <= SHORT_NAME ? 1 : 0, 1);
                tally.add(Feature.UNDERSCORE_NAMES, inner.contains("_") ? 1 : 0, 1);
                tally.add(Feature.CAMEL_NAMES, name.matches(".*[a-z0-9][A-Z].*") ? 1 : 0, 1);
            }
        }

        // ---- expressions --------------------------------------------------------------------

        private void expressions() {
            for (int k = 0; k < c.size(); k++) {
                Token t = c.get(k);
                int line = t.line();
                if (logical(k)) {
                    boolean both = k > 0 && c.get(k - 1).isPunct(")") && k + 2 < c.size()
                            && c.get(k + 2).isPunct("(");
                    add(Feature.PARENTHESIZED_OPERANDS, line, both ? 1 : 0, 1);
                    k++;
                } else if (t.isIdent("return") && k + 1 < c.size() && !c.get(k + 1).isPunct(";")) {
                    add(Feature.RETURN_PARENTHESIZED, line, wrapped(k + 1) ? 1 : 0, 1);
                } else if (t.isPunct("?") && !(java && Shapes.wildcard(c, k))) {
                    add(Feature.TERNARIES, line, 1, 0);
                } else if (t.isIdent("catch")) {
                    add(Feature.CATCH_BLOCKS, line, 1, 0);
                } else if (t.isIdent() && NULLS.contains(t.text())) {
                    add(Feature.NULL_CHECKS, line, compared(k) ? 1 : 0, 0);
                }
            }
        }

        /** Whether {@code &&} or {@code ||} stands at k, and no rvalue reference of C++. */
        private boolean logical(int k) {
            return (pair(k, "&", "&") && (java || !Shapes.rvalueReference(c, k)))
                    || pair(k, "|", "|");
        }

        /** Whether the value at {@code open} stands in parentheses up to its semicolon. */
        private boolean wrapped(int open) {
            return c.get(open).isPunct("(") && match[open] >= 0
                    && match[open] + 1 < c.size() && c.get(match[open] + 1).isPunct(";");
        }

        /** Whether {@code ==} or {@code !=} stands on either side of the token at k. */
        private boolean compared(int k) {
            return pair(k - 2, "=", "=") || pair(k - 2, "!", "=")
                    || pair(k + 1, "=", "=") || pair(k + 1, "!", "=");
        }

        // ---- namespaces and packages --------------------------------------------------------

        private void qualifiers() {
            Map<String, Integer> written = new LinkedHashMap<>();
            Map<String, Integer> outer = new LinkedHashMap<>();

            for (int k = 0; k < c.size(); k++) {
                Token t = c.get(k);
                if (java && (t.isIdent("import") || t.isIdent("package")) && firstOnLine(k)) {
                    int end = k;
                    while (end + 1 < c.size() && !c.get(end).isPunct(";")) {
                        end++;
                    }
                    if (t.isIdent("import")) {
                        add(Feature.WILDCARD_IMPORTS, t.line(),
                                c.get(end - 1).isPunct("*") ? 1 : 0, 1);
                    }
                    k = end;
                    continue;
                }
                String qualifier = java ? javaQualifier(k) : cppQualifier(k);
                if (qualifier != null) {
                    add(Feature.QUALIFIED_NAMES, t.line(), 1, 0);
                    written.merge(qualifier, 1, Integer::sum);
                }
                if (java && outerName(k)) {
                    outer.merge(t.text() + "." + c.get(k + 2).text(), 1, Integer::sum);
                }
            }

            Tally whole = majority(1, lines);

            for (int n : written.values()) {
                whole.add(Feature.REPEATED_QUALIFIER, n > REPEATED ? 1 : 0, 1);
            }

            for (int n : outer.values()) {
                whole.add(Feature.REPEATED_OUTER_NAMES, n > REPEATED ? n : 0, n);
            }
        }

        /**
         * In Java, whether a name written with its outer class begins at k, as in
         * {@code Map.Entry}: two names that begin with a capital, with no dot before the
         * first; the second is not written as a constant is, and is not called unless
         * {@code new} stands before the first.
         */
        private boolean outerName(int k) {
            if (k + 2 >= c.size() || !c.get(k).isIdent() || !c.get(k + 1).isPunct(".")
                    || !c.get(k + 2).isIdent() || (k > 0 && c.get(k - 1).isPunct("."))) {
                return false;
            }

            String first = c.get(k).text();
            String second = c.get(k + 2).text();
            boolean called = k + 3 < c.size() && c.get(k + 3).isPunct("(");
            boolean made = k > 0 && c.get(k - 1).isIdent("new");
            return Character.isUpperCase(first.charAt(0)) && Character.isUpperCase(second.charAt(0))
                    && !second.matches("[A-Z][A-Z0-9_]*") && (!called || made);
        }

        /**
         * In C++, the namespace or class written before {@code ::} at k, when it starts a
         * qualified name outside the head of a function; null otherwise.
         */
        private String cppQualifier(int k) {
            Token t = c.get(k);

            if (!t.isIdent() || inHead[k] || k + 1 >= c.size() || !c.get(k + 1).isPunct("::")
                    || (k > 0 && c.get(k - 1).isPunct("::"))) {
                return null;
            }

            return t.text();
        }

        /**
         * In Java, the package written at k before a type, as in {@code java.util.List}: two or
         * more names that begin with a small letter and then one that begins with a capital;
         * null otherwise.
         */
        private String javaQualifier(int k) {
            if (k > 0 && c.get(k - 1).isPunct(".")) {
                return null;
            }

            StringBuilder b = new StringBuilder();
            int parts = 0;
            int at = k;

            while (at + 1 < c.size() && c.get(at).isIdent() && c.get(at + 1).isPunct(".")
                    && Character.isLowerCase(c.get(at).text().charAt(0))
                    && !KEYWORDS.contains(c.get(at).text())) {
                b.append(parts == 0 ? "" : ".").append(c.get(at).text());
                parts++;
                at += 2;
            }

            boolean type = at < c.size() && c.get(at).isIdent()
                    && Character.isUpperCase(c.get(at).text().charAt(0));
            return parts >= 2 && type ? b.toString() : null;
        }
    }
}
