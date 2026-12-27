package aji.slop.grades;

import aji.measure.Move;
import aji.shape.Corpus;
import aji.shape.Function;
import aji.shape.SourceFile;
import aji.slop.Finding;
import aji.slop.Findings;
import aji.slop.Rule;
import aji.slop.Rules;
import aji.slop.cuts.Extract;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The three grades of the text, each lower when better, over the production files that the
 * findings read (the tests, the generated files and the vendored files are counted apart).
 *
 * <ul>
 * <li><em>Finding density</em>: weighted findings per 1000 code lines. A finding weighs its
 *     strength times the weight of its rule's tier, and the sum of one rule is capped, so that
 *     one noisy rule cannot dominate (the tiers and the cap follow aislop).</li>
 * <li><em>Erosion</em> (Orlanski et al., 2026, Section 2.3, equations 2 and 3): the mass of a
 *     function is its cyclomatic complexity times the square root of its code lines; erosion is the
 *     mass of the functions with complexity above 10 divided by the mass of all functions.</li>
 * <li><em>Duplication</em>: the share of code lines that lie inside a duplicate.</li>
 * </ul>
 *
 * @param totals     the counts behind the three grades
 * @param byRule     the findings of each rule that ran, in the order of the rule table
 * @param files      every production file read, with its counts
 * @param eroded     the functions with complexity above 10, heaviest first
 * @param production the production files read
 * @param tests      the test files read
 * @param outOfScope the generated and vendored files, which are not read
 * @param noUnits    the files read whose functions were not found
 * @param functions  the functions found in the production files
 * @param inTests    the findings in test files, which the density leaves out
 */
