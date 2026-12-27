package aji.io;

import aji.shape.Corpus;
import aji.shape.Provenance;
import aji.slop.Finding;
import aji.slop.Findings;
import aji.slop.Fix;
import aji.slop.grades.CommitEvidence;
import aji.slop.grades.Evidence;
import aji.style.Profile;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The report section ESTIMATE and its tables: every function judged by how it is written and
 * by what the rules find in it, the functions judged AI-written with what says so, the
 * commits judged as one unit each, and the fixes that apply to what is judged AI-written.
 */
public final class EstimateWriter {

    private EstimateWriter() {
    }

    /**
     * @param author     the profiles of the author's own code
     * @param ai         the profiles of lines recorded as AI-written
     * @param model      the two sides that the profiles give; null when the project names
     *                   no profiles, and then no function is judged
     * @param judgments one for each function of the files read
     * @param commits    one for each commit of the record; empty when no commit can be judged
     * @param threshold  the evidence at which a function is judged
     * @param top        the number of functions listed in the report
     */
    public record Input(List<Profile> author, List<Profile> ai, Evidence.Model model,
                        List<Evidence.Judgment> judgments,
                        List<CommitEvidence.Judgment> commits, double threshold, int top) {

        public Input {
            author = List.copyOf(author);
            ai = List.copyOf(ai);
            judgments = List.copyOf(judgments);
            commits = List.copyOf(commits);
        }
    }

    /** The fixes of the findings that lie in a function. */
    private static int[] fixes(Evidence.Judgment judgment, Findings findings) {
        int[] n = new int[2];                               // Patches, other fixes

        for (Findings.Found found : findings.found()) {
            Finding f = found.finding();
            if (f.file().equals(judgment.file()) && f.fromLine() >= judgment.function().fromLine()
                    && f.fromLine() <= judgment.function().toLine()) {
                n[found.fix().kind() == Fix.Kind.PATCH ? 0 : 1]++;
            }
        }

        return n;
    }

    public static String text(Input in, Findings findings) {
        StringBuilder b = new StringBuilder();
        b.append("ESTIMATE: each function judged by how it is written and by what the rules"
                + " find in it\n");

        if (in.model() == null) {
            b.append("  No function is judged: the project names no baseline of its author and no"
                    + " profile\n  of AI-written lines.\n");
            b.append(commits(in));
            b.append("  This measure describes the code.\n\n");
            return b.toString();
        }

        b.append(side("The author's own code", in.author()));
        b.append(side("Lines recorded as AI-written", in.ai()));
        List<String> used = in.model().used();
        b.append("  Evidence: ").append(used.size()).append(" features and rules, counted often"
                + " enough on both sides: ");
        b.append(wrap(String.join(", ", used) + ".", 4, 60));
        b.append(String.format(Locale.ROOT, "  Each adds or takes at most %.1f. A function is"
                        + " judged at %.1f or more either way; one of%n  fewer than %d code lines"
                        + " is not judged. The sum is no probability: see the trial in ORIGIN%n"
                        + "  for how often the verdict is right.%n", Evidence.LIMIT, in.threshold(),
                Evidence.MIN_LINES));
        long ai = in.judgments().stream().filter(j -> j.verdict() > 0).count();
        long author = in.judgments().stream().filter(j -> j.verdict() < 0).count();
        b.append(String.format(Locale.ROOT, "  Judged: %d functions; %d AI-written, %d the"
                        + " author's, %d not judged.%n", in.judgments().size(), ai, author,
                in.judgments().size() - ai - author));
        b.append(surest(in, findings));
        b.append(commits(in));
        b.append("  This measure describes the code. The fixes it names are in fixes.csv, and"
                + " with\n  --findings fixes those that can be patched are in"
                + " fixes/ai-written.patch.\n\n");
        return b.toString();
    }

