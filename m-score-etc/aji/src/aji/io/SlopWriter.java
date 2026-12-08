package aji.io;

import aji.model.SystemModel;
import aji.moves.FixTrials;
import aji.score.ModuleScore;
import aji.score.Result;
import aji.shape.Corpus;
import aji.shape.Provenance;
import aji.shape.SourceFile;
import aji.slop.Calibration;
import aji.slop.Finding;
import aji.slop.Findings;
import aji.slop.Fix;
import aji.slop.Origin;
import aji.slop.Rulebook;
import aji.slop.Rules;
import aji.slop.Slop;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * The report sections FINDINGS and ORIGIN, and the files that go with them: the tables of
 * findings and fixes, one patch file for each rule, the brief for a person or a coding agent,
 * and the tables of the origin and of the calibration.
 */
public final class SlopWriter {

    private SlopWriter() {
    }

    /** The source of a calibration that stands for the estimate of {@link aji.slop.Evidence}. */
    public static final String EVIDENCE = "evidence";

    /**
     * Everything the sections are written from.
     *
     * @param trials     the findings after the trial of every patch, with the outcomes
     * @param origin     the share of AI-written code, or null when no provenance was asked for
     * @param score      the M-score's result, for the modules
     * @param top        the number of rows in a ranked list
     */
    public record Input(Corpus corpus, FixTrials.Result trials, Slop slop, Origin origin,
                        Calibration calibration, Provenance provenance, SystemModel model,
                        Result score, int top) {

        Findings findings() {
            return trials.findings();
        }
    }

    // ---- FINDINGS ---------------------------------------------------------------------------

    public static String text(Input in) {
        StringBuilder b = new StringBuilder();
        findings(b, in);
        if (in.origin() != null) {
            origin(b, in);
        }
        return b.toString();
    }

    private static void findings(StringBuilder b, Input in) {
        Slop s = in.slop();
        Slop.Totals t = s.totals();
        int count = s.byRule().stream().mapToInt(Slop.RuleCount::count).sum();
        b.append("FINDINGS: what the rules find in the text, and three grades of it\n");
        b.append(String.format(Locale.ROOT, "  Finding density  = %s weighted findings per 1000 code"
                        + " lines   (%d findings in %.0f code lines)%n", number(t.density()), count,
                t.codeLines()));
        b.append(String.format(Locale.ROOT, "  Erosion          = %s   (mass %.1f of %.1f, in %d of"
                        + " %d functions)%n", percent(t.erosion()), t.erodedMass(), t.mass(),
                s.eroded().size(), s.functions()));
        b.append(String.format(Locale.ROOT, "  Duplication      = %s   (%.0f of %.0f code lines"
                        + " inside a duplicate)%n", percent(t.duplication()), t.duplicateLines(),
                t.codeLines()));
        b.append("  Source: the rules of PLAN-slop.md, with tiers and caps after aislop; erosion\n"
                + "  from Orlanski et al., SlopCodeBench (2026): the mass of a function is its\n"
                + "  cyclomatic complexity times the square root of its code lines, and erosion is\n"
                + "  the share of mass in functions of complexity above 10. All three are lower\n"
                + "  when better, and all three cover the production files.\n");
        b.append(String.format(Locale.ROOT, "  Read: %d production files and %d test files; %d"
                        + " generated or vendored files left out;%n  %d files whose functions were"
                        + " not found.%n", s.production(), s.tests(), s.outOfScope(), s.noUnits()));
        int planned = Rules.table().size();
        b.append("  Rules: ").append(Rulebook.implemented().size()).append(" of the ").append(planned)
                .append(" planned are implemented; ").append(in.findings().ran().size())
                .append(" ran.\n");
        if (!s.byRule().isEmpty()) {
            b.append("  Findings by rule (weight before the cap, and what counts after it)\n");
            b.append("     count  weight  counts  rule\n");
            for (Slop.RuleCount r : s.byRule()) {
                b.append(String.format(Locale.ROOT, "    %6d  %6.2f  %6.2f  %s: %s%n", r.count(),
                        r.weighted(), r.counted(), r.info().id(), r.info().title()));
            }
        }
        for (String off : in.findings().switchedOff()) {
            b.append("  Switched off: ").append(off).append('\n');
        }
        if (in.findings().suppressed() > 0) {
            b.append("  Suppressed by aji:ignore comments: ").append(in.findings().suppressed())
                    .append('\n');
        }
        if (s.inTests() > 0) {
            b.append("  Findings in test files, outside the density: ").append(s.inTests())
                    .append('\n');
        }
        byLayer(b, in);
        List<Slop.FileCount> most = new ArrayList<>(s.files());
        most.removeIf(f -> f.findings() == 0);
        most.sort(Comparator.comparingDouble(Slop.FileCount::weighted).reversed()
                .thenComparing(Slop.FileCount::file));
        if (!most.isEmpty()) {
            b.append("  Files with the most findings\n");
            for (Slop.FileCount f : most.subList(0, Math.min(in.top(), most.size()))) {
                b.append(String.format(Locale.ROOT, "    %6d  %6.2f  %s%n", f.findings(),
                        f.weighted(), f.file()));
            }
        }
        b.append("  Functions of complexity above ").append(Slop.COMPLEX)
                .append(", heaviest first\n");
        if (s.eroded().isEmpty()) {
            b.append("    none.\n");
        } else {
            b.append("        mass  complexity  lines  function\n");
            for (Slop.Eroded e : s.eroded().subList(0, Math.min(in.top(), s.eroded().size()))) {
                b.append(String.format(Locale.ROOT, "    %8.1f  %10d  %5d  %s, line %d of %s%n",
                        e.mass(), e.complexity(), e.codeLines(), e.function(), e.line(), e.file()));
            }
            if (s.eroded().size() > in.top()) {
                b.append("    ... ").append(s.eroded().size() - in.top()).append(" more\n");
            }
        }
        fixes(b, in);
        b.append('\n');
    }

