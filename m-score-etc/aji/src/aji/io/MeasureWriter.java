package aji.io;

import aji.measure.Direction;
import aji.measure.Fit;
import aji.measure.Grouping;
import aji.measure.Move;
import aji.measure.Reach;
import aji.measure.TestReach;
import aji.model.Dep;
import aji.moves.Trials;

import java.util.List;
import java.util.Locale;

/**
 * The report sections of the four measures beside the M-score and of the combined list of
 * moves, and the CSV tables of both. Every section has the same four parts in the same order:
 * the grade line, the source, the parts, and MOVES.
 */
public final class MeasureWriter {

    private MeasureWriter() {
    }

    /**
     * The four measures of one run.
     *
     * @param grouping  how files were grouped for direction and fit
     * @param tests     null when the project declares no tests
     * @param findings  the sections on the findings and the origin of the text, which stand
     *                  before the combined list of moves; null when the text was not read
     */
    public record Measures(Reach reach, Direction direction, Fit fit, TestReach tests,
                           Grouping grouping, Trials trials, String findings) {

        public Measures(Reach reach, Direction direction, Fit fit, TestReach tests,
                        Grouping grouping, Trials trials) {
            this(reach, direction, fit, tests, grouping, trials, null);
        }
    }

    public static String text(Measures ms, int top) {
        StringBuilder b = new StringBuilder();
        reach(b, ms.reach());
        direction(b, ms.direction(), ms.grouping());
        fit(b, ms.fit(), ms.grouping());
        tests(b, ms.tests());
        if (ms.findings() != null) {
            b.append(ms.findings());
        }
        trials(b, ms.trials(), top);
        return b.toString();
    }

    // ---- 1. reach ---------------------------------------------------------------------------

    static void reach(StringBuilder b, Reach r) {
        b.append("REACH: how far a change travels\n");
        b.append(String.format(Locale.ROOT, "  NCCD             = %.6f   (CCD %d over %d files;"
                        + " a tree of %d files would have %.0f)%n",
                r.nccd(), r.ccd(), r.files(), r.files(), Reach.treeCcd(r.files())));
        b.append(String.format(Locale.ROOT, "  ACD              = %.3f files reached by a file on"
                + " average, counting itself%n", r.acd()));
        b.append(String.format(Locale.ROOT, "  Propagation cost = %.6f %%   (CCD / N squared)%n",
                100 * r.propagationCost()));
        b.append("  Levels:          ").append(r.levels()).append(" (longest path)\n");
        b.append("  Source: Lakos, Large-Scale C++ Software Design (1996), chapter 4; propagation\n"
                + "  cost from MacCormack, Rusnak and Baldwin (2006). A file's reach is every file\n"
                + "  it depends on, directly or through others. Files in a cycle reach one another.\n");
        b.append("  Files with the largest reach (the heaviest users)\n");
        for (Reach.Count c : r.heaviest()) {
            b.append(String.format(Locale.ROOT, "    %6d  %s%n", c.count(), c.file()));
        }
        b.append("  Files reached by the most others (the heaviest dependencies)\n");
        for (Reach.Count c : r.mostReached()) {
            b.append(String.format(Locale.ROOT, "    %6d  %s%n", c.count(), c.file()));
        }
        b.append("  MOVES (one dependency cut; the ten that lower CCD the most)\n");
        if (r.cuts().isEmpty()) {
            b.append("    none: no single dependency shortens any file's reach.\n");
        } else {
            b.append("    To take a dependency out of a header's reach: ").append(Reach.REMEDIES)
                    .append(".\n");
            b.append(String.format(Locale.ROOT, "    %9s %9s  %s%n", "CCD after", "NCCD after",
                    "cut"));
            for (Reach.Cut c : r.cuts()) {
                b.append(String.format(Locale.ROOT, "    %9d %9.3f  %s -> %s%n", c.ccdAfter(),
                        r.nccdOf(c.ccdAfter()), c.dep().from(), c.dep().to()));
            }
        }
        b.append('\n');
    }

