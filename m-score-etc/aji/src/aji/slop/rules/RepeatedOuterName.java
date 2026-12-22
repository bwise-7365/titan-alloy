package aji.slop.rules;

import aji.lex.Lexer;
import aji.lex.Token;
import aji.names.JavaIndex;
import aji.names.JavaIndex.Index;
import aji.names.JavaNames;
import aji.names.JavaNames.Chain;
import aji.names.JavaNames.Facts;
import aji.names.JavaNames.Import;
import aji.names.JavaNames.Type;
import aji.shape.SourceFile;
import aji.slop.Finding;
import aji.slop.Fix;
import aji.slop.Rule;
import aji.slop.Rules;
import aji.slop.edits.ImportEdits;
import aji.style.Feature;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * Rule 30 (README Section 23): a name that a Java file writes with its outer class more than five
 * times, as in {@code Itinerary.Stop}. The fix imports the name and writes it bare.
 *
 * <p>Two kinds of name are read:
 * <ul>
 * <li>a member type, of the project or of the JDK ({@code Map.Entry});</li>
 * <li>a static final field of a class of the project ({@code Itinerary.RANGE_TOL}), which
 * the fix imports with {@code import static}. A constant of the JDK keeps its class, which
 * carries its meaning ({@code Double.MAX_VALUE}), and so does the constant of an enum.</li>
 * </ul>
 *
 * <p>Not reported:
 * <ul>
 * <li>a member type whose last name two or more types of the project give to a member, as
 * the {@code DataField} of each reader: bare, the name would say too little;</li>
 * <li>a member type with the name of a class of {@code java.lang}, as
 * {@code Point2D.Double}: bare, it would be taken for that class;</li>
 * <li>of two names with the same last part in one file, the one written less often, and both
 * when they are written equally often. The one written more often is imported, and where
 * the file imports one of them already, the other is left.</li>
 * </ul>
 *
 * <p>The rule is a matter of the author's style and runs only where the baseline shows the
 * habit: at most half of the baseline's names written with an outer class belong to a name
 * written so more than five times in its file (README Section 23). The option
 * {@code always="true"} makes it run without a baseline, and {@code limit} sets another
 * number than five.
 *
 * <p>One finding covers the names of a file, so that its patch can also take out an import
 * that the shortened names leave unused. A name is reported only when the bare name stands
 * for nothing else in the file: it is written bare nowhere, no other import brings it, and no
 * type that the file's types inherit from has a member of the name, as far as the project
 * and the JDK show. Where the bare name is not free, the outer class is needed and the name
 * is no finding. Inside the class that declares the name, the
 * bare name is the member itself and no import is added; elsewhere in that class's file the
 * name is left as it is. The patch changes code tokens and is checked on tokens.
 */
public final class RepeatedOuterName implements Rule {

    private static final Info INFO = Rules.info("repeated-outer-name");

    /** A name written with its outer class more often than this in one file is reported. */
    public static final int LIMIT = 5;

    /** One use: the code tokens from {@code first} up to {@code keep} go, and keep stays. */
    private record Use(int first, int keep, String outer) {
    }

    /** A name with its uses in the file. */
    private static final class Name {
        private final String owner;
        private final String simple;
        private final boolean constant;
        private final List<Use> uses = new ArrayList<>();
        private boolean needsImport;
        private boolean refused;

        Name(String owner, String simple, boolean constant) {
            this.owner = owner;
            this.simple = simple;
            this.constant = constant;
        }

        String shown() {
            return owner.substring(owner.lastIndexOf('.') + 1) + "." + simple + " ("
                    + uses.size() + ")";
        }
    }

    @Override
    public Info info() {
        return INFO;
    }

