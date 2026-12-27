package aji.app;

import aji.clang.Clang;
import aji.deps.CppDeps;
import aji.deps.JavaDeps;
import aji.deps.SourceUnit;
import aji.extract.Extractor;
import aji.extract.GitHistory;
import aji.io.CalibrationFiles;
import aji.io.EstimateWriter;
import aji.io.OriginWriter;
import aji.io.ProvenanceFiles;
import aji.io.SlopWriter;
import aji.io.StyleBrief;
import aji.io.StyleFiles;
import aji.io.StyleWriter;
import aji.measure.Move;
import aji.model.Dep;
import aji.model.SystemModel;
import aji.moves.FixTrials;
import aji.moves.Proof;
import aji.score.Result;
import aji.shape.Conditions;
import aji.shape.Corpus;
import aji.shape.Provenance;
import aji.shape.SourceFile;
import aji.slop.Findings;
import aji.slop.Fix;
import aji.slop.Rule;
import aji.slop.Rules;
import aji.slop.grades.Calibration;
import aji.slop.grades.CommitEvidence;
import aji.slop.grades.Engine;
import aji.slop.grades.Evidence;
import aji.slop.grades.Origin;
import aji.slop.grades.Rulebook;
import aji.slop.grades.Slop;
import aji.spec.Language;
import aji.spec.ProjectSpec;
import aji.spec.Settings;
import aji.style.Profile;
import aji.text.Words;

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
 * @param faults     the patches that turned out to be wrong when they were compiled
 */
