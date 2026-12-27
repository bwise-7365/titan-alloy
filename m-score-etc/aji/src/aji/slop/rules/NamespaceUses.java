package aji.slop.rules;

import aji.lex.Token;
import aji.names.CppFacts;
import aji.names.CppNames;
import aji.shape.Function;
import aji.shape.SourceFile;
import aji.text.Blocks;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * The names that one C++ file writes with their namespace, as {@link RepeatedNamespaceName}
 * reads them: the scope of every token, the using statements of the file, and each use with
 * its full name, the function it stands in, and whether a using statement covers it. The rule
 * decides on these; this class only reads.
 */
class NamespaceUses {

    static final Set<String> SPECIFIERS = Set.of("new", "const", "typename", "typedef",
            "static", "constexpr", "mutable", "extern", "inline", "volatile");
    static final Set<String> NO_TYPE = Set.of("return", "throw", "case", "else", "do",
            "co_return", "co_yield", "delete", "sizeof", "goto", "using", "namespace", "operator");

    /**
     * A using statement that the file has.
     *
     * @param name      the name of a declaration, or the namespace of a directive
     * @param directive whether it is {@code using namespace}
     * @param at        its first code token
     * @param reach     the last code token of the block that holds it: it covers up to there
     * @param function  the function whose body holds it, or -1
     */
    record Using(String name, boolean directive, int at, int reach, int function) {
    }

    /**
     * One use of a name.
     *
     * @param full     the name with every namespace from outside all of them, aliases
     *                 followed; null when it is not known
     * @param first    the code token of the first namespace
     * @param keep     the code token of the last name, which stays
     * @param function the function whose head or body holds the use, or -1
     * @param body     whether the use stands in the body of that function
     * @param called   whether the use is a call
     * @param typed    whether the use shows the name to be a type
     * @param around   the namespaces around the use, joined by {@code ::}
     * @param member   whether the use stands in a class or in a function of one
     * @param cover    the using statement that covers the use, or null
     */
    record Use(String name, String namespace, String last, String full, int first,
               int keep, int function, boolean body, boolean called, boolean typed,
               String around, boolean member, Using cover) {
    }

    final SourceFile file;
    final List<Token> c;
    final int[] match;
    final CppNames.Index ix;
    final boolean header;
    final List<Function> fns = new ArrayList<>();
    final int[] owner;
    final boolean[] inBody;
    final int[] enclosing;
    final List<Use> uses = new ArrayList<>();
    final List<Using> usings = new ArrayList<>();
    final Map<Integer, Map<String, String>> localAliases = new HashMap<>();
    final Map<String, String> seen;

    NamespaceUses(SourceFile file, CppNames.Index ix) {
        this.file = file;
        this.c = file.code();
        this.match = Blocks.partners(c);
        this.ix = ix;
        this.seen = ix.aliasesSeen(file.path());
        this.header = file.path().toLowerCase(Locale.ROOT)
                .matches(".*\\.(?:h|hh|hpp|hxx|inl|ipp|tcc)");
        this.owner = new int[c.size()];
        this.inBody = new boolean[c.size()];
        this.enclosing = new int[c.size()];
    }

    /** Reads the file: the scopes, the using statements, then the uses. */
    void read() {
        scopes();
        usings();
        uses();
    }

