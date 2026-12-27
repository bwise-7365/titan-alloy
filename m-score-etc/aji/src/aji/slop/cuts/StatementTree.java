package aji.slop.cuts;

import aji.lex.Token;
import aji.shape.Function;
import aji.shape.Shapes;
import aji.shape.SourceFile;
import aji.text.Blocks;
import aji.text.Variables;
import aji.text.Words;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The statements of a function, at every depth, with what each assigns, reads, declares and
 * calls. {@link Slice} follows a variable through them; its description says how a statement
 * is read and when one depends on another.
 */
final class StatementTree {

    /** A function with more statements is not read to its end. */
    static final int MOST = 400;

    private static final Set<String> KEYWORDS = Set.of("if", "for", "while", "switch", "catch",
            "return", "sizeof", "synchronized", "new", "throw", "assert", "static_cast",
            "dynamic_cast", "const_cast", "reinterpret_cast", "decltype", "typeid", "alignof",
            "super", "this");

    /** One statement, at any depth. */
    static final class Node {
        final int number;
        final int first;
        final int last;
        final Node parent;
        final int block;                                // The opening brace of its block
        final List<int[]> own = new ArrayList<>();      // Its tokens outside its child blocks
        final List<Node> children = new ArrayList<>();
        final Set<String> defs = new LinkedHashSet<>();
        final Set<String> reads = new LinkedHashSet<>();
        final Set<String> declares = new LinkedHashSet<>();
        final Set<String> kills = new LinkedHashSet<>();
        final Set<String> passes = new LinkedHashSet<>();   // Given to a call that stands alone
        boolean loop;
        boolean jump;
        boolean changes;                                // Calls something that is no query
        int decisions;

        Node(int number, int first, int last, Node parent, int block) {
            this.number = number;
            this.first = first;
            this.last = last;
            this.parent = parent;
            this.block = block;
        }
    }

    final List<Token> c;
    final int[] match;
    final SourceFile file;
    final Function fn;
    final boolean java;
    final List<Node> nodes = new ArrayList<>();
    final Map<String, List<Node>> defs = new HashMap<>();
    final Map<String, Node> declared = new LinkedHashMap<>();

    StatementTree(SourceFile file, Function fn, boolean java) {
        this.file = file;
        this.fn = fn;
        this.java = java;
        this.c = file.code();
        this.match = Blocks.partners(c);
        build(fn.bodyOpen(), null);
        Map<String, List<Node>> byName = new HashMap<>();

        for (Node n : nodes) {
            read(n);
            n.declares.forEach(x -> byName.computeIfAbsent(x, k -> new ArrayList<>())
                    .add(n));
        }

        for (Node n : nodes) {                          // Names become variables
            rename(n.defs, n, byName);
            rename(n.reads, n, byName);
            rename(n.kills, n, byName);
            rename(n.passes, n, byName);
        }

        for (Node n : nodes) {
            rename(n.declares, n, byName);
            n.defs.forEach(x -> defs.computeIfAbsent(x, k -> new ArrayList<>()).add(n));
            n.declares.forEach(x -> declared.putIfAbsent(x, n));
        }
    }

    private void rename(Set<String> names, Node n, Map<String, List<Node>> byName) {
        List<String> keys = new ArrayList<>();
        names.forEach(x -> keys.add(key(x, n, byName)));
        names.clear();
        names.addAll(keys);
    }

    /**
     * Whether a statement can use what another one declares: a loop or the like declares for
     * the statements inside it, any other for those that follow in the same block.
     */
    private boolean inScope(Node user, Node declaring) {
        if (declaring == user) {
            return true;
        }

        if (declaring.children.isEmpty()) {
            return user.first > declaring.first && user.first > declaring.block
                    && user.last < match[declaring.block];
        }

        return user.first >= declaring.first && user.last <= declaring.last;
    }

    /**
     * The variable that a name stands for in a statement: the name with the number of the
     * statement that declares it, the nearest one in scope; a parameter has {@code #p},
     * and a name that the function does not declare stays as it is.
     */
    private String key(String x, Node n, Map<String, List<Node>> byName) {
        Node best = null;

        for (Node d : byName.getOrDefault(x, List.of())) {
            best = inScope(n, d) ? d : best;
        }

        if (best != null) {
            return x + "#" + best.number;
        }

        if (fn.params().contains(x)) {
            return x + "#p";
        }

        return x;
    }

