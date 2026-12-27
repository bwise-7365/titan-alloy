package aji.clang;

import aji.lex.Token;
import aji.shape.Conditions.Chain;
import aji.shape.Conditions.Operand;
import aji.shape.SourceFile;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Finds the operands of {@code &&} and {@code ||} in the syntax tree of one file.
 *
 * <p>An operator counts only when it stands in the text between its two operands. One that
 * comes out of a macro is not in the text, so no patch could reach it.
 */
final class ConditionReader {

    private static final Pattern OPERATOR =
            Pattern.compile("'(&&|\\|\\||==|!=|<|>|<=|>=|<=>)'(?: adl)?$");
    private static final Pattern COMMENTS = Pattern.compile("(?s)//[^\\n]*|/\\*.*?\\*/");
    private static final Pattern FOLD =
            Pattern.compile("(&&|\\|\\|)\\s*\\.\\.\\.|\\.\\.\\.\\s*(&&|\\|\\|)");
    private static final Set<String> LOGICAL = Set.of("&&", "||");

    /** What Clang puts around an expression without a mark in the text. */
    private static final Set<String> UNSEEN = Set.of("ImplicitCast", "ExprWithCleanups",
            "MaterializeTemporary", "CXXBindTemporary", "Constant");

    private final SourceFile file;
    private final Map<Integer, Chain> chains = new TreeMap<>();
    private final Set<Integer> operators = new HashSet<>();

    private ConditionReader(SourceFile file) {
        this.file = file;
    }

    /**
     * @param chains the chains in the order of the text
     * @param unread the lines with a {@code &&} or {@code ||} that the tree does not hold
     */
    record Result(List<Chain> chains, List<Integer> unread) {
    }

    static Result of(SourceFile file, Map<String, Object> tree) {
        ConditionReader reader = new ConditionReader(file);
        reader.visit(tree);
        return new Result(new ArrayList<>(reader.chains.values()), reader.unread());
    }

    /**
     * Whether the file has {@code &&} or {@code ||} outside its preprocessor lines. Only the
     * tree can tell whether {@code &&} is a condition or a reference, so any of them counts.
     */
    static boolean hasOperator(SourceFile file) {
        List<Token> code = file.code();

        for (int k = 0; k + 1 < code.size(); k++) {
            if (operatorAt(code, k)) {
                return true;
            }
        }

        return false;
    }

    // ---- the tree ---------------------------------------------------------------------------

    private void visit(Map<String, Object> node) {
        int at = LOGICAL.contains(operator(node)) ? place(node) : -1;

        if (at >= 0 && !operators.contains(at)) {
            List<Operand> operands = new ArrayList<>();
            collect(node, operands);
            operands.sort(Comparator.comparingInt(Operand::start));
            chains.put(at, new Chain(operands));
        }

        if ("CXXFold".equals(node.get("kind"))) {
            fold(node);
        } else if ("RValueReference".equals(node.get("kind"))) {
            operators.add(end(node) - 2);               // The && of the type T&&
        }

        for (Object child : children(node)) {
            visit(Json.object(child));
        }
    }

    /** Takes note of the operator of {@code (... && x)}, whose operands need no parentheses. */
    private void fold(Map<String, Object> node) {
        int from = Math.max(0, start(node));
        Matcher m = FOLD.matcher(file.text().substring(from, Math.max(from, end(node))));

        while (m.find()) {
            operators.add(from + (m.start(1) >= 0 ? m.start(1) : m.start(2)));
        }
    }

    /** Adds the operands of an operator, and of those joined to it without parentheses. */
    private void collect(Map<String, Object> node, List<Operand> operands) {
        operators.add(place(node));

        for (Map<String, Object> side : sides(node)) {
            Map<String, Object> inner = seen(side);
            if (LOGICAL.contains(operator(inner)) && place(inner) >= 0) {
                collect(inner, operands);
            } else {
                operands.add(new Operand(start(side), end(side), comparison(inner)));
            }
        }
    }

    private boolean comparison(Map<String, Object> node) {
        if ("CXXRewrittenBinaryOperator".equals(node.get("kind"))) {
            return true;                                // a != b, made from operator==
        }

        String operator = operator(node);
        return !operator.isEmpty() && !LOGICAL.contains(operator) && place(node) >= 0;
    }

    /** The logical operator or comparison that a node is, or "". */
    private static String operator(Map<String, Object> node) {
        Object kind = node.get("kind");

        if (!"BinaryOperator".equals(kind) && !"CXXOperatorCall".equals(kind)) {
            return "";
        }

        Matcher m = OPERATOR.matcher(Json.string(node.get("arcana")));
        return m.find() && sides(node).size() == 2 ? m.group(1) : "";
    }

    /** The offset at which the operator of a node stands between its operands, or -1. */
    private int place(Map<String, Object> node) {
        List<Map<String, Object>> sides = sides(node);
        int from = end(sides.get(0));
        int to = start(sides.get(1));

        if (from < 0 || to < from) {
            return -1;
        }

        String operator = operator(node);
        Matcher m = COMMENTS.matcher(file.text().substring(from, to));
        String gap = m.replaceAll(x -> " ".repeat(x.group().length()));
        return gap.strip().equals(operator) ? from + gap.indexOf(operator) : -1;
    }

    /** The two operands: the last two children, after the called function where there is one. */
    private static List<Map<String, Object>> sides(Map<String, Object> node) {
        List<Object> children = children(node);
        int n = children.size();
        return n < 2 ? List.of()
                : List.of(Json.object(children.get(n - 2)), Json.object(children.get(n - 1)));
    }

    private static Map<String, Object> seen(Map<String, Object> node) {
        Map<String, Object> inner = node;

        while (UNSEEN.contains(Json.string(inner.get("kind"))) && children(inner).size() == 1) {
            inner = Json.object(children(inner).get(0));
        }

        return inner;
    }

    private static List<Object> children(Map<String, Object> node) {
        return Json.array(node.get("children"));
    }

    // ---- the text ---------------------------------------------------------------------------

    private int start(Map<String, Object> node) {
        return offset(node, "start");
    }

    private int end(Map<String, Object> node) {
        return offset(node, "end");
    }

    /** The offset of one end of a node, or -1 for a node with no place in the file. */
    private int offset(Map<String, Object> node, String end) {
        Map<String, Object> position = Json.object(Json.object(node.get("range")).get(end));

        if (position.isEmpty()) {
            return -1;
        }

        int line = Json.whole(position.get("line"));

        if (line >= file.lineStarts().length) {
            return file.text().length();
        }

        return Math.min(file.lineStarts()[line] + Json.whole(position.get("character")),
                file.text().length());
    }

    private List<Integer> unread() {
        List<Token> code = file.code();
        Set<Integer> lines = new TreeSet<>();

        for (int k = 0; k + 1 < code.size(); k++) {
            if (operatorAt(code, k) && !operators.contains(code.get(k).start())) {
                lines.add(code.get(k).line());
            }
        }

        return List.copyOf(lines);
    }

    /** Whether {@code &&} or {@code ||} stands at k. */
    private static boolean operatorAt(List<Token> code, int k) {
        Token a = code.get(k);
        Token b = code.get(k + 1);

        return (a.end() == b.start())
                && ((a.isPunct("|") && b.isPunct("|")) || (a.isPunct("&") && b.isPunct("&")));
    }
}