    /** Finds the function of every token (the outermost one) and the brace around it. */
    private void scopes() {
        Arrays.fill(owner, -1);
        int last = -1;

        for (Function fn : file.shape().functions()) {
            if (fn.head() <= last || fn.bodyClose() >= c.size()) {
                continue;                           // Inside another function
            }
            for (int k = fn.head(); k <= fn.bodyClose(); k++) {
                owner[k] = fns.size();
                inBody[k] = k > fn.bodyOpen();
            }
            fns.add(fn);
            last = fn.bodyClose();
        }

        Deque<Integer> open = new ArrayDeque<>();

        for (int k = 0; k < c.size(); k++) {
            if (c.get(k).isPunct("}") && !open.isEmpty()) {
                open.pop();
            }
            enclosing[k] = open.isEmpty() ? -1 : open.peek();
            if (c.get(k).isPunct("{")) {
                open.push(k);
            }
        }

        for (int k = 0; k + 2 < c.size(); k++) {            // The aliases inside functions
            if (inBody[k] && c.get(k).isIdent("namespace") && c.get(k + 1).isIdent()
                    && c.get(k + 2).isPunct("=")) {
                StringBuilder target = new StringBuilder();
                for (int j = k + 3; j < c.size() && !c.get(j).isPunct(";"); j++) {
                    target.append(c.get(j).text());
                }
                localAliases.computeIfAbsent(owner[k], n -> new HashMap<>())
                        .put(c.get(k + 1).text(), target.toString());
            }
        }
    }

    /**
     * The full name of a use at a token, or null. In the body of a function, an alias that
     * the body declares gives way to its target, which is looked up from the namespaces
     * around the function.
     */
    private String full(int k, String around, String name) {
        String first = name.split("::", 2)[0];
        String target;

        if (inBody[k]) {
            target = localAliases.getOrDefault(owner[k], Map.of()).get(first);
        } else {
            target = null;
        }

        String out;

        if (target == null) {
            out = ix.resolve(seen, around, name);
        } else {
            String rest = name.substring(first.length());
            out = ix.resolve(seen, target.startsWith("::") ? "" : around,
                    target.replaceFirst("^::", "") + rest);
        }

        return out;
    }

    /**
     * Reads the using declarations and directives of the file. An alias is none, and
     * neither is a using declaration in the body of a class, which names a member of a
     * base class.
     */
    private void usings() {
        for (int k = 0; k + 1 < c.size(); k++) {
            if (!c.get(k).isIdent("using") || c.get(k + 1).isIdent("enum")
                    || (!inBody[k] && CppFacts.inClass(file, k))) {
                continue;
            }
            boolean directive = c.get(k + 1).isIdent("namespace");
            int end = directive ? k + 2 : k + 1;
            StringBuilder b = new StringBuilder();
            boolean plain = true;
            while (end < c.size() && !c.get(end).isPunct(";")) {
                Token t = c.get(end);
                plain &= t.isIdent() || t.isPunct("::");
                b.append(t.isIdent("typename") ? "" : t.text());
                end++;
            }
            if (plain && end < c.size()) {
                int block = enclosing[k];
                int reach = block < 0 || match[block] < 0 ? c.size() - 1 : match[block];
                usings.add(new Using(b.toString().replaceFirst("^::", ""), directive, k, reach,
                        inBody[k] ? owner[k] : -1));
            }
        }
    }

    /**
     * The using statement that covers a name at a token: a declaration before a directive.
     * A statement may write the name as the use does or with all its namespaces.
     */
    private Using cover(String name, String namespace, String full, int at) {
        String fullSpace = full == null ? null : full.substring(0, full.lastIndexOf("::"));
        Using found = null;

        for (Using u : usings) {
            boolean reaches = u.at() < at && at <= u.reach();
            boolean named = u.name().equals(name) || u.name().equals(full);
            boolean spaced = u.name().equals(namespace) || u.name().equals(fullSpace);
            if (reaches && !u.directive() && named) {
                return u;
            }
            if (reaches && u.directive() && spaced && found == null) {
                found = u;
            }
        }

        return found;
    }

