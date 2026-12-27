package roomgraph.rules;

import java.util.List;

import roomgraph.Graphs;

/** Reads scalar expressions. */
final class ScalarExprReader {

    private ScalarExprReader() {
        // Utility class.
    }

    static ScalarExpr read(Node node) throws RuleFormatException {
        return switch (node.name()) {
            case "count" -> ScalarExpr.of(SetExprReader.readAll(node.withAttributes().exactly(1)),
                    (at, s) -> s.get(0).size());
            case "dist" -> ScalarExpr.of(
                    SetExprReader.readAll(node.withAttributes().arguments("from", "to", "avoid")),
                    (at, s) -> Graphs.distance(at.plan(), s.get(0), s.get(1), s.get(2)));
            case "attrOf" -> attributeOf(node);
            case "literal" -> literal(node);
            case "infinity" -> infinity(node);
            default -> throw node.fault("is not a scalar expression");
        };
    }

    /** The operand must be a var, so an attribute always belongs to one bound room. */
    private static ScalarExpr attributeOf(Node node) throws RuleFormatException {
        List<Node> operands = node.withAttributes("name").exactly(1);
        if (!operands.get(0).name().equals("var")) {
            throw node.fault("takes a <var>, found <" + operands.get(0).name() + ">");
        }
        return ScalarExpr.attribute(SetExprReader.roomAttribute(node), SetExprReader.variable(operands.get(0)));
    }

    private static ScalarExpr literal(Node node) throws RuleFormatException {
        node.withAttributes("value").exactly(0);
        return ScalarExpr.constant(node.decimal("value"));
    }

    private static ScalarExpr infinity(Node node) throws RuleFormatException {
        node.withAttributes().exactly(0);
        return ScalarExpr.constant(Double.POSITIVE_INFINITY);
    }
}
