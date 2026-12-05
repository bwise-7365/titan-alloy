// Copyright (c) 2026 Example.
// ======================================
package demo.slop;

class DecorationNotesClean {

    // The table of costs:
    //   port     cost
    //   -------- ------
    //   north    4
    int cost() {
        // --> see the note above
        return 4; // a - b - c
    }

    // ---- kept because the linter reads these marks ----
    int kept() {
        return 1;
    }

    // -----
    int five() {
        return 5;
    }
}
