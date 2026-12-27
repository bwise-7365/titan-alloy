package roomgraph.rules;

import java.util.HashMap;
import java.util.Map;

import roomgraph.PlanGraph;

/**
 * What an expression is evaluated against: a plan, the derived sets of that plan,
 * and the room each bound variable stands for. Binding a variable gives a new
 * evaluation and leaves this one as it was.
 */
record Evaluation(PlanGraph plan, DerivedSets derived, Map<String, String> bindings) {

    static Evaluation of(PlanGraph plan) {
        return new Evaluation(plan, new DerivedSets(plan), Map.of());
    }

    Evaluation bind(String variable, String room) {
        Map<String, String> extended = new HashMap<>(this.bindings);
        extended.put(variable, room);
        return new Evaluation(this.plan, this.derived, Map.copyOf(extended));
    }

    /** RuleValidator rejects a rule with an unbound variable, so failing here is a defect in this package. */
    String roomBoundTo(String variable) {
        String room = this.bindings.get(variable);
        if (room == null) {
            throw new IllegalStateException("The variable '" + variable + "' is not bound.");
        }
        return room;
    }
}
