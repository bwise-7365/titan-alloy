package roomgraph.rules;

import java.io.IOException;
import java.nio.file.Path;

import org.xml.sax.SAXException;

import roomgraph.XmlValidation;

/**
 * Validates a rule file against rules.xsd before it is parsed.
 *
 * Validation is a separate step on purpose. RuleReader checks the same things
 * itself, so the program is correct whether or not a schema is at hand; the
 * schema gives the author of a rule a fast, precise error message.
 */
public final class RuleSchema {

    private RuleSchema() {
        // Utility class.
    }

    /** Throws RuleFormatException with the schema's own message on any fault. */
    public static void validate(Path ruleFile, Path schemaFile) throws RuleFormatException {
        try {
            XmlValidation.validate(ruleFile, schemaFile);
        } catch (SAXException failure) {
            throw new RuleFormatException(ruleFile + " does not satisfy " + schemaFile + ": "
                    + failure.getMessage(), failure);
        } catch (IOException failure) {
            throw new RuleFormatException("Could not read " + ruleFile + ": " + failure.getMessage(), failure);
        }
    }
}
