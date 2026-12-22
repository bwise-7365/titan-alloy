package aji.slop.rules;

import aji.lex.Lexer;
import aji.lex.Token;
import aji.names.CppNames;
import aji.shape.Function;
import aji.shape.SourceFile;
import aji.slop.Finding;
import aji.slop.Fix;
import aji.slop.Rule;
import aji.slop.Rules;
import aji.slop.edits.Edits;
import aji.style.Feature;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * Rule 32 (README Section 24): a name that C++ code writes with its namespace where {@code using}
 * would do, as {@code std::vector}. The fix writes the name bare, and declares it with {@code
 * using} where no declaration is there. Three cases are read:
 *
 * <ul>
 * <li>a using statement of the file covers the name already: a using declaration for it, or
 * a using directive for its namespace, stands before the use and reaches it. The namespace
 * goes, however few the uses are;</li>
 * <li>a source file: a name written with its namespace more than five times in the file,
 * wherever the uses stand, is declared at the top of the file, behind the includes and the
 * using statements that are there. The declaration stands outside every namespace, so it
 * writes the full name: the namespaces around a use that writes {@code detail::Arg} inside
 * {@code namespace app} go in front ({@code using app::detail::Arg;}), and an alias gives way
 * to the namespace it names. It is put in only where a file that the file includes declares
 * the name, or the name is of {@code std} or of a namespace from outside the project; what
 * only the file itself declares, or an alias inside a function, does not yet stand at the
 * top. A header gets no such declaration, since it would reach every file that includes the
 * header;</li>
 * <li>a function: a name written so more than five times in the body of one function, and
 * not declared for its file, is declared at the start of that body, as written. This also
 * serves the functions in headers. A name whose first namespace is an alias that the body
 * itself declares is left alone, since the declaration would stand before the alias.</li>
 * </ul>
 *
 * <p>A name is the namespaces and the first name behind them: {@code std::chrono::seconds},
 * and {@code KBase::KMatrix} in {@code KBase::KMatrix::map}. A namespace is one that the
 * project declares, {@code std}, or one that the project file names with the option
 * {@code namespaces}. A name written with a class is no finding: {@code using} cannot
 * shorten a member of a class. A definition written with its qualifier is left as it is.
 *
 * <p>Three kinds of name are refused:
 * <ul>
 * <li>two names of one scope with the same last part and other namespaces: neither gets a
 * declaration;</li>
 * <li>a bare name that may stand for something else. The scope writes it bare with no using
 * statement that covers it. Or another declaration of the last name would be found first at
 * a use, or would clash: one outside every namespace that the file sees through its
 * includes; one in a namespace around a use; for a use in a class or in a function of one, a
 * member of any class of the project; in the function of a use, a parameter or a local name;
 * and, under a using directive, the same last name in another namespace that the file also
 * has a directive for. The code could then mean something else and still compile. No
 * finding;</li>
 * <li>a function: where every use of the name is a call, the finding has advice and no
 * patch. A call without its namespace is also looked up in the namespaces of its arguments
 * and can reach another function. A name has a patch where it is known to be a type: the
 * project declares a class, struct, enum or alias of that name, the name is one of the types
 * of {@code std} that {@code CppNames} lists, or some use declares something with it.</li>
 * </ul>
 *
 * <p>The rule is a matter of the author's style and runs only where the baseline shows the
 * habit: at most half of the namespaces that a file of the baseline writes out are written
 * out more than five times in it (README Section 24). The option {@code always="true"} makes
 * it run without a baseline, and {@code limit} sets another number than five.
 *
 * <p>A patch changes code tokens and is checked on tokens. The declarations are read from
 * the text of the project and not compiled, and what a library outside the project declares
 * is not seen at all. Every finding says so and asks for the project to be compiled after
 * the patch.
 */
public final class RepeatedNamespaceName implements Rule {

    private static final Info INFO = Rules.info("repeated-namespace-name");

    /** A name written with its namespace more often than this in one scope is reported. */
    public static final int LIMIT = 5;

    /** What every patch of the rule leaves to the reader. */
    static final List<String> LEFT = List.of(
            "that no library outside the project declares the last name: aji reads only the"
                    + " files of the project, and a using statement can clash with such a name"
                    + " or change what the bare name means",
            "that the project compiles and its tests pass: compile it after the patch");

    private static final String WARNING = " (compile afterwards: what a library outside the"
            + " project declares is not seen)";

    /** What a scope decides for one name. */
    private static final class Choice {
        private final String name;
        private final List<NamespaceUses.Use> uses = new ArrayList<>();
        private boolean advice;

        Choice(String name) {
            this.name = name;
        }

        String shown() {
            return name + " (" + uses.size() + ")";
        }
    }

    @Override
    public Info info() {
        return INFO;
    }

