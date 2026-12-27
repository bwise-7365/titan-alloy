package aji.slop.edits;

import aji.lex.Token;
import aji.shape.CommentBlock;
import aji.shape.Function;
import aji.shape.SourceFile;
import aji.slop.Fix;
import aji.slop.Fix.Edit;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** Builds edits and applies them to a text. */
public final class Edits {

    private Edits() {
    }

    /**
     * The text after the edits. The edits may come in any order and must not overlap.
     *
     * @throws IllegalArgumentException when two edits overlap or one lies outside the text
     */
    public static String apply(String text, List<Edit> edits) {
        List<Edit> sorted = new ArrayList<>(edits);
        sorted.sort(Comparator.comparingInt(Edit::start).thenComparingInt(Edit::end));
        StringBuilder b = new StringBuilder(text.length());
        int at = 0;

        for (Edit e : sorted) {
            if (e.start() < at || e.end() > text.length()) {
                throw new IllegalArgumentException("edits overlap or leave the text at "
                        + e.start());
            }
            b.append(text, at, e.start()).append(e.replacement());
            at = e.end();
        }

        return b.append(text, at, text.length()).toString();
    }

    /**
     * The edit that deletes a comment block and leaves the lines around it tidy. A block that
     * fills its lines goes with those lines, and with the blank line after them when the block
     * stood between two blank lines or at the top of the file, so that no two blank lines are
     * left together. A comment behind code goes with the blanks before it. A block comment in
     * front of code on its line goes with the blanks after it.
     */
    public static Edit deleteComment(SourceFile file, CommentBlock block) {
        String text = file.text();
        int lineStart = file.lineStarts()[block.fromLine() - 1];
        int lineEnd = endOfLine(file, block.toLine());
        boolean nothingBefore = text.substring(lineStart, block.start()).isBlank();
        boolean nothingAfter = text.substring(block.end(), lineEnd).isBlank();

        if (nothingBefore && nothingAfter) {
            int to = block.toLine();
            boolean blankAfter = to < file.lineStarts().length && file.line(to + 1).isBlank();
            boolean blankBefore = block.fromLine() == 1 || file.line(block.fromLine() - 1)
                    .isBlank();
            return deleteLines(file, block.fromLine(), blankAfter && blankBefore ? to + 1 : to);
        }

        if (nothingAfter) {
            int from = block.start();
            while (from > lineStart && (text.charAt(from - 1) == ' '
                    || text.charAt(from - 1) == '\t')) {
                from--;
            }
            return new Edit(from, block.end(), "");
        }

        int to = block.end();

        while (to < lineEnd && (text.charAt(to) == ' ' || text.charAt(to) == '\t')) {
            to++;
        }

        return new Edit(block.start(), to, "");
    }

    /** The edit that deletes whole lines, with their line ends. */
    public static Edit deleteLines(SourceFile f, int fromLine, int toLine) {
        int from = f.lineStarts()[fromLine - 1];
        int to = toLine < f.lineStarts().length ? f.lineStarts()[toLine] : f.text().length();
        return new Edit(from, to, "");
    }

    /** The edit that replaces a run of code tokens, from the first to the last, by a text. */
    public static Edit replaceTokens(SourceFile f, int first, int last, String replacement) {
        return new Edit(f.code().get(first).start(), f.code().get(last).end(), replacement);
    }

    /** The line end that a file uses. */
    public static String eol(SourceFile f) {
        return f.text().contains("\r\n") ? "\r\n" : "\n";
    }

    /** The white space that begins a line. */
    public static String indent(SourceFile file, int line) {
        String text = file.text();
        int from = file.lineStarts()[line - 1];
        int to = from;

        while (to < text.length() && (text.charAt(to) == ' ' || text.charAt(to) == '\t')) {
            to++;
        }

        return text.substring(from, to);
    }

    /** A line as it stands in the file, with its line end. */
    public static String raw(SourceFile f, int line) {
        int from = f.lineStarts()[line - 1];
        int to = line < f.lineStarts().length ? f.lineStarts()[line] : f.text().length();
        return f.text().substring(from, to);
    }

