package aji.slop.grades;

import aji.lex.Lexer;
import aji.shape.Corpus;
import aji.shape.Function;
import aji.shape.SourceFile;
import aji.slop.Finding;
import aji.slop.Findings;
import aji.slop.Rule;
import aji.slop.Rules;
import aji.style.Difference;
import aji.style.Feature;
import aji.style.Profile;
import aji.style.Style;
import aji.style.Tally;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.ToIntFunction;

/**
 * Judges each function by how it is written and by what the rules find in it: is it more like
 * the author's own code, or more like code recorded as AI-written?
 *
 * <p>There are two bodies of reference: the author's profile (a baseline, Section 14 of the
 * README) and a profile of lines recorded as AI-written. For each feature of {@link #USED}
 * and each rule, the function's own counts are more likely under one of the two than under
 * the other, and the logarithm of the ratio of the two likelihoods is that feature's part of
 * the evidence: a binomial likelihood for a share, a Poisson likelihood for a rate or for the
 * findings of a rule. No part may exceed {@link #LIMIT} either way, so that no single habit
 * decides, and the parts are added.
 *
 * <p>This is a naive Bayes classifier: it treats the features as independent, which they are
 * not, so the sum is no probability. A function is called AI-written at or above the
 * threshold and the author's at or below its negative, and the threshold is justified by the
 * false positive rate measured on the author's own code, not by the arithmetic.
 *
 * <p>Features that a formatter sets (where a brace stands, tabs, the length of a line) are
 * left out: they tell how a repository is configured, not who wrote a function.
 *
 * <p>Of the rules, only those on comments are evidence. With the other rules as well, the
 * estimate calls more of a person's code AI-written (README Section 21), and the rules of the
 * author's style restate features that are counted already.
 */
public final class Evidence {

    private Evidence() {
    }

    /** The most that one feature or rule adds to the evidence or takes from it. */
    public static final double LIMIT = 2.0;

    /** The evidence at which a function is judged, unless a run says otherwise. */
    public static final double THRESHOLD = 4.0;

    /** A function of fewer code lines shows too little and is not judged. */
    public static final int MIN_LINES = 5;

    /** The features that are evidence. */
    public static final List<Feature> USED = List.of(Feature.BRACED_BODIES,
            Feature.BLANK_LINES_IN_BODIES, Feature.COMMENTS_IN_BODIES, Feature.LOWER_CASE_COMMENTS,
            Feature.TRAILING_COMMENTS, Feature.BLOCK_COMMENTS, Feature.COMMENTED_FUNCTIONS,
            Feature.SHORT_NAMES, Feature.UNDERSCORE_NAMES, Feature.CAMEL_NAMES,
            Feature.PARENTHESIZED_OPERANDS, Feature.RETURN_PARENTHESIZED, Feature.TERNARIES,
            Feature.DECISIONS, Feature.EARLY_EXITS, Feature.NULL_CHECKS, Feature.CATCH_BLOCKS,
            Feature.QUALIFIED_NAMES);