    @Override
    public void find(Context context, SourceFile file, Sink sink) {
        if (context.corpus().dialect() != Lexer.Dialect.CPP
                || !Rule.rare(context, INFO.id(), Feature.REPEATED_QUALIFIER)) {
            return;
        }

        new Reading(context, file, sink).run();
    }

    /** The namespaces from outside the project that the rule's line in the project file names. */
    private static Set<String> named(Context context) {
        String value = context.option(INFO.id(), "namespaces");
        Set<String> out = new TreeSet<>();

        if (value != null) {
            for (String part : value.split("[,\\s]+")) {
                if (!part.isEmpty()) {
                    out.add(part);
                }
            }
        }

        return out;
    }

    /** One file as the rule reads it, and what it decides on. */
    private static final class Reading extends NamespaceUses {
        private final Sink sink;
        private final int limit;

        Reading(Context context, SourceFile file, Sink sink) {
            super(file, CppNames.index(context.corpus(), named(context)));
            this.sink = sink;
            this.limit = (int) Rule.option(context, INFO.id(), "limit", LIMIT);
        }

        void run() {
            read();
            covered();
            List<Use> open = new ArrayList<>(uses);
            open.removeIf(u -> u.cover() != null);
            Set<String> settled = header ? new HashSet<>() : wholeFile(open);
            functions(open, settled);
        }

        // ---- a using statement is there already ---------------------------------------------

        /**
         * The uses that a using statement of the file covers. A use keeps its namespace where
         * it is needed: its function declares the last name itself, or the using statement
         * stands outside the functions and another declaration is found first at the use.
         * Under a directive alone, a name keeps its namespace where the bare name could be
         * taken two ways: the file sees a declaration of the last name outside every
         * namespace, or has a directive for another namespace that declares it.
         */
        private void covered() {
            Set<String> directed = new HashSet<>();

            for (Using u : usings) {
                if (u.directive()) {
                    directed.add(u.name());
                }
            }

            Map<String, Choice> byName = new LinkedHashMap<>();

            for (Use u : uses) {
                if (u.cover() != null && !local(u)
                        && !(u.cover().function() < 0 && hiddenAt(u))) {
                    byName.computeIfAbsent(u.name(), Choice::new).uses.add(u);
                }
            }

            List<Choice> patched = new ArrayList<>();
            List<Choice> advised = new ArrayList<>();

            for (Choice ch : byName.values()) {
                if (!twoWays(ch, directed)) {
                    (onlyCalled(ch) ? advised : patched).add(ch);
                }
            }

            boolean one = patched.size() == 1;
            report(patched, new ArrayList<>(), "",
                    (one ? "a name is" : patched.size() + " names are") + " written with "
                            + (one ? "its" : "their") + " namespace where a using statement of"
                            + " the file covers " + (one ? "it" : "them"),
                    "write " + (one ? "the name" : "each name") + " bare, as the using statement"
                            + " of the file provides",
                    List.of("a using statement stands before each use and reaches it",
                            "no declaration of the last name that the text of the project shows"
                                    + " is found before that statement at a use",
                            "the function of a use declares no name of its own with the last"
                                    + " name"));
            advise(advised, true, "", "called with the namespace where a using statement of the"
                    + " file covers the name");
        }

        /**
         * Whether a name that a directive covers could be taken two ways when it stands bare:
         * the file sees a declaration of it outside every namespace, or has a directive for
         * another namespace that declares it.
         */
        private boolean twoWays(Choice ch, Set<String> directed) {
            Use one = ch.uses.get(0);

            if (ch.uses.stream().noneMatch(u -> u.cover().directive())) {
                return false;
            }

            boolean twoWays = ix.globalVisible(file.path(), one.last());

            for (String other : directed) {
                twoWays |= !other.equals(one.namespace())
                        && ix.scopes(one.last()).contains(other);
            }

            return twoWays;
        }

        /** Whether a name is called at some use and no use shows it to be a type. */
        private boolean onlyCalled(Choice ch) {
            return ch.uses.stream().anyMatch(Use::called) && !type(ch.uses.get(0))
                    && ch.uses.stream().noneMatch(Use::typed);
        }

        // ---- a declaration is put in --------------------------------------------------------

