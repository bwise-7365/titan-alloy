package aji.slop;

import aji.lex.Token;
import aji.shape.Corpus;
import aji.shape.SourceFile;

import java.lang.reflect.Field;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;

/**
 * What the Java files of a project declare and import, and what a name written in one of them
 * stands for, as far as the text shows it. The rules that shorten a qualified name need it,
 * and no rule may depend on another.
 *
 * <p>Nothing is compiled. A type of the project is known by its declaration in a file of the
 * corpus. A type of the JDK is known to the JDK that runs aji, which is asked without loading
 * the class for use. A name that neither shows stays unresolved, and a rule then offers no
 * patch for it.
 */
public final class JavaNames {

    private JavaNames() {
    }

    /**
     * An import.
     *
     * @param name  what is imported, without {@code .*}
     * @param first the code token {@code import}
     * @param last  the code token {@code ;}
     */
    public record Import(String name, boolean isStatic, boolean star, int first, int last) {

        /** The last name, which the file may then write bare. */
        public String simple() {
            return name.substring(name.lastIndexOf('.') + 1);
        }

        /** The package or type that holds what is imported. */
        public String owner() {
            int dot = name.lastIndexOf('.');
            return dot < 0 ? "" : name.substring(0, dot);
        }
    }

    /**
     * A type that a file declares.
     *
     * @param open          the code token that opens its body
     * @param close         the code token that closes it
     * @param supers        the last names of the types it extends or implements
     * @param constants     its fields that are static and final, by name
     * @param enumConstants the constants of an enum
     */
    public record Type(String fqn, String simple, boolean topLevel, int open, int close,
                       Set<String> supers, Set<String> constants, Set<String> enumConstants) {
    }

    /**
     * The head and the types of one file.
     *
     * @param packageEnd the code token that ends the package statement, or -1
     * @param bodyStart  the first code token after the package statement and the imports
     */
    public record Facts(String pkg, List<Import> imports, int packageEnd, int bodyStart,
                        List<Type> types) {
    }

    /**
     * A dotted name in the code of a file, read from a name that no dot precedes.
     *
     * @param first the code token of the first name; the others follow two tokens apart
     */
    public record Chain(int first, List<String> names) {

        /** The code token of the name at a position. */
        public int token(int position) {
            return first + 2 * position;
        }
    }

    private static final Map<SourceFile, Facts> FACTS =
            Collections.synchronizedMap(new IdentityHashMap<>());

    /** The facts of a file; read once for each file object. */
    public static Facts of(SourceFile f) {
        Facts known = FACTS.get(f);
        if (known == null) {
            known = read(f);
            FACTS.put(f, known);
        }
        return known;
    }

    private static Facts read(SourceFile f) {
        List<Token> c = f.code();
        int[] match = Blocks.partners(c);
        String pkg = "";
        int packageEnd = -1;
        List<Import> imports = new ArrayList<>();
        int k = 0;
        while (k < c.size() && (c.get(k).isIdent("package") || c.get(k).isIdent("import"))) {
            int end = k;
            while (end < c.size() && !c.get(end).isPunct(";")) {
                end++;
            }
            if (end >= c.size()) {
                break;
            }
            if (c.get(k).isIdent("package")) {
                pkg = dotted(c, k + 1, end - 1);
                packageEnd = end;
            } else {
                boolean isStatic = c.get(k + 1).isIdent("static");
                boolean star = c.get(end - 1).isPunct("*");
                String name = dotted(c, isStatic ? k + 2 : k + 1, star ? end - 3 : end - 1);
                if (!name.isEmpty()) {
                    imports.add(new Import(name, isStatic, star, k, end));
                }
            }
            k = end + 1;
        }
        return new Facts(pkg, List.copyOf(imports), packageEnd, k, types(c, match, pkg, k));
    }

    private static String dotted(List<Token> c, int first, int last) {
        StringBuilder b = new StringBuilder();
        for (int k = first; k <= last; k++) {
            b.append(c.get(k).text());
        }
        return b.toString();
    }