    private static void byLayer(StringBuilder b, Input in) {
        Map<String, Integer> layerOf = in.model().layerOf();
        Map<Integer, double[]> rows = new TreeMap<>();      // files, lines, findings, eroded, mass
        for (Slop.FileCount f : in.slop().files()) {
            double[] r = rows.computeIfAbsent(layerOf.getOrDefault(f.file(), 0), k -> new double[5]);
            r[0]++;
            r[1] += f.codeLines();
            r[2] += f.findings();
            r[3] += f.erodedMass();
            r[4] += f.mass();
        }
        b.append("  By layer\n");
        b.append("     layer  files  code lines  findings    erosion\n");
        rows.forEach((layer, r) -> b.append(String.format(Locale.ROOT,
                "    %6d  %5.0f  %10.0f  %8.0f  %9s%n", layer, r[0], r[1], r[2],
                r[4] > 0 ? String.format(Locale.ROOT, "%.3f %%", 100 * r[3] / r[4]) : "n/a")));
    }

    private static void fixes(StringBuilder b, Input in) {
        FixTrials.Result t = in.trials();
        long moves = in.findings().found().stream()
                .filter(x -> x.fix().kind() == Fix.Kind.MOVE).count();
        long advice = in.findings().found().stream()
                .filter(x -> x.fix().kind() == Fix.Kind.ADVICE).count();
        b.append(String.format(Locale.ROOT, "  MOVES (the fixes: %d patches proved safe, %d patches"
                        + " that passed their trial,%n  %d moves in the combined list below, %d"
                        + " pieces of advice)%n", t.count(FixTrials.Status.PROVED_SAFE),
                t.count(FixTrials.Status.PASSED), moves, advice));
        if (in.findings().found().isEmpty()) {
            b.append("    none: no rule reported a finding.\n");
            return;
        }
        Map<Finding, FixTrials.Outcome> outcome = new IdentityHashMap<>();
        t.outcomes().forEach(o -> outcome.put(o.found().finding(), o));
        int shown = 0;
        for (Findings.Found x : in.findings().found()) {
            if (shown++ == in.top()) {
                b.append("    ... ").append(in.findings().found().size() - in.top())
                        .append(" more in findings.csv and fixes.csv\n");
                break;
            }
            Finding f = x.finding();
            b.append("    ").append(f.file()).append(':').append(f.fromLine()).append("  ")
                    .append(f.rule()).append(": ").append(f.why()).append('\n');
            b.append("        ").append(kind(x, outcome.get(f))).append(": ")
                    .append(x.fix().advice()).append('\n');
        }
    }

