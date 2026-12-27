package aji.app;

import aji.extract.Extractor;
import aji.io.XmlFiles;
import aji.lex.Lexer;
import aji.lex.Token;
import aji.shape.Corpus;
import aji.shape.FileShape;
import aji.shape.Function;
import aji.shape.Shapes;
import aji.shape.SourceFile;
import aji.spec.Language;
import aji.spec.ProjectSpec;
import aji.testing.Checks;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The checks on the text of a real project that hold whatever its code looks like: a second
 * run of the command line with {@code --findings fixes --provenance git} leaves every figure
 * of the first run as it was, and the units, the grades and the origin are consistent.
 *
 * <p>The second run writes to {@code aji-out/NAME-findings}. Where git records the project, a
 * third run reads the provenance table of the second and must give the same origin.
 */
final class TextChecks {

    private TextChecks() {
    }

    private static final String MOVES = "MOVES THAT HELP MORE THAN ONE MEASURE";
    private static final String TAIL = "LAYERING VIOLATIONS";

    static void run(Path file, boolean compile, ProjectRun base, Checks c) {
        try {
            checks(file, compile, base, c);
        } catch (IOException | RuntimeException ex) {
            c.check("the run with the findings completes", false, String.valueOf(ex));
        }
    }

    private static void checks(Path file, boolean compile, ProjectRun base, Checks c)
            throws IOException {
        ProjectSpec spec = XmlFiles.readProject(file);
        boolean fixes = compile || spec.language() == Language.JAVA;
        String name = file.getFileName().toString().replaceFirst("(\\.aji)?\\.xml$", "");
        Path first = Path.of("aji-out", name);
        Path second = Path.of("aji-out", name + "-findings");
        if (Files.isDirectory(second.resolve("fixes"))) {       // patch files of an earlier run
            try (java.util.stream.Stream<Path> old = Files.list(second.resolve("fixes"))) {
                for (Path p : old.filter(x -> x.toString().endsWith(".patch")).toList()) {
                    Files.delete(p);
                }
            }
        }
        int status = Main.run(Options.parse(new String[] {file.toString(), "--out",
                second.toString(), "--quiet", "--findings", fixes ? "fixes" : "report",
                "--provenance", "git", "--adopted", "2026-07-01", "--profile", "now"}));
        String report = read(second.resolve("report.txt"));
        String plain = base.report();
        c.check("the default run has no section on the text; the run with --findings has"
                        + " FINDINGS and ORIGIN",
                status == 0 && !plain.contains("\nFINDINGS:") && report.contains("\nFINDINGS: ")
                        && report.contains("\nORIGIN: "), "status " + status);
        c.check("the report with the findings is the default report with the new sections put"
                        + " before the combined list of moves",
                plain.contains(MOVES) && report.contains(MOVES)
                        && plain.substring(0, plain.indexOf(MOVES))
                        .equals(report.substring(0, report.indexOf("FINDINGS: ")))
                        && plain.substring(plain.indexOf(TAIL))
                        .equals(report.substring(report.indexOf(TAIL))), "");
        c.check("modules.csv and model.xml are the same in both runs, and measures.csv keeps"
                        + " its rows and gains those of the text",
                read(first.resolve("modules.csv")).equals(read(second.resolve("modules.csv")))
                        && read(first.resolve("model.xml")).equals(read(second.resolve("model.xml")))
                        && read(second.resolve("measures.csv"))
                        .startsWith(read(first.resolve("measures.csv")))
                        && read(second.resolve("measures.csv")).contains("\nerosion,"), "");
        Map<String, String> six = sixGrades(read(first.resolve("moves.csv")));
        Map<String, String> nine = sixGrades(read(second.resolve("moves.csv")));
        boolean kept = six.entrySet().stream()
                .allMatch(e -> e.getValue().equals(nine.get(e.getKey())));
        c.check("every move of the default run is tried in the run with the findings, with the"
                + " same six grades", kept && nine.size() >= six.size(), six.size() + " and "
                + nine.size() + " moves");

        Corpus corpus = Extractor.corpus(spec, Extractor.run(spec, false));
        Lexer.Dialect dialect = spec.language().dialect();
        boolean tokens = true;
        boolean lines = true;
        boolean units = true;
        int functions = 0;
        int blocks = 0;
        int noUnits = 0;
        String firstFault = "";
        for (SourceFile f : corpus.files()) {
            List<Token> all = f.tokens();
            boolean same = Shapes.code(all).equals(Lexer.tokens(f.text(), dialect));
            for (Token t : all) {
                if (t.kind() == Token.Kind.IDENT || t.kind() == Token.Kind.NUMBER
                        || t.kind() == Token.Kind.PUNCT || t.isComment()) {
                    same &= f.text().substring(t.start(), t.end()).equals(t.text());
                }
            }
            FileShape s = f.shape();
            boolean counted = s.codeLines() + s.commentLines() + s.blankLines() == s.lines()
                    && s.lines() == f.lineStarts().length - (f.text().isEmpty() ? 1 : 0);
            boolean ordered = true;
            int lastLine = 0;
            for (Function fn : s.functions()) {
                ordered &= fn.fromLine() >= lastLine && fn.toLine() >= fn.fromLine()
                        && fn.toLine() <= s.lines() && fn.head() <= fn.nameToken()
                        && fn.nameToken() < fn.bodyOpen() && fn.bodyOpen() < fn.bodyClose()
                        && fn.complexity() >= 1 && fn.nesting() >= 0 && fn.codeLines() >= 1
                        && fn.codeLines() <= fn.toLine() - fn.fromLine() + 1
                        && !fn.name().isEmpty();
                int at = fn.bodyOpen();
                for (Function.Statement st : fn.statements()) {
                    ordered &= st.first() > at && st.last() >= st.first()
                            && st.last() < fn.bodyClose();
                    at = st.last();
                }
                lastLine = fn.toLine();
            }
            if (firstFault.isEmpty() && !(same && counted && ordered)) {
                firstFault = f.path();
            }
            tokens &= same;
            lines &= counted;
            units &= ordered;
            functions += s.functions().size();
            blocks += s.comments().size();
            noUnits += s.unitsFound() ? 0 : 1;
        }
        c.info(String.format(Locale.ROOT, "%d files read: %d functions, %d comment blocks; %d"
                + " files whose functions were not found", corpus.files().size(), functions,
                blocks, noUnits));
        c.check("lexer: in every file the tokens with comments, less the comments, are the"
                + " tokens without, and the offsets give back each token", tokens, firstFault);
        c.check("units: in every file the code, comment and blank lines add up to the lines",
                lines, firstFault);
        c.check("units: the functions of every file follow one another, each with a name, a"
                        + " body, a complexity of at least 1 and its statements inside the body",
                units && functions > 0, firstFault);

        Map<String, Double> grades = new HashMap<>();
        for (String row : read(second.resolve("measures.csv")).lines().skip(1).toList()) {
            String[] cells = row.split(",", 3);
            grades.put(cells[0], cells[1].isEmpty() ? Double.NaN : Double.parseDouble(cells[1]));
        }
        boolean partsAddUp = true;
        long code = 0;
        for (String row : read(second.resolve("origin.csv")).lines().skip(1).toList()) {
            String[] cells = row.substring(row.lastIndexOf('"') + 2).split(",");
            long sum = 0;
            for (int k = 1; k < cells.length; k++) {
                sum += Long.parseLong(cells[k]);
            }
            partsAddUp &= sum == Long.parseLong(cells[0]);
            code += Long.parseLong(cells[0]);
        }
        double erosion = grades.getOrDefault("erosion", Double.NaN);
        double low = grades.getOrDefault("ai_share_low", Double.NaN);
        double high = grades.getOrDefault("ai_share_high", Double.NaN);
        c.info(String.format(Locale.ROOT, "erosion %.3f %%; AI-written share %.3f %% to %.3f %%"
                + " of %d code lines", 100 * erosion, 100 * low, 100 * high, code));
        c.check("grades: erosion, duplication and the two ends of the AI-written share lie in"
                        + " [0, 1], the lower end not above the upper; the finding density is not"
                        + " below 0",
                erosion >= 0 && erosion <= 1 && grades.get("duplication") >= 0
                        && grades.get("duplication") <= 1 && low >= 0 && low <= high && high <= 1
                        && grades.get("finding_density") >= 0, grades.toString());
        c.check("origin: for every file the five kinds of line add up to its code lines",
                partsAddUp && code > 0, "");

        findingsAndPatches(second, corpus, dialect, c);
        style(file, second, report, c);
        estimate(second, report, c);

        if (Files.isRegularFile(second.resolve("provenance.csv"))) {
            Path third = Path.of("aji-out", name + "-findings-table");
            int again = Main.run(Options.parse(new String[] {file.toString(), "--out",
                    third.toString(), "--quiet", "--findings", "report", "--provenance",
                    second.resolve("provenance.csv").toString()}));
            c.check("provenance: a run that reads the table written from git gives the same"
                            + " origin",
                    again == 0 && read(third.resolve("origin.csv"))
                            .equals(read(second.resolve("origin.csv")))
                            && Files.isRegularFile(third.resolve("judged-commits.csv"))
                            == Files.isRegularFile(second.resolve("judged-commits.csv"))
                            && (!Files.isRegularFile(third.resolve("judged-commits.csv"))
                            || read(third.resolve("judged-commits.csv"))
                            .equals(read(second.resolve("judged-commits.csv")))),
                    "status " + again);
        }
    }