    // ---- 2. direction -----------------------------------------------------------------------

    static void direction(StringBuilder b, Direction d, Grouping g) {
        b.append("DIRECTION: whether dependencies point toward stability (groups are ")
                .append(g.label()).append(")\n");
        if (d.between() == 0) {
            b.append("  Stable-direction share: undefined, no dependency between groups.\n\n");
            return;
        }
        b.append(String.format(Locale.ROOT, "  Stable-direction share = %.6f %%   (%d of %d"
                        + " dependencies between groups point to a group at least as stable)%n",
                100 * d.grade(), d.obeying(), d.between()));
        b.append("  Source: Martin, OO Design Quality Metrics (1994). I = Ce / (Ca + Ce), where Ca\n"
                + "  is the files outside the group that use it and Ce its files that use the outside;\n"
                + "  0 is wholly stable, 1 wholly unstable. Abstractness needs a parser and is left out.\n");
        b.append("  Groups with a dependency in or out (breaking: its dependencies to a less stable"
                + " group)\n");
        b.append(String.format(Locale.ROOT, "    %5s %5s %5s %6s %8s  %s%n", "files", "Ca", "Ce",
                "I", "breaking", "group"));
        for (Direction.Group x : d.groups()) {
            if (x.ca() + x.ce() == 0) {
                continue;
            }
            b.append(String.format(Locale.ROOT, "    %5d %5d %5d %6.3f %8d  %s%n", x.files(), x.ca(),
                    x.ce(), x.instability(), x.breaking(), x.name()));
        }
        b.append("  MOVES (dependencies toward a less stable group, ranked by count times the"
                + " difference in I)\n");
        if (d.violations().isEmpty()) {
            b.append("    none: every dependency between groups obeys the principle.\n");
        } else {
            b.append(String.format(Locale.ROOT, "    %5s %6s %6s  %s%n", "deps", "I from", "I to",
                    "from -> to"));
            int shown = 0;
            for (Direction.Violation v : d.violations()) {
                if (shown++ == 10) {
                    b.append("    ... ").append(d.violations().size() - 10).append(" more\n");
                    break;
                }
                b.append(String.format(Locale.ROOT, "    %5d %6.3f %6.3f  %s -> %s%n", v.deps(),
                        v.fromI(), v.toI(), v.from(), v.to()));
                for (Dep e : v.examples()) {
                    b.append("                         ").append(e.from()).append(" -> ")
                            .append(e.to()).append('\n');
                }
            }
        }
        b.append("  Hubs (fan-in and fan-out both at or above the 90th percentile and at least ")
                .append(Direction.HUB_MIN).append("): SPLIT\n");
        if (d.hubs().isEmpty()) {
            b.append("    none.\n");
        } else {
            b.append(String.format(Locale.ROOT, "    %6s %7s  %s%n", "fan-in", "fan-out", "file"));
            for (Direction.Hub h : d.hubs()) {
                b.append(String.format(Locale.ROOT, "    %6d %7d  %s%n", h.fanIn(), h.fanOut(),
                        h.file()));
            }
        }
        b.append('\n');
    }

    // ---- 3. fit -----------------------------------------------------------------------------