    /** Reads the names written with their namespace. */
    private void uses() {
        for (int k = 0; k + 2 < c.size(); k++) {
            if (!c.get(k).isIdent() || !c.get(k + 1).isPunct("::")
                    || (k > 0 && c.get(k - 1).isPunct("::"))) {
                continue;
            }
            List<String> names = new ArrayList<>(List.of(c.get(k).text()));
            int at = k;
            while (at + 2 < c.size() && c.get(at + 1).isPunct("::") && c.get(at + 2).isIdent()) {
                names.add(c.get(at + 2).text());
                at += 2;
            }
            int deep = namespaceDepth(names);
            Token before = k > 0 ? c.get(k - 1) : null;
            boolean stated = before != null && (before.isIdent("using")
                    || before.isIdent("namespace") || (before.isIdent("typename")
                    && k > 1 && c.get(k - 2).isIdent("using")));
            if (deep > 0 && !stated && !defined(k, at)) {
                int keep = k + 2 * deep;
                String name = String.join("::", names.subList(0, deep + 1));
                String namespace = String.join("::", names.subList(0, deep));
                Scope scope = scopeOf(k);
                String full = full(k, scope.around(), name);
                uses.add(new Use(name, namespace, names.get(deep), full, k, keep, owner[k],
                        inBody[k], called(keep), typed(k, keep), scope.around(),
                        scope.member(), cover(name, namespace, full, k)));
            }
            k = at;
        }
    }

    /**
     * How many of the names of a dotted name are namespaces: the first when the project
     * declares it, and each one behind it that is a namespace too, while a name is left
     * for what they qualify. Zero when the whole is a namespace alone.
     */
    private int namespaceDepth(List<String> names) {
        int deep = ix.namespace(names.get(0)) ? 1 : 0;
        while (deep > 0 && deep < names.size() - 1 && inner(names, deep)) {
            deep++;
        }
        return deep < names.size() && inner(names, deep) ? 0 : deep;
    }

    /**
     * Where a use stands: the namespaces around it, and whether it is in a class or in a
     * function of one.
     *
     * @param around the namespaces, joined by {@code ::}
     */
    private record Scope(String around, boolean member) {
    }

    /**
     * The scope of a use at a token. Inside a function defined with qualifiers, the
     * qualifiers that are namespaces count among the namespaces around the use, and any
     * other qualifier makes it a member.
     */
    private Scope scopeOf(int k) {
        String around = CppFacts.namespaceAt(file, k);
        boolean member = CppFacts.inClass(file, k);

        if (owner[k] < 0) {
            return new Scope(around, member);
        }

        int fnName = fns.get(owner[k]).nameToken();
        List<String> outer = new ArrayList<>();

        for (int j = fnName; j >= 2 && c.get(j - 1).isPunct("::")
                && c.get(j - 2).isIdent(); j -= 2) {
            outer.add(0, c.get(j - 2).text());
        }

        for (String q : outer) {
            if (ix.namespace(q) && !member) {
                around = around.isEmpty() ? q : around + "::" + q;
            } else {
                member = true;
            }
        }

        return new Scope(around, member);
    }

    /** Whether the name at a position behind the first is a namespace too. */
    private boolean inner(List<String> names, int at) {
        return ix.namespace(names.get(at)) || (names.get(0).equals("std")
                && CppNames.STD.contains(names.get(at)));
    }

    /**
     * Whether a dotted name is the one that a definition gives its qualifier to: the name
     * of a function in its own head, or, outside the functions, a name that a type
     * precedes and that {@code =}, {@code ;}, a bracket or a parenthesis follows.
     */
    private boolean defined(int first, int last) {
        if (owner[first] >= 0) {
            return !inBody[first] && last == fns.get(owner[first]).nameToken();
        }
        Token before = first > 0 ? c.get(first - 1) : null;
        Token after = last + 1 < c.size() ? c.get(last + 1) : null;
        boolean typed = before != null && ((before.isIdent()
                && !SPECIFIERS.contains(before.text()) && !NO_TYPE.contains(before.text()))
                || before.isPunct(">") || before.isPunct("*") || before.isPunct("&"));
        return typed && after != null && (after.isPunct("=") || after.isPunct(";")
                || after.isPunct("(") || after.isPunct("[") || after.isPunct("{"));
    }

    /** The token behind the template arguments that begin at k, or k when none begin. */
    private int pastArguments(int k) {
        if (k >= c.size() || !c.get(k).isPunct("<")) {
            return k;
        }

        int open = 0;

        for (int j = k; j < c.size() && j < k + 80; j++) {
            Token t = c.get(j);
            if (t.isPunct("<")) {
                open++;
            } else if (t.isPunct(">")) {
                open--;
                if (open == 0) {
                    return j + 1;
                }
            } else if (t.isPunct(";") || t.isPunct("{") || t.isPunct("}")) {
                return k;
            }
        }

        return k;
    }

