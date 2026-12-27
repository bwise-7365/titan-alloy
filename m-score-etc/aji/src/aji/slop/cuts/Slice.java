package aji.slop.cuts;

import aji.lex.Token;
import aji.measure.Move;
import aji.shape.Function;
import aji.shape.SourceFile;
import aji.slop.cuts.StatementTree.Node;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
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
 * <li>A statement is what {@link aji.text.Blocks#statements} gives, at every depth. A statement
 * with blocks stands for its head, as a branch node does; a body without braces belongs to its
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
 * <li>For A2 a call is taken for a query by its name ({@link aji.text.Words#query}), or it is the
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

    /**
     * The best computation that can be cut out of a function, or null: among those that pass
     * the rules, one that brings the rest to the limit or under it goes first, then the one
     * with the smallest share of statements that stay in both, then the largest.
     *
     * @param limit the complexity that neither of the two functions should exceed
     */
    public static Slice best(SourceFile file, Function fn, boolean java, double limit) {
        StatementTree tree = new StatementTree(file, fn, java);

        if (tree.nodes.size() > StatementTree.MOST || tree.nodes.size() < 4) {
            return null;
        }

        Set<String> locals = new LinkedHashSet<>(tree.declared.keySet());
        fn.params().forEach(p -> locals.add(p + "#p"));

        // Rule B1: a variable that the function returns is its result already.
        Set<String> returned = new LinkedHashSet<>();
        List<Token> code = tree.c;

        for (int k = fn.bodyOpen() + 1; k + 2 < fn.bodyClose(); k++) {
            if (code.get(k).isIdent("return") && code.get(k + 2).isPunct(";")) {
                returned.add(code.get(k + 1).text());              // Rule B1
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

        found.sort(Comparator.comparing((Slice s) -> s.extract().complexityRest() > limit)
                .thenComparingDouble(s -> (double) s.staying() / s.statements())
                .thenComparingInt(s -> -s.statements()).thenComparing(Slice::variable));
        return found.isEmpty() ? null : found.get(0);
    }

    /** The computation of one variable, or null when a rule refuses it. */
    private static Slice of(StatementTree tree, String v, Set<String> locals, double limit) {
        List<Node> criteria = tree.defs.getOrDefault(v, List.of());
        Set<Node> union = union(tree, criteria, locals);
        if (union.size() <= criteria.size() || union.stream().anyMatch(n -> n.jump)
                || union.stream().anyMatch(tree::followsJump)) {
            return null;                                    // Rules B2 and A1
        }
        if (tree.nodes.stream().noneMatch(m -> !union.contains(m) && m.reads.contains(v))) {
            return null;                                    // Nothing reads the result
        }

        Set<Node> removed = removable(tree, union, v);
        List<Node> staying = new ArrayList<>();
        for (Node n : tree.nodes) {
            if (union.contains(n) && !removed.contains(n)) {
                staying.add(n);
            }
        }
        if (!worthAFunction(criteria, removed, staying) || !stayClean(tree, staying, locals)
                || found(removed, v) == 0 || leavesTry(tree, removed)) {
            return null;
        }

        Node site = tree.nodes.stream().filter(removed::contains).findFirst().orElseThrow();
        if (site.parent != null || !runs(tree, removed) || antiDepends(tree, site, union,
                removed, locals)) {
            return null;                                    // aji's one place, and rule A3
        }
        return slice(tree, v, union, removed, staying, limit);
    }

    /**
     * The union of the backward slices from the statements that assign the variable: each
     * statement with the branches that decide it, the declarations of what it names, and the
     * earlier statements whose values it can read.
     */
    private static Set<Node> union(StatementTree tree, List<Node> criteria, Set<String> locals) {
        Set<Node> union = new LinkedHashSet<>();
        List<Node> work = new ArrayList<>(criteria);

        while (!work.isEmpty()) {
            Node n = work.remove(work.size() - 1);
            if (n == null || !union.add(n)) {              // A parameter has no declaration
                continue;
            }
            if (n.parent != null) {
                work.add(n.parent);                         // The branch that decides it
            }
            for (String x : n.reads) {
                work.add(tree.declared.get(x));
                for (Node d : tree.defs.getOrDefault(x, List.of())) {
                    if (tree.reaches(d, x, n)) {
                        work.add(d);
                    }
                }
            }
            // A statement that assigns a local cannot leave without the declaration of it.
            for (String x : n.defs) {
                if (locals.contains(x)) {
                    work.add(tree.declared.get(x));
                }
            }
        }

        return union;
    }

    /** The statements of the union that can leave the function, once no more must stay. */
    private static Set<Node> removable(StatementTree tree, Set<Node> union, String v) {
        Set<Node> removed = new LinkedHashSet<>(union);

        for (boolean changed = true; changed; ) {
            changed = false;
            for (int k = tree.nodes.size() - 1; k >= 0; k--) { // Children before their parents
                Node n = tree.nodes.get(k);
                if (removed.contains(n) && !removable(tree, n, v, removed)) {
                    removed.remove(n);
                    changed = true;
                }
            }
        }

        return removed;
    }

    /**
     * Rule B3, and aji's own measure of worth: some statement that assigns the variable
     * leaves, at least {@link #FEWEST} statements leave, and no more stay in both than leave.
     */
    private static boolean worthAFunction(List<Node> criteria, Set<Node> removed,
                                          List<Node> staying) {
        if (removed.isEmpty() || criteria.stream().noneMatch(removed::contains)) {
            return false;
        }
        return removed.size() >= FEWEST && staying.size() <= removed.size();
    }

    /**
     * Rule A2: a statement that stays in both calls nothing that changes state, assigns
     * locals alone, and is no while or do loop.
     */
    private static boolean stayClean(StatementTree tree, List<Node> staying, Set<String> locals) {
        for (Node n : staying) {
            Token head = tree.c.get(n.first);
            if (n.changes || !locals.containsAll(n.defs) || head.isIdent("while")
                    || head.isIdent("do")) {
                return false;
            }
        }

        return true;
    }

    /** Whether a removed statement would leave a try or synchronized block that stays. */
    private static boolean leavesTry(StatementTree tree, Set<Node> removed) {
        for (Node n : removed) {
            for (Node p = n.parent; p != null; p = p.parent) {
                Token head = tree.c.get(p.first);
                if (!removed.contains(p) && (head.isIdent("try")
                        || head.isIdent("synchronized"))) {
                    return true;
                }
            }
        }

        return false;
    }

    /**
     * Whether a statement of the union can leave the function: nothing that remains reads
     * what it gives a variable, nothing that remains names a variable it declares, and every
     * statement of its blocks leaves too. The variable itself is given back by the call.
     */
    private static boolean removable(StatementTree tree, Node n, String v, Set<Node> removed) {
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
    private static boolean runs(StatementTree tree, Set<Node> removed) {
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
    private static boolean antiDepends(StatementTree tree, Node site, Set<Node> union,
                                       Set<Node> removed, Set<String> locals) {
        for (Node s : union) {                              // All of them run at the place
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

    private static Slice slice(StatementTree tree, String v, Set<Node> union, Set<Node> removed,
                               List<Node> staying, double limit) {
        List<Token> code = tree.c;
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
                    lines.set(code.get(k).line(), code.get(k).endLine() + 1);
                    if (removed.contains(n)) {
                        gone.set(code.get(k).line(), code.get(k).endLine() + 1);
                    }
                }
            }
        }

        int complexityNew = 1 + decisions;
        int complexityRest = fn.complexity() - decisionsGone;

        // A computation without a decision takes no complexity along, and one above the limit only
        // moves the problem.
        if (complexityNew < 2 || complexityNew > limit) {
            return null;
        }

        int linesNew = lines.cardinality() + 3;             // Its first line, a return, a brace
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
        staying.forEach(n -> stayingLines.add(code.get(n.first).line()));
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
            b.append(b.length() == 0 ? "" : ", ").append(from);

            if (to > from) {
                b.append(" to ").append(to);
            }

            from = removedLines.nextSetBit(to + 1);
        }

        return b.toString();
    }
}