    private static String kind(Findings.Found x, FixTrials.Outcome o) {
        if (x.fix().kind() == Fix.Kind.PATCH) {
            return o != null && o.status() == FixTrials.Status.PROVED_SAFE
                    ? "patch, proved safe" : "patch, not compiled";
        }
        return x.fix().kind() == Fix.Kind.MOVE ? "move" : "advice";
    }

    // ---- ORIGIN -----------------------------------------------------------------------------

    /** What the estimate says of the functions whose author is recorded. */
    private static void judged(StringBuilder b, Origin o) {
        Origin.Judged j = o.judged();
        if (!o.calibrated() || j.aiFunctions() + j.personFunctions() == 0) {
            return;
        }
        b.append("  The estimate tried on the functions whose author is recorded (a function is"
                + " AI-written,\n  or a person's, when the greater part of its code lines is"
                + " recorded so; the record plays\n  no part in the verdict)\n");
        b.append("                                             functions  judged AI-written"
                + "  judged a person's  not judged\n");
        b.append(String.format(Locale.ROOT, "    recorded as AI-written   functions  %9d  %17d"
                        + "  %17d  %10d%n", j.aiFunctions(), j.aiFunctionsAsAi(),
                j.aiFunctionsAsPerson(),
                j.aiFunctions() - j.aiFunctionsAsAi() - j.aiFunctionsAsPerson()));
        b.append(String.format(Locale.ROOT, "                             code lines %9d  %17d"
                        + "  %17d  %10d%n", j.aiLines(), j.aiLinesAsAi(), j.aiLinesAsPerson(),
                j.aiLines() - j.aiLinesAsAi() - j.aiLinesAsPerson()));
        b.append(String.format(Locale.ROOT, "    a person's by the date   functions  %9d  %17d"
                        + "  %17d  %10d%n", j.personFunctions(), j.personFunctionsAsAi(),
                j.personFunctionsAsPerson(),
                j.personFunctions() - j.personFunctionsAsAi() - j.personFunctionsAsPerson()));
        b.append(String.format(Locale.ROOT, "                             code lines %9d  %17d"
                        + "  %17d  %10d%n", j.personLines(), j.personLinesAsAi(),
                j.personLinesAsPerson(),
                j.personLines() - j.personLinesAsAi() - j.personLinesAsPerson()));
        if (j.personFunctions() > 0) {
            b.append(String.format(Locale.ROOT, "  False positives: %s of a person's functions,"
                            + " with %s of their code lines, are judged AI-written.%n",
                    percent(j.functionFalsePositiveRate()), percent(j.falsePositiveRate())));
        }
        if (j.aiFunctions() > 0) {
            b.append(String.format(Locale.ROOT, "  Found: %s of the functions recorded as"
                            + " AI-written, with %s of their code lines, are judged so.%n",
                    percent(j.functionFoundRate()), percent(j.foundRate())));
        }
    }

