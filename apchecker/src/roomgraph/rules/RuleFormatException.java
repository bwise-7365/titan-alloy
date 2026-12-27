package roomgraph.rules;

/** Thrown when the rule file is missing, malformed, or breaks a condition the schema cannot state. */
public class RuleFormatException extends Exception {

    private static final long serialVersionUID = 1L;

    public RuleFormatException(String message) {
        super(message);
    }

    public RuleFormatException(String message, Throwable cause) {
        super(message, cause);
    }
}
