package aji.io;

import aji.slop.Fix.Edit;
import aji.slop.edits.Edits;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Writes the edits to one file as a unified diff that {@code git apply} and {@code patch}
 * accept, with three lines of context, and applies such a diff to a text (which the tests use
 * to check the writer).
 *
 * <p>A line keeps its own line end, so a file with CRLF line ends gives a diff with them.
 */
public final class UnifiedDiff {

    private UnifiedDiff() {
    }

    private static final int CONTEXT = 3;
    private static final String NO_NEWLINE = "\\ No newline at end of file";

    /** A run of changed lines: the lines of the old text it replaces and the new lines. */
    private record Region(int from, int to, List<String> lines) {
    }

    /**
     * @param path   the file's path relative to the project root, with forward slashes
     * @param before the text of the file
     * @param edits  the edits, which must not overlap
     * @return the diff, or "" when the edits change nothing
     */
    public static String of(String path, String before, List<Edit> edits) {
        List<String> old = lines(before);
        List<Region> regions = regions(before, old, edits);

        if (regions.isEmpty()) {
            return "";
        }

        StringBuilder b = new StringBuilder();
        b.append("--- a/").append(path).append('\n').append("+++ b/").append(path).append('\n');
        int shift = 0;                                  // New line number minus old
        int r = 0;

        while (r < regions.size()) {
            int first = r;
            while (r + 1 < regions.size()
                    && regions.get(r + 1).from() - regions.get(r).to() - 1 <= 2 * CONTEXT) {
                r++;
            }
            Hunk hunk = hunk(old, regions.subList(first, r + 1), shift);
            b.append(hunk.text());
            shift += hunk.growth();
            r++;
        }

        return b.toString();
    }

    /**
     * The changed runs of lines, in order: the edits are grouped by the lines they touch, each
     * group is applied to its lines, and the lines that are the same on both sides at either
     * end are dropped.
     */
    private static List<Region> regions(String before, List<String> old, List<Edit> edits) {
        int[] starts = new int[old.size() + 1];

        for (int k = 0; k < old.size(); k++) {
            starts[k + 1] = starts[k] + old.get(k).length();
        }

        List<Edit> sorted = new ArrayList<>(edits);
        sorted.sort(Comparator.comparingInt(Edit::start).thenComparingInt(Edit::end));
        List<Region> regions = new ArrayList<>();
        int k = 0;

        while (k < sorted.size()) {
            int from = lineOf(starts, sorted.get(k).start(), old.size());
            int to = from;
            List<Edit> group = new ArrayList<>();
            while (k < sorted.size() && lineOf(starts, sorted.get(k).start(), old.size()) <= to) {
                Edit e = sorted.get(k++);
                group.add(e);
                to = Math.max(to, lineOf(starts, Math.max(e.start(), e.end() - 1), old.size()));
            }
            int base = starts[from];
            int end = starts[Math.min(to + 1, old.size())];
            List<Edit> shifted = new ArrayList<>();
            for (Edit e : group) {
                shifted.add(new Edit(e.start() - base, e.end() - base, e.replacement()));
            }
            List<String> fresh = lines(Edits.apply(before.substring(base, end), shifted));
            int last = Math.min(to, old.size() - 1);
            // An edit may replace a line by itself and more; only what differs belongs in the hunk.
            while (from <= last && !fresh.isEmpty() && fresh.get(0).equals(old.get(from))) {
                from++;                                 // The same line on both sides
                fresh = fresh.subList(1, fresh.size());
            }
            while (from <= last && !fresh.isEmpty()
                    && fresh.get(fresh.size() - 1).equals(old.get(last))) {
                last--;
                fresh = fresh.subList(0, fresh.size() - 1);
            }
            if (from <= last || !fresh.isEmpty()) {
                regions.add(new Region(from, last, new ArrayList<>(fresh)));
            }
        }

        return regions;
    }

    /** One hunk as text, and the number of lines by which it makes the file longer. */
    private record Hunk(String text, int growth) {
    }

