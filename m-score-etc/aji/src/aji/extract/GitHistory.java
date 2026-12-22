package aji.extract;

import aji.shape.Corpus;
import aji.shape.Provenance;
import aji.shape.SourceFile;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads who wrote each line from the git history of the project: {@code git log} for the date
 * and the marks of every commit, {@code git blame} for the commit of every line.
 *
 * <p>git runs as an external process and only reads. When git is absent, or the project root
 * is not inside a repository, the result is an empty record with a note, and aji goes on.
 */
public final class GitHistory {

    private GitHistory() {
    }

    private static final char RECORD = '\u001e';
    private static final char FIELD = '\u001f';
    private static final Pattern BLAME_HEADER =
            Pattern.compile("^([0-9a-f]{40}) \\d+ (\\d+) (\\d+)$", Pattern.MULTILINE);
    private static final int TIMEOUT_SECONDS = 120;

    /** One commit: when it was written, and whether it is marked as written with an AI tool. */
    public record Commit(long time, boolean ai) {
    }

    /** A run of lines of a file that one commit last changed. */
    public record Lines(String commit, int from, int count) {
    }

    /**
     * @param root    the project root
     * @param adopted the adoption date as ISO text, or "" for none
     * @param marks   the patterns that mark a commit as AI-written
     */
    public static Provenance read(Path root, Corpus corpus, String adopted, List<String> marks) {
        String top;
        Map<String, Commit> commits;

        try {
            top = run(root, "rev-parse", "--show-toplevel");
            if (top == null) {
                return Provenance.none("the project root is not inside a git repository: " + root);
            }
            String log = run(root, "log", "--format=" + "%x1e%H%x1f%at%x1f%an%x1f%ae%x1f%B");
            commits = parseLog(log == null ? "" : log, marks);
        } catch (IOException ex) {
            return Provenance.none("git could not be run: " + ex.getMessage());
        }

        // Without an adoption date no commit precedes it, so no line counts as a person's.
        long adoptedAt;

        if (adopted.isEmpty()) {
            adoptedAt = Long.MIN_VALUE;
        } else {
            adoptedAt = LocalDate.parse(adopted).atStartOfDay(ZoneOffset.UTC).toEpochSecond();
        }

        Map<String, byte[]> labels = new HashMap<>();
        Map<String, int[]> commitOf = new HashMap<>();
        Map<String, Integer> index = new HashMap<>();
        List<Provenance.Commit> listed = new ArrayList<>();
        int[] conflicts = new int[1];
        int untracked = 0;

        // Git answers one file at a time and slowly, so several are asked for at once. The answers
        // are read in the order of the files, which keeps the numbers of the commits the same.
        ExecutorService pool = Executors.newFixedThreadPool(
                Math.max(1, Math.min(8, Runtime.getRuntime().availableProcessors())));

        try {
            Map<String, Future<String>> blames = new HashMap<>();
            for (SourceFile f : corpus.files()) {
                blames.put(f.path(), pool.submit(() -> run(root, "blame", "--incremental", "--",
                        f.path())));
            }
            for (SourceFile file : corpus.files()) {
                String blame = answer(blames.get(file.path()));
                if (blame == null) {
                    untracked++;
                    continue;
                }
                List<Lines> runs = parseBlame(blame);
                labels.put(file.path(), label(runs, commits, adoptedAt, file.shape().lines(),
                        conflicts));
                commitOf.put(file.path(), commitOf(runs, commits, adoptedAt, file.shape().lines(),
                        index, listed));
            }
        } finally {
            pool.shutdownNow();
        }

        List<String> notes = new ArrayList<>();
        long ai = commits.values().stream().filter(Commit::ai).count();
        notes.add(commits.size() + " commits read, " + ai + " marked as written with an AI tool");

        if (adopted.isEmpty()) {
            notes.add("the project file names no adoption date, so no line counts as a person's");
        }

        if (untracked > 0) {
            notes.add(untracked + " files are not in the repository and have no record");
        }

        return Provenance.ordered(labels, "git, repository " + top.strip().replace('\\', '/')
                + (adopted.isEmpty() ? "" : ", adoption date " + adopted), notes, conflicts[0],
                commitOf, listed);
    }

    /** What git said of one file, or null when it said nothing, as for a file it does not hold. */
    private static String answer(Future<String> blame) {
        try {
            return blame.get();
        } catch (InterruptedException | ExecutionException ex) {
            return null;
        }
    }