    private void build(int open, Node parent) {
        for (Blocks.Span s : Blocks.statements(c, match, open, match[open])) {
            if (nodes.size() > MOST) {
                return;
            }
            Node n = new Node(nodes.size(), s.first(), s.last(), parent, open);
            nodes.add(n);
            if (parent != null) {
                parent.children.add(n);
            }
            int from = s.first();
            for (int k = s.first(); k <= s.last(); k++) {
                Token t = c.get(k);
                if ((t.isPunct("(") || t.isPunct("[")) && match[k] > k) {
                    k = match[k];
                } else if (t.isPunct("{") && match[k] > k) {
                    if (statementBlock(k)) {
                        n.own.add(new int[] {from, k});
                        build(k, n);
                        from = match[k];
                    }
                    k = match[k];
                }
            }
            if (from <= s.last()) {
                n.own.add(new int[] {from, s.last()});
            }
        }
    }

    /** Whether a brace opens a block of statements of this function. */
    private boolean statementBlock(int k) {
        if (k < 1 || Blocks.innermost(file, fn, k) != fn) {
            return false;
        }

        Token before = c.get(k - 1);

        if (before.isPunct(")") && match[k - 1] > 0) {
            Token head = c.get(match[k - 1] - 1);
            return head.isIdent("if") || head.isIdent("for") || head.isIdent("while")
                    || head.isIdent("switch") || head.isIdent("catch")
                    || head.isIdent("synchronized") || head.isIdent("try");
        }

        return before.isIdent("else") || before.isIdent("do") || before.isIdent("try")
                || before.isIdent("finally") || before.isPunct(";") || before.isPunct("{")
                || before.isPunct("}");
    }

    /** Fills in what a statement's own tokens assign, read, declare and call. */
    private void read(Node n) {
        Token head = c.get(n.first);
        n.loop = head.isIdent("for") || head.isIdent("while") || head.isIdent("do");
        boolean callAlone = callStandsAlone(n);

        for (int[] range : n.own) {
            n.decisions += Shapes.decisions(c, range[0], range[1], java);
            Set<String> assigned = Variables.assigned(c, range[0], range[1]);
            boolean declaring = false;                  // Inside "int a = 0, b = 0"
            int depth = 0;
            for (int k = Math.max(range[0], 2); k <= range[1] && k + 2 < c.size(); k++) {
                Token t = c.get(k);
                depth += nesting(t);
                n.jump |= jumps(t);
                n.changes |= changesState(k);
                if (!Variables.isName(c, k)) {
                    continue;
                }
                boolean declares = Variables.declares(c, k)
                        || declaring && depth == 0 && continuesDeclaration(k);
                declaring |= declares && depth == 0;
                note(n, k, declares, assigned.contains(t.text()), callAlone && depth > 0);
            }
        }
    }

    /**
     * Whether a statement is a call that stands alone: one plain statement with no block,
     * no return or throw, and no assignment outside parentheses.
     */
    private boolean callStandsAlone(Node n) {
        Token head = c.get(n.first);
        boolean callAlone = n.children.isEmpty() && simple(n) && !head.isIdent("return")
                && !head.isIdent("throw");

        for (int k = n.first, depth = 0; k <= n.last && callAlone; k++) {
            Token t = c.get(k);
            depth += nesting(t);
            callAlone = !(depth == 0 && t.isPunct("="));
        }

        return callAlone;
    }

    /** What a token does to the depth of brackets: +1, -1 or 0. */
    private static int nesting(Token t) {
        if (t.isPunct("(") || t.isPunct("[") || t.isPunct("{")) {
            return 1;
        }

        if (t.isPunct(")") || t.isPunct("]") || t.isPunct("}")) {
            return -1;
        }

        return 0;
    }

    private static boolean jumps(Token t) {
        return t.isIdent("return") || t.isIdent("break") || t.isIdent("continue")
                || t.isIdent("goto") || t.isIdent("co_return");
    }

    /** Whether the token at k calls something that is no query and no constructor. */
    private boolean changesState(int k) {
        Token t = c.get(k);
        boolean call = t.isIdent() && c.get(k + 1).isPunct("(")
                && !KEYWORDS.contains(t.text());
        return call && !Words.query(t.text()) && !Character.isUpperCase(t.text().charAt(0));
    }

