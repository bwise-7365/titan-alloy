package aji.moves;

import aji.measure.Direction;
import aji.measure.Fit;
import aji.measure.Grouping;
import aji.measure.Move;
import aji.measure.Reach;
import aji.measure.TestReach;
import aji.model.Dep;
import aji.model.FileNode;
import aji.model.Params;
import aji.model.SystemModel;
import aji.score.MScore;
import aji.score.Result;
import aji.slop.grades.Slop;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * The combined list of moves: every change that a measure or a rule suggests and that can be
 * tried, tried once, with the change it makes to every measure.
 *
 * <p>A {@code CUT} drops the dependency. A {@code MOVE} gives the file another group and, for
 * the M-score, the layer that most files of that group have (or the layer itself, when the
 * groups are the layers). Test reach is recomputed for cuts only, since a move changes no
 * dependency. An {@code INLINE}, {@code MERGE}, {@code DELETE} or {@code EXTRACT} applies the
 * {@link Move.Delta} that its rule worked out: the files and dependencies it adds and removes,
 * and the change to the counts behind the text grades. The moves are ranked by how many
 * measures they improve, then by how many they worsen (fewer first), then by the gain in
 * M-score points.
 *
 * <p>Without the text of the project there are six grades. With it there are nine: the three
 * text grades of {@link Slop} follow the six.
 *
 * @param base    the grades before any change
 * @param trials  the moves tried, in rank order
 * @param advice  the moves that cannot be tried (splits, tests, and rule moves without a
 *                delta), in the order suggested
 * @param columns the number of grades: 6, or 9 with the text grades
 */
public record Trials(Grades base, List<Trial> trials, List<Move> advice, int columns) {

    /**
     * The smallest change in a grade that counts as an improvement or a worsening: 0.001 of a
     * fraction (0.1 points), or 0.001 of NCCD or Q. Smaller changes are what one dependency
     * more or less does to a grade by itself.
     */
    public static final double EPS = 0.001;

    public Trials {
        trials = List.copyOf(trials);
        advice = List.copyOf(advice);
    }

    /**
     * The grades. NaN where a grade is undefined (no tests declared, no dependency between
     * groups, no text read).
     *
     * @param mScore      the M-score, higher is better
     * @param nccd        Lakos's NCCD, lower is better
     * @param direction   the share of dependencies that obey the Stable Dependencies Principle
     * @param q           modularity
     * @param hidden      the share of hidden files
     * @param tests       the share of countable files that the tests reach
     * @param findings    weighted findings per 1000 code lines, lower is better
     * @param erosion     the share of complexity mass in functions of complexity above 10,
     *                    lower is better
     * @param duplication the share of code lines inside a duplicate, lower is better
     */
    public record Grades(double mScore, double nccd, double direction, double q, double hidden,
                         double tests, double findings, double erosion, double duplication) {

        /** The six grades of the model, with the three text grades of another set. */
        Grades withText(Slop.Totals text) {
            if (text == null) {
                return this;
            }

            return new Grades(mScore, nccd, direction, q, hidden, tests, text.density(),
                    text.erosion(), text.duplication());
        }
    }

    /**
     * One move and its effect: the grades after it, and which measures it improves or worsens.
     *
     * @param askedBy       the measures that suggested it, in alphabetical order
     * @param addsViolation whether it adds an upward dependency to the declared layers
     */
    public record Trial(Move move, Set<String> askedBy, Grades after, boolean addsViolation,
                        int improved, int worsened) {
        public Trial {
            askedBy = Collections.unmodifiableSet(new TreeSet<>(askedBy));
        }
    }

    /** The six measures of the model in the order of the report, for the table's columns. */
    public static final List<String> COLUMNS =
            List.of("M-score", "NCCD", "direction", "Q", "hidden", "tests");

    /** The nine measures: the six of the model, then the three of the text. */
    public static final List<String> ALL_COLUMNS = List.of("M-score", "NCCD", "direction", "Q",
            "hidden", "tests", "findings", "erosion", "duplication");

    /**
     * The sign of a grade's change for the reader: +1 when it improved, -1 when it worsened,
     * 0 when it stayed, for a column index of {@link #ALL_COLUMNS}.
     */
    public static int sign(Grades before, Grades after, int column) {
        double b = value(before, column);
        double a = value(after, column);

        if (Double.isNaN(a) || Double.isNaN(b) || Math.abs(a - b) <= EPS) {
            return 0;
        }

        boolean lowerIsBetter = column == 1 || column >= 6;
        return (a > b) != lowerIsBetter ? 1 : -1;
    }

