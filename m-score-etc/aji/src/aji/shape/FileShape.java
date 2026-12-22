package aji.shape;

import java.util.List;

/**
 * What one source file is made of, beyond its tokens.
 *
 * <p>Every line is a code line (it holds a code token), a comment line (it holds comment text
 * and no code) or a blank line, so the three counts add up to {@code lines}.
 *
 * @param comments   the comment blocks, in the order of the text
 * @param functions  the functions with bodies, in the order of the text; empty when the units
 *                   were not found
 * @param unitsFound false when the braces of the file do not match, which conditional
 *                   compilation and macros can cause in C++; the comments and the line counts
 *                   are still right
 */
public record FileShape(List<CommentBlock> comments, List<Function> functions, int lines,
                        int codeLines, int commentLines, int blankLines, boolean unitsFound) {

    public FileShape {
        comments = List.copyOf(comments);
        functions = List.copyOf(functions);
    }

    /** The function whose declaration and body hold the line, or null. */
    public Function functionAt(int line) {
        for (Function f : functions) {
            if (f.fromLine() <= line && line <= f.toLine()) {
                return f;
            }
        }

        return null;
    }
}
