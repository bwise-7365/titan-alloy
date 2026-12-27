package aji.moves;

import aji.clang.Build;
import aji.lex.Lexer;
import aji.lex.Token;
import aji.moves.FixTrials.Outcome;
import aji.moves.FixTrials.Status;
import aji.shape.Corpus;
import aji.slop.Findings.Found;
import aji.slop.Fix;
import aji.slop.Rule;
import aji.slop.Rules;
import aji.slop.edits.Edits;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Consumer;

/**
 * The proof of the C++ patches that change code. All the patches of one rule are applied to a
 * copy of the project, and every source that reads a changed file is compiled before and after.
 *
 * <p>A rule of the author's style must leave the machine code as it was. A patch of any other
 * rule may change it, so there the proof is only that the project still compiles.
 * A patch that fails is a fault of aji: it is withheld, and the run ends with an error.
 *
 * <p>The numbers of the lines are part of the machine code where a macro such as {@code assert}
 * writes them there. When a patch adds or takes out lines, the text before it is therefore given
 * blank lines, or the text after it is, until both have the same number at the same places.
 *
 * <p>The text of the code is part of it where a macro stores its argument as a string. Where the
 * machine code differs, the build therefore compares once more with those strings made equal.
 */
public final class Proof {

    /**
     * A patch that failed.
     *
     * @param found  the finding with its patch
     * @param reason what the compiler said, or how the machine code came out
     */
    public record Fault(Found found, String reason) {
    }

    /**
     * @param trials  the outcomes, with those of the C++ patches brought up to date
     * @param faults  the patches that failed, which are advice in {@code trials}
     * @param sources the number of sources that were compiled for the proof
     * @param stored  those whose machine code is the same but for the text of code that a
     *                macro such as {@code assert} stores
     */
    public record Result(FixTrials.Result trials, List<Fault> faults, int sources,
                         Set<String> stored) {
    }

    private final Corpus corpus;
    private final Build build;
    private final Map<String, Build.Compiled> asItStands = new HashMap<>();
    private final Set<String> compiled = new HashSet<>();

    /** The sources whose machine code is the same but for text that a macro stores. */
    private final Set<String> storedText = new TreeSet<>();

    /** The same for all the rules together. */
    private final Set<String> allStored = new TreeSet<>();

    private Proof(Corpus corpus, Build build) {
        this.corpus = corpus;
        this.build = build;
    }

    /**
     * Proves every patch that so far has only passed on its tokens.
     *
     * @param progress is told what is being compiled, since that can take many minutes
     */
    public static Result of(Corpus corpus, FixTrials.Result trials, Build build,
                            Consumer<String> progress) throws IOException {
        Proof proof = new Proof(corpus, build);
        Map<String, List<Found>> byRule = new TreeMap<>();

        for (Outcome o : trials.outcomes()) {
            if (o.status() == Status.PASSED) {
                byRule.computeIfAbsent(o.found().finding().rule(), k -> new ArrayList<>())
                        .add(o.found());
            }
        }

        Map<Found, Outcome> outcomes = new IdentityHashMap<>();
        List<Fault> faults = new ArrayList<>();

        for (Map.Entry<String, List<Found>> e : byRule.entrySet()) {
            List<Found> ready = proof.withoutUnprovable(e.getValue(), outcomes);
            progress.accept("proving patches of " + e.getKey() + ": " + ready.size() + ", in "
                    + "sources: " + build.sourcesOf(files(ready)).size());
            proof.prove(ready, sameCode(e.getKey()), outcomes, faults);
        }

        faults.sort(Comparator.comparing((Fault f) -> f.found().finding().rule())
                .thenComparing(f -> f.found().finding().file())
                .thenComparingInt(f -> f.found().finding().fromLine()));
        return new Result(trials.with(outcomes), faults, proof.compiled.size(), proof.allStored);
    }

    /** Whether the patches of a rule must leave the machine code as it was. */
    private static boolean sameCode(String rule) {
        return Rules.info(rule).family() == Rule.Family.STYLE;
    }