    private boolean called(int keep) {
        int after = pastArguments(keep + 1);
        return after < c.size() && c.get(after).isPunct("(");
    }

    /** Whether a use shows a type: a specifier before it, or a declared name behind it. */
    private boolean typed(int first, int keep) {
        if (first > 0 && c.get(first - 1).isIdent()
                && SPECIFIERS.contains(c.get(first - 1).text())) {
            return true;
        }

        int after = pastArguments(keep + 1);

        if (after + 1 >= c.size()) {
            return false;
        }

        Token t = c.get(after);
        Token next = c.get(after + 1);
        boolean name = t.isIdent() && !NO_TYPE.contains(t.text());
        boolean pointed = (t.isPunct("*") || t.isPunct("&")) && (next.isIdent()
                || next.isPunct(")") || next.isPunct(",") || next.isPunct(">")
                || next.isPunct("*") || next.isPunct("&"));
        boolean closed = after > keep + 1 && (t.isPunct(">") || t.isPunct(",")
                || t.isPunct(")") || t.isPunct(";"));
        return name || pointed || closed || t.isPunct("::");
    }

    /** Whether a token is a name that stands bare: no qualifier and no object before it. */
    private boolean bareAt(String last, int k) {
        if (k == 0 || !c.get(k).isIdent(last)) {
            return false;
        }

        Token before = c.get(k - 1);
        return !(before.isPunct("::") || before.isPunct(".")
                || (before.isPunct(">") && k > 1 && c.get(k - 2).isPunct("-")));
    }

    /** Whether a name stands bare somewhere in a range of code tokens. */
    boolean bare(String last, int from, int to) {
        for (int k = from; k <= to && k < c.size(); k++) {
            if (bareAt(last, k)) {
                return true;
            }
        }

        return false;
    }

    /**
     * Whether the function of a use declares the last name itself, as a parameter or a
     * local name: a type stands before the bare name, and {@code =}, {@code ;}, a
     * bracket, a parenthesis, a comma or a colon follows. The namespace is needed there.
     */
    boolean local(Use u) {
        if (u.function() < 0) {
            return false;
        }

        Function fn = fns.get(u.function());

        for (int k = fn.head() + 1; k < fn.bodyClose(); k++) {
            if (!bareAt(u.last(), k)) {
                continue;
            }
            Token before = c.get(k - 1);
            Token after = c.get(k + 1);
            boolean typed = (before.isIdent() && !SPECIFIERS.contains(before.text())
                    && !NO_TYPE.contains(before.text())) || before.isPunct(">")
                    || before.isPunct("*") || before.isPunct("&");
            if (typed && (after.isPunct("=") || after.isPunct(";") || after.isPunct("[")
                    || after.isPunct("(") || after.isPunct(")") || after.isPunct(",")
                    || after.isPunct("{") || after.isPunct(":"))) {
                return true;
            }
        }

        return false;
    }

    /**
     * Whether a declaration of the last name is found at a use before one that stands
     * outside every function: the use stands in a namespace that declares the last name
     * itself, or in a class or a function of one while some class of the project
     * declares the last name.
     */
    boolean hiddenAt(Use u) {
        Set<String> where = ix.scopes(u.last());

        if (u.member() && where.contains(CppFacts.IN_CLASS)) {
            return true;
        }

        String path = u.around();

        while (!path.isEmpty()) {
            if (where.contains(path) && !path.equals(u.namespace())) {
                return true;
            }
            int cut = path.lastIndexOf("::");
            path = cut < 0 ? "" : path.substring(0, cut);
        }

        return false;
    }

    /** Whether a name is known to be a type without looking at its uses. */
    boolean type(Use one) {
        return ix.type(one.last()) || (one.namespace().equals("std")
                && CppNames.STD_TYPES.contains(one.last()));
    }
}
