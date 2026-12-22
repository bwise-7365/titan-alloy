package aji.style;

/**
 * One countable trait of how code is written. Every feature is a quotient of two counts,
 * {@code hits} over {@code base}, so that the counts of two sets of lines can be added and the
 * feature of the union read from the sums.
 *
 * <p>A <em>share</em> is the part of the base that has the trait (bodies in braces, of all
 * bodies). A <em>rate</em> is occurrences in so many lines (null checks in 1000 code lines). A
 * <em>mean</em> is a sum over a count (the length of a name).
 */
public enum Feature {

    // ---- braces and layout
    BRACED_BODIES("braced-bodies", Kind.SHARE, 1,
            "bodies of if, else, for, while and do that are in braces"),
    FUNCTION_BRACE_OWN_LINE("function-brace-own-line", Kind.SHARE, 1,
            "functions whose opening brace starts a line"),
    CONTROL_BRACE_OWN_LINE("control-brace-own-line", Kind.SHARE, 1,
            "braced bodies of control statements whose opening brace starts a line"),
    CUDDLED_ELSE("cuddled-else", Kind.SHARE, 1,
            "else after a closing brace that stands on the brace's line"),
    SPACE_AFTER_KEYWORD("space-after-keyword", Kind.SHARE, 1,
            "if, for, while and switch with a blank before the parenthesis"),
    BLANK_LINES_IN_BODIES("blank-lines-in-bodies", Kind.RATE, 100,
            "blank lines inside function bodies, in 100 code lines of bodies"),
    FUNCTIONS_WITH_BLANK("functions-with-blank", Kind.SHARE, 1,
            "functions of 8 or more code lines with a blank line inside"),
    LONG_LINES("long-lines", Kind.SHARE, 1, "lines longer than 100 characters"),
    TAB_INDENT("tab-indent", Kind.SHARE, 1, "indented lines that begin with a tab"),

    // ---- comments
    COMMENT_LINES("comment-lines", Kind.RATE, 100, "comment lines, in 100 code lines"),
    TRAILING_COMMENTS("trailing-comments", Kind.SHARE, 1, "comments that stand behind code"),
    BLOCK_COMMENTS("block-comments", Kind.SHARE, 1,
            "comments that are no documentation and are written as a block comment"),
    LOWER_CASE_COMMENTS("lower-case-comments", Kind.SHARE, 1,
            "comments that begin with a small letter"),
    COMMENTED_FUNCTIONS("commented-functions", Kind.SHARE, 1,
            "functions with a comment directly above them"),
    COMMENTS_IN_BODIES("comments-in-bodies", Kind.RATE, 100,
            "comments on lines of their own inside function bodies, in 100 code lines of bodies"),

    // ---- names
    NAME_LENGTH("name-length", Kind.MEAN, 1,
            "letters in a name that begins with a small letter, counted once in a function"),
    SHORT_NAMES("short-names", Kind.SHARE, 1, "such names of three letters or fewer"),
    UNDERSCORE_NAMES("underscore-names", Kind.SHARE, 1, "such names with an underscore inside"),
    CAMEL_NAMES("camel-names", Kind.SHARE, 1, "such names with a capital inside"),

    // ---- expressions
    PARENTHESIZED_OPERANDS("parenthesized-operands", Kind.SHARE, 1,
            "&& and || with a parenthesis on both sides"),
    RETURN_PARENTHESIZED("return-parenthesized", Kind.SHARE, 1,
            "return statements whose value is in parentheses"),
    TERNARIES("ternaries", Kind.RATE, 1000, "conditional operators, in 1000 code lines"),

    // ---- structure
    COMPLEX_FUNCTIONS("complex-functions", Kind.SHARE, 1,
            "functions of cyclomatic complexity above 10"),
    EROSION("erosion", Kind.SHARE, 1,
            "complexity mass (complexity times the root of the code lines) that lies in"
                    + " functions of cyclomatic complexity above 10"),
    DECISIONS("decisions", Kind.RATE, 100, "decisions, in 100 code lines of functions"),
    LONG_FUNCTIONS("long-functions", Kind.SHARE, 1, "functions of more than 50 code lines"),
    DEEP_FUNCTIONS("deep-functions", Kind.SHARE, 1,
            "functions with control blocks nested 4 deep or more"),
    FUNCTION_LENGTH("function-length", Kind.MEAN, 1, "code lines in a function"),
    EARLY_EXITS("early-exits", Kind.RATE, 1000,
            "an if whose body begins with return, continue, break or throw, in 1000 code lines"),
    NULL_CHECKS("null-checks", Kind.RATE, 1000,
            "comparisons with null, nullptr or NULL, in 1000 code lines"),
    CATCH_BLOCKS("catch-blocks", Kind.RATE, 1000, "catch blocks, in 1000 code lines"),

    // ---- namespaces and imports
    QUALIFIED_NAMES("qualified-names", Kind.RATE, 1000,
            "names written with their namespace or package, in 1000 code lines"),
    REPEATED_QUALIFIER("repeated-qualifier", Kind.SHARE, 1,
            "namespaces or packages written out more than 5 times in one file, of those written"
                    + " out in a file at all"),
    REPEATED_OUTER_NAMES("repeated-outer-names", Kind.SHARE, 1,
            "Java names written with their outer class that are written so more than 5 times in"
                    + " one file, of all the names written with their outer class"),
    WILDCARD_IMPORTS("wildcard-imports", Kind.SHARE, 1, "Java imports that end with a star");

    public enum Kind { SHARE, RATE, MEAN }

    private final String id;
    private final Kind kind;
    private final int scale;
    private final String title;

    Feature(String id, Kind kind, int scale, String title) {
        this.id = id;
        this.kind = kind;
        this.scale = scale;
        this.title = title;
    }

    /** The identifier used in the tables. */
    public String id() {
        return id;
    }

    public Kind kind() {
        return kind;
    }

    /** For a rate, the number of lines it is given in; 1 otherwise. */
    public int scale() {
        return scale;
    }

    public String title() {
        return title;
    }

    /** The feature with an identifier, or null. */
    public static Feature of(String id) {
        for (Feature f : values()) {
            if (f.id.equals(id)) {
                return f;
            }
        }

        return null;
    }
}
