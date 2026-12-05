package aji.app;

import aji.diagnose.Diagnosis;
import aji.extract.Extractor;
import aji.graph.Graphs;
import aji.io.MeasureWriter;
import aji.io.ReportWriter;
import aji.io.XmlFiles;
import aji.measure.Direction;
import aji.measure.Fit;
import aji.measure.Grouping;
import aji.measure.Move;
import aji.measure.Reach;
import aji.measure.TestReach;
import aji.model.Params;
import aji.model.SystemModel;
import aji.moves.Trials;
import aji.score.MScore;
import aji.score.Result;
import aji.slop.Slop;
import aji.spec.Language;
import aji.spec.ProjectSpec;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * aji: an approximate M-score evaluator for Java and C++ code.
 *
 * <pre>
 * aji INPUT.xml [--cross PAIRS|FILES] [--lower ALL|ADJACENT] [--upward EXCLUDE|FAIL]
 *               [--layers declared|derived] [--out DIR] [--top K] [--explain K] [--quiet]
 *               [--findings off|report|fixes] [--rule ID[,ID]] [--provenance none|git|FILE]
 *               [--adopted DATE]
 * </pre>
 *
 * INPUT is a project file ({@code <aji-project>}) or a dependency model ({@code <system>}).
 * Exit status: 0 on success, 1 for a usage or input error, 2 when {@code --upward FAIL} finds
 * an upward dependency.
 */
public final class Main {

    private static final String USAGE = """
            usage: aji INPUT.xml [options]
              INPUT.xml            an <aji-project> file (aji extracts the dependencies)
                                   or a <system> dependency model (files, layers, deps)
              --cross PAIRS|FILES  cross-layer count: dependency pairs (default) or files
              --lower ALL|ADJACENT lower layers that count: all (default) or the next one only
              --upward EXCLUDE|FAIL  upward dependencies: list them and leave them out
                                   of the score (default), or stop with exit status 2
              --layers declared|derived  for a project file with <layer> rules: use them
                                   (default) or derive layers from the dependencies
              --out DIR            output folder (default: aji-out/NAME)
              --top K              modules listed in the report (default 25)
              --explain K          modules for which the report explains the loss
                                   (default 3; 0 for none)
              --measures all|mscore  report the four measures beside the M-score and
                                   the moves tried (default), or the M-score alone
              --group folder|component|top|layer  how files are grouped for the direction
                                   and partition-fit measures (default: folder for Java,
                                   component for C++)
              --findings off|report|fixes  read the text of the project as well: report
                                   what the rules find, three grades of the text and
                                   the fixes; fixes also writes a patch file for each
                                   rule and a brief (default off; needs a project file)
              --rule ID[,ID]       run these rules alone
              --provenance none|git|FILE  who wrote each line, for the share of AI-written
                                   code: from the git history, or from a table that an
                                   earlier run wrote as provenance.csv (default none)
              --adopted DATE       the date (e.g. 2026-08-01) before which every line
                                   counts as written by a person; overrides the
                                   <provenance adopted="..."/> line of the project file
              --calibration FILE   weigh the rules as the calibration.csv of another run
                                   states, in place of what this project's own lines
                                   show; needs --provenance
              --profile DATE|now   with --findings: also write profile.csv, the style of the
                                   project's files as they stood in git before DATE, or
                                   as they stand now, for use as a baseline
              --baseline FILE[,FILE]  with --findings: compare the style of the project
                                   with these profiles; overrides the <baseline file="..."/>
                                   lines of the project file
              --ai-profile FILE[,FILE]  with --findings: profiles of lines recorded as
                                   AI-written (the profile-ai.csv of other runs). With
                                   a baseline they let each function be judged by how it
                                   is written; overrides <ai-profile file="..."/>
              --threshold X        the evidence at which a function is judged (default 4)
              --quiet              do not print the report on the console
            """;

    /** How many modules the report explains when {@code --explain} is not given. */
    static final int DEFAULT_EXPLAIN = 3;

    private Main() {
    }

