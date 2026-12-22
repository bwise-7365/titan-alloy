package aji.io;

import aji.shape.Provenance;
import aji.style.Difference;
import aji.style.Feature;
import aji.style.Profile;
import aji.style.Tally;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * The report section STYLE and its table: every feature of {@link Feature} for the lines of
 * the project, counted apart by who wrote them, beside the same feature of a baseline, and
 * how far the two lie apart. One feature, erosion, is also set out by itself, for the project
 * as it stands and as it stood before the adoption date: it says something of a whole
 * project that the share of ORIGIN does not.
 */
public final class StyleWriter {

    private StyleWriter() {
    }

    /**
     * @param byLabel   the tallies of the project's production lines, indexed by
     *                  {@link Provenance#NONE}, {@link Provenance#PERSON} and
     *                  {@link Provenance#AI}
     * @param lines     the non-blank lines behind each of those tallies
     * @param baselines the profiles read as the baseline; may be empty
     * @param written   the profile that this run writes, or null
     * @param notes     remarks made while reading the profiles
     * @param before    the profile of the project as it stood before the adoption date, or
     *                  null when the run did not read it
     */
    public record Input(Tally[] byLabel, long[] lines, List<Profile> baselines, Profile written,
                        List<String> notes, Profile before) {

        public Input {
            baselines = List.copyOf(baselines);
            notes = List.copyOf(notes);
        }

        public Input(Tally[] byLabel, long[] lines, List<Profile> baselines, Profile written,
                     List<String> notes) {
            this(byLabel, lines, baselines, written, notes, null);
        }

        Tally all() {
            Tally t = new Tally();
            for (Tally part : byLabel) {
                t.add(part);
            }
            return t;
        }

        Tally baseline() {
            return Profile.sum(baselines);
        }

        /** Whether the lines recorded as AI-written are enough to be compared by themselves. */
        boolean hasAi() {
            return lines[Provenance.AI] >= Difference.FEW_LINES;
        }

        boolean hasPerson() {
            return lines[Provenance.PERSON] >= Difference.FEW_LINES;
        }

        /** The code that is compared: the AI-written lines when there are enough, else all. */
        Tally code() {
            return hasAi() ? byLabel[Provenance.AI] : all();
        }

        /** What it is compared with: the baseline, else the project's own older lines. */
        Tally reference() {
            if (!baselines.isEmpty()) {
                return baseline();
            }

            if (hasAi() && hasPerson()) {
                return byLabel[Provenance.PERSON];
            }

            return null;
        }

        String codeName() {
            return hasAi() ? "the lines recorded as AI-written" : "all the lines";
        }

        String referenceName() {
            if (!baselines.isEmpty()) {
                return "the baseline";
            }

            return "the lines that are a person's by the date";
        }
    }

    /** The differences of every feature, the furthest first; empty with nothing to compare. */
    static List<Difference> differences(Input in) {
        List<Difference> out = new ArrayList<>();
        Tally reference = in.reference();

        if (reference == null) {
            return out;
        }

        Tally code = in.code();

        for (Feature f : Feature.values()) {
            out.add(Difference.between(f, code, reference));
        }

        out.sort(Comparator.comparingInt((Difference d) -> -d.level().ordinal())
                .thenComparingDouble(d -> Double.isNaN(d.effect()) ? 0 : -Math.abs(d.effect()))
                .thenComparingInt(d -> d.feature().ordinal()));
        return out;
    }

