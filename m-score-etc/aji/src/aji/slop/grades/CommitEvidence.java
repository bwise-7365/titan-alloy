package aji.slop.grades;

import aji.lex.Lexer;
import aji.shape.Corpus;
import aji.shape.Provenance;
import aji.shape.SourceFile;
import aji.slop.Findings;
import aji.slop.Rule;
import aji.style.Difference;
import aji.style.Feature;
import aji.style.Style;
import aji.style.Tally;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Judges each commit as one unit: all the lines that it last changed, in whatever files and
 * functions they stand.
 *
 * <p>The record of who wrote a line is a record of commits, so the lines of one commit have
 * one author as far as the record can say. A commit also shows far more than a function does:
 * a function of ten lines has too few cases of most features to say much, and the lines of a
 * commit are counted in hundreds.
 *
 * <p>The evidence of a commit is counted as that of a function is ({@link Evidence}), under
 * two pairs of references, and the two sums are added:
 * <ul>
 * <li><em>outside</em>: the author's profile and the profile of AI-written lines that the
 * project names, which come from other code;</li>
 * <li><em>own</em>: the lines of this project that the record gives to a person, and those it
 * gives to an AI tool, with the lines of the commit that is judged left out. It is used when
 * each of the two still has {@link Difference#FEW_LINES} code lines.</li>
 * </ul>
 * The first pair knows much code and not this project's habits; the second knows the
 * project's habits from few lines. A commit is judged where the sum reaches {@link #FACTOR}
 * times the threshold of a function: where both pairs are there, their mean must reach the
 * threshold, and one pair alone must reach twice as much.
 *
 * <p>With a commit's lines in the hundreds, most features reach the limit of
 * {@link Evidence#LIMIT} one way or the other, so the sum is close to a vote of the features.
 */
public final class CommitEvidence {

    private CommitEvidence() {
    }

    /** A commit is judged at this many times the threshold of a function. */
    public static final double FACTOR = 2.0;

    /**
     * What is said of one commit.
     *
     * @param codeLines the code lines of production files that the commit last changed
     * @param files     the production files that hold them
     * @param outside   the evidence under the references from other code; NaN without them
     * @param own       the evidence under the project's own recorded lines; NaN where they
     *                  are too few
     * @param evidence  the sum of the two that are there: above zero for AI-written
     * @param verdict   +1 AI-written, -1 the author's, 0 not judged
     * @param parts     the parts of the sum that are not zero, the largest first
     */
    public record Judgment(Provenance.Commit commit, int codeLines, int files, double outside,
                            double own, double evidence, int verdict, List<Evidence.Part> parts) {

        public Judgment {
            parts = List.copyOf(parts);
        }
    }

    /** The counts of one set of lines: the features, the code lines, and each rule's findings. */
    private static final class Counts {
        final Tally tally = new Tally();
        final Map<String, Integer> found = new LinkedHashMap<>();
        int codeLines;
        int lines;
        int files;

        /** Adds another's counts, or with {@code sign} -1 takes them away. */
        void add(Counts o, int sign) {
            for (Feature f : Feature.values()) {
                tally.add(f, sign * o.tally.hits(f), sign * o.tally.base(f));
            }

            o.found.forEach((rule, n) -> found.merge(rule, sign * n, Integer::sum));
            codeLines += sign * o.codeLines;
            lines += sign * o.lines;
        }

        Map<String, double[]> rules(List<String> ran) {
            Map<String, double[]> out = new LinkedHashMap<>();
            ran.forEach(rule -> out.put(rule, new double[] {found.getOrDefault(rule, 0), lines}));
            return out;
        }
    }

    /**
     * Judges every commit of the record; the list is in the order of the record's commits.
     * It is empty when the record names no commits.
     *
     * @param outside   the references from other code, or null
     * @param threshold the evidence at which a function is judged
     */
    public static List<Judgment> judge(Corpus corpus, Provenance provenance, Findings findings,
                                        Evidence.Model outside, double threshold) {
        int n = provenance.commits().size();
        if (n == 0) {
            return List.of();
        }
        Counts[] of = counts(corpus, provenance, findings, n);
        List<String> ran = findings.ran().stream().map(Rule.Info::id)
                .filter(id -> !findings.gaveWay().contains(id)).toList();
        Counts person = new Counts();
        Counts ai = new Counts();
        for (int k = 0; k < n; k++) {
            byte label = provenance.commits().get(k).label();
            if (label != Provenance.NONE) {
                (label == Provenance.AI ? ai : person).add(of[k + 1], 1);
            }
        }

        List<Judgment> out = new ArrayList<>();
        for (int k = 0; k < n; k++) {
            Provenance.Commit commit = provenance.commits().get(k);
            Counts c = of[k + 1];
            // The commit under judgment is taken out of the references first, or it would speak
            // for itself.
            Evidence.Model own = own(person, ai, c, commit.label(), ran);
            if (c.codeLines < Evidence.MIN_LINES || (outside == null && own == null)) {
                out.add(new Judgment(commit, c.codeLines, c.files, Double.NaN, Double.NaN, 0, 0,
                        List.of()));
            } else {
                out.add(judgment(commit, c, outside, own, threshold));
            }
        }
        return out;
    }

    /**
     * The counts of every commit's lines in the production files; entry 0 holds the lines
     * that have no commit.
     */
    private static Counts[] counts(Corpus corpus, Provenance provenance, Findings findings,
                                   int n) {
        boolean java = corpus.dialect() == Lexer.Dialect.JAVA;
        Counts[] of = new Counts[n + 1];
        Tally[] tallies = new Tally[n + 1];

        for (int k = 0; k <= n; k++) {
            of[k] = new Counts();
            tallies[k] = of[k].tally;
        }

        for (SourceFile file : corpus.inScope()) {
            if (file.test()) {
                continue;
            }
            Style.count(file, java, line -> provenance.commit(file.path(), line) + 1, tallies);
            boolean[] code = new boolean[file.shape().lines() + 2];
            file.code().forEach(t -> {
                for (int l = t.line(); l <= Math.min(t.endLine(), file.shape().lines()); l++) {
                    code[l] = true;
                }
            });
            boolean[] here = new boolean[n + 1];
            for (int l = 1; l <= file.shape().lines(); l++) {
                Counts c = of[provenance.commit(file.path(), l) + 1];
                c.codeLines += code[l] ? 1 : 0;
                c.lines += file.line(l).isBlank() ? 0 : 1;
                c.files += here[provenance.commit(file.path(), l) + 1] ? 0 : 1;
                here[provenance.commit(file.path(), l) + 1] = true;
            }
        }

        for (Findings.Found found : findings.found()) {
            SourceFile f = corpus.get(found.finding().file());
            if (f != null && !f.test()) {
                of[provenance.commit(f.path(), found.finding().fromLine()) + 1].found
                        .merge(found.finding().rule(), 1, Integer::sum);
            }
        }

        return of;
    }

    /** The judgment of one commit under the pairs of references that are there. */
    private static Judgment judgment(Provenance.Commit commit, Counts c, Evidence.Model outside,
                                       Evidence.Model own, double threshold) {
        Map<String, Double> sum = new LinkedHashMap<>();
        double fromOutside = outside == null ? Double.NaN : add(sum, c, outside.forCommits());
        double fromOwn = own == null ? Double.NaN : add(sum, c, own);
        double evidence = (outside == null ? 0 : fromOutside) + (own == null ? 0 : fromOwn);
        List<Evidence.Part> parts = new ArrayList<>();
        sum.forEach((id, value) -> {
            if (value != 0) {
                parts.add(new Evidence.Part(id, value));
            }
        });
        parts.sort(Comparator.comparingDouble((Evidence.Part p) -> -Math.abs(p.value())));
        double at = FACTOR * threshold;
        int verdict = 0;

        if (evidence >= at) {
            verdict = 1;
        } else if (evidence <= -at) {
            verdict = -1;
        }

        return new Judgment(commit, c.codeLines, c.files, fromOutside, fromOwn, evidence, verdict,
                parts);
    }

    /**
     * The project's own two sides for judging one commit: the recorded lines without those of
     * the commit itself. Null where either side is then too small to be a reference.
     */
    private static Evidence.Model own(Counts person, Counts ai, Counts commit, byte label,
                                      List<String> ran) {
        Counts author = new Counts();
        author.add(person, 1);
        Counts tool = new Counts();
        tool.add(ai, 1);

        if (label == Provenance.PERSON) {
            author.add(commit, -1);
        } else if (label == Provenance.AI) {
            tool.add(commit, -1);
        }

        if (author.codeLines < Difference.FEW_LINES || tool.codeLines < Difference.FEW_LINES) {
            return null;
        }

        return new Evidence.Model(author.tally, author.rules(ran), tool.tally, tool.rules(ran),
                true);
    }

    /** Adds the parts of a commit's evidence under one model to the sums; returns their total. */
    private static double add(Map<String, Double> sum, Counts c, Evidence.Model model) {
        double total = 0;

        for (Evidence.Part p : Evidence.parts(c.tally, c.lines,
                rule -> c.found.getOrDefault(rule, 0), model)) {
            sum.merge(p.id(), p.value(), Double::sum);
            total += p.value();
        }

        return total;
    }

    /** The verdict of the commit of a line: +1, -1, or 0 where it has no commit or no verdict. */
    public static int verdict(List<Judgment> judged, Provenance provenance, String file,
                              int line) {
        int commit = provenance.commit(file, line);
        return commit < 0 || commit >= judged.size() ? 0 : judged.get(commit).verdict();
    }
}
