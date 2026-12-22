package aji.slop;

import java.util.BitSet;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * What the rules found in one run.
 *
 * @param found          every finding with its fix, ordered by file, line and rule
 * @param duplicateLines for each file, the lines that lie inside a duplicate
 * @param ran            the rules that ran
 * @param switchedOff    the rules that ran and gave way to the project's style, each with the
 *                       reason
 * @param suppressed     the number of findings that a suppression comment removed
 */
public record Findings(List<Found> found, Map<String, BitSet> duplicateLines,
                       List<Rule.Info> ran, List<String> switchedOff, int suppressed) {

    /** One finding with the change suggested for it. */
    public record Found(Finding finding, Fix fix) {

        public Found withFix(Fix other) {
            return new Found(finding, other);
        }
    }

    public Findings {
        found = List.copyOf(found);
        duplicateLines = Collections.unmodifiableMap(new LinkedHashMap<>(duplicateLines));
        ran = List.copyOf(ran);
        switchedOff = List.copyOf(switchedOff);
    }

    public static Findings none() {
        return new Findings(List.of(), Map.of(), List.of(), List.of(), 0);
    }

    /** The same findings with other fixes: one for each, in the same order. */
    public Findings withFixes(List<Found> replaced) {
        return new Findings(replaced, duplicateLines, ran, switchedOff, suppressed);
    }

    /** The rules that ran and gave way to the project's style: their findings were taken out. */
    public Set<String> gaveWay() {
        Set<String> out = new LinkedHashSet<>();
        switchedOff.forEach(off -> out.add(off.substring(0, off.indexOf(':'))));
        return out;
    }

    /** The number of findings of one rule in one file. */
    public long count(String rule, String file) {
        return found.stream().filter(x -> x.finding().rule().equals(rule)
                && x.finding().file().equals(file)).count();
    }
}
