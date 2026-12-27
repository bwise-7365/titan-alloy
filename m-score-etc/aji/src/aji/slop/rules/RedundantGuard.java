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

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Rule 12 of PLAN-slop.md: a test or a cast that the code just before it already guarantees.
 * Four forms are found.
 * <ul>
 * <li><b>(a)</b> a test for null of a variable that the statement before assigned from
 *     {@code new}, which never gives null;</li>
 * <li><b>(b)</b> in C++, {@code if (p) delete p;}: deleting a null pointer does nothing;</li>
 * <li><b>(c)</b> a test for emptiness whose whole body is one loop over the same collection,
 *     with no {@code else}: the loop does nothing for an empty collection;</li>
 * <li><b>(d)</b> in Java, a cast of a parameter or local to the type it was declared with.
 *     A cast in front of a longer expression, as in {@code (T) x.next()}, casts what the
 *     expression gives and is not found.</li>
 * </ul>
 * The fix is a patch that removes the test and keeps what it guarded, or for (d) the cast,
 * where the code is laid out so that this can be done by whole lines or within one line;
 * otherwise advice. The patch changes code, so it is checked on tokens, and in C++ compiled.
 * The idea comes from aislop (redundant coercion) and from Orlanski et al. (2026): their
 * prompts for plainer code name "extra defensive checks" and "casts to get around type
 * checking" (Appendix C.4), and their Listing 5 shows "empty checks instead of building
 * around iteration", which is form (c) here. The paper defines no patterns; those are the
 * rules of its tool, scb-check.
 */
public final class RedundantGuard implements Rule {

    private static final Info INFO = Rules.info("redundant-guard");

    @Override
    public Info info() {
        return INFO;
    }

    @Override
    public void find(Context context, SourceFile file, Sink sink) {
        List<Token> code = file.code();
        int[] match = Blocks.partners(code);
        boolean java = context.corpus().dialect() == Lexer.Dialect.JAVA;

        for (int open = 0; open < code.size(); open++) {
            if (!code.get(open).isPunct("{") || match[open] < 0) {
                continue;
            }
            List<Blocks.Span> statements = Blocks.statements(code, match, open, match[open]);
            for (int k = 0; k < statements.size(); k++) {
                Test test = test(code, match, statements.get(k));
                if (test != null) {
                    check(file, match, test, k > 0 ? statements.get(k - 1) : null, java, sink);
                }
            }
        }

        if (java) {
            for (Function fn : file.shape().functions()) {
                casts(file, fn, sink);
            }
        }
    }

    /**
     * An {@code if} without an {@code else}, by its code tokens.
     *
     * @param braced whether its body is a block, which then ends the statement
     */
    private record Test(int first, int open, int close, int body, int last, boolean braced) {
    }

    /** The test that a statement is, or null when it is none or has an else. */
    private static Test test(List<Token> code, int[] match, Blocks.Span s) {
        int open = s.first() + 1;

        if (!code.get(s.first()).isIdent("if") || !code.get(open).isPunct("(") || match[open] < 0) {
            return null;
        }

        int body = match[open] + 1;
        boolean braced = code.get(body).isPunct("{") && match[body] == s.last();
        boolean noElse = braced || !Blocks.names(code, body, s.last(), "else");

        if (noElse && body <= s.last()) {
            return new Test(s.first(), open, match[open], body, s.last(), braced);
        }

        return null;
    }

    /** Reports a test that one of the forms (a) to (c) shows to be needless. */
    private static void check(SourceFile file, int[] match, Test t, Blocks.Span before,
                              boolean java, Sink sink) {
        List<Token> code = file.code();
        String why = before == null ? null : afterNew(code, before, t.open(), t.close());
        if (why == null && !java) {
            why = guardedDelete(code, t.open(), t.close(), t.body(), t.last(), t.braced());
        }
        if (why == null && t.braced()) {
            why = emptinessBeforeLoop(code, match, t.open(), t.close(), t.body(), t.last());
        }
        if (why == null) {
            return;
        }

        int line = code.get(t.first()).line();
        List<Fix.Edit> edits = null;
        if (t.braced()) {
            edits = Edits.unwrap(file, t.first(), t.body(), t.last(), t.last());
        } else if (line == code.get(t.last()).line()) {
            edits = List.of(new Fix.Edit(code.get(t.first()).start(), code.get(t.body()).start(),
                    ""));
        }
        report(sink, new Finding(INFO.id(), file.path(), line, line, Rule.functionAt(file, line),
                1.0, why), edits, "remove the test and keep what it guards");
    }

