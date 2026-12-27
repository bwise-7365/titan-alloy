package aji.io;

import aji.model.SystemModel;
import aji.score.ModuleScore;
import aji.score.Result;
import aji.shape.Provenance;
import aji.slop.grades.Calibration;
import aji.slop.grades.Origin;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * The report section ORIGIN, the share of the code written with an AI tool, and the tables of
 * the origin and of the calibration.
 */
public final class OriginWriter {

    private OriginWriter() {
    }

    /**
     * The source of a calibration that stands for the estimate of {@link
     * aji.slop.grades.Evidence}.
     */
    public static final String EVIDENCE = "evidence";

    /**
     * What the section is written from.
     *
     * @param score the M-score's result, for the modules
     * @param top   the number of modules listed
     */
    public record Input(Origin origin, Calibration calibration, Provenance provenance,
                        SystemModel model, Result score, int top) {
    }

    public static String text(Input in) {
        StringBuilder b = new StringBuilder();
        Origin origin = in.origin();
        Origin.Counts counts = origin.total();
        b.append("ORIGIN: how much of the code was written with an AI tool\n");
        b.append(String.format(Locale.ROOT, "  AI-written share = %s to %s   (of %d code lines in"
                        + " %d production files)%n", Format.percent(counts.low()),
                        Format.percent(counts.high()), counts.code(), origin.files().size()));
        b.append(String.format(Locale.ROOT, "    recorded as AI-written   %8d lines%n",
                counts.aiRecorded()));
        b.append(String.format(Locale.ROOT, "    a person's by the date   %8d lines%n",
                counts.personRecorded()));
        b.append(String.format(Locale.ROOT, "    estimated as AI-written  %8d lines%n",
                counts.aiEstimated()));
        b.append(String.format(Locale.ROOT, "    estimated as a person's  %8d lines%n",
                counts.personEstimated()));
        b.append(String.format(Locale.ROOT, "    unknown                  %8d lines%n",
                counts.unknown()));
        b.append("  Source: ").append(in.provenance().source()).append(".\n");

        for (String note : in.provenance().notes()) {
            b.append("    ").append(note).append('\n');
        }

        if (in.provenance().conflicts() > 0) {
            b.append("    ").append(in.provenance().conflicts()).append(" lines come from a commit"
                    + " that is marked as AI-written and precedes the adoption date;\n"
                    + "    the mark decides, and they count as AI-written.\n");
        }

        b.append("  The lower end counts the lines recorded or estimated as AI-written; the upper\n"
                + "  end adds the unknown lines. ");
        b.append(estimate(origin, in.calibration()));
        b.append(judged(origin));
        b.append(tried(origin));

        if (origin.tests().code() > 0) {
            b.append(String.format(Locale.ROOT, "  The test files, which the share leaves out:"
                            + " %s to %s of %d code lines.%n", Format.percent(origin.tests().low()),
                    Format.percent(origin.tests().high()), origin.tests().code()));
        }

        b.append("  This measure describes the code and suggests no move.\n");
        b.append(byLayer(in, origin));
        b.append(byModule(in, origin));
        b.append('\n');

        return b.toString();
    }

    /** How the lines without a record were judged. */
    private static String estimate(Origin origin, Calibration calibration) {
        if (!origin.calibrated() && origin.tried() != null) {
            return "No rule has a weight, so no function\n  is judged.\n";
        }

        if (!origin.calibrated()) {
            return "No rule has a weight yet, so every line without a\n  record is unknown.\n";
        }

        if (calibration.source().equals(EVIDENCE)) {
            return "The estimate judges each function\n  by how it is written and by what the"
                    + " rules find in it; see ESTIMATE below.\n";
        }

        if (calibration.source().isEmpty()) {
            return "The estimate weighs each rule as calibration.csv states.\n";
        }

        return "The estimate weighs each rule as\n  " + calibration.source()
                + " states; calibration.csv repeats those weights.\n";
    }

