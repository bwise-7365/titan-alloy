package aji.clang;

import aji.clang.CompileCommands.Command;
import aji.deps.CppDeps;
import aji.deps.SourceUnit;
import aji.shape.Conditions;
import aji.shape.Corpus;
import aji.shape.SourceFile;
import aji.spec.ClangSetting;
import aji.spec.ProjectSpec;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import java.util.stream.Stream;

/**
 * Reads the C++ of a project with Clang's parser and compiles it with the project's own
 * commands. Whatever stands in the way of either is an error that names the cause: nothing
 * here carries on with less than the whole project.
 */
public final class Clang implements AutoCloseable {

    /** The most files that an error message lists. */
    private static final int LISTED = 20;

    /** How long to try to delete a file, and how long to wait between two trials. */
    private static final long PATIENCE = TimeUnit.SECONDS.toNanos(20);
    private static final long PAUSE = TimeUnit.MILLISECONDS.toNanos(50);

    private final ProjectSpec spec;
    private final ClangSetting setting;
    private final Corpus corpus;
    private final Path work;
    private final CompileCommands commands;
    private final Includes includes;
    private final Map<String, Command> commandOf;
    private String version = "";

    private Clang(ProjectSpec spec, Corpus corpus, Path work) throws IOException {
        this.spec = spec;
        this.setting = spec.settings().clang();
        this.corpus = corpus;
        this.work = work;
        this.commands = CompileCommands.read(setting.compileCommands(), spec.root());
        this.includes = new Includes(CppDeps.find(corpus.files().stream()
                .map(f -> new SourceUnit(f.path(), f.text())).toList(), spec.includeDirs()).deps());
        this.commandOf = commandOf();
    }

    /**
     * @throws IOException when the project file does not say how to read and compile the
     *                     project, or when a file has no compile command
     */
    public static Clang of(ProjectSpec spec, Corpus corpus) throws IOException {
        ClangSetting setting = spec.settings().clang();

        if (setting == null) {
            throw new IOException("the project file has no line <clang clangd=\"...\""
                    + " compile-commands=\"...\"/>. aji reads the conditions of C++ with Clang and"
                    + " compiles every patch of C++ before it offers it, so it needs both"
                    + " (README Section 25)");
        }

        if (!Files.isRegularFile(setting.clangd())) {
            throw new IOException("no clangd at " + setting.clangd() + ", which the line"
                    + " <clang .../> of the project file names");
        }

        Path work = Files.createTempDirectory("aji-clang-");

        try {
            return new Clang(spec, corpus, work);
        } catch (IOException | RuntimeException ex) {
            delete(work);
            throw ex;
        }
    }

    /** How many files are read or compiled at a time: half of what the processor allows. */
    static int width() {
        return Math.max(1, Runtime.getRuntime().availableProcessors() / 2);
    }

    /** What read the project, for the report. */
    public String describe() {
        return version + ", with the commands of " + setting.compileCommands();
    }

    // ---- the conditions ---------------------------------------------------------------------

    /** The operands of {@code &&} and {@code ||} in every file that the findings read. */
    public Conditions conditions() throws IOException {
        Map<Path, SourceFile> files = new LinkedHashMap<>();
        Map<String, List<Conditions.Chain>> chains = new LinkedHashMap<>();
        Map<String, List<Integer>> unread = new TreeMap<>();
        Map<String, String> errors = new TreeMap<>();

        for (SourceFile f : corpus.inScope()) {
            if (commandOf.containsKey(f.path()) && ConditionReader.hasOperator(f)) {
                files.put(spec.root().resolve(f.path()), f);
            } else {
                chains.put(f.path(), List.of());        // Skipped, or without a condition
            }
        }

        try (Clangd clangd = new Clangd(setting.clangd(), options(files.values()),
                spec.root(), work.resolve("clangd.log"), width())) {
            version = clangd.version();
            clangd.read(files.entrySet().stream().map(e -> new Clangd.Document(e.getKey(),
                    e.getValue().text())).toList(), (document, tree, found) -> {
                SourceFile f = files.get(document.file());
                if (!found.isEmpty()) {
                    errors.put(f.path(), found.get(0));
                    return;
                }
                ConditionReader.Result result = ConditionReader.of(f, tree);
                chains.put(f.path(), result.chains());
                if (!result.unread().isEmpty()) {
                    unread.put(f.path(), result.unread());
                }
            });
        }

        if (!errors.isEmpty()) {
            throw new IOException("Clang finds errors in " + errors.size() + " of the "
                    + files.size() + " files that it read, so what it says of them cannot be"
                    + " trusted:" + listing(errors));
        }

        return new Conditions(chains, skipped(), unread);
    }