    /** What the verdicts of commits and functions together say of the recorded lines. */
    private static void tried(StringBuilder b, Origin o) {
        Origin.Tried t = o.tried();
        if (t == null) {
            return;
        }
        b.append("  A commit that is judged gives its verdict to all its lines, before the"
                + " function's; see\n  ESTIMATE below. Commits and functions together, tried on"
                + " the code lines whose author is\n  recorded (a recorded commit is judged with"
                + " its own lines left out of the references)\n");
        b.append("                              code lines  judged AI-written  judged a person's"
                + "  not judged\n");
        b.append(String.format(Locale.ROOT, "    recorded as AI-written    %10d  %17d  %17d"
                        + "  %10d%n", t.aiLines(), t.aiAsAi(), t.aiAsPerson(),
                t.aiLines() - t.aiAsAi() - t.aiAsPerson()));
        b.append(String.format(Locale.ROOT, "    a person's by the date    %10d  %17d  %17d"
                        + "  %10d%n", t.personLines(), t.personAsAi(), t.personAsPerson(),
                t.personLines() - t.personAsAi() - t.personAsPerson()));
        if (t.personLines() > 0) {
            b.append(String.format(Locale.ROOT, "  False positives, commits and functions: %s of"
                    + " a person's code lines are judged AI-written.%n",
                    percent(t.falsePositiveRate())));
        }
        if (t.aiLines() > 0) {
            b.append(String.format(Locale.ROOT, "  Found, commits and functions: %s of the code"
                    + " lines recorded as AI-written are judged so.%n", percent(t.foundRate())));
        }
    }

    private static void origin(StringBuilder b, Input in) {
        Origin o = in.origin();
        Origin.Counts c = o.total();
        b.append("ORIGIN: how much of the code was written with an AI tool\n");
        b.append(String.format(Locale.ROOT, "  AI-written share = %s to %s   (of %d code lines in"
                        + " %d production files)%n", percent(c.low()), percent(c.high()), c.code(),
                o.files().size()));
        b.append(String.format(Locale.ROOT, "    recorded as AI-written   %8d lines%n",
                c.aiRecorded()));
        b.append(String.format(Locale.ROOT, "    a person's by the date   %8d lines%n",
                c.personRecorded()));
        b.append(String.format(Locale.ROOT, "    estimated as AI-written  %8d lines%n",
                c.aiEstimated()));
        b.append(String.format(Locale.ROOT, "    estimated as a person's  %8d lines%n",
                c.personEstimated()));
        b.append(String.format(Locale.ROOT, "    unknown                  %8d lines%n",
                c.unknown()));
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
        b.append(!o.calibrated() && o.tried() != null
                ? "No rule has a weight, so no function\n  is judged.\n"
                : !o.calibrated()
                ? "No rule has a weight yet, so every line without a\n  record is unknown.\n"
                : in.calibration().source().equals(EVIDENCE)
                ? "The estimate judges each function\n  by how it is written and by what the"
                + " rules find in it; see ESTIMATE below.\n"
                : in.calibration().source().isEmpty()
                ? "The estimate weighs each rule as calibration.csv states.\n"
                : "The estimate weighs each rule as\n  " + in.calibration().source()
                + " states; calibration.csv repeats those weights.\n");
        judged(b, o);
        tried(b, o);
        if (o.tests().code() > 0) {
            b.append(String.format(Locale.ROOT, "  The test files, which the share leaves out:"
                            + " %s to %s of %d code lines.%n", percent(o.tests().low()),
                    percent(o.tests().high()), o.tests().code()));
        }
        b.append("  This measure describes the code and suggests no move.\n");
        b.append("  By layer\n");
        b.append("     layer  code lines    AI-written share\n");
        in.model().filesByLayer().forEach((layer, files) -> {
            Origin.Counts k = o.of(files);
            b.append(String.format(Locale.ROOT, "    %6d  %10d    %s to %s%n", layer, k.code(),
                    percent(k.low()), percent(k.high())));
        });
        List<ModuleScore> modules = new ArrayList<>(in.score().modules());
        modules.sort(Comparator.comparingDouble(ModuleScore::lost).reversed());
        b.append("  The modules that lose the most M-score points\n");
        b.append("    points lost  code lines    AI-written share      module\n");
        for (ModuleScore m : modules.subList(0, Math.min(in.top(), modules.size()))) {
            Origin.Counts k = o.of(m.module().files());
            b.append(String.format(Locale.ROOT, "    %11.3f  %10d    %s to %s  %s%n",
                    100 * m.lost(), k.code(), percent(k.low()), percent(k.high()),
                    m.module().label()));
        }
        b.append('\n');
    }

