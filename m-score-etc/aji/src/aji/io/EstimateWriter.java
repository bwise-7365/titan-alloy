package aji.io;

import aji.slop.CommitEvidence;
import aji.slop.Evidence;
import aji.slop.Finding;
import aji.slop.Findings;
import aji.slop.Fix;
import aji.shape.Provenance;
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
     * @param judgements one for each function of the files read
     * @param commits    one for each commit of the record; empty when no commit can be judged
     * @param threshold  the evidence at which a function is judged
     * @param top        the number of functions listed in the report
     */
    public record Input(List<Profile> author, List<Profile> ai, Evidence.Model model,
                        List<Evidence.Judgement> judgements,
                        List<CommitEvidence.Judgement> commits, double threshold, int top) {

        public Input {
            author = List.copyOf(author);
            ai = List.copyOf(ai);
            judgements = List.copyOf(judgements);
            commits = List.copyOf(commits);
        }
    }

    /** The fixes of the findings that lie in a function. */
    private static int[] fixes(Evidence.Judgement j, Findings findings) {
        int[] n = new int[2];                               // patches, other fixes
        for (Findings.Found x : findings.found()) {
            Finding f = x.finding();
            if (f.file().equals(j.file()) && f.fromLine() >= j.function().fromLine()
                    && f.fromLine() <= j.function().toLine()) {
                n[x.fix().kind() == Fix.Kind.PATCH ? 0 : 1]++;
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
            commits(b, in);
            b.append("  This measure describes the code.\n\n");
            return b.toString();
        }
        side(b, "The author's own code", in.author());
        side(b, "Lines recorded as AI-written", in.ai());
        List<String> used = in.model().used();
        b.append("  Evidence: ").append(used.size()).append(" features and rules, counted often"
                + " enough on both sides: ");
        wrap(b, String.join(", ", used) + ".", 4, 60);
        b.append(String.format(Locale.ROOT, "  Each adds or takes at most %.1f. A function is"
                        + " judged at %.1f or more either way; one of%n  fewer than %d code lines"
                        + " is not judged. The sum is no probability: see the trial in ORIGIN%n"
                        + "  for how often the verdict is right.%n", Evidence.LIMIT, in.threshold(),
                Evidence.MIN_LINES));
        long ai = in.judgements().stream().filter(j -> j.verdict() > 0).count();
        long author = in.judgements().stream().filter(j -> j.verdict() < 0).count();
        b.append(String.format(Locale.ROOT, "  Judged: %d functions; %d AI-written, %d the"
                        + " author's, %d not judged.%n", in.judgements().size(), ai, author,
                in.judgements().size() - ai - author));
        List<Evidence.Judgement> surest = new ArrayList<>();
        in.judgements().stream().filter(j -> j.verdict() > 0).forEach(surest::add);
        surest.sort(Comparator.comparingDouble((Evidence.Judgement j) -> -j.evidence())
                .thenComparing(Evidence.Judgement::file)
                .thenComparingInt(j -> j.function().fromLine()));
        b.append("  Functions judged AI-written, the surest first, with the fixes of the"
                + " findings inside them\n");
        if (surest.isEmpty()) {
            b.append("    none.\n");
        } else {
            b.append("    evidence  lines  fixes            function\n");
            for (Evidence.Judgement j : surest.subList(0, Math.min(in.top(), surest.size()))) {
                int[] n = fixes(j, findings);
                b.append(String.format(Locale.ROOT, "    %+8.1f  %5d  %-15s  %s, line %d of %s%n",
                        j.evidence(), j.function().codeLines(),
                        n[0] + n[1] == 0 ? "none" : n[0] + " patch, " + n[1] + " other",
                        j.function().name(), j.function().fromLine(), j.file()));
                b.append("              ").append(parts(j.parts(), 4)).append('\n');
            }
            if (surest.size() > in.top()) {
                b.append("    ... ").append(surest.size() - in.top()).append(" more in"
                        + " judged.csv\n");
            }
        }
        commits(b, in);
        b.append("  This measure describes the code. The fixes it names are in fixes.csv, and"
                + " with\n  --findings fixes those that can be patched are in"
                + " fixes/ai-written.patch.\n\n");
        return b.toString();
    }

    /** The part of the section on the commits; nothing when no commit can be judged. */
    private static void commits(StringBuilder b, Input in) {
        if (in.commits().isEmpty()) {
            return;
        }
        boolean outside = in.commits().stream().anyMatch(j -> !Double.isNaN(j.outside()));
        boolean own = in.commits().stream().anyMatch(j -> !Double.isNaN(j.own()));
        b.append("  By commit: the lines that one commit last changed are judged together, since"
                + " the record\n  gives a commit one author. The evidence is counted as a"
                + " function's is, under ");
        b.append(outside && own ? "the two sides\n  above and under the project's own recorded"
                + " lines (the commit itself left out), and the\n  two sums are added."
                : outside ? "the two sides\n  above; the project's own recorded lines are too"
                + " few to be a second pair of references."
                : "the\n  project's own recorded lines (the commit itself left out).");
        b.append(String.format(Locale.ROOT, " A commit is judged at %.1f or more either way,"
                        + " and its\n  verdict goes before that of a function.%n",
                CommitEvidence.FACTOR * in.threshold()));
        int[][] n = new int[3][3];                          // by record, by verdict: commits
        int[][] lines = new int[3][3];
        for (CommitEvidence.Judgement j : in.commits()) {
            int verdict = j.verdict() > 0 ? 0 : j.verdict() < 0 ? 1 : 2;
            n[j.commit().label()][verdict]++;
            lines[j.commit().label()][verdict] += j.codeLines();
        }
        b.append("                              commits  judged AI-written  judged the author's"
                + "  not judged   (code lines)\n");
        String[] names = {"with no record", "a person's by the date", "recorded as AI-written"};
        for (int label : new int[] {Provenance.AI, Provenance.PERSON, Provenance.NONE}) {
            b.append(String.format(Locale.ROOT, "    %-24s  %7d  %7d (%6d)  %9d (%6d)"
                            + "  %4d (%6d)%n", names[label], n[label][0] + n[label][1] + n[label][2],
                    n[label][0], lines[label][0], n[label][1], lines[label][1], n[label][2],
                    lines[label][2]));
        }
        List<CommitEvidence.Judgement> open = new ArrayList<>();
        in.commits().stream().filter(j -> j.commit().label() == Provenance.NONE
                && j.verdict() != 0).forEach(open::add);
        open.sort(Comparator.comparingInt((CommitEvidence.Judgement j) -> -j.codeLines())
                .thenComparing(j -> j.commit().id()));
        b.append("  Commits with no record that are judged, the largest first\n");
        if (open.isEmpty()) {
            b.append("    none.\n");
            return;
        }
        b.append("    verdict       evidence  outside      own  lines  files  date        commit\n");
        for (CommitEvidence.Judgement j : open.subList(0, Math.min(in.top(), open.size()))) {
            b.append(String.format(Locale.ROOT, "    %-12s  %+8.1f  %7s  %7s  %5d  %5d  %s  %s%n",
                    j.verdict() > 0 ? "AI-written" : "the author's", j.evidence(),
                    signed(j.outside()), signed(j.own()), j.codeLines(), j.files(),
                    date(j.commit().time()), j.commit().id().substring(0,
                            Math.min(10, j.commit().id().length()))));
            b.append("                  ").append(parts(j.parts(), 4)).append('\n');
        }
        if (open.size() > in.top()) {
            b.append("    ... ").append(open.size() - in.top()).append(" more in"
                    + " judged-commits.csv\n");
        }
    }

    private static String signed(double v) {
        return Double.isNaN(v) ? "n/a" : String.format(Locale.ROOT, "%+.1f", v);
    }

    private static String date(long time) {
        return Instant.ofEpochSecond(time).atZone(ZoneOffset.UTC).toLocalDate().toString();
    }

    private static void side(StringBuilder b, String name, List<Profile> profiles) {
        long lines = profiles.stream().mapToLong(Profile::lines).sum();
        b.append("  ").append(name).append(": ").append(lines).append(" lines\n");
        profiles.forEach(p -> b.append("    ").append(p.label()).append('\n'));
    }

    /** Appends text broken into lines of at most {@code width} after the first. */
    private static void wrap(StringBuilder b, String text, int indent, int firstWidth) {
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
    }

    /** The largest parts of the evidence of a function or a commit, as "id +1.2". */
    static String parts(List<Evidence.Part> parts, int most) {
        List<String> out = new ArrayList<>();
        for (Evidence.Part p : parts.subList(0, Math.min(most, parts.size()))) {
            out.add(String.format(Locale.ROOT, "%s %+.1f", p.id(), p.value()));
        }
        return String.join(", ", out);
    }

    /** One row for each function. */
    public static String csv(Input in, Findings findings, Provenance provenance) {
        StringBuilder b = new StringBuilder("file,line,function,code_lines,evidence,verdict,"
                + "patches,other_fixes,parts\n");
        for (Evidence.Judgement j : in.judgements()) {
            int[] n = fixes(j, findings);
            b.append('"').append(j.file().replace("\"", "\"\"")).append("\",")
                    .append(j.function().fromLine()).append(",\"")
                    .append(j.function().name().replace("\"", "\"\"")).append("\",")
                    .append(j.function().codeLines()).append(',')
                    .append(String.format(Locale.ROOT, "%.3f", j.evidence())).append(',')
                    .append(j.verdict() > 0 ? "ai" : j.verdict() < 0 ? "author" : "").append(',')
                    .append(n[0]).append(',').append(n[1]).append(",\"")
                    .append(parts(j.parts(), j.parts().size())).append("\"\n");
        }
        return b.toString();
    }

    /** One row for each commit of the record. */
    public static String commitsCsv(Input in) {
        StringBuilder b = new StringBuilder("commit,date,record,code_lines,files,outside,own,"
                + "evidence,verdict,parts\n");
        for (CommitEvidence.Judgement j : in.commits()) {
            byte label = j.commit().label();
            b.append(j.commit().id()).append(',').append(date(j.commit().time())).append(',')
                    .append(label == Provenance.AI ? "ai" : label == Provenance.PERSON ? "person"
                            : "").append(',')
                    .append(j.codeLines()).append(',').append(j.files()).append(',')
                    .append(Double.isNaN(j.outside()) ? ""
                            : String.format(Locale.ROOT, "%.3f", j.outside())).append(',')
                    .append(Double.isNaN(j.own()) ? ""
                            : String.format(Locale.ROOT, "%.3f", j.own())).append(',')
                    .append(String.format(Locale.ROOT, "%.3f", j.evidence())).append(',')
                    .append(j.verdict() > 0 ? "ai" : j.verdict() < 0 ? "author" : "").append(",\"")
                    .append(parts(j.parts(), j.parts().size())).append("\"\n");
        }
        return b.toString();
    }

    /**
     * The patches that apply to AI-written code: those whose finding starts on a line recorded
     * as AI-written, on a line of a commit judged AI-written, or in a function judged
     * AI-written whose commit is not judged the author's. One diff for each file; where two
     * patches overlap, the later one is left out and named.
     */
    public static String patches(Input in, SlopWriter.Input slop) {
        Map<String, List<Evidence.Judgement>> judged = new LinkedHashMap<>();
        if (in != null) {
            in.judgements().stream().filter(j -> j.verdict() > 0).forEach(j -> judged
                    .computeIfAbsent(j.file(), k -> new ArrayList<>()).add(j));
        }
        Map<String, List<Fix.Edit>> edits = new LinkedHashMap<>();
        Map<String, List<int[]>> taken = new LinkedHashMap<>();
        List<String> left = new ArrayList<>();
        for (Findings.Found x : slop.trials().findings().found()) {
            Finding f = x.finding();
            int ofCommit = in == null ? 0 : CommitEvidence.verdict(in.commits(),
                    slop.provenance(), f.file(), f.fromLine());
            boolean inAi = slop.provenance().label(f.file(), f.fromLine()) == Provenance.AI
                    || ofCommit > 0
                    || (ofCommit == 0 && judged.getOrDefault(f.file(), List.of()).stream()
                    .anyMatch(j -> f.fromLine() >= j.function().fromLine()
                            && f.fromLine() <= j.function().toLine()));
            if (x.fix().kind() != Fix.Kind.PATCH || !inAi) {
                continue;
            }
            List<int[]> spans = taken.computeIfAbsent(f.file(), k -> new ArrayList<>());
            boolean overlaps = false;
            for (Fix.Edit e : x.fix().edits()) {
                for (int[] s : spans) {
                    overlaps |= e.start() < s[1] && s[0] < e.end()
                            || (e.start() == e.end() && e.start() == s[0]);
                }
            }
            if (overlaps) {
                left.add(f.rule() + " at " + f.file() + ":" + f.fromLine());
                continue;
            }
            x.fix().edits().forEach(e -> spans.add(new int[] {e.start(), e.end()}));
            edits.computeIfAbsent(f.file(), k -> new ArrayList<>()).addAll(x.fix().edits());
        }
        StringBuilder b = new StringBuilder();
        b.append("# The patches that apply to AI-written code, written by aji. aji applied none"
                + " of them.\n# A patch is here when its finding starts on a line that git"
                + " records as AI-written,\n# or in a commit or a function that the estimate"
                + " judges AI-written. See fixes.csv for how each\n# was tried; build the project and"
                + " run its tests after applying any that change code.\n"
                + "# Apply from the project root with: git apply ai-written.patch\n");
        left.forEach(l -> b.append("# left out, since it overlaps another patch: ").append(l)
                .append('\n'));
        edits.forEach((file, list) -> b.append(UnifiedDiff.of(file,
                slop.corpus().get(file).text(), list)));
        return edits.isEmpty() ? "" : b.toString();
    }
}