    private static List<Type> types(List<Token> c, int[] match, String pkg, int from) {
        List<Type> out = new ArrayList<>();
        Deque<String> names = new ArrayDeque<>();
        Deque<Integer> closes = new ArrayDeque<>();
        for (int k = from; k + 1 < c.size(); k++) {
            while (!closes.isEmpty() && closes.peek() < k) {
                closes.pop();
                names.pop();
            }
            if (!declares(c, k)) {
                continue;
            }
            int open = k + 2;
            while (open < c.size() && !c.get(open).isPunct("{") && !c.get(open).isPunct(";")) {
                open = c.get(open).isPunct("(") && match[open] > open ? match[open] + 1 : open + 1;
            }
            if (open >= c.size() || !c.get(open).isPunct("{") || match[open] < 0) {
                continue;
            }
            String simple = c.get(k + 1).text();
            List<String> outer = new ArrayList<>(names);
            Collections.reverse(outer);
            String owner = (pkg.isEmpty() ? "" : pkg + ".")
                    + (outer.isEmpty() ? "" : String.join(".", outer) + ".");
            Set<String> constants = new TreeSet<>();
            Set<String> enumConstants = new TreeSet<>();
            members(c, match, open, match[open], c.get(k).isIdent("interface"),
                    c.get(k).isIdent("enum"), constants, enumConstants);
            out.add(new Type(owner + simple, simple, outer.isEmpty(), open, match[open],
                    supers(c, k + 2, open), constants, enumConstants));
            names.push(simple);
            closes.push(match[open]);
            k = open;
        }
        return List.copyOf(out);
    }

    /** Whether the code token at k begins the declaration of a class, interface, enum or record. */
    private static boolean declares(List<Token> c, int k) {
        Token t = c.get(k);
        boolean word = t.isIdent("class") || t.isIdent("interface") || t.isIdent("enum")
                || t.isIdent("record");
        if (!word || !c.get(k + 1).isIdent()
                || (k > 0 && (c.get(k - 1).isPunct(".") || c.get(k - 1).isPunct("::")))) {
            return false;
        }
        return !t.isIdent("record") || (k + 2 < c.size()
                && (c.get(k + 2).isPunct("(") || c.get(k + 2).isPunct("<")));
    }

    /** The last names of the types named after {@code extends} and {@code implements}. */
    private static Set<String> supers(List<Token> c, int from, int open) {
        Set<String> out = new TreeSet<>();
        boolean reading = false;
        int angle = 0;
        for (int k = from; k < open; k++) {
            Token t = c.get(k);
            if (t.isIdent("extends") || t.isIdent("implements")) {
                reading = angle == 0 || reading;
            } else if (t.isIdent("permits")) {
                reading = false;
            } else if (t.isPunct("<")) {
                angle++;
            } else if (t.isPunct(">")) {
                angle--;
            } else if (reading && angle == 0 && t.isIdent() && !c.get(k + 1).isPunct(".")) {
                out.add(t.text());
            }
        }
        return out;
    }

    /** Reads the static final fields and the enum constants that stand directly in a body. */
    private static void members(List<Token> c, int[] match, int open, int close,
                                boolean isInterface, boolean isEnum, Set<String> constants,
                                Set<String> enumConstants) {
        boolean head = isEnum;
        int member = open + 1;
        for (int k = open + 1; k < close; k++) {
            Token t = c.get(k);
            if ((t.isPunct("(") || t.isPunct("{")) && match[k] > k) {
                boolean body = t.isPunct("{") && !head && !c.get(k - 1).isPunct("=")
                        && !c.get(k - 1).isPunct("]");
                k = match[k];
                member = body ? k + 1 : member;
            } else if (t.isPunct(";")) {
                head = false;
                member = k + 1;
            } else if (head && t.isIdent()
                    && (k - 1 == open || c.get(k - 1).isPunct(","))) {
                enumConstants.add(t.text());
            } else if (!head && t.isIdent() && k - 1 > open
                    && (c.get(k + 1).isPunct("=") || c.get(k + 1).isPunct(";")
                    || c.get(k + 1).isPunct(","))
                    && (c.get(k - 1).isIdent() || c.get(k - 1).isPunct(">")
                    || c.get(k - 1).isPunct("]"))
                    && (isInterface || (Blocks.names(c, member, k, "static")
                    && Blocks.names(c, member, k, "final")))) {
                constants.add(t.text());
            }
        }
    }

