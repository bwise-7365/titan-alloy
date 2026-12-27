package aji.shape;

import aji.lex.Token;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Reads the head of a brace: the code tokens since the last {@code ;}, {@code {} or
 * {@code }}. It finds the parenthesized groups, the annotations and the words that
 * {@link Finder} decides by, and answers questions about positions in a head.
 */
final class HeadReader {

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
    private static final Set<String> AFTER_TYPE_NAME = Set.of("extends", "implements",
            "permits", "final");

    /**
     * What one pass over a head finds. The positions are indexes into {@link #tokens}, which
     * are positions in the file's code tokens.
     */
    static final class Head {
        final List<Integer> tokens;
        // Open, close, name of each parenthesized group
        final List<int[]> groups = new ArrayList<>();
        final Set<String> annotations = new LinkedHashSet<>();
        String operatorName;
        int operatorGroup = -1;
        int firstAssign = -1;
        int typeWordAt = -1;
        int firstPlain = -1;                            // The first token that is no annotation
        boolean namespace;
        // Template brackets open where the pass stands
        int angle;

        Head(List<Integer> tokens) {
            this.tokens = tokens;
        }

        int size() {
            return tokens.size();
        }
    }

    private final List<Token> t;
    private final boolean java;

    HeadReader(List<Token> code, boolean java) {
        this.t = code;
        this.java = java;
    }

    /** The head of the brace at {@code brace}, whose tokens begin at {@code segment}. */
    Head read(int segment, int brace) {
        return scan(headTokens(segment, brace));
    }

    /**
     * The code tokens of the head, without directives, and without a C++ access label such
     * as {@code public:} or the commas between the constants of an enum at its start.
     */
    private List<Integer> headTokens(int segment, int brace) {
        List<Integer> h = new ArrayList<>();
        for (int k = segment; k < brace; k++) {
            if (t.get(k).kind() != Token.Kind.DIRECTIVE) {
                h.add(k);
            }
        }

        int from = 0;
        for (int j = 0; j + 1 < h.size(); j++) {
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
            from++;
        }
        return h.subList(from, h.size());
    }

    /** One pass over the head: its parenthesized groups, annotations and marker words. */
    private Head scan(List<Integer> h) {
        Head head = new Head(h);
        int n = h.size();
        for (int j = 0; j < n; j++) {
            Token a = at(h, j);
            if (a.isPunct("@") && java && j + 1 < n && at(h, j + 1).isIdent()) {
                j = annotation(head, j);
                continue;
            }
            if (head.firstPlain < 0) {
                head.firstPlain = j;
            }
            if (a.kind() == Token.Kind.PUNCT) {
                j = punctuation(head, j);
                continue;
            }
            if (!a.isIdent()) {
                continue;
            }

            String w = a.text();
            if (w.equals("operator") && !java) {
                j = operator(head, j);
                continue;
            }
            if (head.angle > 0) {
                continue;
            }
            head.namespace |= w.equals("namespace") && !java && j <= 1;
            if (head.typeWordAt < 0 && (TYPE_WORDS.contains(w) || record(h, j))) {
                head.typeWordAt = j;
            }
        }
        return head;
    }

    /** Whether the Java word record begins a declaration at j: a name and ( or < follow. */
    private boolean record(List<Integer> h, int j) {
        return java && at(h, j).isIdent("record") && j + 2 < h.size() && at(h, j + 1).isIdent()
                && (at(h, j + 2).isPunct("(") || at(h, j + 2).isPunct("<"));
    }

    /**
     * Reads the Java annotation whose {@code @} stands at {@code j}, with its arguments, and
     * returns the position of its last token. {@code @interface} is a type word instead.
     */
    private int annotation(Head head, int j) {
        List<Integer> h = head.tokens;
        int n = h.size();

        if (at(h, j + 1).text().equals("interface")) {
            head.typeWordAt = head.typeWordAt < 0 ? j + 1 : head.typeWordAt;
            head.firstPlain = head.firstPlain < 0 ? j : head.firstPlain;
            return j + 1;
        }

        int e = j + 1;

        while (e + 2 < n && at(h, e + 1).isPunct(".") && at(h, e + 2).isIdent()) {
            e += 2;
        }

        head.annotations.add("@" + at(h, e).text());

        if (e + 1 < n && at(h, e + 1).isPunct("(")) {
            e = matching(h, e + 1, "(", ")");
        }

        return e;
    }

    /**
     * Reads a punctuation token of the head: a C++ attribute is skipped, a parenthesized
     * group is recorded with the name before it, template brackets are counted, and the
     * first assignment is noted. Returns the position of the last token read.
     */
    private int punctuation(Head head, int j) {
        List<Integer> h = head.tokens;
        String p = at(h, j).text();

        if (p.equals("[") && !java && j + 1 < h.size() && at(h, j + 1).isPunct("[")) {
            return matching(h, j, "[", "]");
        }

        if (p.equals("(")) {
            int close = matching(h, j, "(", ")");
            if (head.angle == 0) {
                head.groups.add(new int[] {j, close, nameBefore(h, j)});
            }
            return close;
        }

        if (p.equals("<")) {
            head.angle++;
        } else if (p.equals(">")) {
            head.angle = Math.max(0, head.angle - 1);
        } else if (p.equals("=") && head.angle == 0 && head.firstAssign < 0) {
            head.firstAssign = j;
        }

        return j;
    }

    /**
     * Reads a C++ operator function's name, {@code operator} with the symbol that follows it,
     * and its parameter group. Returns the position of the group's closing parenthesis, or
     * the end of the head when it has none.
     */
    private int operator(Head head, int j) {
        List<Integer> h = head.tokens;
        int n = h.size();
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

        if (e >= n) {
            return n;
        }

        int close = matching(h, e, "(", ")");
        head.operatorGroup = head.groups.size();
        head.operatorName = name.toString();
        head.groups.add(new int[] {e, close, j});
        return close;
    }

    /**
     * The group that is the parameter list, or -1: the first named group, unless a name and
     * a later named group follow it, in which case the earlier group was a macro.
     */
    int parameterGroup(Head head) {
        List<Integer> h = head.tokens;
        int g = nextNamed(head.groups, 0);

        while (g >= 0) {
            int after = head.groups.get(g)[1] + 1;
            int later = nextNamed(head.groups, g + 1);
            boolean macro = later >= 0 && after < h.size() && at(h, after).isIdent()
                    && !AFTER_PARAMETERS.contains(at(h, after).text());
            if (!macro) {
                break;
            }
            g = later;
        }

        return g;
    }

    Token at(List<Integer> h, int j) {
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

    boolean has(List<Integer> h, int from, String ident) {
        for (int j = from; j < h.size(); j++) {
            if (at(h, j).isIdent(ident)) {
                return true;
            }
        }

        return false;
    }

    /** Whether a single colon stands outside parentheses at or after a position of the head. */
    boolean hasColon(List<Integer> h, int from) {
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
    int matching(List<Integer> h, int open, String left, String right) {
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
    int nameBefore(List<Integer> h, int open) {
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

    /** The name of a type: the last name after the type word and before its bases. */
    String typeName(List<Integer> h, int wordAt) {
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
}
