package aji.slop.rules;

import aji.lex.Lexer;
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
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * Rule 29: a function that stands in one file and works with the things of another.
 *
 * <p>The measure is that of Rahman, Rahman and Hossain, "Recommendation of Move Method
 * Refactoring to Optimize Modularization Using Conceptual Similarity" (IJITCS 2017). The
 * entities of a method are the classes whose methods it calls and whose attributes it uses,
 * static or not. The similarity of two methods is the Jaccard coefficient of their sets of
 * entities, and the similarity of a method to a class is the mean of its similarities to the
 * methods of that class, itself left out. A method is recommended to move to the class it is
 * most similar to, when that similarity is greater than the one to its own class. A method
 * belongs, in their words, where the methods around it use the same things, and not simply
 * where the things it uses are. They report a precision of 56 % to 79 % on five projects.
 *
 * <p>aji differs in these points.
 * <ul>
 * <li>Its unit is the file, so the entities of a function are files, and a function is
 * compared with the functions of a file.</li>
 * <li>It reads tokens. A function uses a file when it names the type that the file is named
 * after, calls a function that this file alone declares, or calls a function of its own file
 * without a qualifier. The receiver of a call on an object is not known.</li>
 * <li>The paper states no precondition. aji reports only what can move without its object: a
 * {@code static} method in Java, a function outside every class in C++; of at least
 * {@link #LINES} code lines; no test and no {@code main}. The file it would go to must be
 * one that it uses, and the similarity to it must be at least {@link #SIMILAR} and greater
 * than the similarity to its own file by {@link #MARGIN}.</li>
 * <li>On the five projects that measure alone found 116 functions, and most of those read
 * were helpers that belong where they are. aji therefore asks more: the function names
 * nothing of its own file (no function, and no type that the file declares), no other
 * function of its own file calls it, a function of another file does, and its own file has
 * at least {@link #OTHERS} other functions. Its file then neither uses it nor is used by
 * it, and is not a file made for it.</li>
 * <li>The move must keep the layers: the file it goes to may come to depend on what the
 * function uses, and each file that calls it may come to depend on that file, without an
 * upward dependency or a cycle. The move is then tried on the model with the others.</li>
 * </ul>
 *
 * <p>Tsantalis and Chatzigeorgiou, "Identification of Move Method Refactoring Opportunities"
 * (IEEE TSE, 2009), which the plan names for this, was not read: no copy could be opened.
 */
public final class MisplacedFunction implements Rule {

    /** A function of fewer code lines is not worth a move. */
    static final int LINES = 5;

    /** A file with fewer other functions is the home of the function it holds. */
    static final int OTHERS = 2;

    /** The least similarity to the file that a function would go to. */
    static final double SIMILAR = 0.3;

    /** By how much that similarity must exceed the one to the function's own file. */
    static final double MARGIN = 0.1;

    private static final Info INFO = Rules.info("misplaced-function");

    @Override
    public Info info() {
        return INFO;
    }

    /** One function with the files it uses. */
    private record Used(SourceFile file, Function fn, Set<String> files) {
    }

    @Override
    public void findAcross(Context context, Sink sink) {
        boolean java = context.corpus().dialect() == Lexer.Dialect.JAVA;
        Map<String, Set<String>> declaredIn = declaredIn(context);
        Map<String, String> homeOf = homes(context);
        Map<String, List<Used>> byFile = usesByFile(context, homeOf, declaredIn);
        Map<String, Integer> layerOf = context.model().layerOf();
        Map<String, Set<String>> depends = new HashMap<>();
        for (Dep d : context.model().deps()) {
            depends.computeIfAbsent(d.from(), k -> new HashSet<>()).add(d.to());
        }

        for (List<Used> functions : byFile.values()) {
            for (Used u : functions) {
                String here = stem(u.file().path());
                if (!movable(u, java, here, functions.size())) {
                    continue;
                }
                double own = similarity(u, byFile.get(here));
                String best = null;
                double most = 0;
                for (String other : u.files()) {
                    double s;

                    if (other.equals(here) || !homeOf.containsKey(other)) {
                        s = 0;
                    } else {
                        s = similarity(u, byFile.get(other));
                    }

                    if (s > most) {
                        most = s;
                        best = other;
                    }
                }
                if (best == null || most < SIMILAR || most < own + MARGIN) {
                    continue;
                }
                String to = homeOf.getOrDefault(best, best);
                report(context, sink, u, to, best, own, most, layerOf, depends, homeOf);
            }
        }
    }

    /** For each function name, the stems of the production files that declare it. */
    private static Map<String, Set<String>> declaredIn(Context context) {
        Map<String, Set<String>> declaredIn = new HashMap<>();

        for (SourceFile file : context.corpus().inScope()) {
            if (file.test()) {
                continue;
            }
            for (Function fn : file.shape().functions()) {
                declaredIn.computeIfAbsent(fn.name(), k -> new TreeSet<>()).add(stem(file.path()));
            }
        }

        return declaredIn;
    }

    /**
     * For each type name, the file it stands for: the one file of that stem, or the source
     * of a header and its source. A stem that more files share says too little.
     */
    private static Map<String, String> homes(Context context) {
        Map<String, List<String>> named = new HashMap<>();

        for (SourceFile f : context.corpus().inScope()) {
            if (!f.test()) {
                named.computeIfAbsent(stem(f.path()), k -> new ArrayList<>()).add(f.path());
            }
        }

        Map<String, String> homeOf = new HashMap<>();
        named.forEach((stem, paths) -> {
            long headers = paths.stream().filter(MisplacedFunction::header).count();
            if (paths.size() == 1) {
                homeOf.put(stem, paths.get(0));
            } else if (paths.size() == 2 && headers == 1) {
                homeOf.put(stem, header(paths.get(0)) ? paths.get(1) : paths.get(0));
            }
        });
        return homeOf;
    }

    /** The functions of each production file, by the file's stem, each with the files it uses. */
    private static Map<String, List<Used>> usesByFile(Context context, Map<String, String> homeOf,
                                                      Map<String, Set<String>> declaredIn) {
        Map<String, List<Used>> byFile = new LinkedHashMap<>();

        for (SourceFile file : context.corpus().inScope()) {
            if (file.test()) {
                continue;
            }
            Set<String> own = new HashSet<>();
            file.shape().functions().forEach(fn -> own.add(fn.name()));
            List<Token> code = file.code();
            for (int k = 0; k + 1 < code.size(); k++) {            // The types the file declares
                Token t = code.get(k);
                if ((t.isIdent("class") || t.isIdent("enum") || t.isIdent("record")
                        || t.isIdent("interface") || t.isIdent("struct"))
                        && code.get(k + 1).isIdent()) {
                    own.add(code.get(k + 1).text());
                }
            }
            for (Function fn : file.shape().functions()) {
                byFile.computeIfAbsent(stem(file.path()), k -> new ArrayList<>())
                        .add(new Used(file, fn, uses(file, fn, own, homeOf, declaredIn)));
            }
        }

        return byFile;
    }

    /**
     * Whether a function could move at all: it needs no object, is no test and no main, is
     * long enough, uses other files and nothing of its own, is not called by its own file,
     * and its file was not made for it.
     */
    private static boolean movable(Used u, boolean java, String here, int functionsInFile) {
        Function fn = u.fn();
        boolean free = java ? fn.marks().contains("static") : fn.owner().isEmpty();
        return free && !fn.test() && fn.codeLines() >= LINES && !fn.name().equals("main")
                && !u.files().isEmpty() && !u.file().entry() && !u.files().contains(here)
                && !calledHere(u) && functionsInFile > OTHERS;
    }

    private void report(Context context, Sink sink, Used u, String to, String group, double own,
                        double most, Map<String, Integer> layerOf,
                        Map<String, Set<String>> depends, Map<String, String> homeOf) {
        Function fn = u.fn();
        String from = u.file().path();
        List<Dep> gained = new ArrayList<>();

        for (String other : u.files()) {
            String target = homeOf.getOrDefault(other, other);
            if (!other.equals(group) && !depends.getOrDefault(to, Set.of()).contains(target)) {
                gained.add(new Dep(to, target));
            }
        }

        int callers = 0;

        for (Dep d : context.model().deps()) {
            SourceFile user = context.corpus().get(d.from());
            if (!d.to().equals(from) || user == null || !Blocks.calls(user, fn.name())) {
                continue;
            }
            callers++;
            if (!d.from().equals(to) && !depends.getOrDefault(d.from(), Set.of()).contains(to)) {
                gained.add(new Dep(d.from(), to));
            }
        }

        if (callers == 0) {
            return;                                     // Nothing outside its file calls it
        }

        // A function that would pull a layer upward stands where it is for a reason.
        for (Dep d : gained) {
            if (!Rule.may(d.from(), d.to(), layerOf, depends)) {
                return;                                 // The layers put it where it is
            }
        }

        List<Dep> lost = new ArrayList<>();

        for (String other : u.files()) {
            String target = homeOf.getOrDefault(other, other);
            if (!target.equals(from) && !namedOutside(u, stem(target))) {
                lost.add(new Dep(from, target));
            }
        }

        Move move = new Move(Move.Kind.RELOCATE, from, fn.name() + ":" + fn.fromLine() + ">" + to,
                INFO.id(), "uses what " + to + " uses", new Move.Delta(List.of(), List.of(),
                gained, lost, Move.TextChange.NONE));
        sink.report(new Finding(INFO.id(), from, fn.fromLine(), fn.toLine(), fn.name(), 1.0,
                        String.format(Locale.ROOT, "it uses what the functions of %s use"
                                + " (similarity %.2f) more than what the functions of its own"
                                + " file use (%.2f)", to, most, own)),
                Fix.move(move, "move " + fn.name() + " to " + to + changed(gained, lost),
                        List.of("the function needs no object of its own class, and the move"
                                + " makes no upward dependency and no cycle"),
                        List.of("that the function is where it is for a reason the names do"
                                + " not show, and what its callers must then import")));
    }

    /** The files that a function uses, each as the name that stands for it. */
    private static Set<String> uses(SourceFile file, Function fn, Set<String> own,
                                    Map<String, String> homeOf,
                                    Map<String, Set<String>> declaredIn) {
        List<Token> code = file.code();
        Set<String> out = new LinkedHashSet<>();

        for (int k = fn.head(); k < fn.bodyClose(); k++) {
            Token t = code.get(k);
            if (!t.isIdent() || k == fn.nameToken()) {
                continue;
            }
            String x = t.text();
            if (Character.isUpperCase(x.charAt(0)) && own.contains(x)) {
                out.add(stem(file.path()));
            } else if (Character.isUpperCase(x.charAt(0)) && homeOf.containsKey(x)) {
                out.add(x);
            } else if (k > fn.bodyOpen() && code.get(k + 1).isPunct("(")) {
                Token before = code.get(k - 1);
                boolean bare = !before.isPunct(".") && !before.isPunct("::")
                        && !(before.isPunct(">") && code.get(k - 2).isPunct("-"));
                Set<String> homes = declaredIn.getOrDefault(x, Set.of());
                if (bare && own.contains(x)) {
                    out.add(stem(file.path()));
                } else if (homes.size() == 1) {
                    out.add(homes.iterator().next());
                }
            }
        }

        return out;
    }

    /**
     * The similarity of a function to the functions of a file: the mean of the Jaccard
     * coefficients of their sets, the function itself left out; 0 for a file with no other.
     */
    static double similarity(Used u, List<Used> functions) {
        double sum = 0;
        int n = 0;

        for (Used other : functions == null ? List.<Used>of() : functions) {
            if (other.fn() == u.fn() && other.file() == u.file()) {
                continue;
            }
            n++;
            sum += jaccard(u.files(), other.files());
        }

        return n == 0 ? 0 : sum / n;
    }

    /** The Jaccard coefficient of two sets; 0 when both are empty. */
    public static double jaccard(Set<String> a, Set<String> b) {
        long common = a.stream().filter(b::contains).count();
        long all = a.size() + b.size() - common;
        return all == 0 ? 0 : (double) common / all;
    }

    /** Whether the function's own file calls it from outside its body. */
    private static boolean calledHere(Used u) {
        List<Token> code = u.file().code();

        for (int k = 0; k + 1 < code.size(); k++) {
            if (code.get(k).isIdent(u.fn().name()) && code.get(k + 1).isPunct("(")
                    && (k < u.fn().head() || k > u.fn().bodyClose())) {
                return true;
            }
        }

        return false;
    }

    /** Whether a file names a type outside one of its functions. */
    private static boolean namedOutside(Used u, String name) {
        List<Token> code = u.file().code();

        for (int k = 0; k < code.size(); k++) {
            if (code.get(k).isIdent(name) && (k < u.fn().head() || k > u.fn().bodyClose())) {
                return true;
            }
        }

        return false;
    }

    /**
     * The name of a file without its folders and its ending: the type it is named after. It
     * also stands for the file among the entities, so that a header and its source are one.
     */
    static String stem(String path) {
        String name = path.substring(path.lastIndexOf('/') + 1);
        int dot = name.lastIndexOf('.');
        return dot < 0 ? name : name.substring(0, dot);
    }

    private static boolean header(String path) {
        return path.endsWith(".h") || path.endsWith(".hpp") || path.endsWith(".hh");
    }

    /** The dependencies that a move adds and takes away, in words; empty for none. */
    private static String changed(List<Dep> gained, List<Dep> lost) {
        StringBuilder b = new StringBuilder();

        if (!gained.isEmpty()) {
            b.append("; ").append(Words.counted(gained.size(), "dependency is", "dependencies are"))
                    .append(" gained");
        }

        if (!lost.isEmpty()) {
            b.append(" and ").append(lost.size()).append(" lost");
        }

        return b.toString();
    }
}
