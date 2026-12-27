package roomgraph.rules;

import java.util.Arrays;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.function.Function;

import roomgraph.Room;

/** The numeric room attributes a rule may read. The list is closed, as in rules.xsd. */
enum RoomAttribute {
    LENGTH_FEET("lengthFeet", Room::lengthFeet);

    private final String xmlName;
    private final Function<Room, OptionalDouble> reader;

    RoomAttribute(String xmlName, Function<Room, OptionalDouble> reader) {
        this.xmlName = xmlName;
        this.reader = reader;
    }

    static Optional<RoomAttribute> named(String xmlName) {
        return Arrays.stream(values()).filter(attribute -> attribute.xmlName.equals(xmlName)).findFirst();
    }

    String xmlName() {
        return this.xmlName;
    }

    /** Empty when the room does not carry the attribute; the caller must decide what that means. */
    OptionalDouble of(Room room) {
        return this.reader.apply(room);
    }
}
