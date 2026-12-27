package aji.text;

import aji.lex.Token;
import aji.shape.Function;
import aji.shape.SourceFile;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.Deque;
import java.util.List;
import java.util.Set;

/**
 * The braces, the statements and the blocks of a file, read from its code tokens, and small
 * questions about a run of tokens that several rules ask; no rule may depend on another.
 */
public final class Blocks {

    private Blocks() {
    }

    /** For each brace, parenthesis and bracket, the index of its partner; -1 otherwise. */
    public static int[] partners(List<Token> code) {
        int[] match = new int[code.size()];
        Deque<Integer> open = new ArrayDeque<>();

        for (int k = 0; k < code.size(); k++) {
            match[k] = -1;
            Token t = code.get(k);
            if (t.kind() != Token.Kind.PUNCT) {
                continue;
            }
            if (t.text().equals("(") || t.text().equals("[") || t.text().equals("{")) {
                open.push(k);
            } else if ((t.text().equals(")") || t.text().equals("]") || t.text().equals("}"))
                    && !open.isEmpty()) {
                int o = open.pop();
                match[o] = k;
                match[k] = o;
            }
        }

        return match;
    }

    /** A run of tokens that is one statement: from {@code first} to {@code last}. */
    public record Span(int first, int last) {
    }

    /**
     * The statements between two braces, split at the semicolons and at the ends of blocks
     * that stand directly between them. A block with what leads it ({@code if (...) {...}})
     * is one statement, and an {@code else}, {@code catch}, {@code finally} or
     * {@code while} of a do-loop stays with the statement before it.
     */
    public static List<Span> statements(List<Token> code, int[] match, int open, int close) {
        List<Span> out = new ArrayList<>();
        int first = open + 1;

        for (int k = open + 1; k < close; k++) {
            Token t = code.get(k);
            if ((t.isPunct("(") || t.isPunct("[") || t.isPunct("{")) && match[k] > k) {
                boolean block = t.isPunct("{");
                k = match[k];
                if (!block || k + 1 >= close) {
                    if (block) {
                        out.add(new Span(first, k));
                        first = k + 1;
                    }
                    continue;
                }
                Token next = code.get(k + 1);
                boolean goesOn = next.isIdent("else") || next.isIdent("catch")
                        || next.isIdent("finally") || next.isIdent("while") && doWhile(code, first)
                        || next.isPunct(";") || next.isPunct(",") || next.isPunct(")")
                        || next.isPunct(".");
                if (!goesOn) {
                    out.add(new Span(first, k));
                    first = k + 1;
                }
            } else if (t.isPunct(";")) {
                out.add(new Span(first, k));
                first = k + 1;
            }
        }

        if (first < close) {
            out.add(new Span(first, close - 1));
        }

        return out;
    }

    private static boolean doWhile(List<Token> code, int first) {
        return code.get(first).isIdent("do");
    }

    /** Whether a run of tokens names an identifier. */
    public static boolean names(List<Token> code, int first, int last, String name) {
        for (int k = first; k <= last; k++) {
            if (code.get(k).isIdent(name)) {
                return true;
            }
        }

        return false;
    }

    private static final Set<String> LOOPS = Set.of("for", "while", "do");

    /**
     * Whether a jump leaves a run of tokens: a {@code return} or {@code goto} anywhere in it,
     * or a {@code break} or {@code continue} that no loop (for a {@code break}, also no
     * {@code switch}) with a braced body inside the run encloses. A {@code throw} is no such
     * jump: a failure leaves a function of its own the way it left the run. The condition is
     * rule A1 of Tsantalis and Chatzigeorgiou, "Identification of Extract Method Refactoring
     * Opportunities" (CSMR 2009), which refuses {@code break}, {@code continue} and
     * {@code return} in what is extracted; a jump whose loop goes with it is let through
     * here, since a run of whole statements takes the loop along.
     */
    public static boolean leaves(List<Token> code, int[] match, int first, int last) {
        for (int k = first; k <= last; k++) {
            Token t = code.get(k);
            if (t.isIdent("return") || t.isIdent("goto") || t.isIdent("co_return")) {
                return true;
            }
            if (!t.isIdent("break") && !t.isIdent("continue")) {
                continue;
            }
            boolean held = false;
            int depth = 0;
            for (int b = k - 1; b >= first && !held; b--) {
                Token u = code.get(b);
                depth += u.isPunct("}") ? 1 : 0;
                if (!u.isPunct("{")) {
                    continue;
                }
                if (depth > 0) {
                    depth--;
                    continue;
                }
                Token head = code.get(b - 1);               // An enclosing brace: what leads it?
                if (head.isPunct(")") && match[b - 1] > first) {
                    head = code.get(match[b - 1] - 1);
                }
                held = LOOPS.contains(head.text()) && head.isIdent()
                        || t.isIdent("break") && head.isIdent("switch");
            }
            if (!held) {
                return true;
            }
        }

        return false;
    }