public record Slop(Totals totals, List<RuleCount> byRule, List<FileCount> files,
                   List<Eroded> eroded, int production, int tests, int outOfScope, int noUnits,
                   int functions, int inTests) {

    /** A function is eroded when its cyclomatic complexity is above this. */
    public static final int COMPLEX = Extract.COMPLEX;

    /** The project size at which a rule's cap has its stated value; larger projects scale it. */
    public static final int CAP_FILES = 10;

    public Slop {
        byRule = List.copyOf(byRule);
        files = List.copyOf(files);
        eroded = List.copyOf(eroded);
    }

    /**
     * The counts behind the grades.
     *
     * @param codeLines      code lines of the production files read
     * @param duplicateLines those among them that lie inside a duplicate
     * @param findings       weighted findings, each rule capped
     * @param erodedMass     the mass of the functions with complexity above 10
     * @param mass           the mass of all functions
     */
    public record Totals(double codeLines, double duplicateLines, double findings,
                         double erodedMass, double mass) {

        public Totals plus(Move.TextChange c) {
            return new Totals(Math.max(0, codeLines + c.lines()),
                    Math.max(0, duplicateLines + c.duplicateLines()),
                    Math.max(0, findings + c.findings()), Math.max(0, erodedMass + c.erodedMass()),
                    Math.max(0, mass + c.mass()));
        }

        /** Weighted findings per 1000 code lines; NaN when no code was read. */
        public double density() {
            return codeLines > 0 ? 1000 * findings / codeLines : Double.NaN;
        }

        /** The share of complexity mass in eroded functions; NaN when no function was found. */
        public double erosion() {
            return mass > 0 ? erodedMass / mass : Double.NaN;
        }

        /** The share of code lines inside a duplicate; NaN when no code was read. */
        public double duplication() {
            return codeLines > 0 ? duplicateLines / codeLines : Double.NaN;
        }
    }

    /**
     * @param count    the findings of the rule in production files
     * @param weighted their weight before the cap
     * @param cap      the cap for a project of this size
     */
    public record RuleCount(Rule.Info info, int count, double weighted, double cap) {

        /** What the rule adds to the density's numerator. */
        public double counted() {
            return Math.min(weighted, cap);
        }
    }

    /** One production file: its findings, lines and masses. */
    public record FileCount(String file, int findings, double weighted, int codeLines,
                            int duplicateLines, double erodedMass, double mass) {

        /** What deleting the file takes from the totals; the cap of a rule is left aside. */
        public Move.TextChange removal() {
            return new Move.TextChange(-codeLines, -duplicateLines, -weighted, -erodedMass, -mass);
        }
    }

    /** A function with complexity above 10. */
    public record Eroded(String file, String function, int line, int complexity, int codeLines,
                         double mass) {
    }

    public static Slop of(Corpus corpus, Findings findings) {
        Map<String, double[]> perFile = new LinkedHashMap<>();   // Findings, weight
        Map<String, double[]> perRule = new LinkedHashMap<>();   // Count, weight
        Map<String, Rule.Info> infos = new LinkedHashMap<>();
        findings.ran().forEach(i -> infos.put(i.id(), i));

        // A faulty suppression comment is reported under a rule that no one runs by name.
        infos.put(Rules.SUPPRESSION.id(), Rules.SUPPRESSION);
        int inTests = 0;

        for (Findings.Found found : findings.found()) {
            Finding finding = found.finding();
            SourceFile file = corpus.get(finding.file());
            if (file == null || !file.inScope()) {
                continue;
            }
            // The density covers production code alone, so findings in tests are only counted.
            if (file.test()) {
                inTests++;
                continue;
            }
            Rule.Info info = infos.getOrDefault(finding.rule(), Rules.info(finding.rule()));
            double weight = finding.strength() * (info == null ? 1.0 : info.tier().weight());
            double[] a = perFile.computeIfAbsent(finding.file(), k -> new double[2]);
            a[0]++;
            a[1] += weight;
            double[] r = perRule.computeIfAbsent(finding.rule(), k -> new double[2]);
            r[0]++;
            r[1] += weight;
        }

        List<FileCount> files = new ArrayList<>();
        List<Eroded> eroded = new ArrayList<>();
        int production = 0;
        int tests = 0;
        int outOfScope = 0;
        int noUnits = 0;
        int functions = 0;
        double codeLines = 0;
        double duplicate = 0;
        double erodedMass = 0;
        double mass = 0;

        for (SourceFile file : corpus.files()) {
            if (!file.inScope()) {
                outOfScope++;
                continue;
            }
            noUnits += file.shape().unitsFound() ? 0 : 1;
            if (file.test()) {
                tests++;
                continue;
            }
            production++;
            double fileEroded = 0;
            double fileMass = 0;
            for (Function fn : file.shape().functions()) {
                functions++;
                fileMass += fn.mass();
                if (fn.complexity() > COMPLEX) {
                    fileEroded += fn.mass();
                    eroded.add(new Eroded(file.path(), fn.name(), fn.fromLine(), fn.complexity(),
                            fn.codeLines(), fn.mass()));
                }
            }
            BitSet dup = findings.duplicateLines().get(file.path());
            int dupLines = dup == null ? 0 : dup.cardinality();
            double[] a = perFile.getOrDefault(file.path(), new double[2]);
            files.add(new FileCount(file.path(), (int) a[0], a[1], file.shape().codeLines(),
                    dupLines, fileEroded, fileMass));
            codeLines += file.shape().codeLines();
            duplicate += dupLines;
            erodedMass += fileEroded;
            mass += fileMass;
        }

        // The cap of a rule was set for a project of CAP_FILES files, so it grows with a larger
        // one.
        double scale = Math.max(1.0, (double) production / CAP_FILES);
        List<RuleCount> byRule = new ArrayList<>();
        double weighted = 0;

        for (Rule.Info info : infos.values()) {
            double[] r = perRule.get(info.id());
            if (r == null && info == Rules.SUPPRESSION) {
                continue;
            }
            RuleCount rc = new RuleCount(info, r == null ? 0 : (int) r[0], r == null ? 0 : r[1],
                    info.cap() * scale);
            byRule.add(rc);
            weighted += rc.counted();
        }

        eroded.sort(Comparator.comparingDouble(Eroded::mass).reversed()
                .thenComparing(Eroded::file).thenComparingInt(Eroded::line));
        return new Slop(new Totals(codeLines, duplicate, weighted, erodedMass, mass), byRule,
                files, eroded, production, tests, outOfScope, noUnits, functions, inTests);
    }

    /** The counts of one file, or null when the file was not read as production code. */
    public FileCount file(String path) {
        return files.stream().filter(f -> f.file().equals(path)).findFirst().orElse(null);
    }
}
