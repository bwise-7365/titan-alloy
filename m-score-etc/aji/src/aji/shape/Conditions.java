package aji.shape;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

/**
 * The operands of {@code &&} and {@code ||} in the C++ files, as a C++ parser read them. A
 * list of tokens cannot show whether {@code <} begins the arguments of a template or compares
 * two values, so a rule that needs to know asks here.
 *
 * @param files   the chains of each file that was read, in the order of the text
 * @param skipped the files that the project file excepts, each with the reason
 * @param unread  for each file, the lines with an operator that the parser did not report, as
 *                in a branch of {@code #if} that the build leaves out
 */
public record Conditions(Map<String, List<Chain>> files, Map<String, String> skipped,
                         Map<String, List<Integer>> unread) {

    /**
     * One operand: the characters from {@code start} to {@code end} (exclusive).
     *
     * @param bareComparison whether it is a comparison that is not in parentheses
     */
    public record Operand(int start, int end, boolean bareComparison) {
    }

    /** The operands that {@code &&} and {@code ||} join without parentheses between them. */
    public record Chain(List<Operand> operands) {

        public Chain {
            operands = List.copyOf(operands);
        }

        public List<Operand> bare() {
            return operands.stream().filter(Operand::bareComparison).toList();
        }
    }

    /** The replacement of a run of characters, as a patch makes it. */
    public record Change(int start, int end, String replacement) {
    }

    /** The chains of a file. */
    public List<Chain> of(String path) {
        if (skipped.containsKey(path)) {
            return List.of();
        }

        List<Chain> chains = files.get(path);

        if (chains == null) {
            throw new IllegalStateException("the C++ parser has not read " + path);
        }

        return chains;
    }

    /** The same with one file changed; an operand put in parentheses is no longer bare. */
    public Conditions after(String path, List<Change> changes) {
        if (!files.containsKey(path)) {
            return this;
        }

        List<Chain> moved = new ArrayList<>();

        for (Chain chain : files.get(path)) {
            moved.add(new Chain(chain.operands().stream().map(o -> after(o, changes)).toList()));
        }

        Map<String, List<Chain>> all = new LinkedHashMap<>(files);
        all.put(path, moved);
        return new Conditions(all, skipped, unread);
    }

    private static Operand after(Operand o, List<Change> changes) {
        int start = o.start() + growth(changes, c -> c.end() <= o.start());
        int end = o.end() + growth(changes, c -> c.end() < o.end()
                || (c.end() == o.end() && c.start() < c.end()));
        boolean wrapped = changes.contains(new Change(o.start(), o.start(), "("))
                && changes.contains(new Change(o.end(), o.end(), ")"));
        return new Operand(start, end, o.bareComparison() && !wrapped);
    }

    /** By how much some of the changes make the text longer. */
    private static int growth(List<Change> changes, Predicate<Change> counted) {
        return changes.stream().filter(counted)
                .mapToInt(c -> c.replacement().length() - (c.end() - c.start())).sum();
    }
}
