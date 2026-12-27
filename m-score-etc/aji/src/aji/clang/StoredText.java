package aji.clang;

import aji.lex.Lexer;
import aji.lex.Token;

import java.util.List;

/**
 * The text of code that a macro stores in the program. {@code assert(a == b && c)} keeps its
 * argument as a string, so parentheses in the argument change the object file and not what the
 * code does. Here the strings of the preprocessed text after a patch are made equal to those
 * before it, so that the rest can be compared.
 */
final class StoredText {

    private StoredText() {
    }

    /** Whether the two texts of a file hold the same string constants, as the reader sees them. */
    static boolean sameConstants(String before, String after) {
        return texts(before).equals(texts(after));
    }

    /**
     * The preprocessed text after a patch with the strings of the text before it, or null when
     * two strings differ in more than parentheses, braces, blanks and namespaces.
     */
    static String level(String before, String after) {
        List<Token> old = strings(before);
        List<Token> now = strings(after);

        if (old.size() != now.size()) {
            return null;
        }

        StringBuilder out = new StringBuilder(after.length());
        int at = 0;

        for (int k = 0; k < now.size(); k++) {
            Token t = now.get(k);
            String was = raw(old.get(k), before);
            if (!bare(was).equals(bare(raw(t, after)))) {
                return null;
            }
            out.append(after, at, t.start()).append(was);
            at = t.end();
        }

        return out.append(after, at, after.length()).toString();
    }

    private static String bare(String constant) {
        // The namespaces go first: without its parenthesis, f(std::x) would read fstd::x.
        return constant.replaceAll("[A-Za-z_]\\w*::", "").replaceAll("\\\\n|[\\s(){}]", "");
    }

    private static List<String> texts(String text) {
        return strings(text).stream().map(t -> raw(t, text)).toList();
    }

    private static String raw(Token t, String text) {
        return text.substring(t.start(), t.end());
    }

    private static List<Token> strings(String text) {
        return Lexer.tokens(text, Lexer.Dialect.CPP).stream()
                .filter(t -> t.kind() == Token.Kind.STRING).toList();
    }
}
