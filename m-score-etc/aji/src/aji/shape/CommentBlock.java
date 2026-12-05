package aji.shape;

import java.util.List;

/**
 * One comment as a reader sees it: a run of line comments on adjacent lines, or one block
 * comment.
 *
 * @param form         line comments, a block comment, or documentation
 * @param fromLine     the first line of the block, counted from 1
 * @param toLine       its last line
 * @param start        the offset of its first character in the file's text
 * @param end          the offset after its last character
 * @param prose        its lines without the comment markers
 * @param header       whether it is the first thing in the file, before any code
 * @param trailing     whether code precedes it on its line
 * @param nextCodeLine the line of the first code after it, or 0 when none follows
 */
public record CommentBlock(Form form, int fromLine, int toLine, int start, int end,
                           List<String> prose, boolean header, boolean trailing,
                           int nextCodeLine) {

    public enum Form { LINE, BLOCK, DOC }

    public CommentBlock {
        prose = List.copyOf(prose);
    }

    /** The prose as one line of text. */
    public String joined() {
        return String.join(" ", prose).replaceAll("\\s+", " ").trim();
    }
}
