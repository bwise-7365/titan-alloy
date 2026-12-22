package aji.slop.rules;

import aji.shape.CommentBlock;
import aji.shape.SourceFile;
import aji.slop.Finding;
import aji.slop.Fix;
import aji.slop.Rule;
import aji.slop.Rules;
import aji.slop.edits.Edits;
import aji.text.Words;

import java.util.ArrayList;
import java.util.List;

/**
 * Rule 1 of PLAN-slop.md: a comment about the process that produced the code. It refers to a
 * prompt, a plan of work or a review ("as per the requirements"), or it tells the history of a
 * change ("previously this used a loop", "no longer needed"). Neither helps a reader of the
 * code as it stands, and the history belongs in the commit message.
 *
 * <p>A block that states a reason, cites a ticket or carries a documentation tag is left
 * alone, as is a license header. The fix is a patch that deletes the block when every sentence
 * of it is about the process and each such sentence opens with its phrase (within its first
 * three words). Otherwise the comment also says something about the code, and the fix is
 * advice to take the history out and keep the rest.
 *
 * <p>The idea of the rule comes from aislop (comments about the prompt and the change) and
 * from code-provenance; the phrase lists in {@link Words} are aji's own.
 */
public final class ProcessComment implements Rule {

    /** The strength of a finding whose phrases all have an innocent reading as well. */
    static final double WEAK = 0.6;

    /** A sentence opens with its phrase when at most this many words stand before it. */
    static final int OPENING_WORDS = 2;

    private static final Info INFO = Rules.info("process-comment");

    @Override
    public Info info() {
        return INFO;
    }

    /** One sentence that is about the process: the phrase found, and how sure the match is. */
    private record Hit(Words.Phrase phrase, boolean history, boolean strong) {
    }

    @Override
    public void find(Context context, SourceFile file, Sink sink) {
        for (CommentBlock block : file.shape().comments()) {
            List<String> prose = block.prose();
            if (Words.statesReason(prose) || Words.namesLicense(prose)
                    || Words.IGNORE.matcher(block.joined()).find()) {
                continue;
            }
            List<String> sentences = Words.sentences(block.joined());
            List<Hit> hits = new ArrayList<>();
            for (String sentence : sentences) {
                Hit hit = hit(sentence);
                if (hit != null) {
                    hits.add(hit);
                }
            }
            if (hits.isEmpty()) {
                continue;
            }
            boolean strong = hits.stream().anyMatch(Hit::strong);
            boolean history = hits.stream().allMatch(Hit::history);
            Hit first = hits.stream().filter(h -> h.strong() == strong).findFirst().orElseThrow();
            String what = "it refers to a prompt, a plan or a review";

            if (first.history()) {
                what = "it tells the history of a change";
            }

            String why = what + " (\"" + first.phrase().text() + "\")";
            Finding finding = new Finding(INFO.id(), file.path(), block.fromLine(), block.toLine(),
                    Rule.functionAt(file, block.fromLine()), strong ? 1.0 : WEAK, why);
            String where;

            if (history) {
                where = "the history of a change belongs in the commit message";
            } else {
                where = "a reader of the code has no use for the process that produced it";
            }

            boolean nothingElse = hits.size() == sentences.size()
                    && hits.stream().allMatch(h -> h.phrase().wordsBefore() <= OPENING_WORDS);
            if (nothingElse) {
                sink.report(finding, Fix.patch(List.of(Edits.deleteComment(file, block)),
                        "delete the comment; " + where,
                        List.of("every sentence of the comment opens with a phrase about the"
                                        + " process",
                                "the comment states no reason, cites no ticket and has no"
                                        + " documentation tag"),
                        List.of()));
            } else {
                String part = history ? "the history" : "the reference to the process";
                sink.report(finding, Fix.advice("take " + part + " out of the comment and keep what"
                        + " describes the code as it stands; " + where, ""));
            }
        }
    }

    private static Hit hit(String sentence) {
        Words.Phrase found = Words.phrase(Words.PROMPT, sentence);

        if (found != null) {
            return new Hit(found, false, true);
        }

        found = Words.phrase(Words.HISTORY, sentence);

        if (found != null) {
            return new Hit(found, true, true);
        }

        found = Words.phrase(Words.PROMPT_WEAK, sentence);

        if (found != null) {
            return new Hit(found, false, false);
        }

        found = Words.phrase(Words.HISTORY_WEAK, sentence);
        return found == null ? null : new Hit(found, true, false);
    }
}
