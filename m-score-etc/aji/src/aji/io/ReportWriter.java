package aji.io;

import aji.diagnose.Diagnosis;
import aji.model.Dep;
import aji.model.Module;
import aji.model.Params;
import aji.score.ModuleScore;
import aji.score.Result;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Formats a {@link Result} as a plain-text report and as a CSV table of modules.
 * Tables show three decimals; the headline numbers show six, for exact comparison.
 */
public final class ReportWriter {

    private ReportWriter() {
    }

    /**
     * Everything the report needs.
     *
     * @param main        the result under the chosen parameters
     * @param variants    the same system under the four combinations of the open choices
     * @param source      the input file, as given
     * @param language    "Java", "C++" or null for a hand-made model
     * @param layering    "declared", "derived" or "given"
     * @param dropped     files left out because no declared layer matched them
     * @param notes       remarks from dependency extraction
     * @param derivedOnly the same files with derived layers, or null
     * @param top         how many modules to list
     * @param explained   what joins the modules that lose the most; may be empty
     * @param measures    the sections on the four measures beside the M-score and on the moves
     *                    tried, or null when only the M-score was asked for
     */
    public record Input(Result main, List<Result> variants, String source, String language,
                        String layering, List<String> dropped, List<String> notes,
                        Result derivedOnly, int top, List<Diagnosis> explained,
                        String measures) {

        public Input(Result main, List<Result> variants, String source, String language,
                     String layering, List<String> dropped, List<String> notes,
                     Result derivedOnly, int top, List<Diagnosis> explained) {
            this(main, variants, source, language, layering, dropped, notes, derivedOnly, top,
                    explained, null);
        }
    }

    public static String text(Input in) {
        Result result = in.main();
        StringBuilder b = new StringBuilder();
        b.append("aji: modularity report for ").append(result.model().name()).append('\n');
        b.append("Input: ").append(in.source()).append("\n\n");

        b.append(input(in, result));
        b.append(result(in, result));
        b.append(losses(result));
        b.append(layers(result));
        b.append(modules(result, in.top()));

        if (!in.explained().isEmpty()) {
            b.append(ExplanationWriter.text(in.explained())).append('\n');
        }

        if (in.measures() != null) {
            b.append(in.measures());
        }

        b.append(violations(result));
        b.append(leftOut(in.dropped()));
        return b.toString();
    }

    private static String input(Input in, Result result) {
        StringBuilder b = new StringBuilder();
        b.append("INPUT\n");

        if (in.language() != null) {
            b.append("  Language:      ").append(in.language()).append('\n');
        }

        b.append("  Files:         ").append(result.model().files().size()).append('\n');

        if (!in.dropped().isEmpty()) {
            b.append("  Left out:      ").append(in.dropped().size())
                    .append(" files that match no declared layer").append('\n');
        }

        b.append("  Dependencies:  ").append(result.model().deps().size())
                .append(" distinct ordered file pairs\n");
        b.append("  Layers:        ").append(result.layerCount()).append(", ").append(in.layering())
                .append('\n');

        for (String note : in.notes()) {
            b.append("  Note: ").append(note).append('\n');
        }

        b.append('\n');

        return b.toString();
    }

    /** The score, and the score under the other readings of the definition. */
    private static String result(Input in, Result result) {
        StringBuilder b = new StringBuilder();
        b.append("RESULT\n");
        b.append("  M-score          = ").append(pct6(result.mScore())).append(" %   (")
                .append(result.params().label()).append(")\n");
        b.append("  Propagation cost = ").append(pct6(result.propagationCost())).append(" %\n");

        if (in.measures() != null) {
            b.append("  The other measures (reach, direction, partition fit, test reach) follow"
                    + " the explanation.\n");
        }

        b.append('\n');
        b.append("  The published definition leaves two choices open. The score under each:\n");
        b.append("                  lower=ALL  lower=ADJACENT\n");

        for (Params.CrossCount c : Params.CrossCount.values()) {
            b.append(String.format(Locale.ROOT, "    cross=%-6s", c));
            for (Params.LowerScope l : Params.LowerScope.values()) {
                double v = in.variants().stream()
                        .filter(x -> x.params().cross() == c && x.params().lower() == l)
                        .mapToDouble(Result::mScore).findFirst().orElse(Double.NaN);
                b.append(String.format(Locale.ROOT, "%11s", Format.points(v)));
            }
            b.append('\n');
        }

        if (in.derivedOnly() != null) {
            b.append("\n  Same files with layers derived from the dependencies instead: ")
                    .append(Format.points(in.derivedOnly().mScore())).append(" % (")
                    .append(in.derivedOnly().layerCount()).append(" layers, ")
                    .append(in.derivedOnly().modules().size()).append(" modules).\n")
                 .append("  That reading is lenient: every dependency then crosses layers, so the\n")
                    .append("  only modules larger than one file are dependency cycles.\n");
        }

        b.append('\n');

        return b.toString();
    }

    private static String losses(Result result) {
        StringBuilder b = new StringBuilder();
        b.append("WHERE THE SCORE IS LOST (percentage points; the three add up to 100 - M-score)\n");
        b.append(String.format(Locale.ROOT, "  %-44s%9s%n", "Module size (SP)",
                Format.points(result.sizeLoss())));
        b.append(String.format(Locale.ROOT, "  %-44s%9s%n",
                "Dependencies from lower layers (CLDDP)", Format.points(result.crossLoss())));
        b.append(String.format(Locale.ROOT, "  %-44s%9s%n", "Dependencies inside modules (IMCP)",
                Format.points(result.innerLoss())));
        b.append('\n');

        return b.toString();
    }