    /**
     * The patches without those that cannot be tried: a patch of a file that no build compiles,
     * and one that edits the same characters as an earlier patch of the rule. Those become
     * advice.
     */
    private List<Found> withoutUnprovable(List<Found> patches, Map<Found, Outcome> outcomes) {
        List<Found> ready = new ArrayList<>();
        Map<String, List<Fix.Edit>> taken = new HashMap<>();

        for (Found patch : patches) {
            String file = patch.finding().file();
            List<Fix.Edit> edits = taken.computeIfAbsent(file, k -> new ArrayList<>());
            String reason = null;

            if (build.sourcesOf(Set.of(file)).isEmpty()) {
                reason = "no build compiles the file, so the patch cannot be proved";
            } else if (overlap(patch.fix().edits(), edits)) {
                reason = "it overlaps another patch of the rule; run aji again after that one";
            }

            if (reason == null) {
                ready.add(patch);
                edits.addAll(patch.fix().edits());
            } else {
                outcomes.put(patch, new Outcome(patch.withFix(patch.fix().demoted(reason)),
                        Status.DEMOTED, reason));
            }
        }

        return ready;
    }

    private static boolean overlap(List<Fix.Edit> edits, List<Fix.Edit> taken) {
        return edits.stream().anyMatch(e -> taken.stream()
                .anyMatch(t -> e.start() < t.end() && t.start() < e.end()));
    }

    /** Proves the patches of one rule together, without those that turn out to be at fault. */
    private void prove(List<Found> patches, boolean same, Map<Found, Outcome> outcomes,
                       List<Fault> faults) throws IOException {
        List<Found> sound = new ArrayList<>(patches);
        storedText.clear();
        Map<String, String> failed = failures(sound, build.sourcesOf(files(sound)), same);

        while (!failed.isEmpty()) {
            Map<Found, String> guilty = guilty(sound, failed, same);
            guilty.forEach((found, reason) -> {
                faults.add(new Fault(found, reason));
                outcomes.put(found, new Outcome(found.withFix(found.fix().demoted("aji's patch is"
                        + " at fault: " + reason)), Status.FAULTY, reason));
            });
            sound.removeIf(guilty::containsKey);
            // What compiled with the guilty patches in place has to compile without them.
            Set<String> again = new TreeSet<>(build.sourcesOf(files(guilty.keySet())));
            again.addAll(failed.keySet());
            failed = failures(sound, again, same);
        }

        allStored.addAll(storedText);

        for (Found found : sound) {
            Set<String> sources = build.sourcesOf(Set.of(found.finding().file()));
            boolean text = sources.stream().anyMatch(storedText::contains);
            outcomes.put(found, same
                    ? new Outcome(found.withFix(found.fix().proved()), Status.SAME_CODE,
                    "compiled; the machine code of " + sources.size() + (sources.size() == 1
                            ? " source is" : " sources is") + " the same"
                            + (text ? " but for the text of code that a macro stores" : ""))
                    : new Outcome(found, Status.COMPILED, "compiled; a patch of this rule may"
                    + " change the machine code"));
        }
    }

    // ---- which patches are at fault ---------------------------------------------------------

    /**
     * The patches that make sources fail: first the files whose patches fail by themselves, and
     * in those the patches that fail alone. Patches that fail only together are all named.
     */
    private Map<Found, String> guilty(List<Found> patches, Map<String, String> failed,
                                      boolean same) throws IOException {
        Map<Found, String> guilty = new IdentityHashMap<>();
        Map<Found, String> involved = new IdentityHashMap<>();

        for (Map.Entry<String, List<Found>> e : byFile(patches).entrySet()) {
            Set<String> sources = build.sourcesOf(Set.of(e.getKey()));
            sources.retainAll(failed.keySet());
            if (sources.isEmpty()) {
                continue;
            }
            Map<String, String> own = failures(e.getValue(), sources, same);
            if (own.isEmpty()) {
                e.getValue().forEach(p -> involved.put(p, "together with patches of other files, "
                        + first(failed)));
            } else {
                guilty.putAll(guiltyOf(e.getValue(), own, same));
            }
        }

        if (guilty.isEmpty() && involved.isEmpty()) {
            throw new IllegalStateException("no patch explains why " + first(failed));
        }

        return guilty.isEmpty() ? involved : guilty;
    }

    /** The guilty among the patches of one file, which fail together. */
    private Map<Found, String> guiltyOf(List<Found> patches, Map<String, String> failed,
                                        boolean same) throws IOException {
        Map<Found, String> guilty = new IdentityHashMap<>();

        for (Found patch : patches) {
            Map<String, String> alone = failures(List.of(patch), failed.keySet(), same);
            if (!alone.isEmpty()) {
                guilty.put(patch, first(alone));
            }
        }

        if (guilty.isEmpty()) {
            patches.forEach(p -> guilty.put(p, "together with the other patches of its file, "
                    + first(failed)));
        }

        return guilty;
    }

