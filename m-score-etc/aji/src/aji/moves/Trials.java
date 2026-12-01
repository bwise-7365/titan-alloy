package aji.moves;

import aji.measure.Direction;
import aji.measure.Fit;
import aji.measure.Grouping;
import aji.measure.Move;
import aji.measure.Reach;
import aji.measure.TestReach;
import aji.model.Dep;
import aji.model.Params;
import aji.model.SystemModel;
import aji.score.MScore;
import aji.score.Result;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * The combined list of moves: every change that a measure suggests and that the model can be
 * put through, tried once, with the change it makes to every measure.
 *
 * <p>A {@code CUT} drops the dependency. A {@code MOVE} gives the file another group and, for
 * the M-score, the layer that most files of that group have (or the layer itself, when the
 * groups are the layers). Test reach is recomputed for cuts only, since a move changes no
 * dependency. The moves are ranked by how many measures they improve, then by how many they
 * worsen (fewer first), then by the gain in M-score points.
 *
 * @param base   the grades before any change
 * @param trials the moves tried, in rank order
 * @param advice the moves that cannot be tried (splits and tests), in the order suggested
 */
public record Trials(Grades base, List<Trial> trials, List<Move> advice) {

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
     * The six grades. NaN where a grade is undefined (no tests declared, no dependency between
     * groups).
     *
     * @param mScore    the M-score, higher is better
     * @param nccd      Lakos's NCCD, lower is better
     * @param direction the share of dependencies that obey the Stable Dependencies Principle
     * @param q         modularity
     * @param hidden    the share of hidden files
     * @param tests     the share of countable files that the tests reach
     */
    public record Grades(double mScore, double nccd, double direction, double q, double hidden,
                         double tests) {
    }

    /**
     * One move and its effect: the grades after it, and which measures it improves or worsens.
     *
     * @param askedBy       the measures that suggested it
     * @param addsViolation whether it adds an upward dependency to the declared layers
     */
    public record Trial(Move move, Set<String> askedBy, Grades after, boolean addsViolation,
                        int improved, int worsened) {
        public Trial {
            askedBy = Set.copyOf(new TreeSet<>(askedBy));
        }
    }

    /** The measures in the order of the report, for the table's columns. */
    public static final List<String> COLUMNS =
            List.of("M-score", "NCCD", "direction", "Q", "hidden", "tests");

    /**
     * The sign of a grade's change for the reader: +1 when it improved, -1 when it worsened,
     * 0 when it stayed, as a column index 0..5 of {@link #COLUMNS}.
     */
    public static int sign(Grades before, Grades after, int column) {
        double b = value(before, column);
        double a = value(after, column);
        if (Double.isNaN(a) || Double.isNaN(b) || Math.abs(a - b) <= EPS) {
            return 0;
        }
        boolean lowerIsBetter = column == 1;
        return (a > b) != lowerIsBetter ? 1 : -1;
    }

    public static double value(Grades g, int column) {
        return switch (column) {
            case 0 -> g.mScore();
            case 1 -> g.nccd();
            case 2 -> g.direction();
            case 3 -> g.q();
            case 4 -> g.hidden();
            default -> g.tests();
        };
    }

    /**
     * Tries the moves.
     *
     * @param m           the model, with layers
     * @param p           the M-score's switches
     * @param grouping    how the files are grouped
     * @param headersOnly whether test reach counts headers alone
     * @param suggested   every move the measures suggested, in the order of the report
     */
    public static Trials of(SystemModel m, Params p, Grouping grouping, boolean headersOnly,
                            List<Move> suggested) {
        Map<String, String> groupOf = grouping.of(m);
        Grades base = grades(m, p, groupOf, headersOnly);
        Map<Move, Set<String>> askedBy = new TreeMap<>(Move.SAME);
        List<Move> advice = new ArrayList<>();
        for (Move mv : suggested) {
            if (mv.triable()) {
                askedBy.computeIfAbsent(mv, k -> new LinkedHashSet<>()).add(mv.measure());
            } else {
                advice.add(mv);
            }
        }
        int upwardBefore = MScore.evaluate(m, p.with(Params.UpwardPolicy.EXCLUDE)).edges()
                .upward().size();
        List<Trial> trials = new ArrayList<>();
        for (Map.Entry<Move, Set<String>> e : askedBy.entrySet()) {
            Move mv = e.getKey();
            SystemModel changed;
            Map<String, String> groups = groupOf;
            if (mv.kind() == Move.Kind.CUT) {
                changed = m.without(new Dep(mv.file(), mv.target()));
            } else {
                groups = new HashMap<>(groupOf);
                groups.put(mv.file(), mv.target());
                Map<String, Integer> layers = m.layerOf();
                layers.put(mv.file(), layerOfGroup(m, grouping, groupOf, mv.target()));
                changed = m.withLayers(layers, m.layerNames());
            }
            Grades after = grades(changed, p, groups, headersOnly);
            if (mv.kind() == Move.Kind.MOVE) {
                after = new Grades(after.mScore(), after.nccd(), after.direction(), after.q(),
                        after.hidden(), base.tests());
            }
            int upward = MScore.evaluate(changed, p.with(Params.UpwardPolicy.EXCLUDE)).edges()
                    .upward().size();
            int improved = 0;
            int worsened = 0;
            for (int c = 0; c < COLUMNS.size(); c++) {
                int s = sign(base, after, c);
                improved += s > 0 ? 1 : 0;
                worsened += s < 0 ? 1 : 0;
            }
            trials.add(new Trial(mv, e.getValue(), after, upward > upwardBefore, improved,
                    worsened));
        }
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
        return new Trials(base, trials, advice);
    }

    /** The layer a file gets when it joins a group. */
    private static int layerOfGroup(SystemModel m, Grouping grouping, Map<String, String> groupOf,
                                    String group) {
        if (grouping == Grouping.LAYER) {
            return Integer.parseInt(group.substring("layer ".length()));
        }
        Map<Integer, Integer> count = new TreeMap<>();
        Map<String, Integer> layerOf = m.layerOf();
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

    /** The grades of a model under one grouping. */
    public static Grades grades(SystemModel m, Params p, Map<String, String> groupOf,
                                boolean headersOnly) {
        Result r = MScore.evaluate(m, p.with(Params.UpwardPolicy.EXCLUDE));
        Fit fit = Fit.grade(m, groupOf);
        double tests = m.tests().isEmpty() ? Double.NaN : TestReach.grade(m, headersOnly).grade();
        return new Grades(r.mScore(), Reach.grade(m).nccd(), Direction.grade(m, groupOf).grade(),
                fit.q(), fit.hiddenShare(), tests);
    }
}
