package aji.slop.rules;

import aji.lex.Token;
import aji.shape.SourceFile;
import aji.slop.Finding;
import aji.slop.Fix;
import aji.slop.Rule;
import aji.slop.Rules;
import aji.slop.edits.Edits;
import aji.text.Catches;

import java.util.List;

/**
 * Rule 10 of PLAN-slop.md: a catch block that only throws what it caught: {@code throw e;}
 * for the caught variable, or {@code throw;} in C++. The try and the clause do nothing.
 *
 * <p>The fix is a patch that removes the {@code try} and the clause and keeps the body, when
 * the try has no other clause, no {@code finally} and no list of resources, and is laid out
 * so that whole lines can go. Otherwise the fix is advice. The patch changes code, so it is
 * checked on tokens, and in C++ compiled; a name declared in the body becomes visible after it,
 * which the patch leaves to the reader.
 *
 * <p>The condition follows the PMD rule AvoidRethrowingException; the idea of reporting it
 * comes from aislop (redundant try-catch).
 */
public final class CatchOnlyRethrows implements Rule {

    private static final Info INFO = Rules.info("catch-only-rethrows");

    @Override
    public Info info() {
        return INFO;
    }

    @Override
    public void find(Context context, SourceFile file, Sink sink) {
        List<Token> code = file.code();

        for (Catches.Clause clause : Catches.of(file)) {
            int first = clause.bodyOpen() + 1;
            int size = clause.bodyClose() - first;
            boolean bare = size == 2 && code.get(first).isIdent("throw")
                    && code.get(first + 1).isPunct(";");
            boolean same = size == 3 && code.get(first).isIdent("throw")
                    && !clause.variable().isEmpty() && code.get(first
                    + 1).isIdent(clause.variable())
                    && code.get(first + 2).isPunct(";");
            if (!bare && !same) {
                continue;
            }
            int line = code.get(clause.catchToken()).line();
            Finding finding = new Finding(INFO.id(), file.path(), line,
                    code.get(clause.bodyClose()).line(), Rule.functionAt(file, line), 1.0,
                    "the catch only throws what it caught, so the try does nothing");
            boolean alone = clause.clauses() == 1 && !clause.hasFinally() && !clause.resources()
                    && clause.tryToken() >= 0;
            List<Fix.Edit> edits;

            if (alone) {
                edits = Edits.unwrap(file, clause.tryToken(), clause.tryOpen(), clause.tryClose(),
                        clause.bodyClose());
            } else {
                edits = null;
            }

            if (edits != null) {
                sink.report(finding, Fix.patch(edits, "remove the try and the catch, and keep"
                                + " the body",
                        List.of("the try has one catch clause, no finally and no resources"),
                        List.of("that no name declared in the body is declared again after it",
                                "that the project builds and its tests pass")));
            } else {
                String advice = "remove this catch clause; the failure passes it in any case";

                if (alone) {
                    advice = "remove the try and the catch, and keep the body";
                }

                sink.report(finding, Fix.advice(advice, ""));
            }
        }
    }
}
