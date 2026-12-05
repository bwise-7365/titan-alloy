package aji.slop;

import aji.lex.Token;
import aji.shape.Function;
import aji.shape.SourceFile;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.Deque;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * The braces, the statements and the catch clauses of a file, read from its code tokens, and
 * the edits that take a block out of what encloses it; and what a run of tokens names,
 * assigns and leaves by a jump, for the rules that propose a function of its own for it.
 * Several rules need them, and no rule may depend on another.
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

    /**
     * One catch clause with the try it belongs to.
     *
     * @param catchToken  the word {@code catch}
     * @param paramsOpen  the parenthesis that opens what is caught
     * @param bodyOpen    the brace that opens the handler
     * @param bodyClose   its closing brace
     * @param variable    the name of what is caught, or "" when it has none
     * @param types       the types caught, by their last name; "..." for the C++ catch-all
     * @param tryToken    the word {@code try}, or -1 when it could not be found
     * @param tryOpen     the brace that opens the tried block
     * @param tryClose    its closing brace
     * @param resources   whether the try has a list of resources
     * @param clauses     the number of catch clauses of the try
     * @param hasFinally  whether a {@code finally} follows the clauses
     * @param lastClose   the closing brace of the last clause or of the finally
     */
    public record Clause(int catchToken, int paramsOpen, int bodyOpen, int bodyClose,
                         String variable, List<String> types, int tryToken, int tryOpen,
                         int tryClose, boolean resources, int clauses, boolean hasFinally,
                         int lastClose) {
    }

    private static final Set<String> NOT_TYPES = Set.of("const", "final", "volatile", "struct",
            "class", "typename");

    /** The catch clauses of a file, in the order of the text. */
    public static List<Clause> catches(SourceFile f) {
        List<Token> c = f.code();
        int[] match = partners(c);
        List<Clause> out = new ArrayList<>();
        for (int k = 0; k + 1 < c.size(); k++) {
            if (!c.get(k).isIdent("catch") || !c.get(k + 1).isPunct("(") || match[k + 1] < 0) {
                continue;
            }
            int paramsClose = match[k + 1];
            int bodyOpen = paramsClose + 1;
            if (bodyOpen >= c.size() || !c.get(bodyOpen).isPunct("{") || match[bodyOpen] < 0) {
                continue;
            }
            List<String> types = new ArrayList<>();
            String variable = "";
            boolean all = false;
            for (int p = k + 2; p < paramsClose; p++) {
                Token t = c.get(p);
                all |= t.isPunct(".");
                if (!t.isIdent() || NOT_TYPES.contains(t.text())) {
                    continue;
                }
                boolean last = p == paramsClose - 1;
                boolean afterType = p > k + 2 && (c.get(p - 1).isIdent() || c.get(p - 1).isPunct("&")
                        || c.get(p - 1).isPunct("*") || c.get(p - 1).isPunct(">"));
                if (last && afterType) {
                    variable = t.text();
                } else if (p + 1 >= paramsClose || !(c.get(p + 1).isPunct("::")
                        || c.get(p + 1).isPunct("."))) {
                    types.add(t.text());
                }
            }
            if (all && types.isEmpty()) {
                types.add("...");
            }
            // back to the try, over the clauses before this one
            int tryToken = -1;
            int tryOpen = -1;
            int tryClose = -1;
            boolean resources = false;
            int at = k;
            while (at > 0 && c.get(at - 1).isPunct("}") && match[at - 1] >= 0) {
                int open = match[at - 1];
                if (open > 0 && c.get(open - 1).isIdent("try")) {
                    tryToken = open - 1;
                    tryOpen = open;
                    tryClose = at - 1;
                    break;
                }
                if (open > 0 && c.get(open - 1).isPunct(")") && match[open - 1] > 0) {
                    int before = match[open - 1] - 1;
                    if (c.get(before).isIdent("try")) {
                        tryToken = before;
                        tryOpen = open;
                        tryClose = at - 1;
                        resources = true;
                        break;
                    }
                    if (c.get(before).isIdent("catch")) {
                        at = before;
                        continue;
                    }
                }
                break;
            }
            int clauses = 0;
            boolean hasFinally = false;
            int lastClose = match[bodyOpen];
            int next = tryClose >= 0 ? tryClose + 1 : k;
            while (next + 1 < c.size() && c.get(next).isIdent("catch")
                    && c.get(next + 1).isPunct("(") && match[next + 1] > 0
                    && match[next + 1] + 1 < c.size() && match[match[next + 1] + 1] > 0) {
                clauses++;
                lastClose = match[match[next + 1] + 1];
                next = lastClose + 1;
            }
            if (next + 1 < c.size() && c.get(next).isIdent("finally")
                    && c.get(next + 1).isPunct("{") && match[next + 1] > 0) {
                hasFinally = true;
                lastClose = match[next + 1];
            }
            out.add(new Clause(k, k + 1, bodyOpen, match[bodyOpen], variable, types, tryToken,
                    tryOpen, tryClose, resources, Math.max(clauses, 1), hasFinally, lastClose));
        }
        return out;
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

    private static final Set<String> NO_NAMES = Set.of("int", "long", "double", "float", "char",
            "short", "byte", "boolean", "bool", "void", "final", "const", "auto", "var", "new",
            "null", "nullptr", "true", "false", "if", "else", "for", "while", "do", "switch",
            "case", "break", "continue", "try", "catch", "finally", "throw", "static",
            "unsigned", "signed", "return", "default", "instanceof", "sizeof", "this", "super",
            "delete", "goto", "typename", "class", "struct", "enum", "public", "private",
            "protected", "volatile", "constexpr", "inline", "virtual", "using", "namespace");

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
    public static boolean declares(List<Token> c, int k) {
        if (k < 2 || k + 1 >= c.size() || !isName(c, k)) {
            return false;
        }
        Token before = c.get(k - 1);
        Token after = c.get(k + 1);
        boolean type = before.isIdent() && !before.isIdent("return") && !before.isIdent("new")
                && !before.isIdent("else") && !before.isIdent("throw")
                && !before.isIdent("case") && !before.isIdent("goto")
                && !before.isIdent("delete") || before.isPunct(">") && closesArguments(c, k - 1)
                || before.isPunct("]")
                || before.isPunct("*") && c.get(k - 2).isIdent()
                || before.isPunct("&") && c.get(k - 2).isIdent();
        return type && (after.isPunct("=") || after.isPunct(";") || after.isPunct(":")
                || after.isPunct(",") || after.isPunct(")"));
    }

    /**
     * Whether a {@code >} closes the arguments of a type, as in {@code Map<String, int[]>},
     * and is no comparison: what stands back to its {@code <} is names, commas, dots,
     * brackets and the marks of pointers and wildcards alone, and a name stands before that.
     */
    private static boolean closesArguments(List<Token> c, int close) {
        int depth = 0;
        for (int k = close; k > 0; k--) {
            Token t = c.get(k);
            if (t.isPunct(">")) {
                depth++;
            } else if (t.isPunct("<")) {
                if (--depth == 0) {
                    return c.get(k - 1).isIdent();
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
                Token head = code.get(b - 1);               // an enclosing brace: what leads it?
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
            int open = k + 1 < code.size() && code.get(k + 1).isIdent("constexpr") ? k + 2 : k + 1;
            if (open >= code.size() || !code.get(open).isPunct("(") || match[open] < 0) {
                return -1;
            }
            int end = statementEnd(code, match, match[open] + 1);
            boolean hasElse = t.isIdent("if") && end >= 0 && end + 1 < code.size()
                    && code.get(end + 1).isIdent("else");
            return hasElse ? statementEnd(code, match, end + 2) : end;
        }
        if (t.isIdent("do")) {
            int end = statementEnd(code, match, k + 1);
            boolean loop = end >= 0 && end + 2 < code.size() && code.get(end + 1).isIdent("while")
                    && match[end + 2] > 0 && match[end + 2] + 1 < code.size();
            return loop ? match[end + 2] + 1 : -1;
        }
        if (t.isIdent("try")) {
            int p = k + 1;
            int end = -1;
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
        for (int j = k; j < code.size(); j++) {
            Token u = code.get(j);
            if ((u.isPunct("(") || u.isPunct("[") || u.isPunct("{")) && match[j] > j) {
                j = match[j];
            } else if (u.isPunct(";")) {
                return j;
            } else if (u.isPunct("}") || u.isPunct(")") || u.isPunct("]")) {
                return -1;                              // ran out of what encloses it
            }
        }
        return -1;
    }

    /**
     * The opening braces of the blocks of statements from {@code open} to {@code close}, the
     * first included. The braces of an initialiser, after {@code =}, a bracket, a comma or a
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
        List<Token> c = user.code();
        for (int k = 0; k + 1 < c.size(); k++) {
            if (c.get(k).isIdent(name) && c.get(k + 1).isPunct("(")) {
                return true;
            }
        }
        return false;
    }

    /** The innermost function whose body holds a token, of those inside a given function. */
    public static Function innermost(SourceFile f, Function fn, int at) {
        Function best = fn;
        for (Function g : f.shape().functions()) {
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
    public static boolean commentInside(SourceFile f, Token open, Token close) {
        for (Token t : f.tokens()) {
            if (t.isComment() && t.start() > open.start() && t.end() <= close.start()) {
                return true;
            }
        }
        return false;
    }

    /** A token with its literal replaced: a string by {@code S}, a number by {@code 0}. */
    public static String plain(Token t) {
        return t.kind() == Token.Kind.STRING ? "S" : t.kind() == Token.Kind.NUMBER ? "0"
                : t.text();
    }

    /** Marks the lines that hold code among those of a run of tokens as duplicated. */
    public static void duplicate(Rule.Sink sink, SourceFile f, int first, int last) {
        int from = -1;
        int to = -1;
        for (int k = first; k <= last; k++) {
            Token t = f.code().get(k);
            if (from >= 0 && t.line() > to + 1) {
                sink.duplicate(f.path(), from, to);
                from = -1;
            }
            from = from < 0 ? t.line() : from;
            to = Math.max(to, t.endLine());
        }
        if (from >= 0) {
            sink.duplicate(f.path(), from, to);
        }
    }

    /** The number of lines that hold code among those of a run of tokens. */
    public static int codeLines(List<Token> code, int first, int last) {
        BitSet lines = new BitSet();
        for (int k = first; k <= last; k++) {
            lines.set(code.get(k).line(), code.get(k).endLine() + 1);
        }
        return lines.cardinality();
    }

    private static final Set<String> CONSOLE = Set.of("printStackTrace", "printf", "fprintf",
            "puts", "println", "cout", "cerr", "clog", "qDebug", "qWarning", "qCritical");
    private static final Set<String> LEVELS = Set.of("trace", "debug", "info", "warn", "warning",
            "error", "severe", "fatal", "fine", "finer", "finest", "config", "log");

    /** How a statement reports: on the console, through a logger, or not at all. */
    public enum Report { NONE, CONSOLE, LOGGER }

    /**
     * What kind of report a statement is. A statement that begins with {@code System.out} or
     * {@code System.err}, or names {@code printStackTrace}, {@code printf}, {@code cout} and
     * the like, writes to the console. One of the form {@code log.warn(...)}, where the
     * receiver's name holds "log", goes through a logger.
     */
    public static Report report(List<Token> code, Span s) {
        Token first = code.get(s.first());
        if (first.isIdent("return") || first.isIdent("throw") || first.isIdent("if")
                || first.isIdent("for") || first.isIdent("while")) {
            return Report.NONE;
        }
        boolean system = first.isIdent("System") && s.first() + 2 <= s.last()
                && (code.get(s.first() + 2).isIdent("out") || code.get(s.first() + 2).isIdent("err"));
        for (int k = s.first(); k <= s.last() && !system; k++) {
            Token t = code.get(k);
            if (t.isIdent() && CONSOLE.contains(t.text())) {
                system = true;
            }
            if (t.isPunct("=") || t.isPunct("{")) {
                break;                                  // an assignment or a block: no report
            }
        }
        if (system) {
            return Report.CONSOLE;
        }
        boolean logger = first.isIdent() && first.text().toLowerCase(Locale.ROOT).contains("log")
                && s.first() + 3 <= s.last() && code.get(s.first() + 1).isPunct(".")
                && code.get(s.first() + 2).isIdent() && LEVELS.contains(code.get(s.first() + 2).text())
                && code.get(s.first() + 3).isPunct("(");
        return logger ? Report.LOGGER : Report.NONE;
    }

    /**
     * The edits that take the lines of a block out of what encloses it: the lines from
     * {@code headLine} to the line of the opening brace go, the lines after the closing brace
     * through {@code tailLine} go with the brace's own line, and the lines between lose the
     * indentation that the block gave them. Null when the block is not laid out so that whole
     * lines can go: the head must start its line, the opening brace must end its line, and
     * the closing brace must start its line with the tail ending its own.
     */
    public static List<Fix.Edit> unwrap(SourceFile f, int head, int open, int close, int tail) {
        List<Token> c = f.code();
        int headLine = c.get(head).line();
        int openLine = c.get(open).line();
        int closeLine = c.get(close).line();
        int tailLine = c.get(tail).endLine();
        boolean headStarts = head == 0 || c.get(head - 1).endLine() < headLine;
        boolean openEnds = open + 1 >= c.size() || c.get(open + 1).line() > openLine;
        boolean closeStarts = c.get(close - 1).endLine() < closeLine;
        boolean tailEnds = tail + 1 >= c.size() || c.get(tail + 1).line() > tailLine;
        if (!headStarts || !openEnds || !closeStarts || !tailEnds || closeLine <= openLine) {
            return null;
        }
        if (comment(f, headLine, openLine) || comment(f, closeLine, tailLine)) {
            return null;                                // a comment would go with the lines
        }
        List<Fix.Edit> edits = new ArrayList<>();
        edits.add(Edits.deleteLines(f, headLine, openLine));
        String outer = indentation(f.line(headLine));
        String inner = null;
        for (int n = openLine + 1; n < closeLine; n++) {
            if (!f.line(n).isBlank()) {
                inner = inner == null ? indentation(f.line(n)) : inner;
            }
        }
        int cut = inner != null && inner.startsWith(outer) ? inner.length() - outer.length() : 0;
        for (int n = openLine + 1; n < closeLine && cut > 0; n++) {
            String text = f.line(n);
            if (!text.isBlank() && indentation(text).length() >= outer.length() + cut) {
                int start = f.lineStarts()[n - 1] + outer.length();
                edits.add(new Fix.Edit(start, start + cut, ""));
            }
        }
        edits.add(Edits.deleteLines(f, closeLine, tailLine));
        return edits;
    }

    private static boolean comment(SourceFile f, int fromLine, int toLine) {
        for (Token t : f.tokens()) {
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
