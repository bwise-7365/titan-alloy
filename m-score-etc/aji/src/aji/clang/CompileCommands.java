package aji.clang;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The commands that compile the sources of a project, read from the
 * {@code compile_commands.json} of its build.
 *
 * @param file     the file that was read
 * @param bySource the command of each source under the project root, by its relative path
 */
record CompileCommands(Path file, Map<String, Command> bySource) {

    /**
     * One command.
     *
     * @param directory the folder in which the compiler runs
     * @param arguments the compiler and its arguments, without the source file
     */
    record Command(Path directory, List<String> arguments) {

        Command {
            arguments = List.copyOf(arguments);
        }

        String compiler() {
            return arguments.get(0);
        }

        /** Whether the compiler takes the options of the Microsoft compiler. */
        boolean microsoft() {
            String name = Path.of(compiler()).getFileName().toString().toLowerCase();
            return name.matches("(cl|clang-cl)(\\.exe)?");
        }
    }

    static CompileCommands read(Path file, Path root) throws IOException {
        if (!Files.isRegularFile(file)) {
            throw new IOException("no compile commands at " + file + ": configure the build with"
                    + " CMAKE_EXPORT_COMPILE_COMMANDS and name its compile_commands.json in the"
                    + " line <clang .../> of the project file");
        }

        Map<String, Command> commands = new LinkedHashMap<>();

        try {
            for (Object entry : Json.array(Json.parse(Files.readString(file,
                    StandardCharsets.UTF_8)))) {
                add(Json.object(entry), root, commands);
            }
        } catch (IllegalArgumentException ex) {
            throw new IOException(file + ": " + ex.getMessage(), ex);
        }

        if (commands.isEmpty()) {
            throw new IOException(file + " compiles no source under " + root);
        }

        return new CompileCommands(file, commands);
    }

    /** Adds an entry when its source is under the root. Of two for one source the first counts. */
    private static void add(Map<String, Object> entry, Path root, Map<String, Command> commands) {
        Path directory = Path.of(Json.string(entry.get("directory")));
        Path source = directory.resolve(Json.string(entry.get("file"))).normalize();

        if (!source.startsWith(root)) {
            return;
        }

        List<String> arguments = new ArrayList<>();

        if (entry.get("arguments") != null) {
            Json.array(entry.get("arguments")).forEach(a -> arguments.add(Json.string(a)));
        } else {
            arguments.addAll(CommandLine.split(Json.string(entry.get("command"))));
        }

        int before = arguments.size();
        arguments.removeIf(a -> names(a, directory, source));

        if (before != arguments.size() + 1 || arguments.isEmpty()) {
            throw new IllegalArgumentException("the command for " + source
                    + " does not name that file once");
        }

        commands.putIfAbsent(root.relativize(source).toString().replace('\\', '/'),
                new Command(directory, arguments));
    }

    /** Whether an argument is the path of the source. */
    private static boolean names(String argument, Path directory, Path source) {
        try {
            return directory.resolve(argument).normalize().equals(source);
        } catch (InvalidPathException ex) {
            return false;                               // An option such as /D"A=B*"
        }
    }
}