    /** The dotted names of two or more parts in the code of a file, after its imports. */
    public static List<Chain> chains(SourceFile f) {
        List<Token> c = f.code();
        List<Chain> out = new ArrayList<>();
        for (int k = of(f).bodyStart(); k < c.size(); k++) {
            if (!c.get(k).isIdent() || (k > 0 && c.get(k - 1).isPunct("."))) {
                continue;
            }
            List<String> names = new ArrayList<>(List.of(c.get(k).text()));
            int at = k;
            while (at + 2 < c.size() && c.get(at + 1).isPunct(".") && c.get(at + 2).isIdent()) {
                names.add(c.get(at + 2).text());
                at += 2;
            }
            if (names.size() > 1) {
                out.add(new Chain(k, List.copyOf(names)));
            }
            k = at;
        }
        return out;
    }

    /** The code tokens, after the imports, at which a name stands bare: no dot before it. */
    public static List<Integer> bare(SourceFile f, String name) {
        List<Token> c = f.code();
        List<Integer> out = new ArrayList<>();
        for (int k = of(f).bodyStart(); k < c.size(); k++) {
            if (c.get(k).isIdent(name) && (k == 0 || !c.get(k - 1).isPunct("."))) {
                out.add(k);
            }
        }
        return out;
    }

    /** Whether a name begins with a capital letter, as the name of a type does. */
    public static boolean capital(String name) {
        return Character.isUpperCase(name.charAt(0));
    }

    /** Whether a name is written as a constant is: capitals, digits and underscores. */
    public static boolean shout(String name) {
        return name.length() > 1 && name.matches("[A-Z][A-Z0-9_]*");
    }

    // ---- the project as a whole -------------------------------------------------------------

    /** The types of a corpus. */
    public static final class Index {

        private final Map<String, Type> types = new HashMap<>();
        private final Map<String, Set<String>> top = new HashMap<>();
        private final Map<String, Set<String>> bySimple = new HashMap<>();

        /** The type of the project with a fully qualified name, or null. */
        public Type type(String fqn) {
            return types.get(fqn);
        }

        /** Whether a package of the project declares a top-level type of a name. */
        public boolean inPackage(String pkg, String simple) {
            return top.getOrDefault(pkg, Set.of()).contains(simple);
        }

        /** Whether the project has a package of a name. */
        public boolean hasPackage(String pkg) {
            return top.containsKey(pkg);
        }

        /** The fully qualified names of the project's types with a last name. */
        public Set<String> named(String simple) {
            return bySimple.getOrDefault(simple, Set.of());
        }

        /** How many types of the project have a member type of a last name. */
        public int nested(String simple) {
            int n = 0;
            for (String fqn : named(simple)) {
                n += types.get(fqn).topLevel() ? 0 : 1;
            }
            return n;
        }
    }

    private static Corpus indexed;
    private static Index index;

    /** The index of a corpus; built once for each corpus object. */
    public static synchronized Index index(Corpus corpus) {
        if (corpus != indexed) {
            Index ix = new Index();
            for (SourceFile f : corpus.files()) {
                Facts facts = of(f);
                ix.top.computeIfAbsent(facts.pkg(), k -> new HashSet<>());
                for (Type t : facts.types()) {
                    ix.types.putIfAbsent(t.fqn(), t);
                    ix.bySimple.computeIfAbsent(t.simple(), k -> new TreeSet<>()).add(t.fqn());
                    if (t.topLevel()) {
                        ix.top.get(facts.pkg()).add(t.simple());
                    }
                }
            }
            indexed = corpus;
            index = ix;
        }
        return index;
    }

