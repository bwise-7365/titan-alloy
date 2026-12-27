package aji.slop.rules;

import aji.lex.Lexer;
import aji.lex.Token;
import aji.shape.Conditions;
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
 * sides (README Section 14). The option {@code always="true"} makes it run without a baseline.
 *
 * <p>In C++ the operands come from Clang (README Section 25), since tokens cannot show whether
 * {@code <} compares two values or begins the arguments of a template.
 *
 * <p>In Java the rule reads the tokens. An operand runs from the operator to the nearest thing
 * that binds more loosely: another {@code &&} or {@code ||}, an assignment, {@code ?},
 * {@code :}, a comma, a semicolon, a brace, the parenthesis that encloses the whole,
 * {@code return}, or the arrow of a lambda. It is put in parentheses when it holds exactly one
 * comparison outside any parentheses of its own and is not already in parentheses. An operand
 * in which {@code <} or {@code >} may belong to a generic type, a shift, or a lambda is left
 * alone.
 *
 * <p>The fix is a patch that adds the parentheses. A comparison binds tighter than
 * {@code &&} and {@code ||}, so the meaning is the same.
 */
public final class BareOperands implements Rule {

    private static final Info INFO = Rules.info("bare-operands");
    private static final Set<String> STOP_WORDS = Set.of("return", "throw", "case", "else", "do",
            "assert", "new");
    private static final Set<String> BRACKETS = Set.of("(", ")", "[", "]");
    private static final Set<String> STOP_MARKS = Set.of("?", ":", ",", ";", "{", "}");

    @Override
    public Info info() {
        return INFO;
    }

    @Override
    public boolean readsConditions(Context context) {
        return context.corpus().dialect() == Lexer.Dialect.CPP && runs(context);
    }

    private static boolean runs(Context context) {
        return Rule.habit(context, INFO.id(), Feature.PARENTHESIZED_OPERANDS);
    }

    @Override
    public void find(Context context, SourceFile file, Sink sink) {
        if (!runs(context)) {
            return;
        }

        if (context.corpus().dialect() == Lexer.Dialect.CPP) {
            inCpp(context.conditions(), file, sink);
        } else {
            inJava(file, sink);
        }
    }

    // ---- C++, from the syntax tree ----------------------------------------------------------

    private static void inCpp(Conditions conditions, SourceFile file, Sink sink) {
        for (Conditions.Chain chain : conditions.of(file.path())) {
            List<Conditions.Operand> bare = chain.bare();
            if (!bare.isEmpty()) {
                List<Fix.Edit> edits = new ArrayList<>();
                bare.forEach(o -> wrap(o.start(), o.end(), edits));
                report(file, sink, file.lineOf(bare.get(0).start()), bare.size(), edits);
            }
        }
    }

    /** Adds the two edits that put the characters from start to end in parentheses. */
    private static void wrap(int start, int end, List<Fix.Edit> edits) {
        edits.add(new Fix.Edit(start, start, "("));
        edits.add(new Fix.Edit(end, end, ")"));
    }

    // ---- Java, from the tokens --------------------------------------------------------------

