package aji.slop;

import aji.lex.Token;
import aji.model.SystemModel;
import aji.shape.Conditions;
import aji.shape.Corpus;
import aji.shape.Function;
import aji.shape.Provenance;
import aji.shape.SourceFile;
import aji.style.Feature;
import aji.style.Tally;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * One detection with its fix. A rule reads one file at a time, or the whole project, and
 * reports each finding with the change it suggests.
 */
public interface Rule {

    Info info();

    /**
     * Whether the rule needs the conditions of the C++ files as a parser read them; then
     * {@link Context#conditions} must not be null.
     */
    default boolean readsConditions(Context context) {
        return false;
    }

    /** Reports the findings in one file. Called for every file the findings read. */
    default void find(Context context, SourceFile file, Sink sink) {
    }

    /** Reports the findings that need more than one file. Called once. */
    default void findAcross(Context context, Sink sink) {
    }

    enum Family { COMMENTS, FAILURES, REDUNDANCY, STRUCTURE, UNFINISHED, TESTS, HOUSEKEEPING,
        STYLE }

    /** How much a finding of a rule weighs in the finding density (the tiers follow aislop). */
    enum Tier {
        STRICT(1.0), STANDARD(1.0), MAINTAINABILITY(0.75), STYLE(0.5), ADVISORY(0.25);

        private final double weight;

        Tier(double weight) {
            this.weight = weight;
        }

        public double weight() {
            return weight;
        }
    }

    /**
     * When a rule describes the project's own style and is switched off for it. With recorded
     * provenance, the rate of the rule in the lines a person wrote before the adoption date is
     * compared with {@code ratePer1000}; without it, the share of files with a finding is
     * compared with {@code fileShare}.
     */
    record House(double ratePer1000, double fileShare) {
    }

    /**
     * @param number      the number of the rule in PLAN-slop.md, 0 for a rule outside the plan
     * @param id          the identifier used in reports, project files and suppressions
     * @param cap         the most that the rule adds to the weighted findings of a project of
     *                    ten files; a larger project scales it
     * @param onByDefault whether the rule runs unless a project file switches it off
     * @param house       when the rule gives way to the project's style, or null
     * @param title       what the rule finds, in a few words
     */
    record Info(int number, String id, Family family, Tier tier, double cap, boolean onByDefault,
                boolean java, boolean cpp, House house, String title) {
    }

    /**
     * What a rule reads.
     *
     * @param options    the options that the project file sets for each rule, by the rule's
     *                   identifier and the option's name
     * @param provenance who wrote each line, where that is recorded
     * @param baseline   the style of the author's own code, summed over the baseline profiles,
     *                   or null when the project names none
     * @param conditions the operands of {@code &&} and {@code ||} in the C++ files, or null
     *                   when no rule that runs needs them
     */
    record Context(SystemModel model, Corpus corpus, Map<String, Map<String, String>> options,
                   Provenance provenance, Tally baseline, Conditions conditions) {

        public Context(SystemModel model, Corpus corpus, Map<String, Map<String, String>> options,
                       Provenance provenance, Tally baseline) {
            this(model, corpus, options, provenance, baseline, null);
        }

        public Context(SystemModel model, Corpus corpus, Map<String, Map<String, String>> options,
                       Provenance provenance) {
            this(model, corpus, options, provenance, null, null);
        }

        public Context withConditions(Conditions read) {
            return new Context(model, corpus, options, provenance, baseline, read);
        }

        /** The same with one file changed by edits. */
        public Context after(SourceFile changed, List<Fix.Edit> edits) {
            Conditions moved = conditions == null ? null : conditions.after(changed.path(),
                    edits.stream().map(e -> new Conditions.Change(e.start(), e.end(),
                            e.replacement())).toList());
            return new Context(model, corpus.with(changed), options, provenance, baseline, moved);
        }

        /** The value of an option of a rule, or null when the project file sets none. */
        public String option(String id, String name) {
            return options.getOrDefault(id, Map.of()).get(name);
        }
    }

    /** At least this share of the baseline must show a habit for a rule of style to run. */
    double HABIT = 0.5;