    /**
     * The room for rounding when three counts read from a table are added. The tables keep six
     * decimals, so the sum misses the fourth count by 2e-6 at most. A real fault is at least 1:
     * the features count whole things, and no function has a mass below 1.
     */
    private static final double ROUNDED_SUM = 1e-5;

    private static final String CSV_COMMA = ",(?=(?:[^\"]*\"[^\"]*\")*[^\"]*$)";

    /**
     * The checks on what the rules found: every finding lies inside its file and belongs to a
     * rule of the table, every patch written was tried, and every patch file applies to the
     * text as read; one that says it changes comments alone leaves the code tokens as they
     * were.
     */
    private static void findingsAndPatches(Path out, Corpus corpus, Lexer.Dialect dialect,
                                           Checks c) throws IOException {
        boolean inside = true;
        Map<String, Integer> byRule = new java.util.TreeMap<>();
        String fault = "";
        for (String row : read(out.resolve("findings.csv")).lines().skip(1).toList()) {
            String[] cells = row.split(CSV_COMMA);
            SourceFile f = corpus.get(cells[1].replace("\"", ""));
            int from = Integer.parseInt(cells[2]);
            int to = Integer.parseInt(cells[3]);
            double strength = Double.parseDouble(cells[5]);
            boolean ok = f != null && from >= 1 && to >= from && to <= f.shape().lines()
                    && strength >= 0 && strength <= 1 && aji.slop.Rules.info(cells[0]) != null;
            if (!ok && fault.isEmpty()) {
                fault = row;
            }
            inside &= ok;
            byRule.merge(cells[0], 1, Integer::sum);
        }
        c.info("findings by rule: " + (byRule.isEmpty() ? "none" : byRule));
        c.check("findings: every finding names a rule of the table and lines of its file, with"
                + " a strength in [0, 1]", inside, fault);

        boolean tried = true;
        int patches = 0;
        for (String row : read(out.resolve("fixes.csv")).lines().skip(1).toList()) {
            String[] cells = row.split(CSV_COMMA);
            if (cells[3].equals("PATCH")) {
                patches++;
                String trial = cells[4].replace("\"", "");
                tried &= trial.startsWith("PROVED_SAFE") || trial.startsWith("PASSED")
                        || trial.startsWith("SAME_CODE") || trial.startsWith("COMPILED");
            }
        }
        boolean apply = true;
        boolean safe = true;
        int files = 0;
        String first = "";
        Path fixes = out.resolve("fixes");
        if (Files.isDirectory(fixes)) {
            try (java.util.stream.Stream<Path> list = Files.list(fixes)) {
                for (Path p : list.filter(x -> x.toString().endsWith(".patch")).sorted().toList()) {
                    String text = read(p);
                    boolean commentsAlone = text.contains("changes comments or spacing alone");
                    int at = text.indexOf("--- a/");
                    while (at >= 0) {
                        int next = text.indexOf("\n--- a/", at);
                        String diff = text.substring(at, next < 0 ? text.length() : next + 1);
                        String path = diff.substring(6, diff.indexOf('\n')).strip();
                        SourceFile f = corpus.get(path);
                        files++;
                        try {
                            String after = aji.io.UnifiedDiff.apply(f.text(), diff);
                            if (commentsAlone && !texts(Lexer.tokens(after, dialect))
                                    .equals(texts(Lexer.tokens(f.text(), dialect)))) {
                                safe = false;
                                first = first.isEmpty() ? path : first;
                            }
                        } catch (RuntimeException ex) {
                            apply = false;
                            first = first.isEmpty() ? path + ": " + ex.getMessage() : first;
                        }
                        at = next < 0 ? -1 : next + 1;
                    }
                }
            }
        }
        c.info(patches + " patches, in the diffs of " + files + " files");
        if (!Files.isDirectory(fixes)) {
            c.info("the patches were tried on tokens, but neither compiled nor written: give"
                    + " \"fixes\" after the project file to do both (README Section 25)");
        }
        c.check("fixes: every patch offered was tried and passed; every patch file applies to"
                        + " the text as read, and one that says it changes comments alone leaves"
                        + " the code tokens as they were",
                tried && apply && safe, first);
    }

