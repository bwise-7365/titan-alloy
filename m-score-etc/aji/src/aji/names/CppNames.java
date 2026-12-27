package aji.names;

import aji.shape.Corpus;
import aji.shape.SourceFile;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * What the C++ files of a project declare, as far as the text shows it: the namespaces, and
 * for each name the scopes that declare it. The rule that puts {@code using} in the place of
 * a namespace written out needs both: a name may lose its namespace only where no other
 * declaration of the same last name is found first. A declaration put outside every namespace
 * also needs the full name, which the namespaces of the project and the aliases that the file
 * sees give, and a file that the file includes must declare it.
 *
 * <p>Nothing is compiled. A declaration is read from its form: a class, struct, union or
 * enum with its name; the enumerators of an enum that is not scoped; a typedef; an alias;
 * a function with a body; and, outside the bodies of functions, a name that a type precedes
 * and that {@code =}, {@code ;}, {@code [} or a parenthesis follows. What is declared inside
 * the body of a function is local and is not read; a constructor, a destructor and an
 * operator declare no name; a friend declaration declares none either.
 */
public final class CppNames {

    private CppNames() {
    }

    /**
     * The namespaces inside {@code std} that hold what programs write out, so that
     * {@code std::chrono::seconds} is read as a name in {@code std::chrono}.
     */
    public static final Set<String> STD = Set.of("chrono", "filesystem", "this_thread",
            "regex_constants", "placeholders", "literals", "ranges", "views", "numbers",
            "execution", "pmr", "rel_ops", "experimental", "string_literals", "chrono_literals",
            "string_view_literals", "complex_literals");

    /**
     * Names of {@code std} that are types, so that a use such as
     * {@code throw std::runtime_error("...")} is read as the making of an object and not as
     * the call of a function.
     */
    public static final Set<String> STD_TYPES = Set.of("string", "wstring", "string_view",
            "vector", "list", "deque", "map", "set", "multimap", "multiset", "unordered_map",
            "unordered_set", "array", "pair", "tuple", "optional", "variant", "function",
            "thread", "mutex", "lock_guard", "unique_lock", "shared_ptr", "unique_ptr",
            "weak_ptr", "complex", "bitset", "stringstream", "ostringstream", "istringstream",
            "ifstream", "ofstream", "fstream", "exception", "runtime_error", "logic_error",
            "invalid_argument", "out_of_range", "domain_error", "length_error", "range_error",
            "overflow_error", "underflow_error", "bad_alloc", "regex", "smatch", "size_t",
            "ptrdiff_t", "atomic", "condition_variable", "queue", "stack", "priority_queue",
            "initializer_list", "random_device", "mt19937", "uniform_int_distribution",
            "uniform_real_distribution", "normal_distribution");

    /** The namespaces and the declared names of a corpus. */
    public static final class Index {

        private final Set<String> namespaces = new HashSet<>(Set.of("std"));
        private final Map<String, Set<String>> scopes = new HashMap<>();
        private final Set<String> types = new HashSet<>();
        private final Map<String, Set<String>> globals = new HashMap<>();
        private final Map<String, Set<String>> includes = new HashMap<>();
        private final Map<String, List<String>> byBase = new HashMap<>();
        private final Set<String> paths = new HashSet<>(Set.of("std"));
        private final Set<String> outside = new HashSet<>(Set.of("std"));
        private final Map<String, Map<String, String>> aliases = new HashMap<>();
        private final Map<String, Set<String>> declared = new HashMap<>();

        /** Whether the project declares a class, struct, union, enum or alias of a name. */
        public boolean type(String last) {
            return types.contains(last);
        }

        /** Whether a name is a namespace: the project declares it, or it is {@code std}. */
        public boolean namespace(String name) {
            return namespaces.contains(name);
        }

        /**
         * Whether a file can see a declaration of a last name outside every namespace and
         * class: the file itself has one, or a file that it includes, directly or through
         * others. An include is followed to every file of the project with that file name,
         * whatever its folder, so that the include folders need not be known.
         */
        public boolean globalVisible(String path, String last) {
            boolean found = false;
            for (String at : reached(path)) {
                found |= globals.getOrDefault(at, Set.of()).contains(last);
            }
            return found;
        }

        /**
         * Whether a file that a file includes, directly or through others, declares a name
         * given with all its namespaces, as {@code grid::Cell}. The file itself does not count.
         */
        public boolean includedDeclares(String path, String full) {
            boolean found = false;
            for (String at : reached(path)) {
                found |= !at.equals(path) && declared.getOrDefault(at, Set.of()).contains(full);
            }
            return found;
        }

        /** The file and every file of the project that it includes, directly or through others. */
        private Set<String> reached(String path) {
            Deque<String> open = new ArrayDeque<>(List.of(path));
            Set<String> seen = new HashSet<>(open);

            while (!open.isEmpty()) {
                String at = open.pop();
                for (String base : includes.getOrDefault(at, Set.of())) {
                    // The folder that an include means is not known, so every file of that name is
                    // followed.
                    for (String next : byBase.getOrDefault(base, List.of())) {
                        if (seen.add(next)) {
                            open.push(next);
                        }
                    }
                }
            }

            return seen;
        }

        /** Whether an outermost namespace is {@code std} or one from outside the project. */
        public boolean outside(String top) {
            return outside.contains(top);
        }

        /**
         * The namespace aliases that a file sees outside the bodies of functions: its own and
         * those of the files it includes, directly or through others, each with the full name
         * of the namespace it names. An alias that two of these files give two targets maps
         * to "", which stands for a target not known.
         */
        public Map<String, String> aliasesSeen(String path) {
            Map<String, String> out = new HashMap<>();

            for (String at : reached(path)) {
                aliases.getOrDefault(at, Map.of()).forEach((alias, target) ->
                        out.merge(alias, target, (a, b) -> a.equals(b) ? a : ""));
            }

            return out;
        }

        /**
         * The full name of a name written with its namespace, as a declaration outside every
         * namespace must write it: the first namespace is looked up from the namespaces around
         * the use outward, and an alias gives way to the namespace it names. Null when the
         * first namespace is not found that way, or is an alias whose target is not known.
         *
         * @param seen    the aliases that the file sees, from {@link #aliasesSeen}
         * @param around  the namespaces around the use, joined by {@code ::}
         * @param written the name as the use writes it, as {@code detail::Arg}
         */
        public String resolve(Map<String, String> seen, String around, String written) {
            String full = locate(seen, around, written);
            boolean changed = true;

            for (int k = 0; full != null && changed && k < 4; k++) {    // An alias of an alias
                String through = null;
                for (String alias : seen.keySet()) {
                    if (full.startsWith(alias + "::")
                            && (through == null || alias.length() > through.length())) {
                        through = alias;
                    }
                }
                changed = through != null;
                if (changed && seen.get(through).isEmpty()) {
                    full = null;
                } else if (changed) {
                    full = seen.get(through) + full.substring(through.length());
                }
            }

            return full;
        }

        /**
         * The name with the namespaces in front of its first one, which is a namespace of the
         * project or an alias that the file sees; no alias is followed.
         */
        private String locate(Map<String, String> seen, String around, String written) {
            String first = written.split("::", 2)[0];
            String path = around;
            String out = null;
            boolean done = false;

            while (!done) {
                String candidate = path.isEmpty() ? first : path + "::" + first;
                if (paths.contains(candidate) || seen.containsKey(candidate)) {
                    out = path.isEmpty() ? written : path + "::" + written;
                    done = true;
                } else if (path.isEmpty()) {
                    done = true;
                } else {
                    int cut = path.lastIndexOf("::");
                    path = cut < 0 ? "" : path.substring(0, cut);
                }
            }

            return out;
        }

        /** The scopes that declare a last name. */
        public Set<String> scopes(String last) {
            return scopes.getOrDefault(last, Set.of());
        }
    }

    private static Corpus indexed;
    private static Index index;

    /**
     * The index of a corpus; built once for each corpus object.
     *
     * @param more namespaces from outside the project, as the project file names them
     */
    public static synchronized Index index(Corpus corpus, Set<String> more) {
        if (corpus != indexed) {
            Index ix = new Index();
            // The namespaces of every file come first: an alias names one of them, and they tell a
            // definition in a namespace from a member of a class.
            for (SourceFile f : corpus.files()) {
                ix.namespaces.addAll(CppFacts.of(f).namespaces());
                ix.paths.addAll(CppFacts.of(f).paths());
            }
            for (SourceFile file : corpus.files()) {
                for (CppFacts.Alias a : CppFacts.of(file).aliases()) {
                    String target = ix.locate(Map.of(), a.scope(), a.target());
                    if (target != null) {
                        ix.aliases.computeIfAbsent(file.path(), k -> new HashMap<>())
                                .put(a.path(), target);
                    }
                }
            }
            for (SourceFile file : corpus.files()) {
                CppFacts facts = CppFacts.of(file);
                String base = file.path().substring(file.path().lastIndexOf('/') + 1);
                ix.byBase.computeIfAbsent(base, k -> new ArrayList<>()).add(file.path());
                ix.includes.put(file.path(), facts.includes());
                for (CppFacts.Decl d : facts.decls()) {
                    String scope;

                    if (d.owner().isEmpty()) {
                        scope = d.scope();
                    } else if (!ix.namespaces.contains(d.owner())) {
                        scope = CppFacts.IN_CLASS;
                    } else if (d.scope().isEmpty()) {
                        scope = d.owner();
                    } else {
                        scope = d.scope() + "::" + d.owner();
                    }

                    ix.scopes.computeIfAbsent(d.name(), k -> new TreeSet<>()).add(scope);
                    if (d.type()) {
                        ix.types.add(d.name());
                    }
                    if (scope.isEmpty()) {
                        ix.globals.computeIfAbsent(file.path(), k -> new HashSet<>()).add(d.name());
                    }
                    if (!scope.equals(CppFacts.IN_CLASS)) {
                        ix.declared.computeIfAbsent(file.path(), k -> new HashSet<>())
                                .add(scope.isEmpty() ? d.name() : scope + "::" + d.name());
                    }
                }
            }
            indexed = corpus;
            index = ix;
        }

        Index out = index;

        if (!more.isEmpty() && !out.namespaces.containsAll(more)) {
            out.namespaces.addAll(more);
        }

        out.paths.addAll(more);
        out.outside.addAll(more);
        return out;
    }
}
