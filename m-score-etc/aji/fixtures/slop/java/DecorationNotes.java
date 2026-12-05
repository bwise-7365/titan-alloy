package demo.slop;

// ======================================
// Constants
// ======================================
class DecorationNotes {

    static final int LIMIT = 9;

    // ---- helpers ----
    int twice(int x) {
        return 2 * x;
    }

    //////////////////////////////////////////

    /* ************************************ */
    int thrice(int x) {
        return 3 * x;
    }

    // Phase 2: reports
    int report() {
        return LIMIT; // ------------------------
    }

    /* ------------------------------------
     * Totals
     * ------------------------------------ */
    int total() {
        return LIMIT;
    }
}