    /** Whether the JDK that runs aji has a class of a binary name. */
    public static boolean jdk(String binaryName) {
        return load(binaryName) != null;
    }

    private static Class<?> load(String binaryName) {
        try {
            return Class.forName(binaryName, false, ClassLoader.getPlatformClassLoader());
        } catch (ClassNotFoundException | LinkageError ex) {
            return null;
        }
    }

    /**
     * The fully qualified name of the type that a bare name stands for in a file, by the order
     * of the language: a type the file declares, a single import, a type of the file's package,
     * an import of everything in a package or type, {@code java.lang}. Null when nothing that
     * can be read gives the name, or when two imports of everything give it.
     */
    public static String resolve(Facts facts, Index ix, String simple) {
        Set<String> found = new LinkedHashSet<>();
        for (Type t : facts.types()) {
            if (t.simple().equals(simple)) {
                found.add(t.fqn());
            }
        }
        if (!found.isEmpty()) {
            return found.size() == 1 ? found.iterator().next() : null;
        }
        for (Import i : facts.imports()) {
            if (!i.isStatic() && !i.star() && i.simple().equals(simple)) {
                return i.name();
            }
        }
        if (ix.inPackage(facts.pkg(), simple)) {
            return facts.pkg().isEmpty() ? simple : facts.pkg() + "." + simple;
        }
        for (Import i : facts.imports()) {
            if (!i.star()) {
                continue;
            }
            String name = i.name() + "." + simple;
            boolean member = ix.type(i.name()) != null && ix.type(name) != null;
            boolean inPackage = !i.isStatic() && (ix.inPackage(i.name(), simple) || jdk(name));
            if (member || inPackage || (load(i.name()) != null && jdk(i.name() + "$" + simple))) {
                found.add(name);
            }
        }
        if (found.isEmpty() && jdk("java.lang." + simple)) {
            return "java.lang." + simple;
        }
        return found.size() == 1 ? found.iterator().next() : null;
    }

    /**
     * The types that give a file's own types a member of a name by inheritance: a member type,
     * a static final field or an enum constant of a type that one of them extends or
     * implements, however far up. A type of the project is read from its file and a type of
     * the JDK from the JDK; a type that is neither is passed over, which the rules state among
     * what they did not check.
     *
     * @return the fully qualified names of the types that declare the member
     */
    public static Set<String> inherited(Facts facts, Index ix, String member) {
        Set<String> out = new TreeSet<>();
        Set<String> seen = new HashSet<>();
        Deque<String> open = new ArrayDeque<>();
        for (Type t : facts.types()) {
            for (String s : t.supers()) {
                String fqn = resolve(facts, ix, s);
                if (fqn != null) {
                    open.push(fqn);
                } else {
                    ix.named(s).forEach(open::push);
                }
            }
        }
        while (!open.isEmpty()) {
            String fqn = open.pop();
            if (!seen.add(fqn)) {
                continue;
            }
            Type t = ix.type(fqn);
            if (t != null) {
                if (ix.type(fqn + "." + member) != null || t.constants().contains(member)
                        || t.enumConstants().contains(member)) {
                    out.add(fqn);
                }
                for (String s : t.supers()) {
                    ix.named(s).forEach(open::push);
                }
            } else {
                jdkMember(fqn, member, out);
            }
        }
        return out;
    }

