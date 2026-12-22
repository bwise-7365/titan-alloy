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
 * The report sections of the four measures beside the M-score, and the table of the grades.
 * Every section has the same four parts in the same order: the grade line, the source, the
 * parts, and MOVES.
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
        b.append(reach(ms.reach()));
        b.append(direction(ms.direction(), ms.grouping()));
        b.append(fit(ms.fit(), ms.grouping()));
        b.append(tests(ms.tests()));

        if (ms.findings() != null) {
            b.append(ms.findings());
        }

        b.append(MovesWriter.text(ms.trials(), top));
        return b.toString();
    }

    // ---- 1. reach ---------------------------------------------------------------------------

    static String reach(Reach reach) {
        StringBuilder b = new StringBuilder();
        b.append("REACH: how far a change travels\n");
        b.append(String.format(Locale.ROOT, "  NCCD             = %.6f   (CCD %d over %d files;"
                        + " a tree of %d files would have %.0f)%n",
                reach.nccd(), reach.ccd(), reach.files(), reach.files(),
                Reach.treeCcd(reach.files())));
        b.append(String.format(Locale.ROOT, "  ACD              = %.3f files reached by a file on"
                + " average, counting itself%n", reach.acd()));
        b.append(String.format(Locale.ROOT, "  Propagation cost = %.6f %%   (CCD / N squared)%n",
                100 * reach.propagationCost()));
        b.append("  Levels:          ").append(reach.levels()).append(" (longest path)\n");
        b.append("  Source: Lakos, Large-Scale C++ Software Design (1996), chapter 4; propagation\n"
                + "  cost from MacCormack, Rusnak and Baldwin (2006). A file's reach is every file\n"
                + "  it depends on, directly or through others. Files in a cycle reach one another.\n");
        b.append("  Files with the largest reach (the heaviest users)\n");

        for (Reach.Count c : reach.heaviest()) {
            b.append(String.format(Locale.ROOT, "    %6d  %s%n", c.count(), c.file()));
        }

        b.append("  Files reached by the most others (the heaviest dependencies)\n");

        for (Reach.Count c : reach.mostReached()) {
            b.append(String.format(Locale.ROOT, "    %6d  %s%n", c.count(), c.file()));
        }

        b.append(cuts(reach));
        b.append('\n');

        return b.toString();
    }

    /** The moves of REACH: the dependencies whose removal lowers CCD the most. */
    private static String cuts(Reach reach) {
        StringBuilder b = new StringBuilder();
        b.append("  MOVES (one dependency cut; the ten that lower CCD the most)\n");

        if (reach.cuts().isEmpty()) {
            b.append("    none: no single dependency shortens any file's reach.\n");
        } else {
            b.append("    To take a dependency out of a header's reach: ").append(Reach.REMEDIES)
                    .append(".\n");
            b.append(String.format(Locale.ROOT, "    %9s %9s  %s%n", "CCD after", "NCCD after",
                    "cut"));
            for (Reach.Cut c : reach.cuts()) {
                b.append(String.format(Locale.ROOT, "    %9d %9.3f  %s -> %s%n", c.ccdAfter(),
                        reach.nccdOf(c.ccdAfter()), c.dep().from(), c.dep().to()));
            }
        }

        return b.toString();
    }

    // ---- 2. direction -----------------------------------------------------------------------

    static String direction(Direction direction, Grouping grouping) {
        StringBuilder b = new StringBuilder();
        b.append("DIRECTION: whether dependencies point toward stability (groups are ")
                .append(grouping.label()).append(")\n");

        if (direction.between() == 0) {
            b.append("  Stable-direction share: undefined, no dependency between groups.\n\n");
            return b.toString();
        }

        b.append(String.format(Locale.ROOT, "  Stable-direction share = %.6f %%   (%d of %d"
                        + " dependencies between groups point to a group at least as stable)%n",
                100 * direction.grade(), direction.obeying(), direction.between()));
        b.append("  Source: Martin, OO Design Quality Metrics (1994). I = Ce / (Ca + Ce), where Ca\n"
                + "  is the files outside the group that use it and Ce its files that use the outside;\n"
                + "  0 is wholly stable, 1 wholly unstable. Abstractness needs a parser and is left out.\n");
        b.append("  Groups with a dependency in or out (breaking: its dependencies to a less stable"
                + " group)\n");
        b.append(String.format(Locale.ROOT, "    %5s %5s %5s %6s %8s  %s%n", "files", "Ca", "Ce",
                "I", "breaking", "group"));

        for (Direction.Group x : direction.groups()) {
            if (x.ca() + x.ce() == 0) {
                continue;
            }
            b.append(String.format(Locale.ROOT, "    %5d %5d %5d %6.3f %8d  %s%n", x.files(),
                    x.ca(), x.ce(), x.instability(), x.breaking(), x.name()));
        }

        b.append(againstStability(direction));
        b.append(hubs(direction));
        b.append('\n');

        return b.toString();
    }

    /** The moves of DIRECTION: the dependencies that point to a less stable group. */
    private static String againstStability(Direction direction) {
        StringBuilder b = new StringBuilder();
        b.append("  MOVES (dependencies toward a less stable group, ranked by count times the"
                + " difference in I)\n");

        if (direction.violations().isEmpty()) {
            b.append("    none: every dependency between groups obeys the principle.\n");
        } else {
            b.append(String.format(Locale.ROOT, "    %5s %6s %6s  %s%n", "deps", "I from", "I to",
                    "from -> to"));
            int shown = 0;
            for (Direction.Violation v : direction.violations()) {
                if (shown++ == 10) {
                    b.append("    ... ").append(direction.violations().size() - 10)
                            .append(" more\n");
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

        return b.toString();
    }

    /** The files that many files use and that use many files. */
    private static String hubs(Direction direction) {
        StringBuilder b = new StringBuilder();
        b.append("  Hubs (fan-in and fan-out both at or above the 90th percentile and at least ")
                .append(Direction.HUB_MIN).append("): SPLIT\n");

        if (direction.hubs().isEmpty()) {
            b.append("    none.\n");
        } else {
            b.append(String.format(Locale.ROOT, "    %6s %7s  %s%n", "fan-in", "fan-out", "file"));
            for (Direction.Hub h : direction.hubs()) {
                b.append(String.format(Locale.ROOT, "    %6d %7d  %s%n", h.fanIn(), h.fanOut(),
                        h.file()));
            }
        }

        return b.toString();
    }

    // ---- 3. fit -----------------------------------------------------------------------------

    static String fit(Fit fit, Grouping grouping) {
        StringBuilder b = new StringBuilder();
        b.append("PARTITION FIT: whether the groups match the dependencies (groups are ")
                .append(grouping.label()).append(")\n");
        b.append(String.format(Locale.ROOT, "  Q                = %.6f   (%d of %d undirected"
                        + " edges stay inside a group, %.3f %%)%n", fit.q(), fit.inside(),
                        fit.edges(), 100 * fit.insideShare()));
        b.append(String.format(Locale.ROOT, "  Hidden files     = %.6f %%   (no dependency of"
                + " theirs crosses their group's boundary)%n", 100 * fit.hiddenShare()));
        b.append("  Sources: Newman and Girvan, Physical Review E 69 (2004), for Q, which is 0 for"
                + " one group\n  and 0.5 for two separate equal cliques; Bouwers, van Deursen and"
                + " Visser, ICSM 2011,\n  for the profiles: hidden, inbound (used from outside"
                + " only), outbound (uses outside\n  only), transit (both).\n");
        b.append("  Dependency profiles of the groups\n");
        b.append(String.format(Locale.ROOT, "    %5s %6s %7s %8s %7s  %s%n", "files", "hidden",
                "inbound", "outbound", "transit", "group"));

        for (Fit.Profile p : fit.profiles()) {
            b.append(String.format(Locale.ROOT, "    %5d %6d %7d %8d %7d  %s%n", p.files(),
                    p.hidden(), p.inbound(), p.outbound(), p.transit(), p.group()));
        }

        b.append(shifts(fit));
        b.append(transits(fit));
        b.append('\n');

        return b.toString();
    }

    /** The moves of PARTITION FIT: the files that belong in another group. */
    private static String shifts(Fit fit) {
        StringBuilder b = new StringBuilder();
        b.append("  MOVES (one file to the group that holds more of its neighbours; the ten that"
                + " raise Q the most)\n");

        if (fit.shifts().isEmpty()) {
            b.append("    none: no single file has more neighbours in another group.\n");
        } else {
            b.append(String.format(Locale.ROOT, "    %8s %5s %4s  %s%n", "Q after", "there", "here",
                    "move"));
            for (Fit.Shift s : fit.shifts()) {
                b.append(String.format(Locale.ROOT, "    %8.3f %5d %4d  %s -> %s%n", s.qAfter(),
                        s.there(), s.here(), s.file(), s.to()));
            }
        }

        return b.toString();
    }

    private static String transits(Fit fit) {
        StringBuilder b = new StringBuilder();
        b.append("  Transit files (used from outside their group and using outside it): SPLIT\n");

        if (fit.transits().isEmpty()) {
            b.append("    none.\n");
        } else {
            b.append(String.format(Locale.ROOT, "    %4s %4s  %s%n", "in", "out", "file"));
            for (Fit.Transit t : fit.transits()) {
                b.append(String.format(Locale.ROOT, "    %4d %4d  %s%n", t.in(), t.out(),
                        t.file()));
            }
        }

        return b.toString();
    }

    // ---- 4. test reach ----------------------------------------------------------------------

    static String tests(TestReach testReach) {
        StringBuilder b = new StringBuilder();
        b.append("TEST REACH: the production files that a test depends on, directly or through"
                + " others\n");

        if (testReach == null) {
            b.append("  Not computed: the project file names no tests. Add <tests glob=\"...\"/>"
                    + " to name them;\n  they stay out of the score.\n\n");
            return b.toString();
        }

        String what = testReach.headersOnly() ? "headers" : "files";
        b.append(String.format(Locale.ROOT, "  Reached          = %.6f %%   (%d of %d %s; %d test"
                        + " files read)%n", 100 * testReach.grade(), testReach.reached(),
                        testReach.countable(), what, testReach.tests()));

        if (testReach.headersOnly()) {
            b.append("  Headers alone count: a C++ test includes headers, and sources are linked,"
                    + " not included.\n");
        }

        b.append(byLayer(testReach));
        b.append(byFolder(testReach, what));
        b.append("  Unreached ").append(what)
                .append(" that the most other files depend on (a test here reaches the most)\n");

        for (TestReach.Wanted w : testReach.wanted()) {
            b.append(String.format(Locale.ROOT, "    %6d  %s%n", w.users(), w.file()));
        }

        b.append(testMoves(testReach, what));
        b.append('\n');

        return b.toString();
    }

    private static String byLayer(TestReach testReach) {
        StringBuilder b = new StringBuilder();
        b.append("  By layer\n");
        b.append(String.format(Locale.ROOT, "    %5s %9s %7s %7s%n", "layer", "countable",
                "reached", "share"));

        for (TestReach.LayerShare l : testReach.byLayer()) {
            b.append(String.format(Locale.ROOT, "    %5d %9d %7d %6.1f%%%n", l.layer(),
                    l.countable(), l.reached(), 100.0 * l.reached() / l.countable()));
        }

        return b.toString();
    }

    /** The folders with files that no test reaches, at most 15. */
    private static String byFolder(TestReach testReach, String what) {
        StringBuilder b = new StringBuilder();
        b.append("  Unreached ").append(what).append(" by folder\n");
        int shown = 0;

        for (TestReach.FolderShare f : testReach.byFolder()) {
            if (shown++ == 15) {
                b.append("    ... ").append(testReach.byFolder().size() - 15)
                        .append(" more folders\n");
                break;
            }
            b.append(String.format(Locale.ROOT, "    %5d of %4d  %s%n", f.unreached(),
                    f.countable(), f.folder()));
        }

        if (testReach.byFolder().isEmpty()) {
            b.append("    none: every ").append(what).append(" is reached.\n");
        }

        return b.toString();
    }

    private static String testMoves(TestReach testReach, String what) {
        StringBuilder b = new StringBuilder();
        b.append("  MOVES: TEST (folders none of whose ").append(what).append(" is reached)\n");
        List<Move> moves = testReach.moves();

        if (moves.isEmpty()) {
            b.append("    none.\n");
        }

        for (Move m : moves) {
            b.append("    ").append(m.file()).append("  (").append(m.why()).append(")\n");
        }

        return b.toString();
    }

    // ---- CSV --------------------------------------------------------------------------------

    /** One row per grade, full precision. */
    public static String measuresCsv(Measures ms, double mScore) {
        StringBuilder b = new StringBuilder("measure,grade,detail\n");
        b.append(Csv.grade("mscore", mScore, "fraction of 1"));
        b.append(Csv.grade("nccd", ms.reach().nccd(), "CCD " + ms.reach().ccd() + " over "
                + ms.reach().files() + " files"));
        b.append(Csv.grade("acd", ms.reach().acd(), "files reached on average"));
        b.append(Csv.grade("propagation_cost", ms.reach().propagationCost(), "fraction of 1"));
        b.append(Csv.grade("stable_direction_share", ms.direction().grade(),
                ms.direction().obeying() + " of "
                + ms.direction().between() + " dependencies between groups"));
        b.append(Csv.grade("modularity_q", ms.fit().q(), ms.fit().inside() + " of "
                + ms.fit().edges()
                + " undirected edges inside groups"));
        b.append(Csv.grade("hidden_share", ms.fit().hiddenShare(), "fraction of files"));

        if (ms.tests() != null) {
            b.append(Csv.grade("test_reach", ms.tests().grade(), ms.tests().reached() + " of "
                    + ms.tests().countable() + (ms.tests().headersOnly() ? " headers" : " files")));
        }

        return b.toString();
    }
}
