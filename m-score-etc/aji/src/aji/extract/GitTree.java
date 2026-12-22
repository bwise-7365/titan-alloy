package aji.extract;

import aji.lex.Lexer;
import aji.shape.Corpus;
import aji.shape.SourceFile;
import aji.spec.Glob;
import aji.spec.ProjectSpec;
import aji.spec.Settings;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Reads the source files of a project as they stood in git on a date: the files of the last
 * commit before that date, chosen by the same patterns as the files on disk. A repository
 * whose owner says "everything before this date is my own work" gives a body of that work in
 * this way, whatever was done to the files afterwards.
 *
 * <p>git runs as an external process and only reads: {@code rev-list} for the commit,
 * {@code ls-tree} for its files, and one {@code cat-file --batch} for their text.
 */
public final class GitTree {

    private GitTree() {
    }

    /**
     * @param corpus   the files of the commit that the project's patterns choose; empty when
     *                 nothing could be read
     * @param revision the commit, or "" when none was found
     * @param notes    what went wrong, when the corpus is empty
     */
    public record Snapshot(Corpus corpus, String revision, List<String> notes) {
    }

    /**
     * @param date the day, as ISO text; the commit read is the last one made before the start
     *             of that day (UTC)
     */
    public static Snapshot asOf(ProjectSpec spec, String date) {
        Lexer.Dialect dialect = spec.language().dialect();
        Path root = spec.root().toAbsolutePath().normalize();

        try {
            // The project may be a folder of a larger repository. Git names files from the top of
            // the repository, and the prefix is what stands before the project's own paths.
            String prefix = line(root, "rev-parse", "--show-prefix");
            if (prefix == null) {
                return none(dialect, "the project root is not inside a git repository: " + root);
            }
            String revision = line(root, "rev-list", "-1", "--before=" + date + "T00:00:00Z",
                    "HEAD");
            if (revision == null || revision.isEmpty()) {
                return none(dialect, "the repository has no commit before " + date);
            }
            byte[] listing = run(root, "ls-tree", "-r", "--name-only", "--full-tree", "-z",
                    revision);
            if (listing == null) {
                return none(dialect, "git could not list the files of " + revision);
            }
            List<String> paths = new ArrayList<>();
            for (String full : new String(listing, StandardCharsets.UTF_8).split("\0")) {
                if (full.startsWith(prefix) && chosen(spec, full.substring(prefix.length()))) {
                    paths.add(full.substring(prefix.length()));
                }
            }
            paths.sort(null);
            List<String> texts = contents(root, revision, prefix, paths);
            Settings set = spec.settings();
            List<SourceFile> files = new ArrayList<>();
            for (int k = 0; k < paths.size(); k++) {
                if (texts.get(k) != null) {
                    String p = paths.get(k);
                    files.add(SourceFile.of(p, texts.get(k), dialect, false, set.isGenerated(p),
                            set.isVendored(p), set.isEntry(p)));
                }
            }
            return new Snapshot(new Corpus(dialect, files), revision, List.of());
        } catch (IOException ex) {
            return none(dialect, "git could not be run: " + ex.getMessage());
        }
    }

    private static Snapshot none(Lexer.Dialect dialect, String why) {
        return new Snapshot(new Corpus(dialect, List.of()), "", List.of(why));
    }

    /**
     * Whether the project's patterns choose a path: it is a source file of the language, under
     * a source directory, not excluded and not a test.
     */
    public static boolean chosen(ProjectSpec spec, String path) {
        String name = path.substring(path.lastIndexOf('/') + 1);

        if (!spec.language().accepts(name) || spec.isTest(path)) {
            return false;
        }

        if (!spec.sourceDirs().isEmpty()) {
            boolean under = false;
            for (String dir : spec.sourceDirs()) {
                String d = dir.replace('\\', '/').replaceAll("^\\./|/$", "");
                under |= d.isEmpty() || d.equals(".") || path.startsWith(d + "/");
            }
            if (!under) {
                return false;
            }
        }

        for (Glob g : spec.allExcludes()) {
            if (g.matches(path)) {
                return false;
            }
        }

        return true;
    }

    /** The text of each path at a revision, in order; null for one that could not be read. */
    private static List<String> contents(Path root, String revision, String prefix,
                                         List<String> paths) throws IOException {
        List<String> out = new ArrayList<>();

        if (paths.isEmpty()) {
            return out;
        }

        // One process answers for all the files, since starting git for each would take minutes.
        Process p = new ProcessBuilder("git", "-C", root.toString(), "cat-file", "--batch")
                .redirectError(ProcessBuilder.Redirect.DISCARD).start();

        try (OutputStream to = p.getOutputStream();
             InputStream from = new BufferedInputStream(p.getInputStream())) {
            for (String path : paths) {
                to.write((revision + ":" + prefix + path + "\n").getBytes(StandardCharsets.UTF_8));
                to.flush();
                String header = readLine(from);
                String[] parts = header.split(" ");
                if (parts.length != 3 || !parts[1].equals("blob")) {
                    out.add(null);              // "... missing", or not a file
                    // A thing that is no file still sends its contents, which must be read past.
                    if (parts.length == 3) {
                        from.readNBytes(Integer.parseInt(parts[2]) + 1);
                    }
                    continue;
                }
                byte[] bytes = from.readNBytes(Integer.parseInt(parts[2]));
                from.read();                    // The line end after the contents
                String text = new String(bytes, StandardCharsets.UTF_8);
                out.add(text.startsWith("﻿") ? text.substring(1) : text);
            }
        } finally {
            p.destroy();
        }

        return out;
    }

    private static String readLine(InputStream in) throws IOException {
        StringBuilder b = new StringBuilder();
        int ch;

        while ((ch = in.read()) >= 0 && ch != '\n') {
            b.append((char) ch);
        }

        return b.toString();
    }

    private static String line(Path root, String... arguments) throws IOException {
        byte[] out = run(root, arguments);
        return out == null ? null : new String(out, StandardCharsets.UTF_8).strip();
    }

    private static byte[] run(Path root, String... arguments) throws IOException {
        List<String> command = new ArrayList<>(List.of("git", "-C", root.toString(), "-c",
                "core.quotepath=off"));
        command.addAll(List.of(arguments));
        Process p = new ProcessBuilder(command).redirectError(ProcessBuilder.Redirect.DISCARD)
                .start();

        try {
            p.getOutputStream().close();
            byte[] out = p.getInputStream().readAllBytes();
            if (!p.waitFor(120, TimeUnit.SECONDS)) {
                p.destroyForcibly();
                return null;
            }
            return p.exitValue() == 0 ? out : null;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            p.destroyForcibly();
            return null;
        }
    }
}
