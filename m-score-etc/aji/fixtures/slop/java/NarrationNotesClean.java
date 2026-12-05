package demo.slop;

import java.util.List;

/** The totals of a run, largest last. */
class NarrationNotesClean {

    // This method is slow because it sorts on every call.
    int largest(List<Integer> totals) {
        // First the negative totals go, then the rest is sorted.
        totals.removeIf(t -> t < 0);
        // 2.5 is the limit of the scale
        totals.sort(null);
        // This method is called twice.
        return totals.isEmpty() ? 0 : totals.get(totals.size() - 1);
    }

    // Used by the report and by the test.
    int count(List<Integer> totals) {
        return totals.size(); // Step 1: count
    }

    int grade(int a, int b, int c) {
        // Step 1: the signs
        if (a < 0 || b < 0 || c < 0) {
            return -1;
        }
        if (a > 9 && b > 9 && c > 9) {
            return 9;
        }
        // Step 2: the order
        if (a > b && b > c || a == c) {
            return 1;
        }
        return a == b ? 2 : 3;
    }
}
