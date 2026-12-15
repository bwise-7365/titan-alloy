package aji.slop;

import aji.lex.Token;
import aji.shape.Corpus;
import aji.shape.Function;
import aji.shape.SourceFile;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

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

    /** The scope of a name declared in a class: every class counts as one scope. */
    public static final String IN_CLASS = "(class)";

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

    /**
     * A brace block that is a namespace or a class.
     *
     * @param namespace the names of a namespace, joined by {@code ::}; null for a class
     * @param type      the name of a class; null for a namespace
     */
    private record Block(int open, int close, String namespace, String type) {
    }

    /**
     * @param scope the namespaces around the declaration, joined by {@code ::}; "" for none;
     *              {@link #IN_CLASS} inside a class
     * @param owner for a function defined with a qualifier, the qualifier; "" otherwise
     * @param type  whether the declaration is of a class, struct, union, enum or alias
     */
    private record Decl(String name, String scope, String owner, boolean type) {
    }

    /**
     * A namespace alias outside the bodies of functions.
     *
     * @param path   the alias with the namespaces around it, joined by {@code ::}
     * @param scope  the namespaces around it, where its target is looked up
     * @param target the namespace it names, as written
     */
    private record Alias(String path, String scope, String target) {
    }

    /**
     * @param paths   the namespaces declared outside the bodies of functions, each with the
     *                namespaces around it
     * @param aliases the namespace aliases declared outside the bodies of functions
     */
    private record Facts(Set<String> namespaces, Set<String> paths, List<Alias> aliases,
                         List<Decl> decls, List<Block> blocks, Set<String> includes) {
    }

    private static final Pattern INCLUDE = Pattern.compile("#\\s*include\\s*[<\"]([^>\"]+)[>\"]");

    private static final Map<SourceFile, Facts> FACTS =
            Collections.synchronizedMap(new IdentityHashMap<>());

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
            for (int k = 0; full != null && changed && k < 4; k++) {    // an alias of an alias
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
            for (SourceFile f : corpus.files()) {
                ix.namespaces.addAll(facts(f).namespaces());
                ix.paths.addAll(facts(f).paths());
            }
            for (SourceFile f : corpus.files()) {
                for (Alias a : facts(f).aliases()) {
                    String target = ix.locate(Map.of(), a.scope(), a.target());
                    if (target != null) {
                        ix.aliases.computeIfAbsent(f.path(), k -> new HashMap<>())
                                .put(a.path(), target);
                    }
                }
            }
            for (SourceFile f : corpus.files()) {
                Facts facts = facts(f);
                String base = f.path().substring(f.path().lastIndexOf('/') + 1);
                ix.byBase.computeIfAbsent(base, k -> new ArrayList<>()).add(f.path());
                ix.includes.put(f.path(), facts.includes());
                for (Decl d : facts.decls()) {
                    String scope = d.owner().isEmpty() ? d.scope()
                            : !ix.namespaces.contains(d.owner()) ? IN_CLASS
                            : d.scope().isEmpty() ? d.owner() : d.scope() + "::" + d.owner();
                    ix.scopes.computeIfAbsent(d.name(), k -> new TreeSet<>()).add(scope);
                    if (d.type()) {
                        ix.types.add(d.name());
                    }
                    if (scope.isEmpty()) {
                        ix.globals.computeIfAbsent(f.path(), k -> new HashSet<>()).add(d.name());
                    }
                    if (!scope.equals(IN_CLASS)) {
                        ix.declared.computeIfAbsent(f.path(), k -> new HashSet<>())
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

    private static Facts facts(SourceFile f) {
        Facts facts = FACTS.get(f);
        if (facts == null) {
            facts = read(f);
            FACTS.put(f, facts);
        }
        return facts;
    }

    /** The namespaces around a code token of a file, joined by {@code ::}; "" for none. */
    public static String namespaceAt(SourceFile f, int token) {
        return namespaceIn(facts(f).blocks(), token);
    }

    private static String namespaceIn(List<Block> blocks, int token) {
        List<String> names = new ArrayList<>();
        for (Block b : blocks) {
            if (b.open() < token && token < b.close() && b.namespace() != null
                    && !b.namespace().isEmpty()) {
                names.add(b.namespace());
            }
        }
        return String.join("::", names);
    }

    /** Whether a code token of a file stands inside the body of a class. */
    public static boolean inClass(SourceFile f, int token) {
        return classAround(facts(f).blocks(), token) != null;
    }

    private static Facts read(SourceFile f) {
        List<Token> c = f.code();
        int[] match = Blocks.partners(c);
        Set<String> namespaces = new TreeSet<>();
        Set<String> paths = new TreeSet<>();
        List<Alias> aliases = new ArrayList<>();
        List<Decl> decls = new ArrayList<>();
        List<Block> blocks = new ArrayList<>();
        boolean[] inFunction = new boolean[c.size()];
        for (Function fn : f.shape().functions()) {
            for (int k = fn.bodyOpen(); k <= fn.bodyClose() && k < c.size(); k++) {
                inFunction[k] = true;
            }
        }
        for (int k = 0; k + 1 < c.size(); k++) {            // the namespaces and the classes
            Token t = c.get(k);
            if (t.isIdent("namespace") && !(k > 0 && c.get(k - 1).isIdent("using"))) {
                List<String> names = new ArrayList<>();
                int at = k + 1;
                while (at < c.size() && (c.get(at).isIdent() || c.get(at).isPunct("::"))) {
                    if (c.get(at).isIdent() && !c.get(at).isIdent("inline")) {
                        names.add(c.get(at).text());
                    }
                    at++;
                }
                namespaces.addAll(names);
                boolean alias = names.size() == 1 && at < c.size() && c.get(at).isPunct("=");
                if (!inFunction[k]) {
                    String outer = namespaceIn(blocks, k);
                    String path = outer;
                    for (String n : names) {
                        path = path.isEmpty() ? n : path + "::" + n;
                        if (!alias) {
                            paths.add(path);
                        }
                    }
                    if (alias) {
                        aliases.add(alias(c, at + 1, path, outer));
                    }
                }
                if (at < c.size() && c.get(at).isPunct("{") && match[at] > at) {
                    blocks.add(new Block(at, match[at], String.join("::", names), null));
                }
            } else if (type(c, k) && !inFunction[k]) {
                int name = c.get(k + 1).isIdent("class") || c.get(k + 1).isIdent("struct")
                        ? k + 2 : k + 1;
                int at = name + 1;
                while (at < c.size() && !c.get(at).isPunct("{") && !c.get(at).isPunct(";")
                        && !c.get(at).isPunct("(") && !c.get(at).isPunct(")")
                        && !c.get(at).isPunct("=")) {
                    at++;
                }
                boolean body = at < c.size() && c.get(at).isPunct("{") && match[at] > at;
                boolean scoped = name == k + 2;
                if (body && t.isIdent("enum") && !scoped) {
                    for (int e = at + 1; e < match[at]; e++) {
                        if (c.get(e).isIdent() && (c.get(e - 1).isPunct("{")
                                || c.get(e - 1).isPunct(","))) {
                            decls.add(new Decl(c.get(e).text(), "", "@" + e, false));
                        }
                    }
                }
                if (body && !t.isIdent("enum")) {
                    blocks.add(new Block(at, match[at], null, c.get(name).text()));
                }
            }
        }
        List<Decl> placed = new ArrayList<>();
        for (Decl d : decls) {                              // the enumerators, now that the blocks are known
            placed.add(new Decl(d.name(), scope(blocks, Integer.parseInt(d.owner().substring(1))),
                    "", false));
        }
        for (int k = 0; k + 1 < c.size(); k++) {            // the declarations outside functions
            if (inFunction[k]) {
                continue;
            }
            Token t = c.get(k);
            if (t.isPunct("(") && match[k] > k) {
                k = match[k];
            } else if (type(c, k)) {
                int name = c.get(k + 1).isIdent("class") || c.get(k + 1).isIdent("struct")
                        ? k + 2 : k + 1;
                boolean friend = k > 0 && c.get(k - 1).isIdent("friend");
                if (name < c.size() && c.get(name).isIdent() && !friend) {
                    placed.add(new Decl(c.get(name).text(), scope(blocks, k), "", true));
                }
            } else if (t.isIdent("using") && c.get(k + 1).isIdent() && k + 2 < c.size()
                    && c.get(k + 2).isPunct("=")) {
                placed.add(new Decl(c.get(k + 1).text(), scope(blocks, k), "", true));
            } else if (t.isIdent() && k > 0 && declared(c, k) && !t.text().equals(classAround(blocks, k))) {
                placed.add(new Decl(t.text(), scope(blocks, k), "", false));
            }
        }
        for (Function fn : f.shape().functions()) {
            boolean nested = fn.head() > 0 && inFunction[fn.head()];
            boolean maker = fn.name().equals(fn.owner()) || fn.name().startsWith("~")
                    || fn.name().startsWith("operator");
            if (!nested && !maker) {
                String around = scope(blocks, fn.head());
                placed.add(new Decl(fn.name(), around, around.equals(IN_CLASS) ? "" : fn.owner(),
                        false));
            }
        }
        Set<String> includes = new TreeSet<>();
        for (Token t : c) {
            Matcher m = t.kind() == Token.Kind.DIRECTIVE ? INCLUDE.matcher(t.text()) : null;
            if (m != null && m.lookingAt()) {
                String named = m.group(1).replace('\\', '/');
                includes.add(named.substring(named.lastIndexOf('/') + 1));
            }
        }
        return new Facts(namespaces, paths, List.copyOf(aliases), List.copyOf(placed),
                List.copyOf(blocks), includes);
    }

    /**
     * The alias whose target begins at a code token. A target that begins with {@code ::} is
     * looked up outside every namespace.
     */
    private static Alias alias(List<Token> c, int from, String path, String outer) {
        StringBuilder target = new StringBuilder();
        for (int k = from; k < c.size() && !c.get(k).isPunct(";"); k++) {
            target.append(c.get(k).text());
        }
        boolean global = target.toString().startsWith("::");
        return new Alias(path, global ? "" : outer, target.toString().replaceFirst("^::", ""));
    }

    /** Whether the code token at k begins the declaration of a class, struct, union or enum. */
    private static boolean type(List<Token> c, int k) {
        Token t = c.get(k);
        if (!(t.isIdent("class") || t.isIdent("struct") || t.isIdent("union")
                || t.isIdent("enum")) || !c.get(k + 1).isIdent()) {
            return false;
        }
        int name = c.get(k + 1).isIdent("class") || c.get(k + 1).isIdent("struct") ? k + 2 : k + 1;
        if (name + 1 >= c.size() || !c.get(name).isIdent()) {
            return false;
        }
        Token after = c.get(name + 1);
        return after.isPunct("{") || after.isPunct(":") || after.isPunct(";")
                || after.isIdent("final");
    }

    /**
     * Whether the name at k is declared there: a type stands before it (a name, a closing
     * angle bracket, a star or an ampersand) and {@code =}, {@code ;}, {@code [} or a
     * parenthesis follows. A typedef, a variable, a data member and the prototype of a
     * function have this form.
     */
    private static boolean declared(List<Token> c, int k) {
        Token before = c.get(k - 1);
        Token after = c.get(k + 1);
        boolean typed = (before.isIdent() && !before.isIdent("return")
                && !before.isIdent("using") && !before.isIdent("namespace")
                && !before.isIdent("goto") && !before.isIdent("case"))
                || before.isPunct(">") || before.isPunct("*") || before.isPunct("&");
        return typed && (after.isPunct("=") || after.isPunct(";") || after.isPunct("[")
                || after.isPunct("("));
    }

    /** The name of the innermost class around a code token, or null. */
    private static String classAround(List<Block> blocks, int k) {
        String name = null;
        for (Block b : blocks) {
            name = b.open() < k && k < b.close() && b.type() != null ? b.type() : name;
        }
        return name;
    }

    /** The scope at a code token: {@link #IN_CLASS} inside a class, else the namespaces. */
    private static String scope(List<Block> blocks, int k) {
        List<String> names = new ArrayList<>();
        for (Block b : blocks) {
            if (b.open() < k && k < b.close()) {
                if (b.namespace() == null) {
                    return IN_CLASS;
                }
                if (!b.namespace().isEmpty()) {
                    names.add(b.namespace());
                }
            }
        }
        return String.join("::", names);
    }
}