    private static String number(double v) {
        return Double.isNaN(v) ? "n/a" : String.format(Locale.ROOT, "%.6f", v);
    }

    private static String percent(double v) {
        return Double.isNaN(v) ? "n/a" : String.format(Locale.ROOT, "%.6f %%", 100 * v);
    }

    // ---- the tables -------------------------------------------------------------------------

    /** One row for each finding. */
    public static String findingsCsv(Input in) {
        StringBuilder b = new StringBuilder(
                "rule,file,from_line,to_line,function,strength,written_by,why\n");
        for (Findings.Found x : in.findings().found()) {
            Finding f = x.finding();
            byte label = in.provenance().label(f.file(), f.fromLine());
            b.append(f.rule()).append(',').append(csv(f.file())).append(',').append(f.fromLine())
                    .append(',').append(f.toLine()).append(',').append(csv(f.function())).append(',')
                    .append(String.format(Locale.ROOT, "%.3f", f.strength())).append(',')
                    .append(label == Provenance.AI ? "ai" : label == Provenance.PERSON ? "person" : "")
                    .append(',').append(csv(f.why())).append('\n');
        }
        return b.toString();
    }

    /** One row for each fix, in the order of the findings. */
    public static String fixesCsv(Input in) {
        Map<Finding, FixTrials.Outcome> outcome = new IdentityHashMap<>();
        in.trials().outcomes().forEach(o -> outcome.put(o.found().finding(), o));
        StringBuilder b = new StringBuilder(
                "rule,file,from_line,kind,trial,advice,checked,left_to_the_reader\n");
        for (Findings.Found x : in.findings().found()) {
            FixTrials.Outcome o = outcome.get(x.finding());
            b.append(x.finding().rule()).append(',').append(csv(x.finding().file())).append(',')
                    .append(x.finding().fromLine()).append(',').append(x.fix().kind()).append(',')
                    .append(csv(o == null ? "" : o.status() + ": " + o.note())).append(',')
                    .append(csv(x.fix().advice())).append(',')
                    .append(csv(String.join("; ", x.fix().checked()))).append(',')
                    .append(csv(String.join("; ", x.fix().unchecked()))).append('\n');
        }
        return b.toString();
    }

