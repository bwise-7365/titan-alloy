package aji.moves;

import aji.lex.Token;
import aji.model.Dep;
import aji.shape.Corpus;
import aji.shape.SourceFile;
import aji.slop.Findings;
import aji.slop.Fix;
import aji.slop.Rule;
import aji.slop.Rules;
import aji.slop.edits.Edits;
import aji.slop.grades.Engine;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The trial of every patch on the text, before it is offered.
 *
 * <p>The edits are applied in memory and the result is lexed again. In every case the finding
 * must be gone and no new finding may appear in the file, as the one-file rules see it. Then:
 * <ul>
 * <li>when the code tokens are the same before and after, the patch changed comments or
 *     spacing alone, and the code cannot behave differently: the patch is <em>proved
 * safe</em>;</li>
 * <li>otherwise the braces must still match and the dependencies of the file must be as they
 *     were (unless the fix says that it changes them): the patch <em>passed</em>. It was
 *     checked on tokens and not compiled. {@link Proof} compiles those of C++.</li>
 * </ul>
 * A patch that fails becomes advice, with the reason.
 */
public final class FixTrials {

    private FixTrials() {
    }

    /**
     * PROVED_SAFE, PASSED and DEMOTED come from this trial. The others come from {@link Proof}:
     * the machine code is the same, the project still compiles, or the patch is at fault.
     */
    public enum Status { PROVED_SAFE, PASSED, DEMOTED, SAME_CODE, COMPILED, FAULTY }

    /**
     * @param found  the finding with its fix as it is offered: the patch, or the advice it became
     * @param status how the trial ended
     * @param note   what the trial showed
     */
    public record Outcome(Findings.Found found, Status status, String note) {
    }

    /**
     * @param findings the findings with every failed patch turned into advice
     * @param outcomes one outcome for each patch that the rules offered, in their order
     */
    public record Result(Findings findings, List<Outcome> outcomes) {

        public Result {
            outcomes = List.copyOf(outcomes);
        }

        public long count(Status status) {
            return outcomes.stream().filter(o -> o.status() == status).count();
        }

        /** The same with other outcomes for some of the findings. */
        Result with(Map<Findings.Found, Outcome> changed) {
            List<Findings.Found> found = findings.found().stream().map(f -> changed.containsKey(f)
                    ? changed.get(f).found() : f).toList();
            return new Result(findings.withFixes(found), outcomes.stream()
                    .map(o -> changed.getOrDefault(o.found(), o)).toList());
        }
    }

    /** Finds the dependencies among the production files of a corpus. */
    public interface DepFinder {
        Set<Dep> of(Corpus corpus);
    }

    /**
     * @param rules the rules that ran
     * @param deps  how the dependencies are found, for the patches that change code
     */
    public static Result tryPatches(Rule.Context context, List<Rule> rules, Findings findings,
                                    DepFinder deps) {
        List<Findings.Found> offered = new ArrayList<>();
        List<Outcome> outcomes = new ArrayList<>();
        Map<String, Map<String, Integer>> before = new HashMap<>();
        Set<Dep>[] baseDeps = newHolder();

        for (Findings.Found found : findings.found()) {
            if (found.fix().kind() != Fix.Kind.PATCH) {
                offered.add(found);
                continue;
            }
            SourceFile file = context.corpus().get(found.finding().file());
            String fault = null;
            Status status = Status.PROVED_SAFE;
            String note = "the code tokens are the same before and after";
            try {
                SourceFile changed = file.withText(Edits.apply(file.text(), found.fix().edits()),
                        context.corpus().dialect());
                Rule.Context after = context.after(changed, found.fix().edits());
                // The rules are run again on the changed file alone. The counts before the change
                // are kept, since one file may have many patches.
                Map<String, Integer> was = before.computeIfAbsent(file.path(),
                        k -> counts(Engine.inFile(context, rules, file)));
                fault = compare(found.finding().rule(), was,
                        counts(Engine.inFile(after, rules, changed)));
                if (fault == null && !sameCode(file.code(), changed.code())) {
                    status = Status.PASSED;
                    note = "checked on tokens, not compiled";
                    if (file.shape().unitsFound() && !changed.shape().unitsFound()) {
                        fault = "the braces no longer match";
                    } else if (!found.fix().changesDependencies() && !marksAlone(found.fix())) {
                        // Finding the dependencies reads every file, so it waits until a patch
                        // needs them.
                        if (baseDeps[0] == null) {
                            baseDeps[0] = deps.of(context.corpus());
                        }
                        if (!from(baseDeps[0], file.path()).equals(from(deps.of(after.corpus()),
                                file.path()))) {
                            fault = "the dependencies of the file would change";
                        }
                    }
                }
            } catch (IllegalArgumentException ex) {
                fault = ex.getMessage();
            }
            if (fault == null) {
                offered.add(found);
                outcomes.add(new Outcome(found, status, note));
            } else {
                // A patch that fails its trial is still worth telling, as advice.
                Findings.Found demoted = found.withFix(found.fix().demoted(fault));
                offered.add(demoted);
                outcomes.add(new Outcome(demoted, Status.DEMOTED, fault));
            }
        }

        return new Result(findings.withFixes(offered), outcomes);
    }

    /**
     * Whether a patch only puts in parentheses, braces and blanks. Such a patch names nothing, so
     * the dependencies of its file cannot change, and they need not be found again.
     */
    private static boolean marksAlone(Fix fix) {
        for (Fix.Edit e : fix.edits()) {
            if (e.start() != e.end() || !e.replacement().matches("[(){}\\s]*")) {
                return false;
            }
        }

        return true;
    }

    @SuppressWarnings("unchecked")
    private static Set<Dep>[] newHolder() {
        return (Set<Dep>[]) new Set<?>[1];
    }

    private static Map<String, Integer> counts(List<Findings.Found> found) {
        Map<String, Integer> m = new HashMap<>();
        found.forEach(x -> m.merge(x.finding().rule(), 1, Integer::sum));
        return m;
    }

    /** The fault of a patch as the rule counts of its file show it, or null. */
    private static String compare(String rule, Map<String, Integer> before,
                                  Map<String, Integer> after) {
        if (after.getOrDefault(rule, 0) >= before.getOrDefault(rule, 0)) {
            return "the finding is still there after the patch";
        }

        for (Map.Entry<String, Integer> e : after.entrySet()) {
            if (e.getValue() > before.getOrDefault(e.getKey(), 0) && !(style(rule)
                    && style(e.getKey()))) {
                return "the patch brings a new finding of " + e.getKey();
            }
        }

        return null;
    }

    /**
     * Whether a rule is one of the author's style. A patch of such a rule may bring a finding
     * of another: braces add lines, and a function that grows to eight lines is then asked
     * for a blank line. That is the next thing to do and no fault of the patch.
     */
    private static boolean style(String rule) {
        Rule.Info info = Rules.info(rule);
        return info != null && info.family() == Rule.Family.STYLE;
    }

    /** Whether two token lists hold the same kinds and texts in the same order. */
    static boolean sameCode(List<Token> a, List<Token> b) {
        if (a.size() != b.size()) {
            return false;
        }

        for (int k = 0; k < a.size(); k++) {
            if (a.get(k).kind() != b.get(k).kind() || !a.get(k).text().equals(b.get(k).text())) {
                return false;
            }
        }

        return true;
    }

    private static Set<Dep> from(Set<Dep> deps, String file) {
        Set<Dep> out = new LinkedHashSet<>();

        for (Dep d : deps) {
            if (d.from().equals(file)) {
                out.add(d);
            }
        }

        return out;
    }
}
