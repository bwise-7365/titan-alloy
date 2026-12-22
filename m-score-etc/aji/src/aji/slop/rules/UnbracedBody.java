package aji.slop.rules;

import aji.lex.Token;
import aji.shape.Function;
import aji.shape.SourceFile;
import aji.slop.Finding;
import aji.slop.Fix;
import aji.slop.Rule;
import aji.slop.Rules;
import aji.slop.edits.Edits;
import aji.style.Feature;
import aji.style.Tally;
import aji.text.Blocks;
import aji.text.Words;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Rule 28, item C7 of PLAN-slop.md: a body of {@code if}, {@code else}, {@code for},
 * {@code while} or {@code do} that is one statement without braces. An {@code else if} is no
 * such body, and neither is an empty one ({@code while (next());}).
 *
 * <p>The rule is a matter of the author's style and runs only where the baseline shows the
 * habit: at least half of the baseline's bodies stand in braces (README Section 14). The
 * option {@code always="true"} makes it run without a baseline.
 *
 * <p>One finding covers a whole statement with everything under it: an {@code if} with its
 * chain of {@code else}, and a body that is itself a statement without braces. The patch puts
 * every such body in braces, laid out in the author's way:
 *
 * <ul>
 * <li>A body of one word on the line of its head stays on that line:
 * {@code if (c) { return; }}. One word is {@code return;}, {@code break;},
 * {@code continue;}.</li>
 * <li>Any other body gets a line of its own, one step in from its head, with the opening
 * brace behind the head and the closing brace on a new line under the head.</li>
 * <li>An {@code else} that stood on the line of the body goes behind the closing brace
 * ({@code } else {}) where the baseline writes it so in half of the cases or more, and
 * otherwise on a line of its own. An {@code else} that has its own line keeps it.</li>
 * </ul>
 *
 * <p>The braces enclose exactly the statement that was the body, so the meaning is the same;
 * the patch changes code tokens and is checked on tokens.
 */
public final class UnbracedBody implements Rule {

    private static final Info INFO = Rules.info("unbraced-body");
    private static final Set<String> HEADS = Set.of("if", "for", "while", "do");

    @Override
    public Info info() {
        return INFO;
    }

    @Override
    public void find(Context context, SourceFile file, Sink sink) {
        if (!Rule.habit(context, INFO.id(), Feature.BRACED_BODIES)) {
            return;
        }

        Tally b = context.baseline();
        boolean cuddled = b != null && b.base(Feature.CUDDLED_ELSE) >= 30
                && b.hits(Feature.CUDDLED_ELSE) / b.base(Feature.CUDDLED_ELSE) >= Rule.HABIT;
        List<Token> code = file.code();
        int[] match = Blocks.partners(code);
        Set<Integer> handled = new HashSet<>();

        for (Function fn : file.shape().functions()) {
            String unit = unit(file, fn);
            for (int k = fn.bodyOpen() + 1; k < fn.bodyClose(); k++) {
                Token t = code.get(k);
                if (!t.isIdent() || !HEADS.contains(t.text()) || handled.contains(k)) {
                    continue;
                }
                Braces braces = new Braces(file, match, handled, unit, cuddled);
                int end = braces.statement(k, Edits.indent(file, t.line()));
                if (end < 0 || braces.bodies == 0 || directive(code, k, end)) {
                    continue;
                }
                int count = braces.bodies;
                String bodies = count == 1 ? "the body" : "each body";
                sink.report(new Finding(INFO.id(), file.path(), t.line(), code.get(end).endLine(),
                                fn.name(), 1.0, Words.counted(count, "body stands",
                                "bodies stand") + " without braces"),
                        Fix.patch(braces.edits(), "put " + bodies + " in braces, as the author's"
                                        + " own code does",
                                List.of("the braces enclose exactly the one statement that was"
                                        + " the body, so the meaning is the same"),
                                List.of("that the project builds and its tests pass")));
            }
        }
    }

    private static boolean directive(List<Token> code, int from, int to) {
        for (int k = from; k <= to; k++) {
            if (code.get(k).kind() == Token.Kind.DIRECTIVE) {
                return true;
            }
        }

        return false;
    }

    /** One step of indentation, as the function has it; four blanks where it shows none. */
    private static String unit(SourceFile file, Function fn) {
        List<Token> code = file.code();
        String outer = Edits.indent(file, code.get(fn.head()).line());
        String inner = Edits.indent(file, code.get(fn.bodyOpen() + 1).line());
        boolean shown = code.get(fn.bodyOpen() + 1).line() > code.get(fn.bodyOpen()).line()
                && inner.startsWith(outer) && inner.length() > outer.length();
        return shown ? inner.substring(outer.length()) : "    ";
    }

    /** The braces that one statement lacks, with everything under it. */
    private static final class Braces {
        private final SourceFile f;
        private final List<Token> c;
        private final int[] match;
        private final Set<Integer> handled;
        private final String unit;
        private final boolean cuddled;
        private final String eol;
        private final List<Fix.Edit> changes = new ArrayList<>();
        private int bodies;

