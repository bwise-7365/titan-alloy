package aji.slop;

import aji.slop.Rule.Family;
import aji.slop.Rule.House;
import aji.slop.Rule.Info;
import aji.slop.Rule.Tier;

import java.util.List;

/**
 * The table of rules: the 25 of PLAN-slop.md, Sections 3 to 8, the rules of style of its
 * Section 12, and the four added after the plan, each with its identifier, family, tier and
 * cap.
 * {@link aji.slop.grades.Rulebook} lists those that are implemented.
 *
 * <p>The tiers and caps are first settings in the manner of aislop. The calibration of
 * PLAN-slop.md, Section 2, replaces them with figures measured on labeled code.
 */
public final class Rules {

    private Rules() {
    }

    /** The rule that reports a suppression comment that gives no reason or names no rule. */
    public static final Info SUPPRESSION = new Info(0, "suppression-without-reason",
            Family.HOUSEKEEPING, Tier.ADVISORY, 4, true, true, true, null,
            "a comment aji:ignore that gives no reason or names an unknown rule");

    private static final House STYLE_OF_THE_HOUSE = new House(2.0, 0.5);

    private static final List<Info> TABLE = List.of(
            info(1, "process-comment", Family.COMMENTS, Tier.STYLE, 10, null,
                    "a comment about the prompt, the plan or the history of a change"),
            info(2, "restating-comment", Family.COMMENTS, Tier.STYLE, 10, null,
                    "a comment that says what the next line of code says"),
            info(3, "narration-comment", Family.COMMENTS, Tier.STYLE, 10, null,
                    "a narration opener above a declaration, or a step header in a body"),
            info(4, "section-decoration", Family.COMMENTS, Tier.STYLE, 6, STYLE_OF_THE_HOUSE,
                    "a rule of dashes or a boxed title in a comment"),
            info(5, "doc-restates-name", Family.COMMENTS, Tier.STYLE, 10, null,
                    "a documentation comment made of the words of the name it documents"),
            info(6, "placeholder-remark", Family.COMMENTS, Tier.STANDARD, 20, null,
                    "a remark that the code is a placeholder, or a TODO without a ticket"),
            info(7, "empty-catch", Family.FAILURES, Tier.STRICT, 40, null,
                    "a catch block with no statement"),
            info(8, "catch-without-cause", Family.FAILURES, Tier.STRICT, 40, null,
                    "a catch block that prints or logs without the caught failure"),
            info(9, "catch-returns-default", Family.FAILURES, Tier.STRICT, 40, null,
                    "a catch block that returns a default value and reports nothing"),
            info(10, "catch-only-rethrows", Family.FAILURES, Tier.MAINTAINABILITY, 20, null,
                    "a catch block that only throws what it caught"),
            info(11, "broad-throws-or-catch", Family.FAILURES, Tier.STANDARD, 30, null,
                    "throws or catches every failure where a few are possible"),
            info(12, "redundant-guard", Family.REDUNDANCY, Tier.MAINTAINABILITY, 20, null,
                    "a test or cast that the code before it already guarantees"),
            info(13, "thin-wrapper", Family.REDUNDANCY, Tier.MAINTAINABILITY, 20, null,
                    "a function that only passes its parameters to another"),
            info(14, "local-returned-at-once", Family.REDUNDANCY, Tier.STYLE, 10, null,
                    "a local variable assigned and returned in the next statement"),
            info(15, "duplicate-across-files", Family.REDUNDANCY, Tier.STANDARD, 40, null,
                    "the same function or type in two files"),
            info(16, "duplicate-block", Family.REDUNDANCY, Tier.MAINTAINABILITY, 30, null,
                    "the same ten lines twice in one file"),
            info(17, "literal-only-repetition", Family.REDUNDANCY, Tier.MAINTAINABILITY, 20, null,
                    "five or more statements that differ only in their literals"),
            info(18, "dispatch-ladder", Family.STRUCTURE, Tier.MAINTAINABILITY, 20, null,
                    "four or more branches that compare or type-test one variable"),
            info(19, "wrapping-condition", Family.STRUCTURE, Tier.STYLE, 10, null,
                    "deep nesting under one condition that wraps the whole body"),
            info(20, "eroded-function", Family.STRUCTURE, Tier.STANDARD, 40, null,
                    "a function of cyclomatic complexity above 10"),
            info(21, "stub", Family.UNFINISHED, Tier.STANDARD, 30, null,
                    "a body that says it is not implemented, or an empty body"),
            info(22, "unused-function-or-import", Family.UNFINISHED, Tier.MAINTAINABILITY, 20,
                    null, "a private function or an import that nothing names"),
            info(23, "orphan-file", Family.UNFINISHED, Tier.STANDARD, 20, null,
                    "a file with no users, or a variant of another file by name"),
            info(24, "console-output", Family.UNFINISHED, Tier.STYLE, 10, STYLE_OF_THE_HOUSE,
                    "console output in a file without a main function"),
            info(25, "ineffective-test", Family.TESTS, Tier.STANDARD, 30, null,
                    "a test with no assertion, or an assertion on literals"),
            info(26, "no-blank-lines", Family.STYLE, Tier.STYLE, 10, null,
                    "a function with no blank line between its phases, where the author's"
                            + " own code has them"),
            info(27, "bare-operands", Family.STYLE, Tier.STYLE, 10, null,
                    "a comparison without parentheses beside && or ||, where the author's own"
                            + " code has them"),
            info(28, "unbraced-body", Family.STYLE, Tier.STYLE, 10, null,
                    "a body of if, else, for, while or do without braces, where the author's"
                            + " own code has them"),
            info(29, "misplaced-function", Family.STRUCTURE, Tier.MAINTAINABILITY, 20, null,
                    "a function that uses what the functions of another file use, more than"
                            + " what those of its own file use"),
            java(30, "repeated-outer-name", Family.STYLE, Tier.STYLE, 10,
                    "a name written with its outer class more than 5 times in one file, where"
                            + " the author's own code imports such a name"),
            java(31, "package-qualified-name", Family.STYLE, Tier.STYLE, 10,
                    "a type written with its package, where the author's own code imports"
                            + " it"),
            new Info(32, "repeated-namespace-name", Family.STYLE, Tier.STYLE, 10, true, false,
                    true, null, "a C++ name written with its namespace more than 5 times in a"
                    + " source file or in one function, where the author's own code declares"
                    + " such a name with using"));

    private static Info info(int number, String id, Family family, Tier tier, double cap,
                             House house, String title) {
        return new Info(number, id, family, tier, cap, true, true, true, house, title);
    }

    /** The entry of a rule that reads Java alone. */
    private static Info java(int number, String id, Family family, Tier tier, double cap,
                             String title) {
        return new Info(number, id, family, tier, cap, true, true, false, null, title);
    }

    /** The planned rules, in the order of the plan. */
    public static List<Info> table() {
        return TABLE;
    }

    /** The entry of a rule, or null for an identifier the table does not hold. */
    public static Info info(String id) {
        if (SUPPRESSION.id().equals(id)) {
            return SUPPRESSION;
        }
        return TABLE.stream().filter(i -> i.id().equals(id)).findFirst().orElse(null);
    }
}