    private static void report(Sink sink, Finding finding, List<Fix.Edit> edits, String advice) {
        if (edits == null) {
            sink.report(finding, Fix.advice(advice, ""));
        } else {
            sink.report(finding, Fix.patch(edits, advice,
                    List.of("the test has no else"),
                    List.of("that the project builds and its tests pass")));
        }
    }

    /** The name tested against null by a condition, or null: "x != null", "null != x", "x". */
    private static String testedForNull(List<Token> code, int open, int close,
            boolean bareAllowed) {
        int n = close - open - 1;

        if (n == 1 && bareAllowed && code.get(open + 1).isIdent()) {
            return code.get(open + 1).text();
        }

        if (n != 4 || !code.get(open + 2).isPunct("!") && !code.get(open + 3).isPunct("!")) {
            return null;
        }

        Token a = code.get(open + 1);
        Token b = code.get(open + 4);
        boolean ne = code.get(open + 2).isPunct("!") && code.get(open + 3).isPunct("=");

        if (!ne) {
            return null;
        }

        if (a.isIdent() && (b.isIdent("null") || b.isIdent("nullptr") || b.isIdent("NULL"))) {
            return a.text();
        }

        if (b.isIdent() && (a.isIdent("null") || a.isIdent("nullptr") || a.isIdent("NULL"))) {
            return b.text();
        }

        return null;
    }

    /** Form (a): the statement before is "x = new T(...)", and the test is "x != null". */
    private static String afterNew(List<Token> code, Blocks.Span before, int open, int close) {
        String name = testedForNull(code, open, close, false);

        if (name == null) {
            return null;
        }

        for (int k = before.first() + 1; k + 1 <= before.last(); k++) {
            if (code.get(k).isPunct("{")) {
                return null;                            // A block: what it assigns is not sure
            }
            if (code.get(k).isPunct("=")) {                // The first assignment decides

                if (code.get(k - 1).isIdent(name) && code.get(k + 1).isIdent("new")
                        && !code.get(k + 2).isPunct("(")) {
                    return name + " was assigned from new in the"
                            + " statement before, so it is not null";
                }

                return null;
            }
        }

        return null;
    }

    /** Form (b): "if (p) delete p;" or the same in braces. */
    private static String guardedDelete(List<Token> code, int open, int close, int body, int last,
                                        boolean braced) {
        String name = testedForNull(code, open, close, true);
        int first = braced ? body + 1 : body;
        int end = braced ? last - 1 : last;

        if (name == null || !code.get(first).isIdent("delete") || !code.get(end).isPunct(";")
                || !code.get(end - 1).isIdent(name)) {
            return null;
        }

        for (int k = first; k < end; k++) {
            if (code.get(k).isPunct(";")) {
                return null;                            // More than the one delete
            }
        }

        return "deleting " + name + " when it is null does nothing, so the test is not needed";
    }

    /** Form (c): "if (!xs.isEmpty()) { for (T x : xs) {...} }" and its kin. */
    private static String emptinessBeforeLoop(List<Token> code, int[] match, int open, int close,
                                              int body, int last) {
        String name = testedForElements(code, open, close);

        if (name == null || !code.get(body + 1).isIdent("for")
                || !code.get(body + 2).isPunct("(")) {
            return null;
        }

        int headClose = match[body + 2];

        if (headClose < 0 || !code.get(headClose - 1).isIdent(name)
                || !code.get(headClose - 2).isPunct(":")) {
            return null;                                // Not "for (... : xs)"
        }

        int loopEnd = code.get(headClose + 1).isPunct("{") ? match[headClose + 1] : -1;

        if (loopEnd != last - 1) {
            return null;                                // The loop is not the whole body
        }

        return "the loop over " + name + " does nothing when it is empty, so the test is not"
                + " needed";
    }