    /**
     * The two bodies of reference.
     *
     * <p>A count of nothing would make a likelihood zero, so each side's value is smoothed.
     * For a function, one hit and one miss are added to a share, and half an occurrence to a
     * rate. That gives two sides of different sizes slightly different values where neither
     * has a single case; over the few lines of a function it comes to nothing, over the
     * hundreds of lines of a commit it does not. A model for commits ({@code pooled})
     * therefore adds its two cases, or its half occurrence, at the value of the two sides
     * taken together: two sides that show the same then give no evidence whatever their
     * sizes, and a feature or rule that neither side has a case of is no evidence at all.
     *
     * @param authorRules for each rule, its findings in the author's code and the lines read
     * @param aiRules     the same for the lines recorded as AI-written
     * @param pooled      whether the smoothing is at the value of the two sides together
     */
    public record Model(Tally author, Map<String, double[]> authorRules, Tally ai,
                        Map<String, double[]> aiRules, boolean pooled) {

        public Model(Tally author, Map<String, double[]> authorRules, Tally ai,
                     Map<String, double[]> aiRules) {
            this(author, authorRules, ai, aiRules, false);
        }

        /**
         * The same two bodies without some rules: those that gave way to the style of the
         * project that is judged. Their findings were taken out there, so no function has one,
         * and that would count as evidence for the side with fewer.
         */
        public Model without(Collection<String> rules) {
            Map<String, double[]> a = new LinkedHashMap<>(authorRules);
            Map<String, double[]> b = new LinkedHashMap<>(aiRules);
            rules.forEach(a::remove);
            rules.forEach(b::remove);
            return new Model(author, a, ai, b, pooled);
        }

        /** The same two bodies with the smoothing for commits. */
        public Model forCommits() {
            return new Model(author, authorRules, ai, aiRules, true);
        }

        /**
         * The share on the AI-written side and on the author's, from the hits and the cases
         * of each; null where the two together have no hit, or nothing but hits, and the
         * smoothing is pooled.
         */
        double[] shares(double aiHits, double aiBase, double authorHits, double authorBase) {
            if (!pooled) {
                return new double[] {(aiHits + 1) / (aiBase + 2),
                        (authorHits + 1) / (authorBase + 2)};
            }

            double both = (aiHits + authorHits) / (aiBase + authorBase);

            if (both <= 0 || both >= 1) {
                return null;
            }

            return new double[] { (aiHits + 2 * both) / (aiBase + 2),
                    (authorHits + 2 * both) / (authorBase + 2)};
        }

        /** The same for a rate in one line; null where the two together have no occurrence. */
        double[] rates(double aiHits, double aiBase, double authorHits, double authorBase) {
            if (!pooled) {
                return new double[] {(aiHits + 0.5) / aiBase, (authorHits + 0.5) / authorBase};
            }

            double both = (aiHits + authorHits) / (aiBase + authorBase);

            if (both <= 0) {
                return null;
            }

            return new double[] {(aiHits + 0.5) / (aiBase + 0.5 / both),
                    (authorHits + 0.5) / (authorBase + 0.5 / both)};
        }

        public static Model of(List<Profile> author, List<Profile> ai) {
            return new Model(Profile.sum(author), Profile.sumRules(author), Profile.sum(ai),
                    Profile.sumRules(ai));
        }

        /** Whether a feature was counted often enough on both sides to be evidence. */
        boolean usable(Feature f) {
            double few = f.kind() == Feature.Kind.SHARE ? Difference.FEW : Difference.FEW_LINES;
            return author.base(f) >= few && ai.base(f) >= few;
        }

        boolean usable(String rule) {
            double[] a = authorRules.get(rule);
            double[] b = aiRules.get(rule);
            Rule.Info info = Rules.info(rule);
            return a != null && b != null && a[1] >= Difference.FEW_LINES
                    && b[1] >= Difference.FEW_LINES
                    && (info == null || info.family() == Rule.Family.COMMENTS);
        }

        /** The features and rules that are evidence with these two bodies. */
        public List<String> used() {
            List<String> out = new ArrayList<>();
            USED.stream().filter(this::usable).forEach(f -> out.add(f.id()));
            authorRules.keySet().stream().filter(this::usable).forEach(out::add);
            return out;
        }
    }

    /** One feature's or rule's part of the evidence of a function. */
    public record Part(String id, double value) {
    }

    /**
     * What is said of one function.
     *
     * @param evidence the sum of the parts: above zero for AI-written
     * @param verdict  +1 AI-written, -1 the author's, 0 not judged
     * @param parts    the parts that are not zero, the largest first
     */
    public record Judgment(String file, Function function, double evidence, int verdict,
                            List<Part> parts) {

        public Judgment {
            parts = List.copyOf(parts);
        }
    }

    /**
     * Judges every function of the files that the findings read.
     *
     * @param threshold the evidence at which a function is judged
     */
    public static List<Judgment> judge(Corpus corpus, Findings findings, Model model,
                                        double threshold) {
        boolean java = corpus.dialect() == Lexer.Dialect.JAVA;
        Map<String, List<Finding>> byFile = new LinkedHashMap<>();
        findings.found().forEach(x -> byFile.computeIfAbsent(x.finding().file(),
                k -> new ArrayList<>()).add(x.finding()));
        List<Judgment> out = new ArrayList<>();

        for (SourceFile file : corpus.inScope()) {
            List<Function> functions = file.shape().functions();
            if (functions.isEmpty()) {
                continue;
            }
            // Each line counts for the function that holds it; bucket 0 is for the lines outside
            // every function.
            int[] bucket = new int[file.shape().lines() + 2];
            for (int k = 0; k < functions.size(); k++) {
                for (int n = functions.get(k).fromLine(); n <= Math.min(functions.get(k).toLine(),
                        file.shape().lines()); n++) {
                    bucket[n] = k + 1;
                }
            }
            Tally[] tallies = new Tally[functions.size() + 1];
            for (int k = 0; k < tallies.length; k++) {
                tallies[k] = new Tally();
            }
            Style.count(file, java, line -> bucket[line], tallies);
            for (int k = 0; k < functions.size(); k++) {
                Function fn = functions.get(k);
                out.add(judge(file, fn, tallies[k + 1], byFile.getOrDefault(file.path(), List.of()),
                        model, threshold));
            }
        }

        return out;
    }

