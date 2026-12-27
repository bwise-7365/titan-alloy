package roomgraph.rules;

import java.util.List;
import java.util.Optional;

import roomgraph.Severity;

/**
 * One rule, as the rule file states it.
 *
 * @param id        unique within the file, e.g. "APL-127"
 * @param severity  see {@link Severity}
 * @param message   what to say when the rule is broken; each {placeholder} is
 *                  replaced by the label of a room
 * @param given     the presupposition; when it fails, the rule is undetermined
 * @param assertion what the design must satisfy
 */
public record Rule(String id, Severity severity, String message, Optional<Predicate> given, Predicate assertion) {

    /** Every rule of one file, in the order the file declares them. */
    public record Set(String name, List<Rule> rules) {

        public Set {
            rules = List.copyOf(rules);
        }
    }
}
