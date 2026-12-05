package fixtures.slop;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.List;
import java.util.Map;

/**
 * Fixture for rules 21, 22 and 24: functions that were not written, a method and imports
 * that nothing names, and output to the console. {@link Map} is named here alone.
 */
class UnfinishedNotes {

    private final List<String> names = new ArrayList<>();

    void load(String path) {
        throw new UnsupportedOperationException("not implemented yet");
    }

    /** Writes the list to the disk of the user. */
    void save() {
    }

    void clear() {
    }

    private int spare(int a) {
        return a + names.size();
    }

    private int used(int a) {
        return a * 2;
    }

    int twice(int a) {
        System.out.println("twice " + a);
        System.out.println("done");
        clear();
        return used(a);
    }

    void tell(int a) {
        names.add("a");
        System.err.println("told " + String.valueOf(a));
    }

    void printAll() {
        System.out.println(names);
    }
}
