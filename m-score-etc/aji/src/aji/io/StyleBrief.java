package aji.io;

import aji.style.Difference;
import aji.style.Feature;
import aji.style.Tally;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The file {@code style-brief.md}: the habits of the author, as the baseline shows them, put
 * as instructions for a tool that writes code, so that what it writes begins closer to the
 * author's own style. It is meant to be copied into the instructions that such a tool reads,
 * for Claude Code the file {@code CLAUDE.md} of the repository.
 *
 * <p>The brief is made from the comparison of the section STYLE: the lines recorded as
 * AI-written (or all the lines, where too few are recorded) against the baseline. A feature
 * that differs becomes one instruction, worded for the direction in which the code departs,
 * with the two figures behind it. A feature has no instruction in a direction where one
 * would ask for worse code, such as more complex functions. A share gives an instruction
 * only where the code leaves what the author does in most cases: where the author puts 8 %
 * of his else clauses on the brace's line and the code none, the code is on the author's
 * side already, and nothing is asked.
 */
public final class StyleBrief {

    private StyleBrief() {
    }

    /**
     * What to do when the author has more of a feature than the code, and when the author
     * has less; null where there is nothing to ask for.
     */
    private record Advice(String more, String less) {
    }

    private static final Map<Feature, Advice> ADVICE = advice();

    private static Map<Feature, Advice> advice() {
        Map<Feature, Advice> a = new EnumMap<>(Feature.class);
        a.put(Feature.BRACED_BODIES, new Advice(
                "Put the body of every if, else, for, while and do in braces",
                "Write a body of one statement without braces"));
        a.put(Feature.FUNCTION_BRACE_OWN_LINE, new Advice(
                "Put the opening brace of a function on a line of its own",
                "Put the opening brace of a function at the end of its first line"));
        a.put(Feature.CONTROL_BRACE_OWN_LINE, new Advice(
                "Put the opening brace of an if, a loop or a switch on a line of its own",
                "Put the opening brace of an if, a loop or a switch at the end of its line"));
        a.put(Feature.CUDDLED_ELSE, new Advice(
                "Write the closing brace and else on one line",
                "Put else on a line of its own, under the closing brace"));
        a.put(Feature.SPACE_AFTER_KEYWORD, new Advice(
                "Leave a blank between if, for, while or switch and the parenthesis",
                "Write if, for, while and switch with no blank before the parenthesis"));
        a.put(Feature.BLANK_LINES_IN_BODIES, new Advice(
                "Leave a blank line between the steps of a function",
                "Use fewer blank lines inside a function"));
        a.put(Feature.FUNCTIONS_WITH_BLANK, new Advice(
                "Divide a function of 8 or more lines into its phases with blank lines",
                "Write a short function without blank lines inside"));
        a.put(Feature.LONG_LINES, new Advice(null, "Keep a line to 100 characters"));
        a.put(Feature.TAB_INDENT, new Advice("Indent with tabs", "Indent with blanks"));
        a.put(Feature.COMMENT_LINES, new Advice(
                "Comment more: say why a thing is done",
                "Comment less: leave out what the code says already"));
        a.put(Feature.TRAILING_COMMENTS, new Advice(
                "Put a short comment behind the code it explains, on the same line",
                "Put a comment on a line of its own, above the code"));
        a.put(Feature.BLOCK_COMMENTS, new Advice(
                "Write a comment that is no documentation as a block comment",
                "Write a comment that is no documentation as a line comment"));
        a.put(Feature.LOWER_CASE_COMMENTS, new Advice(
                "Begin a comment with a small letter", "Begin a comment with a capital"));
        a.put(Feature.COMMENTED_FUNCTIONS, new Advice(
                "Put a comment above a function",
                "Put a comment above a function only where it says more than the name"));
        a.put(Feature.COMMENTS_IN_BODIES, new Advice(
                "Comment inside a function where a step needs a reason",
                "Use fewer comments inside a function"));
        a.put(Feature.NAME_LENGTH, new Advice("Use longer names", "Use shorter names"));
        a.put(Feature.SHORT_NAMES, new Advice(
                "Give a local a short name, of three letters or fewer, where its use is near",
                "Avoid names of three letters or fewer"));
        a.put(Feature.UNDERSCORE_NAMES, new Advice(
                "Write a name of several words with underscores",
                "Write no underscore inside a name"));
        a.put(Feature.CAMEL_NAMES, new Advice(
                "Write a name of several words in camel case",
                "Prefer a name of one word to one with a capital inside"));
        a.put(Feature.PARENTHESIZED_OPERANDS, new Advice(
                "Put parentheses around each operand of && and ||",
                "Leave the operands of && and || without parentheses"));
        a.put(Feature.RETURN_PARENTHESIZED, new Advice(
                "Put the value of a return in parentheses",
                "Write the value of a return without parentheses"));
        a.put(Feature.TERNARIES, new Advice(
                "Use the conditional operator where it is shorter than if and else",
                "Write if and else in place of the conditional operator"));
        a.put(Feature.COMPLEX_FUNCTIONS, new Advice(null,
                "Keep the cyclomatic complexity of a function at 10 or under"));
        a.put(Feature.EROSION, new Advice(null, null));
        a.put(Feature.DECISIONS, new Advice(null,
                "Design so that fewer cases need a branch: fewer decisions in the same lines"));
        a.put(Feature.LONG_FUNCTIONS, new Advice(null, "Keep a function to 50 code lines"));
        a.put(Feature.DEEP_FUNCTIONS, new Advice(null,
                "Do not nest control blocks four deep"));
        a.put(Feature.FUNCTION_LENGTH, new Advice(null, "Write shorter functions"));
        a.put(Feature.EARLY_EXITS, new Advice(
                "Leave a function or a loop early where a case is settled",
                "Avoid an early return, continue or break; let the main path run to its end"));
        a.put(Feature.NULL_CHECKS, new Advice(null,
                "Compare with null less often: design so that the value is there"));
        a.put(Feature.CATCH_BLOCKS, new Advice(null,
                "Catch fewer exceptions: let a failure reach the code that can deal with it"));
        a.put(Feature.QUALIFIED_NAMES, new Advice(
                "Write a name with its namespace or package where it is used",
                "Import a name, or declare its use, and write it bare"));
        a.put(Feature.REPEATED_QUALIFIER, new Advice(null,
                "Where a file writes a namespace or package out more than 5 times, import it"));
        a.put(Feature.REPEATED_OUTER_NAMES, new Advice(null,
                "Where a file writes a name with its outer class more than 5 times, import the"
                        + " name"));
        a.put(Feature.WILDCARD_IMPORTS, new Advice(
                "Import a whole package with a star", "Import each class by its name"));
        return a;
    }