    /** Whether a run of code tokens has its lines to itself: no other code before or after. */
    public static boolean wholeLines(SourceFile f, int first, int last) {
        List<Token> code = f.code();
        return (first == 0 || code.get(first - 1).endLine() < code.get(first).line())
                && (last + 1 >= code.size() || code.get(last
                + 1).line() > code.get(last).endLine());
    }

    /**
     * The edit that deletes a function with the comment directly above it and one blank line
     * beside it, or null when the function does not have its lines to itself.
     */
    public static Edit deleteFunction(SourceFile file, Function fn) {
        if (!wholeLines(file, fn.head(), fn.bodyClose())) {
            return null;
        }

        int from = fn.fromLine();

        for (CommentBlock b : file.shape().comments()) {
            if (!b.trailing() && b.nextCodeLine() == fn.fromLine() && b.toLine() == from - 1) {
                from = b.fromLine();
            }
        }

        int to = fn.toLine();

        if (to < file.shape().lines() && raw(file, to + 1).isBlank()) {
            to++;
        } else if (from > 1 && raw(file, from - 1).isBlank()) {
            from--;
        }

        return deleteLines(file, from, to);
    }

    /** The offset of the end of a line, before its line end. */
    public static int endOfLine(SourceFile file, int line) {
        String text = file.text();
        int from = file.lineStarts()[line - 1];
        int to = line < file.lineStarts().length ? file.lineStarts()[line] : text.length();

        while (to > from && (text.charAt(to - 1) == '\n' || text.charAt(to - 1) == '\r')) {
            to--;
        }

        return to;
    }

    /**
     * The edits that take the lines of a block out of what encloses it: the lines from
     * {@code headLine} to the line of the opening brace go, the lines after the closing brace
     * through {@code tailLine} go with the brace's own line, and the lines between lose the
     * indentation that the block gave them. Null when the block is not laid out so that whole
     * lines can go: the head must start its line, the opening brace must end its line, and
     * the closing brace must start its line with the tail ending its own.
     */
    public static List<Fix.Edit> unwrap(SourceFile file, int head, int open, int close, int tail) {
        List<Token> code = file.code();
        int headLine = code.get(head).line();
        int openLine = code.get(open).line();
        int closeLine = code.get(close).line();
        int tailLine = code.get(tail).endLine();
        boolean headStarts = head == 0 || code.get(head - 1).endLine() < headLine;
        boolean openEnds = open + 1 >= code.size() || code.get(open + 1).line() > openLine;
        boolean closeStarts = code.get(close - 1).endLine() < closeLine;
        boolean tailEnds = tail + 1 >= code.size() || code.get(tail + 1).line() > tailLine;

        if (!headStarts || !openEnds || !closeStarts || !tailEnds || closeLine <= openLine) {
            return null;
        }

        if (comment(file, headLine, openLine) || comment(file, closeLine, tailLine)) {
            return null;                                // A comment would go with the lines
        }

        List<Fix.Edit> edits = new ArrayList<>();
        edits.add(deleteLines(file, headLine, openLine));
        String outer = indentation(file.line(headLine));
        String inner = null;

        for (int n = openLine + 1; n < closeLine; n++) {
            if (!file.line(n).isBlank()) {
                inner = inner == null ? indentation(file.line(n)) : inner;
            }
        }

        int cut = inner != null && inner.startsWith(outer) ? inner.length() - outer.length() : 0;

        for (int n = openLine + 1; n < closeLine && cut > 0; n++) {
            String text = file.line(n);
            if (!text.isBlank() && indentation(text).length() >= outer.length() + cut) {
                int start = file.lineStarts()[n - 1] + outer.length();
                edits.add(new Fix.Edit(start, start + cut, ""));
            }
        }

        edits.add(deleteLines(file, closeLine, tailLine));
        return edits;
    }

    private static boolean comment(SourceFile file, int fromLine, int toLine) {
        for (Token t : file.tokens()) {
            if (t.isComment() && t.line() <= toLine && t.endLine() >= fromLine) {
                return true;
            }
        }

        return false;
    }

    private static String indentation(String line) {
        int k = 0;
        while (k < line.length() && (line.charAt(k) == ' ' || line.charAt(k) == '\t')) {
            k++;
        }
        return line.substring(0, k);
    }
}
