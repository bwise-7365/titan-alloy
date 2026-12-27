package roomgraph.rules;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;

import org.w3c.dom.Element;
import org.xml.sax.SAXException;

import roomgraph.Severity;

/**
 * Reads a rule file using nothing but the JDK's own DOM parser.
 *
 * Everything rules.xsd requires is checked again here, together with the three
 * conditions it cannot state, so that a rule file is rejected when it is loaded
 * and not later, when a plan happens to break the faulty rule.
 */
public final class RuleReader {

    private RuleReader() {
        // Utility class.
    }

    public static Rule.Set read(Path file) throws RuleFormatException {
        if (!Files.isReadable(file)) {
            throw new RuleFormatException("Cannot read rule file: " + file);
        }
        Node root = Node.of(parse(file));
        if (!root.name().equals("rules")) {
            throw new RuleFormatException("Root element must be <rules>, found <" + root.name() + ">.");
        }
        return new Rule.Set(root.withAttributes("name").token("name"), readRules(root.atLeast(1)));
    }

    private static Element parse(Path file) throws RuleFormatException {
        try {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            // Refuse external entities: a rule file is data, not a program.
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.setNamespaceAware(false);
            factory.setIgnoringComments(true);
            return factory.newDocumentBuilder().parse(file.toFile()).getDocumentElement();
        } catch (ParserConfigurationException | SAXException | IOException failure) {
            throw new RuleFormatException("Could not parse " + file + ": " + failure.getMessage(), failure);
        }
    }

    private static List<Rule> readRules(List<Node> nodes) throws RuleFormatException {
        List<Rule> rules = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (Node node : nodes) {
            Rule rule = readRule(node);
            if (!seen.add(rule.id())) {
                throw new RuleFormatException("Duplicate rule id: '" + rule.id() + "'.");
            }
            rules.add(rule);
        }
        return List.copyOf(rules);
    }

    private static Rule readRule(Node node) throws RuleFormatException {
        if (!node.name().equals("rule")) {
            throw node.fault("is not a rule");
        }
        String id = node.withAttributes("id", "severity", "message").token("id");
        try {
            Rule rule = new Rule(id, node.constant("severity", Severity.class), message(node),
                    readGiven(node), readAssertion(node));
            RuleValidator.validate(rule);
            return rule;
        } catch (RuleFormatException failure) {
            throw new RuleFormatException("Rule '" + id + "': " + failure.getMessage(), failure);
        }
    }

    /** The message exactly as written, once it is known not to be blank. */
    private static String message(Node node) throws RuleFormatException {
        node.token("message");
        return node.attributes().get("message");
    }

    private static boolean hasGiven(Node rule) {
        return !rule.children().isEmpty() && rule.children().get(0).name().equals("given");
    }

    private static Optional<Predicate> readGiven(Node rule) throws RuleFormatException {
        if (!hasGiven(rule)) {
            return Optional.empty();
        }
        Node given = rule.children().get(0);
        return Optional.of(PredicateReader.read(given.withAttributes().exactly(1).get(0)));
    }

    private static Predicate readAssertion(Node rule) throws RuleFormatException {
        List<Node> children = hasGiven(rule) ? rule.exactly(2) : rule.exactly(1);
        return PredicateReader.read(children.get(children.size() - 1));
    }
}
