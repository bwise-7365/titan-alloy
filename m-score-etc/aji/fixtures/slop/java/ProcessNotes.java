package demo.slop;

import java.util.ArrayList;
import java.util.List;

// As per the requirements, the ledger keeps every entry.

/**
 * A ledger of amounts.
 *
 * <p>It was previously a map from name to amount.
 */
class ProcessNotes {

    private final List<Integer> amounts = new ArrayList<>();

    // Previously this used a loop. No longer needed.
    int total() {
        int sum = 0; // was renamed from count
        for (int a : amounts) {
            sum += a; // the cast went away after the review comments
        }
        // Updated the rounding to match the report.
        return sum;
    }

    void add(int amount) {
        // Step 2 of the plan: keep the entries in order.
        amounts.add(amount);
    }
}
