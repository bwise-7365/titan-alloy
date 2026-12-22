package aji.slop.rules;

import aji.lex.Token;
import aji.shape.CommentBlock;
import aji.shape.Function;
import aji.shape.SourceFile;
import aji.slop.Finding;
import aji.slop.Fix;
import aji.slop.Rule;
import aji.slop.Rules;
import aji.slop.edits.Edits;
import aji.text.Blocks;
import aji.text.Words;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Rule 19 of PLAN-slop.md: a function nested {@link #NESTING} (4) or more deep whose body
 * ends with one {@code if (c) { ... }} that has no {@code else} and nothing after it but, at
 * most, the return of a constant. The condition wraps the rest of the function and pushes it
 * one level in. The block must hold more than one statement, or a statement with a block of
 * its own. The same form inside the wrapped block counts again.
 *
 * <p>The fix is a patch: each condition is turned round into an early exit, with the
 * constant where the function returns one, and the block moves out to the level of the
 * function. A condition is turned round as a person would write it ({@link #negated}):
 * {@code a != b} becomes {@code a == b}, {@code a && b} becomes {@code !a || !b}, and
 * {@code !(c)} is written only where no shorter form says the same. All levels are done in
 * one patch. The patch is offered where each
 * {@code if} begins its line, each brace ends or has its line, and no comment stands on those
 * lines; elsewhere the fix is advice. A function that returns a value and does not end with
 * the return of a constant is left alone, as is a condition that declares or assigns.
 *
 * <p>The patch changes code tokens and is checked on tokens. A name declared in the block
 * now lives to the end of the function, which C++ refuses where the function already has the
 * name; so the project must be built after it.
 *
 * <p>Orlanski et al. (2026) name "heavy nesting" among what their prompts tell an agent to
 * avoid (Appendix C.4); the paper sets no depth, so the four levels are aji's. Their tool,
 * scb-check, has the rule {@code nested-guard-invert}, which asks for the same change: turn
 * the outer condition into an early exit and flatten the nesting. The change is Fowler's
 * Replace Nested Conditional with Guard Clauses.
 */
public final class WrappingCondition implements Rule {

    static final int NESTING = 4;

    private static final Info INFO = Rules.info("wrapping-condition");

    @Override
    public Info info() {
        return INFO;
    }

    /** One wrapping condition: its {@code if}, its parentheses and its braces, as tokens. */
    private record Level(int head, int open, int close, int braceOpen, int braceClose) {
    }

    @Override
    public void find(Context context, SourceFile file, Sink sink) {
        double least = Rule.option(context, INFO.id(), "nesting", NESTING);
        List<Token> code = file.code();
        int[] match = Blocks.partners(code);

        for (Function fn : file.shape().functions()) {
            List<Function.Statement> s = fn.statements();
            if (fn.nesting() < least || s.isEmpty()) {
                continue;
            }
            Wrapped wrapped = wrapped(code, fn);
            List<Level> levels;

            if (wrapped == null) {
                levels = List.of();
            } else {
                levels = levels(code, match, wrapped.statement());
            }

            if (!levels.isEmpty()) {
                report(file, fn, levels, wrapped.result(), sink);
            }
        }
    }

    /**
     * The statement that may wrap the rest of a function, with the constant that the function
     * returns behind it, "" for none.
     */
    private record Wrapped(Function.Statement statement, String result) {
    }

    /** The last statement but for the return of a constant, or null when there is none. */
    private static Wrapped wrapped(List<Token> code, Function fn) {
        List<Function.Statement> s = fn.statements();
        Function.Statement end = s.get(s.size() - 1);

        if (code.get(end.first()).isIdent("return")) {
            String result = constant(code, end.first() + 1, end.last() - 1);
            return result == null || s.size() < 2 ? null : new Wrapped(s.get(s.size() - 2), result);
        }

        boolean returnsNothing = fn.marks().contains("void") || fn.name().equals(fn.owner());
        return returnsNothing ? new Wrapped(end, "") : null;
    }

    /** The wrapping conditions from a statement inward, the outermost first. */
    private static List<Level> levels(List<Token> code, int[] match, Function.Statement outer) {
        List<Level> levels = new ArrayList<>();
        int first = outer.first();
        int last = outer.last();

        while (code.get(first).isIdent("if") && code.get(first + 1).isPunct("(")) {
            int close = match[first + 1];
            if (close < 0 || !code.get(close + 1).isPunct("{") || match[close + 1] != last
                    || assigns(code, first + 2, close - 1)) {
                break;
            }
            List<Blocks.Span> inner = Blocks.statements(code, match, close + 1, last);
            boolean wraps = inner.size() > 1 || inner.size() == 1
                    && code.get(inner.get(0).last()).isPunct("}");
            if (!wraps) {
                break;                              // One plain statement: nothing to move out
            }
            levels.add(new Level(first, first + 1, close, close + 1, last));
            first = inner.get(inner.size() - 1).first();
            last = inner.get(inner.size() - 1).last();
        }

        return levels;
    }

    private static void report(SourceFile file, Function fn, List<Level> levels, String result,
                               Sink sink) {
        List<Token> code = file.code();
        Level outer = levels.get(0);
        int n = levels.size();
        Finding finding = new Finding(INFO.id(), file.path(), code.get(outer.head()).line(),
                code.get(outer.braceClose()).line(), fn.name(), 1.0, "the rest of the function"
                + " stands inside " + Words.counted(n, "condition that has",
                "conditions that have") + " no else, in a function nested " + fn.nesting()
                + " deep");
        String advice = "turn " + (n == 1 ? "the condition" : "each condition")
                + " round and return early, so that the block stands at the level of the"
                + " function";
        Fix.Edit edit = patch(file, levels, result);

        if (edit == null) {
            sink.report(finding, Fix.advice(advice, ""));
        } else {
            sink.report(finding, Fix.patch(List.of(edit), advice,
                    List.of("nothing follows the block but the return that the new exits"
                            + " repeat, so the same statements run"),
                    List.of("that no name declared in the block is declared again in the"
                            + " function, and that the project builds and its tests pass")));
        }
    }

    /** The constant that a return gives, "" for none, or null when it is no constant. */
    private static String constant(List<Token> code, int from, int to) {
        if (from > to) {
            return "";
        }

        boolean signed = to == from + 1 && code.get(from).isPunct("-")
                && code.get(to).kind() == Token.Kind.NUMBER;
        boolean one = from == to && (Blocks.literal(code.get(to))
                || code.get(to).text().matches("[A-Z][A-Z0-9_]*"));
        return signed || one ? Blocks.text(code, from, to) : null;
    }

    /** Whether a condition assigns or declares: a single {@code =} that is no comparison. */
    private static boolean assigns(List<Token> code, int from, int to) {
        for (int k = from; k <= to; k++) {
            Token before = code.get(k - 1);
            if (code.get(k).isPunct("=") && !code.get(k + 1).isPunct("=") && !before.isPunct("=")
                    && !before.isPunct("!") && !before.isPunct("<") && !before.isPunct(">")) {
                return true;
            }
        }

        return false;
    }

    /**
     * Whether the levels are laid out so that whole lines can go: each head begins its line,
     * each brace ends or has its line, no comment stands on those lines, and the block holds
     * no directive and no text over several lines.
     */
    private static boolean laidOut(SourceFile file, List<Level> levels) {
        List<Token> code = file.code();

        for (Level l : levels) {
            int head = code.get(l.head()).line();
            int open = code.get(l.braceOpen()).line();
            int close = code.get(l.braceClose()).line();
            boolean headAlone = code.get(l.head() - 1).endLine() < head
                    && code.get(l.braceOpen() + 1).line() > open;
            boolean closeAlone = code.get(l.braceClose() - 1).endLine() < close
                    && (l.braceClose() + 1 >= code.size()
                    || code.get(l.braceClose() + 1).line() > close);
            if (!headAlone || !closeAlone || commented(file, head, open)
                    || commented(file, close, close)) {
                return false;
            }
        }

        Level outer = levels.get(0);

        for (int k = outer.head(); k <= outer.braceClose(); k++) {
            Token t = code.get(k);
            if (t.kind() == Token.Kind.STRING && t.endLine() > t.line()
                    || t.kind() == Token.Kind.DIRECTIVE) {
                return false;
            }
        }

        return true;
    }

    /** The edit that replaces the lines of the outer statement, or null where it cannot. */
    private static Fix.Edit patch(SourceFile file, List<Level> levels, String result) {
        List<Token> code = file.code();
        Level outer = levels.get(0);
        int fromLine = code.get(outer.head()).line();
        int toLine = code.get(outer.braceClose()).line();
        if (!laidOut(file, levels)) {
            return null;
        }

        String eol = Edits.eol(file);
        String base = Edits.indent(file, fromLine);
        String inner = Edits.indent(file, code.get(outer.braceOpen() + 1).line());
        String unit;

        if (inner.startsWith(base) && inner.length() > base.length()) {
            unit = inner.substring(base.length());
        } else {
            unit = "    ";
        }

        StringBuilder out = new StringBuilder();
        int line = fromLine;
        int shift = 0;
        for (Level l : levels) {
            for (; line < code.get(l.head()).line(); line++) {
                out.append(shifted(Edits.raw(file, line), shift));
            }
            boolean ownLine = code.get(l.braceOpen()).line() > code.get(l.close()).endLine();
            out.append(base).append("if (").append(negated(file, l.open() + 1, l.close() - 1))
                    .append(")")
                    .append(ownLine ? eol + base + "{" : " {").append(eol)
                    .append(base).append(unit).append("return")
                    .append(result.isEmpty() ? "" : " " + result).append(';').append(eol)
                    .append(base).append('}').append(eol);
            line = code.get(l.braceOpen()).line() + 1;
            // The guard is a phase of its own, so a blank line follows it.
            if (!Edits.raw(file, line).isBlank()) {
                out.append(eol);
            }
            shift = Edits.indent(file, code.get(l.braceOpen() + 1).line()).length() - base.length();
        }
        Level last = levels.get(levels.size() - 1);
        for (; line < code.get(last.braceClose()).line(); line++) {
            out.append(shifted(Edits.raw(file, line), shift));
        }
        int from = file.lineStarts()[fromLine - 1];
        int to;

        if (toLine < file.lineStarts().length) {
            to = file.lineStarts()[toLine];
        } else {
            to = file.text().length();
        }

        return new Fix.Edit(from, to, out.toString());
    }

    /**
     * The opposite of a condition, as text, in the shortest form that says the same:
     * <ul>
     * <li>a name or a call gets {@code !} before it, and loses it where it has one;
     * <li>{@code a == b} becomes {@code a != b}, and the reverse;
     * <li>{@code a && b} becomes {@code !a || !b}, and {@code a || b} becomes
     * {@code !a && !b}, each part turned round by these same rules (De Morgan);
     * <li>parentheses round the whole stay, with their content turned round;
     * <li>anything else is put in parentheses with {@code !} before them.
     * </ul>
     * A comparison of size keeps its operator, since {@code !(a < b)} and {@code a >= b}
     * differ where a number is not a number. A condition that mixes {@code &&} with
     * {@code ||}, or has a conditional or bitwise operator outside parentheses, is not taken
     * apart. The parts keep their order, so the same parts are evaluated.
     */
    private static String negated(SourceFile f, int from, int to) {
        String turned = turned(f, from, to, true);
        return turned != null ? turned : "!(" + text(f, from, to) + ")";
    }

    /**
     * The opposite of the tokens from..to where it can be written without {@code !} before
     * new parentheses, or null. {@code whole} says that nothing stands beside the tokens, so
     * that parentheses round all of them can go.
     */
    private static String turned(SourceFile file, int from, int to, boolean whole) {
        List<Token> code = file.code();
        if (code.get(from).isPunct("(") && partner(code, from, to) == to) {
            String inner = from + 1 < to ? turned(file, from + 1, to - 1, true) : null;
            return inner != null ? "(" + inner + ")" : "!" + text(file, from, to);
        }
        if (code.get(from).isPunct("!") && from + 2 < to && code.get(from + 1).isPunct("(")
                && partner(code, from + 1, to) == to) {
            return whole ? text(file, from + 2, to - 1) : text(file, from + 1, to);
        }

        Operators ops = operators(code, from, to);
        if (ops == null) {
            return null;                                // An operator that binds more loosely
        }
        if (!ops.ands().isEmpty() || !ops.ors().isEmpty()) {
            if (ops.ands().isEmpty() || ops.ors().isEmpty()) {
                return deMorgan(file, from, to, ops.ands().isEmpty() ? ops.ors() : ops.ands());
            }

            return null;
        }
        if (!ops.equalities().isEmpty()) {
            return equalityTurned(file, from, to, ops.equalities());
        }

        return operandTurned(file, from, to);
    }

    /** The opposite of a condition without operators, or null when it is no plain operand. */
    private static String operandTurned(SourceFile file, int from, int to) {
        List<Token> code = file.code();
        boolean not = code.get(from).isPunct("!") && from < to;
        int first = not ? from + 1 : from;

        if (!simpleOperand(code, first, to)) {
            return null;
        }

        return not ? text(file, first, to) : "!" + text(file, from, to);
    }

    /** The positions of the operators of a condition that stand outside parentheses. */
    private record Operators(List<Integer> ands, List<Integer> ors, List<Integer> equalities) {
    }

    /**
     * The {@code &&}, {@code ||}, {@code ==} and {@code !=} of the tokens from..to outside
     * parentheses, or null when a conditional, bitwise or assignment operator stands there.
     */
    private static Operators operators(List<Token> code, int from, int to) {
        List<Integer> ands = new ArrayList<>();
        List<Integer> ors = new ArrayList<>();
        List<Integer> equalities = new ArrayList<>();
        int depth = 0;

        for (int k = from; k <= to; k++) {
            Token t = code.get(k);
            if (t.isPunct("(") || t.isPunct("[") || t.isPunct("{")) {
                depth++;
            } else if (t.isPunct(")") || t.isPunct("]") || t.isPunct("}")) {
                depth--;
            }
            if (depth > 0 || t.kind() != Token.Kind.PUNCT) {
                continue;
            }
            String two = operatorAt(code, k, to);
            if (two.equals("&&")) {
                ands.add(k);
            } else if (two.equals("||")) {
                ors.add(k);
            } else if (two.equals("==") || two.equals("!=")) {
                equalities.add(k);
            } else if (LOOSER.contains(two)) {
                return null;
            }
            k += TWO.contains(two) ? 1 : 0;
        }

        return new Operators(ands, ors, equalities);
    }

    /** The operators that are read as one mark of two characters. */
    private static final Set<String> TWO = Set.of("&&", "||", "==", "!=", "<=", ">=");

    /** The operators that bind more loosely than a comparison, or assign. */
    private static final Set<String> LOOSER = Set.of("?", "&", "|", "^", "=");

    /** The operator at k: one of {@link #TWO} where its two marks touch, else the one mark. */
    private static String operatorAt(List<Token> code, int k, int to) {
        Token t = code.get(k);
        boolean touches = k < to && code.get(k + 1).kind() == Token.Kind.PUNCT
                && code.get(k + 1).start() == t.end();
        String two = touches ? t.text() + code.get(k + 1).text() : t.text();
        return TWO.contains(two) ? two : t.text();
    }

    /** One equality with its operator exchanged, or null for two or one at an end. */
    private static String equalityTurned(SourceFile file, int from, int to,
            List<Integer> equalities) {
        List<Token> code = file.code();
        int k = equalities.get(0);

        if (equalities.size() > 1 || k == from || k + 1 == to) {
            return null;
        }

        return file.text().substring(code.get(from).start(), code.get(k).start())
                + (code.get(k).isPunct("=") ? "!=" : "==")
                + file.text().substring(code.get(k + 1).end(), code.get(to).end());
    }

    /**
     * Whether the tokens first..to are one operand that {@code !} can stand before: a name,
     * a member or a call, with no two words side by side (new, instanceof, and the operators
     * C++ spells as words).
     */
    private static boolean simpleOperand(List<Token> code, int first, int to) {
        boolean simple = code.get(first).isIdent();

        for (int k = first; k <= to; k++) {
            Token t = code.get(k);
            simple &= t.isIdent() || t.isPunct(".") || t.isPunct("::") || t.isPunct("(")
                    || t.isPunct(")") || t.isPunct(",") || t.kind() == Token.Kind.NUMBER
                    || t.kind() == Token.Kind.STRING;
            simple &= k == first || !t.isIdent() || !code.get(k - 1).isIdent();
        }

        return simple;
    }

    /**
     * The opposite of parts joined by one operator, {@code &&} or {@code ||}, whose first
     * tokens are {@code cuts}: each part turned round, joined by the other operator, with the
     * white space as it was.
     */
    private static String deMorgan(SourceFile file, int from, int to, List<Integer> cuts) {
        List<Token> code = file.code();
        String joiner = code.get(cuts.get(0)).isPunct("&") ? "||" : "&&";
        StringBuilder out = new StringBuilder();
        int start = from;

        for (int cut : cuts) {
            if (cut == start || cut + 2 > to) {
                return null;                            // A part with no token
            }
            String part = turned(file, start, cut - 1, false);
            out.append(part != null ? part : "!(" + text(file, start, cut - 1) + ")")
                   .append(file.text(), code.get(cut - 1).end(),
                    code.get(cut).start()).append(joiner)
                    .append(file.text(), code.get(cut + 1).end(), code.get(cut + 2).start());
            start = cut + 2;
        }

        String part = turned(file, start, to, false);
        return out.append(part != null ? part : "!(" + text(file, start, to) + ")").toString();
    }

    /** The token that closes the parenthesis at {@code open}, or -1 where none does by to. */
    private static int partner(List<Token> code, int open, int to) {
        int depth = 0;

        for (int k = open; k <= to; k++) {
            if (code.get(k).isPunct("(")) {
                depth++;
            } else if (code.get(k).isPunct(")") && --depth == 0) {
                return k;
            }
        }

        return -1;
    }

    private static String text(SourceFile f, int from, int to) {
        List<Token> code = f.code();
        return f.text().substring(code.get(from).start(), code.get(to).end());
    }

    /** A line with up to {@code shift} characters of its leading white space taken away. */
    private static String shifted(String line, int shift) {
        int k = 0;

        while (k < shift && k < line.length() && (line.charAt(k) == ' '
                || line.charAt(k) == '\t')) {
            k++;
        }

        return line.substring(k);
    }

    private static boolean commented(SourceFile file, int fromLine, int toLine) {
        for (CommentBlock b : file.shape().comments()) {
            if (b.fromLine() <= toLine && b.toLine() >= fromLine) {
                return true;
            }
        }

        return false;
    }
}
