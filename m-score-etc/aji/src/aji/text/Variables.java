package aji.text;

import aji.lex.Token;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * The variables that a run of code tokens names, declares and assigns, read from the form of
 * the text. The rules that propose a function of its own for a run of statements need them.
 */
public final class Variables {

    private Variables() {
    }

    private static final Set<String> NO_NAMES = Set.of("int", "long", "double", "float", "char",
            "short", "byte", "boolean", "bool", "void", "final", "const", "auto", "var", "new",
            "null", "nullptr", "true", "false", "if", "else", "for", "while", "do", "switch",
            "case", "break", "continue", "try", "catch", "finally", "throw", "static",
            "unsigned", "signed", "return", "default", "instanceof", "sizeof", "this", "super",
            "delete", "goto", "typename", "class", "struct", "enum", "public", "private",
            "protected", "volatile", "constexpr", "inline", "virtual", "using", "namespace");

    /** Words that stand before a name without being its type. */
    private static final Set<String> NO_TYPES = Set.of("return", "new", "else", "throw", "case",
            "goto", "delete");

    /**
     * Whether the token at k names a variable: an identifier that begins with a small letter,
     * is no keyword, is not called, and is not a member reached through another name.
     */
    public static boolean isName(List<Token> code, int k) {
        Token t = code.get(k);
        return t.isIdent() && Character.isLowerCase(t.text().charAt(0))
                && !NO_NAMES.contains(t.text()) && !code.get(k + 1).isPunct("(")
                && !code.get(k + 1).isPunct("::")
                && !code.get(k - 1).isPunct(".") && !code.get(k - 1).isPunct("::")
                && !(code.get(k - 1).isPunct(">") && code.get(k - 2).isPunct("-"));
    }

    /**
     * Whether the token at k is a variable where it is declared: a name with a type before it
     * and {@code =}, a semicolon, a colon, a comma or a closing parenthesis after it.
     */
    public static boolean declares(List<Token> code, int k) {
        if (k < 2 || k + 1 >= code.size() || !isName(code, k)) {
            return false;
        }

        Token before = code.get(k - 1);
        Token after = code.get(k + 1);
        boolean type = before.isIdent() && !NO_TYPES.contains(before.text())
                || before.isPunct(">") && closesArguments(code, k - 1)
                || before.isPunct("]")
                || (before.isPunct("*") || before.isPunct("&")) && code.get(k - 2).isIdent();
        return type && (after.isPunct("=") || after.isPunct(";") || after.isPunct(":")
                || after.isPunct(",") || after.isPunct(")"));
    }

    /**
     * Whether a {@code >} closes the arguments of a type, as in {@code Map<String, int[]>},
     * and is no comparison: what stands back to its {@code <} is names, commas, dots,
     * brackets and the marks of pointers and wildcards alone, and a name stands before that.
     */
    private static boolean closesArguments(List<Token> code, int close) {
        int depth = 0;

        for (int k = close; k > 0; k--) {
            Token t = code.get(k);
            if (t.isPunct(">")) {
                depth++;
            } else if (t.isPunct("<")) {
                if (--depth == 0) {
                    return code.get(k - 1).isIdent();
                }
            } else if (!(t.isIdent() || t.isPunct(",") || t.isPunct(".") || t.isPunct("::")
                    || t.isPunct("[") || t.isPunct("]") || t.isPunct("?") || t.isPunct("*")
                    || t.isPunct("&") || t.kind() == Token.Kind.NUMBER)) {
                return false;
            }
        }

        return false;
    }

    /** The variables that a run of tokens names, in the order of their first use. */
    public static Set<String> names(List<Token> code, int first, int last) {
        Set<String> out = new LinkedHashSet<>();

        for (int k = Math.max(first, 1); k <= last && k + 1 < code.size(); k++) {
            if (isName(code, k)) {
                out.add(code.get(k).text());
            }
        }

        return out;
    }

    /**
     * The variables that a run of tokens assigns: those followed by {@code =}, by a compound
     * assignment such as {@code +=}, or by {@code ++} or {@code --}.
     */
    public static Set<String> assigned(List<Token> code, int first, int last) {
        Set<String> out = new LinkedHashSet<>();

        for (int k = Math.max(first, 1); k <= last && k + 2 < code.size(); k++) {
            if (!isName(code, k)) {
                continue;
            }
            Token a = code.get(k + 1);
            Token b = code.get(k + 2);
            boolean operator = a.isPunct("+") || a.isPunct("-") || a.isPunct("*")
                    || a.isPunct("/") || a.isPunct("%") || a.isPunct("|") || a.isPunct("&")
                    || a.isPunct("^");
            if (a.isPunct("=") && !b.isPunct("=") || operator && b.isPunct("=")
                    || a.isPunct("+") && b.isPunct("+") || a.isPunct("-") && b.isPunct("-")) {
                out.add(code.get(k).text());
            }
        }

        return out;
    }
}
