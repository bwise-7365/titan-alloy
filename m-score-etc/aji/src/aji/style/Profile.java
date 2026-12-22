package aji.style;

import aji.lex.Lexer;
import aji.shape.Corpus;
import aji.shape.SourceFile;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The style of a body of code: the counts of every feature over its production files, with
 * where the code came from. A profile is written to a file by one run and read as a baseline
 * by another, so that the code of one repository can be compared with the code of another.
 *
 * @param project  the name of the project it was taken from
 * @param language "java" or "cpp"
 * @param asOf     the date at which the code was read, as ISO text, or "now" for the files on
 *                 disk
 * @param revision the commit that was read, or "" for the files on disk
 * @param files    the number of files counted
 * @param lines    their non-blank lines
 * @param rules    for each rule that was run on the code, the number of its findings and the
 *                 non-blank lines they were found in; empty when no rule was run
 */
public record Profile(String project, String language, String asOf, String revision, int files,
                      long lines, Tally tally, Map<String, double[]> rules) {

    /** The value of {@code asOf} for a profile of the lines recorded as AI-written. */
    public static final String AI_LINES = "ai-written";

    public Profile {
        rules = Collections.unmodifiableMap(new LinkedHashMap<>(rules));
    }

    public Profile(String project, String language, String asOf, String revision, int files,
                   long lines, Tally tally) {
        this(project, language, asOf, revision, files, lines, tally, Map.of());
    }

    /** The same profile with the counts of the rules. */
    public Profile withRules(Map<String, double[]> counts) {
        return new Profile(project, language, asOf, revision, files, lines, tally, counts);
    }

    /** The sum of several profiles' rule counts. */
    public static Map<String, double[]> sumRules(List<Profile> profiles) {
        Map<String, double[]> all = new LinkedHashMap<>();

        for (Profile profile : profiles) {
            profile.rules().forEach((rule, c) -> {
                double[] sum = all.computeIfAbsent(rule, k -> new double[2]);
                sum[0] += c[0];
                sum[1] += c[1];
            });
        }

        return all;
    }

    /** The profile of the production files of a corpus that the findings read. */
    public static Profile of(String project, Corpus corpus, String asOf, String revision) {
        boolean java = corpus.dialect() == Lexer.Dialect.JAVA;
        Tally tally = new Tally();
        Tally[] one = {tally};
        int files = 0;
        long lines = 0;

        for (SourceFile file : corpus.inScope()) {
            if (file.test()) {
                continue;
            }
            Style.count(file, java, line -> 0, one);
            files++;
            lines += nonBlankLines(file);
        }

        return new Profile(project, java ? "java" : "cpp", asOf, revision, files, lines, tally);
    }

    /** The sum of several profiles' counts. */
    public static Tally sum(List<Profile> profiles) {
        Tally all = new Tally();
        profiles.forEach(p -> all.add(p.tally()));
        return all;
    }

    public static long nonBlankLines(SourceFile file) {
        long n = 0;
        for (int line = 1; line <= file.shape().lines(); line++) {
            n += file.line(line).isBlank() ? 0 : 1;
        }
        return n;
    }

    /** Where the profile came from, in a few words. */
    public String label() {
        String part = " as of " + asOf;

        if (asOf.equals("now")) {
            part = " as it stands";
        } else if (asOf.equals(AI_LINES)) {
            part = ", the lines recorded as AI-written";
        }

        return project + part + " (" + (language.equals("java") ? "Java" : "C++") + ", " + files
                + " files, " + lines + " lines)";
    }
}
