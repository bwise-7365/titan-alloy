package aji.shape;

import aji.lex.Lexer;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The source text of a project as the findings read it: every scored file and every test,
 * each with its tokens and units. The dependency model holds no text, so the findings are
 * functions of the model and the corpus together.
 *
 * @param dialect the language of the files
 * @param files   the files, production first, in the order of their paths
 */
public record Corpus(Lexer.Dialect dialect, List<SourceFile> files) {

    public Corpus {
        files = List.copyOf(files);
    }

    /** The file with a path, or null. */
    public SourceFile get(String path) {
        for (SourceFile f : files) {
            if (f.path().equals(path)) {
                return f;
            }
        }

        return null;
    }

    /** The files by path, in their order. */
    public Map<String, SourceFile> byPath() {
        Map<String, SourceFile> m = new LinkedHashMap<>();
        files.forEach(f -> m.put(f.path(), f));
        return m;
    }

    /** The files the findings read: neither generated nor vendored; the tests are among them. */
    public List<SourceFile> inScope() {
        return files.stream().filter(SourceFile::inScope).toList();
    }

    /** A copy with one file replaced by another of the same path. */
    public Corpus with(SourceFile changed) {
        List<SourceFile> out = new ArrayList<>();
        for (SourceFile f : files) {
            out.add(f.path().equals(changed.path()) ? changed : f);
        }
        return new Corpus(dialect, out);
    }
}