    private static Judgment judge(SourceFile file, Function fn, Tally own, List<Finding> inFile,
                                   Model model, double threshold) {
        if (fn.codeLines() < MIN_LINES) {
            return new Judgment(file.path(), fn, 0, 0, List.of());
        }

        List<Part> parts = parts(own, fn.toLine() - fn.fromLine() + 1, rule -> {
            int count = 0;
            for (Finding g : inFile) {
                if (g.rule().equals(rule) && g.fromLine() >= fn.fromLine()
                        && g.fromLine() <= fn.toLine()) {
                    count++;
                }
            }
            return count;
        }, model);
        double evidence = parts.stream().mapToDouble(Part::value).sum();
        int verdict;

        if (evidence >= threshold) {
            verdict = 1;
        } else if (evidence <= -threshold) {
            verdict = -1;
        } else {
            verdict = 0;
        }

        return new Judgment(file.path(), fn, evidence, verdict, parts);
    }

    /**
     * The parts of the evidence of one set of lines, the largest first: one for each feature
     * of {@link #USED} that the lines have a case of, and one for each rule, where both sides
     * of the model counted it often enough.
     *
     * @param own   the counts of the features over the lines
     * @param lines the number of lines, for the rate of a rule's findings
     * @param found the number of findings of a rule in the lines
     */
    public static List<Part> parts(Tally own, double lines, ToIntFunction<String> found,
                                   Model model) {
        List<Part> parts = new ArrayList<>();

        for (Feature feature : USED) {
            if (model.usable(feature) && own.base(feature) > 0) {
                add(parts, feature.id(), part(feature, own, model));
            }
        }

        for (String rule : model.authorRules().keySet()) {
            if (!model.usable(rule)) {
                continue;
            }
            // A rule's findings are rare events in lines, so they are weighed as counts at a rate
            // and not as a share.
            double[] a = model.authorRules().get(rule);
            double[] b = model.aiRules().get(rule);
            double[] rates = model.rates(b[0], b[1], a[0], a[1]);
            if (rates != null) {
                add(parts, rule, poisson(found.applyAsInt(rule), lines, rates[0], rates[1]));
            }
        }

        parts.sort(Comparator.comparingDouble((Part p) -> -Math.abs(p.value())));
        return parts;
    }

    private static void add(List<Part> parts, String id, double value) {
        double kept = Math.max(-LIMIT, Math.min(LIMIT, value));
        if (kept != 0) {
            parts.add(new Part(id, kept));
        }
    }

    /** The logarithm of the likelihood ratio of a function's counts of one feature. */
    public static double part(Feature feature, Tally own, Model m) {
        double hits = own.hits(feature);
        double base = own.base(feature);

        if (feature.kind() == Feature.Kind.SHARE) {
            double[] p = m.shares(m.ai().hits(feature), m.ai().base(feature),
                    m.author().hits(feature), m.author().base(feature));

            if (p == null) {
                return 0;
            }

            return hits * Math.log(p[0] / p[1])
                    + (base - hits) * Math.log((1 - p[0]) / (1 - p[1]));
        }

        double[] r = m.rates(m.ai().hits(feature), m.ai().base(feature), m.author().hits(feature),
                m.author().base(feature));
        return r == null ? 0 : poisson(hits, base, r[0], r[1]);
    }

    /**
     * The logarithm of the ratio of two Poisson likelihoods of {@code hits} events in
     * {@code base} lines, for the rates {@code ai} and {@code author} in one line.
     */
    public static double poisson(double hits, double base, double ai, double author) {
        return hits * Math.log(ai / author) - base * (ai - author);
    }
}