    /**
     * @param findings   "off", "report" or "fixes"
     * @param rules      the rules to run alone, or null for all that are on
     * @param provenance "none", "git", or the path of a provenance table
     * @param adopted    the adoption date given on the command line, or ""
     * @param profile    "now", or the date before which the style profile is taken, or null
     *                   when no profile is asked for
     * @param baselines  the profiles to compare with, or null to use the project file's
     * @param calibration the calibration table of another run to take the weights from, or
     *                   null to measure them on this project
     * @param aiProfiles the profiles of AI-written lines, or null to use the project file's
     * @param threshold  the evidence at which a function is judged, or NaN for the default
     */
    record Options(Path input, Params params, boolean derive, Path out, int top, int explain,
                   boolean quiet, boolean measures, Grouping grouping, String findings,
                   Set<String> rules, String provenance, String adopted, String profile,
                   List<String> baselines, String calibration, List<String> aiProfiles,
                   double threshold) {
    }

    private static final String NOT_AVAILABLE = "FINDINGS: not available. The input is a"
            + " dependency model, which holds no source text;\n"
            + "  run aji on the project file to read the text.\n\n";

    public static void main(String[] args) {
        int status;
        try {
            status = run(parse(args));
        } catch (IllegalArgumentException ex) {
            System.err.println("aji: " + ex.getMessage());
            System.err.print(USAGE);
            status = 1;
        } catch (IOException ex) {
            System.err.println("aji: " + ex.getMessage());
            status = 1;
        } catch (MScore.UpwardDependencyException ex) {
            System.err.println("aji: " + ex.getMessage());
            ex.upward().forEach(d -> System.err.println("  " + d.from() + " -> " + d.to()));
            status = 2;
        }
        System.exit(status);
    }

    static Options parse(String[] args) {
        Path input = null;
        Params p = Params.defaults();
        boolean derive = false;
        Path out = null;
        int top = 25;
        int explain = DEFAULT_EXPLAIN;
        boolean quiet = false;
        boolean measures = true;
        Grouping grouping = null;   // chosen by language unless --group says
        String findings = "off";
        Set<String> rules = null;
        String provenance = "none";
        String adopted = "";
        String profile = null;
        List<String> baselines = null;
        String calibration = null;
        List<String> aiProfiles = null;
        double threshold = Double.NaN;
        for (int k = 0; k < args.length; k++) {
            String a = args[k];
            switch (a) {
                case "--cross" -> p = p.with(Params.parse(Params.CrossCount.class, value(args, ++k, a)));
                case "--lower" -> p = p.with(Params.parse(Params.LowerScope.class, value(args, ++k, a)));
                case "--upward" -> p = p.with(Params.parse(Params.UpwardPolicy.class, value(args, ++k, a)));
                case "--layers" -> {
                    String v = value(args, ++k, a);
                    if (!v.equals("declared") && !v.equals("derived")) {
                        throw new IllegalArgumentException("--layers takes declared or derived");
                    }
                    derive = v.equals("derived");
                }
                case "--out" -> out = Path.of(value(args, ++k, a));
                case "--top" -> top = whole(args, ++k, a);
                case "--explain" -> explain = whole(args, ++k, a);
                case "--measures" -> {
                    String v = value(args, ++k, a);
                    if (!v.equals("all") && !v.equals("mscore")) {
                        throw new IllegalArgumentException("--measures takes all or mscore");
                    }
                    measures = v.equals("all");
                }
                case "--group" -> grouping = Grouping.parse(value(args, ++k, a));
                case "--findings" -> {
                    findings = value(args, ++k, a);
                    if (!List.of("off", "report", "fixes").contains(findings)) {
                        throw new IllegalArgumentException("--findings takes off, report or fixes");
                    }
                }
                case "--rule" -> {
                    rules = new LinkedHashSet<>();
                    for (String id : value(args, ++k, a).split(",")) {
                        if (!id.isBlank()) {
                            rules.add(id.trim());
                        }
                    }
                }
                case "--provenance" -> provenance = value(args, ++k, a);
                case "--adopted" -> {
                    adopted = value(args, ++k, a);
                    try {
                        java.time.LocalDate.parse(adopted);
                    } catch (java.time.format.DateTimeParseException ex) {
                        throw new IllegalArgumentException(
                                "--adopted takes a date of the form 2026-08-01");
                    }
                }
                case "--profile" -> {
                    profile = value(args, ++k, a);
                    if (!profile.equals("now")) {
                        try {
                            java.time.LocalDate.parse(profile);
                        } catch (java.time.format.DateTimeParseException ex) {
                            throw new IllegalArgumentException(
                                    "--profile takes now or a date of the form 2026-07-01");
                        }
                    }
                }
                case "--calibration" -> calibration = value(args, ++k, a);
                case "--ai-profile" -> {
                    aiProfiles = new java.util.ArrayList<>();
                    for (String file : value(args, ++k, a).split(",")) {
                        if (!file.isBlank()) {
                            aiProfiles.add(file.trim());
                        }
                    }
                }
                case "--threshold" -> {
                    try {
                        threshold = Double.parseDouble(value(args, ++k, a));
                    } catch (NumberFormatException ex) {
                        throw new IllegalArgumentException("--threshold takes a number");
                    }
                    if (!(threshold > 0)) {
                        throw new IllegalArgumentException("--threshold takes a number above 0");
                    }
                }
                case "--baseline" -> {
                    baselines = new java.util.ArrayList<>();
                    for (String file : value(args, ++k, a).split(",")) {
                        if (!file.isBlank()) {
                            baselines.add(file.trim());
                        }
                    }
                }
                case "--quiet" -> quiet = true;
                case "-h", "--help" -> throw new IllegalArgumentException("help requested");
                default -> {
                    if (a.startsWith("--") || input != null) {
                        throw new IllegalArgumentException("unexpected argument: " + a);
                    }
                    input = Path.of(a);
                }
            }
        }
        if (input == null) {
            throw new IllegalArgumentException("no input file given");
        }
        if (!findings.equals("off") && !measures) {
            throw new IllegalArgumentException("--findings needs --measures all");
        }
        if (findings.equals("off") && (rules != null || !provenance.equals("none")
                || !adopted.isEmpty() || profile != null || baselines != null
                || calibration != null || aiProfiles != null || !Double.isNaN(threshold))) {
            throw new IllegalArgumentException("--rule, --provenance, --adopted, --profile,"
                    + " --baseline, --calibration, --ai-profile and --threshold need --findings"
                    + " report or --findings fixes");
        }
        if (calibration != null && provenance.equals("none")) {
            throw new IllegalArgumentException("--calibration needs --provenance");
        }
        return new Options(input, p, derive, out, top, explain, quiet, measures, grouping,
                findings, rules, provenance, adopted, profile, baselines, calibration,
                aiProfiles, threshold);
    }

