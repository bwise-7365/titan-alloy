package aji.lex;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * A small lexer for Java and C++ source, enough to find identifiers, dotted names and
 * {@code #include} lines while ignoring comments and literals, and, on request, to keep the
 * comments with their positions.
 *
 * <p>It does not check that the source is well formed. Unterminated comments and literals end
 * at the end of the text (or, for ordinary literals, at the end of the line), so a damaged file
 * still yields its earlier tokens.
 */
public final class Lexer {

    public enum Dialect { JAVA, CPP }

    private static final Set<String> RAW_STRING_PREFIXES = Set.of("R", "u8R", "uR", "UR", "LR");

    private final String s;
    private final Dialect dialect;
    private final boolean keepComments;
    private final List<Token> out = new ArrayList<>();
    private int i;
    private int line = 1;
    private boolean atLineStart = true;

    private Lexer(String text, Dialect dialect, boolean keepComments) {
        this.s = text;
        this.dialect = dialect;
        this.keepComments = keepComments;
    }

    /** The tokens of the text without its comments. */
    public static List<Token> tokens(String text, Dialect dialect) {
        Lexer lx = new Lexer(text, dialect, false);
        lx.run();
        return lx.out;
    }

    /**
     * The tokens of the text with every comment as a {@code COMMENT} token. Without the
     * comments the list equals that of {@link #tokens}. The tokens are in the order of the
     * text, except that a comment inside a preprocessor line follows that line's token.
     */
    public static List<Token> all(String text, Dialect dialect) {
        Lexer lx = new Lexer(text, dialect, true);
        lx.run();
        return lx.out;
    }

    private void run() {
        while (i < s.length()) {
            char c = s.charAt(i);
            if (c == '\n') {
                line++;
                atLineStart = true;
                i++;
            } else if (Character.isWhitespace(c)) {
                i++;
            } else if (c == '/' && peek(1) == '/') {
                skipLineComment(out);
            } else if (c == '/' && peek(1) == '*') {
                skipBlockComment(out);
            } else if (c == '#' && atLineStart && dialect == Dialect.CPP) {
                directive();
            } else {
                atLineStart = false;
                if (c == '"') {
                    if (dialect == Dialect.JAVA && peek(1) == '"' && peek(2) == '"') {
                        textBlock();
                    } else {
                        quoted('"');
                    }
                } else if (c == '\'') {
                    quoted('\'');
                } else if (Character.isDigit(c) || (c == '.' && Character.isDigit(peek(1)))) {
                    number();
                } else if (Character.isJavaIdentifierStart(c)) {
                    identifier();
                } else {
                    punct();
                }
            }
        }
    }

    private char peek(int k) {
        int j = i + k;
        return j < s.length() ? s.charAt(j) : '\0';
    }

    private void add(Token.Kind kind, String text, int startLine, int start) {
        out.add(new Token(kind, text, startLine, line, start, i));
    }

    /** Skips a line comment; when comments are kept, adds its token to the given list. */
    private void skipLineComment(List<Token> comments) {
        int start = i;

        while (i < s.length() && s.charAt(i) != '\n') {
            i++;
        }

        if (keepComments) {
            int end = i > start && s.charAt(i - 1) == '\r' ? i - 1 : i;
            comments.add(new Token(Token.Kind.COMMENT, s.substring(start, end), line, line,
                    start, end));
        }
    }

    /** Skips a block comment; when comments are kept, adds its token to the given list. */
    private void skipBlockComment(List<Token> comments) {
        int start = i;
        int startLine = line;
        i += 2;

        while (i < s.length() && !(s.charAt(i) == '*' && peek(1) == '/')) {
            if (s.charAt(i) == '\n') {
                line++;
            }
            i++;
        }

        i = Math.min(s.length(), i + 2);

        if (keepComments) {
            comments.add(new Token(Token.Kind.COMMENT, s.substring(start, i), startLine, line,
                    start, i));
        }
    }

    /** A preprocessor line; backslash-newline continues it. */
    private void directive() {
        int start = i;
        int startLine = line;
        StringBuilder b = new StringBuilder();
        List<Token> comments = new ArrayList<>();

        while (i < s.length()) {
            char c = s.charAt(i);
            if (c == '\\' && (peek(1) == '\n' || (peek(1) == '\r' && peek(2) == '\n'))) {
                i += peek(1) == '\r' ? 3 : 2;
                line++;
                continue;
            }
            if (c == '\n') {
                break;
            }
            if (c == '/' && peek(1) == '*') {
                skipBlockComment(comments);
                b.append(' ');
                continue;
            }
            if (c == '/' && peek(1) == '/') {
                skipLineComment(comments);
                break;
            }
            b.append(c);
            i++;
        }

        if (i == start) {
            i++;
        }

        add(Token.Kind.DIRECTIVE, b.toString().trim(), startLine, start);
        out.addAll(comments);
    }

    private void textBlock() {
        int start = i;
        int startLine = line;
        i += 3;

        while (i < s.length()) {
            char c = s.charAt(i);
            if (c == '\\') {
                i += 2;
                continue;
            }
            if (c == '\n') {
                line++;
            }
            if (c == '"' && peek(1) == '"' && peek(2) == '"') {
                i += 3;
                break;
            }
            i++;
        }

        i = Math.min(i, s.length());
        add(Token.Kind.STRING, "\"\"\"", startLine, start);
    }

    private void quoted(char q) {
        int start = i;
        i++;

        while (i < s.length()) {
            char c = s.charAt(i);
            if (c == '\\') {
                i += 2;
                continue;
            }
            if (c == '\n') {
                break;
            }
            i++;
            if (c == q) {
                break;
            }
        }

        i = Math.min(i, s.length());
        add(Token.Kind.STRING, s.substring(start, i), line, start);
    }

    /**
     * C++ raw string R"delim( ... )delim"; the prefix, which starts at {@code start}, has been
     * read.
     */
    private void rawString(int start) {
        int startLine = line;
        int open = s.indexOf('(', i);

        if (open < 0) {
            quoted('"');
            return;
        }

        String delim = s.substring(i + 1, open);
        String close = ")" + delim + "\"";
        int end = s.indexOf(close, open + 1);
        int stop = end < 0 ? s.length() : end + close.length();

        for (int j = i; j < stop; j++) {
            if (s.charAt(j) == '\n') {
                line++;
            }
        }

        i = stop;
        add(Token.Kind.STRING, "R\"\"", startLine, start);
    }

    private void number() {
        int start = i;

        while (i < s.length()) {
            char c = s.charAt(i);
            boolean exponentSign = (c == '+' || c == '-') && i > start
                    && "eEpP".indexOf(s.charAt(i - 1)) >= 0;
            boolean digitSeparator = c == '\'' && dialect == Dialect.CPP
                    && Character.isLetterOrDigit(peek(1));
            if (Character.isLetterOrDigit(c) || c == '_' || c == '.' || exponentSign
                    || digitSeparator) {
                i++;
            } else {
                break;
            }
        }

        add(Token.Kind.NUMBER, s.substring(start, i), line, start);
    }

    private void identifier() {
        int start = i;
        i++;

        while (i < s.length() && Character.isJavaIdentifierPart(s.charAt(i))) {
            i++;
        }

        String id = s.substring(start, i);

        if (dialect == Dialect.CPP && i < s.length() && s.charAt(i) == '"'
                && RAW_STRING_PREFIXES.contains(id)) {
            rawString(start);
            return;
        }

        add(Token.Kind.IDENT, id, line, start);
    }

    private void punct() {
        int start = i;
        char c = s.charAt(i);

        if (c == ':' && peek(1) == ':') {
            i += 2;
            add(Token.Kind.PUNCT, "::", line, start);
            return;
        }

        i++;
        add(Token.Kind.PUNCT, String.valueOf(c), line, start);
    }
}
