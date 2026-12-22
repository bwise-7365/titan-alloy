package aji.slop.rules;

import aji.lex.Lexer;
import aji.lex.Token;
import aji.shape.Function;
import aji.shape.SourceFile;
import aji.slop.Finding;
import aji.slop.Fix;
import aji.slop.Rule;
import aji.slop.Rules;
import aji.slop.edits.Edits;
import aji.text.Blocks;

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
        List<Token> code = file.code();
        int[] match = Blocks.partners(code);

        for (Function fn : file.shape().functions()) {
            if (fn.test() || PRINTS.matcher(fn.name().toLowerCase(Locale.ROOT)).find()) {
                continue;
            }
            List<Run> runs = new ArrayList<>();
            for (int open : Blocks.blocksIn(code, match, fn.bodyOpen(), fn.bodyClose())) {
                boolean handler = code.get(open - 1).isPunct(")") && match[open - 1] > 0
                        && code.get(match[open - 1] - 1).isIdent("catch");
                if (!handler && Blocks.innermost(file, fn, open) == fn) {
                    inBlock(file, Blocks.statements(code, match, open, match[open]), java, runs);
                }
            }
            boolean patch = runs.stream().allMatch(Run::plain);     // All of a function, or none
            for (Run r : runs) {
                String writes = "the statement writes";

                if (r.count() > 1) {
                    writes = r.count() + " statements write";
                }

                Finding finding = new Finding(INFO.id(), file.path(), code.get(r.first()).line(),
                        code.get(r.last()).endLine(), fn.name(), 1.0, writes
                        + " to the console, in a file that has no main function");

                if (patch) {
                    sink.report(finding, Fix.patch(List.of(Edits.deleteLines(file,
                                    code.get(r.first()).line(), code.get(r.last()).endLine())),
                            "take the output out, or write it through the logger of the project",
                            List.of("what is printed calls nothing, so only the output goes"),
                            List.of("that nobody reads this output, and that the project"
                                    + " builds")));
                } else {
                    sink.report(finding, Fix.advice("write it through the logger of the project, or"
                            + " take it out", ""));
                }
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
        List<Token> code = file.code();
        int i = 0;

        while (i < s.size()) {
            int j = i;
            boolean plain = true;
            while (j < s.size() && console(code, s.get(j), java)) {
                Token begin = code.get(s.get(j).first());
                boolean stream = begin.isIdent("cout") || begin.isIdent("std");
                plain &= calls(code, s.get(j)) <= (stream ? 0 : 1);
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
    private static boolean console(List<Token> code, Blocks.Span s, boolean java) {
        int k = s.first();
        if (!code.get(s.last()).isPunct(";") || s.last() - k < 3) {
            return false;
        }
        return java ? javaConsole(code, s) : cppConsole(code, k);
    }

    /** {@code System.out} or {@code System.err}, or a bare {@code x.printStackTrace()}. */
    private static boolean javaConsole(List<Token> code, Blocks.Span s) {
        int k = s.first();
        boolean system = code.get(k).isIdent("System") && code.get(k + 1).isPunct(".")
                && (code.get(k + 2).isIdent("out") || code.get(k + 2).isIdent("err"));
        boolean trace = s.last() - k == 5 && code.get(k).isIdent() && code.get(k + 1).isPunct(".")
                && code.get(k + 2).isIdent("printStackTrace") && code.get(k + 3).isPunct("(")
                && code.get(k + 4).isPunct(")");
        return system || trace;
    }

    /** A stream of the console, {@code printf} or {@code puts}, or {@code fprintf} to one. */
    private static boolean cppConsole(List<Token> code, int first) {
        int k;

        if (code.get(first).isIdent("std") && code.get(first + 1).isPunct("::")) {
            k = first + 2;
        } else {
            k = first;
        }

        Token t = code.get(k);
        boolean stream = (t.isIdent("cout") || t.isIdent("cerr") || t.isIdent("clog"))
                && code.get(k + 1).isPunct("<");
        boolean call = (t.isIdent("printf") || t.isIdent("puts")) && code.get(k + 1).isPunct("(");
        boolean file = t.isIdent("fprintf") && code.get(k + 1).isPunct("(")
                && (code.get(k + 2).isIdent("stderr") || code.get(k + 2).isIdent("stdout"));
        return stream || call || file;
    }

    /** The number of calls in a statement. */
    private static int calls(List<Token> code, Blocks.Span s) {
        int n = 0;
        for (int k = s.first(); k < s.last(); k++) {
            n += code.get(k).isIdent() && code.get(k + 1).isPunct("(") ? 1 : 0;
        }
        return n;
    }
}
