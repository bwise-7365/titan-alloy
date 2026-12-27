package aji.shape;

import aji.lex.Token;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.Deque;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Finds the functions of a file by following the braces.
 *
 * <p>Every opening brace opens a scope: the body of a type, a namespace, a function body,
 * or a plain block. Outside function bodies the tokens since the last {@code ;}, {@code {}
 * or {@code }} are the <em>head</em> of the brace, and the head decides the scope:
 * <ul>
 * <li>{@code namespace ...} and {@code extern "C"} open a namespace;</li>
 * <li>a head with an assignment before any parameter list opens an initializer, which is
 *     a plain block (in Java, {@code = new T(...)} opens an anonymous class);</li>
 * <li>a head with a parameter list opens a function. The parameter list is the first
 *     parenthesized group that follows a name. A group that is followed by another name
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
final class Finder {

    private enum Kind { FILE, NAMESPACE, TYPE, FUNCTION, BLOCK }

    private static final Set<String> CONTROL = Set.of("if", "else", "for", "while", "do",
            "switch", "try", "catch", "finally", "synchronized");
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
        boolean resume;        // The block lies inside a head, which goes on after it
        boolean controlLed;
        Pending enclosing;     // The function this scope lies in, or null
        Pending function;      // The function this scope is the body of, or null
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
    private final HeadReader heads;
    private final List<Function> functions = new ArrayList<>();
    private final Deque<Scope> stack = new ArrayDeque<>();
    private boolean ok = true;
    private int paren;
    private int segment;

    Finder(List<Token> code, boolean java) {
        this.t = code;
        this.java = java;
        this.heads = new HeadReader(code, java);
    }

    /** Whether the braces matched; without that the functions are not reported. */
    boolean ok() {
        return ok;
    }

