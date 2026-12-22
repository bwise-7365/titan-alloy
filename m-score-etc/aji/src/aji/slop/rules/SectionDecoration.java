package aji.slop.rules;

import aji.shape.CommentBlock;
import aji.shape.SourceFile;
import aji.slop.Finding;
import aji.slop.Fix;
import aji.slop.Rule;
import aji.slop.Rules;
import aji.slop.edits.Comments;
import aji.slop.edits.Edits;
import aji.text.Words;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Rule 4 of PLAN-slop.md: decoration in a comment. Three things are found:
 * <ul>
 * <li>a rule: a comment line of six or more rule characters and nothing else, alone or around
 *     the one line of a title;</li>
 * <li>a framed title: words with rule characters before or after them, six or more in all,
 *     as in {@code === Title ===};</li>
 * <li>outside function bodies, a numbered header such as "Phase 1: parsing".</li>
 * </ul>
 * A rule inside a comment of two or more lines of prose is left alone: there it underlines a
 * table or sets off a formula. The fix is a patch that deletes the rules and keeps each title
 * as a plain comment. When a rule shares its line with the start or the end of a block
 * comment, the fix is advice.
 *
 * <p>Many projects divide their files this way on purpose. The rule is one of those that give
 * way to the style of the house: the engine switches it off for a project whose own older code
 * does the same, or in which more than half of the files do. A block that states a reason,
 * cites a ticket, carries a documentation tag or names a license is exempt. The idea comes
 * from aislop.
 */
public final class SectionDecoration implements Rule {

    /** The fewest rule characters that make a decoration. */
    static final int RULE_LENGTH = 6;

    private static final Info INFO = Rules.info("section-decoration");

    private static final String MARK = "[-=*#~_+/]";
    private static final Pattern RULE = Pattern.compile("^(?:" + MARK + "\\s*){" + RULE_LENGTH
            + ",}$");
    private static final Pattern FRAMED = Pattern.compile("^(" + MARK + "{3,})\\s*(\\S.*?)\\s*("
            + MARK + "*)$");
    private static final Pattern UNDERLINED = Pattern.compile("^(\\S.*?)\\s*(" + MARK + "{"
            + RULE_LENGTH + ",})$");
    private static final Pattern NUMBERED = Pattern.compile(
            "^(?:phase|part|section|stage)\\s+\\d+\\s*[:.\\-–—]\\s*(.*)$",
            Pattern.CASE_INSENSITIVE);

    /** What a line of a comment is, for this rule. */
    enum Kind { RULE, FRAMED, UNDERLINED, NUMBERED, EMPTY, PLAIN }

    /**
     * @param title the words that a framed, underlined or numbered line keeps; "" otherwise
     */
    record Read(Kind kind, String title) {
    }

    @Override
    public Info info() {
        return INFO;
    }

    @Override
    public void find(Context context, SourceFile file, Sink sink) {
        for (CommentBlock block : file.shape().comments()) {
            List<String> prose = block.prose();
            if (Words.statesReason(prose) || Words.namesLicense(prose)
                    || Words.IGNORE.matcher(block.joined()).find()) {
                continue;
            }
            check(file, block, sink);
        }
    }

    private static void check(SourceFile file, CommentBlock block, Sink sink) {
        boolean fileLevel = Comments.bodyAt(file, block.fromLine()) == null;
        List<Comments.Line> lines = Comments.lines(file, block);
        List<Read> read = new ArrayList<>();
        int plain = 0;
        for (Comments.Line line : lines) {
            Read r = read(line.text(), fileLevel);
            read.add(r);
            plain += r.kind() == Kind.PLAIN ? 1 : 0;
        }

        List<Fix.Edit> edits = new ArrayList<>();
        int rules = 0;
        int titles = 0;
        boolean patch = true;
        for (int k = 0; k < lines.size(); k++) {
            Kind kind = read.get(k).kind();
            boolean rule = kind == Kind.RULE && plain <= 1;
            boolean title = kind == Kind.FRAMED || kind == Kind.NUMBERED
                    || (kind == Kind.UNDERLINED && plain == 0);
            rules += rule ? 1 : 0;
            titles += title ? 1 : 0;
            patch &= !rule || lines.get(k).alone();
            if (patch && (rule || title)) {
                edits.add(Comments.replace(file, lines.get(k), read.get(k).title()));
            }
        }
        if (rules + titles == 0) {
            return;
        }

        boolean framing = titles > 0 || plain == 1;
        Finding finding = new Finding(INFO.id(), file.path(), block.fromLine(), block.toLine(),
                Rule.functionAt(file, block.fromLine()), 1.0, why(rules, framing));
        String advice;

        if (framing) {
            advice = "keep the title as a plain comment and delete the decoration";
        } else {
            advice = "delete the rule";
        }

        boolean rulesAlone = rules == lines.size();

        if (rulesAlone) {
            sink.report(finding, Fix.patch(List.of(Edits.deleteComment(file, block)), advice,
                    List.of("the comment holds rule characters alone"), List.of()));
        } else {
            sink.report(finding, fix(patch ? edits : null, advice));
        }
    }

    private static String why(int rules, boolean framing) {
        if (rules == 0) {
            return "it frames or numbers a title";
        }

        if (framing) {
            return "it frames a title with rules of dashes or like characters";
        }

        return "it is a rule of dashes or like characters and nothing else";
    }

    /** The patch that keeps the words of a comment, or advice where there are no edits. */
    private static Fix fix(List<Fix.Edit> edits, String advice) {
        if (edits == null) {
            return Fix.advice(advice + "; a rule shares its line with the"
                    + " start or the end of the block comment, so no patch is offered", "");
        }
        return Fix.patch(edits, advice, List.of("the words of the comment are kept"), List.of());
    }

    /** What one line of a comment is. */
    static Read read(String text, boolean fileLevel) {
        if (text.isEmpty()) {
            return new Read(Kind.EMPTY, "");
        }

        if (RULE.matcher(text).matches()) {
            return new Read(Kind.RULE, "");
        }

        Matcher m = FRAMED.matcher(text);

        if (m.matches() && m.group(1).length() + m.group(3).length() >= RULE_LENGTH
                && m.group(2).chars().anyMatch(Character::isLetter)) {
            return new Read(Kind.FRAMED, m.group(2));
        }

        m = UNDERLINED.matcher(text);

        if (m.matches() && m.group(1).chars().anyMatch(Character::isLetter)) {
            return new Read(Kind.UNDERLINED, m.group(1));
        }

        m = NUMBERED.matcher(text);

        if (fileLevel && m.matches()) {
            return new Read(Kind.NUMBERED, m.group(1).strip());
        }

        return new Read(Kind.PLAIN, "");
    }
}
