package aji.app;

import aji.extract.GitTree;
import aji.io.StyleWriter;
import aji.lex.Lexer;
import aji.shape.Corpus;
import aji.shape.Provenance;
import aji.shape.SourceFile;
import aji.slop.Finding;
import aji.slop.Findings;
import aji.slop.Rule;
import aji.slop.grades.Engine;
import aji.spec.ProjectSpec;
import aji.style.Difference;
import aji.style.Profile;
import aji.style.Style;
import aji.style.Tally;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

/** The part of a run that counts the style: of the project, before a date, and by author. */
final class StyleRun {

    private StyleRun() {
    }

    /**
     * The style of the project's production lines, counted apart by who wrote them, with the
     * baseline profiles it is compared with and the profile that the run was asked to write.
     */
    static StyleWriter.Input of(Options options, ProjectSpec spec, Corpus corpus,
                                Provenance provenance, List<Profile> baselines,
                                Rule.Context context, List<Rule> rules, Findings findings) {
        boolean java = corpus.dialect() == Lexer.Dialect.JAVA;
        Tally[] byLabel = {new Tally(), new Tally(), new Tally()};
        long[] lines = new long[byLabel.length];

        for (SourceFile file : corpus.inScope()) {
            if (file.test()) {
                continue;
            }
            Style.count(file, java, line -> provenance.label(file.path(), line), byLabel);
            for (int line = 1; line <= file.shape().lines(); line++) {
                lines[provenance.label(file.path(), line)] += file.line(line).isBlank() ? 0 : 1;
            }
        }

        List<String> notes = new ArrayList<>();
        Profile written = written(options, spec, corpus, context, rules, findings, notes);
        String adopted;

        if (options.adopted().isEmpty()) {
            adopted = spec.settings().adopted();
        } else {
            adopted = options.adopted();
        }

        Profile before = null;

        if (options.provenance().equals("git") && !adopted.isEmpty()) {
            before = before(spec, adopted, options.profile(), written, notes);
        }

        return new StyleWriter.Input(byLabel, lines, baselines, written, notes, before);
    }

    /**
     * The profile that {@code --profile} asks for: of the files as they stand, or as they
     * stood before a date; null when none is asked for or the snapshot could not be taken,
     * which the notes then say.
     */
    private static Profile written(Options options, ProjectSpec spec, Corpus corpus,
                                   Rule.Context context, List<Rule> rules, Findings findings,
                                   List<String> notes) {
        if (options.profile() == null) {
            return null;
        }

        if (options.profile().equals("now")) {
            Profile written = Profile.of(spec.name(), corpus, "now", "");
            return written.withRules(ruleCounts(rules, findings, corpus, written.lines(),
                    g -> true));
        }

        GitTree.Snapshot then = GitTree.asOf(spec, options.profile());
        notes.addAll(then.notes());

        if (!then.notes().isEmpty()) {
            notes.add("no profile was written");
            return null;
        }

        Profile written = Profile.of(spec.name(), then.corpus(), options.profile(),
                then.revision());
        Findings old = Engine.run(new Rule.Context(context.model(), then.corpus(),
                context.options(), Provenance.none(""), context.baseline()), rules);
        return written.withRules(ruleCounts(rules, old, then.corpus(), written.lines(),
                g -> true));
    }

    /**
     * The profile of the files as they stood at the adoption date, for the erosion before it:
     * the written profile when it is of that date, otherwise a snapshot; null when the
     * snapshot could not be taken, which the notes then say.
     */
    private static Profile before(ProjectSpec spec, String adopted, String profileDate,
                                  Profile written, List<String> notes) {
        if (adopted.equals(profileDate)) {
            return written;
        }

        GitTree.Snapshot then = GitTree.asOf(spec, adopted);

        if (!then.notes().isEmpty()) {
            then.notes().forEach(n -> notes.add("erosion before " + adopted + ": " + n));
            return null;
        }

        return Profile.of(spec.name(), then.corpus(), adopted, then.revision());
    }

    /**
     * The profile of the lines recorded as AI-written, for other runs to read as the
     * AI-written side of the estimate; null when the lines are too few.
     */
    static Profile aiLines(ProjectSpec spec, Corpus corpus, Provenance provenance,
                           StyleWriter.Input style, Findings findings) {
        long lines = style.lines()[Provenance.AI];

        if (lines < Difference.FEW_LINES) {
            return null;
        }

        int files = 0;

        for (SourceFile file : corpus.inScope()) {
            boolean any = false;
            for (int line = 1; line <= file.shape().lines() && !any && !file.test(); line++) {
                any = provenance.label(file.path(), line) == Provenance.AI;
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
     * The findings of each rule in the production files, with the lines they were found in.
     * A rule that gave way to the style of the house has no row: its findings were taken out,
     * and a row of zero would say that it looked and found nothing. The rules of the author's
     * style have none either: they run only against a baseline, and what they find is counted
     * as a feature already.
     */
    private static Map<String, double[]> ruleCounts(List<Rule> rules, Findings findings,
                                                    Corpus corpus, long lines,
                                                    Predicate<Finding> counts) {
        Map<String, double[]> out = new LinkedHashMap<>();

        for (Rule r : rules) {
            if (r.info().family() != Rule.Family.STYLE) {
                out.put(r.info().id(), new double[] {0, lines});
            }
        }

        findings.gaveWay().forEach(out::remove);

        for (Findings.Found found : findings.found()) {
            SourceFile f = corpus.get(found.finding().file());
            double[] c = out.get(found.finding().rule());
            if (c != null && f != null && !f.test() && counts.test(found.finding())) {
                c[0]++;
            }
        }

        return out;
    }
}