    private static String first(Map<String, String> failed) {
        Map.Entry<String, String> e = failed.entrySet().iterator().next();
        return e.getKey() + ": " + e.getValue();
    }

    // ---- one trial --------------------------------------------------------------------------

    /** The sources that fail with patches in place, each with the reason. */
    private Map<String, String> failures(List<Found> patches, Collection<String> sources,
                                         boolean same) throws IOException {
        Map<String, String> before = new LinkedHashMap<>();
        Map<String, String> after = new LinkedHashMap<>();

        for (Map.Entry<String, List<Found>> e : byFile(patches).entrySet()) {
            String text = corpus.get(e.getKey()).text();
            List<Fix.Edit> edits = new ArrayList<>();
            e.getValue().forEach(p -> edits.addAll(p.fix().edits()));
            String level = Edits.apply(text, blankLines(text, edits));
            requireSameTokens(e.getKey(), text, level);
            if (!level.equals(text)) {
                before.put(e.getKey(), level);
            }
            after.put(e.getKey(), Edits.apply(text, filled(text, edits)));
        }

        Map<String, Build.Compiled> old = before(sources, same ? before : Map.of());
        Map<String, String> failed = new TreeMap<>();
        Set<String> other = new TreeSet<>();
        build.compile(sources, after).forEach((source, now) -> {
            if (!now.ok()) {
                failed.put(source, now.error());
            } else if (same && !now.code().equals(old.get(source).code())) {
                other.add(source);
            }
        });

        storedText.removeAll(sources);
        if (!other.isEmpty()) {
            storedText.addAll(build.sameButForStoredText(other, before, after));
            other.removeAll(storedText);
            other.forEach(source -> failed.put(source, "the machine code is not the same"));
        }

        return failed;
    }

    /** The sources compiled before the patches, with the blank lines that make the lines equal. */
    private Map<String, Build.Compiled> before(Collection<String> sources,
                                               Map<String, String> level) throws IOException {
        Set<String> changed = level.isEmpty() ? Set.of() : build.sourcesOf(level.keySet());
        List<String> own = sources.stream().filter(changed::contains).toList();
        List<String> open = sources.stream().filter(s -> !changed.contains(s)
                && !asItStands.containsKey(s)).toList();
        asItStands.putAll(build.compile(open, Map.of()));
        Map<String, Build.Compiled> out = new HashMap<>(asItStands);
        out.putAll(build.compile(own, level));
        compiled.addAll(sources);

        for (String source : sources) {
            if (!out.get(source).ok()) {
                throw new IOException("the project does not compile as it stands, so aji cannot"
                        + " prove its patches. " + source + ": " + out.get(source).error());
            }
        }

        return out;
    }

    // ---- the numbers of the lines -----------------------------------------------------------

    /** For each edit that adds lines, blank lines at the same place. */
    private static List<Fix.Edit> blankLines(String text, List<Fix.Edit> edits) {
        List<Fix.Edit> out = new ArrayList<>();

        for (Fix.Edit e : edits) {
            int more = added(text, e);
            if (more > 0) {
                out.add(new Fix.Edit(e.end(), e.end(), "\n".repeat(more)));
            }
        }

        return out;
    }

    /** The edits, with blank lines after each one that takes lines out. */
    private static List<Fix.Edit> filled(String text, List<Fix.Edit> edits) {
        return edits.stream().map(e -> new Fix.Edit(e.start(), e.end(), e.replacement()
                + "\n".repeat(Math.max(0, -added(text, e))))).toList();
    }

    private static int added(String text, Fix.Edit e) {
        return lines(e.replacement()) - lines(text.substring(e.start(), e.end()));
    }

    private static int lines(String s) {
        return (int) s.chars().filter(c -> c == '\n').count();
    }

    private static void requireSameTokens(String file, String text, String level) {
        List<Token> was = Lexer.tokens(text, Lexer.Dialect.CPP);

        if (!FixTrials.sameCode(was, Lexer.tokens(level, Lexer.Dialect.CPP))) {
            throw new IllegalStateException("blank lines changed the code of " + file);
        }
    }

    private static Set<String> files(Collection<Found> patches) {
        Set<String> out = new TreeSet<>();
        patches.forEach(p -> out.add(p.finding().file()));
        return out;
    }

    private static Map<String, List<Found>> byFile(List<Found> patches) {
        Map<String, List<Found>> out = new TreeMap<>();
        patches.forEach(p -> out.computeIfAbsent(p.finding().file(), k -> new ArrayList<>())
                .add(p));
        return out;
    }
}
