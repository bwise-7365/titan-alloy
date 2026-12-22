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

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Rule 22 of PLAN-slop.md: what a file declares for itself and never names again.
 *
 * <ul>
 * <li>A function that only its own file can call, and whose name stands nowhere else in the
 * file, comments and strings included: in Java a {@code private} method; in C++, outside a
 * header, a {@code static} function or one in an anonymous namespace. Exempt: a method with
 * an annotation, a constructor, and the private methods that Java serialization calls by
 * name.</li>
 * <li>A Java import whose last name stands in no code and no comment of the file. An import
 * of everything in a package ({@code .*}) is not read.</li>
 * <li>An import or an {@code #include} that the file has already. Only headers count
 * ({@code .h}, {@code .hpp} and the like, or a name in angle brackets), since a file of
 * another kind may be included twice on purpose; and no {@code #if} or {@code #else} may
 * stand between the two.</li>
 * </ul>
 *
 * <p>The fix is a patch that deletes the lines. Deleting an import takes a dependency out of
 * the model, which is its purpose. The patch for a function changes code and is checked on
 * tokens.
 *
 * <p>The idea comes from aislop (unused declaration, unused import).
 */
public final class UnusedFunctionOrImport implements Rule {

    private static final Info INFO = Rules.info("unused-function-or-import");
    private static final Set<String> CALLED_BY_NAME = Set.of("readObject", "writeObject",
            "readResolve", "writeReplace", "readObjectNoData", "finalize");
    private static final Pattern HEADER = Pattern.compile(
            "#\\s*include\\s*(<[^>]+>|\"[^\"]+\\.(?:h|hh|hpp|hxx)\")");
    private static final Pattern CONDITION = Pattern.compile("#\\s*(?:if|else|elif|endif)");

    @Override
    public Info info() {
        return INFO;
    }

    @Override
    public void find(Context context, SourceFile file, Sink sink) {
        boolean java = context.corpus().dialect() == Lexer.Dialect.JAVA;
        functions(file, java, sink);

        if (java) {
            imports(file, sink);
        } else {
            includes(file, sink);
        }
    }

    private static void functions(SourceFile file, boolean java, Sink sink) {
        List<Token> code = file.code();
        boolean header = file.path().matches(".*\\.(?:h|hh|hpp|hxx)");
        int[] match = Blocks.partners(code);

        for (Function fn : file.shape().functions()) {
            boolean own;
            if (java) {
                own = fn.marks().contains("private") && !fn.name().equals(fn.owner())
                        && fn.marks().stream().noneMatch(m -> m.startsWith("@"))
                        && !CALLED_BY_NAME.contains(fn.name());
            } else {
                own = !header && fn.owner().isEmpty() && !fn.name().equals("main")
                        && (fn.marks().contains("static") || anonymous(code, match, fn.head()));
            }
            if (!own || fn.test() || Blocks.names(code, fn.head(), fn.bodyOpen(), "operator")) {
                continue;                               // An operator is called by its sign
            }
            // The text is searched, comments and strings included, since a name in either may be
            // how the function is called.
            Matcher m = Pattern.compile("(?<![A-Za-z0-9_$])" + Pattern.quote(fn.name())
                    + "(?![A-Za-z0-9_$])").matcher(file.text());
            int named = 0;
            while (m.find()) {
                named++;
            }
            Fix.Edit delete = named == 1 ? Edits.deleteFunction(file, fn) : null;
            if (named != 1) {
                continue;
            }
            Finding finding = new Finding(INFO.id(), file.path(), fn.fromLine(), fn.toLine(),
                    fn.name(), 1.0, "only this file can call it, and the file names it nowhere"
                    + " else");

            if (delete == null) {
                sink.report(finding, Fix.advice("delete the function", ""));
            } else {
                sink.report(finding, Fix.patch(List.of(delete), "delete the function",
                        List.of("its name stands once in the file, comments and strings included"),
                        List.of("that it is not called by a name made at run time, and that the"
                                + " project builds")));
            }
        }
    }

    /** Whether a token stands inside a namespace that has no name. */
    private static boolean anonymous(List<Token> code, int[] match, int at) {
        for (int k = 0; k + 1 < at; k++) {
            if (code.get(k).isIdent("namespace") && code.get(k + 1).isPunct("{")
                    && match[k + 1] > at) {
                return true;
            }
        }

        return false;
    }

    private static void imports(SourceFile file, Sink sink) {
        List<Token> code = file.code();
        Map<String, Integer> seen = new HashMap<>();
        List<int[]> statements = new ArrayList<>();         // First and last token of each
        int k = 0;

        for (; k < code.size() && !code.get(k).isPunct("{"); k++) {
            if (!code.get(k).isIdent("import")) {
                continue;
            }
            int end = k;
            while (end < code.size() && !code.get(end).isPunct(";")) {
                end++;
            }
            if (end < code.size()) {
                statements.add(new int[] {k, end});
            }
            k = end;
        }

        for (int[] s : statements) {
            String text = Blocks.text(code, s[0], s[1]);
            Token last = code.get(s[1] - 1);
            int line = code.get(s[0]).line();
            String why = null;
            if (seen.putIfAbsent(text, line) != null) {
                why = "the file has this import already, at line " + seen.get(text);
            } else if (last.isIdent() && !named(file, last.text(), statements)) {
                why = "the file names " + last.text() + " in no code and no comment";
            }
            if (why == null) {
                continue;
            }
            Finding finding = new Finding(INFO.id(), file.path(), line, code.get(s[1]).line(), "",
                    1.0, why);

            if (Edits.wholeLines(file, s[0], s[1])) {
                sink.report(finding, Fix.patch(
                        List.of(Edits.deleteLines(file, line, code.get(s[1]).line())),
                        "delete the import", List.of("the name stands nowhere else in the file"),
                        List.of("that the project builds")).changingDependencies());
            } else {
                sink.report(finding, Fix.advice("delete the import", ""));
            }
        }
    }

    /** Whether a name stands in the code outside the imports, or in a comment of the file. */
    private static boolean named(SourceFile file, String name, List<int[]> imports) {
        List<Token> code = file.code();
        int next = 0;

        for (int k = 0; k < code.size(); k++) {
            if (next < imports.size() && k == imports.get(next)[0]) {
                k = imports.get(next++)[1];
            } else if (code.get(k).isIdent(name)) {
                return true;
            }
        }

        Pattern word = Pattern.compile("(?<![A-Za-z0-9_$])" + Pattern.quote(name)
                + "(?![A-Za-z0-9_$])");

        for (Token t : file.tokens()) {
            if (t.isComment() && word.matcher(t.text()).find()) {
                return true;
            }
        }

        return false;
    }

    private static void includes(SourceFile file, Sink sink) {
        Map<String, Integer> seen = new HashMap<>();

        for (Token t : file.code()) {
            if (t.kind() != Token.Kind.DIRECTIVE) {
                continue;
            }
            if (CONDITION.matcher(t.text()).lookingAt()) {
                seen.clear();                           // Another branch may include it again
                continue;
            }
            Matcher m = HEADER.matcher(t.text());
            if (!m.lookingAt()) {
                continue;
            }
            Integer first = seen.putIfAbsent(m.group(1), t.line());
            if (first == null) {
                continue;
            }
            sink.report(new Finding(INFO.id(), file.path(), t.line(), t.endLine(), "", 1.0,
                            "the file includes " + m.group(1) + " already, at line " + first),
                    Fix.patch(List.of(Edits.deleteLines(file, t.line(), t.endLine())),
                            "delete the second include",
                            List.of("the same header is included above, with no condition"
                                    + " between the two"),
                            List.of("that the project builds")));
        }
    }
}