    /**
     * The hunk of some regions with their context.
     *
     * @param shift the new line number less the old one, where the hunk begins
     */
    private static Hunk hunk(List<String> old, List<Region> regions, int shift) {
        Region last = regions.get(regions.size() - 1);
        int from = Math.max(0, regions.get(0).from() - CONTEXT);
        int to = Math.min(old.size() - 1, Math.max(last.to(), last.from() - 1) + CONTEXT);
        StringBuilder body = new StringBuilder();
        int added = 0;
        int removed = 0;
        int at = from;

        for (Region g : regions) {
            for (; at < g.from(); at++) {
                body.append(line(' ', old.get(at)));
            }
            for (; at <= g.to(); at++) {
                body.append(line('-', old.get(at)));
                removed++;
            }
            for (String s : g.lines()) {
                body.append(line('+', s));
                added++;
            }
        }

        for (; at <= to; at++) {
            body.append(line(' ', old.get(at)));
        }

        int oldCount = to - from + 1;
        int newCount = oldCount - removed + added;

        // The format counts lines from 1, but for an empty side it names the line before.
        int oldStart = oldCount == 0 ? from : from + 1;
        int newStart = newCount == 0 ? from + shift : from + 1 + shift;
        String head = "@@ -" + oldStart + "," + oldCount + " +" + newStart + "," + newCount
                + " @@\n";
        return new Hunk(head + body, added - removed);
    }

    private static String line(char mark, String line) {
        String end = line.endsWith("\n") ? "" : "\n" + NO_NEWLINE + "\n";
        return mark + line + end;
    }

    /** The lines of a text, each with its line end. */
    static List<String> lines(String text) {
        List<String> out = new ArrayList<>();
        int from = 0;

        for (int k = 0; k < text.length(); k++) {
            if (text.charAt(k) == '\n') {
                out.add(text.substring(from, k + 1));
                from = k + 1;
            }
        }

        if (from < text.length()) {
            out.add(text.substring(from));
        }

        return out;
    }

    /** The index of the line that holds an offset; an offset at the end is on the last line. */
    private static int lineOf(int[] starts, int offset, int lines) {
        int lo = 0;
        int hi = Math.max(0, lines - 1);

        while (lo < hi) {
            int mid = (lo + hi + 1) >>> 1;
            if (starts[mid] <= offset) {
                lo = mid;
            } else {
                hi = mid - 1;
            }
        }

        return lo;
    }

    /**
     * Applies a diff of one file, as {@link #of} writes it, to the text it was made from.
     *
     * @throws IllegalArgumentException when the diff does not fit the text
     */
    public static String apply(String before, String diff) {
        List<String> old = lines(before);
        List<String> out = new ArrayList<>();
        int at = 0;
        boolean inHunk = false;
        String[] rows = diff.split("\n", -1);

        for (int k = 0; k < rows.length; k++) {
            String row = rows[k];
            if (row.startsWith("@@ ")) {
                String range = row.substring(4, row.indexOf(' ', 4));
                int comma = range.indexOf(',');
                int start = Integer.parseInt(comma < 0 ? range : range.substring(0, comma));
                int count = comma < 0 ? 1 : Integer.parseInt(range.substring(comma + 1));
                int target = count == 0 ? start : start - 1;
                while (at < target) {
                    out.add(old.get(at++));
                }
                inHunk = true;
                continue;
            }
            if (!inHunk || row.isEmpty() && k == rows.length - 1) {
                continue;
            }
            boolean bare = k + 1 < rows.length && rows[k + 1].equals(NO_NEWLINE);
            String text = row.substring(1) + (bare ? "" : "\n");
            switch (row.charAt(0)) {
                case ' ', '-' -> {
                    if (at >= old.size() || !old.get(at).equals(text)) {
                        throw new IllegalArgumentException("the diff does not fit at line "
                                + (at + 1));
                    }
                    if (row.charAt(0) == ' ') {
                        out.add(text);
                    }
                    at++;
                }
                case '+' -> out.add(text);
                default -> {
                }
            }
            if (bare) {
                k++;
            }
        }

        while (at < old.size()) {
            out.add(old.get(at++));
        }

        return String.join("", out);
    }
}
