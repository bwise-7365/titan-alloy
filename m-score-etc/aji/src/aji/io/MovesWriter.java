package aji.io;

import aji.measure.Move;
import aji.moves.Trials;

import java.util.Locale;

/** The report section of the combined list of moves, each tried alone, and its table. */
public final class MovesWriter {

    /** The widths of the columns of the signs, in the order of {@link Trials#ALL_COLUMNS}. */
    private static final int[] WIDTHS = {7, 5, 9, 2, 6, 5, 8, 7, 11};

    private MovesWriter() {
    }

    static String text(Trials trials, int top) {
        StringBuilder b = new StringBuilder();
        b.append("MOVES THAT HELP MORE THAN ONE MEASURE (every cut and move suggested above,"
                + " tried alone)\n");
        b.append("  + improves the measure, - worsens it, . leaves it. ");

        if (trials.columns() > Trials.COLUMNS.size()) {
            b.append("NCCD, findings, erosion and duplication\n  improve downward; the rest"
                    + " upward.\n");
        } else {
            b.append("NCCD improves downward; the rest upward.\n");
        }

        b.append("  Before: ").append(grades(trials.base())).append('\n');

        if (trials.trials().isEmpty()) {
            b.append("  No move to try.\n");
        } else {
            b.append(table(trials, top));
        }

        if (!trials.advice().isEmpty()) {
            b.append("  Advice that cannot be tried on the model\n");
            for (Move m : trials.advice()) {
                b.append("    ").append(m.label()).append("  (").append(m.measure()).append(": ")
                        .append(m.why()).append(")\n");
            }
        }

        b.append('\n');

        return b.toString();
    }

    /** One line of signs and one of changes for each move, the best first. */
    private static String table(Trials trials, int top) {
        StringBuilder b = new StringBuilder();
        StringBuilder head = new StringBuilder("  ");

        for (int c = 0; c < trials.columns(); c++) {
            head.append(String.format(Locale.ROOT, "%-" + WIDTHS[c] + "s ",
                    Trials.ALL_COLUMNS.get(c)));
        }

        b.append(head).append(String.format(Locale.ROOT, " %-16s %s%n", "asked by", "move"));
        int shown = 0;

        for (Trials.Trial trial : trials.trials()) {
            if (shown++ == Math.max(top, 20)) {
                b.append("  ... ").append(trials.trials().size() - shown + 1)
                        .append(" more in moves.csv\n");
                break;
            }
            b.append("  ").append(signs(trials, trial)).append(' ')
                    .append(String.format(Locale.ROOT, "%-16s ",
                            String.join(",", trial.askedBy())))
                    .append(trial.move().label());
            if (trial.addsViolation()) {
                b.append("  [adds a layering violation]");
            }
            b.append('\n');
            b.append("          ").append(changes(trials.base(), trial.after(), trials.columns()))
                    .append('\n');
        }

        return b.toString();
    }

    /** Whether a move improves, worsens or leaves each measure, one sign in each column. */
    private static String signs(Trials trials, Trials.Trial trial) {
        StringBuilder signs = new StringBuilder();

        for (int c = 0; c < trials.columns(); c++) {
            int s = Trials.sign(trials.base(), trial.after(), c);
            String mark;

            if (s > 0) {
                mark = "+";
            } else if (s < 0) {
                mark = "-";
            } else {
                mark = ".";
            }

            signs.append(String.format(Locale.ROOT, "%-" + WIDTHS[c] + "s ", mark));
        }

        return signs.toString();
    }

    /** The grades in one line. */
    static String grades(Trials.Grades grades) {
        String six = String.format(Locale.ROOT, "M-score %.3f %%, NCCD %.3f, direction %s, Q %.3f,"
                        + " hidden %s, tests %s", 100 * grades.mScore(), grades.nccd(),
                        pct(grades.direction()),
                grades.q(), pct(grades.hidden()), pct(grades.tests()));

        if (Double.isNaN(grades.findings()) && Double.isNaN(grades.erosion())
                && Double.isNaN(grades.duplication())) {
            return six;
        }

        String findings = "n/a";

        if (!Double.isNaN(grades.findings())) {
            findings = String.format(Locale.ROOT, "%.3f", grades.findings());
        }

        return six + String.format(Locale.ROOT, ",%n          findings %s per 1000 lines, erosion"
                + " %s, duplication %s", findings, pct(grades.erosion()),
                pct(grades.duplication()));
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

    /** Every move tried, in rank order, with the grades after it. */
    public static String movesCsv(Trials trials) {
        StringBuilder b = new StringBuilder("rank,kind,file,target,asked_by,improved,worsened,"
                + "adds_violation,mscore,nccd,direction,q,hidden,tests"
                + (trials.columns() > Trials.COLUMNS.size() ? ",findings,erosion,duplication" : "")
                + "\n");
        int rank = 0;

        for (Trials.Trial trial : trials.trials()) {
            b.append(++rank).append(',').append(trial.move().kind()).append(',')
                   .append(Csv.cell(trial.move().file())).append(',')
                    .append(Csv.cell(trial.move().target()))
                    .append(',').append(Csv.cell(String.join(" ", trial.askedBy()))).append(',')
                    .append(trial.improved()).append(',').append(trial.worsened()).append(',')
                    .append(trial.addsViolation());
            for (int c = 0; c < trials.columns(); c++) {
                double v = Trials.value(trial.after(), c);
                b.append(',').append(Csv.number(v));
            }
            b.append('\n');
        }

        return b.toString();
    }
}