    public static String text(Input in) {
        StringBuilder b = new StringBuilder();
        b.append("STYLE: how the code is written, feature by feature\n");
        long total = 0;

        for (long n : in.lines()) {
            total += n;
        }

        b.append(String.format(Locale.ROOT, "  Counted: %d non-blank lines of the production"
                        + " files: %d recorded as AI-written, %d a person's by the date,%n"
                        + "  %d not recorded.%n", total, in.lines()[Provenance.AI],
                in.lines()[Provenance.PERSON], in.lines()[Provenance.NONE]));

        b.append(baselines(in));

        if (in.written() != null) {
            b.append("  Written to profile.csv: ").append(in.written().label()).append('\n');
        }

        in.notes().forEach(n -> b.append("    ").append(n).append('\n'));
        b.append("  Source: each feature is a quotient of two counts taken from the tokens, the"
                + " comments,\n  the functions and the lines. Two shares are compared by Cohen's h"
                + " (1988): 0.2 is a\n  slight difference, 0.5 a clear one and 0.8 a strong one."
                + " Two rates or means are\n  compared by their ratio: 1.25, 1.5 and 2.\n");
        List<Difference> differences = differences(in);

        b.append(compared(in, differences));
        b.append("  Features, the furthest from the reference first (shares in percent; a rate is"
                + " in the\n  lines that style.csv states)\n");
        b.append(features(in, differences));
        b.append(erosion(in));
        b.append("  style.csv names each feature in full and gives its counts.\n");
        b.append("  This measure describes the code and suggests no move.\n\n");
        return b.toString();
    }

    private static String baselines(Input in) {
        StringBuilder b = new StringBuilder();

        if (in.baselines().isEmpty()) {
            b.append("  Baseline: none. A profile written with --profile by a run on older code"
                    + " is read\n  as a baseline with --baseline or a <baseline> line of the"
                    + " project file.\n");
        } else {
            long lines = in.baselines().stream().mapToLong(Profile::lines).sum();
            b.append(String.format(Locale.ROOT, "  Baseline: %d lines in %d %s%n", lines,
                    in.baselines().size(), in.baselines().size() == 1 ? "profile" : "profiles"));
            in.baselines().forEach(p -> b.append("    ").append(p.label()).append('\n'));
        }

        return b.toString();
    }

    private static String compared(Input in, List<Difference> differences) {
        StringBuilder b = new StringBuilder();

        if (differences.isEmpty()) {
            b.append("  Compared: nothing. There is no baseline, and too few lines are recorded"
                    + " as AI-written\n  and as a person's to compare the two.\n");
        } else {
            long differ = differences.stream().filter(d -> d.level().ordinal()
                    >= Difference.Level.SLIGHT.ordinal()).count();
            b.append("  Compared: ").append(in.codeName()).append(" with ")
                    .append(in.referenceName()).append(". ").append(differ).append(" of the ")
                    .append(Feature.values().length).append(" features differ.\n");
        }

        return b.toString();
    }

    /** One line for each feature, with a column for each side that there is. */
    private static String features(Input in, List<Difference> differences) {
        boolean baseline = !in.baselines().isEmpty();
        boolean split = in.hasAi();
        StringBuilder b = new StringBuilder();
        b.append(String.format(Locale.ROOT, "    %-24s%s%s%s%10s  %s%n", "feature",
                baseline ? String.format("%10s", "baseline") : "",
                split ? String.format("%12s", "AI-written") : "",
                split ? String.format("%12s", "a person's") : "", "all",
                differences.isEmpty() ? "" : "compared"));
        List<Feature> order = new ArrayList<>();

        if (differences.isEmpty()) {
            order.addAll(List.of(Feature.values()));
        } else {
            differences.forEach(d -> order.add(d.feature()));
        }

        Tally all = in.all();
        Tally base = in.baseline();

        for (int k = 0; k < order.size(); k++) {
            Feature feature = order.get(k);
            Tally ai = in.byLabel()[Provenance.AI];
            Tally person = in.byLabel()[Provenance.PERSON];
            b.append(String.format(Locale.ROOT, "    %-24s%s%s%s%10s  %s%n", feature.id(),
                    baseline ? String.format("%10s", base.text(feature)) : "",
                    split ? String.format("%12s", ai.text(feature)) : "",
                    split ? String.format("%12s", person.text(feature)) : "", all.text(feature),
                    differences.isEmpty() ? "" : words(differences.get(k))));
        }

        return b.toString();
    }

    /** What Orlanski et al. (2026, Table 2) measure for code by people and by agents. */
    static final String MEASURED = "Orlanski et al. (2026) measure 0.34 for code that people"
            + " wrote and 0.68 for code\n  that agents wrote, both in Python";

