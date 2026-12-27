package roomgraph.rules;

import java.util.List;
import java.util.Set;
import java.util.function.ToDoubleBiFunction;
import java.util.function.ToDoubleFunction;

import roomgraph.Room;

/** An expression whose value is a number, possibly infinite: section 4 of SEMANTICS.md. */
final class ScalarExpr {

    private final Set<String> freeVariables;
    private final ToDoubleFunction<Evaluation> value;

    private ScalarExpr(Set<String> freeVariables, ToDoubleFunction<Evaluation> value) {
        this.freeVariables = Set.copyOf(freeVariables);
        this.value = value;
    }

    static ScalarExpr constant(double number) {
        return new ScalarExpr(Set.of(), evaluation -> number);
    }

    static ScalarExpr of(List<SetExpr> operands, ToDoubleBiFunction<Evaluation, List<Set<String>>> operation) {
        return new ScalarExpr(SetExpr.freeVariablesOf(operands),
                evaluation -> operation.applyAsDouble(evaluation, SetExpr.valuesOf(operands, evaluation)));
    }

    /** The attribute of the room a variable is bound to. A room without it is an error, never a zero. */
    static ScalarExpr attribute(RoomAttribute attribute, String variable) {
        return new ScalarExpr(Set.of(variable), evaluation -> {
            Room room = evaluation.plan().room(evaluation.roomBoundTo(variable));
            return attribute.of(room).orElseThrow(() -> new IllegalStateException(
                    "A rule reads " + attribute.xmlName() + " from room '" + room.id()
                            + "', which does not declare it."));
        });
    }

    double value(Evaluation evaluation) {
        return this.value.applyAsDouble(evaluation);
    }

    Set<String> freeVariables() {
        return this.freeVariables;
    }
}
