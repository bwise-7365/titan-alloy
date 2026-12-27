package roomgraph.rules;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import org.w3c.dom.Attr;
import org.w3c.dom.Element;
import org.w3c.dom.NamedNodeMap;
import org.w3c.dom.NodeList;
import org.w3c.dom.Text;

/**
 * One element of a rule file, as immutable data, with the checks every reader
 * needs. Namespace declarations and xsi: attributes are left out; they address
 * the schema validator, not the reader.
 */
record Node(String name, Map<String, String> attributes, List<Node> children) {

    private static final Pattern IDENTIFIER = Pattern.compile("[A-Za-z_][A-Za-z0-9_]*");
    private static final Pattern DECIMAL = Pattern.compile("[+-]?([0-9]+(\\.[0-9]*)?|\\.[0-9]+)");

    static Node of(Element element) throws RuleFormatException {
        return new Node(element.getTagName(), attributesOf(element), childrenOf(element));
    }

    private static Map<String, String> attributesOf(Element element) {
        Map<String, String> found = new LinkedHashMap<>();
        NamedNodeMap all = element.getAttributes();
        for (int i = 0; i < all.getLength(); i++) {
            Attr attribute = (Attr) all.item(i);
            String name = attribute.getName();
            if (!name.equals("xmlns") && !name.startsWith("xmlns:") && !name.startsWith("xsi:")) {
                found.put(name, attribute.getValue());
            }
        }
        return Map.copyOf(found);
    }

    private static List<Node> childrenOf(Element element) throws RuleFormatException {
        List<Node> found = new ArrayList<>();
        NodeList all = element.getChildNodes();
        for (int i = 0; i < all.getLength(); i++) {
            if (all.item(i) instanceof Element child) {
                found.add(of(child));
            } else if (all.item(i) instanceof Text text && !text.getData().isBlank()) {
                throw new RuleFormatException("<" + element.getTagName() + "> contains stray text: '"
                        + text.getData().strip() + "'.");
            }
        }
        return List.copyOf(found);
    }

    /** This node, once it is known to carry exactly these attributes. Every attribute is required. */
    Node withAttributes(String... names) throws RuleFormatException {
        Set<String> expected = Set.of(names);
        for (String name : names) {
            if (!this.attributes.containsKey(name)) {
                throw fault("is missing the required attribute '" + name + "'");
            }
        }
        for (String name : this.attributes.keySet()) {
            if (!expected.contains(name)) {
                throw fault("does not take the attribute '" + name + "'");
            }
        }
        return this;
    }

    /** The children, once it is known that there are exactly this many. */
    List<Node> exactly(int count) throws RuleFormatException {
        if (this.children.size() != count) {
            throw fault("takes exactly " + count + " child element(s), found " + this.children.size());
        }
        return this.children;
    }

    List<Node> atLeast(int count) throws RuleFormatException {
        if (this.children.size() < count) {
            throw fault("takes at least " + count + " child elements, found " + this.children.size());
        }
        return this.children;
    }

    /** The one operand inside each of the named wrappers, such as from and avoid, in this order. */
    List<Node> arguments(String... wrappers) throws RuleFormatException {
        List<String> found = this.children.stream().map(Node::name).toList();
        if (!found.equals(Arrays.asList(wrappers))) {
            throw fault("takes the elements " + Arrays.toString(wrappers) + " in that order, found " + found);
        }
        List<Node> operands = new ArrayList<>();
        for (Node wrapper : this.children) {
            operands.add(wrapper.withAttributes().exactly(1).get(0));
        }
        return List.copyOf(operands);
    }

    /** The value of an attribute, without the surrounding space that the schema also ignores. */
    String token(String attribute) throws RuleFormatException {
        String value = this.attributes.getOrDefault(attribute, "").strip();
        if (value.isEmpty()) {
            throw fault("has a blank or missing '" + attribute + "' attribute");
        }
        return value;
    }

    String identifier(String attribute) throws RuleFormatException {
        String value = token(attribute);
        if (!IDENTIFIER.matcher(value).matches()) {
            throw fault("has " + attribute + "='" + value + "', which is not a variable name");
        }
        return value;
    }

    double decimal(String attribute) throws RuleFormatException {
        String value = token(attribute);
        if (!DECIMAL.matcher(value).matches()) {
            throw fault("has " + attribute + "='" + value + "', which is not a decimal number");
        }
        return Double.parseDouble(value);
    }

    <E extends Enum<E>> E constant(String attribute, Class<E> type) throws RuleFormatException {
        String value = token(attribute);
        for (E constant : type.getEnumConstants()) {
            if (constant.name().equals(value)) {
                return constant;
            }
        }
        throw fault("has " + attribute + "='" + value + "'; use one of "
                + Arrays.toString(type.getEnumConstants()));
    }

    RuleFormatException fault(String problem) {
        return new RuleFormatException("<" + this.name + "> " + problem + ".");
    }
}