    /**
     * The patches, one text for each rule, keyed by the rule's identifier. The patches of one
     * rule to one file are one diff of that file, so they can be applied together.
     */
    public static Map<String, String> patches(Input in) {
        Map<Finding, FixTrials.Outcome> outcome = new IdentityHashMap<>();
        in.trials().outcomes().forEach(o -> outcome.put(o.found().finding(), o));
        Map<String, Map<String, List<Fix.Edit>>> edits = new TreeMap<>();
        Map<String, Boolean> allSafe = new TreeMap<>();
        Map<String, Set<String>> left = new TreeMap<>();
        for (Findings.Found x : in.findings().found()) {
            if (x.fix().kind() != Fix.Kind.PATCH) {
                continue;
            }
            left.computeIfAbsent(x.finding().rule(), k -> new LinkedHashSet<>())
                    .addAll(x.fix().unchecked());
            edits.computeIfAbsent(x.finding().rule(), k -> new LinkedHashMap<>())
                    .computeIfAbsent(x.finding().file(), k -> new ArrayList<>())
                    .addAll(x.fix().edits());
            FixTrials.Outcome o = outcome.get(x.finding());
            allSafe.merge(x.finding().rule(), o != null
                    && o.status() == FixTrials.Status.PROVED_SAFE, Boolean::logicalAnd);
        }
        Map<String, String> out = new LinkedHashMap<>();
        edits.forEach((rule, files) -> {
            StringBuilder b = new StringBuilder();
            b.append("# Fixes of the rule ").append(rule).append(", written by aji. aji applied"
                    + " none of them.\n");
            b.append(allSafe.get(rule)
                    ? "# Every patch here changes comments or spacing alone: the code tokens are\n"
                    + "# the same before and after.\n"
                    : "# These patches change code. They were checked on tokens and NOT COMPILED:\n"
                    + "# build the project and run its tests after applying any of them.\n");
            if (!allSafe.get(rule)) {
                left.get(rule).forEach(item -> b.append("# Left to the reader: ").append(item)
                        .append('\n'));
            }
            b.append("# Apply from the project root with: git apply ").append(rule)
                    .append(".patch\n");
            files.forEach((file, list) -> {
                SourceFile f = in.corpus().get(file);
                try {
                    b.append(UnifiedDiff.of(file, f.text(), list));
                } catch (IllegalArgumentException ex) {
                    b.append("# ").append(file).append(": two patches of this rule overlap; see"
                            + " fixes.csv\n");
                }
            });
            out.put(rule, b.toString());
        });
        return out;
    }

    /** The findings that need judgment, for a person or a coding agent to work from. */
    public static String brief(Input in) {
        StringBuilder b = new StringBuilder();
        b.append("# Findings that need judgment\n\n");
        b.append("aji found the following and could not fix them by a patch. For each one, make"
                + " the smallest change that resolves it.\n\n");
        b.append("- Do not change a public interface or the expectation of a test unless the"
                + " finding requires it.\n");
        b.append("- Do not delete a test.\n");
        b.append("- If a finding looks wrong, leave the code alone and say so.\n");
        b.append("- Build the project and run its tests afterwards, then run aji again: it is"
                + " the check on the result.\n\n");
        String file = "";
        int listed = 0;
        for (Findings.Found x : in.findings().found()) {
            if (x.fix().kind() == Fix.Kind.PATCH) {
                continue;
            }
            Finding f = x.finding();
            if (!f.file().equals(file)) {
                file = f.file();
                b.append("## ").append(file).append("\n\n");
            }
            listed++;
            b.append("- **").append(f.rule()).append("**, line ").append(f.fromLine())
                    .append(f.function().isEmpty() ? "" : ", in `" + f.function() + "`")
                    .append(": ").append(f.why()).append('\n');
            b.append("  Fix: ").append(x.fix().advice()).append('\n');
            if (!x.fix().unchecked().isEmpty()) {
                b.append("  Check first: ").append(String.join("; ", x.fix().unchecked()))
                        .append('\n');
            }
            SourceFile source = in.corpus().get(f.file());
            b.append("\n  ```\n");
            for (int l = Math.max(1, f.fromLine() - 3);
                 l <= Math.min(source.shape().lines(), f.fromLine() + 3); l++) {
                b.append(String.format(Locale.ROOT, "  %s %4d | %s%n", l == f.fromLine() ? ">" : " ",
                        l, source.line(l)));
            }
            b.append("  ```\n");
            if (!x.fix().sketch().isEmpty()) {
                b.append("\n  A sketch of the change:\n\n  ```\n");
                x.fix().sketch().lines().forEach(s -> b.append("  ").append(s).append('\n'));
                b.append("  ```\n");
            }
            b.append('\n');
        }
        if (listed == 0) {
            b.append("None.\n");
        }
        return b.toString();
    }

    /** One row for each production file: its code lines by who wrote them. */
    public static String originCsv(Input in) {
        StringBuilder b = new StringBuilder("file,code_lines,ai_recorded,person_recorded,"
                + "ai_estimated,person_estimated,unknown\n");
        for (Origin.FileRow r : in.origin().files()) {
            Origin.Counts c = r.counts();
            b.append(csv(r.file())).append(',').append(c.code()).append(',').append(c.aiRecorded())
                    .append(',').append(c.personRecorded()).append(',').append(c.aiEstimated())
                    .append(',').append(c.personEstimated()).append(',').append(c.unknown())
                    .append('\n');
        }
        return b.toString();
    }

