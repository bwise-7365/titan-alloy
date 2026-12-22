package aji.style;

/**
 * How far one feature of some code lies from the same feature of a reference.
 *
 * <p>For a share the distance is Cohen's h (Cohen, Statistical Power Analysis for the
 * Behavioral Sciences, 1988): twice the arcsine of the root of one share less twice that of
 * the other. Cohen's own marks are used: 0.2 small, 0.5 medium, 0.8 large. For a rate or a
 * mean the distance is the natural logarithm of the ratio of the two, with half an occurrence
 * added to each count so that a rate of zero has a logarithm; the marks are the ratios 1.25,
 * 1.5 and 2. A positive distance means that the code has more of the feature than the
 * reference.
 *
 * <p>A feature counted fewer than {@link #FEW} times on either side, or for a rate over fewer
 * than {@link #FEW_LINES} lines, is not compared.
 *
 * @param effect the distance; NaN when the feature is not compared
 */
public record Difference(Feature feature, double effect, Level level) {

    public enum Level {
        TOO_FEW("too few to compare"), SAME("the same"), SLIGHT("slightly"), CLEAR("clearly"),
        STRONG("strongly");

        private final String words;

        Level(String words) {
            this.words = words;
        }

        public String words() {
            return words;
        }
    }

    public static final int FEW = 30;
    public static final int FEW_LINES = 300;

    public static Difference between(Feature feature, Tally code, Tally reference) {
        double few = feature.kind() == Feature.Kind.RATE ? FEW_LINES : FEW;

        if (code.base(feature) < few || reference.base(feature) < few) {
            return new Difference(feature, Double.NaN, Level.TOO_FEW);
        }

        double effect;
        double[] marks;

        if (feature.kind() == Feature.Kind.SHARE) {
            effect = 2 * Math.asin(Math.sqrt(share(code, feature)))
                    - 2 * Math.asin(Math.sqrt(share(reference, feature)));
            marks = new double[] {0.2, 0.5, 0.8};
        } else {
            effect = Math.log((code.hits(feature) + 0.5) / code.base(feature))
                    - Math.log((reference.hits(feature) + 0.5) / reference.base(feature));
            marks = new double[] {Math.log(1.25), Math.log(1.5), Math.log(2)};
        }

        double size = Math.abs(effect);
        Level level;

        if (size < marks[0]) {
            level = Level.SAME;
        } else if (size < marks[1]) {
            level = Level.SLIGHT;
        } else if (size < marks[2]) {
            level = Level.CLEAR;
        } else {
            level = Level.STRONG;
        }

        return new Difference(feature, effect, level);
    }

    private static double share(Tally t, Feature f) {
        return Math.max(0, Math.min(1, t.hits(f) / t.base(f)));
    }

    /** "strongly more", "clearly less", "the same" or "too few to compare". */
    public String words() {
        if (level == Level.TOO_FEW || level == Level.SAME) {
            return level.words();
        }

        return level.words() + (effect > 0 ? " more" : " less");
    }
}
