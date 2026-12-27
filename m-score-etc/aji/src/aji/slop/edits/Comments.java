package aji.slop.edits;

import aji.lex.Token;
import aji.shape.CommentBlock;
import aji.shape.Function;
import aji.shape.SourceFile;
import aji.slop.Fix;

import java.util.ArrayList;
import java.util.List;

/**
 * A comment block line by line, with the place of each line's words in the text, so that a
 * rule can change or delete one line of a comment. Also where a comment stands: inside the
 * body of a function, or above a declaration.
 */
public final class Comments {

    private Comments() {
    }

    /**
     * One source line of a comment block.
     *
     * @param number the line, counted from 1
     * @param text   the words of the line: without the comment markers, the star that leads a
     *               line of a block comment, and the blanks around them
     * @param start  the offset of the first character of {@code text}
     * @param end    the offset after its last character
     * @param alone  whether the source line holds nothing else, so that deleting the line
     *               leaves the comment whole: a line comment that fills its line, or an inner
     *               line of a block comment
     */
    public record Line(int number, String text, int start, int end, boolean alone) {
    }

    /** The lines of a block, in order. */
    public static List<Line> lines(SourceFile file, CommentBlock block) {
        String text = file.text();
        List<Line> out = new ArrayList<>();
        boolean lineForm = text.startsWith("//", block.start());

        for (int n = block.fromLine(); n <= block.toLine(); n++) {
            int lineStart = file.lineStarts()[n - 1];
            int lineEnd = lineStart + file.line(n).length();
            int from = Math.max(lineStart, block.start());
            int to = Math.min(lineEnd, block.end());
            while (from < to && Character.isWhitespace(text.charAt(from))) {
                from++;
            }
            // A line is alone when it can be deleted without touching the marks of the comment or
            // the code before it.
            boolean alone;
            if (lineForm) {
                alone = text.substring(lineStart, from).isBlank();
                from += 2;
                if (block.form() == CommentBlock.Form.DOC && from < to) {
                    from++;                                         // The third mark of /// or //!
                    if (from < to && text.charAt(from) == '<') {
                        from++;
                    }
                }
            } else {
                boolean first = n == block.fromLine();
                boolean last = n == block.toLine();
                if (first) {
                    from += block.form() == CommentBlock.Form.DOC ? 3 : 2;
                } else if (from < to && text.charAt(from) == '*' && !text.startsWith("*/", from)) {
                    from++;
                }
                if (last) {
                    to = Math.max(from, to - 2);
                }
                alone = !first && !last;
            }
            from = Math.min(from, to);
            while (from < to && Character.isWhitespace(text.charAt(from))) {
                from++;
            }
            while (to > from && Character.isWhitespace(text.charAt(to - 1))) {
                to--;
            }
            out.add(new Line(n, text.substring(from, to), from, to, alone));
        }

        return out;
    }

    /** A statement is read up to this many tokens. */
    public static final int STATEMENT_TOKENS = 60;

    /**
     * The code tokens of the statement that starts on a line: up to its semicolon or the brace
     * that opens its block, and no more than {@link #STATEMENT_TOKENS} tokens.
     */
    public static List<Token> statement(SourceFile file, int line) {
        List<Token> code = file.code();
        int lo = 0;
        int hi = code.size();

        while (lo < hi) {                               // The first token on or after the line
            int mid = (lo + hi) >>> 1;
            if (code.get(mid).line() < line) {
                lo = mid + 1;
            } else {
                hi = mid;
            }
        }

        List<Token> out = new ArrayList<>();
        int depth = 0;

        for (int k = lo; k < code.size() && out.size() < STATEMENT_TOKENS; k++) {
            Token t = code.get(k);
            out.add(t);
            if (t.isPunct("(")) {
                depth++;
            } else if (t.isPunct(")")) {
                depth--;
            } else if (depth <= 0 && (t.isPunct(";") || t.isPunct("{"))) {
                break;
            }
        }

        return out;
    }

    /** The function whose body holds a line, or null when the line is outside every body. */
    public static Function bodyAt(SourceFile file, int line) {
        for (Function fn : file.shape().functions()) {
            if (file.code().get(fn.bodyOpen()).line() < line && line < fn.toLine()) {
                return fn;
            }
        }

        return null;
    }

    /** Whether a block stands directly above code and outside every function body. */
    public static boolean aboveDeclaration(SourceFile f, CommentBlock block) {
        return !block.trailing() && block.nextCodeLine() == block.toLine() + 1
                && bodyAt(f, block.fromLine()) == null;
    }

    /**
     * The edit that replaces the words of one line of a comment, or deletes the line when the
     * new words are empty and the line stands alone.
     */
    public static Fix.Edit replace(SourceFile f, Line line, String words) {
        if (words.isEmpty() && line.alone()) {
            return Edits.deleteLines(f, line.number(), line.number());
        }
        return new Fix.Edit(line.start(), line.end(), words);
    }
}