    /**
     * The commits of a log written with the format of {@link #read}: a record separator, then
     * hash, author time, author name, author address and message, with unit separators between.
     */
    public static Map<String, Commit> parseLog(String log, List<String> marks) {
        List<Pattern> patterns = new ArrayList<>();

        for (String m : marks) {
            patterns.add(Pattern.compile(m, Pattern.CASE_INSENSITIVE | Pattern.MULTILINE));
        }

        Map<String, Commit> out = new HashMap<>();

        for (String record : log.split(String.valueOf(RECORD))) {
            String[] f = record.split(String.valueOf(FIELD), 5);
            if (f.length < 5 || f[0].isBlank()) {
                continue;
            }
            String text = f[2] + " <" + f[3] + ">\n" + f[4];
            boolean ai = patterns.stream().anyMatch(p -> p.matcher(text).find());
            long time;
            try {
                time = Long.parseLong(f[1].trim());
            } catch (NumberFormatException ex) {
                continue;
            }
            out.put(f[0].trim(), new Commit(time, ai));
        }

        return out;
    }

    /** The runs of lines of {@code git blame --incremental}. */
    public static List<Lines> parseBlame(String blame) {
        List<Lines> out = new ArrayList<>();
        Matcher m = BLAME_HEADER.matcher(blame);

        while (m.find()) {
            out.add(new Lines(m.group(1), Integer.parseInt(m.group(2)),
                    Integer.parseInt(m.group(3))));
        }

        return out;
    }

    /**
     * The label of every line. A line is AI-written when its commit is marked, a person's when
     * its commit precedes the adoption date, and unrecorded otherwise. Where both hold, the
     * mark decides, since it is evidence about that commit and the date is an assumption about
     * the whole project; the line is AI-written and is counted as a conflict.
     */
    public static byte[] label(List<Lines> blame, Map<String, Commit> commits, long adoptedAt,
                               int lines, int[] conflicts) {
        byte[] out = new byte[lines];

        for (Lines run : blame) {
            Commit commit = commits.get(run.commit());
            if (commit == null) {
                continue;                               // Not committed yet
            }
            boolean old = commit.time() < adoptedAt;
            byte label = labelOf(commit, old);
            for (int l = run.from(); l < run.from() + run.count(); l++) {
                if (l >= 1 && l <= lines) {
                    out[l - 1] = label;
                    conflicts[0] += old && commit.ai() ? 1 : 0;
                }
            }
        }

        return out;
    }

    /**
     * A mark of an AI tool decides; without one, a commit from before the adoption is a person's.
     */
    private static byte labelOf(Commit commit, boolean old) {
        if (commit.ai()) {
            return Provenance.AI;
        }

        return old ? Provenance.PERSON : Provenance.NONE;
    }

    /**
     * The commit of every line, as one more than its index in {@code listed}, or 0 for a line
     * that is not committed yet. A commit met for the first time is added to the list with
     * the label that {@link #label} gives its lines.
     */
    public static int[] commitOf(List<Lines> blame, Map<String, Commit> commits, long adoptedAt,
                                 int lines, Map<String, Integer> index,
                                 List<Provenance.Commit> listed) {
        int[] out = new int[lines];

        for (Lines run : blame) {
            Commit commit = commits.get(run.commit());
            if (commit == null) {
                continue;
            }
            Integer at = index.get(run.commit());
            if (at == null) {
                at = listed.size();
                index.put(run.commit(), at);
                byte label = labelOf(commit, commit.time() < adoptedAt);
                listed.add(new Provenance.Commit(run.commit(), commit.time(), label));
            }
            for (int l = run.from(); l < run.from() + run.count(); l++) {
                if (l >= 1 && l <= lines) {
                    out[l - 1] = at + 1;
                }
            }
        }

        return out;
    }

    /** Runs git in the project root; returns what it wrote, or null when it failed. */
    private static String run(Path root, String... arguments) throws IOException {
        List<String> command = new ArrayList<>(List.of("git", "-C", root.toString(),
                "-c", "core.quotepath=off"));
        command.addAll(List.of(arguments));
        Process p = new ProcessBuilder(command).redirectError(ProcessBuilder.Redirect.DISCARD)
                .start();

        try {
            p.getOutputStream().close();
            byte[] out = p.getInputStream().readAllBytes();
            if (!p.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                p.destroyForcibly();
                return null;
            }
            return p.exitValue() == 0 ? new String(out, StandardCharsets.UTF_8) : null;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            p.destroyForcibly();
            return null;
        }
    }
}
