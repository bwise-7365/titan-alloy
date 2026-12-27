package roomgraph.rules;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.Function;

/**
 * A statement about a plan: section 5 of SEMANTICS.md.
 *
 * It is two-valued. No failures means that it is satisfied, and any failure means
 * that it is broken. Whether a rule applies at all is settled by the rule's
 * presupposition, not here.
 */
public final class Predicate {

    /** A pure function of the evaluation and the operands' values, in the order written. */
    interface SetTest {
        List<Failure> failures(Evaluation evaluation, List<Set<String>> operands);
    }

    private final Names names;
    private final Function<Evaluation, List<Failure>> failures;

    private Predicate(Names names, Function<Evaluation, List<Failure>> failures) {
        this.names = names;
        this.failures = failures;
    }

    /** Empty when the predicate is satisfied; otherwise every reason that it is not. */
    List<Failure> failures(Evaluation evaluation) {
        return this.failures.apply(evaluation);
    }

    boolean holds(Evaluation evaluation) {
        return failures(evaluation).isEmpty();
    }

    Names names() {
        return this.names;
    }

    /** A test of sets, whose failures fill in the given placeholders. */
    static Predicate ofSets(List<SetExpr> operands, Set<String> placeholders, SetTest test) {
        return new Predicate(Names.ofLeaf(SetExpr.freeVariablesOf(operands), placeholders),
                evaluation -> test.failures(evaluation, SetExpr.valuesOf(operands, evaluation)));
    }

    static Predicate compare(Comparison comparison, ScalarExpr left, ScalarExpr right) {
        Set<String> free = RoomSets.union(List.of(left.freeVariables(), right.freeVariables()));
        return new Predicate(Names.ofLeaf(free, Set.of()),
                evaluation -> unless(comparison.holds(left.value(evaluation), right.value(evaluation))));
    }

    /** The one binder. Rooms are visited in declaration order; an empty domain satisfies it. */
    static Predicate forAll(String variable, SetExpr domain, Predicate body) {
        return new Predicate(body.names.boundBy(variable, domain.freeVariables()), evaluation -> {
            List<Failure> found = new ArrayList<>();
            for (String room : evaluation.plan().ordered(domain.value(evaluation))) {
                for (Failure failure : body.failures(evaluation.bind(variable, room))) {
                    found.add(failure.during(variable, room));
                }
            }
            return found;
        });
    }

    /** Every part is evaluated, so that every failure is reported. */
    static Predicate and(List<Predicate> parts) {
        return new Predicate(namesOf(parts), evaluation -> {
            List<Failure> found = new ArrayList<>();
            for (Predicate part : parts) {
                found.addAll(part.failures(evaluation));
            }
            return found;
        });
    }

    /** Evaluation stops at the first satisfied part. */
    static Predicate or(List<Predicate> parts) {
        return new Predicate(namesOf(parts), evaluation -> {
            List<Failure> found = new ArrayList<>();
            for (Predicate part : parts) {
                List<Failure> reasons = part.failures(evaluation);
                if (reasons.isEmpty()) {
                    return List.of();
                }
                found.addAll(reasons);
            }
            return found;
        });
    }

    /** A satisfied operand has no witnesses, so the failure can name nothing. */
    static Predicate not(Predicate operand) {
        return new Predicate(operand.names.supplying(Set.of()),
                evaluation -> unless(!operand.holds(evaluation)));
    }

    /** The antecedent's failures are discarded: a guard that does not fire is not a fault. */
    static Predicate implies(Predicate antecedent, Predicate consequent) {
        Names both = namesOf(List.of(antecedent, consequent));
        return new Predicate(both.supplying(consequent.names.supplied()),
                evaluation -> antecedent.holds(evaluation) ? consequent.failures(evaluation) : List.of());
    }

    private static Names namesOf(List<Predicate> parts) {
        return Names.ofParts(parts.stream().map(Predicate::names).toList());
    }

    private static List<Failure> unless(boolean satisfied) {
        return satisfied ? List.of() : List.of(Failure.unattributed());
    }
}
