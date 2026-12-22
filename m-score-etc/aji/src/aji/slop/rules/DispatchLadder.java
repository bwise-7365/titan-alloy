package aji.slop.rules;

import aji.lex.Lexer;
import aji.lex.Token;
import aji.shape.Function;
import aji.shape.SourceFile;
import aji.slop.Finding;
import aji.slop.Fix;
import aji.slop.Rule;
import aji.slop.Rules;
import aji.text.Blocks;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Rule 18 of PLAN-slop.md: {@link #BRANCHES} (4) or more branches in a row that each
 * (a) compare one and the same thing with constants, or (b) test the type of one and the same
 * thing with {@code instanceof} or {@code dynamic_cast}. The branches are joined by
 * {@code else if}, or each ends by leaving ({@code return}, {@code throw}, {@code break},
 * {@code continue}) and the next {@code if} follows it.
 *
 * <p>A comparison is {@code x == C}, {@code C == x}, {@code x.equals(C)} or
 * {@code C.equals(x)}, or several of these for the same thing joined by {@code ||}. A
 * constant is a literal, a name in capitals such as {@code Kind.OPEN}, or in C++ a name
 * qualified by {@code ::} that begins with a capital.
 *
 * <p>A ladder that compares with strings is not reported in C++, where no switch takes a
 * string and the ladder is the usual way to read the words of a command line.
 *
 * <p>The fix is advice with a sketch. For (a), a {@code switch} with the constants of each
 * branch as its labels. For (b), one function on the tested types that each branch calls, with the
 * files that declare those types. A patch is not offered: a branch that holds a {@code break}
 * means something else inside a switch.
 *
 * <p>The idea comes from aislop (if ladder, type ladder) and from JDeodorant (Replace
 * Conditional with Polymorphism). Orlanski et al. (2026) name "if/else ladders" among what
 * their prompts tell an agent to avoid (Appendix C.4). Their tool, scb-check, finds a ladder
 * from three branches on and also a dispatch by the equality of strings; this rule asks for
 * four branches, as the plan set it.
 */
public final class DispatchLadder implements Rule {

    static final int BRANCHES = 4;

    private static final Info INFO = Rules.info("dispatch-ladder");
    private static final Set<String> LEAVES = Set.of("return", "throw", "break", "continue");

    @Override
    public Info info() {
        return INFO;
    }

    /** One branch: what it tests, against what, and where it stands. */
    private record Branch(String subject, List<String> constants, boolean type, int line) {
    }

    @Override
    public void find(Context context, SourceFile file, Sink sink) {
        int least = (int) Rule.option(context, INFO.id(), "branches", BRANCHES);
        boolean java = context.corpus().dialect() == Lexer.Dialect.JAVA;
        List<Token> code = file.code();
        int[] match = Blocks.partners(code);
        Set<Integer> seen = new HashSet<>();

        for (Function fn : file.shape().functions()) {
            for (int k = fn.bodyOpen() + 1; k < fn.bodyClose(); k++) {
                if (!code.get(k).isIdent("if") || code.get(k - 1).isIdent("else") || !seen.add(k)) {
                    continue;
                }
                List<Branch> ladder = new ArrayList<>();
                int[] last = {k};
                boolean otherwise = ladder(code, match, k, java, seen, ladder, last);
                boolean strings = !java && ladder.stream().anyMatch(b -> !b.type()
                        && b.constants().stream().anyMatch(x -> x.startsWith("\"")));
                if (ladder.size() < least || strings) {
                    continue;                           // C++ has no switch on strings
                }
                Branch first = ladder.get(0);
                String what;

                if (first.type()) {
                    what = "test the type of " + first.subject();
                } else {
                    what = "compare " + first.subject() + " with constants";
                }

                int end = code.get(last[0]).endLine();
                Fix fix = first.type() ? types(context, ladder) : constants(ladder, otherwise, end);
                sink.report(new Finding(INFO.id(), file.path(), first.line(), end, fn.name(), 1.0,
                        ladder.size() + " branches in a row " + what), fix);
            }
        }
    }

    /**
     * Reads the ladder that the {@code if} at k begins, as far as its branches test the same
     * thing in the same way. Returns whether it ends with an {@code else}.
     */
    private static boolean ladder(List<Token> code, int[] match, int k, boolean java,
                                  Set<Integer> seen, List<Branch> out, int[] last) {
        int at = k;

        while (true) {
            int open = at + 1;
            if (!code.get(open).isPunct("(") || match[open] < 0) {
                return false;
            }
            int close = match[open];
            int body = close + 1;
            if (code.get(body).isIdent("if")) {
                return false;                           // A body without braces that is an if
            }
            int end = Blocks.statementEnd(code, match, body);
            Branch b = branch(code, match, open + 1, close - 1, java, code.get(at).line());
            boolean fits = end >= 0 && b != null && (out.isEmpty()
                    || b.type() == out.get(0).type() && b.subject().equals(out.get(0).subject()));
            if (!fits) {
                return false;
            }
            out.add(b);
            seen.add(at);
            last[0] = end;
            Token next = code.get(end + 1);
            if (next.isIdent("else") && code.get(end + 2).isIdent("if")) {
                at = end + 2;
            } else if (next.isIdent("else")) {
                int tail = Blocks.statementEnd(code, match, end + 2);
                last[0] = tail < 0 ? end : tail;
                return tail >= 0;
            } else if (next.isIdent("if") && leaves(code, match, body, end)) {
                at = end + 1;
            } else {
                return false;
            }
        }
    }

    /** Whether a body ends by leaving: its last statement begins with a word that leaves. */
    private static boolean leaves(List<Token> code, int[] match, int body, int end) {
        int first = body;

        if (code.get(body).isPunct("{")) {
            List<Blocks.Span> s = Blocks.statements(code, match, body, end);
            if (s.isEmpty()) {
                return false;
            }
            first = s.get(s.size() - 1).first();
        }

        return code.get(first).isIdent() && LEAVES.contains(code.get(first).text());
    }

    /** What a condition tests, or null when it is neither kind of test. */
    private static Branch branch(List<Token> code, int[] match, int from, int to, boolean java,
                                 int line) {
        if (from > to) {
            return null;
        }

        for (int k = from; k <= to; k++) {              // (b) a test of the type
            Token t = code.get(k);
            if (java && t.isIdent("instanceof") && k > from && k < to) {
                return instanceOf(code, from, to, k, line);
            }
            if (!java && t.isIdent("dynamic_cast") && k + 1 <= to && code.get(k + 1).isPunct("<")) {
                return dynamicCast(code, match, to, k, line);
            }
        }

        return comparisons(code, match, from, to, line);
    }

    /** The branch of {@code x instanceof T} at k, or null when more follows the type. */
    private static Branch instanceOf(List<Token> code, int from, int to, int k, int line) {
        int end = k + 1;

        while (end + 2 <= to && code.get(end + 1).isPunct(".")) {
            end += 2;
        }

        boolean rest = end == to || end + 1 == to && code.get(to).isIdent();

        if (rest) {
            return new Branch(Blocks.text(code, from, k - 1), List.of(code.get(end).text()), true,
                    line);
        }

        return null;
    }

    /** The branch of {@code dynamic_cast<T>(x)} at k, or null when it is not of that form. */
    private static Branch dynamicCast(List<Token> code, int[] match, int to, int k, int line) {
        int close = k + 2;
        String type = "";

        while (close <= to && !code.get(close).isPunct(">")) {
            if (code.get(close).isIdent() && !code.get(close).isIdent("const")) {
                type = code.get(close).text();
            }

            close++;
        }

        if (close + 1 > to || !code.get(close + 1).isPunct("(") || match[close + 1] > to
                || match[close + 1] < 0 || type.isEmpty()) {
            return null;
        }

        return new Branch(Blocks.text(code, close + 2, match[close + 1] - 1), List.of(type), true,
                line);
    }

    /** (a) The branch of comparisons of one subject with constants, joined by {@code ||}. */
    private static Branch comparisons(List<Token> code, int[] match, int from, int to, int line) {
        String subject = null;
        List<String> constants = new ArrayList<>();
        int start = from;

        for (int k = from; k <= to + 1; k++) {
            boolean or = k <= to && code.get(k).isPunct("|") && k + 1 <= to
                    && code.get(k + 1).isPunct("|");
            if (k <= to && !or) {
                Token t = code.get(k);
                if ((t.isPunct("(") || t.isPunct("[")) && match[k] > k && match[k] <= to) {
                    k = match[k];
                }
                continue;
            }
            String[] pair = comparison(code, match, start, k - 1);
            if (pair == null || subject != null && !subject.equals(pair[0])) {
                return null;
            }
            subject = pair[0];
            constants.add(pair[1]);
            start = k + 2;
            k++;
        }

        return subject == null ? null : new Branch(subject, constants, false, line);
    }

    /** The two sides of one comparison with a constant: what is compared, and the constant. */
    private static String[] comparison(List<Token> code, int[] match, int from, int to) {
        while (from < to && code.get(from).isPunct("(") && match[from] == to) {
            from++;
            to--;
        }

        if (from > to) {
            return null;
        }

        for (int k = from + 1; k + 1 < to + 1; k++) {
            Token t = code.get(k);
            if ((t.isPunct("(") || t.isPunct("[")) && match[k] > k && match[k] <= to) {
                k = match[k];
                continue;
            }
            if (equality(code, k, to)) {
                return sides(code, from, k - 1, k + 2, to);
            }
        }

        if (code.get(to).isPunct(")") && match[to] > from + 1) {       // x.equals(C)
            int open = match[to];
            boolean equals = (code.get(open - 1).isIdent("equals")
                    || code.get(open - 1).isIdent("equalsIgnoreCase"))
                    && code.get(open - 2).isPunct(".") && open + 1 <= to - 1;
            return equals ? sides(code, from, open - 3, open + 1, to - 1) : null;
        }

        return null;
    }

    /** Whether {@code ==} stands at k, with a right side, and is no part of another operator. */
    private static boolean equality(List<Token> code, int k, int to) {
        Token t = code.get(k);
        Token before = code.get(k - 1);
        return t.isPunct("=") && code.get(k + 1).isPunct("=") && k + 2 <= to
                && t.end() == code.get(k + 1).start() && !before.isPunct("!")
                && !before.isPunct("<") && !before.isPunct(">") && !before.isPunct("=")
                && !code.get(k + 2).isPunct("=");
    }

    private static String[] sides(List<Token> code, int a, int b, int x, int y) {
        if (a > b || x > y) {
            return null;
        }

        boolean left = constant(code, a, b);
        boolean right = constant(code, x, y);

        if (left == right) {
            return null;                                // Two constants, or none
        }

        if (right) {
            return new String[] {Blocks.text(code, a, b), Blocks.text(code, x, y)};
        }

        return new String[] {Blocks.text(code, x, y), Blocks.text(code, a, b)};
    }

    /** Whether a run of tokens is a constant: a literal, or a name written as one. */
    private static boolean constant(List<Token> code, int from, int to) {
        if (code.get(from).isPunct("-") && from < to) {
            from++;
        }

        Token last = code.get(to);

        if (from == to && (last.kind() == Token.Kind.STRING
                || last.kind() == Token.Kind.NUMBER)) {
            return true;
        }

        boolean scoped = false;

        for (int k = from; k <= to; k++) {
            boolean name = (k - from) % 2 == 0;
            Token t = code.get(k);
            if (name ? !t.isIdent() : !t.isPunct(".") && !t.isPunct("::")) {
                return false;
            }
            scoped |= t.isPunct("::");
        }

        return last.text().matches("[A-Z][A-Z0-9_]*")
                || scoped && Character.isUpperCase(last.text().charAt(0));
    }

    private static Fix constants(List<Branch> ladder, boolean otherwise, int lastLine) {
        String subject = ladder.get(0).subject();
        StringBuilder sketch = new StringBuilder();
        sketch.append("switch (").append(subject).append(") {\n");
        ladder.forEach(b -> sketch.append("    case ").append(String.join(": case ",
                b.constants())).append(":    the branch at line ").append(b.line())
                .append('\n'));

        if (otherwise) {
            sketch.append("    default:    the else that ends at line ").append(lastLine)
                    .append('\n');
        }

        sketch.append("}\n");
        return Fix.advice("use a switch on " + subject + ", or a table from the constant to"
                + " what is done where the branches differ only in data", sketch.toString());
    }

    private static Fix types(Context context, List<Branch> ladder) {
        Set<String> declared = new LinkedHashSet<>();

        for (Branch b : ladder) {
            String type = b.constants().get(0);
            for (SourceFile f : context.corpus().inScope()) {
                String name = f.path().substring(f.path().lastIndexOf('/') + 1);
                if (name.startsWith(type + ".")) {
                    declared.add(type + " in " + f.path());
                }
            }
        }

        StringBuilder sketch = new StringBuilder("the types tested, in the order of the"
                + " branches:\n");
        ladder.forEach(b -> sketch.append("  ").append(b.constants().get(0))
                .append("    the branch at line ").append(b.line()).append('\n'));
        String where = "";

        if (!declared.isEmpty()) {
            where = "; the types are declared in: " + String.join(", ", declared);
        }

        return Fix.advice("give the tested types one function that does what each branch does,"
                + " and call it on " + ladder.get(0).subject() + where,
                sketch.toString());
    }
}