    static void fit(StringBuilder b, Fit f, Grouping g) {
        b.append("PARTITION FIT: whether the groups match the dependencies (groups are ")
                .append(g.label()).append(")\n");
        b.append(String.format(Locale.ROOT, "  Q                = %.6f   (%d of %d undirected"
                        + " edges stay inside a group, %.3f %%)%n", f.q(), f.inside(), f.edges(),
                100 * f.insideShare()));
        b.append(String.format(Locale.ROOT, "  Hidden files     = %.6f %%   (no dependency of"
                + " theirs crosses their group's boundary)%n", 100 * f.hiddenShare()));
        b.append("  Sources: Newman and Girvan, Physical Review E 69 (2004), for Q, which is 0 for"
                + " one group\n  and 0.5 for two separate equal cliques; Bouwers, van Deursen and"
                + " Visser, ICSM 2011,\n  for the profiles: hidden, inbound (used from outside"
                + " only), outbound (uses outside\n  only), transit (both).\n");
        b.append("  Dependency profiles of the groups\n");
        b.append(String.format(Locale.ROOT, "    %5s %6s %7s %8s %7s  %s%n", "files", "hidden",
                "inbound", "outbound", "transit", "group"));
        for (Fit.Profile p : f.profiles()) {
            b.append(String.format(Locale.ROOT, "    %5d %6d %7d %8d %7d  %s%n", p.files(),
                    p.hidden(), p.inbound(), p.outbound(), p.transit(), p.group()));
        }
        b.append("  MOVES (one file to the group that holds more of its neighbours; the ten that"
                + " raise Q the most)\n");
        if (f.shifts().isEmpty()) {
            b.append("    none: no single file has more neighbours in another group.\n");
        } else {
            b.append(String.format(Locale.ROOT, "    %8s %5s %4s  %s%n", "Q after", "there", "here",
                    "move"));
            for (Fit.Shift s : f.shifts()) {
                b.append(String.format(Locale.ROOT, "    %8.3f %5d %4d  %s -> %s%n", s.qAfter(),
                        s.there(), s.here(), s.file(), s.to()));
            }
        }
        b.append("  Transit files (used from outside their group and using outside it): SPLIT\n");
        if (f.transits().isEmpty()) {
            b.append("    none.\n");
        } else {
            b.append(String.format(Locale.ROOT, "    %4s %4s  %s%n", "in", "out", "file"));
            for (Fit.Transit t : f.transits()) {
                b.append(String.format(Locale.ROOT, "    %4d %4d  %s%n", t.in(), t.out(), t.file()));
            }
        }
        b.append('\n');
    }

    // ---- 4. test reach ----------------------------------------------------------------------

    static void tests(StringBuilder b, TestReach t) {
        b.append("TEST REACH: the production files that a test depends on, directly or through"
                + " others\n");
        if (t == null) {
            b.append("  Not computed: the project file names no tests. Add <tests glob=\"...\"/>"
                    + " to name them;\n  they stay out of the score.\n\n");
            return;
        }
        String what = t.headersOnly() ? "headers" : "files";
        b.append(String.format(Locale.ROOT, "  Reached          = %.6f %%   (%d of %d %s; %d test"
                        + " files read)%n", 100 * t.grade(), t.reached(), t.countable(), what,
                t.tests()));
        if (t.headersOnly()) {
            b.append("  Headers alone count: a C++ test includes headers, and sources are linked,"
                    + " not included.\n");
        }
        b.append("  By layer\n");
        b.append(String.format(Locale.ROOT, "    %5s %9s %7s %7s%n", "layer", "countable",
                "reached", "share"));
        for (TestReach.LayerShare l : t.byLayer()) {
            b.append(String.format(Locale.ROOT, "    %5d %9d %7d %6.1f%%%n", l.layer(),
                    l.countable(), l.reached(), 100.0 * l.reached() / l.countable()));
        }
        b.append("  Unreached ").append(what).append(" by folder\n");
        int shown = 0;
        for (TestReach.FolderShare f : t.byFolder()) {
            if (shown++ == 15) {
                b.append("    ... ").append(t.byFolder().size() - 15).append(" more folders\n");
                break;
            }
            b.append(String.format(Locale.ROOT, "    %5d of %4d  %s%n", f.unreached(),
                    f.countable(), f.folder()));
        }
        if (t.byFolder().isEmpty()) {
            b.append("    none: every ").append(what).append(" is reached.\n");
        }
        b.append("  Unreached ").append(what)
                .append(" that the most other files depend on (a test here reaches the most)\n");
        for (TestReach.Wanted w : t.wanted()) {
            b.append(String.format(Locale.ROOT, "    %6d  %s%n", w.users(), w.file()));
        }
        b.append("  MOVES: TEST (folders none of whose ").append(what).append(" is reached)\n");
        List<Move> moves = t.moves();
        if (moves.isEmpty()) {
            b.append("    none.\n");
        }
        for (Move m : moves) {
            b.append("    ").append(m.file()).append("  (").append(m.why()).append(")\n");
        }
        b.append('\n');
    }

