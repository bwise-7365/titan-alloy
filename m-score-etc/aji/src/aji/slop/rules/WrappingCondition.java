package aji.slop.rules;

import aji.lex.Token;
import aji.shape.CommentBlock;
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
        List<Token> c = file.code();
        int[] match = Blocks.partners(c);
        for (Function fn : file.shape().functions()) {
            List<Function.Statement> s = fn.statements();
            if (fn.nesting() < least || s.isEmpty()) {
                continue;
            }
            Function.Statement end = s.get(s.size() - 1);
            int wrapped = s.size() - 1;
            String result = "";
            if (c.get(end.first()).isIdent("return")) {
                result = constant(c, end.first() + 1, end.last() - 1);
                wrapped--;
            } else if (!fn.marks().contains("void") && !fn.name().equals(fn.owner())) {
                result = null;                          // it returns a value some other way
            }
            if (result == null || wrapped < 0) {
                continue;
            }
            List<Level> levels = new ArrayList<>();
            int first = s.get(wrapped).first();
            int last = s.get(wrapped).last();
            while (c.get(first).isIdent("if") && c.get(first + 1).isPunct("(")) {
                int close = match[first + 1];
                if (close < 0 || !c.get(close + 1).isPunct("{") || match[close + 1] != last
                        || assigns(c, first + 2, close - 1)) {
                    break;
                }
                List<Blocks.Span> inner = Blocks.statements(c, match, close + 1, last);
                boolean wraps = inner.size() > 1 || inner.size() == 1
                        && c.get(inner.get(0).last()).isPunct("}");
                if (!wraps) {
                    break;                              // one plain statement: nothing to move out
                }
                levels.add(new Level(first, first + 1, close, close + 1, last));
                first = inner.get(inner.size() - 1).first();
                last = inner.get(inner.size() - 1).last();
            }
            if (levels.isEmpty()) {
                continue;
            }
            Level outer = levels.get(0);
            int n = levels.size();
            Finding finding = new Finding(INFO.id(), file.path(), c.get(outer.head()).line(),
                    c.get(outer.braceClose()).line(), fn.name(), 1.0, "the rest of the function"
                    + " stands inside " + n + (n == 1 ? " condition that has" : " conditions"
                    + " that have") + " no else, in a function nested " + fn.nesting()
                    + " deep");
            String advice = "turn " + (n == 1 ? "the condition" : "each condition")
                    + " round and return early, so that the block stands at the level of the"
                    + " function";
            Fix.Edit edit = patch(file, levels, result);
            sink.report(finding, edit == null ? Fix.advice(advice, "")
                    : Fix.patch(List.of(edit), advice,
                    List.of("nothing follows the block but the return that the new exits"
                            + " repeat, so the same statements run"),
                    List.of("that no name declared in the block is declared again in the"
                            + " function, and that the project builds and its tests pass")));
        }
    }

    /** The constant that a return gives, "" for none, or null when it is no constant. */
    private static String constant(List<Token> c, int from, int to) {
        if (from > to) {
            return "";
        }
        boolean signed = to == from + 1 && c.get(from).isPunct("-")
                && c.get(to).kind() == Token.Kind.NUMBER;
        boolean one = from == to && (Blocks.literal(c.get(to))
                || c.get(to).text().matches("[A-Z][A-Z0-9_]*"));
        return signed || one ? Blocks.text(c, from, to) : null;
    }

    /** Whether a condition assigns or declares: a single {@code =} that is no comparison. */
    private static boolean assigns(List<Token> c, int from, int to) {
        for (int k = from; k <= to; k++) {
            Token before = c.get(k - 1);
            if (c.get(k).isPunct("=") && !c.get(k + 1).isPunct("=") && !before.isPunct("=")
                    && !before.isPunct("!") && !before.isPunct("<") && !before.isPunct(">")) {
                return true;
            }
        }
        return false;
    }

    /** The edit that replaces the lines of the outer statement, or null where it cannot. */
    private static Fix.Edit patch(SourceFile f, List<Level> levels, String result) {
        List<Token> c = f.code();
        Level outer = levels.get(0);
        int fromLine = c.get(outer.head()).line();
        int toLine = c.get(outer.braceClose()).line();
        for (Level l : levels) {
            boolean headAlone = c.get(l.head() - 1).endLine() < c.get(l.head()).line()
                    && c.get(l.braceOpen() + 1).line() > c.get(l.braceOpen()).line();
            boolean closeAlone = c.get(l.braceClose() - 1).endLine() < c.get(l.braceClose()).line()
                    && (l.braceClose() + 1 >= c.size()
                    || c.get(l.braceClose() + 1).line() > c.get(l.braceClose()).line());
            if (!headAlone || !closeAlone || commented(f, c.get(l.head()).line(),
                    c.get(l.braceOpen()).line()) || commented(f, c.get(l.braceClose()).line(),
                    c.get(l.braceClose()).line())) {
                return null;
            }
        }
        for (int k = outer.head(); k <= outer.braceClose(); k++) {
            if (c.get(k).kind() == Token.Kind.STRING && c.get(k).endLine() > c.get(k).line()
                    || c.get(k).kind() == Token.Kind.DIRECTIVE) {
                return null;                            // a text over several lines
            }
        }
        String eol = Edits.eol(f);
        String base = Edits.indent(f, fromLine);
        String inner = Edits.indent(f, c.get(outer.braceOpen() + 1).line());
        String unit = inner.startsWith(base) && inner.length() > base.length()
                ? inner.substring(base.length()) : "    ";
        StringBuilder out = new StringBuilder();
        int line = fromLine;
        int shift = 0;
        for (Level l : levels) {
            for (; line < c.get(l.head()).line(); line++) {
                out.append(shifted(Edits.raw(f, line), shift));
            }
            boolean ownLine = c.get(l.braceOpen()).line() > c.get(l.close()).endLine();
            out.append(base).append("if (").append(negated(f, l.open() + 1, l.close() - 1))
                    .append(")")
                    .append(ownLine ? eol + base + "{" : " {").append(eol)
                    .append(base).append(unit).append("return")
                    .append(result.isEmpty() ? "" : " " + result).append(';').append(eol)
                    .append(base).append('}').append(eol);
            line = c.get(l.braceOpen()).line() + 1;
            if (!Edits.raw(f, line).isBlank()) {
                out.append(eol);
            }
            shift = Edits.indent(f, c.get(l.braceOpen() + 1).line()).length() - base.length();
        }
        Level last = levels.get(levels.size() - 1);
        for (; line < c.get(last.braceClose()).line(); line++) {
            out.append(shifted(Edits.raw(f, line), shift));
        }
        int from = f.lineStarts()[fromLine - 1];
        int to = toLine < f.lineStarts().length ? f.lineStarts()[toLine] : f.text().length();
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
    private static String turned(SourceFile f, int from, int to, boolean whole) {
        List<Token> c = f.code();
        if (c.get(from).isPunct("(") && partner(c, from, to) == to) {
            String inner = from + 1 < to ? turned(f, from + 1, to - 1, true) : null;
            return inner != null ? "(" + inner + ")" : "!" + text(f, from, to);
        }
        if (c.get(from).isPunct("!") && from + 2 < to && c.get(from + 1).isPunct("(")
                && partner(c, from + 1, to) == to) {
            return whole ? text(f, from + 2, to - 1) : text(f, from + 1, to);
        }

        List<Integer> ands = new ArrayList<>();
        List<Integer> ors = new ArrayList<>();
        List<Integer> equalities = new ArrayList<>();
        int depth = 0;
        for (int k = from; k <= to; k++) {
            Token t = c.get(k);
            if (t.isPunct("(") || t.isPunct("[") || t.isPunct("{")) {
                depth++;
            } else if (t.isPunct(")") || t.isPunct("]") || t.isPunct("}")) {
                depth--;
            }
            if (depth > 0 || t.kind() != Token.Kind.PUNCT) {
                continue;
            }
            String two = t.text() + (k < to && c.get(k + 1).kind() == Token.Kind.PUNCT
                    && c.get(k + 1).start() == t.end() ? c.get(k + 1).text() : "");
            if (two.equals("&&") || two.equals("||") || two.equals("==") || two.equals("!=")) {
                (two.equals("&&") ? ands : two.equals("||") ? ors : equalities).add(k);
                k++;
            } else if (two.equals("<=") || two.equals(">=")) {
                k++;
            } else if (t.isPunct("?") || t.isPunct("&") || t.isPunct("|") || t.isPunct("^")
                    || t.isPunct("=")) {
                return null;                            // an operator that binds more loosely
            }
        }

        if (!ands.isEmpty() || !ors.isEmpty()) {
            return ands.isEmpty() || ors.isEmpty()
                    ? deMorgan(f, from, to, ands.isEmpty() ? ors : ands) : null;
        }
        if (!equalities.isEmpty()) {
            int k = equalities.get(0);
            return equalities.size() > 1 || k == from || k + 1 == to ? null
                    : f.text().substring(c.get(from).start(), c.get(k).start())
                    + (c.get(k).isPunct("=") ? "!=" : "==")
                    + f.text().substring(c.get(k + 1).end(), c.get(to).end());
        }

        boolean not = c.get(from).isPunct("!") && from < to;
        int first = not ? from + 1 : from;
        boolean simple = c.get(first).isIdent();
        for (int k = first; k <= to; k++) {
            Token t = c.get(k);
            simple &= t.isIdent() || t.isPunct(".") || t.isPunct("::") || t.isPunct("(")
                    || t.isPunct(")") || t.isPunct(",") || t.kind() == Token.Kind.NUMBER
                    || t.kind() == Token.Kind.STRING;
            // two words side by side: new, instanceof, and the operators C++ spells as words
            simple &= k == first || !t.isIdent() || !c.get(k - 1).isIdent();
        }
        if (!simple) {
            return null;
        }
        return not ? text(f, first, to) : "!" + text(f, from, to);
    }

    /**
     * The opposite of parts joined by one operator, {@code &&} or {@code ||}, whose first
     * tokens are {@code cuts}: each part turned round, joined by the other operator, with the
     * white space as it was.
     */
    private static String deMorgan(SourceFile f, int from, int to, List<Integer> cuts) {
        List<Token> c = f.code();
        String joiner = c.get(cuts.get(0)).isPunct("&") ? "||" : "&&";
        StringBuilder out = new StringBuilder();
        int start = from;
        for (int cut : cuts) {
            if (cut == start || cut + 2 > to) {
                return null;                            // a part with no token
            }
            String part = turned(f, start, cut - 1, false);
            out.append(part != null ? part : "!(" + text(f, start, cut - 1) + ")")
                    .append(f.text(), c.get(cut - 1).end(), c.get(cut).start()).append(joiner)
                    .append(f.text(), c.get(cut + 1).end(), c.get(cut + 2).start());
            start = cut + 2;
        }
        String part = turned(f, start, to, false);
        return out.append(part != null ? part : "!(" + text(f, start, to) + ")").toString();
    }

    /** The token that closes the parenthesis at {@code open}, or -1 where none does by to. */
    private static int partner(List<Token> c, int open, int to) {
        int depth = 0;
        for (int k = open; k <= to; k++) {
            if (c.get(k).isPunct("(")) {
                depth++;
            } else if (c.get(k).isPunct(")") && --depth == 0) {
                return k;
            }
        }
        return -1;
    }

    private static String text(SourceFile f, int from, int to) {
        List<Token> c = f.code();
        return f.text().substring(c.get(from).start(), c.get(to).end());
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

    private static boolean commented(SourceFile f, int fromLine, int toLine) {
        for (CommentBlock b : f.shape().comments()) {
            if (b.fromLine() <= toLine && b.toLine() >= fromLine) {
                return true;
            }
        }
        return false;
    }
}