    /**
     * The checks on the style profile: the profile of the files as they stand is the sum of
     * the counts kept apart by who wrote the lines, every share lies in [0, 1], and a run that
     * reads the profile as its baseline shows the same counts.
     */
    private static void style(Path file, Path out, String report, Checks c) throws IOException {
        aji.style.Profile profile = aji.io.StyleFiles.readProfile(out.resolve("profile.csv"));
        boolean adds = true;
        boolean shares = true;
        String fault = "";
        List<String> rows = read(out.resolve("style.csv")).lines().skip(1).toList();

        for (String row : rows) {
            String[] cells = row.split(CSV_COMMA);
            aji.style.Feature f = aji.style.Feature.of(cells[0]);
            double hits = number(cells[6]) + number(cells[9]) + number(cells[12]);
            double base = number(cells[7]) + number(cells[10]) + number(cells[13]);
            boolean ok = f != null && addsUp(hits, profile.tally().hits(f))
                    && addsUp(base, profile.tally().base(f));
            boolean share = f == null || f.kind() != aji.style.Feature.Kind.SHARE
                    || (hits >= 0 && hits <= base);
            if (!(ok && share) && fault.isEmpty()) {
                fault = row;
            }
            adds &= ok;
            shares &= share;
        }

        c.info(profile.label());
        boolean hasBaseline = !report.contains("\n  Baseline: none.");
        String brief = Files.isRegularFile(out.resolve("style-brief.md"))
                ? read(out.resolve("style-brief.md")) : "";
        boolean named = true;

        for (String line : brief.lines().filter(l -> l.startsWith("- ") && l.contains("(`"))
                .toList()) {
            String id = line.substring(line.indexOf("(`") + 2, line.indexOf("`,"));
            named &= aji.style.Feature.of(id) != null && line.contains("The author: ");
        }

        c.check("style: a brief of the author's habits is written when the project names a"
                        + " baseline, and each of its instructions names a feature and gives"
                        + " the author's figure",
                hasBaseline == !brief.isEmpty() && named, brief.lines().count() + " lines");
        c.check("style: the report has the section STYLE, and for each of the "
                        + aji.style.Feature.values().length + " features the counts of the"
                        + " AI-written, the person's and the other lines add up to the profile"
                        + " of the files as they stand",
                report.contains("\nSTYLE: ") && rows.size() == aji.style.Feature.values().length
                        && adds && shares, fault);
        Path again = Path.of(out + "-baseline");
        int status = Main.run(Options.parse(new String[] {file.toString(), "--out",
                again.toString(), "--quiet", "--findings", "report", "--baseline",
                out.resolve("profile.csv").toString()}));
        boolean same = status == 0;

        for (String row : read(again.resolve("style.csv")).lines().skip(1).toList()) {
            String[] cells = row.split(CSV_COMMA);
            aji.style.Feature f = aji.style.Feature.of(cells[0]);
            same &= f != null && number(cells[3]) == profile.tally().hits(f)
                    && number(cells[4]) == profile.tally().base(f)
                    && (cells[17].isEmpty() || cells[17].equals("the same")
                    || cells[17].equals("too few to compare"));
        }

        c.check("style: a run that reads that profile as its baseline shows its counts, and"
                + " finds every feature of the project the same as its own profile", same,
                "status " + status);
    }

