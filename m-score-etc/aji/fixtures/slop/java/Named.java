// Copyright 2026 Example Ltd. All rights reserved.
// Licensed under the Example Licence.

package demo;

/**
 * Holds a name.
 *
 * @since 1.0
 */
class Named {

    // The name, never null
    // because callers print it.
    private String name; // set once

    /* plain block */ int n;

    //// a divider, not documentation
    /// documentation in line form
    /// second line
    void set(String name) {
        this.name = name; /* inline */ n++;
        // Step 1: nothing
    }
}
