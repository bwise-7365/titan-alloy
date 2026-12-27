package roomgraph.rules;

import roomgraph.Connection;
import roomgraph.ConnectionKind;

/** Which connections a noEdge predicate forbids. */
enum Via {
    ANY,
    DOOR,
    OPENING;

    boolean admits(Connection connection) {
        return switch (this) {
            case ANY -> true;
            case DOOR -> connection.kind() == ConnectionKind.DOOR;
            case OPENING -> connection.kind() == ConnectionKind.OPENING;
        };
    }
}
