package aji.app;

import aji.deps.CppDeps;
import aji.deps.JavaDeps;
import aji.deps.SourceUnit;
import aji.extract.Extractor;
import aji.extract.GitHistory;
import aji.extract.GitTree;
import aji.io.CalibrationFiles;
import aji.io.EstimateWriter;
import aji.io.ProvenanceFiles;
import aji.io.SlopWriter;
import aji.io.StyleBrief;
import aji.io.StyleFiles;
import aji.io.StyleWriter;
import aji.lex.Lexer;
import aji.measure.Move;
import aji.model.Dep;
import aji.model.SystemModel;
import aji.moves.FixTrials;
import aji.score.Result;
import aji.shape.Corpus;
import aji.shape.Provenance;
import aji.shape.SourceFile;
import aji.slop.Calibration;
import aji.slop.CommitEvidence;
import aji.slop.Engine;
import aji.slop.Evidence;
import aji.slop.Finding;
import aji.slop.Findings;
import aji.slop.Fix;
import aji.slop.Origin;
import aji.slop.Rule;
import aji.slop.Rulebook;
import aji.slop.Rules;
import aji.slop.Slop;
import aji.slop.Words;
import aji.spec.Language;
import aji.spec.ProjectSpec;
import aji.spec.Settings;
import aji.style.Profile;
import aji.style.Style;
import aji.style.Tally;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The part of a run that reads the text of the project: the corpus, the provenance, the
 * findings with the trial of their patches, the three text grades, and the share of AI-written
 * code. It runs only when {@code --findings} asks for it.
 *
 * @param input      everything the report sections and tables are written from
 * @param provenance how the provenance was asked for: "none", "git", or the path of a table
 */
