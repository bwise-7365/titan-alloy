package aji.slop.rules;

import aji.lex.Lexer;
import aji.lex.Token;
import aji.shape.Shapes;
import aji.shape.SourceFile;
import aji.slop.Finding;
import aji.slop.Fix;
import aji.slop.Rule;
import aji.slop.Rules;
import aji.style.Feature;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Rule 27 of PLAN-slop.md (C6): a comparison that stands bare as an operand of {@code &&} or
 * {@code ||}, as in {@code a == b && c < d}, in a project whose author writes
 * {@code (a == b) && (c < d)}.
 *
 * <p>The rule is a matter of the author's style and runs only where the baseline shows the
 * habit: at least half of the baseline's {@code &&} and {@code ||} have a parenthesis on both
 * sides (README Section 13). The option {@code always="true"} makes it run without a baseline.
 *
 * <p>An operand runs from the operator to the nearest thing that binds more loosely: another
 * {@code &&} or {@code ||}, an assignment, {@code ?}, {@code :}, a comma, a semicolon, a
 * brace, the parenthesis that encloses the whole, {@code return}, or in Java the arrow of a
 * lambda. It is put in parentheses
 * when it holds exactly one comparison outside any parentheses of its own and is not already
 * in parentheses. An operand in which {@code <} or {@code >} may belong to a template or a
 * generic type, a shift, or a lambda is left alone.
 *
 * <p>The fix is a patch that adds the parentheses. A comparison binds tighter than
 * {@code &&} and {@code ||}, so the meaning is the same; the patch changes code tokens, so it
 * is checked on tokens and not compiled.
 */
public final class BareOperands implements Rule {

    private static final Info INFO = Rules.info("bare-operands");
    private static final Set<String> STOP_WORDS = Set.of("return", "throw", "case", "else", "do",
            "co_return", "co_yield", "assert", "new", "delete");
    private static final Set<String> STOP_MARKS = Set.of("?", ":", ",", ";", "{", "}");

    @Override
    public Info info() {
        return INFO;
    }

    @Override
    public void find(Context context, SourceFile file, Sink sink) {
        if (!Rule.habit(context, INFO.id(), Feature.PARENTHESIZED_OPERANDS)) {
            return;
        }
        boolean java = context.corpus().dialect() == Lexer.Dialect.JAVA;
        List<Token> c = file.code();
        int[] match = matches(c);
        Set<Integer> wrapped = new HashSet<>();
        List<Fix.Edit> edits = new ArrayList<>();
        int line = 0;
        int count = 0;
        int chainEnd = -1;                              // the last token of the open chain
        for (int k = 0; k + 1 < c.size(); k++) {
            if (!logical(c, k, java)) {
                continue;
            }
            int[] left = {leftEnd(c, k - 1, java), k - 1};
            int[] right = {k + 2, rightEnd(c, k + 2, java)};
            if (left[0] > chainEnd && count > 0) {      // a new chain begins: report the last
                report(file, sink, line, count, edits);
                edits = new ArrayList<>();
                count = 0;
            }
            for (int[] operand : new int[][] {left, right}) {
                if (operand[0] <= operand[1] && wrapped.add(operand[0])
                        && bareComparison(c, match, operand[0], operand[1], java)) {
                    edits.add(new Fix.Edit(c.get(operand[0]).start(), c.get(operand[0]).start(),
                            "("));
                    edits.add(new Fix.Edit(c.get(operand[1]).end(), c.get(operand[1]).end(), ")"));
                    line = count == 0 ? c.get(operand[0]).line() : line;
                    count++;
                }
            }
            chainEnd = right[1];
            k++;
        }
        if (count > 0) {
            report(file, sink, line, count, edits);
        }
    }

    private static void report(SourceFile file, Sink sink, int line, int count,
                               List<Fix.Edit> edits) {
        sink.report(new Finding(INFO.id(), file.path(), line, line, Rule.functionAt(file, line),
                        1.0, count + (count == 1 ? " comparison stands" : " comparisons stand")
                        + " bare beside && or ||"),
                Fix.patch(edits, "put " + (count == 1 ? "the comparison" : "each comparison")
                                + " in parentheses, as the author's own code does",
                        List.of("a comparison binds tighter than && and ||, so the meaning is"
                                + " the same"),
                        List.of("that the project builds and its tests pass")));
    }

    /** For each "(" and "[", the index of the mark that closes it, and the reverse. */
    private static int[] matches(List<Token> c) {
        int[] match = new int[c.size()];
        Deque<Integer> open = new ArrayDeque<>();
        for (int k = 0; k < c.size(); k++) {
            match[k] = -1;
            Token t = c.get(k);
            if (t.isPunct("(") || t.isPunct("[")) {
                open.push(k);
            } else if ((t.isPunct(")") || t.isPunct("]")) && !open.isEmpty()) {
                int o = open.pop();
                match[o] = k;
                match[k] = o;
            }
        }
        return match;
    }

    private static boolean pair(List<Token> c, int k, String a, String b) {
        return k >= 0 && k + 1 < c.size() && c.get(k).isPunct(a) && c.get(k + 1).isPunct(b)
                && c.get(k).end() == c.get(k + 1).start();
    }

