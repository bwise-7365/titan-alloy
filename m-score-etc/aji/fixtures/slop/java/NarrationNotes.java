package demo.slop;

import java.util.ArrayList;
import java.util.List;

/** This class holds the totals of a run. */
class NarrationNotes {

    private final List<Integer> totals = new ArrayList<>();

    // Helper method to add a total.
    void add(int total) {
        totals.add(total);
    }

    /**
     * It handles the three passes over the totals.
     */
    int run() {
        // Step 1: drop the totals below zero
        totals.removeIf(t -> t < 0);
        // Step 2
        totals.sort(null);
        // Then, take the largest.
        int largest = totals.isEmpty() ? 0 : totals.get(totals.size() - 1);
        /* 3) report it */
        return Math.max(largest, 0);
    }
}
