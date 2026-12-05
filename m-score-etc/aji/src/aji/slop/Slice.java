package aji.slop;

import aji.lex.Token;
import aji.measure.Move;
import aji.shape.Function;
import aji.shape.Shapes;
import aji.shape.SourceFile;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The whole computation of one variable of a function, as a function of its own: every
 * statement that assigns the variable, with the statements those depend on. They need not
 * stand in a row.
 *
 * <p>This follows Tsantalis and Chatzigeorgiou, "Identification of Extract Method Refactoring
 * Opportunities" (CSMR 2009, Section 5). For a variable declared in the method they take each
 * statement that assigns it as a slicing criterion, compute its backward slice in the program
 * dependence graph, and unite the slices. Some statements of the union can be removed from
 * the method; the others are needed by what remains and stay in both. A suggestion must pass
 * six rules:
 * <ul>
 * <li>A1: the union holds no {@code break}, {@code continue} or {@code return};</li>
 * <li>A2: a statement that stays in both calls nothing that changes the state of an object;</li>
 * <li>A3: no statement that remains uses a variable before a removed statement, which now
 * runs earlier, has changed it (an anti-dependence);</li>
 * <li>B1: the variable is not the one the method returns;</li>
 * <li>B2: the union holds more statements than assign the variable;</li>
 * <li>B3: not every statement that assigns the variable stays in both.</li>
 * </ul>
 * They rank by the share of the extracted statements that stay in both, the least first, and
 * then by the number of statements extracted.
 *
 * <p>aji reads tokens and builds no dependence graph, so it differs in these points.
 * <ul>
 * <li>A statement is what {@link Blocks#statements} gives, at every depth. A statement with
 * blocks stands for its head, as a branch node does; a body without braces belongs to its
 * head.</li>
 * <li>A statement depends on its enclosing statements, on the declaration of each local it
 * names, and on each earlier statement that assigns a local it reads, unless a plain
 * assignment that must run in between assigns that local again. In a loop a later statement
 * counts as earlier. A call on a variable at the head of a statement ({@code list.add(x)})
 * counts as assigning it. A name stands for the variable that the nearest declaration in
 * scope gives it, so two loops that each declare {@code i} have two variables.</li>
 * <li>The paper tries every block-based region and puts the call before the region. aji
 * tries one place: where the first removed statement stood, which must be a statement of the
 * function's body itself.</li>
 * <li>For A2 a call is taken for a query by its name ({@link Words#query}), or it is the
 * making of an object; a statement that stays in both may assign locals alone.</li>
 * <li>A field or a global that the function assigns is followed like a local. A3 also
 * refuses a removed statement that reads a variable which a remaining statement before it
 * passes to a call that stands alone ({@code sort(values)}), since such a call may change
 * what it is given. A call that changes a field cannot be seen, and the fix says so.</li>
 * <li>In a dependence graph a statement that follows a conditional {@code break},
 * {@code continue} or {@code return} depends on that condition, so rule A1 refuses its
 * slice. aji refuses the same: no statement of the union, and none that encloses one, may
 * follow a statement of its block that holds such a jump.</li>
 * <li>A removed statement must not stand in a {@code try} or a {@code synchronized} block
 * that stays: it would run outside it. And no {@code while} or {@code do} may stay in both:
 * what ends such a loop is often changed by a call in its body, which tokens do not show.</li>
 * <li>Of its own, aji asks that at least {@link #FEWEST} statements leave the function and
 * that no more stay in both than leave: the designer who judged the paper's suggestions
 * refused those of two or three statements.</li>
 * </ul>
 *
 * @param variable     the variable whose computation it is
 * @param statements   the statements of the union
 * @param staying      those of them that stay in the function as well
 * @param removedLines the code lines that leave the function
 * @param stayingLines the first line of each statement that stays in both
 * @param takes        the parameters of the function that the computation reads
 * @param extract      the complexity and the lines of the two functions that result
 */
public record Slice(String variable, int statements, int staying, BitSet removedLines,
                    List<Integer> stayingLines, List<String> takes, Extract extract) {

    /** The fewest statements that a computation takes out of its function. */
    public static final int FEWEST = 3;

    /** A function with more statements is not tried. */
    private static final int MOST_STATEMENTS = 400;

    /** One statement, at any depth. */
    private static final class Node {
        final int number;
        final int first;
        final int last;
        final Node parent;
        final int block;                                // the opening brace of its block
        final List<int[]> own = new ArrayList<>();      // its tokens outside its child blocks
        final List<Node> children = new ArrayList<>();
        final Set<String> defs = new LinkedHashSet<>();
        final Set<String> reads = new LinkedHashSet<>();
        final Set<String> declares = new LinkedHashSet<>();
        final Set<String> kills = new LinkedHashSet<>();
        final Set<String> passes = new LinkedHashSet<>();   // given to a call that stands alone
        boolean loop;
        boolean jump;
        boolean changes;                                // calls something that is no query
        int decisions;

        Node(int number, int first, int last, Node parent, int block) {
            this.number = number;
            this.first = first;
            this.last = last;
            this.parent = parent;
            this.block = block;
        }
    }

    /** The statements of a function with what each assigns and reads. */
    private static final class Tree {
        final List<Token> c;
        final int[] match;
        final SourceFile file;
        final Function fn;
        final boolean java;
        final List<Node> nodes = new ArrayList<>();
        final Map<String, List<Node>> defs = new HashMap<>();
        final Map<String, Node> declared = new java.util.LinkedHashMap<>();

        Tree(SourceFile file, Function fn, boolean java) {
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
            for (Node n : nodes) {                          // names become variables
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
         * The variable that a name stands for in a statement: the name with the number of the
         * statement that declares it, the nearest one in scope; a parameter has {@code #p},
         * and a name that the function does not declare stays as it is.
         */
        private String key(String x, Node n, Map<String, List<Node>> byName) {
            Node best = null;
            for (Node d : byName.getOrDefault(x, List.of())) {
                boolean inScope = d == n || (d.children.isEmpty()
                        ? n.first > d.first && n.first > d.block && n.last < match[d.block]
                        : n.first >= d.first && n.last <= d.last);
                best = inScope ? d : best;
            }
            return best != null ? x + "#" + best.number : fn.params().contains(x) ? x + "#p" : x;
        }

        private void build(int open, Node parent) {
            for (Blocks.Span s : Blocks.statements(c, match, open, match[open])) {
                if (nodes.size() > MOST_STATEMENTS) {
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
            boolean callAlone = n.children.isEmpty() && simple(n) && !head.isIdent("return")
                    && !head.isIdent("throw");
            for (int k = n.first, depth = 0; k <= n.last && callAlone; k++) {
                Token t = c.get(k);
                depth += t.isPunct("(") || t.isPunct("[") || t.isPunct("{") ? 1
                        : t.isPunct(")") || t.isPunct("]") || t.isPunct("}") ? -1 : 0;
                callAlone = !(depth == 0 && t.isPunct("="));
            }
            for (int[] range : n.own) {
                n.decisions += Shapes.decisions(c, range[0], range[1], java);
                Set<String> assigned = Blocks.assigned(c, range[0], range[1]);
                boolean declaring = false;                  // inside "int a = 0, b = 0"
                int depth = 0;
                for (int k = Math.max(range[0], 2); k <= range[1] && k + 2 < c.size(); k++) {
                    Token t = c.get(k);
                    depth += t.isPunct("(") || t.isPunct("[") || t.isPunct("{") ? 1
                            : t.isPunct(")") || t.isPunct("]") || t.isPunct("}") ? -1 : 0;
                    n.jump |= t.isIdent("return") || t.isIdent("break") || t.isIdent("continue")
                            || t.isIdent("goto") || t.isIdent("co_return");
                    boolean call = t.isIdent() && c.get(k + 1).isPunct("(")
                            && !KEYWORDS.contains(t.text());
                    n.changes |= call && !Words.query(t.text())
                            && !Character.isUpperCase(t.text().charAt(0));
                    if (!Blocks.isName(c, k)) {
                        continue;
                    }
                    String x = t.text();
                    Token after = c.get(k + 1);
                    boolean declares = Blocks.declares(c, k) || declaring && depth == 0
                            && c.get(k - 1).isPunct(",") && (after.isPunct("=")
                            || after.isPunct(",") || after.isPunct(";"));
                    declaring |= declares && depth == 0;
                    boolean plain = c.get(k + 1).isPunct("=") && !c.get(k + 2).isPunct("=");
                    boolean element = c.get(k + 1).isPunct("[") && match[k + 1] > 0
                            && match[k + 1] + 2 < c.size() && c.get(match[k + 1] + 1).isPunct("=")
                            && !c.get(match[k + 1] + 2).isPunct("=");
                    boolean receiver = k == n.first && (c.get(k + 1).isPunct(".")
                            || c.get(k + 1).isPunct("-") && c.get(k + 2).isPunct(">"))
                            || c.get(k - 1).isPunct("+") && c.get(k - 2).isPunct("+")
                            || c.get(k - 1).isPunct("-") && c.get(k - 2).isPunct("-")
                            && !c.get(k - 3).isIdent() && !c.get(k - 3).isPunct(")");
                    if (declares) {
                        n.declares.add(x);
                    }
                    if (callAlone && depth > 0) {
                        n.passes.add(x);
                    }
                    if (declares || assigned.contains(x) || element || receiver) {
                        n.defs.add(x);
                    }
                    if (!(declares || plain) || element || receiver) {
                        n.reads.add(x);
                    }
                    if ((k == n.first || declares) && plain && n.children.isEmpty()
                            && simple(n)) {
                        n.kills.add(x);
                    }
                }
            }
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

    private static final Set<String> KEYWORDS = Set.of("if", "for", "while", "switch", "catch",
            "return", "sizeof", "synchronized", "new", "throw", "assert", "static_cast",
            "dynamic_cast", "const_cast", "reinterpret_cast", "decltype", "typeid", "alignof",
            "super", "this");

    /**
     * The best computation that can be cut out of a function, or null: among those that pass
     * the rules, one that brings the rest to the limit or under it goes first, then the one
     * with the smallest share of statements that stay in both, then the largest.
     *
     * @param limit the complexity that neither of the two functions should exceed
     */
    public static Slice best(SourceFile file, Function fn, boolean java, double limit) {
        Tree tree = new Tree(file, fn, java);
        if (tree.nodes.size() > MOST_STATEMENTS || tree.nodes.size() < 4) {
            return null;
        }
        Set<String> locals = new LinkedHashSet<>(tree.declared.keySet());
        fn.params().forEach(p -> locals.add(p + "#p"));
        Set<String> returned = new LinkedHashSet<>();
        List<Token> c = tree.c;
        for (int k = fn.bodyOpen() + 1; k + 2 < fn.bodyClose(); k++) {
            if (c.get(k).isIdent("return") && c.get(k + 2).isPunct(";")) {
                returned.add(c.get(k + 1).text());              // rule B1
            }
        }
        List<Slice> found = new ArrayList<>();
        for (String v : tree.declared.keySet()) {
            Node declared = tree.declared.get(v);
            if (returned.contains(name(v)) || declared.parent != null
                    || !declared.children.isEmpty()) {
                continue;
            }
            Slice s = of(tree, v, locals, limit);
            if (s != null) {
                found.add(s);
            }
        }
        found.sort(Comparator.comparingInt((Slice s) -> s.extract().complexityRest() <= limit
                        ? 0 : 1)
                .thenComparingDouble(s -> (double) s.staying() / s.statements())
                .thenComparingInt(s -> -s.statements()).thenComparing(Slice::variable));
        return found.isEmpty() ? null : found.get(0);
    }

    /** The computation of one variable, or null when a rule refuses it. */
    private static Slice of(Tree tree, String v, Set<String> locals, double limit) {
        List<Node> criteria = tree.defs.getOrDefault(v, List.of());
        Set<Node> union = new LinkedHashSet<>();
        List<Node> work = new ArrayList<>(criteria);
        while (!work.isEmpty()) {
            Node n = work.remove(work.size() - 1);
            if (n == null || !union.add(n)) {              // a parameter has no declaration
                continue;
            }
            if (n.parent != null) {
                work.add(n.parent);                         // the branch that decides it
            }
            for (String x : n.reads) {
                work.add(tree.declared.get(x));
                for (Node d : tree.defs.getOrDefault(x, List.of())) {
                    if (tree.reaches(d, x, n)) {
                        work.add(d);
                    }
                }
            }
            for (String x : n.defs) {
                if (locals.contains(x)) {
                    work.add(tree.declared.get(x));
                }
            }
        }
        if (union.size() <= criteria.size() || union.stream().anyMatch(n -> n.jump)
                || union.stream().anyMatch(tree::followsJump)) {
            return null;                                    // rules B2 and A1
        }
        List<Node> rest = new ArrayList<>();
        for (Node n : tree.nodes) {
            if (!union.contains(n)) {
                rest.add(n);
            }
        }
        if (rest.stream().noneMatch(m -> m.reads.contains(v))) {
            return null;                                    // nothing reads the result
        }
        Set<Node> removed = new LinkedHashSet<>(union);
        for (boolean changed = true; changed; ) {           // until no more must stay
            changed = false;
            for (int k = tree.nodes.size() - 1; k >= 0; k--) { // children before their parents
                Node n = tree.nodes.get(k);
                if (removed.contains(n) && !removable(tree, n, v, removed)) {
                    removed.remove(n);
                    changed = true;
                }
            }
        }
        List<Node> staying = new ArrayList<>();
        for (Node n : tree.nodes) {
            if (union.contains(n) && !removed.contains(n)) {
                staying.add(n);
            }
        }
        if (removed.isEmpty() || criteria.stream().noneMatch(removed::contains)) {
            return null;                                    // rule B3
        }
        if (removed.size() < FEWEST || staying.size() > removed.size()) {
            return null;                                    // too little to be worth a function
        }
        for (Node n : staying) {                            // rule A2
            Token head = tree.c.get(n.first);
            if (n.changes || !locals.containsAll(n.defs) || head.isIdent("while")
                    || head.isIdent("do")) {
                return null;
            }
        }
        if (found(removed, v) == 0) {
            return null;
        }
        for (Node n : removed) {
            for (Node p = n.parent; p != null; p = p.parent) {
                Token head = tree.c.get(p.first);
                if (!removed.contains(p) && (head.isIdent("try")
                        || head.isIdent("synchronized"))) {
                    return null;                            // it would leave its try block
                }
            }
        }
        Node site = tree.nodes.stream().filter(removed::contains).findFirst().orElseThrow();
        if (site.parent != null || !runs(tree, removed) || antiDepends(tree, site, union,
                removed, locals)) {
            return null;                                    // aji's one place, and rule A3
        }
        return slice(tree, v, union, removed, staying, limit);
    }

    /**
     * Whether a statement of the union can leave the function: nothing that remains reads
     * what it gives a variable, nothing that remains names a variable it declares, and every
     * statement of its blocks leaves too. The variable itself is given back by the call.
     */
    private static boolean removable(Tree tree, Node n, String v, Set<Node> removed) {
        if (!removed.containsAll(n.children)) {
            return false;
        }
        for (String x : n.defs) {
            if (x.equals(v)) {
                continue;
            }
            for (Node m : tree.nodes) {
                if (removed.contains(m)) {
                    continue;
                }
                if (m.reads.contains(x) && tree.reaches(n, x, m)
                        || n.declares.contains(x) && (m.reads.contains(x)
                        || m.defs.contains(x))) {
                    return false;
                }
            }
        }
        return true;
    }

    /** The number of removed statements that assign the variable. */
    private static long found(Set<Node> removed, String v) {
        return removed.stream().filter(n -> n.defs.contains(v)).count();
    }

    /** Whether the removed statements are more than one run of statements in one block. */
    private static boolean runs(Tree tree, Set<Node> removed) {
        List<Node> tops = new ArrayList<>();
        for (Node n : tree.nodes) {
            if (removed.contains(n) && (n.parent == null || !removed.contains(n.parent))) {
                tops.add(n);
            }
        }
        for (int k = 1; k < tops.size(); k++) {
            Node a = tops.get(k - 1);
            Node b = tops.get(k);
            if (a.block != b.block || tree.nodes.stream().anyMatch(m -> m.block == a.block
                    && m.first > a.last && m.last < b.first)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Rule A3. The removed statements run where the first of them stood. A statement that
     * remains between that place and a removed statement must not read what the removed one
     * assigns, and must not assign a field that the removed one reads.
     */
    private static boolean antiDepends(Tree tree, Node site, Set<Node> union,
                                       Set<Node> removed, Set<String> locals) {
        for (Node s : union) {                              // all of them run at the place
            for (Node r : tree.nodes) {
                if (removed.contains(r) || r.first <= site.first || r.first >= s.first) {
                    continue;
                }
                for (String x : s.defs) {
                    if (removed.contains(s) && r.reads.contains(x)) {
                        return true;
                    }
                }
                for (String x : s.reads) {
                    if (removed.contains(s) && !locals.contains(x) && r.defs.contains(x)
                            || r.passes.contains(x)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private static Slice slice(Tree tree, String v, Set<Node> union, Set<Node> removed,
                               List<Node> staying, double limit) {
        List<Token> c = tree.c;
        Function fn = tree.fn;
        BitSet lines = new BitSet();
        BitSet gone = new BitSet();
        int decisions = 0;
        int decisionsGone = 0;
        Set<String> reads = new LinkedHashSet<>();
        for (Node n : union) {
            decisions += n.decisions;
            decisionsGone += removed.contains(n) ? n.decisions : 0;
            reads.addAll(n.reads);
            for (int[] range : n.own) {
                for (int k = range[0]; k <= range[1]; k++) {
                    lines.set(c.get(k).line(), c.get(k).endLine() + 1);
                    if (removed.contains(n)) {
                        gone.set(c.get(k).line(), c.get(k).endLine() + 1);
                    }
                }
            }
        }
        int complexityNew = 1 + decisions;
        int complexityRest = fn.complexity() - decisionsGone;
        if (complexityNew < 2 || complexityNew > limit) {
            return null;
        }
        int linesNew = lines.cardinality() + 3;             // its first line, a return, a brace
        int linesRest = Math.max(1, fn.codeLines() - gone.cardinality() + 1);
        double massNew = complexityNew * Math.sqrt(linesNew);
        double massRest = complexityRest * Math.sqrt(linesRest);
        double erodedBefore = fn.complexity() > Extract.COMPLEX ? fn.mass() : 0;
        double erodedAfter = (complexityNew > Extract.COMPLEX ? massNew : 0)
                + (complexityRest > Extract.COMPLEX ? massRest : 0);
        Extract extract = new Extract(complexityNew, complexityRest, linesNew, linesRest,
                new Move.TextChange(linesNew + linesRest - fn.codeLines(), 0, 0,
                        erodedAfter - erodedBefore, massNew + massRest - fn.mass()));
        List<Integer> stayingLines = new ArrayList<>();
        staying.forEach(n -> stayingLines.add(c.get(n.first).line()));
        List<String> takes = new ArrayList<>();
        for (String p : fn.params()) {
            if (reads.contains(p + "#p") && takes.size() < 6) {
                takes.add(p);
            }
        }
        return new Slice(name(v), union.size(), staying.size(), gone, stayingLines, takes,
                extract);
    }

    /** The name of a variable, without the mark of its declaration. */
    private static String name(String variable) {
        int at = variable.indexOf('#');
        return at < 0 ? variable : variable.substring(0, at);
    }

    /** The removed lines as text: "2, 6 to 11, 19 to 20". */
    public String lines() {
        StringBuilder b = new StringBuilder();
        for (int from = removedLines.nextSetBit(0); from >= 0; ) {
            int to = removedLines.nextClearBit(from) - 1;
            b.append(b.length() == 0 ? "" : ", ").append(from == to ? String.valueOf(from)
                    : from + " to " + to);
            from = removedLines.nextSetBit(to + 1);
        }
        return b.toString();
    }
}
