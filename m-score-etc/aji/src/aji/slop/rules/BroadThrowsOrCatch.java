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
import java.util.Set;
import java.util.TreeSet;

/**
 * Rule 11 of PLAN-slop.md: a failure declared or caught far more broadly than the code can
 * raise. It has two forms.
 *
 * <p><b>Broad throws</b> (Java): a method that declares {@code throws Exception} or
 * {@code throws Throwable}. Exempt are {@code main}, {@code close} and {@code call}, tests,
 * and overrides, whose signature is not theirs to choose.
 *
 * <p><b>Broad catch</b>: a catch of {@code Exception}, {@code Throwable},
 * {@code std::exception} or {@code ...} whose body neither throws nor names what it caught.
 * A C++ body that takes {@code std::current_exception()} keeps the failure and is not found.
 *
 * <p>The fix is advice to narrow to the types that the code can raise. aji lists the types it
 * finds by name: those made by {@code throw new} in the code in question, and those in the
 * {@code throws} lists of the functions of the same file that it calls. The list may be
 * incomplete, and the advice says so. The condition follows the PMD rule
 * SignatureDeclareThrowsException; the idea comes from aislop.
 */
public final class BroadThrowsOrCatch implements Rule {

    private static final Info INFO = Rules.info("broad-throws-or-catch");
    private static final Set<String> BROAD = Set.of("Exception", "Throwable", "exception", "...");
    private static final Set<String> FIXED_SIGNATURE = Set.of("main", "close", "call");

    @Override
    public Info info() {
        return INFO;
    }

    @Override
    public void find(Context context, SourceFile file, Sink sink) {
        List<Token> c = file.code();
        boolean java = context.corpus().dialect() == Lexer.Dialect.JAVA;
        Map<String, Set<String>> declared = new HashMap<>();
        for (Function fn : file.shape().functions()) {
            declared.computeIfAbsent(fn.name(), k -> new TreeSet<>()).addAll(thrown(c, fn));
        }
        for (Function fn : file.shape().functions()) {
            Set<String> list = thrown(c, fn);
            if (!java || fn.paramsClose() < 0 || (!list.contains("Exception")
                    && !list.contains("Throwable")) || FIXED_SIGNATURE.contains(fn.name())
                    || fn.test() || file.test() || fn.marks().contains("@Override")) {
                continue;
            }
            Set<String> raised = raised(c, fn.bodyOpen(), fn.bodyClose(), declared);
            raised.removeAll(BROAD);
            sink.report(new Finding(INFO.id(), file.path(), fn.fromLine(), fn.fromLine(), fn.name(),
                            1.0, "it declares that it throws " + (list.contains("Exception")
                            ? "Exception" : "Throwable") + ", which tells a caller nothing"),
                    Fix.advice(narrow(raised, "declare"), ""));
        }
        for (Blocks.Clause clause : Blocks.catches(file)) {
            boolean broad = clause.types().stream().anyMatch(BROAD::contains);
            boolean used = Blocks.names(c, clause.bodyOpen(), clause.bodyClose(), "throw")
                    || Blocks.names(c, clause.bodyOpen(), clause.bodyClose(), "current_exception")
                    || Blocks.names(c, clause.bodyOpen(), clause.bodyClose(), "rethrow_exception")
                    || (!clause.variable().isEmpty() && Blocks.names(c, clause.bodyOpen(),
                    clause.bodyClose(), clause.variable()));
            if (!broad || used) {
                continue;
            }
            Set<String> raised = clause.tryOpen() < 0 ? new TreeSet<>()
                    : raised(c, clause.tryOpen(), clause.tryClose(), declared);
            raised.removeAll(BROAD);
            int line = c.get(clause.catchToken()).line();
            sink.report(new Finding(INFO.id(), file.path(), line, c.get(clause.bodyClose()).line(),
                            Rule.functionAt(file, line), 1.0, "it catches "
                            + String.join(", ", clause.types()) + ", and its body neither throws"
                            + " nor names what it caught"),
                    Fix.advice(narrow(raised, "catch"), ""));
        }
    }

    private static String narrow(Set<String> raised, String verb) {
        return verb + " the failures that the code can raise"
                + (raised.isEmpty() ? "; aji found none by name in this file"
                : ": by name, aji found " + String.join(", ", raised))
                + " (the list may be incomplete)";
    }

    /** The types in a function's throws list, by their last names. */
    private static Set<String> thrown(List<Token> c, Function fn) {
        Set<String> out = new TreeSet<>();
        boolean in = false;
        for (int k = Math.max(fn.paramsClose(), fn.nameToken()) + 1; k < fn.bodyOpen(); k++) {
            Token t = c.get(k);
            in |= t.isIdent("throws");
            if (in && t.isIdent() && !t.isIdent("throws") && !c.get(k + 1).isPunct(".")) {
                out.add(t.text());
            }
        }
        return out;
    }

    /**
     * The types that the tokens between two braces can raise, as far as names show: those made
     * by {@code throw new}, and the throws lists of the functions of this file that are called.
     */
    private static Set<String> raised(List<Token> c, int open, int close,
                                      Map<String, Set<String>> declared) {
        Set<String> out = new TreeSet<>();
        for (int k = open + 1; k < close; k++) {
            Token t = c.get(k);
            if (t.isIdent("throw") && c.get(k + 1).isIdent("new")) {
                int name = k + 2;
                while (name + 2 < close && c.get(name + 1).isPunct(".")) {
                    name += 2;
                }
                if (c.get(name).isIdent()) {
                    out.add(c.get(name).text());
                }
            } else if (t.isIdent() && c.get(k + 1).isPunct("(") && declared.containsKey(t.text())) {
                out.addAll(declared.get(t.text()));
            }
        }
        return out;
    }
}
