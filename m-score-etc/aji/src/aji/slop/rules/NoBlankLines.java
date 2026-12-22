package aji.slop.rules;

import aji.lex.Token;
import aji.shape.CommentBlock;
import aji.shape.Function;
import aji.shape.SourceFile;
import aji.slop.Finding;
import aji.slop.Fix;
import aji.slop.Rule;
import aji.slop.Rules;
import aji.style.Feature;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/**
 * Rule 26 of PLAN-slop.md (C5): a function of {@link #FROM} or more code lines with no blank
 * line inside, in a project whose author separates the phases of a function by blank lines.
 *
 * <p>The rule is a matter of the author's style and runs only where the baseline shows the
 * habit: at least half of the baseline's functions of that length have a blank line inside
 * (README Section 14). The option {@code always="true"} makes it run without a baseline.
 *
 * <p>The fix is a patch that puts a blank line where a phase begins, among the statements at
 * the top level of the body:
 * <ul>
 * <li>before a comment that stands on its own line above a statement;</li>
 * <li>after a statement that is a block, such as a loop, and before the statement that
 *     follows it;</li>
 * <li>before a control statement that follows a plain statement.</li>
 * </ul>
 * The patch adds line ends alone, so the code tokens stay as they were. Where the body has no
 * such place, the fix is advice.
 */
public final class NoBlankLines implements Rule {

    /** The fewest code lines of a function that the rule reads. */
    static final int FROM = 8;

    private static final Info INFO = Rules.info("no-blank-lines");
    private static final Set<String> CONTROL = Set.of("if", "for", "while", "do", "switch", "try");

    @Override
    public Info info() {
        return INFO;
    }

    @Override
    public void find(Context context, SourceFile file, Sink sink) {
        if (!Rule.habit(context, INFO.id(), Feature.FUNCTIONS_WITH_BLANK)) {
            return;
        }

        String eol = file.text().contains("\r\n") ? "\r\n" : "\n";

        for (Function fn : file.shape().functions()) {
            int open = file.code().get(fn.bodyOpen()).line();
            if (fn.codeLines() < FROM || blankInside(file, open, fn.toLine())) {
                continue;
            }
            Set<Integer> at = boundaries(file, fn);
            Finding finding = new Finding(INFO.id(), file.path(), fn.fromLine(), fn.fromLine(),
                    fn.name(), 1.0, "its " + fn.codeLines() + " code lines have no blank line"
                    + " between them");
            if (at.isEmpty()) {
                sink.report(finding, Fix.advice("put a blank line between the phases of the"
                        + " function, as the author's own code does", ""));
                continue;
            }
            List<Fix.Edit> edits = new ArrayList<>();
            for (int line : at) {
                int start = file.lineStarts()[line - 1];
                edits.add(new Fix.Edit(start, start, eol));
            }
            sink.report(finding, Fix.patch(edits, "put a blank line where a phase begins: "
                            + at.size() + (at.size() == 1 ? " place" : " places"),
                    List.of("the patch adds line ends alone"), List.of()));
        }
    }

    private static boolean blankInside(SourceFile file, int openLine, int closeLine) {
        for (int n = openLine + 1; n < closeLine; n++) {
            if (file.line(n).isBlank()) {
                return true;
            }
        }

        return false;
    }

    /** The lines before which a blank line marks the start of a phase. */
    private static Set<Integer> boundaries(SourceFile file, Function fn) {
        List<Token> code = file.code();
        List<Function.Statement> statements = fn.statements();
        Set<Integer> at = new TreeSet<>();

        for (int k = 1; k < statements.size(); k++) {
            Function.Statement before = statements.get(k - 1);
            Function.Statement here = statements.get(k);
            boolean startsLine = code.get(here.first() - 1).endLine() < here.fromLine();
            if (!startsLine || here.fromLine() <= before.toLine()) {
                continue;
            }
            int comment = 0;
            for (CommentBlock b : file.shape().comments()) {
                if (!b.trailing() && b.fromLine() > before.toLine() && b.toLine() < here.fromLine()
                        && (comment == 0 || b.fromLine() < comment)) {
                    comment = b.fromLine();
                }
            }
            boolean block = before.toLine() > before.fromLine()
                    && code.get(before.last()).isPunct("}");
            if (comment > 0) {
                at.add(comment);
            } else if (block || (control(code, here) && !control(code, before))) {
                at.add(here.fromLine());
            }
        }

        return at;
    }

    private static boolean control(List<Token> code, Function.Statement s) {
        Token first = code.get(s.first());
        return first.isIdent() && CONTROL.contains(first.text());
    }
}
