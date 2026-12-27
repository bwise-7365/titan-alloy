package aji.spec;

import java.nio.file.Path;
import java.util.List;

/**
 * How the C++ of a project is read and compiled: the line {@code <clang .../>} of its file.
 *
 * @param clangd          the program clangd, whose parser says what the code means
 * @param compileCommands the {@code compile_commands.json} of a configured build
 * @param environment     a batch file that sets the environment of the compiler, or null
 * @param skips           the files that no build compiles, each with the reason
 */
public record ClangSetting(Path clangd, Path compileCommands, Path environment,
                           List<Skip> skips) {

    /** Files that Clang does not read and whose patches cannot be proved. */
    public record Skip(Glob files, String reason) {
    }

    public ClangSetting {
        skips = List.copyOf(skips);
    }

    /** The reason why a file is skipped, or null when it is not. */
    public String skipped(String path) {
        return skips.stream().filter(s -> s.files().matches(path)).map(Skip::reason).findFirst()
                .orElse(null);
    }
}