    // ---- 5. the combined list ---------------------------------------------------------------

    static void trials(StringBuilder b, Trials t, int top) {
        b.append("MOVES THAT HELP MORE THAN ONE MEASURE (every cut and move suggested above,"
                + " tried alone)\n");
        b.append(t.columns() > Trials.COLUMNS.size()
                ? "  + improves the measure, - worsens it, . leaves it. NCCD, findings, erosion and"
                + " duplication\n  improve downward; the rest upward.\n"
                : "  + improves the measure, - worsens it, . leaves it. NCCD improves downward;"
                + " the rest upward.\n");
        b.append("  Before: ").append(grades(t.base())).append('\n');
        if (t.trials().isEmpty()) {
            b.append("  No move to try.\n");
        } else {
            StringBuilder head = new StringBuilder("  ");
            for (int c = 0; c < t.columns(); c++) {
                head.append(String.format(Locale.ROOT, "%-" + width(c) + "s ",
                        Trials.ALL_COLUMNS.get(c)));
            }
            b.append(head).append(String.format(Locale.ROOT, " %-16s %s%n", "asked by", "move"));
            int shown = 0;
            for (Trials.Trial x : t.trials()) {
                if (shown++ == Math.max(top, 20)) {
                    b.append("  ... ").append(t.trials().size() - shown + 1)
                            .append(" more in moves.csv\n");
                    break;
                }
                StringBuilder signs = new StringBuilder();
                for (int c = 0; c < t.columns(); c++) {
                    int s = Trials.sign(t.base(), x.after(), c);
                    String mark = s > 0 ? "+" : s < 0 ? "-" : ".";
                    signs.append(String.format(Locale.ROOT, "%-" + width(c) + "s ", mark));
                }
                b.append("  ").append(signs).append(' ')
                        .append(String.format(Locale.ROOT, "%-16s ",
                                String.join(",", x.askedBy())))
                        .append(x.move().label());
                if (x.addsViolation()) {
                    b.append("  [adds a layering violation]");
                }
                b.append('\n');
                b.append("          ").append(changes(t.base(), x.after(), t.columns()))
                        .append('\n');
            }
        }
        if (!t.advice().isEmpty()) {
            b.append("  Advice that cannot be tried on the model\n");
            for (Move m : t.advice()) {
                b.append("    ").append(m.label()).append("  (").append(m.measure()).append(": ")
                        .append(m.why()).append(")\n");
            }
        }
        b.append('\n');
    }

    private static int width(int column) {
        return switch (column) {
            case 0 -> 7;
            case 1 -> 5;
            case 2 -> 9;
            case 3 -> 2;
            case 4 -> 6;
            case 5 -> 5;
            case 6 -> 8;
            case 7 -> 7;
            default -> 11;
        };
    }

    /** The grades in one line. */
    static String grades(Trials.Grades g) {
        String six = String.format(Locale.ROOT, "M-score %.3f %%, NCCD %.3f, direction %s, Q %.3f,"
                        + " hidden %s, tests %s", 100 * g.mScore(), g.nccd(), pct(g.direction()),
                g.q(), pct(g.hidden()), pct(g.tests()));
        if (Double.isNaN(g.findings()) && Double.isNaN(g.erosion())
                && Double.isNaN(g.duplication())) {
            return six;
        }
        return six + String.format(Locale.ROOT, ",%n          findings %s per 1000 lines, erosion"
                        + " %s, duplication %s", Double.isNaN(g.findings()) ? "n/a"
                        : String.format(Locale.ROOT, "%.3f", g.findings()), pct(g.erosion()),
                pct(g.duplication()));
    }

