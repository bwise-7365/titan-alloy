package aji.slop.rules;

import aji.lex.Token;
import aji.shape.SourceFile;
import aji.slop.Finding;
import aji.slop.Fix;
import aji.slop.Rule;
import aji.slop.Rules;
import aji.text.Blocks;
import aji.text.Catches;

import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Rule 7 of PLAN-slop.md: a catch block with no statement, which discards a failure without a
 * trace.
 *
 * <p>Two things are exempt: a block that holds a comment, which is taken to say why the
 * failure may be ignored; and a caught variable named {@code ignored}, {@code ignore},
 * {@code expected} or {@code unused}, which says the same.
 *
 * <p>The fix is advice. No patch is offered, since an empty handler is sometimes correct and
 * only a person can say which. The condition follows the PMD rule EmptyCatchBlock; the idea of
 * reporting it as a mark of generated code comes from aislop.
 */
public final class EmptyCatch implements Rule {

    private static final Info INFO = Rules.info("empty-catch");
    private static final Set<String> SAYS_SO = Set.of("ignored", "ignore", "expected", "unused");

    @Override
    public Info info() {
        return INFO;
    }

    @Override
    public void find(Context context, SourceFile file, Sink sink) {
        List<Token> code = file.code();

        for (Catches.Clause clause : Catches.of(file)) {
            if (clause.bodyClose() != clause.bodyOpen() + 1
                    || SAYS_SO.contains(clause.variable().toLowerCase(Locale.ROOT))
                    || Blocks.commentInside(file, code.get(clause.bodyOpen()),
                    code.get(clause.bodyClose()))) {
                continue;
            }
            int line = code.get(clause.catchToken()).line();
            sink.report(new Finding(INFO.id(), file.path(), line,
                    code.get(clause.bodyClose()).line(),
                            Rule.functionAt(file, line), 1.0, "the catch of "
                            + String.join(", ", clause.types()) + " has no statement, so the"
                            + " failure leaves no trace"),
                    Fix.advice("handle the failure, rethrow it, or say in a comment inside the"
                            + " block why it is safe to ignore", ""));
        }
    }
}
