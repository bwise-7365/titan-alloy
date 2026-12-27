package aji.names;

import aji.lex.Token;
import aji.shape.SourceFile;
import aji.text.Blocks;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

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
     * One import directive of a file, with the code tokens it stands between.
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
    public static Facts of(SourceFile file) {
        Facts known = FACTS.get(file);

        if (known == null) {
            known = read(file);
            FACTS.put(file, known);
        }

        return known;
    }

    private static Facts read(SourceFile file) {
        List<Token> code = file.code();
        int[] match = Blocks.partners(code);
        String pkg = "";
        int packageEnd = -1;
        List<Import> imports = new ArrayList<>();
        int k = 0;

        while (k < code.size() && (code.get(k).isIdent("package")
                || code.get(k).isIdent("import"))) {
            int end = k;
            while (end < code.size() && !code.get(end).isPunct(";")) {
                end++;
            }
            if (end >= code.size()) {
                break;
            }
            if (code.get(k).isIdent("package")) {
                pkg = dotted(code, k + 1, end - 1);
                packageEnd = end;
            } else {
                boolean isStatic = code.get(k + 1).isIdent("static");
                boolean star = code.get(end - 1).isPunct("*");
                String name = dotted(code, isStatic ? k + 2 : k + 1, star ? end - 3 : end - 1);
                if (!name.isEmpty()) {
                    imports.add(new Import(name, isStatic, star, k, end));
                }
            }
            k = end + 1;
        }

        return new Facts(pkg, List.copyOf(imports), packageEnd, k, types(code, match, pkg, k));
    }

    private static String dotted(List<Token> code, int first, int last) {
        StringBuilder b = new StringBuilder();
        for (int k = first; k <= last; k++) {
            b.append(code.get(k).text());
        }
        return b.toString();
    }

    private static List<Type> types(List<Token> code, int[] match, String pkg, int from) {
        List<Type> out = new ArrayList<>();
        Deque<String> names = new ArrayDeque<>();
        Deque<Integer> closes = new ArrayDeque<>();

        for (int k = from; k + 1 < code.size(); k++) {
            // The types that ended before this token no longer stand around it.
            while (!closes.isEmpty() && closes.peek() < k) {
                closes.pop();
                names.pop();
            }
            if (!declares(code, k)) {
                continue;
            }
            int open = k + 2;
            while (open < code.size() && !code.get(open).isPunct("{")
                    && !code.get(open).isPunct(";")) {
                if (code.get(open).isPunct("(") && match[open] > open) {
                    open = match[open] + 1;
                } else {
                    open = open + 1;
                }
            }
            if (open >= code.size() || !code.get(open).isPunct("{") || match[open] < 0) {
                continue;
            }
            String simple = code.get(k + 1).text();
            List<String> outer = new ArrayList<>(names);
            Collections.reverse(outer);
            String owner = (pkg.isEmpty() ? "" : pkg + ".")
                    + (outer.isEmpty() ? "" : String.join(".", outer) + ".");
            Set<String> constants = new TreeSet<>();
            Set<String> enumConstants = new TreeSet<>();
            members(code, match, open, match[open], code.get(k).isIdent("interface"),
                    code.get(k).isIdent("enum"), constants, enumConstants);
            out.add(new Type(owner + simple, simple, outer.isEmpty(), open, match[open],
                    supers(code, k + 2, open), constants, enumConstants));
            names.push(simple);
            closes.push(match[open]);
            k = open;
        }

        return List.copyOf(out);
    }

    /** Whether the code token at k begins the declaration of a class, interface, enum or record. */
    private static boolean declares(List<Token> code, int k) {
        Token t = code.get(k);
        boolean word = t.isIdent("class") || t.isIdent("interface") || t.isIdent("enum")
                || t.isIdent("record");

        if (!word || !code.get(k + 1).isIdent()
                || (k > 0 && (code.get(k - 1).isPunct(".") || code.get(k - 1).isPunct("::")))) {
            return false;
        }

        return !t.isIdent("record") || (k + 2 < code.size()
                && (code.get(k + 2).isPunct("(") || code.get(k + 2).isPunct("<")));
    }

    /** The last names of the types named after {@code extends} and {@code implements}. */
    private static Set<String> supers(List<Token> code, int from, int open) {
        Set<String> out = new TreeSet<>();
        boolean reading = false;
        int angle = 0;

        for (int k = from; k < open; k++) {
            Token t = code.get(k);
            if (t.isIdent("extends") || t.isIdent("implements")) {
                reading = angle == 0 || reading;
            } else if (t.isIdent("permits")) {
                reading = false;
            } else if (t.isPunct("<")) {
                angle++;
            } else if (t.isPunct(">")) {
                angle--;
            } else if (reading && angle == 0 && t.isIdent() && !code.get(k + 1).isPunct(".")) {
                out.add(t.text());
            }
        }

        return out;
    }

    /** Reads the static final fields and the enum constants that stand directly in a body. */
    private static void members(List<Token> code, int[] match, int open, int close,
                                boolean isInterface, boolean isEnum, Set<String> constants,
                                Set<String> enumConstants) {
        boolean head = isEnum;
        int member = open + 1;

        for (int k = open + 1; k < close; k++) {
            Token t = code.get(k);
            if ((t.isPunct("(") || t.isPunct("{")) && match[k] > k) {
                boolean body = t.isPunct("{") && !head && !code.get(k - 1).isPunct("=")
                        && !code.get(k - 1).isPunct("]");
                k = match[k];
                member = body ? k + 1 : member;
            } else if (t.isPunct(";")) {
                head = false;
                member = k + 1;
            } else if (head && t.isIdent()
                    && (k - 1 == open || code.get(k - 1).isPunct(","))) {
                enumConstants.add(t.text());
            } else if (!head && k - 1 > open && field(code, k)
                    && (isInterface || (Blocks.names(code, member, k, "static")
                    && Blocks.names(code, member, k, "final")))) {
                constants.add(t.text());
            }
        }
    }

    /** Whether the token at k is the name of a field where it is declared. */
    private static boolean field(List<Token> code, int k) {
        Token before = code.get(k - 1);
        Token after = code.get(k + 1);
        return code.get(k).isIdent()
                && (after.isPunct("=") || after.isPunct(";") || after.isPunct(","))
                && (before.isIdent() || before.isPunct(">") || before.isPunct("]"));
    }

    /** The dotted names of two or more parts in the code of a file, after its imports. */
    public static List<Chain> chains(SourceFile file) {
        List<Token> code = file.code();
        List<Chain> out = new ArrayList<>();

        for (int k = of(file).bodyStart(); k < code.size(); k++) {
            if (!code.get(k).isIdent() || (k > 0 && code.get(k - 1).isPunct("."))) {
                continue;
            }
            List<String> names = new ArrayList<>(List.of(code.get(k).text()));
            int at = k;
            while (at + 2 < code.size() && code.get(at + 1).isPunct(".")
                    && code.get(at + 2).isIdent()) {
                names.add(code.get(at + 2).text());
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
    public static List<Integer> bare(SourceFile file, String name) {
        List<Token> code = file.code();
        List<Integer> out = new ArrayList<>();

        for (int k = of(file).bodyStart(); k < code.size(); k++) {
            if (code.get(k).isIdent(name) && (k == 0 || !code.get(k - 1).isPunct("."))) {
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
}