    /** The functions judged AI-written, the surest first. */
    private static String surest(Input in, Findings findings) {
        StringBuilder b = new StringBuilder();
        List<Evidence.Judgment> surest = new ArrayList<>();
        in.judgments().stream().filter(j -> j.verdict() > 0).forEach(surest::add);
        surest.sort(Comparator.comparingDouble((Evidence.Judgment j) -> -j.evidence())
                .thenComparing(Evidence.Judgment::file)
                .thenComparingInt(j -> j.function().fromLine()));
        b.append("  Functions judged AI-written, the surest first, with the fixes of the"
                + " findings inside them\n");

        if (surest.isEmpty()) {
            b.append("    none.\n");
        } else {
            b.append("    evidence  lines  fixes            function\n");
            for (Evidence.Judgment judgment : surest.subList(0,
                    Math.min(in.top(), surest.size()))) {
                int[] n = fixes(judgment, findings);
                b.append(String.format(Locale.ROOT, "    %+8.1f  %5d  %-15s  %s, line %d of %s%n",
                        judgment.evidence(), judgment.function().codeLines(),
                        n[0] + n[1] == 0 ? "none" : n[0] + " patch, " + n[1] + " other",
                        judgment.function().name(), judgment.function().fromLine(),
                        judgment.file()));
                b.append("              ").append(parts(judgment.parts(), 4)).append('\n');
            }
            if (surest.size() > in.top()) {
                b.append("    ... ").append(surest.size() - in.top()).append(" more in"
                        + " judged.csv\n");
            }
        }

        return b.toString();
    }

    /** The part of the section on the commits; nothing when no commit can be judged. */
    private static String commits(Input in) {
        StringBuilder b = new StringBuilder();

        if (in.commits().isEmpty()) {
            return b.toString();
        }

        boolean outside = in.commits().stream().anyMatch(j -> !Double.isNaN(j.outside()));
        boolean own = in.commits().stream().anyMatch(j -> !Double.isNaN(j.own()));
        b.append("  By commit: the lines that one commit last changed are judged together, since"
                + " the record\n  gives a commit one author. The evidence is counted as a"
                + " function's is, under ");

        if (outside && own) {
            b.append("the two sides\n  above and under the project's own recorded lines (the commit"
                    + " itself left out), and the\n  two sums are added.");
        } else if (outside) {
            b.append("the two sides\n  above; the project's own recorded lines are too few to be a"
                    + " second pair of references.");
        } else {
            b.append("the\n  project's own recorded lines (the commit itself left out).");
        }

        b.append(String.format(Locale.ROOT, " A commit is judged at %.1f or more either way,"
                        + " and its\n  verdict goes before that of a function.%n",
                CommitEvidence.FACTOR * in.threshold()));
        b.append(verdicts(in));
        b.append(unrecorded(in));
        return b.toString();
    }

    /** How the commits are judged, by what the record says of them. */
    private static String verdicts(Input in) {
        StringBuilder b = new StringBuilder();
        int[][] n = new int[3][3];                          // By record, by verdict: commits
        int[][] lines = new int[3][3];

        for (CommitEvidence.Judgment judgment : in.commits()) {
            int verdict;

            if (judgment.verdict() > 0) {
                verdict = 0;
            } else if (judgment.verdict() < 0) {
                verdict = 1;
            } else {
                verdict = 2;
            }

            n[judgment.commit().label()][verdict]++;
            lines[judgment.commit().label()][verdict] += judgment.codeLines();
        }

        b.append("                              commits  judged AI-written  judged the author's"
                + "  not judged   (code lines)\n");
        String[] names = {"with no record", "a person's by the date", "recorded as AI-written"};

        for (int label : new int[] {Provenance.AI, Provenance.PERSON, Provenance.NONE}) {
            b.append(String.format(Locale.ROOT, "    %-24s  %7d  %7d (%6d)  %9d (%6d)"
                            + "  %4d (%6d)%n", names[label], n[label][0] + n[label][1]
                            + n[label][2],
                    n[label][0], lines[label][0], n[label][1], lines[label][1], n[label][2],
                    lines[label][2]));
        }

        return b.toString();
    }

