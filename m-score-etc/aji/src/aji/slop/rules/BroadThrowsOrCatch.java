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
import aji.text.Catches;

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
        List<Token> code = file.code();
        boolean java = context.corpus().dialect() == Lexer.Dialect.JAVA;

        // What the functions of the file declare tells what a call of them can raise.
        Map<String, Set<String>> declared = new HashMap<>();

        for (Function fn : file.shape().functions()) {
            declared.computeIfAbsent(fn.name(), k -> new TreeSet<>()).addAll(thrown(code, fn));
        }

        for (Function fn : file.shape().functions()) {
            Set<String> list = thrown(code, fn);
            if (!java || fn.paramsClose() < 0 || (!list.contains("Exception")
                    && !list.contains("Throwable")) || FIXED_SIGNATURE.contains(fn.name())
                    || fn.test() || file.test() || fn.marks().contains("@Override")) {
                continue;
            }
            Set<String> raised = raised(code, fn.bodyOpen(), fn.bodyClose(), declared);
            raised.removeAll(BROAD);
            String broad = list.contains("Exception") ? "Exception" : "Throwable";
            sink.report(new Finding(INFO.id(), file.path(), fn.fromLine(), fn.fromLine(), fn.name(),
                            1.0, "it declares that it throws " + broad
                            + ", which tells a caller nothing"),
                    Fix.advice(narrow(raised, "declare"), ""));
        }

        for (Catches.Clause clause : Catches.of(file)) {
            boolean broad = clause.types().stream().anyMatch(BROAD::contains);
            boolean used = Blocks.names(code, clause.bodyOpen(), clause.bodyClose(), "throw")
                    || Blocks.names(code, clause.bodyOpen(), clause.bodyClose(),
                    "current_exception")
                    || Blocks.names(code, clause.bodyOpen(), clause.bodyClose(),
                    "rethrow_exception")
                    || (!clause.variable().isEmpty() && Blocks.names(code, clause.bodyOpen(),
                    clause.bodyClose(), clause.variable()));
            if (!broad || used) {
                continue;
            }
            Set<String> raised;

            if (clause.tryOpen() < 0) {
                raised = new TreeSet<>();
            } else {
                raised = raised(code, clause.tryOpen(), clause.tryClose(), declared);
            }

            raised.removeAll(BROAD);
            int line = code.get(clause.catchToken()).line();
            sink.report(new Finding(INFO.id(), file.path(), line,
                    code.get(clause.bodyClose()).line(),
                            Rule.functionAt(file, line), 1.0, "it catches "
                            + String.join(", ", clause.types()) + ", and its body neither throws"
                            + " nor names what it caught"),
                    Fix.advice(narrow(raised, "catch"), ""));
        }
    }

    private static String narrow(Set<String> raised, String verb) {
        String found = "; aji found none by name in this file";

        if (!raised.isEmpty()) {
            found = ": by name, aji found " + String.join(", ", raised);
        }

        return verb + " the failures that the code can raise" + found
                + " (the list may be incomplete)";
    }

    /** The types in a function's throws list, by their last names. */
    private static Set<String> thrown(List<Token> code, Function fn) {
        Set<String> out = new TreeSet<>();
        boolean in = false;

        for (int k = Math.max(fn.paramsClose(), fn.nameToken()) + 1; k < fn.bodyOpen(); k++) {
            Token t = code.get(k);
            in |= t.isIdent("throws");
            if (in && t.isIdent() && !t.isIdent("throws") && !code.get(k + 1).isPunct(".")) {
                out.add(t.text());
            }
        }

        return out;
    }

    /**
     * The types that the tokens between two braces can raise, as far as names show: those made
     * by {@code throw new}, and the throws lists of the functions of this file that are called.
     */
    private static Set<String> raised(List<Token> code, int open, int close,
                                      Map<String, Set<String>> declared) {
        Set<String> out = new TreeSet<>();

        for (int k = open + 1; k < close; k++) {
            Token t = code.get(k);
            if (t.isIdent("throw") && code.get(k + 1).isIdent("new")) {
                int name = k + 2;
                while (name + 2 < close && code.get(name + 1).isPunct(".")) {
                    name += 2;
                }
                if (code.get(name).isIdent()) {
                    out.add(code.get(name).text());
                }
            } else if (t.isIdent() && code.get(k + 1).isPunct("(")
                    && declared.containsKey(t.text())) {
                out.addAll(declared.get(t.text()));
            }
        }

        return out;
    }
}
