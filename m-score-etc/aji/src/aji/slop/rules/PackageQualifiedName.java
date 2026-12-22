package aji.slop.rules;

import aji.lex.Lexer;
import aji.lex.Token;
import aji.names.JavaIndex;
import aji.names.JavaIndex.Index;
import aji.names.JavaNames;
import aji.names.JavaNames.Chain;
import aji.names.JavaNames.Facts;
import aji.names.JavaNames.Import;
import aji.shape.SourceFile;
import aji.slop.Finding;
import aji.slop.Fix;
import aji.slop.Rule;
import aji.slop.Rules;
import aji.slop.edits.ImportEdits;
import aji.style.Feature;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/**
 * Rule 31 (README Section 23): a type that the code of a Java file writes with its package, as in
 * {@code java.util.Set<String>}. The fix imports the type and writes it without the package.
 *
 * <p>A dotted name is read as a package and a type when the part before the type is known to
 * be a package: the project has it, an import of the file names it, or the JDK that runs aji
 * has the type in it. A name that only looks like one is passed over, since a variable and
 * its fields are written the same way.
 *
 * <p>The rule is a matter of the author's style and runs only where the baseline shows the
 * habit: it writes a type with its package at most twice in 1000 code lines (README
 * Section 23). The option {@code always="true"} makes it run without a baseline.
 *
 * <p>One finding covers the types of a file. A type is reported only when the bare name
 * stands for that type already, or for nothing: no other type of that name is declared,
 * imported or in the file's package, the bare name is written nowhere, and no type that the
 * file's types inherit from has a member of the name, as far as the project and the JDK
 * show. Where the bare name is not free, the package is needed and the type is no finding.
 * Of two types with the same last name in one file, the one written more often is imported
 * and the other left. The patch changes code tokens and is checked on tokens.
 */
public final class PackageQualifiedName implements Rule {

    private static final Info INFO = Rules.info("package-qualified-name");

    /** The baseline has the habit when it writes at most this many such names in 1000 lines. */
    public static final double HABIT_PER_1000 = 2.0;

    /** One use: the code tokens from {@code first} up to {@code keep} go, and keep stays. */
    private record Use(int first, int keep) {
    }

    /** A type with its uses in the file. */
    private static final class Name {
        private final String fqn;
        private final String simple;
        private final List<Use> uses = new ArrayList<>();
        private boolean needsImport;
        private boolean refused;

        Name(String fqn) {
            this.fqn = fqn;
            this.simple = fqn.substring(fqn.lastIndexOf('.') + 1);
        }
    }

    @Override
    public Info info() {
        return INFO;
    }

    @Override
    public void find(Context context, SourceFile file, Sink sink) {
        if (context.corpus().dialect() != Lexer.Dialect.JAVA || !Rule.rareIn1000(context,
                INFO.id(), Feature.QUALIFIED_NAMES, HABIT_PER_1000)) {
            return;
        }

        Facts facts = JavaNames.of(file);
        Index index = JavaIndex.index(context.corpus());
        Map<String, Name> names = new LinkedHashMap<>();

        for (Chain chain : JavaNames.chains(file)) {
            int at = type(chain, facts, index);
            if (at > 0) {
                String fqn = String.join(".", chain.names().subList(0, at + 1));
                names.computeIfAbsent(fqn, Name::new).uses
                        .add(new Use(chain.first(), chain.token(at)));
            }
        }

        List<Name> chosen = new ArrayList<>();

        for (Name n : names.values()) {
            boolean loses = false;
            for (Name other : names.values()) {
                loses |= other != n && other.simple.equals(n.simple)
                        && other.uses.size() >= n.uses.size();
            }
            boolean has = n.fqn.equals(JavaIndex.resolve(facts, index, n.simple));
            if ((has || !loses) && !taken(facts, n)) {
                clear(file, facts, index, n);
                if (!n.refused) {
                    chosen.add(n);
                }
            }
        }

        report(file, chosen, sink);
    }

    /**
     * The position of the type in a chain that begins with a package, or 0: the first name
     * with a capital whose names before it are a package that is known.
     */
    private static int type(Chain chain, Facts facts, Index index) {
        List<String> n = chain.names();

        if (JavaNames.capital(n.get(0)) || n.get(0).equals("this") || n.get(0).equals("super")) {
            return 0;
        }

        for (int at = 1; at < n.size(); at++) {
            if (!JavaNames.capital(n.get(at))) {
                continue;
            }
            String pkg = String.join(".", n.subList(0, at));
            boolean known = index.inPackage(pkg, n.get(at)) || pkg.equals(facts.pkg())
                    || JavaIndex.jdk(pkg + "." + n.get(at));
            for (Import i : facts.imports()) {
                known |= !i.isStatic() && (i.star() ? i.name() : i.owner()).equals(pkg);
            }
            if (known) {
                return at;
            }
        }

        return 0;
    }

    /** Whether the file imports another type with the same last name: that one has the name. */
    private static boolean taken(Facts facts, Name n) {
        for (Import i : facts.imports()) {
            if (!i.isStatic() && !i.star() && i.simple().equals(n.simple)
                    && !i.name().equals(n.fqn)) {
                return true;
            }
        }

        return false;
    }

    /** Decides whether the bare name would stand for the type, and whether to import it. */
    private static void clear(SourceFile file, Facts facts, Index index, Name n) {
        String now = JavaIndex.resolve(facts, index, n.simple);
        n.refused = now == null ? !JavaNames.bare(file, n.simple).isEmpty() : !now.equals(n.fqn);
        // A member that the file inherits hides an import of the same name.
        n.refused |= !JavaIndex.inherited(facts, index, n.simple).isEmpty();
        n.needsImport = now == null;
    }

    private static void report(SourceFile file, List<Name> chosen, Sink sink) {
        List<Token> code = file.code();
        List<Name> patched = new ArrayList<>(chosen);
        TreeSet<String> lines = new TreeSet<>();

        for (Name n : patched) {
            if (n.needsImport) {
                lines.add("import " + n.fqn + ";");
            }
        }

        List<Fix.Edit> edits = new ArrayList<>();
        Fix.Edit add;

        if (lines.isEmpty()) {
            add = null;
        } else {
            add = ImportEdits.addImports(file, new ArrayList<>(lines), false);
        }

        if (add != null) {
            edits.add(add);
        } else if (!lines.isEmpty()) {                  // The imports share their lines
            patched.removeIf(n -> n.needsImport);
        }

        if (patched.isEmpty()) {
            return;
        }

        int line = Integer.MAX_VALUE;
        List<String> shown = new ArrayList<>();

        for (Name n : patched) {
            shown.add(n.fqn + " (" + n.uses.size() + ")");
            for (Use u : n.uses) {
                edits.add(new Fix.Edit(code.get(u.first()).start(), code.get(u.keep()).start(),
                        ""));
                line = Math.min(line, code.get(u.first()).line());
            }
        }

        boolean one = patched.size() == 1;
        sink.report(new Finding(INFO.id(), file.path(), line, line, "", 1.0,
                        (one ? "a type is" : patched.size() + " types are") + " written with "
                                + (one ? "its" : "their") + " package: " + String.join(", ",
                                shown)),
                Fix.patch(edits, "import " + (one ? "the type" : "each type")
                                + " and write it without the package, as the author's own code"
                                + " does",
                        List.of("the bare name stands for the type already, or for nothing in"
                                        + " the file",
                                "no type of the project or of the JDK that a type of the file"
                                        + " inherits from has a member of the name"),
                        List.of("that no type from outside the project that a type of the"
                                        + " file inherits from has a member of the name",
                                "that the project builds")));
    }
}
