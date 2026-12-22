package aji.slop.rules;

import aji.lex.Token;
import aji.model.Dep;
import aji.shape.SourceFile;
import aji.slop.Finding;
import aji.slop.Fix;
import aji.slop.Rule;
import aji.slop.Rules;
import aji.text.Blocks;
import aji.text.Catches;
import aji.text.Words;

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
        List<Token> code = file.code();
        int[] match = Blocks.partners(code);

        for (Catches.Clause clause : Catches.of(file)) {
            List<Blocks.Span> statements = Blocks.statements(code, match, clause.bodyOpen(),
                    clause.bodyClose());
            if (statements.isEmpty()
                    || Blocks.names(code, clause.bodyOpen(), clause.bodyClose(), "throw")) {
                continue;
            }
            Blocks.Span last = statements.get(statements.size() - 1);
            // A comment counts as a report: the author states why the default is an answer.
            boolean reports = Blocks.commentInside(file, code.get(clause.bodyOpen()),
                    code.get(clause.bodyClose()));
            for (int k = clause.bodyOpen() + 1; k < last.first(); k++) {
                reports |= code.get(k).isIdent() && code.get(k + 1).isPunct("(");     // A call
            }
            if (reports || !code.get(last.first()).isIdent("return") || last.last() <= last.first()
                    + 1
                    || !code.get(last.last()).isPunct(";")) {
                continue;
            }
            String value = file.text().substring(code.get(last.first() + 1).start(),
                    code.get(last.last() - 1).end()).replaceAll("\\s+", "");
            if (!DEFAULTS.contains(value)) {
                continue;
            }
            Set<String> users = new TreeSet<>();
            for (Dep d : context.model().deps()) {
                if (d.to().equals(file.path())) {
                    users.add(d.from());
                }
            }
            int line = code.get(clause.catchToken()).line();
            sink.report(new Finding(INFO.id(), file.path(), line,
                    code.get(clause.bodyClose()).line(),
                            Rule.functionAt(file, line), 1.0, "the catch returns " + value
                            + " and reports nothing, so the caller cannot tell a failure from an"
                            + " answer"),
                    Fix.advice("let the failure reach the caller, or return a type that carries"
                            + " it" + usedBy(users), ""));
        }
    }

    /** The files that would see a new type: their number and the names of the first. */
    private static String usedBy(Set<String> users) {
        if (users.isEmpty()) {
            return "";
        }

        return "; " + Words.counted(users.size(), "file uses", "files use") + " this file"
                + (users.size() > LISTED ? ", among them " : ": ")
                + String.join(", ", users.stream().limit(LISTED).toList());
    }
}
