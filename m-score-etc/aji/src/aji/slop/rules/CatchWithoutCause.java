package aji.slop.rules;

import aji.lex.Token;
import aji.shape.SourceFile;
import aji.slop.Finding;
import aji.slop.Fix;
import aji.slop.Rule;
import aji.slop.Rules;
import aji.text.Blocks;
import aji.text.Catches;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Rule 8 of PLAN-slop.md: a catch block that reports a failure and loses its cause. Its body
 * is made of print or log calls alone, and either a call writes to the console
 * ({@code printStackTrace}, {@code System.out}, {@code System.err}, {@code std::cout},
 * {@code std::cerr}, {@code printf}), or no logger call names the caught variable.
 *
 * <p>The fix is a patch when every call is a logger call of the form {@code log.LEVEL(...)}
 * with the level trace, debug, warn, error or fatal: the caught variable is added as the last
 * argument, which the common logging libraries take as the failure. For any other form the
 * fix is advice to rethrow, or to report through the project's logger with the failure. The
 * patch changes code, so it is checked on tokens, and in C++ compiled.
 *
 * <p>The idea comes from aislop (silent recovery); the names of the smell from Robusta.
 */
public final class CatchWithoutCause implements Rule {

    private static final Info INFO = Rules.info("catch-without-cause");
    private static final Set<String> TAKE_A_FAILURE = Set.of("trace", "debug", "warn", "error",
            "fatal");

    @Override
    public Info info() {
        return INFO;
    }

    @Override
    public void find(Context context, SourceFile file, Sink sink) {
        List<Token> code = file.code();
        int[] match = Blocks.partners(code);

        for (Catches.Clause clause : Catches.of(file)) {
            List<Blocks.Span> statements = Blocks.statements(code, match, clause.bodyOpen(),
                    clause.bodyClose());
            if (statements.isEmpty()) {
                continue;                               // Rule 7
            }
            boolean console = false;
            boolean named = false;
            boolean onlyReports = true;
            List<Fix.Edit> edits = new ArrayList<>();
            boolean patch = !clause.variable().isEmpty();
            for (Blocks.Span s : statements) {
                Catches.Report r = Catches.report(code, s);
                onlyReports &= r != Catches.Report.NONE;
                console |= r == Catches.Report.CONSOLE;
                if (r != Catches.Report.LOGGER) {
                    continue;
                }
                boolean names = Blocks.names(code, s.first(), s.last(), clause.variable());
                named |= names && !clause.variable().isEmpty();
                boolean closes = code.get(s.last()).isPunct(";")
                        && code.get(s.last() - 1).isPunct(")")
                        && match[s.last() - 1] == s.first() + 3;
                if (!names && closes && TAKE_A_FAILURE.contains(code.get(s.first() + 2).text())) {
                    int at = code.get(s.last() - 1).start();
                    edits.add(new Fix.Edit(at, at, (s.last() - 1 == s.first() + 4 ? "" : ", ")
                            + clause.variable()));
                } else if (!names) {
                    patch = false;
                }
            }
            // A handler that does more than report may handle the failure, and one that logs it by
            // name keeps its cause.
            if (!onlyReports || (!console && named)) {
                continue;
            }
            int line = code.get(clause.catchToken()).line();
            String why = "the catch only logs a message, and no call names the failure it caught";

            if (console) {
                why = "the catch only writes to the console, so the failure is not handled and its"
                        + " cause is not kept where the program's reports go";
            }

            Finding finding = new Finding(INFO.id(), file.path(), line,
                    code.get(clause.bodyClose()).line(), Rule.functionAt(file, line), 1.0, why);
            if (patch && !console && !edits.isEmpty()) {
                sink.report(finding, Fix.patch(edits, "give the caught failure to the logger as"
                                + " the last argument",
                        List.of("each call is of the form log.LEVEL(...) with a level that the"
                                + " common logging libraries give a failure to"),
                        List.of("that the project's logger takes the failure as its last"
                                + " argument", "that the project builds and its tests pass")));
            } else {
                sink.report(finding, Fix.advice("rethrow the failure, or report it through the"
                        + " project's logger with the failure as an argument", ""));
            }
        }
    }
}