    List<Function> functions() {
        return functions;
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

        // Inside a function or a parenthesis every brace is a block, so what lies in it belongs to
        // the function around it.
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

    // ---- the head of a brace ----------------------------------------------------------------

    /** Decides what the brace at {@code brace} opens, from the tokens since the last boundary. */
    private void classify(int brace, Scope top, Scope s) {
        HeadReader.Head head = heads.read(segment, brace);
        List<Integer> h = head.tokens;
        int n = h.size();
        if (head.namespace || (!java && n == 2 && heads.at(h, 0).isIdent("extern")
                && heads.at(h, 1).kind() == Token.Kind.STRING)) {
            s.kind = Kind.NAMESPACE;
            return;
        }

        int g = heads.parameterGroup(head);
        if (g >= 0) {
            withGroup(brace, top, s, head, g);
            return;
        }
        if (head.typeWordAt >= 0) {
            type(s, heads.typeName(h, head.typeWordAt), heads.at(h, head.typeWordAt).text());
            return;
        }

        if (java && top.kind == Kind.TYPE && n > 0 && heads.at(h, n - 1).isIdent()) {
            String last = heads.at(h, n - 1).text();
            if (top.typeWord.equals("record") && last.equals(top.name) && head.firstAssign < 0) {
                function(s, top, h, n - 1, last, -1, -1, head.annotations, brace);   // Compact
                return;
            }
            if (top.typeWord.equals("enum") && head.firstPlain == n - 1) {
                type(s, "", "");
                return;
            }
        }
        s.kind = Kind.BLOCK;
    }

    /** Decides a head that has a parameter list: a function, unless the rest says otherwise. */
    private void withGroup(int brace, Scope top, Scope s, HeadReader.Head head, int g) {
        List<Integer> h = head.tokens;
        int n = h.size();
        int[] group = head.groups.get(g);
        int nameAt = group[2];
        String name = g == head.operatorGroup ? head.operatorName : heads.at(h, nameAt).text();

        if (head.firstAssign >= 0 && head.firstAssign < group[0]) {
            boolean anonymous = java && heads.at(h, n - 1).isPunct(")")
                    && heads.has(h, head.firstAssign, "new");
            s.kind = anonymous ? Kind.TYPE : Kind.BLOCK;
            return;
        }

        if (java && nameAt > 0 && heads.at(h, nameAt - 1).isIdent("record")) {
            type(s, name, "record");
            return;
        }

        // The group stood before the type word: it was the argument of a macro or an attribute.
        if (head.typeWordAt > group[1]) {
            type(s, heads.typeName(h, head.typeWordAt), heads.at(h, head.typeWordAt).text());
            return;
        }

        if (java && top.kind == Kind.TYPE && nameAt == head.firstPlain && !name.equals(top.name)) {
            type(s, "", "");                    // The body of an enum constant
            return;
        }

        if (!java && (heads.at(h, n - 1).isIdent() || heads.at(h, n - 1).isPunct(">"))
                && heads.hasColon(h, group[1] + 1)) {
            s.kind = Kind.BLOCK;                // x{1} in a constructor's initializers
            s.resume = true;
            return;
        }

        function(s, top, h, nameAt, name, group[0], group[1], head.annotations, brace);
    }

    private static void type(Scope s, String name, String word) {
        s.kind = Kind.TYPE;
        s.name = name;
        s.typeWord = word;
    }

    // ---- a function's head ------------------------------------------------------------------

    private void function(Scope s, Scope top, List<Integer> h, int nameAt, String name,
                          int open, int close, Set<String> annotations, int brace) {
        Pending f = new Pending();
        f.head = h.get(0);
        f.nameToken = h.get(nameAt);
        f.bodyOpen = brace;
        f.marks.addAll(annotations);
        marksBefore(f, h, nameAt);
        for (String word : annotations) {            // An annotation's name is no modifier
            f.marks.remove(word.substring(1));
        }
        marksAfter(f, h, close);

        f.owner = top.kind == Kind.TYPE ? top.name : "";
        if (nameAt >= 2 && heads.at(h, nameAt - 1).isPunct("::")) {
            int q = nameAt - 2;
            if (heads.at(h, q).isPunct(">")) {
                q = heads.nameBefore(h, nameAt - 1);
            }
            f.owner = q >= 0 && heads.at(h, q).isIdent() ? heads.at(h, q).text() : f.owner;
        }
        f.name = nameAt >= 1 && heads.at(h, nameAt - 1).isPunct("~") ? "~" + name : name;
        if (open >= 0) {
            f.paramsOpen = h.get(open);
            f.paramsClose = h.get(close);
        }

        if (!java && TEST_MACROS.contains(name)) {
            f.test = true;
            f.name = testMacroName(f, name);
        } else {
            f.params = open >= 0 ? parameters(f.paramsOpen, f.paramsClose) : List.of();
            f.test = java && f.marks.stream().anyMatch(TEST_ANNOTATIONS::contains);
        }
        s.kind = Kind.FUNCTION;
        s.function = f;
        s.enclosing = f;
    }

    /** The words before the name, outside parentheses and template brackets: the modifiers. */
    private void marksBefore(Pending f, List<Integer> h, int nameAt) {
        int angle = 0;

        for (int j = 0; j < nameAt; j++) {
            Token a = heads.at(h, j);
            if (a.isPunct("(")) {
                j = heads.matching(h, j, "(", ")");
            } else if (a.isPunct("<")) {
                angle++;
            } else if (a.isPunct(">")) {
                angle = Math.max(0, angle - 1);
            } else if (a.isIdent() && angle == 0 && !a.text().equals("operator")) {
                f.marks.add(a.text());
            }
        }
    }

    /**
     * The words after the parameters, up to anything that is not a qualifier: const, override,
     * throws.
     */
    private void marksAfter(Pending f, List<Integer> h, int close) {
        for (int j = close + 1; close >= 0 && j < h.size(); j++) {
            Token a = heads.at(h, j);
            if (a.isIdent()) {
                f.marks.add(a.text());
            } else if (a.isPunct("(")) {
                j = heads.matching(h, j, "(", ")");
            } else if (!a.isPunct("&") && !a.isPunct("*") && !a.isPunct(",")) {
                break;
            }
        }
    }

    /** The name of a test written with a test macro: its arguments joined by dots. */
    private String testMacroName(Pending f, String macro) {
        StringBuilder arguments = new StringBuilder();

        for (int k = f.paramsOpen + 1; k < f.paramsClose; k++) {
            Token a = t.get(k);
            if (a.isIdent() || a.kind() == Token.Kind.STRING) {
                arguments.append(arguments.length() > 0 ? "." : "").append(a.text());
            }
        }

        return arguments.length() > 0 ? arguments.toString() : macro;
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

        for (int k = from; k < to; k++) {            // Cut a default value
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
            end--;                                  // An array suffix
        }

        if (end - from < 2) {
            return null;
        }

        Token last = t.get(end - 1);
        return last.isIdent() && !NOT_A_PARAMETER.contains(last.text()) ? last.text() : null;
    }

    // ---- the body of a function -------------------------------------------------------------

    private void finish(Pending f, int bodyClose) {
        int complexity = 1 + Shapes.decisions(t, f.bodyOpen + 1, bodyClose - 1, java);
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
                ends = curly == 0 && round == 0 && !goesOn(first, k);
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

    /**
     * Whether the statement that began at {@code first} goes on after the closing brace at
     * {@code k}: an else, a catch, the while of a do, or punctuation that continues an
     * expression.
     */
    private boolean goesOn(int first, int k) {
        Token next = t.get(k + 1);
        return next.isIdent("else") || next.isIdent("catch") || next.isIdent("finally")
                || (next.isIdent("while") && t.get(first).isIdent("do"))
                || next.isPunct(";") || next.isPunct(")") || next.isPunct(",")
                || next.isPunct(".") || next.isPunct("]");
    }
}
