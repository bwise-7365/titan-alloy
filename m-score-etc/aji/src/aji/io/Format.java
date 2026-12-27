package aji.io;

import java.util.List;
import java.util.Locale;

/** The numbers, names and lists that the sections of the report write in the same way. */
final class Format {

    private Format() {
    }

    /** A share as a percentage with six decimals; "n/a" where there is none. */
    static String percent(double v) {
        return Double.isNaN(v) ? "n/a" : String.format(Locale.ROOT, "%.6f %%", 100 * v);
    }

    /** A share in percentage points with three decimals and no sign of percent. */
    static String points(double v) {
        return String.format(Locale.ROOT, "%.3f", 100 * v);
    }

    /** A name cut to a width; a tilde at the end shows that it was cut. */
    static String clip(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max - 1) + "~";
    }

    /** The first items of a list, at most {@code k}. */
    static <T> List<T> first(List<T> list, int k) {
        return list.subList(0, Math.min(k, list.size()));
    }
}
