package aji.slop.rules;

import aji.lex.Lexer;
import aji.lex.Token;
import aji.shape.Function;
import aji.shape.SourceFile;
import aji.slop.Blocks;
import aji.slop.Finding;
import aji.slop.Fix;
import aji.slop.Rule;
import aji.slop.Rules;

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
 * branch as its labels. For (b), one function on the tested types that each branch calls, with the files
 * that declare those types. A patch is not offered: a branch that holds a {@code break}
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
        List<Token> c = file.code();
        int[] match = Blocks.partners(c);
        Set<Integer> seen = new HashSet<>();
        for (Function fn : file.shape().functions()) {
            for (int k = fn.bodyOpen() + 1; k < fn.bodyClose(); k++) {
                if (!c.get(k).isIdent("if") || c.get(k - 1).isIdent("else") || !seen.add(k)) {
                    continue;
                }
                List<Branch> ladder = new ArrayList<>();
                int[] last = {k};
                boolean otherwise = ladder(c, match, k, java, seen, ladder, last);
                boolean strings = !java && ladder.stream().anyMatch(b -> !b.type()
                        && b.constants().stream().anyMatch(x -> x.startsWith("\"")));
                if (ladder.size() < least || strings) {
                    continue;                           // C++ has no switch on strings
                }
                Branch first = ladder.get(0);
                String what = first.type() ? "test the type of " + first.subject()
                        : "compare " + first.subject() + " with constants";
                sink.report(new Finding(INFO.id(), file.path(), first.line(),
                                c.get(last[0]).endLine(), fn.name(), 1.0, ladder.size()
                                + " branches in a row " + what),
                        first.type() ? types(context, ladder) : constants(ladder, otherwise,
                                c.get(last[0]).endLine()));
            }
        }
    }

    /**
     * Reads the ladder that the {@code if} at k begins, as far as its branches test the same
     * thing in the same way. Returns whether it ends with an {@code else}.
     */
    private static boolean ladder(List<Token> c, int[] match, int k, boolean java,
                                  Set<Integer> seen, List<Branch> out, int[] last) {
        int at = k;
        while (true) {
            int open = at + 1;
            if (!c.get(open).isPunct("(") || match[open] < 0) {
                return false;
            }
            int close = match[open];
            int body = close + 1;
            if (c.get(body).isIdent("if")) {
                return false;                           // a body without braces that is an if
            }
            int end = Blocks.statementEnd(c, match, body);
            Branch b = branch(c, match, open + 1, close - 1, java, c.get(at).line());
            boolean fits = end >= 0 && b != null && (out.isEmpty()
                    || b.type() == out.get(0).type() && b.subject().equals(out.get(0).subject()));
            if (!fits) {
                return false;
            }
            out.add(b);
            seen.add(at);
            last[0] = end;
            Token next = c.get(end + 1);
            if (next.isIdent("else") && c.get(end + 2).isIdent("if")) {
                at = end + 2;
            } else if (next.isIdent("else")) {
                int tail = Blocks.statementEnd(c, match, end + 2);
                last[0] = tail < 0 ? end : tail;
                return tail >= 0;
            } else if (next.isIdent("if") && leaves(c, match, body, end)) {
                at = end + 1;
            } else {
                return false;
            }
        }
    }

    /** Whether a body ends by leaving: its last statement begins with a word that leaves. */
    private static boolean leaves(List<Token> c, int[] match, int body, int end) {
        int first = body;
        if (c.get(body).isPunct("{")) {
            List<Blocks.Span> s = Blocks.statements(c, match, body, end);
            if (s.isEmpty()) {
                return false;
            }
            first = s.get(s.size() - 1).first();
        }
        return c.get(first).isIdent() && LEAVES.contains(c.get(first).text());
    }

    /** What a condition tests, or null when it is neither kind of test. */
    private static Branch branch(List<Token> c, int[] match, int from, int to, boolean java,
                                 int line) {
        if (from > to) {
            return null;
        }
        for (int k = from; k <= to; k++) {              // (b) a test of the type
            Token t = c.get(k);
            if (java && t.isIdent("instanceof") && k > from && k < to) {
                int end = k + 1;
                while (end + 2 <= to && c.get(end + 1).isPunct(".")) {
                    end += 2;
                }
                boolean rest = end == to || end + 1 == to && c.get(to).isIdent();
                return rest ? new Branch(Blocks.text(c, from, k - 1),
                        List.of(c.get(end).text()), true, line) : null;
            }
            if (!java && t.isIdent("dynamic_cast") && k + 1 <= to && c.get(k + 1).isPunct("<")) {
                int close = k + 2;
                String type = "";
                while (close <= to && !c.get(close).isPunct(">")) {
                    type = c.get(close).isIdent() && !c.get(close).isIdent("const")
                            ? c.get(close).text() : type;
                    close++;
                }
                if (close + 1 > to || !c.get(close + 1).isPunct("(") || match[close + 1] > to
                        || match[close + 1] < 0 || type.isEmpty()) {
                    return null;
                }
                return new Branch(Blocks.text(c, close + 2, match[close + 1] - 1), List.of(type),
                        true, line);
            }
        }
        String subject = null;                          // (a) comparisons joined by ||
        List<String> constants = new ArrayList<>();
        int start = from;
        for (int k = from; k <= to + 1; k++) {
            boolean or = k <= to && c.get(k).isPunct("|") && k + 1 <= to
                    && c.get(k + 1).isPunct("|");
            if (k <= to && !or) {
                Token t = c.get(k);
                if ((t.isPunct("(") || t.isPunct("[")) && match[k] > k && match[k] <= to) {
                    k = match[k];
                }
                continue;
            }
            String[] pair = comparison(c, match, start, k - 1);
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
    private static String[] comparison(List<Token> c, int[] match, int from, int to) {
        while (from < to && c.get(from).isPunct("(") && match[from] == to) {
            from++;
            to--;
        }
        if (from > to) {
            return null;
        }
        for (int k = from + 1; k + 1 < to + 1; k++) {
            Token t = c.get(k);
            if ((t.isPunct("(") || t.isPunct("[")) && match[k] > k && match[k] <= to) {
                k = match[k];
                continue;
            }
            boolean equal = t.isPunct("=") && c.get(k + 1).isPunct("=") && k + 2 <= to
                    && t.end() == c.get(k + 1).start() && !c.get(k - 1).isPunct("!")
                    && !c.get(k - 1).isPunct("<") && !c.get(k - 1).isPunct(">")
                    && !c.get(k - 1).isPunct("=") && !c.get(k + 2).isPunct("=");
            if (equal) {
                return sides(c, from, k - 1, k + 2, to);
            }
        }
        if (c.get(to).isPunct(")") && match[to] > from + 1) {       // x.equals(C)
            int open = match[to];
            boolean equals = (c.get(open - 1).isIdent("equals")
                    || c.get(open - 1).isIdent("equalsIgnoreCase"))
                    && c.get(open - 2).isPunct(".") && open + 1 <= to - 1;
            return equals ? sides(c, from, open - 3, open + 1, to - 1) : null;
        }
        return null;
    }

    private static String[] sides(List<Token> c, int a, int b, int x, int y) {
        if (a > b || x > y) {
            return null;
        }
        boolean left = constant(c, a, b);
        boolean right = constant(c, x, y);
        if (left == right) {
            return null;                                // two constants, or none
        }
        return right ? new String[] {Blocks.text(c, a, b), Blocks.text(c, x, y)}
                : new String[] {Blocks.text(c, x, y), Blocks.text(c, a, b)};
    }

    /** Whether a run of tokens is a constant: a literal, or a name written as one. */
    private static boolean constant(List<Token> c, int from, int to) {
        if (c.get(from).isPunct("-") && from < to) {
            from++;
        }
        Token last = c.get(to);
        if (from == to && (last.kind() == Token.Kind.STRING
                || last.kind() == Token.Kind.NUMBER)) {
            return true;
        }
        boolean scoped = false;
        for (int k = from; k <= to; k++) {
            boolean name = (k - from) % 2 == 0;
            Token t = c.get(k);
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
        return Fix.advice("give the tested types one function that does what each branch does,"
                + " and call it on " + ladder.get(0).subject() + (declared.isEmpty() ? ""
                : "; the types are declared in: " + String.join(", ", declared)),
                sketch.toString());
    }
}
