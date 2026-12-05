package demo.style;

import java.util.*;
import java.util.function.IntSupplier;

// the notes on style
class StyleNotes {

    private int item_count;   // how many

    /** Adds one. */
    int add(int stepSize, java.util.List<String> names) {
        if (names == null) {
            return (0);
        }

        // The total so far.
        int tot = item_count;
        for (String n : names)
            tot += n.length();
        if ((tot > 9) && (stepSize > 0)) {
            tot = tot > 99 ? 99 : tot;
        } else {
            tot++;
        }
        return tot;
    }

    int clamp(int v)
    {
        while (v > 9)
        {
            v--;
        }
        if(v < 0) v = 0;
        else if (v == 5 || v == 7) v = 6;
        else
            v++;
        try {
            v = java.lang.Math.abs(v);
        } catch (RuntimeException e) {
            /* nothing to do */
        }
        return v;
    }
}
