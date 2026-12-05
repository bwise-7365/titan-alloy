package demo.slop;

import java.util.ArrayList;
import java.util.List;

class RestatingNotes {

    // Create the list of names
    private final List<String> names = new ArrayList<>();

    int count(List<String> items) {
        // Initialize the counter
        int counter = 0;
        // Loop through the items
        for (String item : items) {
            // Check if the item is empty
            if (item.isEmpty()) {
                continue;
            }
            // Increment the counter
            counter++;
        }

        // Return the result
        return counter;
    }

    void fill() {
        // Add the default name
        names.add("none");
        /* Sort the names */
        names.sort(null);
    }
}
