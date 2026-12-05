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

    public static String csv(Provenance p, Corpus corpus) {
        boolean commits = !p.commits().isEmpty();
        StringBuilder b = new StringBuilder(commits ? WITH_COMMITS : HEADER).append('\n');
        for (SourceFile f : corpus.files()) {
            int lines = f.shape().lines();
            int from = 1;
            while (from <= lines) {
                byte label = p.label(f.path(), from);
                int commit = p.commit(f.path(), from);
                int to = from;
                while (to + 1 <= lines && p.label(f.path(), to + 1) == label
                        && p.commit(f.path(), to + 1) == commit) {
                    to++;
                }
                if (label != Provenance.NONE || commit >= 0) {
                    b.append('"').append(f.path().replace("\"", "\"\"")).append("\",").append(from)
                            .append(',').append(to).append(',')
                            .append(label == Provenance.AI ? "ai"
                                    : label == Provenance.PERSON ? "person" : "none");
                    if (commits) {
                        b.append(',').append(commit < 0 ? "" : p.commits().get(commit).id())
                                .append(',')
                                .append(commit < 0 ? "" : p.commits().get(commit).time());
                    }
                    b.append('\n');
                }
                from = to + 1;
            }
        }
        return b.toString();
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
        List<String> notes = new ArrayList<>();
        int unknown = 0;
        int row = 0;
        boolean withCommits = false;
        for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
            row++;
            if (line.strip().equals(WITH_COMMITS)) {
                withCommits = true;
            }
            if (line.isBlank() || line.strip().equals(HEADER) || line.strip().equals(WITH_COMMITS)) {
                continue;
            }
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
            byte[] of = labels.get(path);
            if (of == null) {
                unknown++;
                continue;
            }
            byte value = label.equals("ai") ? Provenance.AI
                    : label.equals("person") ? Provenance.PERSON : Provenance.NONE;
            int number = 0;
            if (!commit.isEmpty()) {
                Integer known = index.get(commit);
                if (known == null) {
                    known = commits.size();
                    index.put(commit, known);
                    commits.add(new Provenance.Commit(commit, at, value));
                }
                number = known + 1;
            }
            for (int l = Math.max(1, from); l <= Math.min(to, of.length); l++) {
                of[l - 1] = value;
                commitOf.get(path)[l - 1] = number;
            }
        }
        if (unknown > 0) {
            notes.add(unknown + " rows name files that the project does not have");
        }
        return Provenance.ordered(labels, "the table " + file.getFileName(), notes, 0,
                commits.isEmpty() ? Map.of() : commitOf, commits);
    }
}
