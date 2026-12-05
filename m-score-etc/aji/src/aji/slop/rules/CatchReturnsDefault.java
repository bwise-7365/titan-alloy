package aji.slop.rules;

import aji.lex.Token;
import aji.model.Dep;
import aji.shape.SourceFile;
import aji.slop.Blocks;
import aji.slop.Finding;
import aji.slop.Fix;
import aji.slop.Rule;
import aji.slop.Rules;

import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/**
 * Rule 9 of PLAN-slop.md: a catch block that turns a failure into an ordinary value. Its body
 * has no throw, calls nothing, and ends by returning {@code null}, {@code false}, {@code 0},
 * {@code -1}, an empty string or collection, {@code Optional.empty()}, {@code {}} or
 * {@code nullptr}. The caller cannot tell the failure from a real answer. A body that calls
 * something before it returns may be reporting or handling the failure, and a body that holds
 * a comment is taken to say why the default is right; neither is found.
 *
 * <p>The fix is advice: let the failure reach the caller, or return a type that carries it.
 * The advice lists files that use this one, since they are where the default arrives. The
 * idea comes from aislop (hidden fallback).
 */
public final class CatchReturnsDefault implements Rule {

    private static final Info INFO = Rules.info("catch-returns-default");
    private static final Set<String> DEFAULTS = Set.of("null", "false", "0", "-1", "\"\"", "0.0",
            "Optional.empty()", "Collections.emptyList()", "Collections.emptyMap()",
            "Collections.emptySet()", "List.of()", "Map.of()", "Set.of()", "{}", "nullptr",
            "NULL", "std::nullopt", "newArrayList<>()", "newHashMap<>()", "std::string()");

    /** The most files named in the advice. */
    static final int LISTED = 5;

    @Override
    public Info info() {
        return INFO;
    }

    @Override
    public void find(Context context, SourceFile file, Sink sink) {
        List<Token> c = file.code();
        int[] match = Blocks.partners(c);
        for (Blocks.Clause clause : Blocks.catches(file)) {
            List<Blocks.Span> statements = Blocks.statements(c, match, clause.bodyOpen(),
                    clause.bodyClose());
            if (statements.isEmpty()
                    || Blocks.names(c, clause.bodyOpen(), clause.bodyClose(), "throw")) {
                continue;
            }
            Blocks.Span last = statements.get(statements.size() - 1);
            boolean reports = Blocks.commentInside(file, c.get(clause.bodyOpen()),
                    c.get(clause.bodyClose()));
            for (int k = clause.bodyOpen() + 1; k < last.first(); k++) {
                reports |= c.get(k).isIdent() && c.get(k + 1).isPunct("(");     // a call
            }
            if (reports || !c.get(last.first()).isIdent("return") || last.last() <= last.first() + 1
                    || !c.get(last.last()).isPunct(";")) {
                continue;
            }
            String value = file.text().substring(c.get(last.first() + 1).start(),
                    c.get(last.last() - 1).end()).replaceAll("\\s+", "");
            if (!DEFAULTS.contains(value)) {
                continue;
            }
            Set<String> users = new TreeSet<>();
            for (Dep d : context.model().deps()) {
                if (d.to().equals(file.path())) {
                    users.add(d.from());
                }
            }
            List<String> named = users.stream().limit(LISTED).toList();
            int line = c.get(clause.catchToken()).line();
            sink.report(new Finding(INFO.id(), file.path(), line, c.get(clause.bodyClose()).line(),
                            Rule.functionAt(file, line), 1.0, "the catch returns " + value
                            + " and reports nothing, so the caller cannot tell a failure from an"
                            + " answer"),
                    Fix.advice("let the failure reach the caller, or return a type that carries"
                            + " it" + (users.isEmpty() ? "" : "; " + users.size() + (users.size() == 1
                            ? " file uses" : " files use") + " this file" + (users.size() > LISTED
                            ? ", among them " : ": ") + String.join(", ", named)), ""));
        }
    }
}