    private static void inJava(SourceFile file, Sink sink) {
        List<Token> code = file.code();
        int[] match = matches(code);
        Set<Integer> wrapped = new HashSet<>();
        List<Fix.Edit> edits = new ArrayList<>();
        int line = 0;
        int count = 0;
        int chainEnd = -1;                              // The last token of the open chain

        for (int k = 0; k + 1 < code.size(); k++) {
            if (!logical(code, k)) {
                continue;
            }
            int[] left = {leftEnd(code, k - 1), k - 1};
            int[] right = {k + 2, rightEnd(code, k + 2)};
            // A chain of conditions is one finding, however many operands it has.
            if (left[0] > chainEnd && count > 0) {      // A new chain begins: report the last
                report(file, sink, line, count, edits);
                edits = new ArrayList<>();
                count = 0;
            }
            for (int[] operand : new int[][] {left, right}) {
                if (operand[0] <= operand[1] && wrapped.add(operand[0])
                        && bareComparison(code, match, operand[0], operand[1])) {
                    wrap(code.get(operand[0]).start(), code.get(operand[1]).end(), edits);
                    line = count == 0 ? code.get(operand[0]).line() : line;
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
    private static int[] matches(List<Token> code) {
        int[] match = new int[code.size()];
        Deque<Integer> open = new ArrayDeque<>();

        for (int k = 0; k < code.size(); k++) {
            match[k] = -1;
            Token t = code.get(k);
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

    private static boolean pair(List<Token> code, int k, String a, String b) {
        return k >= 0 && k + 1 < code.size() && code.get(k).isPunct(a) && code.get(k + 1).isPunct(b)
                && code.get(k).end() == code.get(k + 1).start();
    }

    /** Whether the tokens at k and k + 1 are {@code &&} or {@code ||} between two operands. */
    private static boolean logical(List<Token> code, int k) {
        return pair(code, k, "|", "|") || pair(code, k, "&", "&");
    }

    /** Whether the "=" at k is an assignment and no part of ==, !=, <= or >=. */
    private static boolean assignment(List<Token> code, int k) {
        if (!code.get(k).isPunct("=")) {
            return false;
        }

        boolean after = pair(code, k, "=", "=");
        boolean before = k > 0 && code.get(k - 1).end() == code.get(k).start()
                && (code.get(k - 1).isPunct("=") || code.get(k - 1).isPunct("!")
                || code.get(k - 1).isPunct("<") || code.get(k - 1).isPunct(">"));
        return !after && !before;
    }

    /** The first token of the operand that ends at {@code from}. */
    private static int leftEnd(List<Token> code, int from) {
        int depth = 0;
        int k = from;

        for (; k >= 0; k--) {
            Token t = code.get(k);
            if (t.isPunct(")") || t.isPunct("]")) {
                depth++;
            } else if (t.isPunct("(") || t.isPunct("[")) {
                if (depth == 0) {
                    break;
                }
                depth--;
            } else if (depth == 0 && (STOP_MARKS.contains(t.text()) && t.kind() == Token.Kind.PUNCT
                    || (t.isIdent() && STOP_WORDS.contains(t.text())) || assignment(code, k)
                    || pair(code, k - 1, "&", "&") || pair(code, k - 1, "|", "|")
                    || pair(code, k - 1, "-", ">")      // The arrow of a lambda
                    || t.kind() == Token.Kind.DIRECTIVE)) {
                break;
            }
        }

        return k + 1;
    }

    /** The last token of the operand that starts at {@code from}. */
    private static int rightEnd(List<Token> code, int from) {
        int depth = 0;
        int k = from;

        for (; k < code.size(); k++) {
            Token t = code.get(k);
            if (t.isPunct("(") || t.isPunct("[")) {
                depth++;
            } else if (t.isPunct(")") || t.isPunct("]")) {
                if (depth == 0) {
                    break;
                }
                depth--;
            } else if (depth == 0 && (STOP_MARKS.contains(t.text()) && t.kind() == Token.Kind.PUNCT
                    || assignment(code, k) || pair(code, k, "|", "|") || pair(code, k, "&", "&")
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
    private static boolean bareComparison(List<Token> code, int[] match, int a, int b) {
        if (code.get(a).isPunct("(") && match[a] == b) {
            return false;                               // Already in parentheses
        }

        Marks m = marks(code, match, a, b);
        return m != null && m.comparisons() == 1 && !(m.angle() && m.doubtful())
                && !(m.angle() && generic(code, a, b));
    }

    /**
     * What an operand holds outside its own parentheses: how many comparisons, whether one is
     * a lone {@code <} or {@code >}, and whether such a mark may be no comparison at all.
     */
    private record Marks(int comparisons, boolean angle, boolean doubtful) {
    }

    /** The marks of the tokens a..b, or null when they are no operand. */
    private static Marks marks(List<Token> code, int[] match, int a, int b) {
        int comparisons = 0;
        boolean angle = false;
        boolean doubtful = false;

        for (int k = a; k <= b; k++) {
            Token t = code.get(k);
            if ((t.isPunct("(") || t.isPunct("[")) && match[k] > k && match[k] <= b) {
                k = match[k];                           // What is inside is its own business
                continue;
            }
            if (BRACKETS.contains(t.text()) && t.kind() == Token.Kind.PUNCT) {
                return null;                            // An unmatched mark: not an operand
            }
            if (comparison(code, k)) {
                comparisons++;
                k++;
            } else if (pair(code, k, "<", "<") || pair(code, k, ">", ">")
                    || pair(code, k, "-", ">")) {
                doubtful = true;                        // A shift or a lambda
                k++;
            } else if (t.isPunct("<") || t.isPunct(">")) {
                comparisons++;
                angle = true;
            } else if (t.isIdent("instanceof")) {
                comparisons++;
            } else if (t.isPunct("::")) {
                doubtful = true;                        // A reference to a method
            } else if (t.isPunct("?") || t.isPunct("=")) {
                return null;
            }
        }

        return new Marks(comparisons, angle, doubtful);
    }

    /** Whether ==, !=, <= or >= stands at k. */
    private static boolean comparison(List<Token> code, int k) {
        return pair(code, k, "=", "=") || pair(code, k, "!", "=") || pair(code, k, "<", "=")
                || pair(code, k, ">", "=");
    }

    /** Whether a lone angle bracket stands after a name that begins with a capital. */
    private static boolean generic(List<Token> code, int a, int b) {
        for (int k = a + 1; k <= b; k++) {
            if (code.get(k).isPunct("<") && code.get(k - 1).isIdent()
                    && Character.isUpperCase(code.get(k - 1).text().charAt(0))
                    && code.get(k - 1).end() == code.get(k).start()) {
                return true;                            // "List<", "Map<": a type, not a value
            }
        }

        return false;
    }
}
