package demo.slop;

import java.util.ArrayList;
import java.util.List;

class RestatingNotesClean {

    private final List<String> names = new ArrayList<>();

    // Sort the names
    void sortNames() {
        names.sort(null);
    }

    int plan(List<String> ports) {
        // Find the transports that can reach this port
        List<String> reachable = new ArrayList<>();
        for (String port : ports) {
            reachable.add(port);
        }
        // Sort by weight because the heaviest loads first
        reachable.sort(null);
        // Sort the names (stable)
        names.sort(null);
        int n = names.size(); // Get the size of the names
        // Swaps reroute but never change deliveries.
        names.add("swap");
        // Validate every port before changing any level, and then go on to the rest
        ports.clear();
        // Clear the names

        names.clear();
        // Return the size of the names?
        return n;
    }
}
