package aji.slop.grades;

import aji.shape.Corpus;
import aji.shape.Function;
import aji.shape.Provenance;
import aji.shape.SourceFile;
import aji.slop.Finding;
import aji.slop.Findings;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The share of the code that was written with an AI tool. It describes the code and suggests
 * no change.
 *
 * <p>Each code line of a production file is counted once. Where the provenance records it,
 * the record decides: AI-written, or a person's by the adoption date. Every other line is
 * estimated with the function that holds it: a verdict of AI-written makes the function's
 * unrecorded lines AI-written by estimate, a verdict of a person's makes them a person's by
 * estimate, and no verdict leaves them unknown, as are unrecorded lines outside every
 * function. Where the commit of a line has a verdict ({@link CommitEvidence}), that verdict
 * goes before the function's, and it reaches the lines outside every function as well.
 *
 * <p>The verdicts come from {@link Evidence} when a baseline of the author and a profile of
 * AI-written lines are given. Without them they come from the weights of the
 * {@link Calibration}: the weights of the findings in a function are added, each times the
 * strength of its finding, and a sum at or above {@link #THRESHOLD}, or at or below its
 * negative, is a verdict.
 *
 * <p>The share is an interval. Its lower end counts the lines recorded or estimated as
 * AI-written; its upper end adds the unknown lines.
 *
 * @param files      one row for each production file read
 * @param tests      the same counts over the test files, which the share leaves out
 * @param recorded   whether any provenance was recorded
 * @param calibrated whether the estimate can give a verdict at all
 * @param judged     what the estimate says of the functions whose author is recorded
 * @param tried      what the verdicts of commits and functions together say of the lines
 *                   whose author is recorded; null when no commit was judged
 */
public record Origin(List<FileRow> files, Counts tests, boolean recorded, boolean calibrated,
                     Judged judged, Tried tried) {

    public static final double THRESHOLD = 1.0;

    public Origin {
        files = List.copyOf(files);
    }

    /** Says what the estimate makes of a function: +1 AI-written, -1 a person's, 0 nothing. */
    public interface Verdicts {
        int of(SourceFile file, Function function);
    }

    /** Says what the estimate makes of the commit of a line: +1, -1, or 0 for nothing. */
    public interface LineVerdicts {
        int of(SourceFile file, int line);
    }

    /**
     * The verdicts of commits and functions together, tried on the code lines of production
     * files whose author the record names. The verdict of a recorded commit was reached with
     * its own lines left out of the references, so the trial is a fair one.
     */
    public record Tried(int aiLines, int aiAsAi, int aiAsPerson, int personLines,
                        int personAsAi, int personAsPerson) {

        static final Tried ZERO = new Tried(0, 0, 0, 0, 0, 0);

        Tried plus(Tried o) {
            return new Tried(aiLines + o.aiLines, aiAsAi + o.aiAsAi, aiAsPerson + o.aiAsPerson,
                    personLines + o.personLines, personAsAi + o.personAsAi,
                    personAsPerson + o.personAsPerson);
        }

        /** The share of a person's lines that are judged AI-written; NaN without any. */
        public double falsePositiveRate() {
            return personLines > 0 ? (double) personAsAi / personLines : Double.NaN;
        }

        /** The share of the AI-written lines that are judged so; NaN without any. */
        public double foundRate() {
            return aiLines > 0 ? (double) aiAsAi / aiLines : Double.NaN;
        }
    }

    /** Code lines by who wrote them. The six parts add up to {@code code}. */
    public record Counts(int code, int aiRecorded, int personRecorded, int aiEstimated,
                         int personEstimated, int unknown) {

        static final Counts ZERO = new Counts(0, 0, 0, 0, 0, 0);

        Counts plus(Counts o) {
            return new Counts(code + o.code, aiRecorded + o.aiRecorded,
                    personRecorded + o.personRecorded, aiEstimated + o.aiEstimated,
                    personEstimated + o.personEstimated, unknown + o.unknown);
        }

        /** The lower end of the share: recorded or estimated as AI-written. NaN without code. */
        public double low() {
            return code > 0 ? (double) (aiRecorded + aiEstimated) / code : Double.NaN;
        }

        /** The upper end: the lower end and the unknown lines. */
        public double high() {
            return code > 0 ? (double) (aiRecorded + aiEstimated + unknown) / code : Double.NaN;
        }
    }

    public record FileRow(String file, Counts counts) {
    }

    /**
     * The estimate tried on the functions whose author the provenance records. A function is
     * taken as AI-written, or as a person's, when the greater part of its code lines is
     * recorded so. The record plays no part in the verdict, so these counts show how often the
     * estimate is right. When the estimate was fitted to the same lines the trial flatters;
     * with references from other code it is a fair one.
     *
     * <p>Each count is given for the functions and for their code lines: of those recorded
     * as AI-written, how many the estimate calls AI-written and how many a person's; and the
     * same of those that are a person's, where "called AI-written" is a false positive.
     */
    public record Judged(int aiFunctions, int aiFunctionsAsAi, int aiFunctionsAsPerson,
                         int personFunctions, int personFunctionsAsAi,
                         int personFunctionsAsPerson, int aiLines, int aiLinesAsAi,
                         int aiLinesAsPerson, int personLines, int personLinesAsAi,
                         int personLinesAsPerson) {

        static final Judged ZERO = new Judged(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0);

        Judged plus(Judged o) {
            return new Judged(aiFunctions + o.aiFunctions, aiFunctionsAsAi + o.aiFunctionsAsAi,
                    aiFunctionsAsPerson + o.aiFunctionsAsPerson,
                    personFunctions + o.personFunctions,
                    personFunctionsAsAi + o.personFunctionsAsAi,
                    personFunctionsAsPerson + o.personFunctionsAsPerson, aiLines + o.aiLines,
                    aiLinesAsAi + o.aiLinesAsAi, aiLinesAsPerson + o.aiLinesAsPerson,
                    personLines + o.personLines, personLinesAsAi + o.personLinesAsAi,
                    personLinesAsPerson + o.personLinesAsPerson);
        }

        /** The share of a person's lines that the estimate calls AI-written; NaN without any. */
        public double falsePositiveRate() {
            return personLines > 0 ? (double) personLinesAsAi / personLines : Double.NaN;
        }

        /** The same share of a person's functions. */
        public double functionFalsePositiveRate() {
            if (personFunctions > 0) {
                return (double) personFunctionsAsAi / personFunctions;
            }

            return Double.NaN;
        }

        /** The share of the AI-written lines that the estimate calls so; NaN without any. */
        public double foundRate() {
            return aiLines > 0 ? (double) aiLinesAsAi / aiLines : Double.NaN;
        }

        /** The same share of the AI-written functions. */
        public double functionFoundRate() {
            return aiFunctions > 0 ? (double) aiFunctionsAsAi / aiFunctions : Double.NaN;
        }
    }

    /** The counts of one file and what the estimate says of its recorded functions. */
    private record Counted(Counts counts, Judged judged, Tried tried) {
    }

    /** The share with the verdicts of the calibration's weights. */
    public static Origin of(Corpus corpus, Provenance provenance, Findings findings,
                            Calibration calibration) {
        return of(corpus, provenance, findings, calibration, null);
    }

    /** The same, with the verdicts of the commits going before those of the weights. */
    public static Origin of(Corpus corpus, Provenance provenance, Findings findings,
                            Calibration calibration, LineVerdicts byCommit) {
        Map<String, List<Finding>> byFile = new HashMap<>();
        findings.found().forEach(x -> byFile.computeIfAbsent(x.finding().file(),
                k -> new ArrayList<>()).add(x.finding()));
        Verdicts byWeights = (f, fn) -> {
            double sum = 0;
            for (Finding g : byFile.getOrDefault(f.path(), List.of())) {
                if (g.fromLine() >= fn.fromLine() && g.fromLine() <= fn.toLine()) {
                    sum += calibration.weight(g.rule()) * g.strength();
                }
            }

            if (sum >= THRESHOLD) {
                return 1;
            }

            if (sum <= -THRESHOLD) {
                return -1;
            }

            return 0;
        };
        return of(corpus, provenance, byWeights, byCommit,
                calibration.rows().stream().anyMatch(r -> r.weight() != 0));
    }

    /**
     * @param calibrated whether the verdicts rest on anything, for the report
     */
    public static Origin of(Corpus corpus, Provenance provenance, Verdicts verdicts,
                            boolean calibrated) {
        return of(corpus, provenance, verdicts, null, calibrated);
    }

    /**
     * @param byCommit   the verdicts of the commits, which go before those of the functions;
     *                   null when no commit was judged
     * @param calibrated whether the verdicts rest on anything, for the report
     */
    public static Origin of(Corpus corpus, Provenance provenance, Verdicts verdicts,
                            LineVerdicts byCommit, boolean calibrated) {
        List<FileRow> rows = new ArrayList<>();
        Counts tests = Counts.ZERO;
        Judged judged = Judged.ZERO;
        Tried tried = Tried.ZERO;

        for (SourceFile file : corpus.inScope()) {
            Counted c = count(file, provenance, verdicts, byCommit);
            if (file.test()) {
                tests = tests.plus(c.counts());
            } else {
                rows.add(new FileRow(file.path(), c.counts()));
                judged = judged.plus(c.judged());
                tried = tried.plus(c.tried());
            }
        }

        return new Origin(rows, tests, provenance.recorded(), calibrated, judged,
                byCommit == null ? null : tried);
    }

    private static Counted count(SourceFile file, Provenance provenance, Verdicts verdicts,
                                 LineVerdicts byCommit) {
        int lines = file.shape().lines();
        boolean[] code = new boolean[lines + 2];
        file.code().forEach(t -> {
            for (int l = t.line(); l <= Math.min(t.endLine(), lines); l++) {
                code[l] = true;
            }
        });
        ByFunction functions = functions(file, provenance, verdicts, code);

        int[] n = new int[LineKind.values().length];
        int[] t = new int[6];
        for (int l = 1; l <= lines; l++) {
            if (!code[l]) {
                continue;
            }
            int ofCommit = byCommit == null ? 0 : byCommit.of(file, l);
            int verdict = ofCommit != 0 ? ofCommit : functions.verdict()[l];
            byte label = provenance.label(file.path(), l);
            n[LineKind.of(label, verdict).ordinal()]++;
            if (label != Provenance.NONE) {
                int at = label == Provenance.AI ? 0 : 3;
                t[at]++;
                t[at + 1] += verdict > 0 ? 1 : 0;
                t[at + 2] += verdict < 0 ? 1 : 0;
            }
        }
        int all = Arrays.stream(n).sum();
        return new Counted(new Counts(all, n[0], n[1], n[2], n[3], n[4]), functions.judged(),
                new Tried(t[0], t[1], t[2], t[3], t[4], t[5]));
    }

    /** Where a code line counts, in the order of the fields of {@link Counts}. */
    private enum LineKind {
        AI_RECORDED, PERSON_RECORDED, AI_ESTIMATED, PERSON_ESTIMATED, UNKNOWN;

        /** The record goes before the verdict. */
        static LineKind of(byte label, int verdict) {
            if (label == Provenance.AI) {
                return AI_RECORDED;
            }

            if (label == Provenance.PERSON) {
                return PERSON_RECORDED;
            }

            if (verdict == 0) {
                return UNKNOWN;
            }

            return verdict > 0 ? AI_ESTIMATED : PERSON_ESTIMATED;
        }
    }

    /**
     * What the verdicts on the functions of a file give.
     *
     * @param verdict for each line, the verdict of its function: +1 AI, -1 a person, 0 unknown
     * @param judged  the verdicts beside the record, for the functions that have one
     */
    private record ByFunction(int[] verdict, Judged judged) {
    }

    private static ByFunction functions(SourceFile file, Provenance provenance, Verdicts verdicts,
                                        boolean[] code) {
        int lines = file.shape().lines();
        int[] verdict = new int[lines + 2];
        int[] j = new int[12];

        for (Function fn : file.shape().functions()) {
            int v = verdicts.of(file, fn);
            int[] byLabel = new int[3];
            for (int l = fn.fromLine(); l <= Math.min(fn.toLine(), lines); l++) {
                verdict[l] = v;
                if (code[l]) {
                    byLabel[provenance.label(file.path(), l)]++;
                }
            }
            int all = byLabel[0] + byLabel[1] + byLabel[2];
            int at;

            if (2 * byLabel[Provenance.AI] > all) {
                at = 0;
            } else if (2 * byLabel[Provenance.PERSON] > all) {
                at = 3;
            } else {
                at = -1;
            }

            if (at >= 0) {                                  // The greater part is recorded so
                j[at]++;
                j[at + 6] += all;
                if (v != 0) {
                    j[at + (v > 0 ? 1 : 2)]++;
                    j[at + 6 + (v > 0 ? 1 : 2)] += all;
                }
            }
        }

        return new ByFunction(verdict, new Judged(j[0], j[1], j[2], j[3], j[4], j[5], j[6], j[7],
                j[8], j[9], j[10], j[11]));
    }

    /** The counts over all production files. */
    public Counts total() {
        Counts c = Counts.ZERO;
        for (FileRow r : files) {
            c = c.plus(r.counts());
        }
        return c;
    }

    /** The counts over some of the files, e.g. those of a folder, a layer or a module. */
    public Counts of(Collection<String> paths) {
        Set<String> wanted = new HashSet<>(paths);
        Counts c = Counts.ZERO;

        for (FileRow r : files) {
            if (wanted.contains(r.file())) {
                c = c.plus(r.counts());
            }
        }

        return c;
    }
}
