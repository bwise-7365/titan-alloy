package aji.slop.rules;

import aji.lex.Token;
import aji.shape.Function;
import aji.shape.SourceFile;
import aji.slop.Finding;
import aji.slop.Fix;
import aji.slop.Rule;
import aji.slop.Rules;
import aji.slop.edits.Edits;

import java.util.List;
import java.util.Set;

/**
 * Rule 14 of PLAN-slop.md: a local variable that is declared with a value and returned in the
 * next statement, as the last two statements of a function, and named nowhere else:
 * {@code T x = expr; return x;}.
 *
 * <p>Exempt is a declaration whose type differs from the function's return type, where a
 * conversion is meant. A declaration with {@code var} or {@code auto} has no type of its own
 * to compare and is not exempt.
 *
 * <p>The fix is a patch: {@code return expr;}. It changes code, so it is checked on tokens, and
 * in C++ compiled. The idea comes from aislop and from Orlanski et al. (2026): the prompts
 * with which they ask an agent for plainer code name "variables that are only used a single
 * time after declaration" (Appendix C.4), and their Listing 5 shows "single-use variables".
 */
public final class LocalReturnedAtOnce implements Rule {

    private static final Info INFO = Rules.info("local-returned-at-once");
    private static final Set<String> NOT_OF_THE_TYPE = Set.of("public", "private", "protected",
            "static", "final", "synchronized", "inline", "virtual", "constexpr", "abstract",
            "default", "native", "explicit", "friend", "extern");

    @Override
    public Info info() {
        return INFO;
    }

    @Override
    public void find(Context context, SourceFile file, Sink sink) {
        List<Token> code = file.code();

        for (Function fn : file.shape().functions()) {
            List<Function.Statement> statements = fn.statements();
            if (statements.size() < 2) {
                continue;
            }
            Function.Statement declaration = statements.get(statements.size() - 2);
            Function.Statement last = statements.get(statements.size() - 1);
            int equals = returnsLocal(code, declaration, last);
            if (equals >= 0 && onlyUse(code, fn, declaration, equals)) {
                report(file, fn, declaration, last, equals, sink);
            }
        }
    }

    /**
     * Where two statements read {@code T name = expr;} and {@code return name;}, the code
     * token of the {@code =}; else -1.
     */
    private static int returnsLocal(List<Token> code, Function.Statement declaration,
                                    Function.Statement last) {
        if (last.last() - last.first() != 2 || !code.get(last.first()).isIdent("return")
                || !code.get(last.first() + 1).isIdent() || !code.get(last.last()).isPunct(";")) {
            return -1;
        }

        String name = code.get(last.first() + 1).text();
        int equals = -1;

        for (int k = declaration.first() + 1; k < declaration.last() && equals < 0; k++) {
            if (code.get(k).isPunct("=")) {
                equals = k;
            }
        }

        boolean declares = equals >= declaration.first() + 2 && code.get(equals - 1).isIdent(name)
                && !code.get(equals + 1).isPunct("=") && code.get(declaration.last()).isPunct(";");
        return declares ? equals : -1;
    }

    /** Whether the function names the local nowhere else and returns a value of its type. */
    private static boolean onlyUse(List<Token> code, Function fn, Function.Statement declaration,
                                   int equals) {
        String name = code.get(equals - 1).text();
        int uses = 0;

        for (int k = fn.bodyOpen(); k <= fn.bodyClose(); k++) {
            uses += code.get(k).isIdent(name) ? 1 : 0;
        }

        String declared = type(code, declaration.first(), equals - 2);
        boolean inferred = declared.equals("var") || declared.equals("auto");
        return uses == 2 && !declared.isEmpty()
                && (inferred || declared.equals(returnType(code, fn)));
    }

    private static void report(SourceFile file, Function fn, Function.Statement declaration,
                               Function.Statement last, int equals, Sink sink) {
        List<Token> code = file.code();
        String name = code.get(equals - 1).text();
        Fix.Edit head = new Fix.Edit(code.get(declaration.first()).start(),
                code.get(equals + 1).start(), "return ");
        boolean ownLine = code.get(last.first() - 1).endLine() < last.fromLine()
                && (last.last() + 1 >= code.size() || code.get(last.last()
                + 1).line() > last.toLine());
        Fix.Edit tail;

        if (ownLine) {
            tail = Edits.deleteLines(file, last.fromLine(), last.toLine());
        } else {
            tail = new Fix.Edit(code.get(last.first()).start(), code.get(last.last()).end(), "");
        }

        sink.report(new Finding(INFO.id(), file.path(), declaration.fromLine(), last.toLine(),
                        fn.name(), 1.0, name + " is declared and returned in the next"
                        + " statement, and named nowhere else"),
                Fix.patch(List.of(head, tail), "return the expression itself",
                        List.of("the name occurs twice in the function",
                                "its declared type is the function's return type"),
                        List.of("that the project builds and its tests pass")));
    }

    /** The tokens of a type as one text, without the words that are no part of it. */
    private static String type(List<Token> code, int first, int last) {
        StringBuilder b = new StringBuilder();

        for (int k = first; k <= last; k++) {
            Token t = code.get(k);
            if (t.isPunct("@")) {
                k++;                                    // An annotation's name
            } else if (!(t.isIdent() && NOT_OF_THE_TYPE.contains(t.text()))) {
                b.append(t.text());
            }
        }

        return b.toString();
    }

    /** The return type of a function: what stands before its name, less its owner. */
    private static String returnType(List<Token> code, Function fn) {
        int end = fn.nameToken() - 1;
        while (end - 1 >= fn.head() && code.get(end).isPunct("::")) {
            end -= 2;                                   // "Owner::" before the name
        }
        return type(code, fn.head(), end);
    }
}
