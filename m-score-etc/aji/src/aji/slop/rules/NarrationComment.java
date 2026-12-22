package aji.slop.rules;

import aji.shape.CommentBlock;
import aji.shape.Function;
import aji.shape.SourceFile;
import aji.slop.Finding;
import aji.slop.Fix;
import aji.slop.Rule;
import aji.slop.Rules;
import aji.slop.edits.Comments;
import aji.slop.edits.Edits;
import aji.text.Words;

import java.util.List;
import java.util.Locale;

/**
 * Rule 3 of PLAN-slop.md: a comment that narrates. It has two forms.
 *
 * <p><b>A narration opener</b> above a declaration: "This method…", "It handles…", "Helper
 * function to…". The opener tells the reader that a method is a method. The fix is advice to
 * say what the declaration does not show: the reason, the unit or the constraint.
 *
 * <p><b>A step header</b> inside a body: "Step 2:", "First,", "Then,", "Finally,", or a number
 * as in "1." The mark numbers the code as an explanation would, and goes out of date when the
 * code changes. The fix is a patch that takes the mark out and keeps the words, or deletes the
 * comment when the mark is all of it. A mark without a number ("Then,") has strength
 * {@link #WEAK}. A step header in a function of cyclomatic complexity
 * above {@link #COMPLEX} is left alone: it marks a place where rule 20 can cut the function.
 *
 * <p>A block that states a reason, cites a ticket or carries a documentation tag is exempt.
 * The idea comes from aislop and code-provenance; the lists in {@link Words} are aji's own.
 */
public final class NarrationComment implements Rule {

    /** The strength of a finding whose words are also ordinary usage. */
    static final double WEAK = 0.6;

    /** The complexity above which a function is eroded (rule 20). */
    static final int COMPLEX = 10;

    private static final Info INFO = Rules.info("narration-comment");

    @Override
    public Info info() {
        return INFO;
    }

    @Override
    public void find(Context context, SourceFile file, Sink sink) {
        for (CommentBlock block : file.shape().comments()) {
            List<String> prose = block.prose();
            if (block.trailing() || Words.statesReason(prose)
                    || Words.namesLicense(prose)
                    || Words.IGNORE.matcher(block.joined()).find()) {
                continue;
            }
            Function body = Comments.bodyAt(file, block.fromLine());
            if (body != null) {
                stepHeader(file, block, body, sink);
            } else if (Comments.aboveDeclaration(file, block)) {
                opener(file, block, sink);
            }
        }
    }

    private static void opener(SourceFile file, CommentBlock block, Sink sink) {
        List<String> sentences = Words.sentences(block.joined());

        if (sentences.isEmpty()) {
            return;
        }

        String first = sentences.get(0).replaceFirst("^(?:<[^>]+>\\s*)+", "");
        Words.Phrase found = Words.phrase(Words.NARRATION, first);

        if (found == null) {
            return;
        }

        sink.report(new Finding(INFO.id(), file.path(), block.fromLine(), block.toLine(), "",
                        1.0, "it opens by narrating what the declaration"
                        + " is (\"" + found.text() + "\")"),
                Fix.advice("say what the declaration does not show, such as the reason, the unit"
                        + " or the constraint, and drop the opener", ""));
    }

    private static void stepHeader(SourceFile file, CommentBlock block, Function body,
                                   Sink sink) {
        List<Comments.Line> lines = Comments.lines(file, block);
        Comments.Line first = lines.get(0);
        int mark = Words.stepMark(first.text());

        if (mark == 0 || body.complexity() > COMPLEX) {
            return;
        }

        String written = first.text().substring(0, mark).strip();
        boolean numbered = written.chars().anyMatch(Character::isDigit);

        if (numbered && !written.toLowerCase(Locale.ROOT).matches("^(?:step|phase|stage|part)\\b.*")
                && lines.size() > 1) {
            return;                                     // A numbered list inside a longer comment
        }

        String rest = first.text().substring(mark).strip();
        Finding finding = new Finding(INFO.id(), file.path(), block.fromLine(), block.toLine(),
                body.name(), numbered ? 1.0 : WEAK, "it opens with the mark of a step (\""
                + written + "\")");
        Fix.Edit edit;

        if (rest.isEmpty() && lines.size() == 1) {
            edit = Edits.deleteComment(file, block);
        } else {
            edit = Comments.replace(file, first, capitalized(rest));
        }

        String advice = "take the step mark out and keep the words";

        if (rest.isEmpty()) {
            advice = "delete the step mark";
        }

        sink.report(finding, Fix.patch(List.of(edit), advice,
                List.of("the comment states no reason and cites no ticket",
                        "the function is not one that rule 20 would cut at this comment"),
                List.of()));
    }

    private static String capitalized(String words) {
        if (words.isEmpty()) {
            return words;
        }

        return words.substring(0, 1).toUpperCase(Locale.ROOT) + words.substring(1);
    }
}