    /**
     * The instruction for one difference, or null when there is none to give.
     *
     * @param author the counts of the baseline
     */
    static String instruction(Difference difference, Tally author) {
        Advice a = ADVICE.get(difference.feature());

        if (a == null || Double.isNaN(difference.effect())) {
            return null;
        }

        // The code has less than the author
        boolean less = difference.effect() < 0;

        if (difference.feature().kind() == Feature.Kind.SHARE) {
            Feature feature = difference.feature();
            boolean mostly = author.hits(feature) >= 0.5 * author.base(feature);
            if (less != mostly) {
                return null;                                // The code is on the author's side
            }
        }

        return less ? a.more() : a.less();
    }

    private static String figure(Tally tally, Feature feature) {
        if (feature.kind() == Feature.Kind.RATE) {
            return tally.text(feature) + " in " + feature.scale() + " lines";
        }

        return tally.text(feature);
    }

    /**
     * The brief, or "" when the project names no baseline.
     *
     * @param project the name of the project, for the heading
     */
    public static String text(StyleWriter.Input in, String project) {
        if (in.baselines().isEmpty()) {
            return "";
        }

        Tally code = in.code();
        Tally base = in.baseline();
        List<String> far = new ArrayList<>();
        List<String> near = new ArrayList<>();

        for (Difference difference : StyleWriter.differences(in)) {
            String what = instruction(difference, base);
            boolean differs = difference.level().ordinal() >= Difference.Level.SLIGHT.ordinal();
            if (what == null || !differs) {
                continue;
            }
            String line = String.format(Locale.ROOT, "- %s. The author: %s; %s: %s. (`%s`, %s)",
                    what, figure(base, difference.feature()), in.codeName(),
                    figure(code, difference.feature()), difference.feature().id(),
                    difference.words());

            if (difference.level().ordinal() >= Difference.Level.CLEAR.ordinal()) {
                far.add(line);
            } else {
                near.add(line);
            }
        }

        StringBuilder b = new StringBuilder();
        b.append("# How the author of this code writes\n\n");
        b.append("Written by aji for the project ").append(project).append(", from its baseline"
                + " of the author's own code:\n\n");
        in.baselines().forEach(p -> b.append("- ").append(p.label()).append('\n'));
        b.append("\nCopy this text, or the part of it that matters, into the instructions that"
                + " an AI tool reads before\nit writes code for this repository (for Claude Code,"
                + " the file `CLAUDE.md`). Each line is one habit\nof the author, worded as an"
                + " instruction, with the figure of the baseline and the figure of\n")
                .append(in.codeName()).append(" of this project. The name in brackets is the"
                + " feature in `style.csv`.\n\n");
        b.append("## Where the code departs clearly from the author\n\n");

        if (far.isEmpty()) {
            b.append("Nothing: no feature differs clearly.\n");
        } else {
            b.append(String.join("\n", far)).append('\n');
        }

        b.append("\n## Where it departs slightly\n\n");
        b.append(near.isEmpty() ? "Nothing.\n" : String.join("\n", near) + "\n");
        b.append("\nA habit is a figure and no law. Where the code around a change is written"
                + " otherwise, follow the\ncode around it.\n");
        return b.toString();
    }
}
