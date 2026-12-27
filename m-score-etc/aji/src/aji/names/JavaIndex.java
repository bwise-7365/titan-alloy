package aji.names;

import aji.names.JavaNames.Facts;
import aji.names.JavaNames.Import;
import aji.names.JavaNames.Type;
import aji.shape.Corpus;
import aji.shape.SourceFile;

import java.lang.reflect.Field;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * The types of a Java project taken together, with those of the JDK that runs aji: which type
 * a bare name stands for in a file, and which members a type inherits. What one file declares
 * is read by {@link JavaNames}.
 */
public final class JavaIndex {

    private JavaIndex() {
    }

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
            for (SourceFile file : corpus.files()) {
                Facts facts = JavaNames.of(file);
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

    /**
     * The class of a binary name, or null when the JDK has none. The class loader has no way to
     * ask: it answers "there is no such class" with an exception, so nothing is hidden here.
     */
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
    public static String resolve(Facts facts, Index index, String simple) {
        Set<String> found = new LinkedHashSet<>();

        // The language gives the nearest declaration the name, so the first kind that has it
        // decides.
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

        if (index.inPackage(facts.pkg(), simple)) {
            return facts.pkg().isEmpty() ? simple : facts.pkg() + "." + simple;
        }

        for (Import i : facts.imports()) {
            if (i.star() && gives(i, index, simple)) {
                found.add(i.name() + "." + simple);
            }
        }

        if (found.isEmpty() && jdk("java.lang." + simple)) {
            return "java.lang." + simple;
        }

        return found.size() == 1 ? found.iterator().next() : null;
    }

    /** Whether an import of everything in a package or a type gives a type of a name. */
    private static boolean gives(Import i, Index ix, String simple) {
        String name = i.name() + "." + simple;
        boolean member = ix.type(i.name()) != null && ix.type(name) != null;
        boolean inPackage = !i.isStatic() && (ix.inPackage(i.name(), simple) || jdk(name));
        return member || inPackage || (load(i.name()) != null && jdk(i.name() + "$" + simple));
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
    public static Set<String> inherited(Facts facts, Index index, String member) {
        Set<String> out = new TreeSet<>();
        Set<String> seen = new HashSet<>();
        Deque<String> open = new ArrayDeque<>();

        for (Type t : facts.types()) {
            for (String s : t.supers()) {
                // A supertype that cannot be told apart from others of its name is followed in
                // every reading, since a missed member would make a patch wrong.
                String fqn = resolve(facts, index, s);
                if (fqn != null) {
                    open.push(fqn);
                } else {
                    index.named(s).forEach(open::push);
                }
            }
        }

        while (!open.isEmpty()) {
            String fqn = open.pop();
            if (!seen.add(fqn)) {
                continue;
            }
            Type t = index.type(fqn);
            if (t != null) {
                if (index.type(fqn + "." + member) != null || t.constants().contains(member)
                        || t.enumConstants().contains(member)) {
                    out.add(fqn);
                }
                for (String s : t.supers()) {
                    index.named(s).forEach(open::push);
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
                // The declared members alone: the inherited ones come from the classes that are
                // read next.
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
                continue;                               // The class cannot be read; passed over
            }
            if (k.getSuperclass() != null) {
                open.push(k.getSuperclass());
            }
            for (Class<?> i : k.getInterfaces()) {
                open.push(i);
            }
        }
    }

    /**
     * Whether a type of the JDK, named with dots, has a member type of a name. A class whose
     * members the JDK does not give out counts as one without them.
     */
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
}
