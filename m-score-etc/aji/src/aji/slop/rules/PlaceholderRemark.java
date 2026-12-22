package aji.slop.rules;

import aji.model.Dep;
import aji.shape.CommentBlock;
import aji.shape.SourceFile;
import aji.slop.Finding;
import aji.slop.Fix;
import aji.slop.Rule;
import aji.slop.Rules;
import aji.slop.edits.Comments;
import aji.text.Words;

import java.util.HashSet;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Rule 6 of PLAN-slop.md: a remark that the code is not finished. It has two forms.
 *
 * <p><b>A placeholder phrase</b>: "in a real implementation", "for now", "simplified version",
 * "not implemented", and the others of {@link Words#PLACEHOLDER}. The phrase says that what
 * stands here is not what should stand here.
 *
 * <p><b>A mark of work left to do</b> at the start of a comment line, such as TODO or FIXME,
 * in a comment that cites no ticket. Its strength is {@link #MARK}, since many careful
 * projects write such marks.
 *
 * <p>No patch can finish the work, so the fix is advice: finish it, or record it as a work
 * item and cite the item in the comment. The advice gives the number of files that depend on
 * the file, by which the items can be ranked. The idea comes from aislop; the phrase list is
 * aji's own.
 */
public final class PlaceholderRemark implements Rule {

    /** The strength of a mark of work left to do. */
    static final double MARK = 0.5;

    private static final Info INFO = Rules.info("placeholder-remark");
    private static final Pattern TAG = Pattern.compile("^[@\\\\](?:todo|fixme)\\b",
            Pattern.CASE_INSENSITIVE);

    @Override
    public Info info() {
        return INFO;
    }

    @Override
    public void find(Context context, SourceFile file, Sink sink) {
        int users = -1;

        for (CommentBlock block : file.shape().comments()) {
            String joined = block.joined();
            if (Words.namesLicense(block.prose())
                    || Words.IGNORE.matcher(joined).find()) {
                continue;
            }
            String phrase = null;
            for (String sentence : Words.sentences(joined)) {
                Words.Phrase found = Words.phrase(Words.PLACEHOLDER, sentence);
                if (found != null) {
                    phrase = found.text();
                    break;
                }
            }
            String mark;

            if (phrase != null || Words.TICKET.matcher(joined).find()) {
                mark = null;
            } else {
                mark = mark(file, block);
            }

            if (phrase == null && mark == null) {
                continue;
            }
            if (users < 0) {
                users = users(context, file.path());
            }
            String why;

            if (phrase != null) {
                why = "it says that the code is not finished (\"" + phrase + "\")";
            } else {
                why = "it marks work left to do and cites no ticket (\"" + mark + "\")";
            }

            double strength = phrase != null ? 1.0 : MARK;
            sink.report(new Finding(INFO.id(), file.path(), block.fromLine(), block.toLine(),
                            Rule.functionAt(file, block.fromLine()), strength, why),
                    Fix.advice("finish the work, or record it as a work item and cite the item in"
                            + " the comment; " + Words.counted(users, "file depends",
                            "files depend") + " on this file", ""));
        }
    }

    /** The mark of work left to do that starts a line of a block, or null. */
    private static String mark(SourceFile file, CommentBlock block) {
        for (Comments.Line line : Comments.lines(file, block)) {
            Matcher m = Words.TASK.matcher(line.text());
            if (m.lookingAt()) {
                return m.group();
            }
            m = TAG.matcher(line.text());
            if (m.find()) {
                return m.group();
            }
        }

        return null;
    }

    /** The number of files that depend on a file. */
    private static int users(Context context, String path) {
        Set<String> from = new HashSet<>();

        for (Dep d : context.model().deps()) {
            if (d.to().equals(path)) {
                from.add(d.from());
            }
        }

        return from.size();
    }
}
