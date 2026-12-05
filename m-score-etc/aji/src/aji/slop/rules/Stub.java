package aji.slop.rules;

import aji.lex.Token;
import aji.shape.Function;
import aji.shape.SourceFile;
import aji.slop.Blocks;
import aji.slop.Edits;
import aji.slop.Finding;
import aji.slop.Fix;
import aji.slop.Rule;
import aji.slop.Rules;

import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;

/**
 * Rule 21 of PLAN-slop.md: a function that was declared and not written. Either its body is
 * one statement that throws, asserts or fails with a message that says so ("not
 * implemented", "not yet implemented", "unimplemented", "TODO"), or names a failure type
 * with {@code NotImplemented} in it; or its body is empty and holds no comment.
 *
 * <p>Exempt are tests, constructors, destructors and {@code main}. An empty body is also
 * left alone where the function overrides another ({@code @Override}, {@code override},
 * {@code virtual}), where it is the {@code default} of an interface, and where it is
 * {@code protected}: doing nothing is then an answer, as in a listener that ignores an event
 * or a step that a subclass may fill in.
 *
 * <p>The fix is a patch that deletes the function, with the comment above it, when no file
 * of the project names it, its own file included. Otherwise it is advice, a work item, with
 * the files that name the function. The patch changes code and is checked on tokens.
 *
 * <p>The idea comes from aislop (not-implemented stubs, empty function).
 */
public final class Stub implements Rule {

    /** The most files named in the advice. */
    static final int LISTED = 5;

    private static final Info INFO = Rules.info("stub");
    private static final Pattern SAYS_SO = Pattern.compile(
            "not\\s+(?:yet\\s+)?implemented|unimplemented|\\bto\\s?do\\b|\\bstub\\b",
            Pattern.CASE_INSENSITIVE);
    private static final Set<String> RAISES = Set.of("throw", "assert", "fail", "abort",
            "Q_UNIMPLEMENTED", "Q_UNREACHABLE");
    private static final Set<String> OVERRIDES = Set.of("@Override", "override", "virtual",
            "default", "protected", "abstract", "native");

    @Override
    public Info info() {
        return INFO;
    }

    @Override
    public void find(Context context, SourceFile f, Sink sink) {
        if (f.test()) {
            return;
        }
        List<Token> c = f.code();
        for (Function fn : f.shape().functions()) {
            if (fn.test() || fn.name().equals(fn.owner()) || fn.name().startsWith("~")
                    || fn.name().equals("main") || fn.name().startsWith("operator")) {
                continue;
            }
            boolean empty = fn.bodyClose() == fn.bodyOpen() + 1;
            String why;
            if (empty) {
                if (fn.marks().stream().anyMatch(OVERRIDES::contains)
                        || Blocks.commentInside(f, c.get(fn.bodyOpen()),
                        c.get(fn.bodyClose()))) {
                    continue;
                }
                why = "its body is empty and says nothing about why";
            } else if (fn.statements().size() == 1 && saysSo(c, fn.statements().get(0))) {
                why = "its body only says that it is not implemented";
            } else {
                continue;
            }
            Set<String> users = new TreeSet<>();
            int own = 0;
            for (SourceFile other : context.corpus().files()) {
                for (Token t : other.code()) {
                    if (t.isIdent(fn.name())) {
                        own += other == f ? 1 : 0;
                        if (other != f) {
                            users.add(other.path());
                        }
                    }
                }
            }
            Finding finding = new Finding(INFO.id(), f.path(), fn.fromLine(), fn.toLine(),
                    fn.name(), 1.0, why);
            Fix.Edit delete = users.isEmpty() && own == 1 ? Edits.deleteFunction(f, fn) : null;
            if (delete != null) {
                sink.report(finding, Fix.patch(List.of(delete), "delete the function; no"
                                + " file of the project names it",
                        List.of("its name stands in no other place of the project"),
                        List.of("that nothing outside the project calls it, and that the"
                                + " project builds")));
                continue;
            }
            StringBuilder advice = new StringBuilder("write the body, or delete the"
                    + " function and what calls it");
            if (!users.isEmpty()) {
                advice.append("; ").append(users.size()).append(users.size() == 1
                        ? " other file names it: " : " other files name it: ");
                advice.append(String.join(", ", users.stream().limit(LISTED).toList()));
                advice.append(users.size() > LISTED ? ", ..." : "");
            } else if (own > 1) {
                advice.append("; its own file names it ").append(own - 1)
                        .append(own == 2 ? " more time" : " more times");
            }
            sink.report(finding, Fix.advice(advice.toString(), ""));
        }
    }

    /** Whether a statement raises a failure and says that the function is not written. */
    private static boolean saysSo(List<Token> c, Function.Statement s) {
        Token first = c.get(s.first());
        if (!first.isIdent() || !RAISES.contains(first.text())) {
            return false;
        }
        for (int k = s.first(); k <= s.last(); k++) {
            Token t = c.get(k);
            if (t.kind() == Token.Kind.STRING && SAYS_SO.matcher(t.text()).find()
                    || t.isIdent() && t.text().toLowerCase(Locale.ROOT).contains("notimplemented")
                    || t.isIdent("Q_UNIMPLEMENTED")) {
                return true;
            }
        }
        return false;
    }
}