    /** Erosion by itself: the project now and before the adoption date, and by who wrote it. */
    private static String erosion(Input in) {
        StringBuilder b = new StringBuilder();
        b.append("  Erosion beside the share of ORIGIN: the part of the complexity mass that"
                + " lies in functions\n  of complexity above 10. ").append(MEASURED)
                .append(". A function counts with the\n  lines that are the greater part of"
                        + " it.\n");
        b.append(line("the project as it stands", in.all(), ""));

        if (in.before() != null) {
            b.append(line("as it stood before " + in.before().asOf(), in.before().tally(),
                    "commit " + in.before().revision().substring(0,
                            Math.min(10, in.before().revision().length()))));
        }

        if (in.lines()[Provenance.AI] + in.lines()[Provenance.PERSON] > 0) {
            b.append(line("the lines recorded as AI-written", in.byLabel()[Provenance.AI], ""));
            b.append(line("the lines that are a person's by the date",
                    in.byLabel()[Provenance.PERSON], ""));
            b.append(line("the lines with no record", in.byLabel()[Provenance.NONE], ""));
        }

        if (!in.baselines().isEmpty()) {
            b.append(line("the baseline", in.baseline(), ""));
        }

        return b.toString();
    }

    private static String line(String name, Tally tally, String note) {
        StringBuilder b = new StringBuilder();
        b.append(String.format(Locale.ROOT, "    %-42s %8s   %.0f functions%s%n", name,
                tally.text(Feature.EROSION), tally.base(Feature.COMPLEX_FUNCTIONS),
                note.isEmpty() ? "" : ", " + note));

        return b.toString();
    }

    /** The rows that the section adds to measures.csv. */
    public static String measuresRows(Input in) {
        StringBuilder b = new StringBuilder();

        if (in.before() != null) {
            Tally tally = in.before().tally();
            double mass = tally.base(Feature.EROSION);
            double erosion = mass > 0 ? tally.hits(Feature.EROSION) / mass : Double.NaN;
            b.append(Csv.grade("erosion_before_adoption", erosion,
                    "the erosion of the " + String.format(Locale.ROOT, "%.0f",
                            tally.base(Feature.COMPLEX_FUNCTIONS))
                            + " functions of the commit before "
                            + in.before().asOf()));
        }

        return b.toString();
    }

    private static String words(Difference difference) {
        if (difference.level() == Difference.Level.TOO_FEW) {
            return difference.words();
        }

        return String.format(Locale.ROOT, "%s (%s %+.2f)", difference.words(),
                difference.feature().kind() == Feature.Kind.SHARE ? "h" : "log ratio",
                difference.effect());
    }

    /** One row for each feature, with its counts for every set of lines. */
    public static String csv(Input in) {
        StringBuilder b = new StringBuilder("feature,kind,in_lines,baseline_hits,baseline_base,"
                + "baseline,ai_hits,ai_base,ai,person_hits,person_base,person,other_hits,"
                + "other_base,other,all,effect,compared,title\n");
        Tally base = in.baseline();
        Tally all = in.all();
        List<Difference> differences = differences(in);

        for (Feature feature : Feature.values()) {
            Difference difference = differences.stream().filter(x -> x.feature() == feature)
                    .findFirst()
                    .orElse(null);
            b.append(feature.id()).append(',').append(feature.kind().name()
                    .toLowerCase(Locale.ROOT))
                    .append(',').append(feature.scale());
            for (Tally t : new Tally[] {base, in.byLabel()[Provenance.AI],
                    in.byLabel()[Provenance.PERSON], in.byLabel()[Provenance.NONE]}) {
                b.append(',').append(StyleFiles.number(t.hits(feature))).append(',')
                       .append(StyleFiles.number(t.base(feature))).append(',').append(value(t,
                        feature));
            }
            b.append(',').append(value(all, feature)).append(',')
                    .append(difference == null ? "" : Csv.number(difference.effect(), 4))
                    .append(',').append(difference == null ? "" : difference.words()).append(",\"")
                    .append(feature.title().replace("\"", "\"\"")).append("\"\n");
        }

        return b.toString();
    }

    private static String value(Tally t, Feature f) {
        double v = t.value(f);
        return Double.isNaN(v) ? "" : String.format(Locale.ROOT, "%.6f", v);
    }
}
