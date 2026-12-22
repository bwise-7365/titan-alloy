package aji.slop.rules;

import aji.lex.Token;
import aji.shape.Function;
import aji.shape.SourceFile;
import aji.slop.Finding;
import aji.slop.Fix;
import aji.slop.Rule;
import aji.slop.Rules;
import aji.text.Blocks;

import java.util.ArrayList;
import java.util.List;

/**
 * Rule 17 of PLAN-slop.md: {@link #RUN} (5) or more statements in a row that are equal once
 * their strings and numbers are replaced, and that differ in at least one of them. Each
 * statement must end with a semicolon and have at least {@link #TOKENS} (5) tokens, so that a
 * run of {@code break;} or of closing braces is no repetition. The branches of a
 * {@code switch} are not read, since a switch is a table already. The statements of every block
 * of a function are read, not those of its top level alone.
 *
 * <p>Tests are not read. A run of assertions, or of the statements that set up the data of
 * a test, is written out on purpose, so that a failure names its line.
 *
 * <p>The fix is advice with a sketch: the table of the literals, one row for each statement,
 * and the one statement that a loop over the table repeats.
 *
 * <p>The rule is aji's own. The plan named Orlanski et al. (2026) as its source; that paper
 * holds no such pattern.
 */
public final class LiteralOnlyRepetition implements Rule {

    static final int RUN = 5;
    static final int TOKENS = 5;

    private static final Info INFO = Rules.info("literal-only-repetition");

    @Override
    public Info info() {
        return INFO;
    }

    @Override
    public void find(Context context, SourceFile file, Sink sink) {
        if (file.test()) {
            return;
        }

        int run = (int) Rule.option(context, INFO.id(), "statements", RUN);
        List<Token> code = file.code();
        int[] match = Blocks.partners(code);

        for (Function fn : file.shape().functions()) {
            if (fn.test()) {
                continue;
            }
            for (int open : Blocks.blocksIn(code, match, fn.bodyOpen(), fn.bodyClose())) {
                inBlock(file, fn, Blocks.statements(code, match, open, match[open]), run, sink);
            }
        }
    }

    private static void inBlock(SourceFile file, Function fn, List<Blocks.Span> s, int run,
                                Sink sink) {
        List<Token> code = file.code();
        int i = 0;

        while (i < s.size()) {
            String shape = shape(code, s.get(i));
            int j = i + 1;
            while (shape != null && j < s.size() && shape.equals(shape(code, s.get(j)))) {
                j++;
            }
            if (shape != null && j - i >= run && differ(code, s.subList(i, j))) {
                Blocks.Span a = s.get(i);
                Blocks.Span z = s.get(j - 1);
                sink.report(new Finding(INFO.id(), file.path(), code.get(a.first()).line(),
                                code.get(z.last()).endLine(), fn.name(), 1.0, (j - i)
                                + " statements in a row differ only in their literals"),
                        Fix.advice("put the literals in a table and run one loop over it",
                                sketch(code, s.subList(i, j), shape)));
            }
            i = Math.max(j, i + 1);
        }
    }

    /** A statement with its literals replaced, or null for one that is no candidate. */
    private static String shape(List<Token> code, Blocks.Span s) {
        if (s.last() - s.first() + 1 < TOKENS || !code.get(s.last()).isPunct(";")
                || code.get(s.first()).isIdent("case") || code.get(s.first()).isIdent("default")) {
            return null;                                // Too short, or a table already
        }

        boolean literal = false;
        StringBuilder b = new StringBuilder();

        for (int k = s.first(); k <= s.last(); k++) {
            Token t = code.get(k);
            if (t.isPunct("{")) {
                return null;                            // A block, not a plain statement
            }
            literal |= t.kind() == Token.Kind.STRING || t.kind() == Token.Kind.NUMBER;
            b.append(Blocks.plain(t)).append(' ');
        }

        return literal ? b.toString().trim() : null;
    }

    /** Whether some literal is not the same in all the statements. */
    private static boolean differ(List<Token> code, List<Blocks.Span> run) {
        Blocks.Span a = run.get(0);

        for (Blocks.Span s : run) {
            for (int k = 0; k <= a.last() - a.first(); k++) {
                if (!code.get(a.first() + k).text().equals(code.get(s.first() + k).text())) {
                    return true;
                }
            }
        }

        return false;
    }

    private static String sketch(List<Token> code, List<Blocks.Span> run, String shape) {
        StringBuilder b = new StringBuilder("the table, one row for each statement:\n");
        int shown = 0;

        for (Blocks.Span s : run) {
            if (shown++ == 6) {
                b.append("  and ").append(run.size() - 6).append(" more\n");
                break;
            }
            List<String> row = new ArrayList<>();
            for (int k = s.first(); k <= s.last(); k++) {
                Token t = code.get(k);
                if (t.kind() == Token.Kind.STRING || t.kind() == Token.Kind.NUMBER) {
                    row.add(t.text());
                }
            }
            b.append("  ").append(String.join(", ", row)).append('\n');
        }

        b.append("the statement of the loop, with S for a string and 0 for a number of the"
                + " row:\n  ").append(shape).append('\n');
        return b.toString();
    }
}
