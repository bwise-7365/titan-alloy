package roomgraph.rules;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import roomgraph.PlanGraph;

/** Set algebra over room ids. Every method returns a new set and leaves its arguments alone. */
final class RoomSets {

    private RoomSets() {
        // Utility class.
    }

    static Set<String> union(List<Set<String>> sets) {
        Set<String> result = new LinkedHashSet<>();
        sets.forEach(result::addAll);
        return result;
    }

    static Set<String> intersection(List<Set<String>> sets) {
        Set<String> result = new LinkedHashSet<>(sets.get(0));
        sets.forEach(result::retainAll);
        return result;
    }

    static Set<String> difference(Set<String> from, Set<String> remove) {
        Set<String> result = new LinkedHashSet<>(from);
        result.removeAll(remove);
        return result;
    }

    /** Every room joined to a room of the set, which may include rooms of the set itself. */
    static Set<String> adjacent(PlanGraph plan, Set<String> rooms) {
        Set<String> result = new LinkedHashSet<>();
        for (String room : rooms) {
            result.addAll(plan.neighbors(room));
        }
        return result;
    }
}
