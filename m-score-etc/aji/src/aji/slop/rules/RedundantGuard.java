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
 * otherwise advice. The patch changes code, so it is checked on tokens and not compiled.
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
        List<Token> c = file.code();
        int[] match = Blocks.partners(c);
        boolean java = context.corpus().dialect() == Lexer.Dialect.JAVA;
        for (int open = 0; open < c.size(); open++) {
            if (!c.get(open).isPunct("{") || match[open] < 0) {
                continue;
            }
            List<Blocks.Span> statements = Blocks.statements(c, match, open, match[open]);
            for (int k = 0; k < statements.size(); k++) {
                Blocks.Span s = statements.get(k);
                if (!c.get(s.first()).isIdent("if") || !c.get(s.first() + 1).isPunct("(")
                        || match[s.first() + 1] < 0) {
                    continue;
                }
                int condOpen = s.first() + 1;
                int condClose = match[condOpen];
                int body = condClose + 1;
                boolean braced = c.get(body).isPunct("{") && match[body] == s.last();
                boolean noElse = braced || !Blocks.names(c, body, s.last(), "else");
                if (!noElse || body > s.last()) {
                    continue;
                }
                String why = null;
                if (k > 0) {
                    why = afterNew(c, statements.get(k - 1), condOpen, condClose);
                }
                if (why == null && !java) {
                    why = guardedDelete(c, condOpen, condClose, body, s.last(), braced);
                }
                if (why == null && braced) {
                    why = emptinessBeforeLoop(c, match, condOpen, condClose, body, s.last());
                }
                if (why == null) {
                    continue;
                }
                int line = c.get(s.first()).line();
                Finding finding = new Finding(INFO.id(), file.path(), line, line,
                        Rule.functionAt(file, line), 1.0, why);
                List<Fix.Edit> edits = braced ? Blocks.unwrap(file, s.first(), body, s.last(),
                        s.last()) : c.get(s.first()).line() == c.get(s.last()).line()
                        ? List.of(new Fix.Edit(c.get(s.first()).start(), c.get(body).start(), ""))
                        : null;
                report(sink, finding, edits, "remove the test and keep what it guards");
            }
        }
        if (java) {
            for (Function fn : file.shape().functions()) {
                casts(file, fn, sink);
            }
        }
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
    private static String testedForNull(List<Token> c, int open, int close, boolean bareAllowed) {
        int n = close - open - 1;
        if (n == 1 && bareAllowed && c.get(open + 1).isIdent()) {
            return c.get(open + 1).text();
        }
        if (n != 4 || !c.get(open + 2).isPunct("!") && !c.get(open + 3).isPunct("!")) {
            return null;
        }
        Token a = c.get(open + 1);
        Token b = c.get(open + 4);
        boolean ne = c.get(open + 2).isPunct("!") && c.get(open + 3).isPunct("=");
        if (!ne) {
            return null;
        }
        if (a.isIdent() && (b.isIdent("null") || b.isIdent("nullptr") || b.isIdent("NULL"))) {
            return a.text();
        }
        return b.isIdent() && (a.isIdent("null") || a.isIdent("nullptr") || a.isIdent("NULL"))
                ? b.text() : null;
    }

    /** Form (a): the statement before is "x = new T(...)", and the test is "x != null". */
    private static String afterNew(List<Token> c, Blocks.Span before, int open, int close) {
        String name = testedForNull(c, open, close, false);
        if (name == null) {
            return null;
        }
        for (int k = before.first() + 1; k + 1 <= before.last(); k++) {
            if (c.get(k).isPunct("{")) {
                return null;                            // a block: what it assigns is not sure
            }
            if (c.get(k).isPunct("=")) {                // the first assignment decides
                return c.get(k - 1).isIdent(name) && c.get(k + 1).isIdent("new")
                        && !c.get(k + 2).isPunct("(") ? name + " was assigned from new in the"
                        + " statement before, so it is not null" : null;
            }
        }
        return null;
    }

    /** Form (b): "if (p) delete p;" or the same in braces. */
    private static String guardedDelete(List<Token> c, int open, int close, int body, int last,
                                        boolean braced) {
        String name = testedForNull(c, open, close, true);
        int first = braced ? body + 1 : body;
        int end = braced ? last - 1 : last;
        if (name == null || !c.get(first).isIdent("delete") || !c.get(end).isPunct(";")
                || !c.get(end - 1).isIdent(name)) {
            return null;
        }
        for (int k = first; k < end; k++) {
            if (c.get(k).isPunct(";")) {
                return null;                            // more than the one delete
            }
        }
        return "deleting " + name + " when it is null does nothing, so the test is not needed";
    }

    /** Form (c): "if (!xs.isEmpty()) { for (T x : xs) {...} }" and its kin. */
    private static String emptinessBeforeLoop(List<Token> c, int[] match, int open, int close,
                                              int body, int last) {
        String name = null;
        int n = close - open - 1;
        Token a = c.get(open + 1);
        if (n == 6 && a.isPunct("!") && c.get(open + 2).isIdent() && c.get(open + 3).isPunct(".")
                && (c.get(open + 4).isIdent("isEmpty") || c.get(open + 4).isIdent("empty"))) {
            name = c.get(open + 2).text();              // !xs.isEmpty()
        } else if (n == 7 && a.isIdent() && c.get(open + 2).isPunct(".")
                && (c.get(open + 3).isIdent("size") || c.get(open + 3).isIdent("length"))
                && c.get(open + 6).isPunct(">") && c.get(open + 7).text().equals("0")) {
            name = a.text();                            // xs.size() > 0
        }
        if (name == null || !c.get(body + 1).isIdent("for") || !c.get(body + 2).isPunct("(")) {
            return null;
        }
        int headClose = match[body + 2];
        if (headClose < 0 || !c.get(headClose - 1).isIdent(name)
                || !c.get(headClose - 2).isPunct(":")) {
            return null;                                // not "for (... : xs)"
        }
        int loopEnd = c.get(headClose + 1).isPunct("{") ? match[headClose + 1] : -1;
        if (loopEnd != last - 1) {
            return null;                                // the loop is not the whole body
        }
        return "the loop over " + name + " does nothing when it is empty, so the test is not"
                + " needed";
    }

    /** Form (d): "(T) x" where x is a parameter or a local declared as T in the function. */
    private static void casts(SourceFile file, Function fn, Sink sink) {
        List<Token> c = file.code();
        Map<String, String> declared = new HashMap<>();
        for (int k = Math.max(fn.paramsOpen(), fn.head()) + 1; k < fn.bodyClose(); k++) {
            Token t = c.get(k);
            Token next = c.get(k + 1);
            if (t.isIdent() && c.get(k - 1).isIdent() && Character.isUpperCase(
                    c.get(k - 1).text().charAt(0)) && (next.isPunct("=") || next.isPunct(";")
                    || next.isPunct(",") || next.isPunct(")") || next.isPunct(":"))
                    && !(k >= 2 && c.get(k - 2).isPunct("."))) {
                declared.merge(t.text(), c.get(k - 1).text(), (old, now) -> old.equals(now) ? old : "");
            }
        }
        for (int k = fn.bodyOpen() + 1; k + 3 < fn.bodyClose(); k++) {
            if (c.get(k).isPunct("(") && c.get(k + 1).isIdent() && c.get(k + 2).isPunct(")")
                    && c.get(k + 3).isIdent()
                    && c.get(k + 1).text().equals(declared.get(c.get(k + 3).text()))
                    && (!c.get(k - 1).isIdent() || c.get(k - 1).isIdent("return"))
                    && !c.get(k - 1).isPunct(")") && !c.get(k - 1).isPunct("]")
                    && !c.get(k + 4).isPunct(".") && !c.get(k + 4).isPunct("(")
                    && !c.get(k + 4).isPunct("[") && !c.get(k + 4).isPunct("::")) {
                int line = c.get(k).line();
                Finding finding = new Finding(INFO.id(), file.path(), line, line, fn.name(), 1.0,
                        c.get(k + 3).text() + " is declared as " + c.get(k + 1).text()
                                + " in this function, so the cast to that type does nothing");
                sink.report(finding, Fix.patch(List.of(new Fix.Edit(c.get(k).start(),
                                c.get(k + 3).start(), "")), "remove the cast",
                        List.of("the name is declared once in the function, with that type"),
                        List.of("that the project builds and its tests pass")));
            }
        }
    }
}
