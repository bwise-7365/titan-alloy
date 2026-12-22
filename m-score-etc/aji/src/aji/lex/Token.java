package aji.lex;

/**
 * One token of C-family source text.
 *
 * <p>{@link Lexer#tokens} drops comments; {@link Lexer#all} keeps each one as a
 * {@code COMMENT} token whose text is the comment with its markers. A string or character
 * literal becomes one {@code STRING} token. In C++, a whole preprocessor line (with its
 * continuation lines) becomes one {@code DIRECTIVE} token whose text is the line itself
 * without its comments.
 *
 * <p>{@code start} and {@code end} are offsets into the source text: the token occupies
 * {@code text.substring(start, end)}. For an identifier, a number, a punctuation mark, a
 * comment and an ordinary literal that substring is the token's text. A text block and a raw
 * string keep a short stand-in as their text, and a directive keeps its trimmed line, so for
 * those the offsets alone give the extent.
 *
 * @param line    the line of the token's first character, counted from 1
 * @param endLine the line of its last character
 * @param start   the offset of its first character
 * @param end     the offset after its last character
 */
public record Token(Kind kind, String text, int line, int endLine, int start, int end) {

    public enum Kind { IDENT, NUMBER, STRING, PUNCT, DIRECTIVE, COMMENT }

    public boolean is(Kind k, String s) {
        return kind == k && text.equals(s);
    }

    public boolean isPunct(String s) {
        return is(Kind.PUNCT, s);
    }

    public boolean isIdent() {
        return kind == Kind.IDENT;
    }

    public boolean isIdent(String s) {
        return is(Kind.IDENT, s);
    }

    public boolean isComment() {
        return kind == Kind.COMMENT;
    }

    /** A comment that runs to the end of its line. */
    public boolean isLineComment() {
        return kind == Kind.COMMENT && text.startsWith("//");
    }

    /**
     * A documentation comment: {@code /** ... *}{@code /}, or in C++ also {@code /*! ... *}{@code
     * /}, {@code ///} and {@code //!}.
     */
    public boolean isDocComment() {
        if (kind != Kind.COMMENT) {
            return false;
        }

        if (text.startsWith("/**")) {
            return text.length() > 4;   // The empty comment /**/ is not documentation
        }

        return text.startsWith("/*!") || text.startsWith("//!")
                || (text.startsWith("///") && !text.startsWith("////"));
    }
}