    public static double value(Grades g, int column) {
        return switch (column) {
            case 0 -> g.mScore();
            case 1 -> g.nccd();
            case 2 -> g.direction();
            case 3 -> g.q();
            case 4 -> g.hidden();
            case 5 -> g.tests();
            case 6 -> g.findings();
            case 7 -> g.erosion();
            default -> g.duplication();
        };
    }

    /** Tries the moves on the model alone: six grades. */
    public static Trials of(SystemModel m, Params p, Grouping grouping, boolean headersOnly,
                            List<Move> suggested) {
        return of(m, p, grouping, headersOnly, suggested, null);
    }

    /**
     * Tries the moves.
     *
     * @param m           the model, with layers
     * @param params           the M-score's switches
     * @param grouping    how the files are grouped
     * @param headersOnly whether test reach counts headers alone
     * @param suggested   every move the measures and rules suggested, in the order of the report
     * @param text        the counts behind the text grades, or null when no text was read
     */
    public static Trials of(SystemModel m, Params params, Grouping grouping, boolean headersOnly,
                            List<Move> suggested, Slop.Totals text) {
        int columns = text == null ? COLUMNS.size() : ALL_COLUMNS.size();
        Map<String, String> groupOf = grouping.of(m);
        Grades base = grades(m, params, groupOf, headersOnly).withText(text);
        Map<Move, Set<String>> askedBy = new TreeMap<>(Move.SAME);
        Map<Move, Move> first = new TreeMap<>(Move.SAME);
        List<Move> advice = new ArrayList<>();

        // Two measures may ask for the same move. It is tried once and lists both.
        for (Move mv : suggested) {
            boolean modelOnly = mv.kind() == Move.Kind.CUT || mv.kind() == Move.Kind.MOVE;
            if (mv.triable() && (modelOnly || text != null || mv.delta().changesModel())) {
                askedBy.computeIfAbsent(mv, k -> new LinkedHashSet<>()).add(mv.measure());
                first.putIfAbsent(mv, mv);
            } else {
                advice.add(mv);
            }
        }

        // The upward dependencies are left out of the score, so a move that adds one would look
        // better than it is; the count shows it.
        int upwardBefore = MScore.evaluate(m, params.with(Params.UpwardPolicy.EXCLUDE)).edges()
                .upward().size();
        List<Trial> trials = new ArrayList<>();

        for (Map.Entry<Move, Set<String>> e : askedBy.entrySet()) {
            Move mv = first.get(e.getKey());
            SystemModel changed = m;
            Map<String, String> groups = groupOf;
            Grades after;
            if (mv.kind() == Move.Kind.CUT) {
                changed = m.without(new Dep(mv.file(), mv.target()));
                after = grades(changed, params, groups, headersOnly).withText(text);
            } else if (mv.kind() == Move.Kind.MOVE) {
                groups = new HashMap<>(groupOf);
                groups.put(mv.file(), mv.target());
                Map<String, Integer> layers = m.layerOf();
                layers.put(mv.file(), layerOfGroup(m, grouping, groupOf, mv.target()));
                changed = m.withLayers(layers, m.layerNames());
                after = grades(changed, params, groups, headersOnly);
                // A move changes no dependency, so the tests reach what they reached before.
                after = new Grades(after.mScore(), after.nccd(), after.direction(), after.q(),
                        after.hidden(), base.tests(), Double.NaN, Double.NaN, Double.NaN)
                        .withText(text);
            } else {
                Move.Delta delta = mv.delta();
                Grades model = base;
                if (delta.changesModel()) {
                    changed = apply(m, delta);
                    model = grades(changed, params, grouping.of(changed), headersOnly);
                }

                if (text == null) {
                    after = model.withText(null);
                } else {
                    after = new Grades(model.mScore(), model.nccd(), model.direction(), model.q(),
                            model.hidden(), model.tests(), Double.NaN, Double.NaN,
                            Double.NaN).withText(text.plus(delta.text()));
                }
            }
            int upward;

            if (changed == m) {
                upward = upwardBefore;
            } else {
                upward = MScore.evaluate(changed, params.with(Params.UpwardPolicy.EXCLUDE)).edges()
                        .upward().size();
            }

            int improved = 0;
            int worsened = 0;
            for (int c = 0; c < columns; c++) {
                int s = sign(base, after, c);
                improved += s > 0 ? 1 : 0;
                worsened += s < 0 ? 1 : 0;
            }
            trials.add(new Trial(mv, e.getValue(), after, upward > upwardBefore, improved,
                    worsened));
        }

        // The order of the list: most measures improved, fewest worsened, largest gain in M-score.
        trials.sort((x, y) -> {
            if (x.improved() != y.improved()) {
                return Integer.compare(y.improved(), x.improved());
            }
            if (x.worsened() != y.worsened()) {
                return Integer.compare(x.worsened(), y.worsened());
            }
            double gx = x.after().mScore() - base.mScore();
            double gy = y.after().mScore() - base.mScore();
            return gx != gy ? Double.compare(gy, gx) : Move.SAME.compare(x.move(), y.move());
        });
        return new Trials(base, trials, advice, columns);
    }

