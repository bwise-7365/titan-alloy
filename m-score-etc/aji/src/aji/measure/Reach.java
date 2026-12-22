package aji.measure;

import aji.graph.Graphs;
import aji.graph.IndexedGraph;
import aji.model.Dep;
import aji.model.SystemModel;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.Comparator;
import java.util.List;

/**
 * How far a change travels: the cumulative component dependency of Lakos (<i>Large-Scale C++
 * Software Design</i>, 1996, chapter 4), with propagation cost as a second reading.
 *
 * <p>A file's reach is the set of files it depends on, directly or through others, counting
 * itself. CCD is the sum of the reach sizes; ACD is CCD / N; NCCD divides CCD by that of a
 * balanced binary tree of N files, (N + 1) log2 (N + 1) - N, so a tree-shaped system scores
 * 1.0 and a chain of N files about N / (2 log2 N). Files in one cycle reach one another, which
 * inflates CCD as Lakos intends. Propagation cost (MacCormack, Rusnak and Baldwin, 2006) is
 * CCD / N squared.
 *
 * @param files       N
 * @param ccd         the cumulative component dependency
 * @param levels      the number of levels in the longest-path layering
 * @param heaviest    the files with the largest reach, largest first
 * @param mostReached the files reached by the most others, largest first
 * @param cuts        the dependencies whose removal lowers CCD the most, largest fall first
 */
public record Reach(int files, long ccd, int levels, List<Count> heaviest, List<Count> mostReached,
                    List<Cut> cuts) {

    /** How many of the lists' entries are kept. */
    public static final int LISTED = 10;

    public Reach {
        heaviest = List.copyOf(heaviest);
        mostReached = List.copyOf(mostReached);
        cuts = List.copyOf(cuts);
    }

    /** A file with a count of files: those it reaches, or those that reach it. */
    public record Count(String file, int count) {
    }

    /** A dependency and CCD without it. */
    public record Cut(Dep dep, long ccdAfter) {
    }

    public double acd() {
        return files == 0 ? Double.NaN : (double) ccd / files;
    }

    public double nccd() {
        return files == 0 ? Double.NaN : ccd / treeCcd(files);
    }

    public double propagationCost() {
        return files == 0 ? Double.NaN : (double) ccd / ((double) files * files);
    }

    /** CCD of a balanced binary tree of n components: (n + 1) log2 (n + 1) - n. */
    public static double treeCcd(int n) {
        return (n + 1) * (Math.log(n + 1) / Math.log(2)) - n;
    }

    /** The NCCD that a CCD of {@code ccd} gives for this system's size. */
    public double nccdOf(long ccd) {
        return ccd / treeCcd(files);
    }

    /** The measure with its lists and the cuts tried. */
    public static Reach of(SystemModel m) {
        return of(m, true);
    }

    /** The grade alone: no lists, no cuts tried. */
    public static Reach grade(SystemModel m) {
        return of(m, false);
    }

    private static Reach of(SystemModel model, boolean full) {
        IndexedGraph g = IndexedGraph.of(model);
        int n = g.size();
        BitSet[] reach = Graphs.reach(g.out());
        long ccd = Graphs.cumulativeDependency(reach);
        int levels;

        if (n == 0) {
            levels = 0;
        } else {
            levels = Graphs.derivedLayers(model).values().stream().mapToInt(Integer::intValue).max()
                    .orElse(0);
        }

        // The trials of moves need the grade alone.
        if (!full) {
            return new Reach(n, ccd, levels, List.of(), List.of(), List.of());
        }

        int[] reaches = new int[n];
        int[] reachedBy = new int[n];

        for (int a = 0; a < n; a++) {
            reaches[a] = reach[a].cardinality();
            for (int b = reach[a].nextSetBit(0); b >= 0; b = reach[a].nextSetBit(b + 1)) {
                reachedBy[b]++;
            }
        }

        List<Cut> cuts = new ArrayList<>();

        for (int a = 0; a < n; a++) {
            for (int b : g.out()[a]) {
                // Only a dependency on the boundary of a's reach can change the closure:
                // if b is reached from a through another file, cutting a -> b changes nothing.
                if (reachedOtherwise(g.out(), reach, a, b)) {
                    continue;
                }
                long after = Graphs.cumulativeDependency(Graphs.reach(Graphs.without(g.out(), a,
                        b)));
                if (after < ccd) {
                    cuts.add(new Cut(new Dep(g.ids().get(a), g.ids().get(b)), after));
                }
            }
        }

        cuts.sort(Comparator.comparingLong(Cut::ccdAfter).thenComparing(Cut::dep, Dep.ORDER));
        return new Reach(n, ccd, levels, top(g, reaches, 2), top(g, reachedBy, 2),
                cuts.subList(0, Math.min(LISTED, cuts.size())));
    }

    /**
     * True when b is in the reach of some other file c that a depends on directly, and c does
     * not reach a: then c reaches b without the dependency a -> b, and the closure stays the
     * same without it. When c reaches a, c might reach b only through a -> b, so the cut is
     * tried.
     */
    private static boolean reachedOtherwise(int[][] out, BitSet[] reach, int a, int b) {
        for (int c : out[a]) {
            if (c != b && reach[c].get(b) && !reach[c].get(a)) {
                return true;
            }
        }

        return false;
    }

    /** The files with the largest counts, at least {@code atLeast}, ties by name. */
    private static List<Count> top(IndexedGraph g, int[] count, int atLeast) {
        List<Count> all = new ArrayList<>();

        for (int a = 0; a < count.length; a++) {
            if (count[a] >= atLeast) {
                all.add(new Count(g.ids().get(a), count[a]));
            }
        }

        all.sort(Comparator.comparingInt((Count c) -> -c.count()).thenComparing(Count::file));
        return all.subList(0, Math.min(LISTED, all.size()));
    }

    /** The cuts as moves, in the order of the list. */
    public List<Move> moves() {
        List<Move> moves = new ArrayList<>();

        for (Cut c : cuts) {
            moves.add(new Move(Move.Kind.CUT, c.dep().from(), c.dep().to(), "reach",
                    "CCD " + ccd + " -> " + c.ccdAfter()));
        }

        return moves;
    }

    /** Lakos's three remedies for a costly dependency, for the report. */
    public static final String REMEDIES = "escalate the shared part to a level above both"
            + " files, demote it to a level below both, or insulate it (include it in the"
            + " source instead of the header, which takes it out of every user's reach)";
}