    /**
     * The check on the estimate, when the project file names both sides of it: every verdict
     * of judged.csv follows from its evidence.
     */
    private static void estimate(Path out, String report, Checks c) throws IOException {
        commits(out, c);

        if (!Files.isRegularFile(out.resolve("judged.csv"))) {
            c.info("no estimate: the project file names no baseline or no AI-written profile");
            return;
        }

        double threshold = aji.slop.grades.Evidence.THRESHOLD;
        boolean follows = true;
        int[] n = new int[3];
        String fault = "";

        for (String row : read(out.resolve("judged.csv")).lines().skip(1).toList()) {
            String[] cells = row.split(CSV_COMMA);
            int lines = Integer.parseInt(cells[3]);
            double evidence = Double.parseDouble(cells[4]);
            String verdict = cells[5];
            boolean ok = verdict.equals("ai") ? evidence >= threshold - 0.0005
                    && lines >= aji.slop.grades.Evidence.MIN_LINES
                    : verdict.equals("author") ? evidence <= -threshold + 0.0005
                    : Math.abs(evidence) < threshold + 0.0005;
            n[verdict.equals("ai") ? 0 : verdict.equals("author") ? 1 : 2]++;
            if (!ok && fault.isEmpty()) {
                fault = row;
            }
            follows &= ok;
        }

        c.info("estimate: " + n[0] + " functions judged AI-written, " + n[1] + " the author's, "
                + n[2] + " not judged");
        c.check("estimate: the report has the section ESTIMATE, and in judged.csv every verdict"
                        + " follows from the evidence and the threshold",
                report.contains("\nESTIMATE: ") && follows && n[0] + n[1] + n[2] > 0, fault);
    }

