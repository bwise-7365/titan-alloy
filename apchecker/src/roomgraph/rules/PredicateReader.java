package roomgraph.rules;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import roomgraph.Connection;
import roomgraph.Graphs;

/** Reads predicates, and holds the tests of sets that they are built from. */
final class PredicateReader {

    private static final Set<String> ROOM = Set.of("room");
    private static final Set<String> BOTH_ENDS = Set.of("a", "b");
    private static final Set<String> NOTHING = Set.of();

    private PredicateReader() {
        // Utility class.
    }

    static Predicate read(Node node) throws RuleFormatException {
        return switch (node.name()) {
            case "subset" -> sets(node, 2, ROOM,
                    (at, s) -> onePerRoom(at, RoomSets.difference(s.get(0), s.get(1))));
            case "disjoint" -> sets(node, 2, ROOM, (at, s) -> onePerRoom(at, RoomSets.intersection(s)));
            case "isEmpty" -> sets(node, 1, ROOM, (at, s) -> onePerRoom(at, s.get(0)));
            case "nonempty" -> sets(node, 1, NOTHING, (at, s) -> nonempty(s.get(0)));
            case "hasCycle" -> sets(node, 1, NOTHING, (at, s) -> hasCycle(at, s.get(0)));
            case "noEdge" -> noEdge(node);
            case "compare" -> compare(node);
            case "forAll" -> forAll(node);
            case "and" -> Predicate.and(readAll(node.withAttributes().atLeast(2)));
            case "or" -> Predicate.or(readAll(node.withAttributes().atLeast(2)));
            case "not" -> Predicate.not(read(node.withAttributes().exactly(1).get(0)));
            case "implies" -> implies(node);
            default -> throw node.fault("is not a predicate");
        };
    }

    private static List<Predicate> readAll(List<Node> nodes) throws RuleFormatException {
        List<Predicate> predicates = new ArrayList<>();
        for (Node node : nodes) {
            predicates.add(read(node));
        }
        return List.copyOf(predicates);
    }

    private static Predicate sets(Node node, int count, Set<String> placeholders, Predicate.SetTest test)
            throws RuleFormatException {
        List<SetExpr> operands = SetExprReader.readAll(node.withAttributes().exactly(count));
        return Predicate.ofSets(operands, placeholders, test);
    }

    private static Predicate noEdge(Node node) throws RuleFormatException {
        List<SetExpr> operands = SetExprReader.readAll(node.withAttributes("via").exactly(2));
        Via via = node.constant("via", Via.class);
        return Predicate.ofSets(operands, BOTH_ENDS, (at, s) -> offending(at, via, s.get(0), s.get(1)));
    }

    private static Predicate compare(Node node) throws RuleFormatException {
        List<Node> operands = node.withAttributes("op").exactly(2);
        return Predicate.compare(node.constant("op", Comparison.class),
                ScalarExprReader.read(operands.get(0)), ScalarExprReader.read(operands.get(1)));
    }

    private static Predicate forAll(Node node) throws RuleFormatException {
        List<Node> operands = node.withAttributes("var").exactly(2);
        return Predicate.forAll(node.identifier("var"),
                SetExprReader.read(operands.get(0)), read(operands.get(1)));
    }

    private static Predicate implies(Node node) throws RuleFormatException {
        List<Node> operands = node.withAttributes().exactly(2);
        return Predicate.implies(read(operands.get(0)), read(operands.get(1)));
    }

    private static List<Failure> onePerRoom(Evaluation at, Collection<String> rooms) {
        return at.plan().ordered(rooms).stream().map(Failure::ofRoom).toList();
    }

    private static List<Failure> nonempty(Set<String> rooms) {
        return rooms.isEmpty() ? List.of(Failure.unattributed()) : List.of();
    }

    private static List<Failure> hasCycle(Evaluation at, Set<String> rooms) {
        return Graphs.inducedSubgraphHasCycle(at.plan(), rooms)
                ? List.of()
                : List.of(Failure.ofRooms(at.plan().ordered(rooms)));
    }

    private static List<Failure> offending(Evaluation at, Via via, Set<String> first, Set<String> second) {
        return at.plan().connections().stream()
                .filter(via::admits)
                .flatMap(connection -> oriented(connection, first, second).stream())
                .map(Failure::ofConnection)
                .toList();
    }

    /** The connection turned so that its a end lies in the first set, when it joins the two sets. */
    private static Optional<Connection> oriented(Connection connection, Set<String> first, Set<String> second) {
        if (first.contains(connection.a()) && second.contains(connection.b())) {
            return Optional.of(connection);
        }
        if (first.contains(connection.b()) && second.contains(connection.a())) {
            return Optional.of(connection.reversed());
        }
        return Optional.empty();
    }
}
