package roomgraph.rules;

import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

import roomgraph.Graphs;
import roomgraph.PlanGraph;

/**
 * The closed catalog of algorithms a rule may name, applied to one plan.
 *
 * Each answer is a function of the plan and the argument sets alone, so it is
 * computed once and remembered: a forAll that names the same derived set for
 * every binding pays for one traversal.
 */
final class DerivedSets {

    private record Key(String algorithm, List<Set<String>> arguments) {
    }

    private final PlanGraph plan;
    private final Map<Key, Set<String>> known = new HashMap<>();

    DerivedSets(PlanGraph plan) {
        this.plan = plan;
    }

    /** Every room reachable from an unavoided source, the sources included. */
    Set<String> reachable(Set<String> from, Set<String> avoid) {
        return remember("reachable", List.of(from, avoid),
                () -> Graphs.depths(this.plan, from, avoid).keySet());
    }

    /** Every room reachable from a source by a walk whose privacy rank never decreases. */
    Set<String> monotoneReachable(Set<String> from) {
        return remember("monotoneReachable", List.of(from), () -> {
            Set<String> reached = new LinkedHashSet<>();
            for (String source : from) {
                reached.addAll(Graphs.monotoneReachable(this.plan, source));
            }
            return reached;
        });
    }

    /** The articulation points of the plan with the excluded rooms deleted. */
    Set<String> cutVertices(Set<String> exclude) {
        return remember("cutVertices", List.of(exclude),
                () -> Graphs.articulationPoints(this.plan, exclude));
    }

    /** Every room of "among" with the least finite total distance to the rooms of "over". */
    Set<String> centroid(Set<String> among, Set<String> over, Set<String> avoid) {
        return remember("centroid", List.of(among, over, avoid),
                () -> Graphs.centroid(this.plan, among, over, avoid));
    }

    private Set<String> remember(String algorithm, List<Set<String>> arguments, Supplier<Set<String>> compute) {
        return this.known.computeIfAbsent(new Key(algorithm, arguments), key -> Set.copyOf(compute.get()));
    }
}
