package aji.app;

import aji.measure.Grouping;
import aji.model.Params;

import java.nio.file.Path;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;

/**
 * What the command line asks for.
 *
 * @param findings   "off", "report" or "fixes"
 * @param rules      the rules to run alone, or null for all that are on
 * @param provenance "none", "git", or the path of a provenance table
 * @param adopted    the adoption date given on the command line, or ""
 * @param profile    "now", or the date before which the style profile is taken, or null
 *                   when no profile is asked for
 * @param baselines  the profiles to compare with, or null to use the project file's
 * @param calibration the calibration table of another run to take the weights from, or
 *                    null to measure them on this project
 * @param aiProfiles the profiles of AI-written lines, or null to use the project file's
 * @param threshold  the evidence at which a function is judged, or NaN for the default
 */
record Options(Path input, Params params, boolean derive, Path out, int top, int explain,
               boolean quiet, boolean measures, Grouping grouping, String findings,
               Set<String> rules, String provenance, String adopted, String profile,
               List<String> baselines, String calibration, List<String> aiProfiles,
               double threshold) {

    /** How many modules the report explains when {@code --explain} is not given. */
    static final int DEFAULT_EXPLAIN = 3;

    /** What the command line has said so far, with the defaults for what it has not. */
    private static final class Parsed {
        Path input;
        Params params = Params.defaults();
        boolean derive;
        Path out;
        int top = 25;
        int explain = DEFAULT_EXPLAIN;
        boolean quiet;
        boolean measures = true;
        Grouping grouping;              // Chosen by language unless --group says
        String findings = "off";
        Set<String> rules;
        String provenance = "none";
        String adopted = "";
        String profile;
        List<String> baselines;
        String calibration;
        List<String> aiProfiles;
        double threshold = Double.NaN;
    }

    /** The options that take a value, each with what its value sets. */
    private static final Map<String, BiConsumer<Parsed, String>> VALUED = Map.ofEntries(
            Map.entry("--cross",
                    (s, v) -> s.params = s.params.with(Params.parse(Params.CrossCount.class, v))),
            Map.entry("--lower",
                    (s, v) -> s.params = s.params.with(Params.parse(Params.LowerScope.class, v))),
            Map.entry("--upward",
                    (s, v) -> s.params = s.params.with(Params.parse(Params.UpwardPolicy.class, v))),
            Map.entry("--layers", (s, v) -> s.derive = oneOf(v, "--layers", "declared",
                    "derived").equals("derived")),
            Map.entry("--out", (s, v) -> s.out = Path.of(v)),
            Map.entry("--top", (s, v) -> s.top = whole(v, "--top")),
            Map.entry("--explain", (s, v) -> s.explain = whole(v, "--explain")),
            Map.entry("--measures", (s, v) -> s.measures = oneOf(v, "--measures", "all",
                    "mscore").equals("all")),
            Map.entry("--group", (s, v) -> s.grouping = Grouping.parse(v)),
            Map.entry("--findings", (s, v) -> s.findings = oneOf(v, "--findings", "off", "report",
                    "fixes")),
            Map.entry("--rule", (s, v) -> s.rules = new LinkedHashSet<>(commaList(v))),
            Map.entry("--provenance", (s, v) -> s.provenance = v),
            Map.entry("--adopted", (s, v) -> s.adopted = date(v,
                    "--adopted takes a date of the form 2026-08-01")),
            Map.entry("--profile", (s, v) -> s.profile = nowOrDate(v)),
            Map.entry("--calibration", (s, v) -> s.calibration = v),
            Map.entry("--ai-profile", (s, v) -> s.aiProfiles = commaList(v)),
            Map.entry("--threshold", (s, v) -> s.threshold = positive(v)),
            Map.entry("--baseline", (s, v) -> s.baselines = commaList(v)));

    static Options parse(String[] args) {
        Parsed s = new Parsed();

        for (int k = 0; k < args.length; k++) {
            String a = args[k];
            BiConsumer<Parsed, String> valued = VALUED.get(a);
            if (valued != null) {
                valued.accept(s, value(args, ++k, a));
            } else if (a.equals("--quiet")) {
                s.quiet = true;
            } else if (a.equals("-h") || a.equals("--help")) {
                throw new IllegalArgumentException("help requested");
            } else if (a.startsWith("--") || s.input != null) {
                throw new IllegalArgumentException("unexpected argument: " + a);
            } else {
                s.input = Path.of(a);
            }
        }

        return checked(s);
    }

    /** The options, once the command line as a whole has been found consistent. */
    private static Options checked(Parsed s) {
        if (s.input == null) {
            throw new IllegalArgumentException("no input file given");
        }

        if (!s.findings.equals("off") && !s.measures) {
            throw new IllegalArgumentException("--findings needs --measures all");
        }

        boolean textOptions = s.rules != null || !s.provenance.equals("none")
                || !s.adopted.isEmpty() || s.profile != null || s.baselines != null
                || s.calibration != null || s.aiProfiles != null || !Double.isNaN(s.threshold);

        if (s.findings.equals("off") && textOptions) {
            throw new IllegalArgumentException("--rule, --provenance, --adopted, --profile,"
                    + " --baseline, --calibration, --ai-profile and --threshold need --findings"
                    + " report or --findings fixes");
        }

        if (s.calibration != null && s.provenance.equals("none")) {
            throw new IllegalArgumentException("--calibration needs --provenance");
        }

        return new Options(s.input, s.params, s.derive, s.out, s.top, s.explain, s.quiet,
                s.measures, s.grouping, s.findings, s.rules, s.provenance, s.adopted, s.profile,
                s.baselines, s.calibration, s.aiProfiles, s.threshold);
    }

    /** The value when it is one of the choices; otherwise the usage error that names them. */
    private static String oneOf(String value, String option, String... choices) {
        if (!List.of(choices).contains(value)) {
            String last = choices[choices.length - 1];
            String rest = String.join(", ", List.of(choices).subList(0, choices.length - 1));
            throw new IllegalArgumentException(option + " takes " + rest + " or " + last);
        }

        return value;
    }

    private static int whole(String value, String option) {
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException ex) {
            throw new IllegalArgumentException(option + " takes a whole number");
        }
    }

    private static String date(String value, String error) {
        try {
            LocalDate.parse(value);
        } catch (DateTimeParseException ex) {
            throw new IllegalArgumentException(error);
        }

        return value;
    }

    private static String nowOrDate(String value) {
        if (value.equals("now")) {
            return value;
        }

        return date(value, "--profile takes now or a date of the form 2026-07-01");
    }

    private static double positive(String value) {
        double threshold;

        try {
            threshold = Double.parseDouble(value);
        } catch (NumberFormatException ex) {
            throw new IllegalArgumentException("--threshold takes a number");
        }

        if (!(threshold > 0)) {
            throw new IllegalArgumentException("--threshold takes a number above 0");
        }

        return threshold;
    }

    /** The non-blank parts of a value separated by commas, each trimmed. */
    private static List<String> commaList(String value) {
        List<String> parts = new ArrayList<>();

        for (String part : value.split(",")) {
            if (!part.isBlank()) {
                parts.add(part.trim());
            }
        }

        return parts;
    }

    private static String value(String[] args, int k, String option) {
        if (k >= args.length) {
            throw new IllegalArgumentException(option + " needs a value");
        }
        return args[k];
    }
}