    /** One row for each rule that ran: its rate in the two kinds of labelled lines. */
    public static String calibrationCsv(Input in) {
        Calibration c = in.calibration();
        StringBuilder b = new StringBuilder("rule,in_ai_lines,in_person_lines,in_other_lines,"
                + "per_1000_ai_lines,per_1000_person_lines,weight\n");
        b.append(String.format(Locale.ROOT, "(non-blank lines),%d,%d,%d,,,%n", c.aiLines(),
                c.personLines(), c.otherLines()));
        for (Calibration.Row r : c.rows()) {
            b.append(r.rule()).append(',').append(r.inAi()).append(',').append(r.inPerson())
                    .append(',').append(r.inOther()).append(',').append(rate(r.ratePer1000Ai()))
                    .append(',').append(rate(r.ratePer1000Person())).append(',')
                    .append(String.format(Locale.ROOT, "%.6f", r.weight())).append('\n');
        }
        return b.toString();
    }

    /** The rows that the findings and the origin add to measures.csv. */
    public static String measuresRows(Input in) {
        StringBuilder b = new StringBuilder();
        Slop.Totals t = in.slop().totals();
        MeasureWriter.row(b, "finding_density", t.density(), "weighted findings per 1000 code lines");
        MeasureWriter.row(b, "erosion", t.erosion(), in.slop().eroded().size() + " of " + in.slop().functions()
                + " functions above complexity " + Slop.COMPLEX);
        MeasureWriter.row(b, "duplication", t.duplication(), "fraction of code lines");
        if (in.origin() != null) {
            Origin.Counts c = in.origin().total();
            MeasureWriter.row(b, "ai_share_low", c.low(), "recorded or estimated as AI-written, of "
                    + c.code() + " code lines");
            MeasureWriter.row(b, "ai_share_high", c.high(), "the same and the unknown lines");
            Origin.Judged j = in.origin().judged();
            if (in.origin().calibrated() && j.personFunctions() > 0) {
                MeasureWriter.row(b, "ai_false_positive_rate", j.falsePositiveRate(), j.personLinesAsAi()
                        + " of " + j.personLines() + " code lines of a person's functions are"
                        + " judged AI-written (" + j.personFunctionsAsAi() + " of "
                        + j.personFunctions() + " functions)");
            }
            if (in.origin().calibrated() && j.aiFunctions() > 0) {
                MeasureWriter.row(b, "ai_found_rate", j.foundRate(), j.aiLinesAsAi() + " of " + j.aiLines()
                        + " code lines of functions recorded as AI-written are judged so ("
                        + j.aiFunctionsAsAi() + " of " + j.aiFunctions() + " functions)");
            }
            Origin.Tried tried = in.origin().tried();
            if (tried != null && tried.personLines() > 0) {
                MeasureWriter.row(b, "ai_false_positive_rate_with_commits", tried.falsePositiveRate(),
                        tried.personAsAi() + " of " + tried.personLines() + " code lines of a person are"
                                + " judged AI-written, by commit or by function");
            }
            if (tried != null && tried.aiLines() > 0) {
                MeasureWriter.row(b, "ai_found_rate_with_commits", tried.foundRate(), tried.aiAsAi()
                        + " of " + tried.aiLines() + " code lines recorded as AI-written are judged"
                        + " so, by commit or by function");
            }
        }
        return b.toString();
    }

    private static String rate(double v) {
        return Double.isNaN(v) ? "" : String.format(Locale.ROOT, "%.6f", v);
    }

    private static String csv(String s) {
        return "\"" + s.replace("\"", "\"\"") + "\"";
    }
}