    /** What the estimate says of the functions whose author is recorded. */
    private static String judged(Origin origin) {
        StringBuilder b = new StringBuilder();
        Origin.Judged judged = origin.judged();

        if (!origin.calibrated() || judged.aiFunctions() + judged.personFunctions() == 0) {
            return b.toString();
        }

        b.append("  The estimate tried on the functions whose author is recorded (a function is"
                + " AI-written,\n  or a person's, when the greater part of its code lines is"
                + " recorded so; the record plays\n  no part in the verdict)\n");
        b.append("                                             functions  judged AI-written"
                + "  judged a person's  not judged\n");
        b.append(String.format(Locale.ROOT, "    recorded as AI-written   functions  %9d  %17d"
                        + "  %17d  %10d%n", judged.aiFunctions(), judged.aiFunctionsAsAi(),
                judged.aiFunctionsAsPerson(),
                judged.aiFunctions() - judged.aiFunctionsAsAi() - judged.aiFunctionsAsPerson()));
        b.append(String.format(Locale.ROOT, "                             code lines %9d  %17d"
                        + "  %17d  %10d%n", judged.aiLines(), judged.aiLinesAsAi(),
                judged.aiLinesAsPerson(),
                judged.aiLines() - judged.aiLinesAsAi() - judged.aiLinesAsPerson()));
        b.append(String.format(Locale.ROOT, "    a person's by the date   functions  %9d  %17d"
                        + "  %17d  %10d%n", judged.personFunctions(), judged.personFunctionsAsAi(),
                judged.personFunctionsAsPerson(),
                judged.personFunctions() - judged.personFunctionsAsAi()
                        - judged.personFunctionsAsPerson()));
        b.append(String.format(Locale.ROOT, "                             code lines %9d  %17d"
                        + "  %17d  %10d%n", judged.personLines(), judged.personLinesAsAi(),
                judged.personLinesAsPerson(),
                judged.personLines() - judged.personLinesAsAi() - judged.personLinesAsPerson()));

        if (judged.personFunctions() > 0) {
            b.append(String.format(Locale.ROOT, "  False positives: %s of a person's functions,"
                            + " with %s of their code lines, are judged AI-written.%n",
                    Format.percent(judged.functionFalsePositiveRate()),
                    Format.percent(judged.falsePositiveRate())));
        }

        if (judged.aiFunctions() > 0) {
            b.append(String.format(Locale.ROOT, "  Found: %s of the functions recorded as"
                            + " AI-written, with %s of their code lines, are judged so.%n",
                    Format.percent(judged.functionFoundRate()),
                    Format.percent(judged.foundRate())));
        }

        return b.toString();
    }

    /** What the verdicts of commits and functions together say of the recorded lines. */
    private static String tried(Origin origin) {
        StringBuilder b = new StringBuilder();
        Origin.Tried tried = origin.tried();

        if (tried == null) {
            return b.toString();
        }

        b.append("  A commit that is judged gives its verdict to all its lines, before the"
                + " function's; see\n  ESTIMATE below. Commits and functions together, tried on"
                + " the code lines whose author is\n  recorded (a recorded commit is judged with"
                + " its own lines left out of the references)\n");
        b.append("                              code lines  judged AI-written  judged a person's"
                + "  not judged\n");
        b.append(String.format(Locale.ROOT, "    recorded as AI-written    %10d  %17d  %17d"
                        + "  %10d%n", tried.aiLines(), tried.aiAsAi(), tried.aiAsPerson(),
                tried.aiLines() - tried.aiAsAi() - tried.aiAsPerson()));
        b.append(String.format(Locale.ROOT, "    a person's by the date    %10d  %17d  %17d"
                        + "  %10d%n", tried.personLines(), tried.personAsAi(),
                        tried.personAsPerson(),
                tried.personLines() - tried.personAsAi() - tried.personAsPerson()));

        if (tried.personLines() > 0) {
            b.append(String.format(Locale.ROOT, "  False positives, commits and functions: %s of"
                    + " a person's code lines are judged AI-written.%n",
                    Format.percent(tried.falsePositiveRate())));
        }

        if (tried.aiLines() > 0) {
            b.append(String.format(Locale.ROOT, "  Found, commits and functions: %s of the code"
                    + " lines recorded as AI-written are judged so.%n",
                    Format.percent(tried.foundRate())));
        }

        return b.toString();
    }

    private static String byLayer(Input in, Origin origin) {
        StringBuilder b = new StringBuilder();
        b.append("  By layer\n");
        b.append("     layer  code lines    AI-written share\n");
        in.model().filesByLayer().forEach((layer, files) -> {
            Origin.Counts k = origin.of(files);
            b.append(String.format(Locale.ROOT, "    %6d  %10d    %s to %s%n", layer, k.code(),
                    Format.percent(k.low()), Format.percent(k.high())));
        });

        return b.toString();
    }

