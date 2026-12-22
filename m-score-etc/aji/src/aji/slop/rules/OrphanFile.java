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
import aji.slop.cuts.Extract;
import aji.text.Words;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * Rule 23 of PLAN-slop.md: a file that nothing uses, and a file that is a variant of another
 * by its name.
 *
 * <p><b>Orphan.</b> A production file that no file and no test of the project depends on,
 * whose name stands in no other file, that declares no {@code main}, and that no
 * {@code <entry>} pattern of the project file names. In C++ the file is a header; the source
 * file of the same name beside it may depend on it, and goes with it. The fix is a move,
 * {@code DELETE}, tried on the model.
 *
 * <p><b>Variant.</b> A file whose name is another file's name with {@code V2}, {@code New},
 * {@code Old}, {@code Enhanced}, {@code Improved}, {@code Simple}, {@code Copy},
 * {@code Backup} or {@code 2} behind it, or with one of the first five before it, where the
 * two declare at least {@link #SHARED} (2) functions of the same name and neither depends on
 * the other. Two files of which one depends on the other are related by design, as a simple
 * implementation is to its interface. The fix is advice: which of the two has users, and the
 * functions they share.
 *
 * <p>The idea of the orphan comes from aislop (unused files); the rule on variants is aji's
 * own.
 */
public final class OrphanFile implements Rule {

    static final int SHARED = 2;

    private static final Info INFO = Rules.info("orphan-file");
    private static final List<String> BEHIND = List.of("V2", "New", "Old", "Enhanced",
            "Improved", "Simple", "Copy", "Backup", "2");
    private static final List<String> BEFORE = List.of("New", "Old", "Enhanced", "Improved",
            "Simple");
    private static final Set<String> NO_CODE = Set.of("package-info", "module-info");

    @Override
    public Info info() {
        return INFO;
    }

    @Override
    public void findAcross(Context context, Sink sink) {
        boolean java = context.corpus().dialect() == Lexer.Dialect.JAVA;
        Map<String, Set<String>> users = new HashMap<>();

        for (Dep d : context.model().deps()) {
            users.computeIfAbsent(d.to(), k -> new TreeSet<>()).add(d.from());
        }

        for (Dep d : context.model().testDeps()) {
            users.computeIfAbsent(d.to(), k -> new TreeSet<>()).add(d.from());
        }

        Map<String, List<SourceFile>> byName = new HashMap<>();

        for (SourceFile f : context.corpus().inScope()) {
            if (!f.test()) {
                byName.computeIfAbsent(base(f.path()), k -> new ArrayList<>()).add(f);
            }
        }

        for (SourceFile file : context.corpus().inScope()) {
            if (file.test() || file.entry() || NO_CODE.contains(base(file.path()))) {
                continue;
            }
            orphan(context, file, java, users, byName, sink);
            variant(context, file, users, byName, sink);
        }
    }

    private static void orphan(Context context, SourceFile file, boolean java,
                               Map<String, Set<String>> users,
                               Map<String, List<SourceFile>> byName, Sink sink) {
        String name = base(file.path());

        if (!java && !file.path().matches(".*\\.(?:h|hh|hpp|hxx)")) {
            return;
        }

        // A C++ header and its own source go together: the source uses the header, and that is no
        // use from outside.
        List<SourceFile> group = new ArrayList<>(List.of(file));

        for (SourceFile g : java ? List.<SourceFile>of() : byName.getOrDefault(name, List.of())) {
            boolean source = g != file && !g.path().matches(".*\\.(?:h|hh|hpp|hxx)")
                    && users.getOrDefault(file.path(), Set.of()).contains(g.path());
            if (source) {
                group.add(g);                           // The source file of the header
            }
        }

        Set<String> together = new TreeSet<>();
        group.forEach(g -> together.add(g.path()));

        if (used(group, together, users) || named(context, file, java, together)) {
            return;
        }

        int lines = 0;
        double mass = 0;
        double eroded = 0;

        for (SourceFile g : group) {
            lines += g.shape().codeLines();
            for (Function fn : g.shape().functions()) {
                mass += fn.mass();
                eroded += fn.complexity() > Extract.COMPLEX ? fn.mass() : 0;
            }
        }

        Move move = new Move(Move.Kind.DELETE, file.path(), "", INFO.id(), "no file depends on it",
                new Move.Delta(List.of(), new ArrayList<>(together), List.of(), List.of(),
                        new Move.TextChange(-lines, 0, 0, -eroded, -mass)));
        String others = "";

        if (together.size() > 1) {
            others = " and " + String.join(", ", together.stream()
                    .filter(p -> !p.equals(file.path())).toList());
        }

        sink.report(new Finding(INFO.id(), file.path(), 1, 1, "", 1.0, "no file and no test of the"
                        + " project depends on it, and its name stands in no other file"),
                Fix.move(move, "delete the file" + others + ", or name it in the project file"
                                + " with an <entry> line if it is started from outside",
                        List.of("no dependency in the model points to it"),
                        List.of("that no build file, script or run-time lookup uses it")));
    }

    /** Whether a file of the group is a program, an entry, or depended on from outside it. */
    private static boolean used(List<SourceFile> group, Set<String> together,
                                Map<String, Set<String>> users) {
        for (SourceFile g : group) {
            boolean main = g.shape().functions().stream().anyMatch(x -> x.name().equals("main"));
            if (main || g.entry() || !together.containsAll(users.getOrDefault(g.path(),
                    Set.of()))) {
                return true;
            }
        }

        return false;
    }

    /**
     * Whether another file names the file though aji found no dependency: in Java by the name
     * of its type, in C++ by its file name in a directive.
     */
    private static boolean named(Context context, SourceFile f, boolean java,
                                 Set<String> together) {
        String name = base(f.path());
        String file = f.path().substring(f.path().lastIndexOf('/') + 1);

        for (SourceFile other : context.corpus().files()) {
            if (together.contains(other.path())) {
                continue;
            }
            for (Token t : other.code()) {
                boolean directive = !java && t.kind() == Token.Kind.DIRECTIVE;
                if (java && t.isIdent(name) || directive && t.text().contains(file)) {
                    return true;
                }
            }
        }

        return false;
    }

    private static void variant(Context context, SourceFile file, Map<String, Set<String>> users,
                                Map<String, List<SourceFile>> byName, Sink sink) {
        for (String stem : stems(base(file.path()))) {
            for (SourceFile other : byName.getOrDefault(stem, List.of())) {
                Set<String> mine = users.getOrDefault(file.path(), Set.of());
                Set<String> theirs = users.getOrDefault(other.path(), Set.of());
                if (mine.contains(other.path()) || theirs.contains(file.path())
                        || !extension(file.path()).equals(extension(other.path()))) {
                    continue;                           // Related by design, or another kind
                }
                Set<String> shared = shared(file, other);
                if (shared.size() < SHARED) {
                    continue;
                }
                sink.report(new Finding(INFO.id(), file.path(), 1, 1, "", 1.0, "its name is that"
                                + " of " + other.path() + " with a word added, and the two"
                                + " declare " + shared.size() + " functions of the same name"),
                        Fix.advice("keep one of the two: " + Words.counted(mine.size(),
                                "file depends", "files depend") + " on this one and "
                                + theirs.size() + " on " + other.path() + "; they share "
                                + String.join(", ", shared.stream().limit(8).toList())
                                + (shared.size() > 8 ? ", ..." : ""), ""));
                return;
            }
        }
    }

    /** What a file name leaves when a word such as "New" or "V2" is taken off either end. */
    private static List<String> stems(String name) {
        List<String> stems = new ArrayList<>();

        for (String a : BEHIND) {
            if (name.endsWith(a) && name.length() > a.length() + 2
                    && !(a.equals("2") && Character.isDigit(name.charAt(name.length() - 2)))) {
                stems.add(name.substring(0, name.length() - a.length()));
            }
        }

        for (String a : BEFORE) {
            if (name.startsWith(a) && name.length() > a.length() + 2
                    && Character.isUpperCase(name.charAt(a.length()))) {
                stems.add(name.substring(a.length()));
            }
        }

        return stems;
    }

    /** The names of the functions that both files declare, constructors left out. */
    private static Set<String> shared(SourceFile file, SourceFile other) {
        Set<String> shared = new TreeSet<>();

        for (Function a : file.shape().functions()) {
            for (Function b : other.shape().functions()) {
                if (a.name().equals(b.name()) && !a.name().equals(a.owner())) {
                    shared.add(a.name());
                }
            }
        }

        return shared;
    }

    /** The name of a file without its folders and its extension. */
    private static String base(String path) {
        String name = path.substring(path.lastIndexOf('/') + 1);
        return name.contains(".") ? name.substring(0, name.lastIndexOf('.')) : name;
    }

    private static String extension(String path) {
        return path.contains(".") ? path.substring(path.lastIndexOf('.')) : "";
    }
}
