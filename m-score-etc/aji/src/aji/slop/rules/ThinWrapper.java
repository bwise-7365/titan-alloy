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
import aji.text.Blocks;
import aji.text.Words;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * Rule 13 of PLAN-slop.md: a function that only passes its parameters on. Its body is one
 * call that takes exactly the function's own parameters, in order and unchanged, and it has
 * at least one parameter.
 *
 * <p>Exempt are overrides, constructors, operators, tests and {@code main}: their names or
 * signatures are not theirs to choose. A function with no parameter is not read, since a
 * getter that asks another object is no wrapper in this sense. Nor is a call on an object,
 * as in {@code items.add(item)}: that is delegation to a part, which hides the part, and it
 * is a deliberate design. The inner call must be unqualified, or qualified by a type, a
 * namespace or {@code this}. A call of a name that begins with a capital is taken for the
 * making of an object, and a function that makes one from its parameters is no wrapper.
 *
 * <p>The fix is a move, Inline Method (Fowler): the callers call the inner function and the
 * wrapper goes. It is tried on the model. Where the inner function is declared in one other
 * file of the project, each file that calls the wrapper gains a dependency on that file; the
 * dependency on the wrapper's own file is left as it is, since aji cannot tell that the
 * caller names nothing else there. A wrapper whose removal would make a file depend on a
 * lower layer is a deliberate interface and is not reported. Where the inner function is in
 * the same file, or cannot be placed, the move changes the text alone.
 *
 * <p>The idea comes from aislop (thin wrapper).
 */
public final class ThinWrapper implements Rule {

    private static final Info INFO = Rules.info("thin-wrapper");
    private static final Set<String> NOT_ITS_OWN = Set.of("@Override", "override", "operator");

    @Override
    public Info info() {
        return INFO;
    }

    @Override
    public void findAcross(Context context, Sink sink) {
        Map<String, Set<String>> declaredIn = new HashMap<>();      // Function name -> files

        for (SourceFile f : context.corpus().inScope()) {
            for (Function fn : f.shape().functions()) {
                declaredIn.computeIfAbsent(fn.name(), k -> new TreeSet<>()).add(f.path());
            }
        }

        Map<String, Integer> layerOf = context.model().layerOf();

        for (SourceFile file : context.corpus().inScope()) {
            List<Token> code = file.code();
            for (Function fn : file.shape().functions()) {
                String inner = forwards(code, fn);
                if (inner == null || exempt(file, fn, inner)) {
                    continue;
                }
                Set<String> homes = declaredIn.getOrDefault(inner, Set.of());
                // With two declarations of the name aji cannot tell which one is called, and the
                // change is one of text alone.
                String home;

                if (homes.size() == 1 && !homes.contains(file.path())) {
                    home = homes.iterator().next();
                } else {
                    home = null;
                }

                List<Dep> gained;

                if (home != null && layerOf.containsKey(home)) {
                    gained = gained(context, file, fn, home, layerOf);
                } else {
                    gained = new ArrayList<>();
                }

                if (gained == null) {
                    continue;                           // A deliberate interface between layers
                }
                Move move = new Move(Move.Kind.INLINE, file.path(), fn.name() + ":" + fn.fromLine(),
                        INFO.id(), "only calls " + inner, new Move.Delta(List.of(), List.of(),
                        gained, List.of(), new Move.TextChange(-fn.codeLines(), 0, 0, 0,
                        -fn.mass())));
                String gains = "";

                if (home != null) {
                    gains = "; " + Words.counted(gained.size(), "file gains", "files gain")
                            + " a dependency on " + home;
                }

                sink.report(new Finding(INFO.id(), file.path(), fn.fromLine(), fn.toLine(),
                        fn.name(), 1.0, "it only passes its " + Words.counted(fn.params().size(),
                                "parameter", "parameters") + " to " + inner),
                        Fix.move(move, "let the callers call " + inner + " and delete "
                                        + fn.name() + gains,
                                List.of("the body is one call with the parameters in order and"
                                        + " unchanged"),
                                List.of("that the function is not called through an interface"
                                        + " or by a name aji cannot see")));
            }
        }
    }

    /**
     * Whether a function that forwards to {@code inner} is exempt: a test, a main, a
     * constructor, a destructor, an override, an operator, one that calls itself, or one that
     * makes an object.
     */
    private static boolean exempt(SourceFile file, Function fn, String inner) {
        return fn.test() || file.test() || fn.name().equals("main")
                || fn.name().equals(fn.owner()) || fn.name().startsWith("~")
                || fn.marks().stream().anyMatch(NOT_ITS_OWN::contains)
                || inner.equals(fn.name())
                || Character.isUpperCase(inner.charAt(0))
                || Blocks.names(file.code(), fn.head(), fn.bodyOpen(), "operator");
    }

    /**
     * The dependencies that the callers of the wrapper gain on the file of the inner function,
     * or null when one of them would point upward through the layers.
     */
    private static List<Dep> gained(Context context, SourceFile file, Function fn, String home,
                                    Map<String, Integer> layerOf) {
        List<Dep> gained = new ArrayList<>();
        boolean upward = false;

        for (Dep d : context.model().deps()) {
            SourceFile user = context.corpus().get(d.from());
            if (!d.to().equals(file.path()) || user == null || d.from().equals(home)
                    || !Blocks.calls(user, fn.name())) {
                continue;
            }
            gained.add(new Dep(d.from(), home));
            int a = layerOf.getOrDefault(d.from(), 0);
            int b = layerOf.getOrDefault(home, 0);
            upward |= a != 0 && b != 0 && a < b;
        }

        return upward ? null : gained;
    }

    /** The name of the function that a wrapper's one statement calls, or null. */
    private static String forwards(List<Token> code, Function fn) {
        List<Function.Statement> s = fn.statements();

        if (s.size() != 1 || fn.params().isEmpty()) {
            return null;
        }

        int k = s.get(0).first();
        int end = s.get(0).last();

        if (code.get(k).isIdent("return")) {
            k++;
        }

        String inner = null;

        while (k + 1 <= end && code.get(k).isIdent() && (code.get(k + 1).isPunct("::")
                || code.get(k + 1).isPunct(".") && (code.get(k).isIdent("this")
                || Character.isUpperCase(code.get(k).text().charAt(0))))) {
            k += 2;                                     // A qualifier: "A.", "this.", "a::"
        }

        if (k + 1 <= end && code.get(k).isIdent() && code.get(k + 1).isPunct("(")) {
            inner = code.get(k).text();
        }

        if (inner == null || !code.get(end).isPunct(";") || !code.get(end - 1).isPunct(")")) {
            return null;
        }

        return passesParameters(code, fn, k + 2, end - 1) ? inner : null;
    }

    /** Whether the arguments from {@code arg} to a parenthesis are the parameters in order. */
    private static boolean passesParameters(List<Token> code, Function fn, int arg, int close) {
        int at = arg;

        for (int p = 0; p < fn.params().size(); p++) {
            boolean lastParam = p == fn.params().size() - 1;
            if (!code.get(at).isIdent(fn.params().get(p))
                    || !code.get(at + 1).isPunct(lastParam ? ")" : ",")) {
                return false;
            }
            at += 2;
        }

        return at - 1 == close;
    }
}
