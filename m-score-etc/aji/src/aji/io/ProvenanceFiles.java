package aji.io;

import aji.shape.Corpus;
import aji.shape.Provenance;
import aji.shape.SourceFile;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Reads and writes a record of who wrote each line as a table: one row for each run of lines
 * with the same label, {@code file,from_line,to_line,label}, where the label is {@code ai} or
 * {@code person}. Lines that no row covers have no record.
 *
 * <p>A record that names the commit of each line is written with two more columns,
 * {@code commit,time}: the hash of the commit and when it was written, in seconds since 1970.
 * A run of lines then also ends where the commit changes, and lines of a commit with no
 * record either way have the label {@code none}. The first line of the table says which of
 * the two forms it has.
 *
 * <p>aji writes the table when it reads the git history, and reads one in place of the
 * history with {@code --provenance FILE}, so that a run can be repeated without git.
 */
public final class ProvenanceFiles {

    private ProvenanceFiles() {
    }

    private static final String HEADER = "file,from_line,to_line,label";
    private static final String WITH_COMMITS = HEADER + ",commit,time";

    public static String csv(Provenance provenance, Corpus corpus) {
        boolean commits = !provenance.commits().isEmpty();
        StringBuilder b = new StringBuilder(commits ? WITH_COMMITS : HEADER).append('\n');

        for (SourceFile file : corpus.files()) {
            int lines = file.shape().lines();
            int from = 1;
            while (from <= lines) {
                byte label = provenance.label(file.path(), from);
                int commit = provenance.commit(file.path(), from);
                int to = from;
                while (to + 1 <= lines && provenance.label(file.path(), to + 1) == label
                        && provenance.commit(file.path(), to + 1) == commit) {
                    to++;
                }
                if (label != Provenance.NONE || commit >= 0) {
                    b.append('"').append(file.path().replace("\"", "\"\"")).append("\",")
                            .append(from).append(',').append(to).append(',')
                            .append(Provenance.word(label, "none"));
                    if (commits) {
                        b.append(',').append(cells(provenance, commit));
                    }
                    b.append('\n');
                }
                from = to + 1;
            }
        }

        return b.toString();
    }

    /** The identifier and the time of a commit as two cells, both empty where there is none. */
    private static String cells(Provenance provenance, int commit) {
        if (commit < 0) {
            return ",";
        }

        Provenance.Commit c = provenance.commits().get(commit);
        return c.id() + "," + c.time();
    }

    public static Provenance read(Path file, Corpus corpus) throws IOException {
        Map<String, byte[]> labels = new HashMap<>();
        Map<String, int[]> commitOf = new HashMap<>();

        for (SourceFile f : corpus.files()) {
            labels.put(f.path(), new byte[f.shape().lines()]);
            commitOf.put(f.path(), new int[f.shape().lines()]);
        }

        Map<String, Integer> index = new HashMap<>();
        List<Provenance.Commit> commits = new ArrayList<>();
        int unknown = 0;
        int row = 0;
        boolean withCommits = false;

        for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
            row++;
            if (line.strip().equals(WITH_COMMITS)) {
                withCommits = true;
            }
            if (line.isBlank() || line.strip().equals(HEADER)
                    || line.strip().equals(WITH_COMMITS)) {
                continue;
            }
            Row r = row(line, file, row, withCommits);
            byte[] of = labels.get(r.path());
            // The table may come from another state of the project; a note tells how many rows
            // found no file.
            if (of == null) {
                unknown++;
                continue;
            }
            int number = r.commit().isEmpty() ? 0 : 1 + commitNumber(r, index, commits);
            for (int l = Math.max(1, r.from()); l <= Math.min(r.to(), of.length); l++) {
                of[l - 1] = r.value();
                commitOf.get(r.path())[l - 1] = number;
            }
        }

        List<String> notes = new ArrayList<>();

        if (unknown > 0) {
            notes.add(unknown + " rows name files that the project does not have");
        }

        return Provenance.ordered(labels, "the table " + file.getFileName(), notes, 0,
                commits.isEmpty() ? Map.of() : commitOf, commits);
    }

    /** One row of the table, with its label as a value of {@link Provenance}. */
    private record Row(String path, int from, int to, byte value, String commit, long time) {
    }

    /** Reads a row; the last columns are read from the right, since a path may hold commas. */
    private static Row row(String line, Path file, int row,
            boolean withCommits) throws IOException {
        String shape = withCommits ? WITH_COMMITS : HEADER;
        String time = "";
        String commit = "";

        if (withCommits) {
            int last = line.lastIndexOf(',');
            int before = last < 0 ? -1 : line.lastIndexOf(',', last - 1);
            if (before < 0) {
                throw new IOException(file + ": row " + row + " is not " + shape);
            }
            time = line.substring(last + 1).strip();
            commit = line.substring(before + 1, last).strip();
            line = line.substring(0, before);
        }

        int cut = line.lastIndexOf(',');
        int cut2 = cut < 0 ? -1 : line.lastIndexOf(',', cut - 1);
        int cut3 = cut2 < 0 ? -1 : line.lastIndexOf(',', cut2 - 1);

        if (cut3 < 0) {
            throw new IOException(file + ": row " + row + " is not " + shape);
        }

        String path = line.substring(0, cut3).strip();

        if (path.startsWith("\"") && path.endsWith("\"") && path.length() >= 2) {
            path = path.substring(1, path.length() - 1).replace("\"\"", "\"");
        }

        String label = line.substring(cut + 1).strip();
        int from;
        int to;
        long at;

        try {
            from = Integer.parseInt(line.substring(cut3 + 1, cut2).strip());
            to = Integer.parseInt(line.substring(cut2 + 1, cut).strip());
            at = time.isEmpty() ? 0 : Long.parseLong(time);
        } catch (NumberFormatException ex) {
            throw new IOException(file + ": row " + row + " has a number that is no number", ex);
        }

        boolean none = withCommits && label.equals("none");

        if (!label.equals("ai") && !label.equals("person") && !none) {
            throw new IOException(file + ": row " + row + " has the label " + label
                    + "; use ai or person" + (withCommits ? " or none" : ""));
        }

        byte value;

        if (label.equals("ai")) {
            value = Provenance.AI;
        } else if (label.equals("person")) {
            value = Provenance.PERSON;
        } else {
            value = Provenance.NONE;
        }

        return new Row(path, from, to, value, commit, at);
    }

    /** The number of the row's commit among those seen, adding it when it is new. */
    private static int commitNumber(Row r, Map<String, Integer> index,
                                    List<Provenance.Commit> commits) {
        Integer known = index.get(r.commit());

        if (known == null) {
            known = commits.size();
            index.put(r.commit(), known);
            commits.add(new Provenance.Commit(r.commit(), r.time(), r.value()));
        }

        return known;
    }
}