    @Override
    public void find(Context context, SourceFile file, Sink sink) {
        if (context.corpus().dialect() != Lexer.Dialect.JAVA
                || !Rule.rare(context, INFO.id(), Feature.REPEATED_OUTER_NAMES)) {
            return;
        }

        int limit = (int) Rule.option(context, INFO.id(), "limit", LIMIT);
        Facts facts = JavaNames.of(file);
        Index index = JavaIndex.index(context.corpus());
        List<Token> code = file.code();
        List<Use[]> read = new ArrayList<>();               // Per chain: as a constant, as a type
        List<Name[]> names = new ArrayList<>();
        Map<String, Name> constants = new LinkedHashMap<>();
        Map<String, Name> types = new LinkedHashMap<>();

        for (Chain chain : JavaNames.chains(file)) {
            String first = chain.names().get(0);
            String owner = JavaNames.capital(first) ? JavaIndex.resolve(facts, index, first) : null;
            if (owner == null) {
                continue;
            }
            Name constant = within(facts, chain, constant(code, chain, owner, index));
            Name type = within(facts, chain, type(code, chain, owner, index));
            // Outer.Inner.NAME can lose one qualifier or two, by the class that declares the
            // constant.
            int deep = constant != null && constant.owner.equals(owner) ? 1 : 2;
            Use[] uses = new Use[2];
            if (constant != null) {
                uses[0] = new Use(chain.first(), chain.token(deep), owner);
            }
            if (type != null) {
                uses[1] = new Use(chain.first(), chain.token(1), owner);
            }
            read.add(uses);
            names.add(new Name[] {constant, type});
            if (constant != null) {
                constants.computeIfAbsent(constant.owner + "." + constant.simple, k -> constant)
                        .uses.add(read.get(read.size() - 1)[0]);
            }
        }

        List<Name> chosen = judge(file, facts, index, constants, limit);

        // A use goes to one name. A constant that is imported by itself leaves nothing for its
        // outer class.
        Set<Integer> claimed = new HashSet<>();

        for (Name n : chosen) {
            n.uses.forEach(u -> claimed.add(u.first()));
        }

        for (int k = 0; k < read.size(); k++) {
            Use u = read.get(k)[1];
            Name type = names.get(k)[1];
            if (u != null && !claimed.contains(u.first())) {
                types.computeIfAbsent(type.owner + "." + type.simple, key -> type).uses.add(u);
            }
        }

        // A name such as Builder or Entry that several types have says nothing without its outer
        // class.
        types.values().removeIf(n -> index.nested(n.simple) >= 2);
        chosen.addAll(judge(file, facts, index, types, limit));
        report(file, chosen, limit, sink);
    }

    /**
     * A name as its chain uses it, or null where the chain stands in the file that declares
     * the name's class and outside that class: there the name needs its class, and an import
     * of a member of a private class would not compile.
     */
    private static Name within(Facts facts, Chain chain, Name n) {
        for (Type t : facts.types()) {
            if (n != null && t.fqn().equals(n.owner)
                    && (chain.first() < t.open() || chain.first() > t.close())) {
                return null;
            }
        }

        return n;
    }

    /** The chain read as a static final field of a class of the project, or null. */
    private static Name constant(List<Token> code, Chain chain, String owner, Index index) {
        List<String> n = chain.names();

        for (int at = 1; at <= 2 && at < n.size(); at++) {
            String holder = at == 1 ? owner : owner + "." + n.get(1);
            Type t = index.type(holder);
            boolean called = chain.token(at) + 1 < code.size()
                    && code.get(chain.token(at) + 1).isPunct("(");
            if (JavaNames.shout(n.get(at)) && !called && t != null
                    && t.constants().contains(n.get(at))
                    && index.type(holder + "." + n.get(at)) == null) {
                return new Name(holder, n.get(at), true);
            }
            if (!JavaNames.capital(n.get(at))) {
                return null;
            }
        }

        return null;
    }

    /** The chain read as a member type of the class its first name stands for, or null. */
    private static Name type(List<Token> code, Chain chain, String owner, Index index) {
        String inner = chain.names().get(1);

        if (!JavaNames.capital(inner)) {
            return null;
        }

        boolean member;

        if (index.type(owner) != null) {
            member = index.type(owner + "." + inner) != null;
        } else if (JavaIndex.jdk(owner)) {
            member = JavaIndex.jdkMemberType(owner, inner);
        } else {
            member = !JavaNames.shout(inner);               // A type by the way it is written
        }

        int after = chain.token(1) + 1;
        boolean called = after < code.size() && code.get(after).isPunct("(");
        boolean made = chain.first() > 0 && code.get(chain.first() - 1).isIdent("new");
        return member && (!called || made) ? new Name(owner, inner, false) : null;
    }

    /**
     * The names written more often than the limit, without those that lose to a name of the
     * same last part and those whose bare name is not free.
     */
    private static List<Name> judge(SourceFile file, Facts facts, Index index,
                                    Map<String, Name> names, int limit) {
        List<Name> out = new ArrayList<>();

        for (Name n : names.values()) {
            boolean loses = false;
            for (Name other : names.values()) {
                loses |= other != n && other.simple.equals(n.simple)
                        && other.uses.size() >= n.uses.size();
            }
            if (n.uses.size() > limit && (!loses || imported(facts, n)) && !taken(facts, n)) {
                clear(file, facts, index, n);
                if (!n.refused) {
                    out.add(n);
                }
            }
        }

        return out;
    }