    /** Whether the name at k is the next variable of a declaration list, after a comma. */
    private boolean continuesDeclaration(int k) {
        Token after = c.get(k + 1);
        return c.get(k - 1).isPunct(",")
                && (after.isPunct("=") || after.isPunct(",") || after.isPunct(";"));
    }

    /**
     * Records the name at k in the sets of the statement: what it declares, passes to a
     * call that stands alone, assigns, reads, and plainly reassigns.
     *
     * @param declares whether the name is declared here
     * @param assigned whether the name is assigned in the statement's own tokens
     * @param passed   whether the name is an argument of a call that stands alone
     */
    private void note(Node n, int k, boolean declares, boolean assigned, boolean passed) {
        String x = c.get(k).text();
        boolean plain = c.get(k + 1).isPunct("=") && !c.get(k + 2).isPunct("=");
        boolean element = elementAssigned(k);
        boolean receiver = receiver(n, k);

        if (declares) {
            n.declares.add(x);
        }

        if (passed) {
            n.passes.add(x);
        }

        if (declares || assigned || element || receiver) {
            n.defs.add(x);
        }

        if (!(declares || plain) || element || receiver) {
            n.reads.add(x);
        }

        if ((k == n.first || declares) && plain && n.children.isEmpty() && simple(n)) {
            n.kills.add(x);
        }
    }

    /** Whether an element of the name at k is assigned: {@code a[i] = ...}. */
    private boolean elementAssigned(int k) {
        return c.get(k + 1).isPunct("[") && match[k + 1] > 0
                && match[k + 1] + 2 < c.size() && c.get(match[k + 1] + 1).isPunct("=")
                && !c.get(match[k + 1] + 2).isPunct("=");
    }

    /**
     * Whether the name at k is changed as the receiver of a call at the head of the
     * statement ({@code list.add(x)}), or by {@code ++} or {@code --} before it.
     */
    private boolean receiver(Node n, int k) {
        return k == n.first && (c.get(k + 1).isPunct(".")
                || c.get(k + 1).isPunct("-") && c.get(k + 2).isPunct(">"))
                || c.get(k - 1).isPunct("+") && c.get(k - 2).isPunct("+")
                || c.get(k - 1).isPunct("-") && c.get(k - 2).isPunct("-")
                && !c.get(k - 3).isIdent() && !c.get(k - 3).isPunct(")");
    }

    /** Whether a statement is one plain statement: no head of a branch or a loop. */
    private boolean simple(Node n) {
        Token head = c.get(n.first);
        return !head.isIdent("if") && !head.isIdent("for") && !head.isIdent("while")
                && !head.isIdent("do") && !head.isIdent("switch") && !head.isIdent("try");
    }

    /** Whether a statement lies in the block that a brace opens, at any depth. */
    private boolean inside(Node n, int block) {
        return n.first > block && n.last < match[block];
    }

    private Node loopOf(Node n) {
        Node outer = null;
        for (Node p = n; p != null; p = p.parent) {
            outer = p.loop ? p : outer;
        }
        return outer;
    }

    /** Whether a statement, or one inside it, is a break, continue or return. */
    private boolean holdsJump(Node n) {
        for (Node m : nodes) {
            if (m.jump && m.first >= n.first && m.last <= n.last) {
                return true;
            }
        }

        return false;
    }

    /**
     * Whether a statement, or one that encloses it, follows a statement of its own block
     * that holds a jump: whether it runs then depends on that jump.
     */
    boolean followsJump(Node n) {
        for (Node a = n; a != null; a = a.parent) {
            for (Node e : nodes) {
                if (e.block == a.block && e.first < a.first && holdsJump(e)) {
                    return true;
                }
            }
        }

        return false;
    }

    /** Whether the value that statement d gives x can be the one that statement m reads. */
    boolean reaches(Node d, String x, Node m) {
        if (d == m) {
            return false;
        }

        Node loop = loopOf(m);
        boolean round = loop != null && d.first >= loop.first && d.last <= loop.last;

        // What stands later in the text reaches m only by way of a loop around both.
        if (d.first > m.first) {
            return round;
        }

        for (Node k : defs.getOrDefault(x, List.of())) {
            boolean between = k.kills.contains(x) && k.first > d.last && k.last < m.first;
            if (between && !round && (inside(d, k.block) || inside(m, k.block))) {
                return false;
            }
        }

        return true;
    }
}
