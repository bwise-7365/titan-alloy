package aji.clang;

import aji.clang.CompileCommands.Command;
import aji.spec.Glob;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Compiles a copy of the project, so that a patch can be tried without touching the project.
 * The copy keeps its place, since a compiler may write the paths into the object file.
 */
final class StagedBuild implements Build {

    private static final byte[] MARK = {(byte) 0xEF, (byte) 0xBB, (byte) 0xBF};

    private final Path root;
    private final Path tree;
    private final Path objects;
    private final CompileCommands commands;
    private final Includes includes;
    private final Compiler compiler;
    private final Pattern rootInArgument;

    /**
     * @param leftOut the folders that the copy does without: version control and builds
     * @param work    an empty folder for the copy and the object files
     */
    StagedBuild(Path root, List<Glob> leftOut, CompileCommands commands, Includes includes,
                Compiler compiler, Path work) throws IOException {
        this.root = root;
        this.tree = work.resolve("tree");
        this.objects = Files.createDirectories(work.resolve("objects"));
        this.commands = commands;
        this.includes = includes;
        this.compiler = compiler;
        this.rootInArgument = pattern(root);

        copy(leftOut);
    }

    /**
     * Compiles one source twice and stops when the object files differ: then no comparison of
     * machine code can show that a patch is sound.
     */
    void check() throws IOException {
        String source = commands.bySource().keySet().stream()
                .filter(s -> Files.exists(tree.resolve(s)))
                .min(Comparator.comparingLong((String s) -> root.resolve(s).toFile().length())
                        .thenComparing(s -> s)).orElseThrow();
        Compiled first = compile(List.of(source), Map.of()).get(source);
        Compiled second = compile(List.of(source), Map.of()).get(source);

        if (!first.ok()) {
            throw new IOException(cannotCompile(source, first));
        }

        if (!first.equals(second)) {
            throw new IOException("the compiler does not give the same object file twice for "
                    + source + ", so aji cannot prove a patch by comparing machine code");
        }
    }

    static String cannotCompile(String source, Compiled result) {
        return "the project does not compile as it stands, so aji cannot prove its patches. "
                + source + ": " + result.error();
    }

    @Override
    public Set<String> sourcesOf(Collection<String> files) {
        Set<String> out = new TreeSet<>(includes.usersOf(files));
        out.addAll(files);
        out.retainAll(commands.bySource().keySet());
        return out;
    }

    @Override
    public Map<String, Compiled> compile(Collection<String> sources, Map<String, String> texts)
            throws IOException {
        return each(sources, texts, this::compile);
    }

    @Override
    public Set<String> sameButForStoredText(Collection<String> sources,
                                            Map<String, String> before,
                                            Map<String, String> after) throws IOException {
        for (Map.Entry<String, String> e : after.entrySet()) {
            String was = before.containsKey(e.getKey()) ? before.get(e.getKey())
                    : Files.readString(root.resolve(e.getKey()), StandardCharsets.UTF_8);
            if (!StoredText.sameConstants(was, e.getValue())) {
                return Set.of();                        // The patch itself changes a constant
            }
        }

        Map<String, String> old = each(sources, before, this::preprocess);
        Map<String, String> now = each(sources, after, this::preprocess);
        Set<String> out = new TreeSet<>();
        each(sources, Map.of(), s -> sameBeside(s, old.get(s), now.get(s)))
                .forEach((source, same) -> out.addAll(same ? Set.of(source) : Set.of()));
        return out;
    }

    /** What is done with one source. */
    private interface Step<T> {
        T of(String source) throws IOException;
    }

    /** Does a step with each source, several at a time, while texts stand in for files. */
    private <T> Map<String, T> each(Collection<String> sources, Map<String, String> texts,
                                    Step<T> step) throws IOException {
        ExecutorService pool = Executors.newFixedThreadPool(Clang.width());

        try {
            for (Map.Entry<String, String> e : texts.entrySet()) {
                put(e.getKey(), e.getValue());
            }
            Map<String, Future<T>> running = new LinkedHashMap<>();
            for (String source : sources) {
                running.put(source, pool.submit(() -> step.of(source)));
            }
            Map<String, T> out = new LinkedHashMap<>();
            for (Map.Entry<String, Future<T>> e : running.entrySet()) {
                out.put(e.getKey(), answer(e.getValue()));
            }
            return out;
        } finally {
            pool.shutdownNow();
            for (String file : texts.keySet()) {
                Files.write(tree.resolve(file), Files.readAllBytes(root.resolve(file)));
            }
        }
    }