    private static String layers(Result result) {
        StringBuilder b = new StringBuilder();
        b.append("LAYERS (1 is the top, the most depended upon)\n");
        b.append(String.format(Locale.ROOT, "  %5s %6s  %-24s %6s %8s %8s%n",
                "rank", "given", "name", "files", "modules", "largest"));
        Map<Integer, List<ModuleScore>> byRank = new HashMap<>();
        result.modules().forEach(ms -> byRank.computeIfAbsent(ms.module().layer(),
                k -> new ArrayList<>())
                .add(ms));

        for (int rank = 1; rank <= result.layerCount(); rank++) {
            List<ModuleScore> ms = byRank.getOrDefault(rank, List.of());
            int given = result.declaredLayers().get(rank - 1);
            int files = ms.stream().mapToInt(x -> x.module().size()).sum();
            int largest = ms.stream().mapToInt(x -> x.module().size()).max().orElse(0);
            String name = result.model().layerNames().getOrDefault(given, "");
            b.append(String.format(Locale.ROOT, "  %5d %6d  %-24s %6d %8d %8d%n",
                    rank, given, Format.clip(name, 24), files, ms.size(), largest));
        }

        b.append('\n');

        return b.toString();
    }

    /** The modules that lose the most, the costliest first. */
    private static String modules(Result result, int top) {
        StringBuilder b = new StringBuilder();
        List<ModuleScore> ranked = new ArrayList<>(result.modules());
        ranked.sort(ModuleScore.BY_LOSS);
        int shown = Math.min(top, ranked.size());
        b.append("MODULES THAT LOSE THE MOST (").append(shown).append(" of ")
                .append(ranked.size()).append("; lost and contrib in percentage points)\n");
        b.append(String.format(Locale.ROOT, "  %8s %5s %6s %6s %6s %6s %8s  %s%n",
                "lost", "layer", "files", "SP", "CLDDP", "IMCP", "contrib", "module"));

        for (int k = 0; k < shown; k++) {
            ModuleScore ms = ranked.get(k);
            Module m = ms.module();
            b.append(String.format(Locale.ROOT, "  %8s %5d %6d %6.3f %6.3f %6.3f %8s  %s%n",
                    Format.points(ms.lost()), m.layer(), m.size(), ms.sp(), ms.clddp(), ms.imcp(),
                    Format.points(ms.contribution()), m.label()));
        }

        b.append('\n');

        return b.toString();
    }

    /** The upward dependencies, at most 100 of them. */
    private static String violations(Result result) {
        StringBuilder b = new StringBuilder();
        List<Dep> up = result.edges().upward();
        b.append("LAYERING VIOLATIONS (upward dependencies, left out of the score): ")
                .append(up.size()).append('\n');
        Map<String, Integer> rankOf = new HashMap<>();
        result.modules().forEach(ms -> ms.module().files().forEach(f -> rankOf.put(f,
                ms.module().layer())));
        int limit = Math.min(up.size(), 100);

        for (int k = 0; k < limit; k++) {
            Dep d = up.get(k);
            b.append("  ").append(d.from()).append(" -> ").append(d.to()).append("   (layer ")
                    .append(rankOf.get(d.from())).append(" -> ").append(rankOf.get(d.to()))
                    .append(")\n");
        }

        if (up.size() > limit) {
            b.append("  ... ").append(up.size() - limit).append(" more\n");
        }

        return b.toString();
    }

    private static String leftOut(List<String> dropped) {
        StringBuilder b = new StringBuilder();

        if (!dropped.isEmpty()) {
            b.append("\nFILES LEFT OUT (no declared layer matched): ").append(dropped.size())
                    .append('\n');
            dropped.stream().limit(40).forEach(f -> b.append("  ").append(f).append('\n'));
            if (dropped.size() > 40) {
                b.append("  ... ").append(dropped.size() - 40).append(" more\n");
            }
        }

        return b.toString();
    }

    /** One row per module, full precision, for spreadsheets and trend tracking. */
    public static String modulesCsv(Result result) {
        StringBuilder b = new StringBuilder();
        b.append("layer_rank,layer_given,files,lower_deps,lower_files,internal_deps,"
                + "sp,clddp,imcp,weight,contribution,lost,size_loss,cross_loss,inner_loss,module,first_file\n");

        for (ModuleScore ms : result.modules()) {
            Module module = ms.module();
            b.append(module.layer()).append(',').append(result.declaredLayers()
                    .get(module.layer() - 1)).append(',')
                    .append(module.size()).append(',').append(ms.lowerDeps()).append(',')
                    .append(ms.lowerFiles()).append(',').append(ms.internalDeps()).append(',')
                    .append(num(ms.sp())).append(',').append(num(ms.clddp())).append(',')
                    .append(num(ms.imcp())).append(',').append(num(ms.weight())).append(',')
                    .append(num(ms.contribution())).append(',').append(num(ms.lost())).append(',')
                    .append(num(ms.sizeLoss())).append(',').append(num(ms.crossLoss())).append(',')
                   .append(num(ms.innerLoss())).append(',').append(Csv.cell(module.label()))
                    .append(',')
                    .append(Csv.cell(module.files().get(0))).append('\n');
        }

        return b.toString();
    }

    private static String pct6(double v) {
        return String.format(Locale.ROOT, "%.6f", 100 * v);
    }

    private static String num(double v) {
        return String.format(Locale.ROOT, "%.9f", v);
    }
}