    /** The commits with no record that are judged, the largest first. */
    private static String unrecorded(Input in) {
        StringBuilder b = new StringBuilder();
        List<CommitEvidence.Judgment> open = new ArrayList<>();
        in.commits().stream().filter(j -> j.commit().label() == Provenance.NONE
                && j.verdict() != 0).forEach(open::add);
        open.sort(Comparator.comparingInt((CommitEvidence.Judgment j) -> -j.codeLines())
                .thenComparing(j -> j.commit().id()));
        b.append("  Commits with no record that are judged, the largest first\n");

        if (open.isEmpty()) {
            b.append("    none.\n");
            return b.toString();
        }

        b.append("    verdict       evidence  outside      own  lines  files  date        commit\n");

        for (CommitEvidence.Judgment judgment : open.subList(0,
                Math.min(in.top(), open.size()))) {
            b.append(String.format(Locale.ROOT, "    %-12s  %+8.1f  %7s  %7s  %5d  %5d  %s  %s%n",
                    judgment.verdict() > 0 ? "AI-written" : "the author's", judgment.evidence(),
                    signed(judgment.outside()), signed(judgment.own()), judgment.codeLines(),
                    judgment.files(),
                    date(judgment.commit().time()), judgment.commit().id().substring(0,
                            Math.min(10, judgment.commit().id().length()))));
            b.append("                  ").append(parts(judgment.parts(), 4)).append('\n');
        }

        if (open.size() > in.top()) {
            b.append("    ... ").append(open.size() - in.top()).append(" more in"
                    + " judged-commits.csv\n");
        }

        return b.toString();
    }

    private static String signed(double v) {
        return Double.isNaN(v) ? "n/a" : String.format(Locale.ROOT, "%+.1f", v);
    }

    private static String date(long time) {
        return Instant.ofEpochSecond(time).atZone(ZoneOffset.UTC).toLocalDate().toString();
    }

    private static String side(String name, List<Profile> profiles) {
        StringBuilder b = new StringBuilder();
        long lines = profiles.stream().mapToLong(Profile::lines).sum();
        b.append("  ").append(name).append(": ").append(lines).append(" lines\n");
        profiles.forEach(p -> b.append("    ").append(p.label()).append('\n'));

        return b.toString();
    }

    /** Appends text broken into lines of at most {@code width} after the first. */
    private static String wrap(String text, int indent, int firstWidth) {
        StringBuilder b = new StringBuilder();
        int room = firstWidth;

        for (String word : text.split(" ")) {
            if (word.length() + 1 > room) {
                b.append('\n').append(" ".repeat(indent));
                room = 92 - indent;
            }
            b.append(word).append(' ');
            room -= word.length() + 1;
        }

        b.setLength(b.length() - 1);
        b.append('\n');

        return b.toString();
    }

    /** The largest parts of the evidence of a function or a commit, as "id +1.2". */
    static String parts(List<Evidence.Part> parts, int most) {
        List<String> out = new ArrayList<>();

        for (Evidence.Part p : parts.subList(0, Math.min(most, parts.size()))) {
            out.add(String.format(Locale.ROOT, "%s %+.1f", p.id(), p.value()));
        }

        return String.join(", ", out);
    }

    /** The word that the tables use for a verdict; empty for one that is open. */
    private static String word(int verdict) {
        if (verdict == 0) {
            return "";
        }

        return verdict > 0 ? "ai" : "author";
    }

    /** One row for each function. */
    public static String csv(Input in, Findings findings, Provenance provenance) {
        StringBuilder b = new StringBuilder("file,line,function,code_lines,evidence,verdict,"
                + "patches,other_fixes,parts\n");

        for (Evidence.Judgment judgment : in.judgments()) {
            int[] n = fixes(judgment, findings);
            b.append('"').append(judgment.file().replace("\"", "\"\"")).append("\",")
                    .append(judgment.function().fromLine()).append(",\"")
                    .append(judgment.function().name().replace("\"", "\"\"")).append("\",")
                    .append(judgment.function().codeLines()).append(',')
                    .append(String.format(Locale.ROOT, "%.3f", judgment.evidence())).append(',')
                    .append(word(judgment.verdict())).append(',')
                    .append(n[0]).append(',').append(n[1]).append(",\"")
                    .append(parts(judgment.parts(), judgment.parts().size())).append("\"\n");
        }

        return b.toString();
    }

    /** One row for each commit of the record. */
    public static String commitsCsv(Input in) {
        StringBuilder b = new StringBuilder("commit,date,record,code_lines,files,outside,own,"
                + "evidence,verdict,parts\n");

        for (CommitEvidence.Judgment judgment : in.commits()) {
            byte label = judgment.commit().label();
            b.append(judgment.commit().id()).append(',').append(date(judgment.commit().time()))
                    .append(',')
                    .append(Provenance.word(label, "")).append(',')
                    .append(judgment.codeLines()).append(',').append(judgment.files()).append(',')
                    .append(Csv.number(judgment.outside(), 3)).append(',')
                    .append(Csv.number(judgment.own(), 3)).append(',')
                    .append(String.format(Locale.ROOT, "%.3f", judgment.evidence())).append(',')
                    .append(word(judgment.verdict())).append(",\"")
                    .append(parts(judgment.parts(), judgment.parts().size())).append("\"\n");
        }

        return b.toString();
    }