    private static int whole(String[] args, int k, String option) {
        try {
            return Integer.parseInt(value(args, k, option));
        } catch (NumberFormatException ex) {
            throw new IllegalArgumentException(option + " takes a whole number");
        }
    }

    private static String value(String[] args, int k, String option) {
        if (k >= args.length) {
            throw new IllegalArgumentException(option + " needs a value");
        }
        return args[k];
    }

    static int run(Options o) throws IOException {
        String kind = XmlFiles.rootName(o.input());
        SystemModel model;
        String language = null;
        String layering;
        List<String> dropped = List.of();
        List<String> notes = List.of();
        boolean declaredProject = false;
        ProjectSpec spec = null;
        Extractor.Extraction x = null;
        if (kind.equals("aji-project")) {
            spec = XmlFiles.readProject(o.input());
            x = Extractor.run(spec, o.derive());
            model = x.model();
            language = spec.language() == Language.JAVA
                    ? "Java (type references and imports)" : "C++ (#include lines)";
            layering = x.layering();
            dropped = x.unlayered();
            notes = x.notes();
            declaredProject = x.layering().equals("declared");
            if (!model.layered()) {
                model = model.withLayers(Graphs.derivedLayers(model), Map.of());
                layering = "derived from the dependencies (longest path, bottom-aligned)";
            }
        } else if (kind.equals("system")) {
            model = XmlFiles.readSystem(o.input());
            layering = "given";
            if (!model.layered()) {
                model = model.withLayers(Graphs.derivedLayers(model), Map.of());
                layering = "derived (the model gave no layers)";
            }
        } else {
            throw new IOException(o.input() + ": expected <aji-project> or <system>, found <" + kind + ">");
        }
        if (model.files().isEmpty()) {
            throw new IOException(o.input() + ": no source files found; the M-score is undefined");
        }

        Result main = MScore.evaluate(model, o.params());
        List<Result> variants = new ArrayList<>();
        for (Params.CrossCount c : Params.CrossCount.values()) {
            for (Params.LowerScope l : Params.LowerScope.values()) {
                variants.add(MScore.evaluate(model, new Params(c, l, Params.UpwardPolicy.EXCLUDE)));
            }
        }
        Result derived = null;
        if (declaredProject) {
            SystemModel d = model.withLayers(Graphs.derivedLayers(model), Map.of());
            derived = MScore.evaluate(d, o.params().with(Params.UpwardPolicy.EXCLUDE));
        }

        MeasureWriter.Measures measures = null;
        TextRun text = null;
        if (o.measures()) {
            boolean cpp = language != null ? language.startsWith("C++") : TestReach.looksLikeCpp(model);
            Grouping grouping = o.grouping() != null ? o.grouping() : Grouping.defaultFor(cpp);
            if (o.findings().equals("off")) {
                measures = measures(model, o.params(), grouping, cpp);
            } else if (spec == null) {
                measures = measures(model, o.params(), grouping, cpp, List.of(), null,
                        NOT_AVAILABLE);
            } else {
                text = TextRun.of(o, spec, x, model, main);
                measures = measures(model, o.params(), grouping, cpp, text.moves(), text.totals(),
                        text.sections());
            }
        }
        String report = ReportWriter.text(new ReportWriter.Input(main, variants,
                o.input().toString(), language, layering, dropped, notes, derived, o.top(),
                Diagnosis.of(main, o.explain()), measures));
        Path out = o.out() != null ? o.out() : Path.of("aji-out", safe(model.name()));
        Files.createDirectories(out);
        Files.writeString(out.resolve("report.txt"), report, StandardCharsets.UTF_8);
        Files.writeString(out.resolve("modules.csv"), ReportWriter.modulesCsv(main),
                StandardCharsets.UTF_8);
        if (measures != null) {
            Files.writeString(out.resolve("measures.csv"),
                    MeasureWriter.measuresCsv(measures, main.mScore())
                            + (text != null ? aji.io.SlopWriter.measuresRows(text.input())
                            + aji.io.StyleWriter.measuresRows(text.style()) : ""),
                    StandardCharsets.UTF_8);
            Files.writeString(out.resolve("moves.csv"), MeasureWriter.movesCsv(measures.trials()),
                    StandardCharsets.UTF_8);
        }
        List<String> more = text != null ? text.write(out, o.findings().equals("fixes"))
                : List.of();
        XmlFiles.writeSystem(model, out.resolve("model.xml"),
                "written by aji from " + o.input().getFileName() + "; layers " + layering);
        if (!o.quiet()) {
            System.out.print(report);
        }
        System.out.println("Wrote report.txt, modules.csv" + (measures != null
                ? ", measures.csv, moves.csv" : "")
                + (more.isEmpty() ? "" : ", " + String.join(", ", more)) + " and model.xml in "
                + out.toAbsolutePath().normalize());
        return 0;
    }