        Braces(SourceFile file, int[] match, Set<Integer> handled, String unit, boolean cuddled) {
            this.f = file;
            this.c = file.code();
            this.match = match;
            this.handled = handled;
            this.unit = unit;
            this.cuddled = cuddled;
            this.eol = Edits.eol(file);
        }

        /** The changes as edits; those that put text in at one place become one edit. */
        List<Fix.Edit> edits() {
            List<Fix.Edit> out = new ArrayList<>();

            for (Fix.Edit edit : changes) {
                Fix.Edit last = out.isEmpty() ? null : out.get(out.size() - 1);
                boolean same = last != null && edit.start() == edit.end()
                        && last.start() == last.end()
                        && last.start() == edit.start();
                if (same) {
                    out.set(out.size() - 1, new Fix.Edit(edit.start(), edit.end(),
                            last.replacement() + edit.replacement()));
                } else {
                    out.add(edit);
                }
            }

            return out;
        }

        /**
         * Reads the statement that the keyword at k begins.
         *
         * @param at the indentation at which the keyword stands once the patch is applied
         * @return the last token of the statement, or -1 when it cannot be read
         */
        int statement(int k, String at) {
            handled.add(k);
            Token t = c.get(k);
            int body = k + 1;

            if (!t.isIdent("do")) {
                int open = c.get(k + 1).isIdent("constexpr") ? k + 2 : k + 1;
                if (!c.get(open).isPunct("(") || match[open] < 0) {
                    return -1;
                }
                body = match[open] + 1;
            }

            int end = body(k, body, at);

            if (end < 0 || end + 2 >= c.size()) {
                return -1;
            }

            if (t.isIdent("do")) {
                if (!c.get(end + 1).isIdent("while") || match[end + 2] < 0) {
                    return -1;
                }
                handled.add(end + 1);
                return match[end + 2] + 1;
            }

            if (t.isIdent("if") && c.get(end + 1).isIdent("else")) {
                if (c.get(end + 2).isIdent("if")) {
                    return statement(end + 2, at);
                }

                return body(end + 1, end + 2, at);
            }

            return end;
        }

        /**
         * Reads the body that begins at {@code body} and belongs to the keyword at
         * {@code head}, and collects its braces when it has none.
         *
         * @return the last token of the body, or -1
         */
        private int body(int head, int body, String at) {
            Token b = c.get(body);
            if (b.isPunct("{")) {
                return match[body];
            }
            if (b.isPunct(";")) {
                return body;                            // An empty body
            }
            int end = Blocks.statementEnd(c, match, body);
            if (end < 0 || b.isPunct("[") || b.kind() == Token.Kind.DIRECTIVE) {
                return -1;
            }
            Token before = c.get(body - 1);
            Token last = c.get(end);
            Token next = end + 1 < c.size() ? c.get(end + 1) : null;
            boolean under = b.isIdent() && HEADS.contains(b.text());
            boolean sameLine = b.line() == before.endLine();
            boolean alone = next == null || next.line() > last.endLine();
            boolean joins = !alone && continues(next, head);
            boolean word = end == body + 1 && b.isIdent();
            bodies++;
            if (sameLine && (word || !alone && !joins)) {       // It stays on the line
                if (under) {
                    return -1;
                }
                changes.add(new Fix.Edit(before.end(), before.end(), " {"));
                changes.add(new Fix.Edit(last.end(), last.end(), " }"));
                return end;
            }

            String inner = Edits.indent(f, b.line());
            Fix.Edit opening = new Fix.Edit(before.end(), before.end(), " {");

            if (sameLine) {
                inner = at + unit;
                opening = new Fix.Edit(before.end(), b.start(), " {" + eol + inner);
            }

            changes.add(opening);
            if (under && statement(body, inner) != end) {
                return -1;
            }
            changes.add(closing(last, next, alone, joins, at));
            return end;
        }

        /** Whether a token goes on with the statement whose keyword stands at {@code head}. */
        private boolean continues(Token next, int head) {
            return next.isIdent("else") || next.isIdent("while") && c.get(head).isIdent("do");
        }

        /**
         * The brace that closes a body on a line of its own: behind the line of the body's
         * last token, before the {@code else} or {@code while} that goes on with the
         * statement, or, where other code follows on the line, behind the last token.
         */
        private Fix.Edit closing(Token last, Token next, boolean alone, boolean joins,
                                 String at) {
            if (alone) {
                int stop = Edits.endOfLine(f, last.endLine());
                return new Fix.Edit(stop, stop, eol + at + "}");
            }

            if (joins) {
                boolean behind = next.isIdent("while") || cuddled;
                return new Fix.Edit(last.end(), next.start(), eol + at + "}"
                        + (behind ? " " : eol + at));
            }

            return new Fix.Edit(last.end(), last.end(), " }");
        }
    }
}
