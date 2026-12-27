package roomgraph.rules;

import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import roomgraph.Connection;

/**
 * One reason a predicate does not hold.
 *
 * @param witnesses   the room each message placeholder stands for
 * @param rooms       the rooms to blame
 * @param connections the connections to blame
 */
record Failure(Map<String, String> witnesses, List<String> rooms, List<Connection> connections) {

    Failure {
        witnesses = Map.copyOf(witnesses);
        rooms = List.copyOf(rooms);
        connections = List.copyOf(connections);
    }

    /** A failure that can blame nothing in particular. */
    static Failure unattributed() {
        return new Failure(Map.of(), List.of(), List.of());
    }

    static Failure ofRooms(List<String> rooms) {
        return new Failure(Map.of(), rooms, List.of());
    }

    static Failure ofRoom(String room) {
        return new Failure(Map.of("room", room), List.of(room), List.of());
    }

    static Failure ofConnection(Connection connection) {
        return new Failure(Map.of("a", connection.a(), "b", connection.b()),
                List.of(connection.a(), connection.b()), List.of(connection));
    }

    /** This failure, found while a variable was bound to a room. */
    Failure during(String variable, String room) {
        Map<String, String> extended = new HashMap<>(this.witnesses);
        extended.put(variable, room);
        Set<String> blamed = new LinkedHashSet<>(this.rooms);
        blamed.add(room);
        return new Failure(extended, List.copyOf(blamed), this.connections);
    }
}