    private static <T> T answer(Future<T> running) throws IOException {
        try {
            return running.get();
        } catch (ExecutionException ex) {
            throw new IOException(ex.getCause().getMessage(), ex.getCause());
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IOException("interrupted while the sources were compiled", ex);
        }
    }

    private Compiled compile(String source) throws IOException {
        Command command = commands.bySource().get(source);
        return compiler.compile(command, arguments(command), tree.resolve(source),
                object(source, ".obj"));
    }

    private String preprocess(String source) throws IOException {
        Command command = commands.bySource().get(source);
        return compiler.preprocess(command, arguments(command), tree.resolve(source),
                object(source, ".ii"));
    }

    /** Whether two preprocessed texts give the same machine code with their strings level. */
    private boolean sameBeside(String source, String before, String after) throws IOException {
        String level = StoredText.level(before, after);

        if (level == null) {
            return false;
        }

        Command command = commands.bySource().get(source);
        Path text = object(source, ".ii");
        Path object = object(source, ".obj");
        Compiled old = compiler.compileText(command, arguments(command), before, text, object);
        Compiled now = compiler.compileText(command, arguments(command), level, text, object);

        if (!old.ok()) {
            throw new IOException(source + " does not compile from its preprocessed text: "
                    + old.error());
        }

        return old.equals(now);
    }

    private List<String> arguments(Command command) {
        return command.arguments().stream().map(this::inCopy).toList();
    }

    private Path object(String source, String ending) {
        return objects.resolve(source.replace('/', '~') + ending);
    }

    // ---- the copy ---------------------------------------------------------------------------

    /** Writes a text in place of a file, in the encoding that the file has. */
    private void put(String file, String text) throws IOException {
        byte[] was = Files.readAllBytes(root.resolve(file));
        boolean marked = was.length >= 3 && Arrays.equals(Arrays.copyOf(was, 3), MARK);
        String old = new String(was, StandardCharsets.UTF_8);

        if (!Arrays.equals(old.getBytes(StandardCharsets.UTF_8), was)) {
            throw new IOException(file + " is not UTF-8, so aji cannot write a patched copy");
        }

        Files.writeString(tree.resolve(file), marked ? "\uFEFF" + text : text,
                StandardCharsets.UTF_8);
    }

    private void copy(List<Glob> leftOut) throws IOException {
        Files.walkFileTree(root, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes a)
                    throws IOException {
                String inside = root.relativize(dir).toString().replace('\\', '/') + "/x";
                if (leftOut.stream().anyMatch(g -> g.matches(inside))) {
                    return FileVisitResult.SKIP_SUBTREE;
                }
                Files.createDirectories(tree.resolve(root.relativize(dir)));
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes a)
                    throws IOException {
                Path copy = Files.copy(file, tree.resolve(root.relativize(file)));
                copy.toFile().setWritable(true);        // The copy takes over a read-only mark
                return FileVisitResult.CONTINUE;
            }
        });
    }

    /** An argument with the project root replaced by the copy, unless it names a build folder. */
    private String inCopy(String argument) {
        Matcher m = rootInArgument.matcher(argument);
        StringBuilder b = new StringBuilder();

        while (m.find()) {
            boolean copied = new File(tree + argument.substring(m.end())).exists();
            String to = copied ? tree.toString() : m.group();
            m.appendReplacement(b, Matcher.quoteReplacement(to));
        }

        return m.appendTail(b).toString();
    }

    private static Pattern pattern(Path root) {
        String slash = "[\\\\/]+";
        String path = Arrays.stream(root.toString().split(slash)).map(Pattern::quote)
                .collect(Collectors.joining(slash));
        return Pattern.compile("(?i)" + path + "(?=[\\\\/]|$)");
    }
}