    /**
     * The model after a delta: the removed files gone with every dependency that touched them,
     * the removed dependencies gone, the added files and dependencies in. An added dependency
     * that names an unknown file, or a file itself, is left out.
     */
    public static SystemModel apply(SystemModel model, Move.Delta delta) {
        Set<String> gone = new HashSet<>(delta.removeFiles());
        List<FileNode> files = new ArrayList<>();
        Set<String> ids = new HashSet<>();

        for (FileNode f : model.files()) {
            if (!gone.contains(f.id())) {
                files.add(f);
                ids.add(f.id());
            }
        }

        for (FileNode f : delta.addFiles()) {
            if (ids.add(f.id())) {
                files.add(f);
            }
        }

        // A removed file takes its dependencies along, so the ends are checked against what is
        // left.
        Set<Dep> cut = new HashSet<>(delta.removeDeps());
        Set<Dep> deps = new LinkedHashSet<>();

        for (Dep d : model.deps()) {
            if (ids.contains(d.from()) && ids.contains(d.to()) && !cut.contains(d)) {
                deps.add(d);
            }
        }

        for (Dep d : delta.addDeps()) {
            if (ids.contains(d.from()) && ids.contains(d.to()) && !d.from().equals(d.to())) {
                deps.add(d);
            }
        }

        Set<Dep> testDeps = new LinkedHashSet<>();

        for (Dep d : model.testDeps()) {
            if (ids.contains(d.to())) {
                testDeps.add(d);
            }
        }

        return new SystemModel(model.name(), files, deps, model.layerNames(), model.tests(),
                testDeps);
    }

    /** The layer a file gets when it joins a group. */
    private static int layerOfGroup(SystemModel model, Grouping grouping, Map<String,
            String> groupOf, String group) {
        if (grouping == Grouping.LAYER) {
            return Integer.parseInt(group.substring("layer ".length()));
        }

        Map<Integer, Integer> count = new TreeMap<>();
        Map<String, Integer> layerOf = model.layerOf();
        groupOf.forEach((f, g) -> {
            if (g.equals(group)) {
                count.merge(layerOf.get(f), 1, Integer::sum);
            }
        });
        int best = -1;
        int most = -1;

        for (Map.Entry<Integer, Integer> e : count.entrySet()) {
            if (e.getValue() > most) {
                most = e.getValue();
                best = e.getKey();
            }
        }

        return best;
    }

    /** The six grades of a model under one grouping; the three text grades are left undefined. */
    public static Grades grades(SystemModel model, Params params, Map<String, String> groupOf,
                                boolean headersOnly) {
        Result r = MScore.evaluate(model, params.with(Params.UpwardPolicy.EXCLUDE));
        Fit fit = Fit.grade(model, groupOf);
        double tests;

        if (model.tests().isEmpty()) {
            tests = Double.NaN;
        } else {
            tests = TestReach.grade(model, headersOnly).grade();
        }

        return new Grades(r.mScore(), Reach.grade(model).nccd(),
        Direction.grade(model, groupOf).grade(),
                fit.q(), fit.hiddenShare(), tests, Double.NaN, Double.NaN, Double.NaN);
    }
}