record TextRun(SlopWriter.Input input, String provenance, StyleWriter.Input style,
               EstimateWriter.Input estimate, Profile aiLines, List<Proof.Fault> faults) {

    /** The rows of a ranked list in the sections on the text. */
    static final int LISTED = 10;

    static TextRun of(Options options, ProjectSpec spec, Extractor.Extraction x,
            SystemModel model, Result score) throws IOException {
        Settings settings = spec.settings();
        checkRuleNames(options, settings);
        Corpus corpus = Extractor.corpus(spec, x);
        Provenance provenance = provenance(options, spec, corpus);
        List<Profile> baselines = profiles(firstGiven(options.baselines(), settings.baselines()));
        Rule.Context context = new Rule.Context(model, corpus, settings.options(), provenance,
                baselines.isEmpty() ? null : Profile.sum(baselines));

        List<Rule> rules = Engine.enabled(Rulebook.implemented(), settings, corpus.dialect(),
                options.rules());
        // Each patch is tried before anything is counted, since one that fails its trial becomes
        // advice.
        Tried tried = tried(options, spec, context, rules);
        FixTrials.Result trials = tried.trials();
        Slop slop = Slop.of(corpus, trials.findings());
        Calibration calibration = calibration(options, corpus, provenance, trials.findings());

        List<Profile> aiProfiles = profiles(firstGiven(options.aiProfiles(),
                settings.aiProfiles()));
        double threshold;

        if (Double.isNaN(options.threshold())) {
            threshold = Evidence.THRESHOLD;
        } else {
            threshold = options.threshold();
        }

        // A function is judged only with both sides known: how the author writes, and how a tool
        // does.
        Evidence.Model sides;

        if (baselines.isEmpty() || aiProfiles.isEmpty()) {
            sides = null;
        } else {
            sides = Evidence.Model.of(baselines, aiProfiles).without(trials.findings().gaveWay());
        }

        List<CommitEvidence.Judgment> commits = commits(corpus, provenance, trials.findings(),
                sides, threshold);
        Origin.LineVerdicts byCommit;

        if (commits.isEmpty()) {
            byCommit = null;
        } else {
            byCommit = (f, line) -> CommitEvidence.verdict(commits, provenance, f.path(), line);
        }

        EstimateWriter.Input estimate = null;
        if (sides != null || !commits.isEmpty()) {
            List<Evidence.Judgment> judged = List.of();

            if (sides != null) {
                judged = Evidence.judge(corpus, trials.findings(), sides, threshold);
            }

            estimate = new EstimateWriter.Input(baselines, aiProfiles, sides, judged, commits,
                    threshold, LISTED);
        }
        if (sides != null) {
            calibration = calibration.withSource(OriginWriter.EVIDENCE);
        }

        Origin origin = origin(options, corpus, provenance, trials.findings(), calibration, sides,
                estimate, byCommit);
        StyleWriter.Input style = StyleRun.of(options, spec, corpus, provenance, baselines, context,
                rules, trials.findings());
        return new TextRun(new SlopWriter.Input(corpus, trials, slop, origin, calibration,
                provenance, model, score, LISTED, Rulebook.implemented().size(), tried.notes()),
                options.provenance(), style, estimate,
                StyleRun.aiLines(spec, corpus, provenance, style, trials.findings()),
                tried.faults());
    }

    /**
     * @param notes what the report says of the reading and the compiling of C++
     */
    private record Tried(FixTrials.Result trials, List<Proof.Fault> faults, List<String> notes) {
    }

    /**
     * Runs the rules and tries their patches. Clang reads the C++ where a rule needs it, and
     * with {@code --findings fixes} every C++ patch that changes code is compiled.
     */
    private static Tried tried(Options options, ProjectSpec spec, Rule.Context context,
                               List<Rule> rules) throws IOException {
        boolean cpp = spec.language() == Language.CPP;
        boolean reads = rules.stream().anyMatch(r -> r.readsConditions(context));
        boolean proves = cpp && options.findings().equals("fixes");

        if (reads && options.profile() != null && !options.profile().equals("now")) {
            throw new IllegalArgumentException("--profile with a date cannot be used while a rule"
                    + " reads C++ with Clang, which can only read the files as they stand now."
                    + " Leave out the baseline, or switch the rule off in the project file");
        }

        if (!reads && !proves) {
            return new Tried(trials(spec, context, rules), List.of(), List.of());
        }

        try (Clang clang = Clang.of(spec, context.corpus())) {
            Rule.Context read = reads ? context.withConditions(clang.conditions()) : context;
            FixTrials.Result trials = trials(spec, read, rules);

            if (!proves) {
                return new Tried(trials, List.of(), notes(clang, read.conditions(), null));
            }

            Proof.Result proof = Proof.of(context.corpus(), trials, clang.build(),
                    line -> System.err.println("aji: " + line));
            return new Tried(proof.trials(), proof.faults(), notes(clang, read.conditions(),
                    proof));
        }
    }

    private static FixTrials.Result trials(ProjectSpec spec, Rule.Context context,
                                           List<Rule> rules) {
        return FixTrials.tryPatches(context, rules, Engine.run(context, rules),
                c -> dependencies(spec, c));
    }

    /** What the report says of Clang: what it read, what it did not, and what was compiled. */
    private static List<String> notes(Clang clang, Conditions read, Proof.Result proof) {
        List<String> notes = new ArrayList<>();

        if (read != null) {
            notes.add("The conditions were read by " + clang.describe() + ".");
            read.skipped().forEach((file, reason) -> notes.add("Not read, as the project file"
                    + " says: " + file + " (" + reason + ")"));
            read.unread().forEach((file, lines) -> notes.add("Not in Clang's tree, as in a"
                    + " branch that the build leaves out: && or || in " + file + ", lines "
                    + lines));
        }

        if (proof != null) {
            notes.add("The patches that change code were compiled: " + proof.sources()
                    + " sources, before and after.");
            proof.stored().forEach(source -> notes.add("The same machine code but for the text of"
                    + " code that a macro such as assert stores: " + source));
        }

        return notes;
    }

    /**
     * Refuses a rule identifier, in the project file or on the command line, that names no rule.
     */
    private static void checkRuleNames(Options options, Settings settings) throws IOException {
        for (Settings.RuleSetting r : settings.rules()) {
            if (Rules.info(r.id()) == null) {
                throw new IOException(options.input() + ": <rule id=\"" + r.id()
                        + "\"> names no rule");
            }
        }

        if (options.rules() != null) {
            for (String id : options.rules()) {
                if (Rules.info(id) == null) {
                    throw new IllegalArgumentException("--rule names no rule: " + id);
                }
            }
        }
    }

    /** Who wrote each line, as {@code --provenance} asks: nobody, the git history, or a table. */
    private static Provenance provenance(Options options, ProjectSpec spec, Corpus corpus)
            throws IOException {
        Settings settings = spec.settings();

        if (options.provenance().equals("none")) {
            return Provenance.none("");
        }

        if (options.provenance().equals("git")) {
            List<String> marks = new ArrayList<>(Words.AI_COMMIT_MARKS);
            marks.addAll(settings.aiPatterns());
            return GitHistory.read(spec.root(), corpus,
                    options.adopted().isEmpty() ? settings.adopted() : options.adopted(), marks);
        }

        return ProvenanceFiles.read(Path.of(options.provenance()), corpus);
    }

    /** The weights of the rules: measured on this project's lines, or read from another run. */
    private static Calibration calibration(Options options, Corpus corpus,
            Provenance provenance, Findings findings) throws IOException {
        Calibration calibration;

        if (provenance.recorded() || options.calibration() != null) {
            calibration = Calibration.of(corpus, provenance, findings);
        } else {
            calibration = Calibration.none();
        }

        if (options.calibration() != null) {
            Path table = Path.of(options.calibration());
            calibration = calibration.withWeights(CalibrationFiles.read(table),
                    table.toString().replace('\\', '/'));
        }

        return calibration;
    }

    /** The commits judged, or none when no commit has a pair of references at all. */
    private static List<CommitEvidence.Judgment> commits(Corpus corpus, Provenance provenance,
                                                          Findings findings, Evidence.Model sides,
                                                          double threshold) {
        List<CommitEvidence.Judgment> commits = CommitEvidence.judge(corpus, provenance,
                findings, sides, threshold);

        if (commits.stream().allMatch(j -> Double.isNaN(j.outside()) && Double.isNaN(j.own()))) {
            return List.of();
        }

        return commits;
    }

    /**
     * The share of AI-written code, when the provenance is recorded: by the verdicts of the
     * estimate where both of its sides are known, otherwise by the rules and their weights.
     */
    private static Origin origin(Options options, Corpus corpus, Provenance provenance,
                                 Findings findings, Calibration calibration, Evidence.Model sides,
                                 EstimateWriter.Input estimate, Origin.LineVerdicts byCommit) {
        if (options.provenance().equals("none")) {
            return null;
        }

        if (sides == null) {
            return Origin.of(corpus, provenance, findings, calibration, byCommit);
        }

        Map<String, Map<Integer, Integer>> verdicts = new HashMap<>();

        for (Evidence.Judgment j : estimate.judgments()) {
            verdicts.computeIfAbsent(j.file(), k -> new HashMap<>())
                    .put(j.function().fromLine(), j.verdict());
        }

        return Origin.of(corpus, provenance, (f, fn) -> verdicts
                .getOrDefault(f.path(), Map.of()).getOrDefault(fn.fromLine(), 0), byCommit, true);
    }

    /** What the command line names, or what the project file names when it names nothing. */
    private static List<String> firstGiven(List<String> option, List<String> setting) {
        return option != null ? option : setting;
    }

    private static List<Profile> profiles(List<String> files) throws IOException {
        List<Profile> out = new ArrayList<>();
        for (String file : files) {
            out.add(StyleFiles.readProfile(Path.of(file)));
        }
        return out;
    }

    /** The dependencies among the production files of a corpus, found as the model's were. */
    private static Set<Dep> dependencies(ProjectSpec spec, Corpus corpus) {
        List<SourceUnit> units = new ArrayList<>();

        for (SourceFile f : corpus.files()) {
            if (!f.test()) {
                units.add(new SourceUnit(f.path(), f.text()));
            }
        }

        if (spec.language() == Language.JAVA) {
            return JavaDeps.find(units).deps();
        }

        return CppDeps.find(units, spec.includeDirs()).deps();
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
        String judged = "";

        if (estimate != null) {
            judged = EstimateWriter.text(estimate, input.trials().findings());
        }

        return SlopWriter.text(input) + judged + StyleWriter.text(style);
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
            String forAi = EstimateWriter.patches(estimate, input.findings(),
                    input.provenance(), input.corpus());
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
            put(out, "origin.csv", OriginWriter.originCsv(input.origin()), names);
            put(out, "calibration.csv", OriginWriter.calibrationCsv(input.calibration()), names);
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