    /** Whether the file imports another name with the same last part: that one won the name. */
    private static boolean taken(Facts facts, Name n) {
        for (Import i : facts.imports()) {
            if (i.isStatic() == n.constant && !i.star() && i.simple().equals(n.simple)
                    && !i.name().equals(n.owner + "." + n.simple)) {
                return true;
            }
        }

        return false;
    }

    /** Whether the file imports the name already, alone or with all the members of its class. */
    private static boolean imported(Facts facts, Name n) {
        for (Import i : facts.imports()) {
            String imported = i.star() ? n.owner : n.owner + "." + n.simple;
            if (i.isStatic() == n.constant && i.name().equals(imported)) {
                return true;
            }
        }

        return false;
    }

    /** Decides whether the bare name would stand for the same thing, and whether to import. */
    private static void clear(SourceFile file, Facts facts, Index index, Name n) {
        boolean imported = imported(facts, n);
        Type own = null;
        int declared = 0;

        for (Type t : facts.types()) {
            own = t.fqn().equals(n.owner) ? t : own;

            if (t.simple().equals(n.simple) || (!t.fqn().equals(n.owner)
                    && (t.constants().contains(n.simple) || t.enumConstants()
                    .contains(n.simple)))) {
                declared++;
            }
        }

        for (int k : JavaNames.bare(file, n.simple)) {
            boolean inside = own != null && k > own.open() && k < own.close();
            n.refused |= !inside && !imported;
        }

        Set<String> from = new TreeSet<>(JavaIndex.inherited(facts, index, n.simple));
        from.remove(n.owner);
        n.refused |= !from.isEmpty() || (own != null && declared > (n.constant ? 0 : 1));
        n.refused |= !n.constant && JavaIndex.jdk("java.lang." + n.simple);
        n.needsImport = own == null && !imported;
    }

    private static void report(SourceFile file, List<Name> chosen, int limit, Sink sink) {
        List<Token> code = file.code();
        List<Name> patched = new ArrayList<>(chosen);
        List<Fix.Edit> edits = new ArrayList<>();

        for (boolean isStatic : new boolean[] {false, true}) {
            TreeSet<String> lines = new TreeSet<>();
            for (Name n : patched) {
                if (n.needsImport && n.constant == isStatic) {
                    lines.add("import " + (isStatic ? "static " : "") + n.owner + "." + n.simple
                            + ";");
                }
            }
            Fix.Edit add;

            if (lines.isEmpty()) {
                add = null;
            } else {
                add = ImportEdits.addImports(file, new ArrayList<>(lines), isStatic);
            }

            if (add != null) {
                edits.add(add);
            } else if (!lines.isEmpty()) {              // The imports share their lines
                patched.removeIf(n -> n.needsImport && n.constant == isStatic);
            }
        }

        if (patched.isEmpty()) {
            return;
        }

        Set<Integer> gone = new HashSet<>();
        Set<String> outers = new TreeSet<>();
        int line = Integer.MAX_VALUE;

        for (Name n : patched) {
            for (Use u : n.uses) {
                edits.add(new Fix.Edit(code.get(u.first()).start(), code.get(u.keep()).start(),
                        ""));
                for (int k = u.first(); k < u.keep(); k++) {
                    gone.add(k);
                }
                outers.add(u.outer());
                line = Math.min(line, code.get(u.first()).line());
            }
        }

        // The import of an outer class that nothing names any more would be the next finding.
        for (String outer : outers) {
            Fix.Edit drop = ImportEdits.dropImport(file, outer, gone);
            if (drop != null) {
                edits.add(drop);
            }
        }

        boolean one = patched.size() == 1;
        List<String> shown = new ArrayList<>();
        patched.forEach(n -> shown.add(n.shown()));
        sink.report(new Finding(INFO.id(), file.path(), line, line, "", 1.0,
                        (one ? "a name is" : patched.size() + " names are") + " written with "
                                + (one ? "its" : "their") + " outer class more than " + limit
                                + " times" + (one ? "" : " each") + ": " + String.join(", ",
                                shown)),
                Fix.patch(edits, "import " + (one ? "the name" : "each name")
                                + " and write it bare",
                        List.of("the bare name stands for nothing else in the file: it is"
                                        + " written bare nowhere and no other import brings it",
                                "no type of the project or of the JDK that a type of the file"
                                        + " inherits from has a member of the name"),
                        List.of("that no type from outside the project that a type of the"
                                        + " file inherits from has a member of the name",
                                "that the project builds")));
    }
}
