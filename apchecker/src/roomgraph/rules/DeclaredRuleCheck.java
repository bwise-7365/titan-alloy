package roomgraph.rules;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;

import roomgraph.Check;
import roomgraph.PlanGraph;
import roomgraph.Severity;
import roomgraph.Verdict;
import roomgraph.Violation;

/** A rule from the rule file, run as a {@link Check}: section 5a of SEMANTICS.md. */
public final class DeclaredRuleCheck implements Check {

    private final Rule rule;

    private DeclaredRuleCheck(Rule rule) {
        this.rule = rule;
    }

    /** One check per rule, in the order the file declares them. */
    public static List<Check> from(Rule.Set ruleSet) {
        List<Check> checks = new ArrayList<>();
        for (Rule rule : ruleSet.rules()) {
            checks.add(new DeclaredRuleCheck(rule));
        }
        return List.copyOf(checks);
    }

    @Override
    public String id() {
        return this.rule.id();
    }

    /** The rule's message, which is the only prose the rule file gives it. */
    @Override
    public String description() {
        return this.rule.message();
    }

    @Override
    public Severity severity() {
        return this.rule.severity();
    }

    @Override
    public Verdict judge(PlanGraph plan) {
        Evaluation evaluation = Evaluation.of(plan);
        if (this.rule.given().isPresent() && !this.rule.given().get().holds(evaluation)) {
            return Verdict.undetermined(id(), severity());
        }
        List<Violation> violations = this.rule.assertion().failures(evaluation).stream()
                .map(failure -> violation(plan, failure))
                .toList();
        return violations.isEmpty()
                ? Verdict.satisfied(id(), severity())
                : Verdict.broken(id(), severity(), violations);
    }

    private Violation violation(PlanGraph plan, Failure failure) {
        return new Violation(id(), severity(), message(plan, failure), failure.rooms(), failure.connections());
    }

    /** The rule's message, with each placeholder replaced by the label of the room it stands for. */
    private String message(PlanGraph plan, Failure failure) {
        return RuleValidator.PLACEHOLDER.matcher(this.rule.message())
                .replaceAll(match -> Matcher.quoteReplacement(label(plan, failure, match.group(1))));
    }

    /**
     * A rule whose parts supply different placeholders can fail in a part that does
     * not supply the one its message uses. That is a fault in the rule, so it stops
     * the run and is not printed as a finding with a gap in it.
     */
    private String label(PlanGraph plan, Failure failure, String placeholder) {
        String room = failure.witnesses().get(placeholder);
        if (room == null) {
            throw new IllegalStateException("Rule '" + id() + "' is broken in a part that cannot supply {"
                    + placeholder + "} to its message.");
        }
        return plan.room(room).label();
    }
}
