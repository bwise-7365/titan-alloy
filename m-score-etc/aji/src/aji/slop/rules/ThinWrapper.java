package aji.slop.rules;

import aji.lex.Token;
import aji.measure.Move;
import aji.model.Dep;
import aji.shape.Function;
import aji.shape.SourceFile;
import aji.slop.Blocks;
import aji.slop.Finding;
import aji.slop.Fix;
import aji.slop.Rule;
import aji.slop.Rules;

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
        Map<String, Set<String>> declaredIn = new HashMap<>();      // function name -> files
        for (SourceFile f : context.corpus().inScope()) {
            for (Function fn : f.shape().functions()) {
                declaredIn.computeIfAbsent(fn.name(), k -> new TreeSet<>()).add(f.path());
            }
        }
        Map<String, Integer> layerOf = context.model().layerOf();
        for (SourceFile f : context.corpus().inScope()) {
            List<Token> c = f.code();
            for (Function fn : f.shape().functions()) {
                String inner = forwards(c, fn);
                if (inner == null || fn.test() || f.test() || fn.name().equals("main")
                        || fn.name().equals(fn.owner()) || fn.name().startsWith("~")
                        || fn.marks().stream().anyMatch(NOT_ITS_OWN::contains)
                        || inner.equals(fn.name())
                        || Character.isUpperCase(inner.charAt(0))
                        || Blocks.names(c, fn.head(), fn.bodyOpen(), "operator")) {
                    continue;
                }
                Set<String> homes = declaredIn.getOrDefault(inner, Set.of());
                String home = homes.size() == 1 && !homes.contains(f.path())
                        ? homes.iterator().next() : null;
                List<Dep> gained = new ArrayList<>();
                boolean upward = false;
                if (home != null && layerOf.containsKey(home)) {
                    for (Dep d : context.model().deps()) {
                        SourceFile user = context.corpus().get(d.from());
                        if (!d.to().equals(f.path()) || user == null || d.from().equals(home)
                                || !Blocks.calls(user, fn.name())) {
                            continue;
                        }
                        gained.add(new Dep(d.from(), home));
                        int a = layerOf.getOrDefault(d.from(), 0);
                        int b = layerOf.getOrDefault(home, 0);
                        upward |= a != 0 && b != 0 && a < b;
                    }
                }
                if (upward) {
                    continue;                           // a deliberate interface between layers
                }
                Move move = new Move(Move.Kind.INLINE, f.path(), fn.name() + ":" + fn.fromLine(),
                        INFO.id(), "only calls " + inner, new Move.Delta(List.of(), List.of(),
                        gained, List.of(), new Move.TextChange(-fn.codeLines(), 0, 0, 0,
                        -fn.mass())));
                sink.report(new Finding(INFO.id(), f.path(), fn.fromLine(), fn.toLine(), fn.name(),
                                1.0, "it only passes its " + fn.params().size()
                                + (fn.params().size() == 1 ? " parameter" : " parameters")
                                + " to " + inner),
                        Fix.move(move, "let the callers call " + inner + " and delete "
                                        + fn.name() + (home == null ? "" : "; " + gained.size()
                                        + (gained.size() == 1 ? " file gains" : " files gain")
                                        + " a dependency on " + home),
                                List.of("the body is one call with the parameters in order and"
                                        + " unchanged"),
                                List.of("that the function is not called through an interface"
                                        + " or by a name aji cannot see")));
            }
        }
    }

    /** The name of the function that a wrapper's one statement calls, or null. */
    private static String forwards(List<Token> c, Function fn) {
        List<Function.Statement> s = fn.statements();
        if (s.size() != 1 || fn.params().isEmpty()) {
            return null;
        }
        int k = s.get(0).first();
        int end = s.get(0).last();
        if (c.get(k).isIdent("return")) {
            k++;
        }
        String inner = null;
        while (k + 1 <= end && c.get(k).isIdent() && (c.get(k + 1).isPunct("::")
                || c.get(k + 1).isPunct(".") && (c.get(k).isIdent("this")
                || Character.isUpperCase(c.get(k).text().charAt(0))))) {
            k += 2;                                     // a qualifier: "A.", "this.", "a::"
        }
        if (k + 1 <= end && c.get(k).isIdent() && c.get(k + 1).isPunct("(")) {
            inner = c.get(k).text();
        }
        if (inner == null || !c.get(end).isPunct(";") || !c.get(end - 1).isPunct(")")) {
            return null;
        }
        int arg = k + 2;
        for (int p = 0; p < fn.params().size(); p++) {
            if (!c.get(arg).isIdent(fn.params().get(p))) {
                return null;
            }
            boolean lastParam = p == fn.params().size() - 1;
            if (!c.get(arg + 1).isPunct(lastParam ? ")" : ",")) {
                return null;
            }
            arg += 2;
        }
        return arg - 1 == end - 1 ? inner : null;
    }
}
