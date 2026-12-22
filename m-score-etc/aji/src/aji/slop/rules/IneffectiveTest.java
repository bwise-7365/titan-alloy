package aji.slop.rules;

import aji.lex.Token;
import aji.measure.Move;
import aji.model.Dep;
import aji.shape.Function;
import aji.shape.SourceFile;
import aji.slop.Finding;
import aji.slop.Fix;
import aji.slop.Rule;
import aji.slop.Rules;
import aji.slop.edits.Edits;
import aji.text.Blocks;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Rule 25 of PLAN-slop.md: a test that cannot fail for the reason it was written.
 *
 * <ul>
 * <li>A test function that calls no assertion, and no function of its own file that holds
 * one. A call is taken for an assertion by its name: it begins with {@code assert},
 * {@code expect}, {@code verify}, {@code check}, {@code require}, {@code ensure},
 * {@code fail} or {@code succeed}, in any case, which covers JUnit, AssertJ, Mockito,
 * GoogleTest, Catch2 and Boost.Test. A function of the file counts as called when the test
 * names it, since a test may hand it to a runner. A test declared to expect a failure
 * ({@code @Test(expected = ...)}) is left alone, and so is one that is switched off
 * ({@code DISABLED_}, {@code @Disabled}, {@code @Ignore}). The fix names the production files that
 * the test file depends on, the most used first, as the places an assertion should speak of.</li>
 * <li>An assertion of a test framework whose arguments are all literals, such as
 * {@code assertTrue(true)} or {@code EXPECT_EQ(1, 1)}, and which therefore always holds. One
 * that never holds, such as {@code assertTrue("nothing was thrown", false)}, fails on
 * purpose and is left alone. A function of the project that asserts is not read so, since
 * it works with what it is given. The fix is a patch that deletes the
 * assertion, where it has its lines to itself.</li>
 * </ul>
 *
 * <p>aji does not run the tests. Descartes (Vera-Pérez et al.) finds the same weakness by
 * changing the code and running them; the names of the two kinds come from tsDetect
 * (Empty Test, Redundant Assertion) and from aislop (tautological test).
 */
public final class IneffectiveTest implements Rule {

    private static final Info INFO = Rules.info("ineffective-test");
    private static final Pattern ASSERTS = Pattern.compile(
            "(?:boost_)?(?:assert|expect|verify|check|require|ensure|fail|succeed).*");

    /** The assertions of the test frameworks that compare what they are given. */
    private static final Pattern FRAMEWORK = Pattern.compile(
            "assert(?:True|False|Equals|NotEquals|Same|NotSame|Null|NotNull|ArrayEquals)"
                    + "|(?:EXPECT|ASSERT)_(?:TRUE|FALSE|EQ|NE|LT|LE|GT|GE|STREQ|STRNE|DOUBLE_EQ"
                    + "|FLOAT_EQ|NEAR)|REQUIRE|CHECK|BOOST_(?:CHECK|REQUIRE|TEST)(?:_EQUAL)?"
                    + "|QVERIFY|QCOMPARE");

    @Override
    public Info info() {
        return INFO;
    }

    @Override
    public void find(Context context, SourceFile file, Sink sink) {
        List<Token> code = file.code();
        List<Function> functions = file.shape().functions();

        if (functions.stream().noneMatch(Function::test)) {
            return;
        }

        Set<String> declared = new HashSet<>();
        functions.forEach(fn -> declared.add(fn.name()));
        Set<String> holders = new HashSet<>();
        boolean grew = true;

        while (grew) {                                  // A function that asserts, or calls one
            grew = false;
            for (Function fn : functions) {
                if (!holders.contains(fn.name()) && asserts(code, fn, holders)) {
                    holders.add(fn.name());
                    grew = true;
                }
            }
        }

        int[] match = Blocks.partners(code);

        for (Function fn : functions) {
            if (!fn.test()) {
                continue;
            }
            boolean off = fn.name().contains("DISABLED_")
                    || fn.marks().contains("@Disabled") || fn.marks().contains("@Ignore");
            if (!off && !asserts(code, fn, holders) && !Blocks.names(code, fn.head(), fn.bodyOpen(),
                    "expected")) {
                sink.report(new Finding(INFO.id(), file.path(), fn.fromLine(), fn.toLine(),
                        fn.name(), 1.0, "the test calls no assertion, and no function of its"
                        + " file that holds one"), exercise(context, file, fn));
            }
            literals(file, match, fn, declared, sink);
        }
    }

    /** Whether a function calls an assertion, or one of the functions that hold one. */
    private static boolean asserts(List<Token> code, Function fn, Set<String> holders) {
        for (int k = fn.bodyOpen() + 1; k < fn.bodyClose(); k++) {
            Token t = code.get(k);
            if (t.isIdent("assert") || t.isIdent() && (holders.contains(t.text())
                    || assertion(t) && code.get(k + 1).isPunct("("))) {
                return true;                            // Called, or handed on by its name
            }
        }

        return false;
    }

    private static boolean assertion(Token t) {
        return ASSERTS.matcher(t.text().toLowerCase(Locale.ROOT)).matches();
    }

