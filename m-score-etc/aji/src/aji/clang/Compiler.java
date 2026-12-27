package aji.clang;

import aji.clang.CompileCommands.Command;

import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.TimeUnit;

/**
 * Runs the compiler of a project so that equal code gives an equal digest: without debug
 * information, which holds the numbers of columns, and without the time in the file.
 */
final class Compiler {

    /** The longest that one source may take, in minutes. */
    private static final int LIMIT = 10;

    private final Map<String, String> environment;

    /** @param batch a batch file that sets the environment, or null for the present one */
    Compiler(Path batch, Path work) throws IOException {
        this.environment = batch == null ? null : environment(batch, work);
    }

    /**
     * @param arguments the compiler and its arguments, without the source
     * @param object    the object file to write
     */
    Build.Compiled compile(Command command, List<String> arguments, Path source, Path object)
            throws IOException {
        List<String> all = options(command, arguments);
        all.addAll(command.microsoft() ? List.of("/Fo" + object, source.toString())
                : List.of("-o", object.toString(), source.toString()));
        Output output = run(command, all, object);

        return Files.isRegularFile(object) && output.status() == 0
                ? new Build.Compiled(digest(command, object), "")
                : new Build.Compiled("", firstError(output.text()));
    }

    /** The text of a source after its preprocessor, one character for each byte. */
    String preprocess(Command command, List<String> arguments, Path source, Path out)
            throws IOException {
        List<String> all = options(command, arguments);
        all.addAll(command.microsoft() ? List.of("/P", "/Fi" + out, source.toString())
                : List.of("-E", "-o", out.toString(), source.toString()));
        Output output = run(command, all, out);

        if (output.status() != 0 || !Files.isRegularFile(out)) {
            throw new IOException("the preprocessor fails on " + source + ": "
                    + firstError(output.text()));
        }

        return Files.readString(out, StandardCharsets.ISO_8859_1);
    }

    /** Compiles a text that {@link #preprocess} gave, from the file that it is written to. */
    Build.Compiled compileText(Command command, List<String> arguments, String text, Path file,
                               Path object) throws IOException {
        Files.writeString(file, text, StandardCharsets.ISO_8859_1);

        List<String> kind = command.microsoft() ? List.of("/TP", "/WX-")
                : List.of("-w", "-x", "c++-cpp-output");
        List<String> all = new ArrayList<>(arguments);
        all.addAll(kind);
        return compile(command, all, file, object);
    }

    /** Runs the compiler on arguments that it reads from a file, and writes one file. */
    private Output run(Command command, List<String> all, Path out) throws IOException {
        Files.deleteIfExists(out);
        Path response = Path.of(out + ".rsp");
        List<String> lines = all.subList(1, all.size()).stream().map(a -> command.microsoft()
                ? CommandLine.microsoft(a) : CommandLine.gnu(a)).toList();
        Files.write(response, lines, StandardCharsets.UTF_8);

        ProcessBuilder run = new ProcessBuilder(all.get(0), "@" + response)
                .directory(command.directory().toFile());
        prepare(run.environment(), all.get(0));
        return run(run, Path.of(out + ".log"));
    }

    /**
     * The arguments without those on the output, without debug information, and without the
     * translation at link time, which leaves the machine code out of the object file.
     */
    private static List<String> options(Command command, List<String> arguments) {
        List<String> out = new ArrayList<>();

        if (command.microsoft()) {
            for (String a : arguments) {
                if (!a.matches("[/-](Fo.*|Fd.*|FS|Z[i7I]|MP\\d*|GL|showIncludes)")) {
                    out.add(a);
                }
            }
            out.addAll(List.of("/nologo", "/Brepro"));
            return out;
        }

        for (int k = 0; k < arguments.size(); k++) {
            String a = arguments.get(k);
            if (a.matches("-o|-M[FTQ]")) {
                k++;                                    // Its value goes with it
            } else if (!a.matches("-MM?D|-g(?!no-).*|-flto.*")) {
                out.add(a);
            }
        }

        out.add("-frandom-seed=aji");
        return out;
    }

    /** Sets the environment, with the folder of the compiler first in its search path. */
    private void prepare(Map<String, String> target, String compiler) {
        if (environment != null) {
            target.clear();
            target.putAll(environment);
        }

        Path folder = Path.of(compiler).getParent();

        if (folder != null) {
            String key = target.keySet().stream().filter("PATH"::equalsIgnoreCase).findFirst()
                    .orElse("PATH");
            target.merge(key, folder.toString(), (old, own) -> own
                    + System.getProperty("path.separator") + old);
        }
    }

    /** The environment that a batch file leaves. */
    private static Map<String, String> environment(Path batch, Path work) throws IOException {
        if (!Files.isRegularFile(batch)) {
            throw new IOException("no batch file at " + batch + ", which the line <clang .../> of"
                    + " the project file names as the environment of the compiler");
        }

        Path script = work.resolve("environment.bat");
        Files.write(script, List.of("@echo off", "call \"" + batch + "\" >nul",
                "if errorlevel 1 exit /b 1", "set"), Charset.defaultCharset());
        Output output = run(new ProcessBuilder("cmd", "/d", "/c", script.toString()),
                work.resolve("environment.log"));

        if (output.status() != 0) {
            throw new IOException(batch + " failed: " + firstError(output.text()));
        }

        Map<String, String> out = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);

        for (String line : output.text().lines().toList()) {
            int equals = line.indexOf('=');
            if (equals > 0) {
                out.put(line.substring(0, equals), line.substring(equals + 1));
            }
        }

        return out;
    }

    private record Output(int status, String text) {
    }

    private static Output run(ProcessBuilder command, Path log) throws IOException {
        Process p = command.redirectErrorStream(true).redirectOutput(log.toFile()).start();

        try {
            p.getOutputStream().close();
            if (!p.waitFor(LIMIT, TimeUnit.MINUTES)) {
                p.destroyForcibly();
                throw new IOException(command.command() + " took more than " + LIMIT + " minutes");
            }
        } catch (InterruptedException ex) {
            p.destroyForcibly();
            Thread.currentThread().interrupt();
            throw new IOException("interrupted while a compiler ran", ex);
        }

        return new Output(p.exitValue(), Files.readString(log, StandardCharsets.ISO_8859_1));
    }

    private static String firstError(String output) {
        return output.lines().filter(l -> l.matches("(?i).*\\berror\\b.*")).findFirst()
                .orElse(output.isBlank() ? "it gave no reason" : output.strip());
    }

    /** A digest of the machine code. The names that GCC gives hold no numbers of blocks. */
    private static String digest(Command command, Path file) throws IOException {
        byte[] bytes = Files.readAllBytes(file);
        return Digest.of(command.microsoft()
                ? ObjectFile.contents(bytes).getBytes(StandardCharsets.ISO_8859_1) : bytes);
    }
}
