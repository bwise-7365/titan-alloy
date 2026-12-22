package aji.shape;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Who wrote each line of each file, as far as a record says.
 *
 * <p>A line is {@link #AI} when the commit that last changed it is marked as written with an
 * AI tool, {@link #PERSON} when that commit precedes the date on which the project adopted
 * such tools, and {@link #NONE} otherwise: no record either way. Where a commit before the
 * adoption date is also marked, the mark decides: the line is {@link #AI} and is counted in
 * {@code conflicts}.
 *
 * <p>A record read from git also names the commit of each line, so that the lines of one
 * commit can be judged together. A record without commits has an empty list of them.
 *
 * @param labels    for each file, the label of each line; entry 0 is line 1
 * @param source    where the record came from, for the report
 * @param notes     remarks made while reading it
 * @param conflicts the lines whose commit is marked as AI and precedes the adoption date
 * @param commitOf  for each file and each line, one more than the index of its commit in
 *                  {@code commits}, or 0 for a line with no commit; entry 0 is line 1
 * @param commits   the commits that last changed a line of the files read
 */
public record Provenance(Map<String, byte[]> labels, String source, List<String> notes,
                         int conflicts, Map<String, int[]> commitOf, List<Commit> commits) {

    public static final byte NONE = 0;
    public static final byte PERSON = 1;
    public static final byte AI = 2;

    /**
     * One commit.
     *
     * @param id    its hash
     * @param time  when it was written, in seconds since 1970
     * @param label the label of its lines: {@link #AI}, {@link #PERSON} or {@link #NONE}
     */
    public record Commit(String id, long time, byte label) {
    }

    public Provenance {
        labels = Map.copyOf(labels);
        notes = List.copyOf(notes);
        commitOf = Map.copyOf(commitOf);
        commits = List.copyOf(commits);
    }

    /** A record that names no commits. */
    public Provenance(Map<String, byte[]> labels, String source, List<String> notes,
                      int conflicts) {
        this(labels, source, notes, conflicts, Map.of(), List.of());
    }

    /**
     * A record with its commits put in the order of their time, then of their hash. However
     * the commits were met while reading, the same record then numbers them alike, and what is
     * counted by commit does not depend on where the record was read from.
     */
    public static Provenance ordered(Map<String, byte[]> labels, String source,
                                     List<String> notes, int conflicts,
                                     Map<String, int[]> commitOf, List<Commit> commits) {
        List<Integer> order = new ArrayList<>();

        for (int k = 0; k < commits.size(); k++) {
            order.add(k);
        }

        order.sort(Comparator.comparingLong((Integer k) -> commits.get(k).time())
                .thenComparing(k -> commits.get(k).id()));
        int[] placed = new int[commits.size() + 1];         // Old number to new number
        List<Commit> sorted = new ArrayList<>();

        for (int k = 0; k < order.size(); k++) {
            placed[order.get(k) + 1] = k + 1;
            sorted.add(commits.get(order.get(k)));
        }

        Map<String, int[]> renumbered = new HashMap<>();
        commitOf.forEach((file, of) -> {
            int[] out = new int[of.length];
            for (int l = 0; l < of.length; l++) {
                out[l] = placed[of[l]];
            }
            renumbered.put(file, out);
        });
        return new Provenance(labels, source, notes, conflicts, renumbered, sorted);
    }

    /** No record at all. */
    public static Provenance none(String why) {
        return new Provenance(Map.of(), "none", why.isEmpty() ? List.of() : List.of(why), 0);
    }

    /** Whether any line of any file has a label. */
    public boolean recorded() {
        for (byte[] file : labels.values()) {
            for (byte b : file) {
                if (b != NONE) {
                    return true;
                }
            }
        }

        return false;
    }

    public byte label(String file, int line) {
        byte[] of = labels.get(file);
        return of == null || line < 1 || line > of.length ? NONE : of[line - 1];
    }

    /** The index in {@link #commits} of the commit of a line, or -1 where none is recorded. */
    public int commit(String file, int line) {
        int[] of = commitOf.get(file);
        return of == null || line < 1 || line > of.length ? -1 : of[line - 1] - 1;
    }

    /** The word that the tables use for a label, with the word to use where nothing is recorded. */
    public static String word(byte label, String none) {
        return switch (label) {
            case AI -> "ai";
            case PERSON -> "person";
            default -> none;
        };
    }
}