    /** The grades that changed, each with its change. */
    static String changes(Trials.Grades before, Trials.Grades after, int columns) {
        StringBuilder b = new StringBuilder();
        for (int c = 0; c < columns; c++) {
            if (Trials.sign(before, after, c) == 0) {
                continue;
            }
            double d = Trials.value(after, c) - Trials.value(before, c);
            if (b.length() > 0) {
                b.append(", ");
            }
            b.append(Trials.ALL_COLUMNS.get(c)).append(' ');
            if (c == 1 || c == 3 || c == 6) {
                b.append(String.format(Locale.ROOT, "%+.3f", d));
            } else {
                b.append(String.format(Locale.ROOT, "%+.3f points", 100 * d));
            }
        }
        return b.length() == 0 ? "no measure changes" : b.toString();
    }

    private static String pct(double v) {
        return Double.isNaN(v) ? "n/a" : String.format(Locale.ROOT, "%.3f %%", 100 * v);
    }

    // ---- CSV --------------------------------------------------------------------------------

    /** One row per grade, full precision. */
    public static String measuresCsv(Measures ms, double mScore) {
        StringBuilder b = new StringBuilder("measure,grade,detail\n");
        row(b, "mscore", mScore, "fraction of 1");
        row(b, "nccd", ms.reach().nccd(), "CCD " + ms.reach().ccd() + " over "
                + ms.reach().files() + " files");
        row(b, "acd", ms.reach().acd(), "files reached on average");
        row(b, "propagation_cost", ms.reach().propagationCost(), "fraction of 1");
        row(b, "stable_direction_share", ms.direction().grade(), ms.direction().obeying() + " of "
                + ms.direction().between() + " dependencies between groups");
        row(b, "modularity_q", ms.fit().q(), ms.fit().inside() + " of " + ms.fit().edges()
                + " undirected edges inside groups");
        row(b, "hidden_share", ms.fit().hiddenShare(), "fraction of files");
        if (ms.tests() != null) {
            row(b, "test_reach", ms.tests().grade(), ms.tests().reached() + " of "
                    + ms.tests().countable() + (ms.tests().headersOnly() ? " headers" : " files"));
        }
        return b.toString();
    }

    /** One row of measures.csv: the name, the value (empty when there is none), the detail. */
    static void row(StringBuilder b, String name, double v, String detail) {
        b.append(name).append(',').append(Double.isNaN(v) ? "" : String.format(Locale.ROOT, "%.9f", v))
                .append(',').append(csv(detail)).append('\n');
    }

    /** Every move tried, in rank order, with the grades after it. */
    public static String movesCsv(Trials t) {
        StringBuilder b = new StringBuilder("rank,kind,file,target,asked_by,improved,worsened,"
                + "adds_violation,mscore,nccd,direction,q,hidden,tests"
                + (t.columns() > Trials.COLUMNS.size() ? ",findings,erosion,duplication" : "")
                + "\n");
        int rank = 0;
        for (Trials.Trial x : t.trials()) {
            b.append(++rank).append(',').append(x.move().kind()).append(',')
                    .append(csv(x.move().file())).append(',').append(csv(x.move().target()))
                    .append(',').append(csv(String.join(" ", x.askedBy()))).append(',')
                    .append(x.improved()).append(',').append(x.worsened()).append(',')
                    .append(x.addsViolation());
            for (int c = 0; c < t.columns(); c++) {
                double v = Trials.value(x.after(), c);
                b.append(',').append(Double.isNaN(v) ? "" : String.format(Locale.ROOT, "%.9f", v));
            }
            b.append('\n');
        }
        return b.toString();
    }

    private static String csv(String s) {
        return "\"" + s.replace("\"", "\"\"") + "\"";
    }
}
