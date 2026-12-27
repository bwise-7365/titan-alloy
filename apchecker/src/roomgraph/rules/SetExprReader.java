package roomgraph.rules;

import static roomgraph.rules.RoomSets.adjacent;
import static roomgraph.rules.RoomSets.difference;

import java.util.ArrayList;
import java.util.List;
import java.util.OptionalDouble;
import java.util.Set;

import roomgraph.ExteriorKind;
import roomgraph.PrivacyLevel;
import roomgraph.Room;
import roomgraph.RoomKind;

/**
 * Reads set expressions. The switch is the closed catalog: a rule file can name
 * what is listed here and nothing else.
 */
final class SetExprReader {

    private SetExprReader() {
        // Utility class.
    }

    static SetExpr read(Node node) throws RuleFormatException {
        return switch (node.name()) {
            case "all" -> everyRoomWhere(node, room -> true);
            case "exterior" -> everyRoomWhere(node, room -> room.kind() == RoomKind.EXTERIOR);
            case "interior" -> everyRoomWhere(node, room -> room.kind() != RoomKind.EXTERIOR);
            case "emptySet" -> everyRoomWhere(node, room -> false);
            case "kind" -> kind(node);
            case "privacy" -> privacy(node);
            case "privacyAtLeast" -> privacyAtLeast(node);
            case "outdoor" -> outdoor(node);
            case "var" -> SetExpr.variable(variable(node));
            case "attrAtLeast" -> attribute(node, (value, bound) -> value >= bound);
            case "attrAtMost" -> attribute(node, (value, bound) -> value <= bound);
            case "union" -> of(node.withAttributes().atLeast(2), (at, s) -> RoomSets.union(s));
            case "intersect" -> of(node.withAttributes().atLeast(2), (at, s) -> RoomSets.intersection(s));
            case "minus" -> of(node.withAttributes().exactly(2), (at, s) -> difference(s.get(0), s.get(1)));
            case "complement" -> of(node.withAttributes().exactly(1),
                    (at, s) -> difference(Set.copyOf(at.plan().roomIds()), s.get(0)));
            case "neighbors" -> of(node.withAttributes().exactly(1),
                    (at, s) -> difference(adjacent(at.plan(), s.get(0)), s.get(0)));
            case "closedNeighborhood" -> of(node.withAttributes().exactly(1),
                    (at, s) -> RoomSets.union(List.of(adjacent(at.plan(), s.get(0)), s.get(0))));
            case "cutVertices" -> of(node.withAttributes().arguments("exclude"),
                    (at, s) -> at.derived().cutVertices(s.get(0)));
            case "reachable" -> of(node.withAttributes().arguments("from", "avoid"),
                    (at, s) -> at.derived().reachable(s.get(0), s.get(1)));
            case "monotoneReachable" -> of(node.withAttributes().arguments("from"),
                    (at, s) -> at.derived().monotoneReachable(s.get(0)));
            case "centroid" -> of(node.withAttributes().arguments("among", "over", "avoid"),
                    (at, s) -> at.derived().centroid(s.get(0), s.get(1), s.get(2)));
            default -> throw node.fault("is not a set expression");
        };
    }

    static List<SetExpr> readAll(List<Node> nodes) throws RuleFormatException {
        List<SetExpr> expressions = new ArrayList<>();
        for (Node node : nodes) {
            expressions.add(read(node));
        }
        return List.copyOf(expressions);
    }

    /** The name a var element refers to. */
    static String variable(Node node) throws RuleFormatException {
        node.withAttributes("name").exactly(0);
        return node.identifier("name");
    }

    static RoomAttribute roomAttribute(Node node) throws RuleFormatException {
        String name = node.token("name");
        return RoomAttribute.named(name)
                .orElseThrow(() -> node.fault("names the unknown room attribute '" + name + "'"));
    }

    private static SetExpr of(List<Node> operands, SetExpr.Operation operation) throws RuleFormatException {
        return SetExpr.of(readAll(operands), operation);
    }

    private static SetExpr everyRoomWhere(Node node, java.util.function.Predicate<Room> test)
            throws RuleFormatException {
        node.withAttributes().exactly(0);
        return SetExpr.roomsWhere(test);
    }

    private static SetExpr kind(Node node) throws RuleFormatException {
        node.withAttributes("value").exactly(0);
        RoomKind kind = node.constant("value", RoomKind.class);
        return SetExpr.roomsWhere(room -> room.kind() == kind);
    }

    private static SetExpr privacy(Node node) throws RuleFormatException {
        node.withAttributes("level").exactly(0);
        PrivacyLevel level = node.constant("level", PrivacyLevel.class);
        return SetExpr.roomsWhere(room -> room.privacy() == level);
    }

    private static SetExpr privacyAtLeast(Node node) throws RuleFormatException {
        node.withAttributes("level").exactly(0);
        PrivacyLevel level = node.constant("level", PrivacyLevel.class);
        return SetExpr.roomsWhere(room -> room.privacy().atLeastAsPrivateAs(level));
    }

    private static SetExpr outdoor(Node node) throws RuleFormatException {
        node.withAttributes("kind").exactly(0);
        ExteriorKind kind = node.constant("kind", ExteriorKind.class);
        return SetExpr.roomsWhere(room -> room.outdoor().filter(kind::equals).isPresent());
    }

    /** A test of an attribute's value against the bound the rule states. */
    private interface BoundTest {
        boolean passes(double value, double bound);
    }

    /** A room without the attribute is not a member: this asks about membership and defaults nothing. */
    private static SetExpr attribute(Node node, BoundTest test) throws RuleFormatException {
        node.withAttributes("name", "value").exactly(0);
        RoomAttribute attribute = roomAttribute(node);
        double bound = node.decimal("value");
        return SetExpr.roomsWhere(room -> {
            OptionalDouble value = attribute.of(room);
            return value.isPresent() && test.passes(value.getAsDouble(), bound);
        });
    }
}