    /** Writes the commands for clangd, a header with those of a source that includes it. */
    private List<String> options(Iterable<SourceFile> files) throws IOException {
        List<Object> entries = new ArrayList<>();
        List<String> gnu = new ArrayList<>();

        for (SourceFile f : files) {
            Command command = commandOf.get(f.path());
            List<String> arguments = new ArrayList<>(command.arguments());
            if (command.microsoft()) {
                arguments.add("/TP");
            } else {
                arguments.addAll(List.of("-x", header(f.path()) ? "c++-header" : "c++"));
                gnu.add(command.compiler().replace('\\', '/'));
            }
            String file = spec.root().resolve(f.path()).toString();
            arguments.add(file);
            entries.add(Map.of("directory", command.directory().toString(), "file", file,
                    "arguments", arguments));
        }

        Files.writeString(work.resolve("compile_commands.json"), Json.write(entries),
                StandardCharsets.UTF_8);
        List<String> out = new ArrayList<>(List.of("--compile-commands-dir=" + work,
                "--background-index=false", "--clang-tidy=false", "--enable-config=false",
                "--log=error"));

        if (!gnu.isEmpty()) {
            out.add("--query-driver=" + String.join(",", gnu.stream().distinct().toList()));
        }

        return out;
    }

    // ---- the commands -----------------------------------------------------------------------

    /** The command of each file that the findings read. */
    private Map<String, Command> commandOf() throws IOException {
        Map<String, Command> out = new LinkedHashMap<>();
        Map<String, String> without = new TreeMap<>();

        for (SourceFile f : corpus.inScope()) {
            String path = f.path();
            Command own = commands.bySource().get(path);
            String user = own == null ? includes.nearest(path, commands.bySource().keySet()) : null;
            if (own != null || user != null) {
                out.put(path, own != null ? own : commands.bySource().get(user));
            } else if (setting.skipped(path) == null) {
                without.put(path, header(path) ? "no source that is compiled includes it"
                        : "no command compiles it");
            }
        }

        if (!without.isEmpty()) {
            throw new IOException(commands.file() + " has no command for " + without.size()
                    + " files of the project. Configure a build that compiles them, or name them"
                    + " in the project file with <skip glob=\"...\" reason=\"...\"/> inside"
                    + " <clang ...>:" + listing(without));
        }

        checkSkips();
        out.keySet().removeIf(path -> setting.skipped(path) != null);
        return out;
    }

    /** Refuses a skip that excepts no file, so that none outlives its reason. */
    private void checkSkips() throws IOException {
        for (ClangSetting.Skip skip : setting.skips()) {
            if (corpus.inScope().stream().noneMatch(f -> skip.files().matches(f.path()))) {
                throw new IOException("<skip glob=\"" + skip.files().pattern() + "\"> in the"
                        + " project file matches no file");
            }
        }
    }

    private Map<String, String> skipped() {
        Map<String, String> out = new TreeMap<>();

        for (SourceFile f : corpus.inScope()) {
            String reason = setting.skipped(f.path());
            if (reason != null) {
                out.put(f.path(), reason);
            }
        }

        return out;
    }

    private static boolean header(String path) {
        return path.matches("(?i).*\\.(h|hh|hpp|hxx|inl|ipp|tpp)");
    }

    private static String listing(Map<String, String> files) {
        StringBuilder b = new StringBuilder();
        files.entrySet().stream().limit(LISTED).forEach(e -> b.append("\n  ").append(e.getKey())
                .append(": ").append(e.getValue()));

        if (files.size() > LISTED) {
            b.append("\n  ... and ").append(files.size() - LISTED).append(" more");
        }

        return b.toString();
    }

    // ---- the build --------------------------------------------------------------------------

    /** A copy of the project to compile patches in, once its compiler is seen to work. */
    public Build build() throws IOException {
        StagedBuild build = new StagedBuild(spec.root(), spec.defaultExcludesOnly(), commands,
                includes, new Compiler(setting.environment(), work), work);
        build.check();
        return build;
    }

    @Override
    public void close() throws IOException {
        delete(work);
    }

    /** Deletes the working folder, which aji made. */
    private static void delete(Path folder) throws IOException {
        List<Path> all;

        try (Stream<Path> walk = Files.walk(folder)) {
            all = walk.sorted(Comparator.reverseOrder()).toList();
        }

        for (Path p : all) {
            delete(p, System.nanoTime() + PATIENCE);
        }
    }

    /**
     * Deletes one file or empty folder. Windows can hold a file for a moment after the program
     * that wrote it has ended, so this tries again until the time given.
     */
    private static void delete(Path p, long until) throws IOException {
        while (true) {
            try {
                p.toFile().setWritable(true);
                Files.delete(p);
                return;
            } catch (IOException ex) {
                if (System.nanoTime() > until) {
                    throw new IOException("cannot delete the temporary file " + p + ": "
                            + ex.getMessage(), ex);
                }
                LockSupport.parkNanos(PAUSE);
            }
        }
    }
}