    /** The name that a condition tests for elements, as "!xs.isEmpty()" or "xs.size() > 0". */
    private static String testedForElements(List<Token> code, int open, int close) {
        int n = close - open - 1;
        Token a = code.get(open + 1);

        if (n == 6 && a.isPunct("!") && code.get(open + 2).isIdent()
                && code.get(open + 3).isPunct(".")
                && (code.get(open + 4).isIdent("isEmpty") || code.get(open + 4).isIdent("empty"))) {
            return code.get(open + 2).text();
        }

        if (n == 7 && a.isIdent() && code.get(open + 2).isPunct(".")
                && (code.get(open + 3).isIdent("size") || code.get(open + 3).isIdent("length"))
                && code.get(open + 6).isPunct(">") && code.get(open + 7).text().equals("0")) {
            return a.text();
        }

        return null;
    }

    /** Form (d): "(T) x" where x is a parameter or a local declared as T in the function. */
    private static void casts(SourceFile file, Function fn, Sink sink) {
        List<Token> code = file.code();
        Map<String, String> declared = declared(code, fn);

        for (int k = fn.bodyOpen() + 1; k + 3 < fn.bodyClose(); k++) {
            if (castsToDeclared(code, k, declared)) {
                int line = code.get(k).line();
                Finding finding = new Finding(INFO.id(), file.path(), line, line, fn.name(), 1.0,
                        code.get(k + 3).text() + " is declared as " + code.get(k + 1).text()
                                + " in this function, so the cast to that type does nothing");
                sink.report(finding, Fix.patch(List.of(new Fix.Edit(code.get(k).start(),
                                code.get(k + 3).start(), "")), "remove the cast",
                        List.of("the name is declared once in the function, with that type"),
                        List.of("that the project builds and its tests pass")));
            }
        }
    }

    /**
     * The type that each parameter and local of a function is declared with, by its last
     * name; "" for a name that is declared twice with different types.
     */
    private static Map<String, String> declared(List<Token> code, Function fn) {
        Map<String, String> declared = new HashMap<>();

        for (int k = Math.max(fn.paramsOpen(), fn.head()) + 1; k < fn.bodyClose(); k++) {
            Token t = code.get(k);
            Token type = code.get(k - 1);
            Token next = code.get(k + 1);
            boolean typed = t.isIdent() && type.isIdent()
                    && Character.isUpperCase(type.text().charAt(0))
                    && !(k >= 2 && code.get(k - 2).isPunct("."));
            boolean ends = next.isPunct("=") || next.isPunct(";") || next.isPunct(",")
                    || next.isPunct(")") || next.isPunct(":");
            if (typed && ends) {
                declared.merge(t.text(), type.text(), (old, now) -> old.equals(now) ? old : "");
            }
        }

        return declared;
    }

    /** Whether "(T) x" stands at k, x is declared as T, and the cast applies to x alone. */
    private static boolean castsToDeclared(List<Token> code, int k, Map<String, String> declared) {
        boolean cast = code.get(k).isPunct("(") && code.get(k + 1).isIdent()
                && code.get(k + 2).isPunct(")")
                && code.get(k + 3).isIdent()
                && code.get(k + 1).text().equals(declared.get(code.get(k + 3).text()));

        if (!cast) {
            return false;
        }

        Token before = code.get(k - 1);
        Token after = code.get(k + 4);
        boolean call = before.isIdent() && !before.isIdent("return") || before.isPunct(")")
                || before.isPunct("]");
        boolean goesOn = after.isPunct(".") || after.isPunct("(") || after.isPunct("[")
                || after.isPunct("::");
        return !call && !goesOn;
    }
}
