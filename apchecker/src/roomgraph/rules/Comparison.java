package roomgraph.rules;

/**
 * The comparison operators. Infinity is an ordinary value: every finite number is
 * less than it, and it equals itself. No tolerance is applied.
 */
enum Comparison {
    LT,
    LE,
    EQ,
    NE,
    GE,
    GT;

    boolean holds(double left, double right) {
        return switch (this) {
            case LT -> left < right;
            case LE -> left <= right;
            case EQ -> left == right;
            case NE -> left != right;
            case GE -> left >= right;
            case GT -> left > right;
        };
    }
}