        /**
         * Decides the names of one scope among the uses that no using statement covers. For
         * the file a name is its full name, since its declaration stands outside every
         * namespace; for a function it is the name as written.
         *
         * @param from   the first code token of the scope, for the test of the bare name
         * @param to     its last
         * @param inside the function of the scope, or -1 for the file
         * @param skip   the full names that the file settled
         */
        private List<Choice> decide(List<Use> scope, int from, int to, int inside,
                                    Set<String> skip) {
            Map<String, Choice> byName = new LinkedHashMap<>();

            for (Use u : scope) {
                String key = inside < 0 ? u.full() : u.name();
                if (key != null) {
                    byName.computeIfAbsent(key, Choice::new).uses.add(u);
                }
            }

            List<Choice> out = new ArrayList<>();

            for (Choice ch : byName.values()) {
                Use one = ch.uses.get(0);
                boolean twin = false;
                for (Choice other : byName.values()) {
                    twin |= other != ch && other.uses.get(0).last().equals(one.last());
                }
                boolean settled = one.full() != null && skip.contains(one.full());
                boolean placed;

                if (inside < 0) {
                    placed = declaredForTop(one.full());
                } else {
                    placed = !localAliases.getOrDefault(inside, Map.of())
                            .containsKey(one.namespace().split("::", 2)[0]);
                }

                if (ch.uses.size() <= limit || twin || settled || !placed
                        || bare(one.last(), from, to) || (inside < 0 && hidden(ch))) {
                    continue;
                }
                ch.advice = onlyCalled(ch);
                out.add(ch);
            }

            return out;
        }

        /**
         * Whether a declaration at the top of the file can name a full name: the name is of
         * {@code std} or of a namespace from outside the project, or a file that this file
         * includes declares it. A namespace or a type that only this file declares is not yet
         * declared at the top.
         */
        private boolean declaredForTop(String full) {
            String top = full.substring(0, full.indexOf("::"));
            return ix.outside(top) || ix.includedDeclares(file.path(), full);
        }

        /**
         * Whether a declaration at the top of the file could be hidden at a use of the name,
         * or clash: the file sees a declaration of the last name outside every namespace, or
         * another declaration is found first at some use. A declaration at the start of a
         * function is found before all of these, so the rule for a function does not ask.
         */
        private boolean hidden(Choice ch) {
            if (ix.globalVisible(file.path(), ch.uses.get(0).last())) {
                return true;
            }

            for (Use u : ch.uses) {
                if (hiddenAt(u)) {
                    return true;
                }
            }

            return false;
        }

        /** The rule for a source file; returns the names it settled, with or without a patch. */
        private Set<String> wholeFile(List<Use> open) {
            Set<String> settled = new HashSet<>();
            List<Choice> chosen = decide(open, 0, c.size() - 1, -1, Set.of());
            List<Choice> patched = new ArrayList<>(chosen);
            patched.removeIf(ch -> ch.advice);
            int firstUse = Integer.MAX_VALUE;
            TreeSet<String> lines = new TreeSet<>();

            for (Choice ch : patched) {
                firstUse = Math.min(firstUse, ch.uses.get(0).first());
                lines.add("using " + ch.name + ";");
            }

            List<Fix.Edit> edits = new ArrayList<>();
            Fix.Edit top = lines.isEmpty() ? null : top(firstUse, lines);

            if (top == null) {
                patched.clear();                        // No place for the declarations
            } else {
                edits.add(top);
            }

            for (Choice ch : chosen) {
                if (ch.advice || patched.contains(ch)) {
                    settled.add(ch.name);
                }
            }

            boolean one = patched.size() == 1;
            report(patched, edits, "",
                    (one ? "a name is" : patched.size() + " names are") + " written with "
                            + (one ? "its" : "their") + " namespace more than " + limit
                            + " times in this file",
                    "declare " + (one ? "the name" : "each name") + " with using at the top of"
                            + " the file and write it bare",
                    List.of("the file does not write the bare name",
                            "no declaration of the last name that the text of the project shows"
                                    + " is found before the new one at a use",
                            "no other name of the file has the same last part"));
            advise(chosen, false, "", "called with the namespace more than " + limit
                    + " times in this file");
            return settled;
        }

        /**
         * The edit that puts using declarations at the top of the file: behind the last
         * include or using statement that stands outside every brace and before the first
         * use, with a blank line behind an include. Null when there is no such place, or
         * when it lies inside a conditional of the preprocessor.
         */
        private Fix.Edit top(int firstUse, TreeSet<String> lines) {
            int anchor = -1;
            int anchorEnd = -1;
            int open = 0;
            int openAtAnchor = 0;

            for (int k = 0; k < firstUse && k < c.size(); k++) {
                Token t = c.get(k);
                if (t.kind() == Token.Kind.DIRECTIVE) {
                    String text = t.text().replaceFirst("^#\\s*", "");

                    if (text.startsWith("if")) {
                        open++;
                    } else if (text.startsWith("endif")) {
                        open--;
                    }

                    if (text.startsWith("include") && enclosing[k] < 0) {
                        anchor = k;
                        anchorEnd = k;
                        openAtAnchor = open;
                    }
                } else if (t.isIdent("using") && enclosing[k] < 0 && owner[k] < 0) {
                    int end = k;
                    while (end < c.size() && !c.get(end).isPunct(";")) {
                        end++;
                    }
                    if (end < firstUse && Edits.wholeLines(file, k, end)) {
                        anchor = k;
                        anchorEnd = end;
                        openAtAnchor = open;
                    }
                }
            }

            // Inside a conditional of the preprocessor the declaration would hold in some builds
            // only.
            if (anchor < 0 || openAtAnchor != 0) {
                return null;
            }

            String eol = Edits.eol(file);
            StringBuilder text = new StringBuilder(
                    c.get(anchor).kind() == Token.Kind.DIRECTIVE ? eol : "");
            lines.forEach(l -> text.append(l).append(eol));
            int line = c.get(anchorEnd).endLine();

            if (line >= file.lineStarts().length) {
                return new Fix.Edit(file.text().length(), file.text().length(), eol + text);
            }

            int at = file.lineStarts()[line];
            return new Fix.Edit(at, at, text.toString());
        }

