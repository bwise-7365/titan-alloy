package aji.io;

import aji.model.SystemModel;
import aji.moves.FixTrials;
import aji.score.Result;
import aji.shape.Corpus;
import aji.shape.Provenance;
import aji.shape.SourceFile;
import aji.slop.Finding;
import aji.slop.Findings;
import aji.slop.Fix;
import aji.slop.Rules;
import aji.slop.grades.Calibration;
import aji.slop.grades.Origin;
import aji.slop.grades.Slop;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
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

    /**
     * Everything the sections are written from.
     *
     * @param trials     the findings after the trial of every patch, with the outcomes
     * @param origin     the share of AI-written code, or null when no provenance was asked for
     * @param score      the M-score's result, for the modules
     * @param top        the number of rows in a ranked list
     * @param implemented the number of rules that are written
     * @param notes      what the report says of how C++ was read and compiled
     */
    public record Input(Corpus corpus, FixTrials.Result trials, Slop slop, Origin origin,
                        Calibration calibration, Provenance provenance, SystemModel model,
                        Result score, int top, int implemented, List<String> notes) {

        public Findings findings() {
            return trials.findings();
        }
    }

    // ---- FINDINGS ---------------------------------------------------------------------------

    public static String text(Input in) {
        StringBuilder b = new StringBuilder();
        b.append(findings(in));

        if (in.origin() != null) {
            b.append(OriginWriter.text(new OriginWriter.Input(in.origin(), in.calibration(),
                    in.provenance(), in.model(), in.score(), in.top())));
        }

        return b.toString();
    }

    private static String findings(Input in) {
        StringBuilder b = new StringBuilder();
        Slop slop = in.slop();
        b.append(grades(in, slop));
        in.notes().forEach(n -> b.append("  ").append(n).append('\n'));
        b.append(byRule(slop));

        for (String off : in.findings().switchedOff()) {
            b.append("  Switched off: ").append(off).append('\n');
        }

        if (in.findings().suppressed() > 0) {
            b.append("  Suppressed by aji:ignore comments: ").append(in.findings().suppressed())
                    .append('\n');
        }

        if (slop.inTests() > 0) {
            b.append("  Findings in test files, outside the density: ").append(slop.inTests())
                    .append('\n');
        }

        b.append(byLayer(in));
        b.append(byFile(slop, in.top()));
        b.append(eroded(slop, in.top()));
        b.append(fixes(in));
        b.append('\n');

        return b.toString();
    }

    /** The three grades, where they come from, and what was read. */
    private static String grades(Input in, Slop slop) {
        StringBuilder b = new StringBuilder();
        Slop.Totals totals = slop.totals();
        int count = slop.byRule().stream().mapToInt(Slop.RuleCount::count).sum();
        b.append("FINDINGS: what the rules find in the text, and three grades of it\n");
        b.append(String.format(Locale.ROOT,
                "  Finding density  = %s weighted findings per 1000 code"
                        + " lines   (%d findings in %.0f code lines)%n", number(totals.density()),
                        count, totals.codeLines()));
        b.append(String.format(Locale.ROOT, "  Erosion          = %s   (mass %.1f of %.1f, in %d of"
                        + " %d functions)%n", Format.percent(totals.erosion()),
                        totals.erodedMass(), totals.mass(),
                slop.eroded().size(), slop.functions()));
        b.append(String.format(Locale.ROOT, "  Duplication      = %s   (%.0f of %.0f code lines"
                        + " inside a duplicate)%n", Format.percent(totals.duplication()),
                        totals.duplicateLines(), totals.codeLines()));
        b.append("  Source: the rules of PLAN-slop.md, with tiers and caps after aislop; erosion\n"
                + "  from Orlanski et al., SlopCodeBench (2026): the mass of a function is its\n"
                + "  cyclomatic complexity times the square root of its code lines, and erosion is\n"
                + "  the share of mass in functions of complexity above 10. All three are lower\n"
                + "  when better, and all three cover the production files.\n");
        b.append(String.format(Locale.ROOT, "  Read: %d production files and %d test files; %d"
                        + " generated or vendored files left out;%n  %d files whose functions were"
                        + " not found.%n", slop.production(), slop.tests(), slop.outOfScope(),
                        slop.noUnits()));
        int planned = Rules.table().size();
        b.append("  Rules: ").append(in.implemented()).append(" of the ").append(planned)
                .append(" planned are implemented; ").append(in.findings().ran().size())
                .append(" ran.\n");

        return b.toString();
    }

    private static String byRule(Slop slop) {
        StringBuilder b = new StringBuilder();

        if (!slop.byRule().isEmpty()) {
            b.append("  Findings by rule (weight before the cap, and what counts after it)\n");
            b.append("     count  weight  counts  rule\n");
            for (Slop.RuleCount r : slop.byRule()) {
                b.append(String.format(Locale.ROOT, "    %6d  %6.2f  %6.2f  %s: %s%n", r.count(),
                        r.weighted(), r.counted(), r.info().id(), r.info().title()));
            }
        }

        return b.toString();
    }

    /** The files with the most findings, by the weight of the findings. */
    private static String byFile(Slop slop, int top) {
        StringBuilder b = new StringBuilder();
        List<Slop.FileCount> most = new ArrayList<>(slop.files());
        most.removeIf(f -> f.findings() == 0);
        most.sort(Comparator.comparingDouble(Slop.FileCount::weighted).reversed()
                .thenComparing(Slop.FileCount::file));

        if (!most.isEmpty()) {
            b.append("  Files with the most findings\n");
            for (Slop.FileCount f : most.subList(0, Math.min(top, most.size()))) {
                b.append(String.format(Locale.ROOT, "    %6d  %6.2f  %s%n", f.findings(),
                        f.weighted(), f.file()));
            }
        }

        return b.toString();
    }

    private static String eroded(Slop slop, int top) {
        StringBuilder b = new StringBuilder();
        b.append("  Functions of complexity above ").append(Slop.COMPLEX)
                .append(", heaviest first\n");

        if (slop.eroded().isEmpty()) {
            b.append("    none.\n");
        } else {
            b.append("        mass  complexity  lines  function\n");
            for (Slop.Eroded e : slop.eroded().subList(0, Math.min(top, slop.eroded().size()))) {
                b.append(String.format(Locale.ROOT, "    %8.1f  %10d  %5d  %s, line %d of %s%n",
                        e.mass(), e.complexity(), e.codeLines(), e.function(), e.line(), e.file()));
            }
            if (slop.eroded().size() > top) {
                b.append("    ... ").append(slop.eroded().size() - top).append(" more\n");
            }
        }

        return b.toString();
    }

    private static String byLayer(Input in) {
        StringBuilder b = new StringBuilder();
        Map<String, Integer> layerOf = in.model().layerOf();
        Map<Integer, double[]> rows = new TreeMap<>();      // Files, lines, findings, eroded, mass

        for (Slop.FileCount f : in.slop().files()) {
            double[] r = rows.computeIfAbsent(layerOf.getOrDefault(f.file(), 0),
                    k -> new double[5]);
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

        return b.toString();
    }

    private static String fixes(Input in) {
        StringBuilder b = new StringBuilder();
        FixTrials.Result trials = in.trials();
        long moves = in.findings().found().stream()
                .filter(x -> x.fix().kind() == Fix.Kind.MOVE).count();
        long advice = in.findings().found().stream()
                .filter(x -> x.fix().kind() == Fix.Kind.ADVICE).count();
        b.append(String.format(Locale.ROOT, "  MOVES (the fixes: %d patches proved safe, %d patches"
                        + " that passed their trial,%n  %d moves in the combined list below, %d"
                        + " pieces of advice)%n", trials.count(FixTrials.Status.PROVED_SAFE),
                trials.count(FixTrials.Status.PASSED), moves, advice));
        b.append(compiled(trials));

        if (in.findings().found().isEmpty()) {
            b.append("    none: no rule reported a finding.\n");
            return b.toString();
        }

        Map<Finding, FixTrials.Outcome> outcome = new IdentityHashMap<>();
        trials.outcomes().forEach(o -> outcome.put(o.found().finding(), o));
        int shown = 0;

        for (Findings.Found found : in.findings().found()) {
            if (shown++ == in.top()) {
                b.append("    ... ").append(in.findings().found().size() - in.top())
                        .append(" more in findings.csv and fixes.csv\n");
                break;
            }
            Finding f = found.finding();
            b.append("    ").append(f.file()).append(':').append(f.fromLine()).append("  ")
                    .append(f.rule()).append(": ").append(f.why()).append('\n');
            b.append("        ").append(kind(found, outcome.get(f))).append(": ")
                    .append(found.fix().advice()).append('\n');
        }

        return b.toString();
    }

    /** What compiling the C++ patches showed, or "" when none was compiled. */
    private static String compiled(FixTrials.Result trials) {
        long same = trials.count(FixTrials.Status.SAME_CODE);
        long other = trials.count(FixTrials.Status.COMPILED);
        long faulty = trials.count(FixTrials.Status.FAULTY);

        if (same + other + faulty == 0) {
            return "";
        }

        StringBuilder b = new StringBuilder();
        b.append(String.format(Locale.ROOT, "  Compiled: %d patches that leave the machine code"
                + " the same, %d that may change it.%n", same, other));
        trials.outcomes().stream().filter(o -> o.status() == FixTrials.Status.FAULTY)
                .forEach(o -> b.append("  FAULT OF AJI, patch withheld: ")
                        .append(o.found().finding().rule()).append(" at ")
                        .append(o.found().finding().file()).append(':')
                        .append(o.found().finding().fromLine()).append(": ").append(o.note())
                        .append('\n'));
        return b.toString();
    }

    private static String kind(Findings.Found found, FixTrials.Outcome o) {
        if (found.fix().kind() == Fix.Kind.PATCH) {
            switch (o == null ? FixTrials.Status.PASSED : o.status()) {
                case PROVED_SAFE:
                    return "patch, proved safe";
                case SAME_CODE:
                    return "patch, compiled to the same machine code";
                case COMPILED:
                    return "patch, compiled";
                default:
                    return "patch, not compiled";
            }
        }

        return found.fix().kind() == Fix.Kind.MOVE ? "move" : "advice";
    }

    private static String number(double v) {
        return Double.isNaN(v) ? "n/a" : String.format(Locale.ROOT, "%.6f", v);
    }

    /** One row for each finding. */
    public static String findingsCsv(Input in) {
        StringBuilder b = new StringBuilder(
                "rule,file,from_line,to_line,function,strength,written_by,why\n");

        for (Findings.Found found : in.findings().found()) {
            Finding finding = found.finding();
            byte label = in.provenance().label(finding.file(), finding.fromLine());
            b.append(finding.rule()).append(',').append(Csv.cell(finding.file())).append(',')
                    .append(finding.fromLine())
                   .append(',').append(finding.toLine()).append(',')
                    .append(Csv.cell(finding.function())).append(',')
                    .append(String.format(Locale.ROOT, "%.3f", finding.strength())).append(',')
                    .append(Provenance.word(label, ""))
                    .append(',').append(Csv.cell(finding.why())).append('\n');
        }

        return b.toString();
    }

    /** One row for each fix, in the order of the findings. */
    public static String fixesCsv(Input in) {
        Map<Finding, FixTrials.Outcome> outcome = new IdentityHashMap<>();
        in.trials().outcomes().forEach(o -> outcome.put(o.found().finding(), o));
        StringBuilder b = new StringBuilder(
                "rule,file,from_line,kind,trial,advice,checked,left_to_the_reader\n");

        for (Findings.Found found : in.findings().found()) {
            FixTrials.Outcome o = outcome.get(found.finding());
            b.append(found.finding().rule()).append(',').append(Csv.cell(found.finding().file()))
                    .append(',')
                   .append(found.finding().fromLine()).append(',').append(found.fix().kind())
                    .append(',')
                    .append(Csv.cell(o == null ? "" : o.status() + ": " + o.note())).append(',')
                    .append(Csv.cell(found.fix().advice())).append(',')
                    .append(Csv.cell(String.join("; ", found.fix().checked()))).append(',')
                    .append(Csv.cell(String.join("; ", found.fix().unchecked()))).append('\n');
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
        Map<String, Set<FixTrials.Status>> statuses = new TreeMap<>();
        Map<String, Set<String>> left = new TreeMap<>();

        for (Findings.Found found : in.findings().found()) {
            if (found.fix().kind() != Fix.Kind.PATCH) {
                continue;
            }
            left.computeIfAbsent(found.finding().rule(), k -> new LinkedHashSet<>())
                    .addAll(found.fix().unchecked());
            edits.computeIfAbsent(found.finding().rule(), k -> new LinkedHashMap<>())
                    .computeIfAbsent(found.finding().file(), k -> new ArrayList<>())
                    .addAll(found.fix().edits());
            FixTrials.Outcome o = outcome.get(found.finding());
            statuses.computeIfAbsent(found.finding().rule(), k -> new HashSet<>())
                    .add(o == null ? FixTrials.Status.PASSED : o.status());
        }

        Map<String, String> out = new LinkedHashMap<>();
        edits.forEach((rule, files) -> {
            StringBuilder b = new StringBuilder();
            b.append("# Fixes of the rule ").append(rule).append(", written by aji. aji applied"
                    + " none of them.\n");

            b.append(howTried(statuses.get(rule)));

            if (!statuses.get(rule).equals(Set.of(FixTrials.Status.PROVED_SAFE))) {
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

    /** The lines of a patch file that say how its patches were tried. */
    private static String howTried(Set<FixTrials.Status> statuses) {
        if (statuses.equals(Set.of(FixTrials.Status.PROVED_SAFE))) {
            return "# Every patch here changes comments or spacing alone: the code tokens are\n"
                    + "# the same before and after.\n";
        }

        if (statuses.contains(FixTrials.Status.PASSED)) {
            return "# These patches change code. They were checked on tokens and NOT COMPILED:\n"
                    + "# build the project and run its tests after applying any of them.\n";
        }

        if (statuses.contains(FixTrials.Status.COMPILED)) {
            return "# These patches change code. The project compiles with all of them in place, but\n"
                    + "# they may change what it does: run its tests after applying any of them.\n";
        }

        return "# These patches change code. The project was compiled with all of them in place, and\n"
                + "# the machine code is the same as before, but for the text of code that a macro such\n"
                + "# as assert stores. A template that nothing uses gives no machine code, so there only\n"
                + "# its syntax is checked.\n";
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

        for (Findings.Found found : in.findings().found()) {
            if (found.fix().kind() == Fix.Kind.PATCH) {
                continue;
            }
            Finding finding = found.finding();
            if (!finding.file().equals(file)) {
                file = finding.file();
                b.append("## ").append(file).append("\n\n");
            }
            listed++;
            b.append("- **").append(finding.rule()).append("**, line ").append(finding.fromLine())
                    .append(finding.function().isEmpty() ? "" : ", in `" + finding.function() + "`")
                    .append(": ").append(finding.why()).append('\n');
            b.append("  Fix: ").append(found.fix().advice()).append('\n');
            if (!found.fix().unchecked().isEmpty()) {
                b.append("  Check first: ").append(String.join("; ", found.fix().unchecked()))
                        .append('\n');
            }
            SourceFile source = in.corpus().get(finding.file());
            b.append("\n  ```\n");
            for (int l = Math.max(1, finding.fromLine() - 3);
                 l <= Math.min(source.shape().lines(), finding.fromLine() + 3); l++) {
                String mark = l == finding.fromLine() ? ">" : " ";
                b.append(String.format(Locale.ROOT, "  %s %4d | %s%n", mark, l, source.line(l)));
            }
            b.append("  ```\n");
            if (!found.fix().sketch().isEmpty()) {
                b.append("\n  A sketch of the change:\n\n  ```\n");
                found.fix().sketch().lines().forEach(s -> b.append("  ").append(s).append('\n'));
                b.append("  ```\n");
            }
            b.append('\n');
        }

        if (listed == 0) {
            b.append("None.\n");
        }

        return b.toString();
    }

    /** The rows that the findings and the origin add to measures.csv. */
    public static String measuresRows(Input in) {
        StringBuilder b = new StringBuilder();
        Slop.Totals totals = in.slop().totals();
        b.append(Csv.grade("finding_density", totals.density(),
                "weighted findings per 1000 code lines"));
        b.append(Csv.grade("erosion", totals.erosion(), in.slop().eroded().size() + " of "
                + in.slop().functions()
                + " functions above complexity " + Slop.COMPLEX));
        b.append(Csv.grade("duplication", totals.duplication(), "fraction of code lines"));

        if (in.origin() != null) {
            b.append(OriginWriter.measuresRows(in.origin()));
        }

        return b.toString();
    }
}
