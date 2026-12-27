package roomgraph.rules;

import java.util.Set;
import java.util.TreeSet;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * The three conditions rules.xsd cannot state: section 7 of SEMANTICS.md.
 *
 *   1. every var lies within a forAll that binds it;
 *   2. no forAll shadows a name already in scope;
 *   3. every {placeholder} in a message is one that the assertion can supply.
 */
final class RuleValidator {

    static final Pattern PLACEHOLDER = Pattern.compile("\\{([^{}]*)\\}");

    private RuleValidator() {
        // Utility class.
    }

    static void validate(Rule rule) throws RuleFormatException {
        if (rule.given().isPresent()) {
            checkScope(rule.given().get().names());
        }
        checkScope(rule.assertion().names());
        checkMessage(rule);
    }

    private static void checkScope(Names names) throws RuleFormatException {
        rejectAny(names.free(), "it uses a variable outside any forAll that binds it: ");
        rejectAny(names.shadowed(), "a forAll binds a name that is already in scope: ");
    }

    /** The presupposition supplies nothing, because its failures are discarded. */
    private static void checkMessage(Rule rule) throws RuleFormatException {
        Set<String> used = PLACEHOLDER.matcher(rule.message()).results()
                .map((MatchResult match) -> match.group(1))
                .collect(Collectors.toSet());
        rejectAny(RoomSets.difference(used, rule.assertion().names().supplied()),
                "its message uses a placeholder that its assertion cannot supply: ");
    }

    private static void rejectAny(Set<String> names, String problem) throws RuleFormatException {
        if (!names.isEmpty()) {
            throw new RuleFormatException(problem + new TreeSet<>(names));
        }
    }
}
