package aji.measure;

import aji.model.Dep;
import aji.model.SystemModel;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Whether the groups tell the truth about where the dependencies are.
 *
 * <p>The modularity Q of Newman and Girvan ("Finding and evaluating community structure in
 * networks", <i>Physical Review E</i> 69, 2004) takes the dependency graph as undirected and
 * unweighted: with m edges, k_i the degree of file i and A_ij 1 when i and j are joined,
 * Q = (1 / 2m) times the sum over ordered pairs (i, j) in one group of A_ij - k_i k_j / 2m.
 * Dependencies that stay inside groups raise Q; large groups are discounted by what they
 * would hold by chance. Two separate equal cliques as two groups give Q = 0.5; one group
 * gives Q = 0.
 *
 * <p>The dependency profiles of Bouwers, van Deursen and Visser ("Dependency profiles for
 * software architecture evaluations", ICSM 2011) sort the files of a group by how their
 * dependencies cross its boundary: hidden (none cross), inbound (used from outside only),
 * outbound (uses outside only), transit (both). The share of hidden files is the second
 * reading of this measure.
 *
 * @param edges     m, the undirected edges (a pair joined in both directions counts once)
 * @param inside    the edges with both ends in one group
 * @param q         the modularity of the grouping
 * @param shifts    the single-file moves that raise Q, largest gain first
 * @param profiles  the four counts of each group, in name order
 * @param transits  the transit files, most crossing traffic first
 */
public record Fit(int edges, int inside, double q, List<Shift> shifts, List<Profile> profiles,
                  List<Transit> transits) {

    public static final int LISTED = 10;

    public Fit {
        shifts = List.copyOf(shifts);
        profiles = List.copyOf(profiles);
        transits = List.copyOf(transits);
    }

    /**
     * One file moved to another group.
     *
     * @param there the file's neighbors in the destination group
     * @param here  its neighbors in its own group
     */
    public record Shift(String file, String from, String to, double qAfter, int there, int here) {
    }

    public record Profile(String group, int files, int hidden, int inbound, int outbound,
                          int transit) {
    }

    /** A transit file with the crossing dependencies on it and from it. */
    public record Transit(String file, String group, int in, int out) {
    }

    public double insideShare() {
        return edges == 0 ? Double.NaN : (double) inside / edges;
    }

    public double hiddenShare() {
        int files = 0;
        int hidden = 0;

        for (Profile p : profiles) {
            files += p.files();
            hidden += p.hidden();
        }

        return files == 0 ? Double.NaN : (double) hidden / files;
    }

    public static Fit of(SystemModel m, Map<String, String> groupOf) {
        return of(m, groupOf, true);
    }

    public static Fit grade(SystemModel m, Map<String, String> groupOf) {
        return of(m, groupOf, false);
    }

    private static Fit of(SystemModel model, Map<String, String> groupOf, boolean full) {
        // The undirected graph: neighbors of each file, a pair once.
        Map<String, Set<String>> nb = new HashMap<>();
        for (String f : groupOf.keySet()) {
            nb.put(f, new TreeSet<>());
        }
        for (Dep d : model.deps()) {
            nb.get(d.from()).add(d.to());
            nb.get(d.to()).add(d.from());
        }
        int twoM = 0;
        for (Set<String> s : nb.values()) {
            twoM += s.size();
        }
        int edges = twoM / 2;
        double q = modularity(nb, groupOf, twoM);
        int inside = 0;
        for (Map.Entry<String, Set<String>> e : nb.entrySet()) {
            for (String g : e.getValue()) {
                if (groupOf.get(e.getKey()).equals(groupOf.get(g))) {
                    inside++;
                }
            }
        }
        inside /= 2;
        List<Profile> profiles = profiles(model, groupOf);
        // The trials of moves need the grades alone, and the lists are what takes the time.
        if (!full) {
            return new Fit(edges, inside, q, List.of(), profiles, List.of());
        }

        List<Shift> shifts = new ArrayList<>();
        for (String f : groupOf.keySet()) {
            String own = groupOf.get(f);
            Map<String, Integer> neighborGroups = new TreeMap<>();
            for (String g : nb.get(f)) {
                neighborGroups.merge(groupOf.get(g), 1, Integer::sum);
            }
            int here = neighborGroups.getOrDefault(own, 0);
            for (Map.Entry<String, Integer> e : neighborGroups.entrySet()) {
                if (e.getKey().equals(own)) {
                    continue;
                }
                // Q is worked out in full for each candidate. A formula for the change alone would
                // be faster and harder to check.
                Map<String, String> moved = new HashMap<>(groupOf);
                moved.put(f, e.getKey());
                double after = modularity(nb, moved, twoM);
                if (after > q + 1e-12) {
                    shifts.add(new Shift(f, own, e.getKey(), after, e.getValue(), here));
                }
            }
        }
        shifts.sort(Comparator.comparingDouble((Shift s) -> -s.qAfter())
                .thenComparing(Shift::file));

        List<Transit> transits = new ArrayList<>();
        Map<String, int[]> crossing = crossingCounts(model, groupOf);
        for (Map.Entry<String, int[]> e : crossing.entrySet()) {
            int[] c = e.getValue();
            if (c[0] > 0 && c[1] > 0) {
                transits.add(new Transit(e.getKey(), groupOf.get(e.getKey()), c[0], c[1]));
            }
        }
        // The product ranks a file that joins many to many above one with traffic in one direction.
        transits.sort((x, y) -> {
            long px = (long) x.in() * x.out();
            long py = (long) y.in() * y.out();
            return px != py ? Long.compare(py, px) : x.file().compareTo(y.file());
        });
        return new Fit(edges, inside, q, shifts.subList(0, Math.min(LISTED, shifts.size())),
                profiles, transits.subList(0, Math.min(LISTED, transits.size())));
    }

    /** Q for a grouping, from the neighbor sets of the undirected graph. */
    static double modularity(Map<String, Set<String>> nb, Map<String, String> groupOf, int twoM) {
        if (twoM == 0) {
            return 0;
        }

        Map<String, Long> degreeOfGroup = new HashMap<>();
        long insideTwice = 0;

        for (Map.Entry<String, Set<String>> e : nb.entrySet()) {
            String g = groupOf.get(e.getKey());
            degreeOfGroup.merge(g, (long) e.getValue().size(), Long::sum);
            for (String other : e.getValue()) {
                if (g.equals(groupOf.get(other))) {
                    insideTwice++;
                }
            }
        }

        // Q = sum over groups of (e_gg - a_g^2), with e_gg the share of edge ends inside the
        // group over 2m, and a_g the group's share of all edge ends.
        double q = (double) insideTwice / twoM;

        for (long d : degreeOfGroup.values()) {
            double a = (double) d / twoM;
            q -= a * a;
        }

        return q;
    }

    /** For each file, the dependencies on it from other groups and from it to other groups. */
    private static Map<String, int[]> crossingCounts(SystemModel model, Map<String,
            String> groupOf) {
        Map<String, int[]> crossing = new TreeMap<>();

        for (String f : groupOf.keySet()) {
            crossing.put(f, new int[2]);
        }

        for (Dep d : model.deps()) {
            if (!groupOf.get(d.from()).equals(groupOf.get(d.to()))) {
                crossing.get(d.to())[0]++;
                crossing.get(d.from())[1]++;
            }
        }

        return crossing;
    }

    private static List<Profile> profiles(SystemModel model, Map<String, String> groupOf) {
        Map<String, int[]> crossing = crossingCounts(model, groupOf);
        Map<String, int[]> counts = new TreeMap<>();

        for (Map.Entry<String, int[]> e : crossing.entrySet()) {
            int[] c = counts.computeIfAbsent(groupOf.get(e.getKey()), k -> new int[5]);
            int in = e.getValue()[0];
            int out = e.getValue()[1];
            c[0]++;
            c[column(in, out)]++;
        }

        List<Profile> profiles = new ArrayList<>();
        counts.forEach((g, c) -> profiles.add(new Profile(g, c[0], c[1], c[2], c[3], c[4])));
        return profiles;
    }

    /** The place of a file in the counts of its group: hidden, inbound, outbound or transit. */
    private static int column(int in, int out) {
        if (in == 0) {
            return out == 0 ? 1 : 3;
        }

        return out == 0 ? 2 : 4;
    }

    /** The shifts as moves and the transit files as splits. */
    public List<Move> moves() {
        List<Move> moves = new ArrayList<>();

        for (Shift s : shifts) {
            moves.add(new Move(Move.Kind.MOVE, s.file(), s.to(), "fit",
                    String.format(Locale.ROOT, "Q %.3f -> %.3f; %d neighbours there, %d here",
                            q, s.qAfter(), s.there(), s.here())));
        }

        for (Transit t : transits) {
            moves.add(new Move(Move.Kind.SPLIT, t.file(), "", "fit",
                    "transit: used from outside " + t.group() + " by " + t.in()
                            + " dependencies, uses outside by " + t.out()));
        }

        return moves;
    }
}
