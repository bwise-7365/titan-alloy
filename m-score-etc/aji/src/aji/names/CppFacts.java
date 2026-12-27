package aji.names;

import aji.lex.Token;
import aji.shape.Function;
import aji.shape.SourceFile;
import aji.text.Blocks;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What one C++ file declares and includes, read from the form of its text; {@link CppNames}
 * says which forms are read and joins the files of a project.
 *
 * @param namespaces the names of the namespaces that the file declares
 * @param paths      the namespaces declared outside the bodies of functions, each with the
 *                   namespaces around it
 * @param aliases    the namespace aliases declared outside the bodies of functions
 * @param decls      the declared names, each with its scope
 * @param blocks     the namespaces and the classes, by their braces
 * @param includes   the names of the included files, without their folders
 */
public record CppFacts(Set<String> namespaces, Set<String> paths, List<CppFacts.Alias> aliases,
                List<CppFacts.Decl> decls, List<CppFacts.Block> blocks, Set<String> includes) {

    /** The scope of a name declared in a class: every class counts as one scope. */
    public static final String IN_CLASS = "(class)";

    /**
     * A brace block that is a namespace or a class.
     *
     * @param namespace the names of a namespace, joined by {@code ::}; null for a class
     * @param type      the name of a class; null for a namespace
     */
    record Block(int open, int close, String namespace, String type) {
    }

    /**
     * @param scope the namespaces around the declaration, joined by {@code ::}; "" for none;
     *              {@link #IN_CLASS} inside a class
     * @param owner for a function defined with a qualifier, the qualifier; "" otherwise
     * @param type  whether the declaration is of a class, struct, union, enum or alias
     */
    record Decl(String name, String scope, String owner, boolean type) {
    }

    /**
     * A namespace alias outside the bodies of functions.
     *
     * @param path   the alias with the namespaces around it, joined by {@code ::}
     * @param scope  the namespaces around it, where its target is looked up
     * @param target the namespace it names, as written
     */
    record Alias(String path, String scope, String target) {
    }

    private static final Pattern INCLUDE = Pattern.compile("#\\s*include\\s*[<\"]([^>\"]+)[>\"]");

    private static final Map<SourceFile, CppFacts> FACTS =
            Collections.synchronizedMap(new IdentityHashMap<>());

    /** The facts of a file; read once for each file object. */
    static CppFacts of(SourceFile file) {
        CppFacts facts = FACTS.get(file);

        if (facts == null) {
            facts = read(file);
            FACTS.put(file, facts);
        }

        return facts;
    }

    /** The namespaces around a code token of a file, joined by {@code ::}; "" for none. */
    public static String namespaceAt(SourceFile f, int token) {
        return namespaceIn(of(f).blocks(), token);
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
        return classAround(of(f).blocks(), token) != null;
    }

    private static CppFacts read(SourceFile file) {
        Scan scan = new Scan(file);
        scan.blocksAndNamespaces();
        List<Decl> placed = new ArrayList<>(scan.enumerators());
        scan.declarationsOutsideFunctions(placed);
        scan.functionDeclarations(placed);
        return new CppFacts(scan.namespaces, scan.paths, List.copyOf(scan.aliases),
                List.copyOf(placed), List.copyOf(scan.blocks), includes(scan.c));
    }

    /** One file as it is read: the tokens, and what the first pass over them found. */
    private static final class Scan {
        final SourceFile f;
        final List<Token> c;
        final int[] match;
        final boolean[] inFunction;
        final Set<String> namespaces = new TreeSet<>();
        final Set<String> paths = new TreeSet<>();
        final List<Alias> aliases = new ArrayList<>();
        final List<Decl> decls = new ArrayList<>();     // The enumerators, each at its token
        final List<Block> blocks = new ArrayList<>();

        Scan(SourceFile file) {
            this.f = file;
            this.c = file.code();
            this.match = Blocks.partners(c);
            this.inFunction = new boolean[c.size()];

            for (Function fn : file.shape().functions()) {
                for (int k = fn.bodyOpen(); k <= fn.bodyClose() && k < c.size(); k++) {
                    inFunction[k] = true;
                }
            }
        }

        /** The first pass: the namespaces, the aliases, the classes and the enumerators. */
        void blocksAndNamespaces() {
            for (int k = 0; k + 1 < c.size(); k++) {
                Token t = c.get(k);
                if (t.isIdent("namespace") && !(k > 0 && c.get(k - 1).isIdent("using"))) {
                    namespaceAt(k);
                } else if (type(c, k) && !inFunction[k]) {
                    typeAt(k);
                }
            }
        }

        /** Reads a namespace at k: its names, its path or alias, and its block. */
        private void namespaceAt(int k) {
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
        }

        /** Reads a class, struct, union or enum at k: its block, or the enumerators of an enum. */
        private void typeAt(int k) {
            Token t = c.get(k);
            int name;

            if (c.get(k + 1).isIdent("class") || c.get(k + 1).isIdent("struct")) {
                name = k + 2;
            } else {
                name = k + 1;
            }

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

        /** The enumerators with their scopes, now that the blocks are known. */
        List<Decl> enumerators() {
            List<Decl> placed = new ArrayList<>();

            for (Decl d : decls) {
                placed.add(new Decl(d.name(),
                        scope(blocks, Integer.parseInt(d.owner().substring(1))), "", false));
            }

            return placed;
        }

        /** The types, aliases and names declared outside the bodies of functions. */
        void declarationsOutsideFunctions(List<Decl> placed) {
            for (int k = 0; k + 1 < c.size(); k++) {
                if (inFunction[k]) {
                    continue;
                }
                Token t = c.get(k);
                if (t.isPunct("(") && match[k] > k) {
                    k = match[k];
                } else if (type(c, k)) {
                    int name;

                    if (c.get(k + 1).isIdent("class") || c.get(k + 1).isIdent("struct")) {
                        name = k + 2;
                    } else {
                        name = k + 1;
                    }

                    boolean friend = k > 0 && c.get(k - 1).isIdent("friend");
                    if (name < c.size() && c.get(name).isIdent() && !friend) {
                        placed.add(new Decl(c.get(name).text(), scope(blocks, k), "", true));
                    }
                } else if (t.isIdent("using") && c.get(k + 1).isIdent() && k + 2 < c.size()
                        && c.get(k + 2).isPunct("=")) {
                    placed.add(new Decl(c.get(k + 1).text(), scope(blocks, k), "", true));
                } else if (t.isIdent() && k > 0 && declared(c, k)
                        && !t.text().equals(classAround(blocks, k))) {
                    placed.add(new Decl(t.text(), scope(blocks, k), "", false));
                }
            }
        }

        /**
         * The functions with bodies, but for constructors, destructors, operators and nested ones.
         */
        void functionDeclarations(List<Decl> placed) {
            for (Function fn : f.shape().functions()) {
                boolean nested = fn.head() > 0 && inFunction[fn.head()];
                boolean maker = fn.name().equals(fn.owner()) || fn.name().startsWith("~")
                        || fn.name().startsWith("operator");
                if (!nested && !maker) {
                    String around = scope(blocks, fn.head());
                    String owner = around.equals(IN_CLASS) ? "" : fn.owner();
                    placed.add(new Decl(fn.name(), around, owner, false));
                }
            }
        }
    }

    /** The file names that the include directives of a file name, without their folders. */
    private static Set<String> includes(List<Token> code) {
        Set<String> includes = new TreeSet<>();

        for (Token t : code) {
            Matcher m = t.kind() == Token.Kind.DIRECTIVE ? INCLUDE.matcher(t.text()) : null;
            if (m != null && m.lookingAt()) {
                String named = m.group(1).replace('\\', '/');
                includes.add(named.substring(named.lastIndexOf('/') + 1));
            }
        }

        return includes;
    }

    /**
     * The alias whose target begins at a code token. A target that begins with {@code ::} is
     * looked up outside every namespace.
     */
    private static Alias alias(List<Token> code, int from, String path, String outer) {
        StringBuilder target = new StringBuilder();

        for (int k = from; k < code.size() && !code.get(k).isPunct(";"); k++) {
            target.append(code.get(k).text());
        }

        boolean global = target.toString().startsWith("::");
        return new Alias(path, global ? "" : outer, target.toString().replaceFirst("^::", ""));
    }

    /** Whether the code token at k begins the declaration of a class, struct, union or enum. */
    private static boolean type(List<Token> code, int k) {
        Token t = code.get(k);

        if (!(t.isIdent("class") || t.isIdent("struct") || t.isIdent("union")
                || t.isIdent("enum")) || !code.get(k + 1).isIdent()) {
            return false;
        }

        int name;

        if (code.get(k + 1).isIdent("class") || code.get(k + 1).isIdent("struct")) {
            name = k + 2;
        } else {
            name = k + 1;
        }

        if (name + 1 >= code.size() || !code.get(name).isIdent()) {
            return false;
        }

        Token after = code.get(name + 1);
        return after.isPunct("{") || after.isPunct(":") || after.isPunct(";")
                || after.isIdent("final");
    }

    /**
     * Whether the name at k is declared there: a type stands before it (a name, a closing
     * angle bracket, a star or an ampersand) and {@code =}, {@code ;}, {@code [} or a
     * parenthesis follows. A typedef, a variable, a data member and the prototype of a
     * function have this form.
     */
    private static boolean declared(List<Token> code, int k) {
        Token before = code.get(k - 1);
        Token after = code.get(k + 1);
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