    /**
     * The last token of the statement that begins at k, or -1 when it cannot be found. An
     * {@code if} takes its {@code else}, a {@code do} its {@code while}, and a {@code try}
     * its clauses; any other statement runs to its semicolon.
     */
    public static int statementEnd(List<Token> code, int[] match, int k) {
        if (k < 0 || k >= code.size()) {
            return -1;
        }

        Token t = code.get(k);

        if (t.isPunct("{")) {
            return match[k];
        }

        if (t.isIdent("if") || t.isIdent("for") || t.isIdent("while") || t.isIdent("switch")) {
            return controlEnd(code, match, k);
        }

        if (t.isIdent("do")) {
            int end = statementEnd(code, match, k + 1);
            boolean loop = end >= 0 && end + 2 < code.size() && code.get(end + 1).isIdent("while")
                    && match[end + 2] > 0 && match[end + 2] + 1 < code.size();
            return loop ? match[end + 2] + 1 : -1;
        }

        if (t.isIdent("try")) {
            return tryEnd(code, match, k);
        }

        return plainEnd(code, match, k);
    }

    /** The end of an if, for, while or switch: its body's end, and an else's after it. */
    private static int controlEnd(List<Token> code, int[] match, int k) {
        int open = k + 1 < code.size() && code.get(k + 1).isIdent("constexpr") ? k + 2 : k + 1;

        if (open >= code.size() || !code.get(open).isPunct("(") || match[open] < 0) {
            return -1;
        }

        int end = statementEnd(code, match, match[open] + 1);
        boolean hasElse = code.get(k).isIdent("if") && end >= 0 && end + 1 < code.size()
                && code.get(end + 1).isIdent("else");
        return hasElse ? statementEnd(code, match, end + 2) : end;
    }

    /** The end of a try: the closing brace of its last catch or finally. */
    private static int tryEnd(List<Token> code, int[] match, int k) {
        int p = k + 1;
        int end;

        do {
            if (p < code.size() && code.get(p).isPunct("(") && match[p] > 0) {
                p = match[p] + 1;
            }
            if (p >= code.size() || !code.get(p).isPunct("{") || match[p] < 0) {
                return -1;
            }
            end = match[p];
            p = end + 2;
        } while (end + 1 < code.size() && (code.get(end + 1).isIdent("catch")
                || code.get(end + 1).isIdent("finally")));
        return end;
    }

    /** The semicolon that ends a plain statement, or -1 where what encloses it ends first. */
    private static int plainEnd(List<Token> code, int[] match, int k) {
        for (int j = k; j < code.size(); j++) {
            Token u = code.get(j);
            if ((u.isPunct("(") || u.isPunct("[") || u.isPunct("{")) && match[j] > j) {
                j = match[j];
            } else if (u.isPunct(";")) {
                return j;
            } else if (u.isPunct("}") || u.isPunct(")") || u.isPunct("]")) {
                return -1;
            }
        }

        return -1;
    }

    /**
     * The opening braces of the blocks of statements from {@code open} to {@code close}, the
     * first included. The braces of an initializer, after {@code =}, a bracket, a comma or a
     * parenthesis, open no block.
     */
    public static List<Integer> blocksIn(List<Token> code, int[] match, int open, int close) {
        List<Integer> out = new ArrayList<>();

        for (int k = open; k < close; k++) {
            if (code.get(k).isPunct("{") && match[k] > k && k > 0
                    && !code.get(k - 1).isPunct("=") && !code.get(k - 1).isPunct("]")
                    && !code.get(k - 1).isPunct(",") && !code.get(k - 1).isPunct("(")) {
                out.add(k);
            }
        }

        return out;
    }

    /** Whether a file calls a function by its name. */
    public static boolean calls(SourceFile user, String name) {
        List<Token> code = user.code();

        for (int k = 0; k + 1 < code.size(); k++) {
            if (code.get(k).isIdent(name) && code.get(k + 1).isPunct("(")) {
                return true;
            }
        }

        return false;
    }

    /** The innermost function whose body holds a token, of those inside a given function. */
    public static Function innermost(SourceFile file, Function fn, int at) {
        Function best = fn;

        for (Function g : file.shape().functions()) {
            if (g.bodyOpen() <= at && at < g.bodyClose() && g.bodyOpen() > best.bodyOpen()) {
                best = g;
            }
        }

        return best;
    }

    /** The texts of a run of tokens, joined without spaces. */
    public static String text(List<Token> code, int first, int last) {
        StringBuilder b = new StringBuilder();
        for (int k = first; k <= last; k++) {
            b.append(code.get(k).text());
        }
        return b.toString();
    }

    /** Whether a token is a literal: a string, a number, or a word that stands for a value. */
    public static boolean literal(Token t) {
        return t.kind() == Token.Kind.STRING || t.kind() == Token.Kind.NUMBER
                || t.isIdent("true") || t.isIdent("false") || t.isIdent("null")
                || t.isIdent("nullptr");
    }

    /** Whether a comment stands between two tokens, e.g. the braces of a block. */
    public static boolean commentInside(SourceFile file, Token open, Token close) {
        for (Token t : file.tokens()) {
            if (t.isComment() && t.start() > open.start() && t.end() <= close.start()) {
                return true;
            }
        }

        return false;
    }

    /** A token with its literal replaced: a string by {@code S}, a number by {@code 0}. */
    public static String plain(Token t) {
        if (t.kind() == Token.Kind.STRING) {
            return "S";
        }

        if (t.kind() == Token.Kind.NUMBER) {
            return "0";
        }

        return t.text();
    }

    /** The number of lines that hold code among those of a run of tokens. */
    public static int codeLines(List<Token> code, int first, int last) {
        BitSet lines = new BitSet();
        for (int k = first; k <= last; k++) {
            lines.set(code.get(k).line(), code.get(k).endLine() + 1);
        }
        return lines.cardinality();
    }
}