    /**
     * The check on the commits, when the record names them: every verdict of
     * judged-commits.csv follows from the two sums, and the code lines of the recorded commits
     * are the recorded code lines of origin.csv.
     */
    private static void commits(Path out, Checks c) throws IOException {
        if (!Files.isRegularFile(out.resolve("judged-commits.csv"))) {
            c.info("no estimate by commit: the record names no commits, or no references");
            return;
        }

        double at = aji.slop.grades.CommitEvidence.FACTOR * aji.slop.grades.Evidence.THRESHOLD;
        boolean follows = true;
        int[] n = new int[3];
        long[] recorded = new long[2];
        String fault = "";

        for (String row : read(out.resolve("judged-commits.csv")).lines().skip(1).toList()) {
            String[] cells = row.split(CSV_COMMA);
            long lines = Long.parseLong(cells[3]);
            double sum = number(cells[5]) + number(cells[6]);
            double evidence = Double.parseDouble(cells[7]);
            String verdict = cells[8];
            boolean ok = Math.abs(sum - evidence) < 0.0015
                    && (verdict.equals("ai") ? evidence >= at - 0.0005
                    : verdict.equals("author") ? evidence <= -at + 0.0005
                    : Math.abs(evidence) < at + 0.0005 || lines < aji.slop.grades.Evidence.MIN_LINES);
            n[verdict.equals("ai") ? 0 : verdict.equals("author") ? 1 : 2]++;
            recorded[0] += cells[2].equals("ai") ? lines : 0;
            recorded[1] += cells[2].equals("person") ? lines : 0;
            if (!ok && fault.isEmpty()) {
                fault = row;
            }
            follows &= ok;
        }

        long[] origin = new long[2];

        for (String row : read(out.resolve("origin.csv")).lines().skip(1).toList()) {
            String[] cells = row.substring(row.lastIndexOf('"') + 2).split(",");
            origin[0] += Long.parseLong(cells[1]);
            origin[1] += Long.parseLong(cells[2]);
        }

        c.info("estimate: " + n[0] + " commits judged AI-written, " + n[1] + " the author's, "
                + n[2] + " not judged");
        c.check("estimate: in judged-commits.csv every verdict follows from the sum of the two"
                        + " kinds of evidence and twice the threshold, and the code lines of the"
                        + " recorded commits are the recorded lines of origin.csv",
                follows && recorded[0] == origin[0] && recorded[1] == origin[1],
                fault.isEmpty() ? recorded[0] + " " + origin[0] + ", " + recorded[1] + " "
                        + origin[1] : fault);
    }

    private static double number(String cell) {
        return cell.isEmpty() ? 0 : Double.parseDouble(cell);
    }

    /** Whether the sum of three counts read from a table is the fourth, but for the rounding. */
    private static boolean addsUp(double sum, double whole) {
        return Math.abs(sum - whole) < ROUNDED_SUM;
    }

    private static List<String> texts(List<Token> tokens) {
        return tokens.stream().map(t -> t.kind() + " " + t.text()).toList();
    }

    /** The six grades of the model for each move of a moves.csv, keyed by kind, file and target. */
    private static Map<String, String> sixGrades(String csv) {
        Map<String, String> out = new HashMap<>();

        for (String row : csv.lines().skip(1).toList()) {
            String[] cells = row.split(",(?=(?:[^\"]*\"[^\"]*\")*[^\"]*$)");
            out.put(cells[1] + " " + cells[2] + " " + cells[3],
                    String.join(",", List.of(cells).subList(8, 14)));
        }

        return out;
    }

    private static String read(Path p) throws IOException {
        return Files.readString(p, StandardCharsets.UTF_8);
    }
}
