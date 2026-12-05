package aji.slop.rules;

import aji.lex.Lexer;
import aji.lex.Token;
import aji.shape.Function;
import aji.shape.SourceFile;
import aji.slop.Blocks;
import aji.slop.Edits;
import aji.slop.Finding;
import aji.slop.Fix;
import aji.slop.Rule;
import aji.slop.Rules;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Rule 24 of PLAN-slop.md: a statement that writes to the console in a file that has no
 * {@code main}: {@code System.out}, {@code System.err}, {@code printStackTrace()},
 * {@code std::cout}, {@code std::cerr}, {@code printf}, {@code puts}, and {@code fprintf} to
 * {@code stdout} or {@code stderr}. Statements that follow one another are one finding.
 *
 * <p>Exempt are tests, the files that the project file names with {@code <entry>}, the body
 * of a catch (rule 8 reads those), and a function whose name says that printing is its work
 * ({@code print}, {@code dump}, {@code show}, {@code trace}, {@code debug}, {@code log},
 * {@code usage}, {@code report}). A project whose own code prints as its way of reporting
 * switches the rule off as the style of the house.
 *
 * <p>The fix is a patch that deletes the statements when they have their lines to
 * themselves, what they print calls nothing, and other statements stay in their block. It is
 * offered for all the output of a function or for none, so that no report is left in part.
 * Otherwise the fix is advice. The patch changes what the program does, on purpose, and is
 * checked on tokens.
 *
 * <p>The idea comes from aislop (console leftovers).
 */
public final class ConsoleOutput implements Rule {

    private static final Info INFO = Rules.info("console-output");
    private static final Pattern PRINTS = Pattern.compile(
            "print|dump|show|trace|debug|log|usage|report|help|display|warn|error");

    @Override
    public Info info() {
        return INFO;
    }

    @Override
    public void find(Context context, SourceFile file, Sink sink) {
        if (file.test() || file.entry()
                || file.shape().functions().stream().anyMatch(f -> f.name().equals("main"))) {
            return;
        }
        boolean java = context.corpus().dialect() == Lexer.Dialect.JAVA;
        List<Token> c = file.code();
        int[] match = Blocks.partners(c);
        for (Function fn : file.shape().functions()) {
            if (fn.test() || PRINTS.matcher(fn.name().toLowerCase(Locale.ROOT)).find()) {
                continue;
            }
            List<Run> runs = new ArrayList<>();
            for (int open : Blocks.blocksIn(c, match, fn.bodyOpen(), fn.bodyClose())) {
                boolean handler = c.get(open - 1).isPunct(")") && match[open - 1] > 0
                        && c.get(match[open - 1] - 1).isIdent("catch");
                if (!handler && Blocks.innermost(file, fn, open) == fn) {
                    inBlock(file, Blocks.statements(c, match, open, match[open]), java, runs);
                }
            }
            boolean patch = runs.stream().allMatch(Run::plain);     // all of a function, or none
            for (Run r : runs) {
                Finding finding = new Finding(INFO.id(), file.path(), c.get(r.first()).line(),
                        c.get(r.last()).endLine(), fn.name(), 1.0, (r.count() == 1
                        ? "the statement writes" : r.count() + " statements write")
                        + " to the console, in a file that has no main function");
                sink.report(finding, !patch ? Fix.advice("write it through the logger of the"
                                + " project, or take it out", "")
                        : Fix.patch(List.of(Edits.deleteLines(file, c.get(r.first()).line(),
                                c.get(r.last()).endLine())), "take the output out, or write it"
                                + " through the logger of the project",
                        List.of("what is printed calls nothing, so only the output goes"),
                        List.of("that nobody reads this output, and that the project builds")));
            }
        }
    }

    /**
     * Statements in a row that write to the console.
     *
     * @param plain whether they can be deleted: they have their lines to themselves, what
     *              they print calls nothing, and other statements stay in their block
     */
    private record Run(int first, int last, int count, boolean plain) {
    }

    private static void inBlock(SourceFile file, List<Blocks.Span> s, boolean java,
                                List<Run> out) {
        List<Token> c = file.code();
        int i = 0;
        while (i < s.size()) {
            int j = i;
            boolean plain = true;
            while (j < s.size() && console(c, s.get(j), java)) {
                plain &= calls(c, s.get(j)) <= (c.get(s.get(j).first()).isIdent("cout")
                        || c.get(s.get(j).first()).isIdent("std") ? 0 : 1);
                j++;
            }
            if (j == i) {
                i++;
                continue;
            }
            int first = s.get(i).first();
            int last = s.get(j - 1).last();
            out.add(new Run(first, last, j - i, plain && j - i < s.size()
                    && Edits.wholeLines(file, first, last)));
            i = j;
        }
    }

    /** Whether a statement writes to the console. */
    private static boolean console(List<Token> c, Blocks.Span s, boolean java) {
        int k = s.first();
        if (!c.get(s.last()).isPunct(";") || s.last() - k < 3) {
            return false;
        }
        if (java) {
            boolean system = c.get(k).isIdent("System") && c.get(k + 1).isPunct(".")
                    && (c.get(k + 2).isIdent("out") || c.get(k + 2).isIdent("err"));
            boolean trace = s.last() - k == 5 && c.get(k).isIdent() && c.get(k + 1).isPunct(".")
                    && c.get(k + 2).isIdent("printStackTrace") && c.get(k + 3).isPunct("(")
                    && c.get(k + 4).isPunct(")");
            return system || trace;
        }
        if (c.get(k).isIdent("std") && c.get(k + 1).isPunct("::")) {
            k += 2;
        }
        Token t = c.get(k);
        boolean stream = (t.isIdent("cout") || t.isIdent("cerr") || t.isIdent("clog"))
                && c.get(k + 1).isPunct("<");
        boolean call = (t.isIdent("printf") || t.isIdent("puts")) && c.get(k + 1).isPunct("(");
        boolean file = t.isIdent("fprintf") && c.get(k + 1).isPunct("(")
                && (c.get(k + 2).isIdent("stderr") || c.get(k + 2).isIdent("stdout"));
        return stream || call || file;
    }

    /** The number of calls in a statement. */
    private static int calls(List<Token> c, Blocks.Span s) {
        int n = 0;
        for (int k = s.first(); k < s.last(); k++) {
            n += c.get(k).isIdent() && c.get(k + 1).isPunct("(") ? 1 : 0;
        }
        return n;
    }
}