    /** Whether the tokens at k and k + 1 are {@code &&} or {@code ||} between two operands. */
    private static boolean logical(List<Token> c, int k, boolean java) {
        return pair(c, k, "|", "|")
                || (pair(c, k, "&", "&") && (java || !Shapes.rvalueReference(c, k)));
    }

    /** Whether the "=" at k is an assignment and no part of ==, !=, <= or >=. */
    private static boolean assignment(List<Token> c, int k) {
        if (!c.get(k).isPunct("=")) {
            return false;
        }
        boolean after = pair(c, k, "=", "=");
        boolean before = k > 0 && c.get(k - 1).end() == c.get(k).start()
                && (c.get(k - 1).isPunct("=") || c.get(k - 1).isPunct("!")
                || c.get(k - 1).isPunct("<") || c.get(k - 1).isPunct(">"));
        return !after && !before;
    }

    /** The first token of the operand that ends at {@code from}. */
    private static int leftEnd(List<Token> c, int from, boolean java) {
        int depth = 0;
        int k = from;
        for (; k >= 0; k--) {
            Token t = c.get(k);
            if (t.isPunct(")") || t.isPunct("]")) {
                depth++;
            } else if (t.isPunct("(") || t.isPunct("[")) {
                if (depth == 0) {
                    break;
                }
                depth--;
            } else if (depth == 0 && (STOP_MARKS.contains(t.text()) && t.kind() == Token.Kind.PUNCT
                    || (t.isIdent() && STOP_WORDS.contains(t.text())) || assignment(c, k)
                    || pair(c, k - 1, "&", "&") || pair(c, k - 1, "|", "|")
                    || (java && pair(c, k - 1, "-", ">"))      // the arrow of a lambda
                    || t.kind() == Token.Kind.DIRECTIVE)) {
                break;
            }
        }
        return k + 1;
    }

    /** The last token of the operand that starts at {@code from}. */
    private static int rightEnd(List<Token> c, int from, boolean java) {
        int depth = 0;
        int k = from;
        for (; k < c.size(); k++) {
            Token t = c.get(k);
            if (t.isPunct("(") || t.isPunct("[")) {
                depth++;
            } else if (t.isPunct(")") || t.isPunct("]")) {
                if (depth == 0) {
                    break;
                }
                depth--;
            } else if (depth == 0 && (STOP_MARKS.contains(t.text()) && t.kind() == Token.Kind.PUNCT
                    || assignment(c, k) || pair(c, k, "|", "|") || pair(c, k, "&", "&")
                    || t.kind() == Token.Kind.DIRECTIVE)) {
                break;
            }
        }
        return k - 1;
    }

    /**
     * Whether the tokens from a to b are one comparison that is not in parentheses and in
     * which no mark can be mistaken for one.
     */
    private static boolean bareComparison(List<Token> c, int[] match, int a, int b,
                                          boolean java) {
        if (c.get(a).isPunct("(") && match[a] == b) {
            return false;                               // already in parentheses
        }
        int comparisons = 0;
        boolean angle = false;                          // the comparison is a lone < or >
        boolean doubtful = false;
        for (int k = a; k <= b; k++) {
            Token t = c.get(k);
            if ((t.isPunct("(") || t.isPunct("[")) && match[k] > k && match[k] <= b) {
                k = match[k];                           // what is inside is its own business
                continue;
            }
            if (t.isPunct("(") || t.isPunct(")") || t.isPunct("[") || t.isPunct("]")) {
                return false;                           // an unmatched mark: not an operand
            }
            if (pair(c, k, "=", "=") || pair(c, k, "!", "=") || pair(c, k, "<", "=")
                    || pair(c, k, ">", "=")) {
                comparisons++;
                k++;
            } else if (pair(c, k, "<", "<") || pair(c, k, ">", ">") || pair(c, k, "-", ">")) {
                doubtful |= !pair(c, k, "-", ">") || java;      // a shift, or a Java lambda
                k++;
            } else if (t.isPunct("<") || t.isPunct(">")) {
                comparisons++;
                angle = true;
            } else if (t.isPunct("::") || (t.isIdent() && (t.text().endsWith("_cast")
                    || t.text().equals("template") || t.text().equals("instanceof")
                    || t.text().equals("operator")))) {
                doubtful |= !t.text().equals("instanceof");
                comparisons += t.text().equals("instanceof") ? 1 : 0;
            } else if (t.isPunct("?") || t.isPunct("=")) {
                return false;
            }
        }
        return comparisons == 1 && !(angle && doubtful) && !(angle && generic(c, a, b));
    }

    /** Whether a lone angle bracket stands after a name that begins with a capital. */
    private static boolean generic(List<Token> c, int a, int b) {
        for (int k = a + 1; k <= b; k++) {
            if (c.get(k).isPunct("<") && c.get(k - 1).isIdent()
                    && Character.isUpperCase(c.get(k - 1).text().charAt(0))
                    && c.get(k - 1).end() == c.get(k).start()) {
                return true;                            // "List<", "Map<": a type, not a value
            }
        }
        return false;
    }
}
