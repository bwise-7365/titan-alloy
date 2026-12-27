package aji.app;

import aji.diagnose.Explainer;
import aji.extract.Extractor;
import aji.graph.Graphs;
import aji.io.MeasureWriter;
import aji.io.MovesWriter;
import aji.io.ReportWriter;
import aji.io.SlopWriter;
import aji.io.StyleWriter;
import aji.io.XmlFiles;
import aji.measure.Direction;
import aji.measure.Fit;
import aji.measure.Grouping;
import aji.measure.Move;
import aji.measure.Reach;
import aji.measure.TestReach;
import aji.model.Params;
import aji.model.SystemModel;
import aji.moves.Proof;
import aji.moves.Trials;
import aji.score.MScore;
import aji.score.Result;
import aji.slop.grades.Slop;
import aji.spec.Language;
import aji.spec.ProjectSpec;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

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
 * an upward dependency, 3 when a patch of aji turned out to be wrong when it was compiled.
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
                                   rule and a brief, and compiles every patch of C++ that
                                   changes code (default off; needs a project file, and
                                   for C++ its line <clang .../>)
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

    private Main() {
    }

    private static final String NOT_AVAILABLE = "FINDINGS: not available. The input is a"
            + " dependency model, which holds no source text;\n"
            + "  run aji on the project file to read the text.\n\n";

    public static void main(String[] args) {
        int status;

        try {
            status = run(Options.parse(args));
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

    // ---- one run ----------------------------------------------------------------------------

    /**
     * The input as read: the model with its layers, and what the report says of its source.
     *
     * @param spec the project file, or null for a dependency model
     * @param x    the extraction from the project file, or null
     */
    private record Loaded(SystemModel model, String language, String layering,
                          List<String> dropped, List<String> notes, boolean declaredProject,
                          ProjectSpec spec, Extractor.Extraction x) {
    }

    static int run(Options options) throws IOException {
        Loaded in = load(options);
        SystemModel model = in.model();
        Result main = MScore.evaluate(model, options.params());
        List<Result> variants = variants(model);
        // The derived layers show what the code would score if only its cycles stood in the way.
        Result derived = null;
        if (in.declaredProject()) {
            SystemModel d = model.withLayers(Graphs.derivedLayers(model), Map.of());
            derived = MScore.evaluate(d, options.params().with(Params.UpwardPolicy.EXCLUDE));
        }

        MeasureWriter.Measures measures = null;
        TextRun text = null;
        if (options.measures()) {
            boolean cpp;

            if (in.language() != null) {
                cpp = in.language().startsWith("C++");
            } else {
                cpp = TestReach.looksLikeCpp(model);
            }

            Grouping grouping;

            if (options.grouping() != null) {
                grouping = options.grouping();
            } else {
                grouping = Grouping.defaultFor(cpp);
            }

            if (options.findings().equals("off")) {
                measures = measures(model, options.params(), grouping, cpp);
            } else if (in.spec() == null) {
                measures = measures(model, options.params(), grouping, cpp, List.of(), null,
                        NOT_AVAILABLE);
            } else {
                text = TextRun.of(options, in.spec(), in.x(), model, main);
                measures = measures(model, options.params(), grouping, cpp, text.moves(),
                        text.totals(), text.sections());
            }
        }

        String report = ReportWriter.text(new ReportWriter.Input(main, variants,
                options.input().toString(), in.language(), in.layering(), in.dropped(), in.notes(),
                derived, options.top(), Explainer.of(main, options.explain()),
                measures == null ? null : MeasureWriter.text(measures, options.top())));
        Path out = options.out() != null ? options.out() : Path.of("aji-out", safe(model.name()));
        List<String> more = write(options, out, in, main, report, measures, text);
        if (!options.quiet()) {
            System.out.print(report);
        }
        List<String> written = new ArrayList<>(List.of("report.txt", "modules.csv"));

        if (measures != null) {
            written.addAll(List.of("measures.csv", "moves.csv"));
        }

        written.addAll(more);
        System.out.println("Wrote " + String.join(", ", written) + " and model.xml in "
                + out.toAbsolutePath().normalize());
        return text == null || text.faults().isEmpty() ? 0 : faults(text.faults());
    }

    /** Names the patches that are at fault; the exit status that says so. */
    private static int faults(List<Proof.Fault> faults) {
        System.err.println("aji: " + faults.size() + (faults.size() == 1 ? " patch is" : " patches"
                + " are") + " wrong, which is a fault of aji. None of them is in the patch"
                + " files:");

        for (Proof.Fault f : faults) {
            System.err.println("  " + f.found().finding().rule() + " at "
                    + f.found().finding().file() + ":" + f.found().finding().fromLine() + ": "
                    + f.reason());
        }

        return 3;
    }

    /** Reads the input, a project file or a dependency model, and gives every file a layer. */
    private static Loaded load(Options options) throws IOException {
        String kind = XmlFiles.rootName(options.input());

        if (kind.equals("aji-project")) {
            ProjectSpec spec = XmlFiles.readProject(options.input());
            Extractor.Extraction x = Extractor.run(spec, options.derive());
            SystemModel model = x.model();
            String language;

            if (spec.language() == Language.JAVA) {
                language = "Java (type references and imports)";
            } else {
                language = "C++ (#include lines)";
            }

            String layering = x.layering();
            if (!model.layered()) {
                model = model.withLayers(Graphs.derivedLayers(model), Map.of());
                layering = "derived from the dependencies (longest path, bottom-aligned)";
            }
            noFiles(options, model);
            return new Loaded(model, language, layering, x.unlayered(), x.notes(),
                    x.layering().equals("declared"), spec, x);
        }

        if (kind.equals("system")) {
            SystemModel model = XmlFiles.readSystem(options.input());
            String layering = "given";
            if (!model.layered()) {
                model = model.withLayers(Graphs.derivedLayers(model), Map.of());
                layering = "derived (the model gave no layers)";
            }
            noFiles(options, model);
            return new Loaded(model, null, layering, List.of(), List.of(), false, null, null);
        }

        throw new IOException(options.input() + ": expected <aji-project> or <system>, found <"
                + kind + ">");
    }

    private static void noFiles(Options o, SystemModel model) throws IOException {
        if (model.files().isEmpty()) {
            throw new IOException(o.input() + ": no source files found; the M-score is undefined");
        }
    }

    /** The score under the four combinations of the open choices. */
    private static List<Result> variants(SystemModel model) {
        List<Result> variants = new ArrayList<>();

        for (Params.CrossCount c : Params.CrossCount.values()) {
            for (Params.LowerScope l : Params.LowerScope.values()) {
                variants.add(MScore.evaluate(model, new Params(c, l, Params.UpwardPolicy.EXCLUDE)));
            }
        }

        return variants;
    }

    /** Writes the output files; returns the names of those beyond the five that every run has. */
    private static List<String> write(Options options, Path out, Loaded in, Result main,
            String report, MeasureWriter.Measures measures, TextRun text)
            throws IOException {
        Files.createDirectories(out);
        Files.writeString(out.resolve("report.txt"), report, StandardCharsets.UTF_8);
        Files.writeString(out.resolve("modules.csv"), ReportWriter.modulesCsv(main),
                StandardCharsets.UTF_8);

        if (measures != null) {
            String textRows;

            if (text != null) {
                textRows = SlopWriter.measuresRows(text.input())
                        + StyleWriter.measuresRows(text.style());
            } else {
                textRows = "";
            }

            Files.writeString(out.resolve("measures.csv"),
                    MeasureWriter.measuresCsv(measures, main.mScore()) + textRows,
                    StandardCharsets.UTF_8);
            Files.writeString(out.resolve("moves.csv"), MovesWriter.movesCsv(measures.trials()),
                    StandardCharsets.UTF_8);
        }

        List<String> more;

        if (text != null) {
            more = text.write(out, options.findings().equals("fixes"));
        } else {
            more = List.of();
        }

        XmlFiles.writeSystem(in.model(), out.resolve("model.xml"),
                "written by aji from " + options.input().getFileName() + "; layers "
                + in.layering());
        return more;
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
