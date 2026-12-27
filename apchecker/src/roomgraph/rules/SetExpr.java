package roomgraph.rules;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Function;

import roomgraph.Room;

/**
 * An expression whose value is a set of rooms: section 3 of SEMANTICS.md.
 *
 * There are three forms. A base set tests each room by itself; a variable is the
 * singleton of the room it is bound to; and everything else applies an operation
 * to the values of its operands.
 */
final class SetExpr {

    /** A pure function of the evaluation and the operands' values, in the order written. */
    interface Operation {
        Set<String> apply(Evaluation evaluation, List<Set<String>> operands);
    }

    private final Set<String> freeVariables;
    private final Function<Evaluation, Set<String>> value;

    private SetExpr(Set<String> freeVariables, Function<Evaluation, Set<String>> value) {
        this.freeVariables = Set.copyOf(freeVariables);
        this.value = value;
    }

    static SetExpr roomsWhere(java.util.function.Predicate<Room> test) {
        return new SetExpr(Set.of(), evaluation -> {
            Set<String> found = new LinkedHashSet<>();
            for (Room room : evaluation.plan().rooms()) {
                if (test.test(room)) {
                    found.add(room.id());
                }
            }
            return found;
        });
    }

    static SetExpr variable(String name) {
        return new SetExpr(Set.of(name), evaluation -> Set.of(evaluation.roomBoundTo(name)));
    }

    static SetExpr of(List<SetExpr> operands, Operation operation) {
        return new SetExpr(freeVariablesOf(operands),
                evaluation -> operation.apply(evaluation, valuesOf(operands, evaluation)));
    }

    Set<String> value(Evaluation evaluation) {
        return this.value.apply(evaluation);
    }

    Set<String> freeVariables() {
        return this.freeVariables;
    }

    static Set<String> freeVariablesOf(List<SetExpr> operands) {
        return RoomSets.union(operands.stream().map(SetExpr::freeVariables).toList());
    }

    static List<Set<String>> valuesOf(List<SetExpr> operands, Evaluation evaluation) {
        return operands.stream().map(operand -> operand.value(evaluation)).toList();
    }
}
