package aji.slop.edits;

import aji.lex.Token;
import aji.names.JavaNames;
import aji.names.JavaNames.Facts;
import aji.names.JavaNames.Import;
import aji.shape.SourceFile;
import aji.slop.Fix;

import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/** The edits that put import statements into a Java file or take one out. */
public final class ImportEdits {

    private ImportEdits() {
    }

    /**
     * The edit that puts import lines into a file: behind its last import of the same kind,
     * else behind its last import, else behind the package statement with a blank line
     * between, else at the top. Null when the statement they would follow shares its line
     * with other code.
     *
     * @param lines the import statements, without line ends
     */
    public static Fix.Edit addImports(SourceFile file, List<String> lines, boolean isStatic) {
        Facts facts = JavaNames.of(file);
        String eol = Edits.eol(file);
        StringBuilder text = new StringBuilder();
        lines.forEach(l -> text.append(l).append(eol));
        Import after = null;

        for (Import i : facts.imports()) {
            if (i.isStatic() == isStatic || after == null || after.isStatic() != isStatic) {
                after = i;
            }
        }

        if (after == null && facts.packageEnd() < 0) {
            return new Fix.Edit(0, 0, text.toString());
        }

        int last = after == null ? facts.packageEnd() : after.last();
        int first = after == null ? 0 : after.first();

        if (!Edits.wholeLines(file, first, last)) {
            return null;
        }

        int line = file.code().get(last).line();

        if (line >= file.lineStarts().length) {
            return new Fix.Edit(file.text().length(), file.text().length(), eol + text);
        }

        int at = file.lineStarts()[line];
        return new Fix.Edit(at, at, after == null ? eol + text : text.toString());
    }

    /**
     * The edit that takes a single import of a type out of a file, when the edits of a patch
     * leave the type's last name in no code and no comment, so that the import would be
     * reported as one that nothing names. Null when the name still stands somewhere, when the
     * file has no such import, or when the import shares its line with other code.
     *
     * @param gone the code tokens that the patch deletes
     */
    public static Fix.Edit dropImport(SourceFile file, String fqn, Set<Integer> gone) {
        Facts facts = JavaNames.of(file);
        Import found = null;

        for (Import i : facts.imports()) {
            if (!i.isStatic() && !i.star() && i.name().equals(fqn)) {
                found = i;
            }
        }

        if (found == null || !Edits.wholeLines(file, found.first(), found.last())) {
            return null;
        }

        String simple = found.simple();
        List<Token> code = file.code();

        for (int k = facts.bodyStart(); k < code.size(); k++) {
            if (code.get(k).isIdent(simple) && !gone.contains(k)) {
                return null;
            }
        }

        Pattern word = Pattern.compile("(?<![A-Za-z0-9_$])" + Pattern.quote(simple)
                + "(?![A-Za-z0-9_$])");

        for (Token t : file.tokens()) {
            if (t.isComment() && word.matcher(t.text()).find()) {
                return null;
            }
        }

        return Edits.deleteLines(file, code.get(found.first()).line(),
                code.get(found.last()).line());
    }
}
