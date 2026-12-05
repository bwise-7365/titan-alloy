package aji.shape;

import aji.lex.Lexer;
import aji.lex.Token;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.Comparator;
import java.util.Deque;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Finds the comment blocks, the functions and the line counts of one file from its tokens.
 *
 * <p>No parser is used. A function is recognised by its form: outside any function body, a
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
        int[] firstCode = new int[lines + 2];         // offset of the first code on the line
        java.util.Arrays.fill(firstCode, Integer.MAX_VALUE);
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
        Finder finder = new Finder(code, dialect == Lexer.Dialect.JAVA);
        finder.run();
        return new FileShape(blocks(comments, code, firstCode, lines),
                finder.ok ? finder.functions : List.of(), lines, codeLines, commentLines,
                lines - codeLines - commentLines, finder.ok);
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
        CommentBlock.Form form = first.isDocComment() ? CommentBlock.Form.DOC
                : first.isLineComment() ? CommentBlock.Form.LINE : CommentBlock.Form.BLOCK;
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
        for (Token t : code) {            // the code is in the order of the text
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
     * by their neighbours, which is right for the common forms and not for all.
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

    /**
     * Finds the functions by following the braces.
     *
     * <p>Every opening brace opens a scope: the body of a type, a namespace, a function body,
     * or a plain block. Outside function bodies the tokens since the last {@code ;}, {@code {}
     * or {@code }} are the <em>head</em> of the brace, and the head decides the scope:
     * <ul>
     * <li>{@code namespace ...} and {@code extern "C"} open a namespace;</li>
     * <li>a head with an assignment before any parameter list opens an initializer, which is
     *     a plain block (in Java, {@code = new T(...)} opens an anonymous class);</li>
     * <li>a head with a parameter list opens a function. The parameter list is the first
     *     parenthesised group that follows a name. A group that is followed by another name
     *     and another group was a macro or an attribute, and the later group is taken.
     *     Annotations, C++ attributes and template brackets are skipped;</li>
     * <li>a head with {@code class}, {@code struct}, {@code union}, {@code enum},
     *     {@code interface} or (in Java) {@code record} and no parameter list before that
     *     word opens a type;</li>
     * <li>anything else opens a plain block.</li>
     * </ul>
     * Inside a function body every brace opens a plain block, so lambdas, anonymous classes
     * and local classes belong to the function around them.
     */
    private static final class Finder {

        private enum Kind { FILE, NAMESPACE, TYPE, FUNCTION, BLOCK }

        private static final Set<String> CONTROL = Set.of("if", "else", "for", "while", "do",
                "switch", "try", "catch", "finally", "synchronized");
        private static final Set<String> NOT_A_NAME = Set.of("if", "for", "while", "switch",
                "catch", "return", "sizeof", "alignof", "decltype", "typeof", "__typeof__",
                "alignas", "noexcept", "throw", "requires", "explicit", "__attribute__",
                "__declspec", "static_assert", "new", "delete", "defined", "synchronized",
                "else", "do", "try", "case", "assert");
        private static final Set<String> AFTER_PARAMETERS = Set.of("const", "volatile",
                "noexcept", "override", "final", "throws", "try", "mutable", "requires", "throw");
        private static final Set<String> TYPE_WORDS = Set.of("class", "struct", "union", "enum",
                "interface");
        private static final Set<String> ACCESS = Set.of("public", "private", "protected",
                "signals", "Q_SIGNALS");
        private static final Set<String> SLOTS = Set.of("slots", "Q_SLOTS");
        private static final Set<String> TEST_MACROS = Set.of("TEST", "TEST_F", "TEST_P",
                "TYPED_TEST", "TYPED_TEST_P", "TEST_CASE", "TEST_CASE_METHOD", "SCENARIO",
                "BOOST_AUTO_TEST_CASE", "BOOST_FIXTURE_TEST_CASE", "BOOST_DATA_TEST_CASE");
        private static final Set<String> TEST_ANNOTATIONS = Set.of("@Test", "@ParameterizedTest",
                "@RepeatedTest", "@TestFactory", "@Property");
        private static final Set<String> NOT_A_PARAMETER = Set.of("int", "char", "short", "long",
                "float", "double", "bool", "void", "unsigned", "signed", "auto", "const",
                "boolean", "byte");

        private static final class Scope {
            Kind kind;
            String name = "";
            String typeWord = "";
            int savedParen;
            int savedSegment;
            boolean resume;        // the block lies inside a head, which goes on after it
            boolean controlLed;
            Pending enclosing;     // the function this scope lies in, or null
            Pending function;      // the function this scope is the body of, or null
        }

        private static final class Pending {
            String name;
            String owner;
            List<String> params = List.of();
            Set<String> marks = new LinkedHashSet<>();
            int head;
            int nameToken;
            int paramsOpen = -1;
            int paramsClose = -1;
            int bodyOpen;
            boolean test;
            int nesting;
            int deepest;
        }

        private final List<Token> t;
        private final boolean java;
        private final List<Function> functions = new ArrayList<>();
        private final Deque<Scope> stack = new ArrayDeque<>();
        private boolean ok = true;
        private int paren;
        private int segment;

        Finder(List<Token> code, boolean java) {
            this.t = code;
            this.java = java;
        }

        void run() {
            Scope file = new Scope();
            file.kind = Kind.FILE;
            stack.push(file);
            for (int k = 0; k < t.size() && ok; k++) {
                Token x = t.get(k);
                if (x.kind() != Token.Kind.PUNCT) {
                    continue;
                }
                switch (x.text()) {
                    case "(" -> paren++;
                    case ")" -> paren = Math.max(0, paren - 1);
                    case ";" -> {
                        if (paren == 0) {
                            segment = k + 1;
                        }
                    }
                    case "{" -> open(k);
                    case "}" -> close(k);
                    default -> {
                    }
                }
            }
            if (stack.size() != 1) {
                ok = false;
            }
        }

        private void open(int k) {
            Scope top = stack.peek();
            Scope s = new Scope();
            s.savedParen = paren;
            s.savedSegment = segment;
            s.resume = paren > 0;
            s.enclosing = top.enclosing;
            if (paren > 0 || top.kind == Kind.FUNCTION || top.kind == Kind.BLOCK) {
                s.kind = Kind.BLOCK;
                if (paren == 0 && s.enclosing != null && controlLed(k)) {
                    s.controlLed = true;
                    s.enclosing.nesting++;
                    s.enclosing.deepest = Math.max(s.enclosing.deepest, s.enclosing.nesting);
                }
            } else {
                classify(k, top, s);
            }
            paren = 0;
            stack.push(s);
            segment = k + 1;
        }

        private void close(int k) {
            if (stack.size() <= 1) {
                ok = false;
                return;
            }
            Scope s = stack.pop();
            if (s.controlLed) {
                s.enclosing.nesting--;
            }
            if (s.function != null) {
                finish(s.function, k);
            }
            paren = s.savedParen;
            segment = s.resume ? s.savedSegment : k + 1;
        }

        private boolean controlLed(int brace) {
            for (int k = segment; k < brace; k++) {
                Token x = t.get(k);
                if (x.kind() == Token.Kind.DIRECTIVE) {
                    continue;
                }
                return x.isIdent() && CONTROL.contains(x.text());
            }
            return false;
        }

        // ---- the head of a brace ------------------------------------------------------------

        /** Decides what the brace at {@code brace} opens, from the tokens since the last boundary. */
        private void classify(int brace, Scope top, Scope s) {
            List<Integer> h = new ArrayList<>();
            for (int k = segment; k < brace; k++) {
                if (t.get(k).kind() != Token.Kind.DIRECTIVE) {
                    h.add(k);
                }
            }
            int from = 0;
            for (int j = 0; j + 1 < h.size(); j++) {        // "public:" and the like in C++
                if (at(h, j).isIdent() && ACCESS.contains(at(h, j).text())) {
                    int c = j + 1;
                    if (c < h.size() && at(h, c).isIdent() && SLOTS.contains(at(h, c).text())) {
                        c++;
                    }
                    if (c < h.size() && at(h, c).isPunct(":")) {
                        from = c + 1;
                    }
                }
            }
            while (from < h.size() && at(h, from).isPunct(",")) {
                from++;                                 // between the constants of an enum
            }
            h = h.subList(from, h.size());
            int n = h.size();

            List<int[]> groups = new ArrayList<>();     // open, close, name; positions in h
            Set<String> annotations = new LinkedHashSet<>();
            String operatorName = null;
            int operatorGroup = -1;
            int firstAssign = -1;
            int typeWordAt = -1;
            int firstPlain = -1;                        // the first token that is no annotation
            boolean namespace = false;
            int angle = 0;
            for (int j = 0; j < n; j++) {
                Token a = at(h, j);
                if (a.isPunct("@") && java && j + 1 < n && at(h, j + 1).isIdent()) {
                    if (at(h, j + 1).text().equals("interface")) {
                        typeWordAt = typeWordAt < 0 ? j + 1 : typeWordAt;
                        firstPlain = firstPlain < 0 ? j : firstPlain;
                        j++;
                        continue;
                    }
                    int e = j + 1;
                    while (e + 2 < n && at(h, e + 1).isPunct(".") && at(h, e + 2).isIdent()) {
                        e += 2;
                    }
                    annotations.add("@" + at(h, e).text());
                    if (e + 1 < n && at(h, e + 1).isPunct("(")) {
                        e = matching(h, e + 1, "(", ")");
                    }
                    j = e;
                    continue;
                }
                if (firstPlain < 0) {
                    firstPlain = j;
                }
                if (a.kind() == Token.Kind.PUNCT) {
                    String p = a.text();
                    if (p.equals("[") && !java && j + 1 < n && at(h, j + 1).isPunct("[")) {
                        j = matching(h, j, "[", "]");
                    } else if (p.equals("(")) {
                        int close = matching(h, j, "(", ")");
                        if (angle == 0) {
                            groups.add(new int[] {j, close, nameBefore(h, j)});
                        }
                        j = close;
                    } else if (p.equals("<")) {
                        angle++;
                    } else if (p.equals(">")) {
                        angle = Math.max(0, angle - 1);
                    } else if (p.equals("=") && angle == 0 && firstAssign < 0) {
                        firstAssign = j;
                    }
                    continue;
                }
                if (!a.isIdent()) {
                    continue;
                }
                String w = a.text();
                if (w.equals("operator") && !java) {
                    StringBuilder name = new StringBuilder("operator");
                    int e = j + 1;
                    if (e + 1 < n && at(h, e).isPunct("(") && at(h, e + 1).isPunct(")")) {
                        name.append("()");
                        e += 2;
                    } else {
                        while (e < n && !at(h, e).isPunct("(")) {
                            name.append(at(h, e).text());
                            e++;
                        }
                    }
                    if (e < n) {
                        int close = matching(h, e, "(", ")");
                        operatorGroup = groups.size();
                        operatorName = name.toString();
                        groups.add(new int[] {e, close, j});
                        j = close;
                    } else {
                        j = n;
                    }
                    continue;
                }
                if (angle > 0) {
                    continue;
                }
                if (w.equals("namespace") && !java && j <= 1) {
                    namespace = true;
                }
                if (typeWordAt < 0 && (TYPE_WORDS.contains(w) || (java && w.equals("record")
                        && j + 2 < n && at(h, j + 1).isIdent()
                        && (at(h, j + 2).isPunct("(") || at(h, j + 2).isPunct("<"))))) {
                    typeWordAt = j;
                }
            }

            if (namespace || (!java && n == 2 && at(h, 0).isIdent("extern")
                    && at(h, 1).kind() == Token.Kind.STRING)) {
                s.kind = Kind.NAMESPACE;
                return;
            }
            int g = nextNamed(groups, 0);
            while (g >= 0) {
                int after = groups.get(g)[1] + 1;
                int later = nextNamed(groups, g + 1);
                if (later >= 0 && after < n && at(h, after).isIdent()
                        && !AFTER_PARAMETERS.contains(at(h, after).text())) {
                    g = later;                          // the earlier group was a macro
                } else {
                    break;
                }
            }
            if (g >= 0) {
                int[] group = groups.get(g);
                int nameAt = group[2];
                String name = g == operatorGroup ? operatorName : at(h, nameAt).text();
                if (firstAssign >= 0 && firstAssign < group[0]) {
                    boolean anonymous = java && at(h, n - 1).isPunct(")") && has(h, firstAssign, "new");
                    s.kind = anonymous ? Kind.TYPE : Kind.BLOCK;
                    return;
                }
                if (java && nameAt > 0 && at(h, nameAt - 1).isIdent("record")) {
                    type(s, name, "record");
                    return;
                }
                if (typeWordAt > group[1]) {
                    type(s, typeName(h, typeWordAt), at(h, typeWordAt).text());
                    return;
                }
                if (java && top.kind == Kind.TYPE && nameAt == firstPlain && !name.equals(top.name)) {
                    type(s, "", "");                    // the body of an enum constant
                    return;
                }
                if (!java && (at(h, n - 1).isIdent() || at(h, n - 1).isPunct(">"))
                        && hasColon(h, group[1] + 1)) {
                    s.kind = Kind.BLOCK;                // x{1} in a constructor's initializers
                    s.resume = true;
                    return;
                }
                function(s, top, h, nameAt, name, group[0], group[1], annotations, brace);
                return;
            }
            if (typeWordAt >= 0) {
                type(s, typeName(h, typeWordAt), at(h, typeWordAt).text());
                return;
            }
            if (java && top.kind == Kind.TYPE && n > 0 && at(h, n - 1).isIdent()) {
                String last = at(h, n - 1).text();
                if (top.typeWord.equals("record") && last.equals(top.name) && firstAssign < 0) {
                    function(s, top, h, n - 1, last, -1, -1, annotations, brace);   // compact
                    return;
                }
                if (top.typeWord.equals("enum") && firstPlain == n - 1) {
                    type(s, "", "");
                    return;
                }
            }
            s.kind = Kind.BLOCK;
        }

        private Token at(List<Integer> h, int j) {
            return t.get(h.get(j));
        }

        private static int nextNamed(List<int[]> groups, int from) {
            for (int q = from; q < groups.size(); q++) {
                if (groups.get(q)[2] >= 0) {
                    return q;
                }
            }
            return -1;
        }

        private boolean has(List<Integer> h, int from, String ident) {
            for (int j = from; j < h.size(); j++) {
                if (at(h, j).isIdent(ident)) {
                    return true;
                }
            }
            return false;
        }

        /** Whether a single colon stands outside parentheses at or after a position of the head. */
        private boolean hasColon(List<Integer> h, int from) {
            for (int j = from; j < h.size(); j++) {
                if (at(h, j).isPunct("(")) {
                    j = matching(h, j, "(", ")");
                } else if (at(h, j).isPunct(":")) {
                    return true;
                }
            }
            return false;
        }

        /** The position in the head of the bracket that closes the one at {@code open}. */
        private int matching(List<Integer> h, int open, String left, String right) {
            int depth = 0;
            for (int j = open; j < h.size(); j++) {
                if (at(h, j).isPunct(left)) {
                    depth++;
                } else if (at(h, j).isPunct(right) && --depth == 0) {
                    return j;
                }
            }
            return h.size() - 1;
        }

        /** The position of the name that a parenthesis follows, or -1 when no name precedes it. */
        private int nameBefore(List<Integer> h, int open) {
            int p = open - 1;
            if (p >= 0 && at(h, p).isPunct(">")) {       // f<T>(...)
                int depth = 0;
                for (; p >= 0; p--) {
                    if (at(h, p).isPunct(">")) {
                        depth++;
                    } else if (at(h, p).isPunct("<") && --depth == 0) {
                        break;
                    }
                }
                p--;
            }
            return p >= 0 && at(h, p).isIdent() && !NOT_A_NAME.contains(at(h, p).text()) ? p : -1;
        }

        private static final Set<String> AFTER_TYPE_NAME = Set.of("extends", "implements",
                "permits", "final");

        /** The name of a type: the last name after the type word and before its bases. */
        private String typeName(List<Integer> h, int wordAt) {
            String name = "";
            for (int j = wordAt + 1; j < h.size(); j++) {
                Token a = at(h, j);
                if (!a.isIdent() || AFTER_TYPE_NAME.contains(a.text())) {
                    break;
                }
                if (!TYPE_WORDS.contains(a.text())) {
                    name = a.text();
                }
            }
            return name;
        }

        private static void type(Scope s, String name, String word) {
            s.kind = Kind.TYPE;
            s.name = name;
            s.typeWord = word;
        }

        private void function(Scope s, Scope top, List<Integer> h, int nameAt, String name,
                              int open, int close, Set<String> annotations, int brace) {
            Pending f = new Pending();
            f.head = h.get(0);
            f.nameToken = h.get(nameAt);
            f.bodyOpen = brace;
            f.marks.addAll(annotations);
            int angle = 0;
            for (int j = 0; j < nameAt; j++) {
                Token a = at(h, j);
                if (a.isPunct("(")) {
                    j = matching(h, j, "(", ")");
                } else if (a.isPunct("<")) {
                    angle++;
                } else if (a.isPunct(">")) {
                    angle = Math.max(0, angle - 1);
                } else if (a.isIdent() && angle == 0 && !a.text().equals("operator")) {
                    f.marks.add(a.text());
                }
            }
            for (String word : annotations) {            // an annotation's name is no modifier
                f.marks.remove(word.substring(1));
            }
            for (int j = close + 1; close >= 0 && j < h.size(); j++) {
                Token a = at(h, j);
                if (a.isIdent()) {
                    f.marks.add(a.text());
                } else if (a.isPunct("(")) {
                    j = matching(h, j, "(", ")");
                } else if (!a.isPunct("&") && !a.isPunct("*") && !a.isPunct(",")) {
                    break;
                }
            }
            f.owner = top.kind == Kind.TYPE ? top.name : "";
            if (nameAt >= 2 && at(h, nameAt - 1).isPunct("::")) {
                int q = nameAt - 2;
                if (at(h, q).isPunct(">")) {
                    q = nameBefore(h, nameAt - 1);
                }
                f.owner = q >= 0 && at(h, q).isIdent() ? at(h, q).text() : f.owner;
            }
            f.name = nameAt >= 1 && at(h, nameAt - 1).isPunct("~") ? "~" + name : name;
            if (open >= 0) {
                f.paramsOpen = h.get(open);
                f.paramsClose = h.get(close);
            }
            if (!java && TEST_MACROS.contains(name)) {
                f.test = true;
                StringBuilder arguments = new StringBuilder();
                for (int k = f.paramsOpen + 1; k < f.paramsClose; k++) {
                    Token a = t.get(k);
                    if (a.isIdent() || a.kind() == Token.Kind.STRING) {
                        arguments.append(arguments.length() > 0 ? "." : "").append(a.text());
                    }
                }
                f.name = arguments.length() > 0 ? arguments.toString() : name;
            } else {
                f.params = open >= 0 ? parameters(f.paramsOpen, f.paramsClose) : List.of();
                f.test = java && f.marks.stream().anyMatch(TEST_ANNOTATIONS::contains);
            }
            s.kind = Kind.FUNCTION;
            s.function = f;
            s.enclosing = f;
        }

        /** The names of the parameters between two parentheses. */
        private List<String> parameters(int open, int close) {
            List<String> names = new ArrayList<>();
            int depth = 0;
            int pieceStart = open + 1;
            for (int k = open + 1; k <= close; k++) {
                Token a = t.get(k);
                boolean end = k == close;
                if (!end && a.kind() == Token.Kind.PUNCT) {
                    String p = a.text();
                    if (p.equals("(") || p.equals("<") || p.equals("[") || p.equals("{")) {
                        depth++;
                    } else if (p.equals(")") || p.equals(">") || p.equals("]") || p.equals("}")) {
                        depth = Math.max(0, depth - 1);
                    }
                }
                if (end || (depth == 0 && a.isPunct(","))) {
                    String name = parameterName(pieceStart, k);
                    if (name != null) {
                        names.add(name);
                    }
                    pieceStart = k + 1;
                }
            }
            return names;
        }

        private String parameterName(int from, int to) {
            int end = to;
            int depth = 0;
            for (int k = from; k < to; k++) {            // cut a default value
                Token a = t.get(k);
                if (a.isPunct("(") || a.isPunct("<") || a.isPunct("{")) {
                    depth++;
                } else if (a.isPunct(")") || a.isPunct(">") || a.isPunct("}")) {
                    depth = Math.max(0, depth - 1);
                } else if (depth == 0 && a.isPunct("=")) {
                    end = k;
                    break;
                }
            }
            while (end - 1 > from && (t.get(end - 1).isPunct("]") || t.get(end - 1).isPunct("[")
                    || t.get(end - 1).kind() == Token.Kind.NUMBER)) {
                end--;                                  // an array suffix
            }
            if (end - from < 2) {
                return null;
            }
            Token last = t.get(end - 1);
            return last.isIdent() && !NOT_A_PARAMETER.contains(last.text()) ? last.text() : null;
        }

        // ---- the body of a function ---------------------------------------------------------

        private void finish(Pending f, int bodyClose) {
            int complexity = 1 + decisions(t, f.bodyOpen + 1, bodyClose - 1, java);
            BitSet lines = new BitSet();
            for (int k = f.head; k <= bodyClose; k++) {
                Token a = t.get(k);
                lines.set(a.line(), a.endLine() + 1);
            }
            functions.add(new Function(f.name, f.owner, f.params, f.marks, f.head, f.nameToken,
                    f.paramsOpen, f.paramsClose, f.bodyOpen, bodyClose, t.get(f.head).line(),
                    t.get(bodyClose).line(), complexity, f.deepest, lines.cardinality(),
                    statements(f.bodyOpen, bodyClose), f.test));
        }

        /** The statements at the top level of the body between two braces. */
        private List<Function.Statement> statements(int open, int close) {
            List<Function.Statement> out = new ArrayList<>();
            int round = 0;
            int curly = 0;
            int first = -1;
            for (int k = open + 1; k < close; k++) {
                Token a = t.get(k);
                if (a.kind() == Token.Kind.DIRECTIVE) {
                    continue;
                }
                if (first < 0) {
                    first = k;
                }
                boolean ends = false;
                if (a.isPunct("(")) {
                    round++;
                } else if (a.isPunct(")")) {
                    round = Math.max(0, round - 1);
                } else if (a.isPunct("{")) {
                    curly++;
                } else if (a.isPunct("}")) {
                    curly = Math.max(0, curly - 1);
                    if (curly == 0 && round == 0) {
                        Token next = t.get(k + 1);
                        boolean goesOn = next.isIdent("else") || next.isIdent("catch")
                                || next.isIdent("finally")
                                || (next.isIdent("while") && t.get(first).isIdent("do"))
                                || next.isPunct(";") || next.isPunct(")") || next.isPunct(",")
                                || next.isPunct(".") || next.isPunct("]");
                        ends = !goesOn;
                    }
                } else if (a.isPunct(";") && round == 0 && curly == 0) {
                    ends = true;
                }
                if (ends) {
                    out.add(new Function.Statement(first, k, t.get(first).line(), a.endLine()));
                    first = -1;
                }
            }
            if (first >= 0) {
                out.add(new Function.Statement(first, close - 1, t.get(first).line(),
                        t.get(close - 1).endLine()));
            }
            return out;
        }
    }
}
