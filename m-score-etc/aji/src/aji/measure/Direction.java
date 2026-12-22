package aji.measure;

import aji.model.Dep;
import aji.model.SystemModel;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Whether dependencies point toward stability: the package metrics of R. C. Martin ("OO Design
 * Quality Metrics: An Analysis of Dependencies", 1994; <i>Agile Software Development</i>, 2002,
 * chapter 20), computed on groups of files.
 *
 * <p>For a group g, Ca is the number of files outside g that depend on a file of g, Ce the
 * number of files of g that depend on a file outside g, and the instability
 * I = Ce / (Ca + Ce). The Stable Dependencies Principle asks that a group depend only on groups
 * at least as stable as itself, that is, with an instability no larger than its own. The grade
 * is the share of dependencies between groups that obey it. Abstractness, and with it the
 * distance from the main sequence, needs a parser and is not computed.
 *
 * <p>A hub is a file with many users and many dependencies at once; the idea is Arcan's
 * hub-like dependency (Fontana and others, 2016), the rule here is aji's own: fan-in and
 * fan-out both at or above the 90th percentile of the files and both at least
 * {@value #HUB_MIN}.
 *
 * @param groups     every group, in name order
 * @param between    the dependencies between different groups
 * @param obeying    those among them from a group to one at least as stable
 * @param violations the group pairs that break the principle, worst first
 * @param hubs       the hub files, largest fan-in times fan-out first
 */
public record Direction(List<Group> groups, int between, int obeying, List<Violation> violations,
                        List<Hub> hubs) {

    public static final int HUB_MIN = 3;
    public static final int EXAMPLES = 3;

    public Direction {
        groups = List.copyOf(groups);
        violations = List.copyOf(violations);
        hubs = List.copyOf(hubs);
    }

    /**
     * One group's figures.
     *
     * @param breaking the dependencies out of the group that break the principle
     */
    public record Group(String name, int files, int ca, int ce, int breaking) {
        /** Ce / (Ca + Ce), or NaN for a group with no dependency in or out. */
        public double instability() {
            return ca + ce == 0 ? Double.NaN : (double) ce / (ca + ce);
        }
    }

    /** Dependencies from a group to a less stable one. */
    public record Violation(String from, String to, int deps, double fromI, double toI,
                            List<Dep> examples) {
        /** The dependencies times the difference in instability. */
        public double weight() {
            return deps * (toI - fromI);
        }
    }

    public record Hub(String file, int fanIn, int fanOut) {
    }

    /** The share of dependencies between groups that obey the principle, or NaN with none. */
    public double grade() {
        return between == 0 ? Double.NaN : (double) obeying / between;
    }

    public static Direction of(SystemModel m, Map<String, String> groupOf) {
        return of(m, groupOf, true);
    }

    public static Direction grade(SystemModel m, Map<String, String> groupOf) {
        return of(m, groupOf, false);
    }

    private static Direction of(SystemModel model, Map<String, String> groupOf, boolean full) {
        Map<String, Integer> files = new TreeMap<>();

        for (String g : groupOf.values()) {
            files.merge(g, 1, Integer::sum);
        }

        Map<String, Set<String>> usersOutside = new HashMap<>();
        Map<String, Set<String>> usingOutside = new HashMap<>();
        Map<String, Integer> fanIn = new HashMap<>();
        Map<String, Integer> fanOut = new HashMap<>();
        List<Dep> crossing = new ArrayList<>();

        for (Dep d : model.deps()) {
            fanOut.merge(d.from(), 1, Integer::sum);
            fanIn.merge(d.to(), 1, Integer::sum);
            String gf = groupOf.get(d.from());
            String gt = groupOf.get(d.to());
            if (!gf.equals(gt)) {
                crossing.add(d);
                // Martin counts files and not dependencies: a file that uses three files of a group
                // is one user of it.
                usersOutside.computeIfAbsent(gt, k -> new HashSet<>()).add(d.from());
                usingOutside.computeIfAbsent(gf, k -> new HashSet<>()).add(d.from());
            }
        }

        Map<String, Double> instability = new HashMap<>();
        Map<String, int[]> caCe = new HashMap<>();

        for (String g : files.keySet()) {
            int ca = usersOutside.getOrDefault(g, Set.of()).size();
            int ce = usingOutside.getOrDefault(g, Set.of()).size();
            caCe.put(g, new int[] {ca, ce});
            instability.put(g, ca + ce == 0 ? Double.NaN : (double) ce / (ca + ce));
        }

        int obeying = 0;
        Map<String, Integer> breaking = new HashMap<>();
        Map<String, List<Dep>> byPair = new TreeMap<>();

        for (Dep d : crossing) {
            String gf = groupOf.get(d.from());
            String gt = groupOf.get(d.to());
            double from = instability.get(gf);
            double to = instability.get(gt);
            // Both ends have a crossing dependency, so neither instability is NaN.
            if (from >= to) {
                obeying++;
            } else {
                breaking.merge(gf, 1, Integer::sum);
                byPair.computeIfAbsent(gf + " -> " + gt, k -> new ArrayList<>()).add(d);
            }
        }

        List<Group> groups = new ArrayList<>();

        for (Map.Entry<String, Integer> e : files.entrySet()) {
            int[] c = caCe.get(e.getKey());
            groups.add(new Group(e.getKey(), e.getValue(), c[0], c[1],
                    breaking.getOrDefault(e.getKey(), 0)));
        }

        if (!full) {
            return new Direction(groups, crossing.size(), obeying, List.of(), List.of());
        }

        List<Violation> violations = new ArrayList<>();

        for (List<Dep> deps : byPair.values()) {
            deps.sort(Dep.ORDER);
            String gf = groupOf.get(deps.get(0).from());
            String gt = groupOf.get(deps.get(0).to());
            violations.add(new Violation(gf, gt, deps.size(), instability.get(gf),
                    instability.get(gt), deps.subList(0, Math.min(EXAMPLES, deps.size()))));
        }

        violations.sort(Comparator.comparingDouble((Violation v) -> -v.weight())
                .thenComparing(v -> v.from() + v.to()));
        return new Direction(groups, crossing.size(), obeying, violations,
                hubs(model, fanIn, fanOut));
    }

    private static List<Hub> hubs(SystemModel model, Map<String, Integer> fanIn,
                                  Map<String, Integer> fanOut) {
        int n = model.files().size();
        int[] ins = new int[n];
        int[] outs = new int[n];

        for (int k = 0; k < n; k++) {
            String f = model.files().get(k).id();
            ins[k] = fanIn.getOrDefault(f, 0);
            outs[k] = fanOut.getOrDefault(f, 0);
        }

        int inLimit = Math.max(HUB_MIN, percentile90(ins));
        int outLimit = Math.max(HUB_MIN, percentile90(outs));
        List<Hub> hubs = new ArrayList<>();

        for (int k = 0; k < n; k++) {
            if (ins[k] >= inLimit && outs[k] >= outLimit) {
                hubs.add(new Hub(model.files().get(k).id(), ins[k], outs[k]));
            }
        }

        hubs.sort((x, y) -> {
            long px = (long) x.fanIn() * x.fanOut();
            long py = (long) y.fanIn() * y.fanOut();
            return px != py ? Long.compare(py, px) : x.file().compareTo(y.file());
        });
        return hubs;
    }

    /** The value that nine tenths of the values are at or below (nearest rank). */
    public static int percentile90(int[] values) {
        if (values.length == 0) {
            return 0;
        }

        int[] sorted = values.clone();
        Arrays.sort(sorted);
        int rank = (int) Math.ceil(0.9 * sorted.length);
        return sorted[Math.max(0, Math.min(sorted.length - 1, rank - 1))];
    }

    /** The example dependencies of each violation as cuts, and the hubs as splits. */
    public List<Move> moves() {
        List<Move> moves = new ArrayList<>();

        for (Violation v : violations) {
            for (Dep d : v.examples()) {
                moves.add(new Move(Move.Kind.CUT, d.from(), d.to(), "direction",
                        String.format(Locale.ROOT, "%s (I %.2f) -> %s (I %.2f)",
                                v.from(), v.fromI(), v.to(), v.toI())));
            }
        }

        for (Hub h : hubs) {
            moves.add(new Move(Move.Kind.SPLIT, h.file(), "", "direction",
                    "fan-in " + h.fanIn() + ", fan-out " + h.fanOut()));
        }

        return moves;
    }
}