        /** The rule for each function, on the names that the file rule left. */
        private void functions(List<Use> open, Set<String> settled) {
            List<List<Use>> byFunction = new ArrayList<>();
            fns.forEach(fn -> byFunction.add(new ArrayList<>()));

            for (Use u : open) {
                if (u.function() >= 0 && u.body()) {
                    byFunction.get(u.function()).add(u);
                }
            }

            for (int n = 0; n < fns.size(); n++) {
                Function fn = fns.get(n);
                List<Choice> chosen = decide(byFunction.get(n), fn.head(), fn.bodyClose(), n,
                        settled);
                List<Choice> patched = new ArrayList<>(chosen);
                patched.removeIf(ch -> ch.advice);
                Token brace = c.get(fn.bodyOpen());
                Token inner = c.get(fn.bodyOpen() + 1);
                List<Fix.Edit> edits = new ArrayList<>();
                // The body begins on the line of its brace.
                if (inner.line() <= brace.endLine()) {
                    patched.clear();                    // No line for the declarations
                } else if (!patched.isEmpty()) {
                    String indent = Edits.indent(file, inner.line());
                    String eol = Edits.eol(file);
                    TreeSet<String> lines = new TreeSet<>();
                    patched.forEach(ch -> lines.add("using " + ch.name + ";"));
                    StringBuilder text = new StringBuilder();
                    lines.forEach(l -> text.append(indent).append(l).append(eol));
                    int at = file.lineStarts()[inner.line() - 1];
                    edits.add(new Fix.Edit(at, at, text.toString()));
                }
                boolean one = patched.size() == 1;
                report(patched, edits, fn.name(),
                        (one ? "a name is" : patched.size() + " names are") + " written with "
                                + (one ? "its" : "their") + " namespace more than " + limit
                                + " times in this function",
                        "declare " + (one ? "the name" : "each name") + " with using at the"
                                + " start of the function and write it bare",
                        List.of("the function does not write the bare name",
                                "no other name of the function has the same last part"));
                advise(chosen, false, fn.name(), "called with the namespace more than " + limit
                        + " times in this function");
            }
        }

        // ---- the findings -------------------------------------------------------------------

        private void report(List<Choice> patched, List<Fix.Edit> edits, String function,
                            String why, String advice, List<String> checked) {
            if (patched.isEmpty()) {
                return;
            }

            int line = Integer.MAX_VALUE;
            List<String> shown = new ArrayList<>();

            for (Choice ch : patched) {
                shown.add(ch.shown());
                for (Use u : ch.uses) {
                    edits.add(new Fix.Edit(c.get(u.first()).start(), c.get(u.keep()).start(), ""));
                    line = Math.min(line, c.get(u.first()).line());
                }
            }

            sink.report(new Finding(INFO.id(), file.path(), line, line, function, 1.0,
                            why + ": " + String.join(", ", shown)),
                    Fix.patch(edits, advice + WARNING, checked, LEFT));
        }

        /**
         * Reports the names that are only ever called, as advice.
         *
         * @param all whether every name of the list is such a name; otherwise those marked
         */
        private void advise(List<Choice> chosen, boolean all, String function, String why) {
            List<String> shown = new ArrayList<>();
            int line = Integer.MAX_VALUE;

            for (Choice ch : chosen) {
                if (all || ch.advice) {
                    shown.add(ch.shown());
                    line = Math.min(line, c.get(ch.uses.get(0).first()).line());
                }
            }

            if (shown.isEmpty()) {
                return;
            }

            sink.report(new Finding(INFO.id(), file.path(), line, line, function, 1.0,
                            why + ": " + String.join(", ", shown)),
                    Fix.advice("decide by hand whether to write the call bare: a call without"
                            + " its namespace is also looked up in the namespaces of its"
                            + " arguments and can reach another function", ""));
        }
    }
}
