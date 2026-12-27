package aji.text;

import aji.lex.Token;
import aji.shape.SourceFile;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * The catch clauses of a file, each with the try it belongs to, and how the statements of a
 * handler report a failure. The rules on failures share them.
 */
public final class Catches {

    private Catches() {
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
    public static List<Clause> of(SourceFile file) {
        List<Token> code = file.code();
        int[] match = Blocks.partners(code);
        List<Clause> out = new ArrayList<>();

        for (int k = 0; k + 1 < code.size(); k++) {
            if (!code.get(k).isIdent("catch") || !code.get(k + 1).isPunct("(")
                    || match[k + 1] < 0) {
                continue;
            }
            int paramsClose = match[k + 1];
            int bodyOpen = paramsClose + 1;
            if (bodyOpen >= code.size() || !code.get(bodyOpen).isPunct("{")
                    || match[bodyOpen] < 0) {
                continue;
            }
            Caught caught = caught(code, k + 2, paramsClose);
            Tried tried = tryBefore(code, match, k);
            Clauses clauses = clausesFrom(code, match, tried.close() >= 0 ? tried.close() + 1 : k,
                    match[bodyOpen]);
            out.add(new Clause(k, k + 1, bodyOpen, match[bodyOpen], caught.variable(),
                    caught.types(), tried.token(), tried.open(), tried.close(), tried.resources(),
                    Math.max(clauses.count(), 1), clauses.hasFinally(), clauses.lastClose()));
        }

        return out;
    }

    /** What a catch clause catches: the types by their last name, and the variable or "". */
    private record Caught(List<String> types, String variable) {
    }

    private static Caught caught(List<Token> code, int from, int paramsClose) {
        List<String> types = new ArrayList<>();
        String variable = "";
        boolean all = false;

        for (int p = from; p < paramsClose; p++) {
            Token t = code.get(p);
            all |= t.isPunct(".");
            if (!t.isIdent() || NOT_TYPES.contains(t.text())) {
                continue;
            }
            boolean last = p == paramsClose - 1;
            boolean afterType = p > from && (code.get(p - 1).isIdent()
                    || code.get(p - 1).isPunct("&")
                    || code.get(p - 1).isPunct("*") || code.get(p - 1).isPunct(">"));
            if (last && afterType) {
                variable = t.text();
            } else if (p + 1 >= paramsClose || !(code.get(p + 1).isPunct("::")
                    || code.get(p + 1).isPunct("."))) {
                types.add(t.text());
            }
        }

        if (all && types.isEmpty()) {
            types.add("...");
        }

        return new Caught(types, variable);
    }

    /**
     * The try of a catch clause: its word, its braces, and whether it has resources; -1 for none.
     */
    private record Tried(int token, int open, int close, boolean resources) {
    }

    /** Walks back from a catch to its try, over the clauses before it. */
    private static Tried tryBefore(List<Token> code, int[] match, int k) {
        int at = k;

        while (at > 0 && code.get(at - 1).isPunct("}") && match[at - 1] >= 0) {
            int open = match[at - 1];
            if (open > 0 && code.get(open - 1).isIdent("try")) {
                return new Tried(open - 1, open, at - 1, false);
            }
            if (open > 0 && code.get(open - 1).isPunct(")") && match[open - 1] > 0) {
                int before = match[open - 1] - 1;
                if (code.get(before).isIdent("try")) {
                    return new Tried(before, open, at - 1, true);
                }
                if (code.get(before).isIdent("catch")) {
                    at = before;
                    continue;
                }
            }
            break;
        }

        return new Tried(-1, -1, -1, false);
    }

    /** The clauses of a try from a position on: how many, a finally, and the last closing brace. */
    private record Clauses(int count, boolean hasFinally, int lastClose) {
    }

    private static Clauses clausesFrom(List<Token> code, int[] match, int next, int lastClose) {
        int clauses = 0;

        while (next + 1 < code.size() && code.get(next).isIdent("catch")
                && code.get(next + 1).isPunct("(") && match[next + 1] > 0
                && match[next + 1] + 1 < code.size() && match[match[next + 1] + 1] > 0) {
            clauses++;
            lastClose = match[match[next + 1] + 1];
            next = lastClose + 1;
        }

        boolean hasFinally = next + 1 < code.size() && code.get(next).isIdent("finally")
                && code.get(next + 1).isPunct("{") && match[next + 1] > 0;
        return new Clauses(clauses, hasFinally, hasFinally ? match[next + 1] : lastClose);
    }

    private static final Set<String> CONSOLE = Set.of("printStackTrace", "printf", "fprintf",
            "puts", "println", "cout", "cerr", "clog", "qDebug", "qWarning", "qCritical");
    private static final Set<String> LEVELS = Set.of("trace", "debug", "info", "warn", "warning",
            "error", "severe", "fatal", "fine", "finer", "finest", "config", "log");

    /** A statement that begins with one of these is no report by itself. */
    private static final Set<String> NO_REPORT = Set.of("return", "throw", "if", "for", "while");

    /** How a statement reports: on the console, through a logger, or not at all. */
    public enum Report { NONE, CONSOLE, LOGGER }

    /**
     * What kind of report a statement is. A statement that begins with {@code System.out} or
     * {@code System.err}, or names {@code printStackTrace}, {@code printf}, {@code cout} and
     * the like, writes to the console. One of the form {@code log.warn(...)}, where the
     * receiver's name holds "log", goes through a logger.
     */
    public static Report report(List<Token> code, Blocks.Span s) {
        Token first = code.get(s.first());

        if (first.isIdent() && NO_REPORT.contains(first.text())) {
            return Report.NONE;
        }

        if (console(code, s)) {
            return Report.CONSOLE;
        }

        return logger(code, s) ? Report.LOGGER : Report.NONE;
    }

    /** Whether a statement writes to the console before any assignment or block in it. */
    private static boolean console(List<Token> code, Blocks.Span s) {
        int first = s.first();

        if (code.get(first).isIdent("System") && first + 2 <= s.last()
                && (code.get(first + 2).isIdent("out") || code.get(first + 2).isIdent("err"))) {
            return true;
        }

        for (int k = first; k <= s.last(); k++) {
            Token t = code.get(k);
            if (t.isIdent() && CONSOLE.contains(t.text())) {
                return true;
            }
            if (t.isPunct("=") || t.isPunct("{")) {
                return false;
            }
        }

        return false;
    }

    /** Whether a statement has the form {@code log.warn(...)}. */
    private static boolean logger(List<Token> code, Blocks.Span s) {
        int first = s.first();
        return first + 3 <= s.last() && code.get(first).isIdent()
                && code.get(first).text().toLowerCase(Locale.ROOT).contains("log")
                && code.get(first + 1).isPunct(".") && code.get(first + 2).isIdent()
                && LEVELS.contains(code.get(first + 2).text()) && code.get(first + 3).isPunct("(");
    }
}