    /**
     * The four measures beside the M-score, and every move they suggest tried on the model.
     *
     * @param cpp whether test reach counts headers alone
     */
    public static MeasureWriter.Measures measures(SystemModel model, Params params,
                                                  Grouping grouping, boolean cpp) {
        return measures(model, params, grouping, cpp, List.of(), null, null);
    }

    /**
     * The four measures, with the moves of the rules tried among the others.
     *
     * @param ruleMoves the moves that the rules for findings suggest
     * @param totals    the counts behind the three text grades, or null when no text was read
     * @param sections  the report sections on the text, or null
     */
    static MeasureWriter.Measures measures(SystemModel model, Params params, Grouping grouping,
                                           boolean cpp, List<Move> ruleMoves, Slop.Totals totals,
                                           String sections) {
        Map<String, String> groupOf = grouping.of(model);
        Reach reach = Reach.of(model);
        Direction direction = Direction.of(model, groupOf);
        Fit fit = Fit.of(model, groupOf);
        TestReach tests = model.tests().isEmpty() ? null : TestReach.of(model, cpp);
        List<Move> suggested = new ArrayList<>();
        suggested.addAll(reach.moves());
        suggested.addAll(direction.moves());
        suggested.addAll(fit.moves());
        if (tests != null) {
            suggested.addAll(tests.moves());
        }
        suggested.addAll(ruleMoves);
        Trials trials = Trials.of(model, params, grouping, cpp, suggested, totals);
        return new MeasureWriter.Measures(reach, direction, fit, tests, grouping, trials,
                sections);
    }

    private static String safe(String name) {
        return name.replaceAll("[^A-Za-z0-9._-]", "_");
    }
}