    /** The fix for a test without an assertion: the production files it should speak of. */
    private static Fix exercise(Context context, SourceFile file, Function fn) {
        Map<String, Integer> used = new HashMap<>();

        for (Dep d : context.model().deps()) {
            used.merge(d.to(), 1, Integer::sum);
        }

        List<String> targets = new ArrayList<>();

        for (Dep d : context.model().testDeps()) {
            if (d.from().equals(file.path()) && !targets.contains(d.to())) {
                targets.add(d.to());
            }
        }

        targets.sort(Comparator.comparing((String t) -> -used.getOrDefault(t, 0))
                .thenComparing(Comparator.naturalOrder()));
        String advice = "assert what the test is to establish";

        if (targets.isEmpty()) {
            return Fix.advice(advice, "");
        }

        Move move = new Move(Move.Kind.TEST, targets.get(0), "", INFO.id(), "the test "
                + fn.name() + " of " + file.path() + " asserts nothing");
        return Fix.move(move, advice + "; its file depends on "
                        + String.join(", ", targets.stream().limit(3).toList())
                        + (targets.size() > 3 ? ", ..." : ""),
                List.of("the function calls nothing whose name is that of an assertion"),
                List.of("that no helper in another file asserts for it"));
    }

    /**
     * Whether an assertion on literals holds whatever the code does. One that never holds,
     * such as {@code assertTrue("no failure was raised", false)}, is a way to fail on
     * purpose and is left alone.
     */
    private static boolean holds(String name, List<String> arguments) {
        String n = name.toLowerCase(Locale.ROOT);

        if (n.endsWith("notnull")) {
            return !arguments.contains("null") && !arguments.contains("nullptr");
        }

        if (n.endsWith("null")) {
            return arguments.contains("null") || arguments.contains("nullptr");
        }

        if (n.endsWith("false")) {
            return arguments.contains("false") && !arguments.contains("true");
        }

        if (n.endsWith("equals") || n.endsWith("same") || n.endsWith("eq") || n.endsWith("equal")
                || n.endsWith("qcompare")) {
            return !n.contains("not") && neighborsEqual(arguments);
        }

        boolean truth = n.endsWith("true") || n.equals("require") || n.equals("check")
                || n.equals("qverify") || n.startsWith("boost_");
        return truth && arguments.contains("true") && !arguments.contains("false");
    }

    private static boolean neighborsEqual(List<String> arguments) {
        for (int i = 0; i + 1 < arguments.size(); i++) {
            if (arguments.get(i).equals(arguments.get(i + 1))) {
                return true;
            }
        }

        return false;
    }

    /** Reports the assertions of a test whose arguments are all literals. */
    private static void literals(SourceFile file, int[] match, Function fn, Set<String> declared,
                                 Sink sink) {
        List<Token> code = file.code();

        for (int k = fn.bodyOpen() + 1; k < fn.bodyClose(); k++) {
            Blocks.Span assertion = onLiterals(code, match, k, declared);
            if (assertion == null) {
                continue;
            }
            int first = assertion.first();
            int last = assertion.last();
            Token before = code.get(first - 1);
            if (!before.isPunct(";") && !before.isPunct("{") && !before.isPunct("}")) {
                continue;                               // Not a statement of its own
            }
            Finding finding = new Finding(INFO.id(), file.path(), code.get(first).line(),
                    code.get(last).endLine(), fn.name(), 1.0, "the assertion compares literals, so"
                    + " it says nothing about the code");
            String advice = "delete the assertion, or assert something about the code under"
                    + " test";

            if (Edits.wholeLines(file, first, last)) {
                sink.report(finding, Fix.patch(List.of(Edits.deleteLines(file,
                        code.get(first).line(), code.get(last).endLine())), advice,
                        List.of("every argument is a literal"),
                        List.of("that the project builds and its tests pass")));
            } else {
                sink.report(finding, Fix.advice(advice, ""));
            }
            k = last;
        }
    }

    /**
     * The statement of an assertion whose name stands at k and that holds on its literals
     * alone, or null: {@code assert true;}, or a call of a test framework's assertion.
     */
    private static Blocks.Span onLiterals(List<Token> code, int[] match, int k,
                                          Set<String> declared) {
        Token t = code.get(k);

        if (t.isIdent("assert") && Blocks.literal(code.get(k + 1))
                && code.get(k + 2).isPunct(";")) {
            return new Blocks.Span(k, k + 2);
        }

        boolean call = t.isIdent() && FRAMEWORK.matcher(t.text()).matches()
                && !declared.contains(t.text()) && code.get(k + 1).isPunct("(");
        int close = call ? match[k + 1] : -1;

        if (close < k + 3 || !code.get(close + 1).isPunct(";")) {
            return null;
        }

        List<String> arguments = arguments(code, k + 2, close);

        if (arguments == null || !holds(t.text(), arguments)) {
            return null;                                // Not all literals, or meant to fail
        }

        int first = k;

        while (first >= 2 && code.get(first - 1).isPunct(".") && code.get(first - 2).isIdent()) {
            first -= 2;                                 // Assertions.assertTrue
        }

        return new Blocks.Span(first, close + 1);
    }

    /** The arguments of a call as texts when all of them are literals, else null. */
    private static List<String> arguments(List<Token> code, int from, int close) {
        List<String> arguments = new ArrayList<>(List.of(""));

        for (int a = from; a < close; a++) {
            Token t = code.get(a);
            if (t.isPunct(",")) {
                arguments.add("");
            } else if (Blocks.literal(t) || t.isPunct("-")) {
                int last = arguments.size() - 1;
                arguments.set(last, arguments.get(last) + t.text());
            } else {
                return null;
            }
        }

        return arguments;
    }
}