record TextRun(SlopWriter.Input input, String provenance, StyleWriter.Input style,
               EstimateWriter.Input estimate, Profile aiLines) {

    /** The rows of a ranked list in the sections on the text. */
    static final int LISTED = 10;

    static TextRun of(Main.Options o, ProjectSpec spec, Extractor.Extraction x, SystemModel model,
                      Result score) throws IOException {
        Settings settings = spec.settings();
        for (Settings.RuleSetting r : settings.rules()) {
            if (Rules.info(r.id()) == null) {
                throw new IOException(o.input() + ": <rule id=\"" + r.id() + "\"> names no rule");
            }
        }
        if (o.rules() != null) {
            for (String id : o.rules()) {
                if (Rules.info(id) == null) {
                    throw new IllegalArgumentException("--rule names no rule: " + id);
                }
            }
        }
        Corpus corpus = Extractor.corpus(spec, x);
        Provenance provenance;
        if (o.provenance().equals("none")) {
            provenance = Provenance.none("");
        } else if (o.provenance().equals("git")) {
            List<String> marks = new ArrayList<>(Words.AI_COMMIT_MARKS);
            marks.addAll(settings.aiPatterns());
            provenance = GitHistory.read(spec.root(), corpus,
                    o.adopted().isEmpty() ? settings.adopted() : o.adopted(), marks);
        } else {
            provenance = ProvenanceFiles.read(Path.of(o.provenance()), corpus);
        }
        List<Profile> baselines = profiles(o.baselines() != null ? o.baselines()
                : settings.baselines());
        Rule.Context context = new Rule.Context(model, corpus, settings, provenance,
                baselines.isEmpty() ? null : Profile.sum(baselines));
        List<Rule> rules = Engine.enabled(Rulebook.implemented(), settings, corpus.dialect(), o.rules());
        Findings found = Engine.run(context, rules);
        FixTrials.Result trials = FixTrials.tryPatches(context, rules, found,
                c -> dependencies(spec, c));
        Slop slop = Slop.of(corpus, trials.findings());
        Calibration calibration = provenance.recorded() || o.calibration() != null
                ? Calibration.of(corpus, provenance, trials.findings()) : Calibration.none();
        if (o.calibration() != null) {
            Path table = Path.of(o.calibration());
            calibration = calibration.withWeights(CalibrationFiles.read(table),
                    table.toString().replace('\\', '/'));
        }
        List<Profile> aiProfiles = profiles(o.aiProfiles() != null ? o.aiProfiles()
                : settings.aiProfiles());
        double threshold = Double.isNaN(o.threshold()) ? Evidence.THRESHOLD : o.threshold();
        Evidence.Model sides = baselines.isEmpty() || aiProfiles.isEmpty() ? null
                : Evidence.Model.of(baselines, aiProfiles).without(trials.findings().gaveWay());
        List<CommitEvidence.Judgement> commits = CommitEvidence.judge(corpus, provenance,
                trials.findings(), sides, threshold);
        if (commits.stream().allMatch(j -> Double.isNaN(j.outside()) && Double.isNaN(j.own()))) {
            commits = List.of();                            // no pair of references at all
        }
        List<CommitEvidence.Judgement> judged = commits;
        Origin.LineVerdicts byCommit = commits.isEmpty() ? null
                : (f, line) -> CommitEvidence.verdict(judged, provenance, f.path(), line);
        EstimateWriter.Input estimate = null;
        if (sides != null || !commits.isEmpty()) {
            estimate = new EstimateWriter.Input(baselines, aiProfiles, sides, sides == null
                    ? List.of() : Evidence.judge(corpus, trials.findings(), sides, threshold),
                    commits, threshold, LISTED);
        }
        if (sides != null) {
            calibration = calibration.withSource(SlopWriter.EVIDENCE);
        }
        Origin origin = null;
        if (!o.provenance().equals("none") && sides != null) {
            Map<String, Map<Integer, Integer>> verdicts = new HashMap<>();
            for (Evidence.Judgement j : estimate.judgements()) {
                verdicts.computeIfAbsent(j.file(), k -> new HashMap<>())
                        .put(j.function().fromLine(), j.verdict());
            }
            origin = Origin.of(corpus, provenance, (f, fn) -> verdicts
                    .getOrDefault(f.path(), Map.of()).getOrDefault(fn.fromLine(), 0), byCommit,
                    true);
        } else if (!o.provenance().equals("none")) {
            origin = Origin.of(corpus, provenance, trials.findings(), calibration, byCommit);
        }
        StyleWriter.Input style = style(o, spec, corpus, provenance, baselines, context, rules,
                trials.findings());
        return new TextRun(new SlopWriter.Input(corpus, trials, slop, origin, calibration,
                provenance, model, score, LISTED), o.provenance(), style, estimate,
                aiLines(spec, corpus, provenance, style, trials.findings()));
    }

    private static List<Profile> profiles(List<String> files) throws IOException {
        List<Profile> out = new ArrayList<>();
        for (String file : files) {
            out.add(StyleFiles.readProfile(Path.of(file)));
        }
        return out;
    }

    /**
     * The findings of each rule in the production files, with the lines they were found in.
     * A rule that gave way to the style of the house has no row: its findings were taken out,
     * and a row of zero would say that it looked and found nothing. The rules of the author's
     * style have none either: they run only against a baseline, and what they find is counted
     * as a feature already.
     */
    private static Map<String, double[]> ruleCounts(List<Rule> rules, Findings findings,
                                                    Corpus corpus, long lines,
                                                    java.util.function.Predicate<Finding> counts) {
        Map<String, double[]> out = new java.util.LinkedHashMap<>();
        for (Rule r : rules) {
            if (r.info().family() != Rule.Family.STYLE) {
                out.put(r.info().id(), new double[] {0, lines});
            }
        }
        findings.gaveWay().forEach(out::remove);
        for (Findings.Found x : findings.found()) {
            SourceFile f = corpus.get(x.finding().file());
            double[] c = out.get(x.finding().rule());
            if (c != null && f != null && !f.test() && counts.test(x.finding())) {
                c[0]++;
            }
        }
        return out;
    }

    /**
     * The profile of the lines recorded as AI-written, for other runs to read as the
     * AI-written side of the estimate; null when the lines are too few.
     */
    private static Profile aiLines(ProjectSpec spec, Corpus corpus, Provenance provenance,
                                   StyleWriter.Input style, Findings findings) {
        long lines = style.lines()[Provenance.AI];
        if (lines < aji.style.Difference.FEW_LINES) {
            return null;
        }
        int files = 0;
        for (SourceFile f : corpus.inScope()) {
            boolean any = false;
            for (int line = 1; line <= f.shape().lines() && !any && !f.test(); line++) {
                any = provenance.label(f.path(), line) == Provenance.AI;
            }
            files += any ? 1 : 0;
        }
        Map<String, double[]> rules = ruleCounts(findings.ran().stream().map(i -> (Rule) () -> i)
                .toList(), findings, corpus, lines, g -> provenance.label(g.file(), g.fromLine())
                == Provenance.AI);
        return new Profile(spec.name(), corpus.dialect() == Lexer.Dialect.JAVA ? "java" : "cpp",
                Profile.AI_LINES, "", files, lines, style.byLabel()[Provenance.AI], rules);
    }

    /**
     * The style of the project's production lines, counted apart by who wrote them, with the
     * baseline profiles it is compared with and the profile that the run was asked to write.
     */
    private static StyleWriter.Input style(Main.Options o, ProjectSpec spec, Corpus corpus,
                                           Provenance provenance, List<Profile> baselines,
                                           Rule.Context context, List<Rule> rules,
                                           Findings findings) {
        boolean java = corpus.dialect() == Lexer.Dialect.JAVA;
        Tally[] byLabel = {new Tally(), new Tally(), new Tally()};
        long[] lines = new long[byLabel.length];
        for (SourceFile f : corpus.inScope()) {
            if (f.test()) {
                continue;
            }
            Style.count(f, java, line -> provenance.label(f.path(), line), byLabel);
            for (int line = 1; line <= f.shape().lines(); line++) {
                lines[provenance.label(f.path(), line)] += f.line(line).isBlank() ? 0 : 1;
            }
        }
        List<String> notes = new ArrayList<>();
        Profile written = null;
        if (o.profile() != null && o.profile().equals("now")) {
            written = Profile.of(spec.name(), corpus, "now", "");
            written = written.withRules(ruleCounts(rules, findings, corpus, written.lines(),
                    g -> true));
        } else if (o.profile() != null) {
            GitTree.Snapshot then = GitTree.asOf(spec, o.profile());
            notes.addAll(then.notes());
            if (then.notes().isEmpty()) {
                written = Profile.of(spec.name(), then.corpus(), o.profile(), then.revision());
                Findings old = Engine.run(new Rule.Context(context.model(), then.corpus(),
                        context.settings(), Provenance.none(""), context.baseline()), rules);
                written = written.withRules(ruleCounts(rules, old, then.corpus(),
                        written.lines(), g -> true));
            } else {
                notes.add("no profile was written");
            }
        }
        String adopted = o.adopted().isEmpty() ? spec.settings().adopted() : o.adopted();
        Profile before = null;
        if (o.provenance().equals("git") && !adopted.isEmpty()) {
            GitTree.Snapshot then = adopted.equals(o.profile()) ? null
                    : GitTree.asOf(spec, adopted);
            before = then == null ? written : then.notes().isEmpty()
                    ? Profile.of(spec.name(), then.corpus(), adopted, then.revision()) : null;
            if (then != null && !then.notes().isEmpty()) {
                then.notes().forEach(n -> notes.add("erosion before " + adopted + ": " + n));
            }
        }
        return new StyleWriter.Input(byLabel, lines, baselines, written, notes, before);
    }

    /** The dependencies among the production files of a corpus, found as the model's were. */
    private static Set<Dep> dependencies(ProjectSpec spec, Corpus corpus) {
        List<SourceUnit> units = new ArrayList<>();
        for (SourceFile f : corpus.files()) {
            if (!f.test()) {
                units.add(new SourceUnit(f.path(), f.text()));
            }
        }
        return spec.language() == Language.JAVA ? JavaDeps.find(units).deps()
                : CppDeps.find(units, spec.includeDirs()).deps();
    }

    /** The moves that the rules suggest, for the combined list. */
    List<Move> moves() {
        List<Move> out = new ArrayList<>();
        for (Findings.Found x : input.trials().findings().found()) {
            if (x.fix().kind() == Fix.Kind.MOVE) {
                out.add(x.fix().move());
            }
        }
        return out;
    }

    Slop.Totals totals() {
        return input.slop().totals();
    }

    String sections() {
        return SlopWriter.text(input) + (estimate == null ? ""
                : EstimateWriter.text(estimate, input.trials().findings()))
                + StyleWriter.text(style);
    }

    /**
     * Writes the tables, and with {@code fixes} the patches and the brief.
     *
     * @return the names of the files written, in order
     */
    List<String> write(Path out, boolean fixes) throws IOException {
        List<String> names = new ArrayList<>();
        put(out, "findings.csv", SlopWriter.findingsCsv(input), names);
        put(out, "fixes.csv", SlopWriter.fixesCsv(input), names);
        if (fixes) {
            Map<String, String> patches = SlopWriter.patches(input);
            if (!patches.isEmpty()) {
                Files.createDirectories(out.resolve("fixes"));
            }
            for (Map.Entry<String, String> e : patches.entrySet()) {
                put(out, "fixes/" + e.getKey() + ".patch", e.getValue(), names);
            }
            String forAi = EstimateWriter.patches(estimate, input);
            if (!forAi.isEmpty()) {
                Files.createDirectories(out.resolve("fixes"));
                put(out, "fixes/ai-written.patch", forAi, names);
            }
            put(out, "brief.md", SlopWriter.brief(input), names);
        }
        put(out, "style.csv", StyleWriter.csv(style), names);
        String brief = StyleBrief.text(style, input.model().name());
        if (!brief.isEmpty()) {
            put(out, "style-brief.md", brief, names);
        }
        if (style.written() != null) {
            put(out, "profile.csv", StyleFiles.profileCsv(style.written()), names);
        }
        if (aiLines != null) {
            put(out, "profile-ai.csv", StyleFiles.profileCsv(aiLines), names);
        }
        if (estimate != null && estimate.model() != null) {
            put(out, "judged.csv", EstimateWriter.csv(estimate, input.trials().findings(),
                    input.provenance()), names);
        }
        if (estimate != null && !estimate.commits().isEmpty()) {
            put(out, "judged-commits.csv", EstimateWriter.commitsCsv(estimate), names);
        }
        if (input.origin() != null) {
            put(out, "origin.csv", SlopWriter.originCsv(input), names);
            put(out, "calibration.csv", SlopWriter.calibrationCsv(input), names);
            if (provenance.equals("git")) {
                put(out, "provenance.csv",
                        ProvenanceFiles.csv(input.provenance(), input.corpus()), names);
            }
        }
        return names;
    }

    private static void put(Path out, String name, String text, List<String> names)
            throws IOException {
        Files.writeString(out.resolve(name), text, StandardCharsets.UTF_8);
        names.add(name);
    }
}