    /**
     * Whether a rule of style applies: the baseline shows the habit in at least half of at
     * least 30 cases, or the rule's line in the project file says {@code always="true"}.
     */
    static boolean habit(Context context, String id, Feature feature) {
        if (flag(context, id, "always")) {
            return true;
        }
        Tally b = context.baseline();
        return b != null && b.base(feature) >= 30 && b.hits(feature) / b.base(feature) >= HABIT;
    }

    /**
     * Whether a rule of style applies that asks for less of a thing: the baseline shows the
     * thing in at most half of at least 30 cases, or the rule's line in the project file says
     * {@code always="true"}.
     */
    static boolean rare(Context context, String id, Feature feature) {
        if (flag(context, id, "always")) {
            return true;
        }

        Tally b = context.baseline();
        return b != null && b.base(feature) >= 30
                && b.hits(feature) / b.base(feature) <= 1 - HABIT;
    }

    /**
     * Whether a rule of style applies that asks for less of a thing counted by lines: the
     * baseline has at least 300 lines and shows the thing at most {@code limit} times in 1000
     * of them, or the rule's line in the project file says {@code always="true"}.
     */
    static boolean rareIn1000(Context context, String id, Feature feature, double limit) {
        if (flag(context, id, "always")) {
            return true;
        }

        Tally b = context.baseline();
        return b != null && b.base(feature) >= 300
                && 1000 * b.hits(feature) / b.base(feature) <= limit;
    }

    /**
     * A threshold of a rule: the attribute {@code name} of the rule's line in the project
     * file when it holds a number, and {@code fallback} otherwise.
     */
    static double option(Context context, String id, String name, double fallback) {
        String value = context.option(id, name);

        if (value == null) {
            return fallback;
        }

        try {
            return Double.parseDouble(value.trim());
        } catch (NumberFormatException ex) {
            return fallback;
        }
    }

    /** Whether the rule's line in the project file sets the attribute {@code name} to true. */
    static boolean flag(Context context, String id, String name) {
        return "true".equalsIgnoreCase(context.option(id, name));
    }

    /**
     * Whether a file may come to depend on another: no upward dependency and no cycle.
     *
     * @param uses for each file, the files it depends on
     */
    static boolean may(String from, String to, Map<String, Integer> layerOf,
                       Map<String, Set<String>> uses) {
        int a = layerOf.getOrDefault(from, 0);
        int b = layerOf.getOrDefault(to, 0);

        if (a != 0 && b != 0 && a != b) {
            return a > b;
        }

        Deque<String> open = new ArrayDeque<>(List.of(to));     // Does "to" reach "from"?
        Set<String> seen = new HashSet<>(open);

        while (!open.isEmpty()) {
            for (String next : uses.getOrDefault(open.pop(), Set.of())) {
                if (next.equals(from)) {
                    return false;
                }
                if (seen.add(next)) {
                    open.push(next);
                }
            }
        }

        return true;
    }

    /** The name of the function whose lines hold a line, or "" when none does. */
    static String functionAt(SourceFile file, int line) {
        for (Function f : file.shape().functions()) {
            if (f.fromLine() <= line && line <= f.toLine()) {
                return f.name();
            }
        }

        return "";
    }

    /** Where a rule reports. */
    interface Sink {

        void report(Finding finding, Fix fix);

        /** Marks lines as lying inside a duplicate, for the duplication grade. */
        void duplicate(String file, int fromLine, int toLine);
    }

    /** Marks the lines that hold code among those of a run of tokens as duplicated. */
    static void duplicate(Sink sink, SourceFile file, int first, int last) {
        int from = -1;
        int to = -1;

        for (int k = first; k <= last; k++) {
            Token t = file.code().get(k);
            if (from >= 0 && t.line() > to + 1) {
                sink.duplicate(file.path(), from, to);
                from = -1;
            }
            from = from < 0 ? t.line() : from;
            to = Math.max(to, t.endLine());
        }

        if (from >= 0) {
            sink.duplicate(file.path(), from, to);
        }
    }
}