    /** The modules that lose the most M-score points, with who wrote them. */
    private static String byModule(Input in, Origin origin) {
        StringBuilder b = new StringBuilder();
        List<ModuleScore> modules = new ArrayList<>(in.score().modules());
        modules.sort(Comparator.comparingDouble(ModuleScore::lost).reversed());
        b.append("  The modules that lose the most M-score points\n");
        b.append("    points lost  code lines    AI-written share      module\n");

        for (ModuleScore m : modules.subList(0, Math.min(in.top(), modules.size()))) {
            Origin.Counts k = origin.of(m.module().files());
            b.append(String.format(Locale.ROOT, "    %11.3f  %10d    %s to %s  %s%n",
                    100 * m.lost(), k.code(), Format.percent(k.low()), Format.percent(k.high()),
                    m.module().label()));
        }

        return b.toString();
    }

    // ---- the tables -------------------------------------------------------------------------

    /** One row for each production file: its code lines by who wrote them. */
    public static String originCsv(Origin origin) {
        StringBuilder b = new StringBuilder("file,code_lines,ai_recorded,person_recorded,"
                + "ai_estimated,person_estimated,unknown\n");

        for (Origin.FileRow r : origin.files()) {
            Origin.Counts c = r.counts();
            b.append(Csv.cell(r.file())).append(',').append(c.code()).append(',')
                    .append(c.aiRecorded())
                    .append(',').append(c.personRecorded()).append(',').append(c.aiEstimated())
                    .append(',').append(c.personEstimated()).append(',').append(c.unknown())
                    .append('\n');
        }

        return b.toString();
    }

    /** One row for each rule that ran: its rate in the two kinds of labeled lines. */
    public static String calibrationCsv(Calibration calibration) {
        StringBuilder b = new StringBuilder("rule,in_ai_lines,in_person_lines,in_other_lines,"
                + "per_1000_ai_lines,per_1000_person_lines,weight\n");
        b.append(String.format(Locale.ROOT, "(non-blank lines),%d,%d,%d,,,%n",
                calibration.aiLines(), calibration.personLines(), calibration.otherLines()));

        for (Calibration.Row r : calibration.rows()) {
            b.append(r.rule()).append(',').append(r.inAi()).append(',').append(r.inPerson())
                    .append(',').append(r.inOther()).append(',').append(rate(r.ratePer1000Ai()))
                    .append(',').append(rate(r.ratePer1000Person())).append(',')
                    .append(String.format(Locale.ROOT, "%.6f", r.weight())).append('\n');
        }

        return b.toString();
    }

    /** The rows that the origin adds to measures.csv. */
    static String measuresRows(Origin origin) {
        StringBuilder b = new StringBuilder();
        Origin.Counts counts = origin.total();
        b.append(Csv.grade("ai_share_low", counts.low(), "recorded or estimated as AI-written, of "
                + counts.code() + " code lines"));
        b.append(Csv.grade("ai_share_high", counts.high(), "the same and the unknown lines"));
        Origin.Judged judged = origin.judged();

        if (origin.calibrated() && judged.personFunctions() > 0) {
            b.append(Csv.grade("ai_false_positive_rate", judged.falsePositiveRate(),
                    judged.personLinesAsAi()
                    + " of " + judged.personLines() + " code lines of a person's functions are"
                    + " judged AI-written (" + judged.personFunctionsAsAi() + " of "
                    + judged.personFunctions() + " functions)"));
        }

        if (origin.calibrated() && judged.aiFunctions() > 0) {
            b.append(Csv.grade("ai_found_rate", judged.foundRate(), judged.aiLinesAsAi() + " of "
                    + judged.aiLines()
                    + " code lines of functions recorded as AI-written are judged so ("
                    + judged.aiFunctionsAsAi() + " of " + judged.aiFunctions() + " functions)"));
        }

        Origin.Tried tried = origin.tried();

        if (tried != null && tried.personLines() > 0) {
            b.append(Csv.grade("ai_false_positive_rate_with_commits", tried.falsePositiveRate(),
                    tried.personAsAi() + " of " + tried.personLines()
                    + " code lines of a person are"
                            + " judged AI-written, by commit or by function"));
        }

        if (tried != null && tried.aiLines() > 0) {
            b.append(Csv.grade("ai_found_rate_with_commits", tried.foundRate(), tried.aiAsAi()
                    + " of " + tried.aiLines() + " code lines recorded as AI-written are judged"
                    + " so, by commit or by function"));
        }

        return b.toString();
    }

    private static String rate(double v) {
        return Double.isNaN(v) ? "" : String.format(Locale.ROOT, "%.6f", v);
    }
}
