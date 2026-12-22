package aji.slop;

/**
 * One place where a rule found what it looks for.
 *
 * @param rule     the identifier of the rule
 * @param file     the file's path
 * @param fromLine the first line, counted from 1
 * @param toLine   the last line
 * @param function the name of the function that holds it, or "" when it lies outside any
 * @param strength how sure the rule is, from 0 to 1
 * @param why      the reason in words, for the report
 */
public record Finding(String rule, String file, int fromLine, int toLine, String function,
                      double strength, String why) {

    public Finding {
        if (fromLine < 1 || toLine < fromLine) {
            throw new IllegalArgumentException("finding of " + rule + " in " + file
                    + " has the lines " + fromLine + " to " + toLine);
        }

        function = function == null ? "" : function;
        strength = Math.max(0, Math.min(1, strength));
    }
}