    /**
     * The patches that apply to AI-written code: those whose finding starts on a line recorded
     * as AI-written, on a line of a commit judged AI-written, or in a function judged
     * AI-written whose commit is not judged the author's. One diff for each file; where two
     * patches overlap, the later one is left out and named.
     */
    public static String patches(Input in, Findings findings, Provenance provenance,
                                 Corpus corpus) {
        Map<String, List<Evidence.Judgment>> judged = new LinkedHashMap<>();

        if (in != null) {
            in.judgments().stream().filter(j -> j.verdict() > 0).forEach(j -> judged
                    .computeIfAbsent(j.file(), k -> new ArrayList<>()).add(j));
        }

        Map<String, List<Fix.Edit>> edits = new LinkedHashMap<>();
        Map<String, List<int[]>> taken = new LinkedHashMap<>();
        List<String> left = new ArrayList<>();

        for (Findings.Found found : findings.found()) {
            Finding finding = found.finding();

            if (found.fix().kind() != Fix.Kind.PATCH || !inAiCode(finding, in, provenance,
                    judged)) {
                continue;
            }

            List<int[]> spans = taken.computeIfAbsent(finding.file(), k -> new ArrayList<>());

            // Two edits of the same characters cannot both be applied, so the earlier one stays.
            if (overlaps(found.fix().edits(), spans)) {
                left.add(finding.rule() + " at " + finding.file() + ":" + finding.fromLine());
                continue;
            }

            found.fix().edits().forEach(e -> spans.add(new int[] {e.start(), e.end()}));
            edits.computeIfAbsent(finding.file(), k -> new ArrayList<>())
                    .addAll(found.fix().edits());
        }

        StringBuilder b = new StringBuilder();
        b.append("# The patches that apply to AI-written code, written by aji. aji applied none"
                + " of them.\n# A patch is here when its finding starts on a line that git"
                + " records as AI-written,\n# or in a commit or a function that the estimate"
                + " judges AI-written. See fixes.csv for how each\n# was tried. The patches of"
                + " each rule were tried by themselves, and this mixture of rules\n# was not:"
                + " build the project and run its tests after applying any that change code.\n"
                + "# Apply from the project root with: git apply ai-written.patch\n");
        left.forEach(l -> b.append("# left out, since it overlaps another patch: ").append(l)
                .append('\n'));
        edits.forEach((file, list) -> b.append(UnifiedDiff.of(file,
                corpus.get(file).text(), list)));
        return edits.isEmpty() ? "" : b.toString();
    }

    /**
     * Whether a finding starts in AI-written code. The record decides first, then the verdict
     * on the line's commit, and only where that is open the verdict on its function.
     *
     * @param in     the estimate, or null when there is none
     * @param judged the functions judged AI-written, by file
     */
    private static boolean inAiCode(Finding finding, Input in, Provenance provenance,
                                    Map<String, List<Evidence.Judgment>> judged) {
        if (provenance.label(finding.file(), finding.fromLine()) == Provenance.AI) {
            return true;
        }

        int ofCommit;

        if (in == null) {
            ofCommit = 0;
        } else {
            ofCommit = CommitEvidence.verdict(in.commits(), provenance, finding.file(),
                    finding.fromLine());
        }

        if (ofCommit != 0) {
            return ofCommit > 0;
        }

        return judged.getOrDefault(finding.file(), List.of()).stream()
                .anyMatch(j -> finding.fromLine() >= j.function().fromLine()
                        && finding.fromLine() <= j.function().toLine());
    }

    /** Whether an edit covers characters of a span, or inserts where a span begins. */
    private static boolean overlaps(List<Fix.Edit> edits, List<int[]> spans) {
        return edits.stream().anyMatch(e -> spans.stream()
                .anyMatch(s -> e.start() < s[1] && s[0] < e.end()
                        || (e.start() == e.end() && e.start() == s[0])));
    }
}
