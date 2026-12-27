package aji.slop.grades;

import aji.shape.Corpus;
import aji.shape.Provenance;
import aji.shape.SourceFile;
import aji.slop.Findings;
import aji.slop.Rule;

import java.util.ArrayList;
import java.util.List;

/**
 * How often each rule fires in the lines recorded as AI-written and in the lines a person
 * wrote before the adoption date. The rate in the second is the project's baseline. The
 * weight of a rule in the estimate of the AI share comes from the two rates.
 *
 * <p>A finding is counted under the label of its first line. The rates are per 1000 non-blank
 * lines of the files the findings read. The weight is the natural logarithm of the ratio of
 * the two rates, each with {@link #SMOOTHING} added, kept within plus and minus
 * {@link #LIMIT}. It is zero when the rule has fewer than {@link #MIN_FINDINGS} labeled
 * findings, or when either side has fewer than {@link #MIN_LINES} lines: too little to judge.
 *
 * @param aiLines     the non-blank lines recorded as AI-written
 * @param personLines the non-blank lines that are a person's by the date
 * @param otherLines  the non-blank lines with no record
 * @param rows        one row for each rule that ran
 * @param source      where the weights come from: "" for the lines of this project, or the
 *                    name of the table of another run
 */
public record Calibration(long aiLines, long personLines, long otherLines, List<Row> rows,
                          String source) {

    public static final int MIN_FINDINGS = 5;
    public static final int MIN_LINES = 500;
    public static final double SMOOTHING = 0.05;
    public static final double LIMIT = 3.0;

    public Calibration {
        rows = List.copyOf(rows);
    }

    /**
     * @param inAi     the findings whose first line is recorded as AI-written
     * @param inPerson those whose first line is a person's by the date
     * @param inOther  those with no record
     * @param weight   the weight of the rule in the estimate: above zero when the rule fires
     *                 more in AI-written lines, below zero when it fires more in a person's
     */
    public record Row(String rule, int inAi, int inPerson, int inOther, double ratePer1000Ai,
                      double ratePer1000Person, double weight) {
    }

    public static Calibration none() {
        return new Calibration(0, 0, 0, List.of(), "");
    }

    public static Calibration of(Corpus corpus, Provenance provenance, Findings findings) {
        long[] lines = new long[3];

        for (SourceFile file : corpus.inScope()) {
            for (int line = 1; line <= file.shape().lines(); line++) {
                if (!file.line(line).isBlank()) {
                    lines[provenance.label(file.path(), line)]++;
                }
            }
        }

        List<Row> rows = new ArrayList<>();

        for (Rule.Info info : findings.ran()) {
            int[] n = new int[3];
            for (Findings.Found x : findings.found()) {
                if (x.finding().rule().equals(info.id())) {
                    n[provenance.label(x.finding().file(), x.finding().fromLine())]++;
                }
            }
            long ai = lines[Provenance.AI];
            long person = lines[Provenance.PERSON];
            double rateAi = ai > 0 ? 1000.0 * n[Provenance.AI] / ai : Double.NaN;
            double ratePerson = person > 0 ? 1000.0 * n[Provenance.PERSON] / person : Double.NaN;
            double weight = 0;
            if (n[Provenance.AI] + n[Provenance.PERSON] >= MIN_FINDINGS && ai >= MIN_LINES
                    && person >= MIN_LINES) {
                weight = Math.log((rateAi + SMOOTHING) / (ratePerson + SMOOTHING));
                weight = Math.max(-LIMIT, Math.min(LIMIT, weight));
            }
            rows.add(new Row(info.id(), n[Provenance.AI], n[Provenance.PERSON],
                    n[Provenance.NONE], rateAi, ratePerson, weight));
        }

        return new Calibration(lines[Provenance.AI], lines[Provenance.PERSON],
                lines[Provenance.NONE], rows, "");
    }

    /**
     * These counts and rates with the weights of another calibration, so that the estimate of
     * one project can use what was measured on another. A rule that the other does not hold
     * gets the weight 0.
     *
     * @param from the name of the other table, for the report
     */
    public Calibration withWeights(Calibration other, String from) {
        List<Row> out = new ArrayList<>();

        for (Row r : rows) {
            out.add(new Row(r.rule(), r.inAi(), r.inPerson(), r.inOther(), r.ratePer1000Ai(),
                    r.ratePer1000Person(), other.weight(r.rule())));
        }

        return new Calibration(aiLines, personLines, otherLines, out, from);
    }

    /** These rows under another name for where the estimate comes from. */
    public Calibration withSource(String from) {
        return new Calibration(aiLines, personLines, otherLines, rows, from);
    }

    /** The weight of a rule in the estimate; zero for a rule without a row. */
    public double weight(String rule) {
        return rows.stream().filter(r -> r.rule().equals(rule)).mapToDouble(Row::weight)
                .findFirst().orElse(0);
    }
}
