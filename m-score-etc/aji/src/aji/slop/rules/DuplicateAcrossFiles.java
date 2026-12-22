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
import aji.text.Variables;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * Rule 15 of PLAN-slop.md: the same function in two files. Two function bodies of at least
 * {@link #TOKENS} (50) tokens are the same when they are equal once each string is replaced
 * by one placeholder, each number by another, and each parameter and local variable by a
 * placeholder numbered by its first use. Only exact matches after this replacement are found.
 * Test files are not read.
 *
 * <p>The fix is a move, with the place named. The first copy in the order of the files is kept
 * where its file may be depended on. A file may depend on another when the other is in a layer
 * above it, or in its own layer and does not already reach it. Where neither file may depend on the
 * other, the function goes to a file that both already depend on, and failing that to a new
 * file in a layer at or above both. The move is tried on the model: the file that gives up
 * its copy gains a dependency on the file that keeps it.
 *
 * <p>The fix says what the one function takes, after the preconditions for merging two clones
 * of Tsantalis, Mazinanian and Krishnan, "Assessing the Refactorability of Software Clones"
 * (IEEE TSE, 2015). They are taken from the thesis of AlWaqfi (Concordia, 2017, Section 2.8),
 * of the same group, and the earlier work of Krishnan (Concordia, 2014), and not from the
 * paper itself. A difference between the copies becomes a parameter; here the copies differ in
 * literals alone, and the fix counts them. A field that the copy uses becomes a parameter only if
 * the copy does not assign it (their third precondition), so the fix names the fields that are
 * assigned. Their conditions on what a fragment returns and on its jumps hold of themselves,
 * since the copy is a whole function. For two classes they place the function in a superclass
 * of both, or, where the copy uses no member, in a class of helpers; aji names the file by
 * the layers, which is its own. The lines of every copy count as duplicated.
 */
public final class DuplicateAcrossFiles implements Rule {

    static final int TOKENS = 50;

    private static final Info INFO = Rules.info("duplicate-across-files");

    @Override
    public Info info() {
        return INFO;
    }

    private record Copy(SourceFile file, Function fn) {
    }

    @Override
    public void findAcross(Context context, Sink sink) {
        double tokens = Rule.option(context, INFO.id(), "tokens", TOKENS);
        Map<String, Set<String>> uses = new HashMap<>();

        for (Dep d : context.model().deps()) {
            uses.computeIfAbsent(d.from(), k -> new TreeSet<>()).add(d.to());
        }

        Map<String, Integer> layerOf = context.model().layerOf();

        for (List<Copy> group : groups(context, tokens).values()) {
            Copy kept = group.get(0);
            Set<String> files = new TreeSet<>();
            group.forEach(c -> files.add(c.file().path()));
            if (files.size() < 2) {
                continue;
            }
            Set<String> told = new HashSet<>();
            for (Copy c : group) {
                Rule.duplicate(sink, c.file(), c.fn().head(), c.fn().bodyClose());
                if (!c.file().path().equals(kept.file().path()) && told.add(c.file().path())) {
                    report(sink, c, kept, files.size(), layerOf, uses);
                }
            }
        }
    }

    /** The functions of the production files, grouped by their normalized bodies. */
    private static Map<String, List<Copy>> groups(Context context, double tokens) {
        Map<String, List<Copy>> groups = new LinkedHashMap<>();

        for (SourceFile file : context.corpus().inScope()) {
            if (file.test()) {
                continue;
            }
            for (Function fn : file.shape().functions()) {
                if (!fn.test() && fn.bodyClose() - fn.bodyOpen() - 1 >= tokens) {
                    groups.computeIfAbsent(normal(file.code(), fn), k -> new ArrayList<>())
                            .add(new Copy(file, fn));
                }
            }
        }

        return groups;
    }

    /**
     * Reports one copy against the copy that is kept, with the place and what the function takes.
     */
    private static void report(Sink sink, Copy c, Copy kept, int files,
                               Map<String, Integer> layerOf, Map<String, Set<String>> uses) {
        String from = c.file().path();
        String to = kept.file().path();
        int lines = c.fn().codeLines();
        int share = kept.fn().codeLines() / (files - 1);
        Move.TextChange text = new Move.TextChange(-lines, -lines - share, 0, 0, -c.fn().mass());
        List<Dep> gained = new ArrayList<>();
        String place = place(from, to, layerOf, uses, gained);
        String a = c.fn().owner();
        String b = kept.fn().owner();

        if (!a.isEmpty() && !b.isEmpty() && !a.equals(b)) {
            place = "the two are members of " + a + " and of " + b + ": give both one"
                    + " function, in a base they share or as a helper; as to the"
                    + " files, " + place;
        }

        String target = gained.isEmpty() ? to : gained.get(0).to();
        Move move = new Move(Move.Kind.MERGE, from, target, INFO.id(),
                c.fn().name() + " is also in " + to,
                new Move.Delta(List.of(), List.of(), gained, List.of(), text));
        sink.report(new Finding(INFO.id(), from, c.fn().fromLine(), c.fn().toLine(),
                        c.fn().name(), 1.0, "its body is the same as that of "
                        + kept.fn().name() + " at " + to + ":" + kept.fn().fromLine()
                        + ", once literals and local names are set aside ("
                        + (c.fn().bodyClose() - c.fn().bodyOpen() - 1) + " tokens)"),
                Fix.move(move, place + takes(c, kept),
                        List.of("the two bodies are equal token for token after the"
                                + " replacement"),
                        List.of("that the two copies mean the same where they name"
                                + " fields or functions of their own classes")));
    }

    /**
     * Where the one function goes, by the layers: the kept copy's file where this file may
     * depend on it, this file where the reverse holds, else a file both depend on or a new
     * one. The dependency gained, if any, is added to {@code gained}.
     */
    private static String place(String from, String to, Map<String, Integer> layerOf,
                                Map<String, Set<String>> uses, List<Dep> gained) {
        if (Rule.may(from, to, layerOf, uses)) {
            gained.add(new Dep(from, to));
            return "use the copy in " + to + " and delete this one";
        }

        if (Rule.may(to, from, layerOf, uses)) {
            gained.add(new Dep(to, from));
            return "keep this copy and let " + to + " use it; this file cannot"
                    + " depend on that one without an upward dependency or a cycle";
        }

        Set<String> common = new TreeSet<>(uses.getOrDefault(from, Set.of()));
        common.retainAll(uses.getOrDefault(to, Set.of()));

        if (common.isEmpty()) {
            return "move the function to a new file in a layer at or"
                    + " above both; neither file may depend on the other";
        }

        return "move the function to " + common.iterator().next()
                + ", which both files already depend on";
    }

    /** What the one function takes: the differing literals, and the fields the copy uses. */
    private static String takes(Copy c, Copy kept) {
        Set<String> free = free(c.file().code(), c.fn());
        Set<String> written = new TreeSet<>(Variables.assigned(c.file().code(),
                c.fn().bodyOpen() + 1, c.fn().bodyClose() - 1));
        written.removeAll(declared(c.file().code(), c.fn()));
        int literals = differing(c.file().code(), c.fn(), kept.file().code(), kept.fn());
        String takes;

        if (literals == 0) {
            takes = "";
        } else if (literals == 1) {
            takes = "; the copies differ in 1 literal, which becomes a parameter";
        } else {
            takes = "; the copies differ in " + literals + " literals, which become parameters";
        }

        if (!free.isEmpty()) {
            takes += "; the copy uses without declaring: " + String.join(", ", free)
                    + "; each of these that is a field of its class becomes a parameter";
        }

        if (!written.isEmpty()) {
            takes += ", but " + String.join(", ", written) + (written.size() == 1 ? " is" : " are")
                    + " assigned, and a field that is assigned cannot be passed so";
        }

        return takes;
    }

    /** The number of literals at which two bodies of the same shape differ. */
    private static int differing(List<Token> a, Function f, List<Token> b, Function g) {
        int n = 0;
        int length = Math.min(f.bodyClose() - f.bodyOpen(), g.bodyClose() - g.bodyOpen());

        for (int k = 1; k < length; k++) {
            Token x = a.get(f.bodyOpen() + k);
            Token y = b.get(g.bodyOpen() + k);
            boolean literal = x.kind() == Token.Kind.STRING || x.kind() == Token.Kind.NUMBER;
            n += literal && !x.text().equals(y.text()) ? 1 : 0;
        }

        return n;
    }

    /** The names that a function declares: its parameters and the locals of its body. */
    private static Set<String> declared(List<Token> code, Function fn) {
        Set<String> out = new HashSet<>(fn.params());

        for (int k = fn.bodyOpen() + 2; k < fn.bodyClose(); k++) {
            if (Variables.declares(code, k)) {
                out.add(code.get(k).text());
            }
        }

        return out;
    }

    /** The body with its literals and the names it declares replaced by placeholders. */
    static String normal(List<Token> code, Function fn) {
        Set<String> declared = declared(code, fn);
        Map<String, Integer> number = new HashMap<>();
        StringBuilder b = new StringBuilder();

        for (int k = fn.bodyOpen() + 1; k < fn.bodyClose(); k++) {
            Token t = code.get(k);
            if (t.isIdent() && declared.contains(t.text()) && !code.get(k - 1).isPunct(".")) {
                b.append('$').append(number.computeIfAbsent(t.text(), x -> number.size()));
            } else {
                b.append(Blocks.plain(t));
            }
            b.append(' ');
        }

        return b.toString();
    }

    /** The variables that a function names and does not declare, at most six. */
    private static Set<String> free(List<Token> code, Function fn) {
        Set<String> declared = declared(code, fn);
        Set<String> out = new TreeSet<>();

        for (String n : Variables.names(code, fn.bodyOpen() + 1, fn.bodyClose() - 1)) {
            if (!declared.contains(n) && out.size() < 6) {
                out.add(n);
            }
        }

        return out;
    }
}