    /** Adds the classes of the JDK, from one class upward, that declare a member of a name. */
    private static void jdkMember(String fqn, String member, Set<String> out) {
        Class<?> start = load(fqn);
        Deque<Class<?>> open = new ArrayDeque<>();
        Set<Class<?>> seen = new HashSet<>();
        if (start != null) {
            open.push(start);
        }
        while (!open.isEmpty()) {
            Class<?> k = open.pop();
            if (!seen.add(k)) {
                continue;
            }
            try {
                for (Class<?> m : k.getDeclaredClasses()) {
                    if (m.getSimpleName().equals(member)) {
                        out.add(k.getName().replace('$', '.'));
                    }
                }
                for (Field f : k.getDeclaredFields()) {
                    if (f.getName().equals(member)) {
                        out.add(k.getName().replace('$', '.'));
                    }
                }
            } catch (LinkageError | SecurityException ex) {
                continue;                               // the class cannot be read; passed over
            }
            if (k.getSuperclass() != null) {
                open.push(k.getSuperclass());
            }
            for (Class<?> i : k.getInterfaces()) {
                open.push(i);
            }
        }
    }

    /** Whether a type of the JDK, named with dots, has a member type of a name. */
    public static boolean jdkMemberType(String fqn, String member) {
        Class<?> k = load(fqn);
        if (k == null) {
            return false;
        }
        try {
            for (Class<?> m : k.getDeclaredClasses()) {
                if (m.getSimpleName().equals(member)) {
                    return true;
                }
            }
        } catch (LinkageError | SecurityException ex) {
            return false;
        }
        return false;
    }

    // ---- the edits to the imports -----------------------------------------------------------

    /**
     * The edit that puts import lines into a file: behind its last import of the same kind,
     * else behind its last import, else behind the package statement with a blank line
     * between, else at the top. Null when the statement they would follow shares its line
     * with other code.
     *
     * @param lines the import statements, without line ends
     */
    public static Fix.Edit addImports(SourceFile f, List<String> lines, boolean isStatic) {
        Facts facts = of(f);
        String eol = Edits.eol(f);
        StringBuilder text = new StringBuilder();
        lines.forEach(l -> text.append(l).append(eol));
        Import after = null;
        for (Import i : facts.imports()) {
            if (i.isStatic() == isStatic || after == null || after.isStatic() != isStatic) {
                after = i;
            }
        }
        if (after == null && facts.packageEnd() < 0) {
            return new Fix.Edit(0, 0, text.toString());
        }
        int last = after == null ? facts.packageEnd() : after.last();
        int first = after == null ? 0 : after.first();
        if (!Edits.wholeLines(f, first, last)) {
            return null;
        }
        int line = f.code().get(last).line();
        if (line >= f.lineStarts().length) {
            return new Fix.Edit(f.text().length(), f.text().length(), eol + text);
        }
        int at = f.lineStarts()[line];
        return new Fix.Edit(at, at, after == null ? eol + text : text.toString());
    }

    /**
     * The edit that takes a single import of a type out of a file, when the edits of a patch
     * leave the type's last name in no code and no comment, so that the import would be
     * reported as one that nothing names. Null when the name still stands somewhere, when the
     * file has no such import, or when the import shares its line with other code.
     *
     * @param gone the code tokens that the patch deletes
     */
    public static Fix.Edit dropImport(SourceFile f, String fqn, Set<Integer> gone) {
        Facts facts = of(f);
        Import found = null;
        for (Import i : facts.imports()) {
            if (!i.isStatic() && !i.star() && i.name().equals(fqn)) {
                found = i;
            }
        }
        if (found == null || !Edits.wholeLines(f, found.first(), found.last())) {
            return null;
        }
        String simple = found.simple();
        List<Token> c = f.code();
        for (int k = facts.bodyStart(); k < c.size(); k++) {
            if (c.get(k).isIdent(simple) && !gone.contains(k)) {
                return null;
            }
        }
        Pattern word = Pattern.compile("(?<![A-Za-z0-9_$])" + Pattern.quote(simple)
                + "(?![A-Za-z0-9_$])");
        for (Token t : f.tokens()) {
            if (t.isComment() && word.matcher(t.text()).find()) {
                return null;
            }
        }
        return Edits.deleteLines(f, c.get(found.first()).line(), c.get(found.last()).line());
    }
}
