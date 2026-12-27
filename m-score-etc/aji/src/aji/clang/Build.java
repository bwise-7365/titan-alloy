package aji.clang;

import java.io.IOException;
import java.util.Collection;
import java.util.Map;
import java.util.Set;

/** Compiles the sources of a project with other texts in place of some of its files. */
public interface Build {

    /**
     * How one source compiled.
     *
     * @param code  a digest of the machine code, or "" when it did not compile
     * @param error what the compiler said when it did not compile, or ""
     */
    record Compiled(String code, String error) {

        public boolean ok() {
            return error.isEmpty();
        }
    }

    /** The sources that read one of the files: the file itself, or one that includes it. */
    Set<String> sourcesOf(Collection<String> files);

    /**
     * Compiles sources, each from the same path and to the same object file every time.
     *
     * @param texts the texts that stand in place of files of the project, by path
     */
    Map<String, Compiled> compile(Collection<String> sources, Map<String, String> texts)
            throws IOException;

    /**
     * Those of the sources whose machine code is the same with the texts before and after a
     * patch, once the text of its argument that a macro such as {@code assert} stores is made
     * the same.
     */
    Set<String> sameButForStoredText(Collection<String> sources, Map<String, String> before,
                                     Map<String, String> after) throws IOException;
}
