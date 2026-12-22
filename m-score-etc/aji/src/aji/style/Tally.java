package aji.style;

import java.util.Locale;

/**
 * The two counts of every {@link Feature} over one set of lines. Tallies add, so the profile
 * of several files, or of several repositories, is the sum of theirs.
 */
public final class Tally {

    private final double[] hits = new double[Feature.values().length];
    private final double[] base = new double[Feature.values().length];

    public void add(Feature f, double hitCount, double baseCount) {
        hits[f.ordinal()] += hitCount;
        base[f.ordinal()] += baseCount;
    }

    public void add(Tally other) {
        for (int k = 0; k < hits.length; k++) {
            hits[k] += other.hits[k];
            base[k] += other.base[k];
        }
    }

    public double hits(Feature f) {
        return hits[f.ordinal()];
    }

    public double base(Feature f) {
        return base[f.ordinal()];
    }

    /**
     * The feature as a number: a share from 0 to 1, a rate in {@link Feature#scale} lines, or
     * a mean; NaN when nothing was counted.
     */
    public double value(Feature f) {
        double b = base(f);
        return b == 0 ? Double.NaN : f.scale() * hits(f) / b;
    }

    /** The feature as text: a share in percent, a rate or a mean with two decimals. */
    public String text(Feature feature) {
        double v = value(feature);

        if (Double.isNaN(v)) {
            return "n/a";
        }

        if (feature.kind() == Feature.Kind.SHARE) {
            return String.format(Locale.ROOT, "%.1f %%", 100 * v);
        }

        return String.format(Locale.ROOT, "%.2f", v);
    }

    /** Whether anything at all was counted. */
    public boolean empty() {
        for (double b : base) {
            if (b != 0) {
                return false;
            }
        }

        return true;
    }
}
