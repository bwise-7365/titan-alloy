package aji.measure;

import java.util.Comparator;

/**
 * One change that a measure suggests.
 *
 * <p>A {@code CUT} drops the dependency {@code file -> target}; a {@code MOVE} gives
 * {@code file} the group {@code target}. Both can be tried on the model, so the combined list
 * of moves recomputes every measure with them. A {@code SPLIT} divides {@code file} into an
 * interface part and an internal part, and a {@code TEST} asks for a test that reaches
 * {@code file} (or every file of a folder); neither can be tried, so they are advice.
 *
 * @param kind    what the change is
 * @param file    the file (or folder, for a {@code TEST}) the change acts on
 * @param target  the other end of a {@code CUT} or the destination of a {@code MOVE}; empty
 *                otherwise
 * @param measure the measure that suggests it: "reach", "direction", "fit" or "tests"
 * @param why     the reason in the measure's own terms, for the report
 */
public record Move(Kind kind, String file, String target, String measure, String why) {

    public enum Kind { CUT, MOVE, SPLIT, TEST }

    /** Two moves are the same change when their kind, file and target agree. */
    public static final Comparator<Move> SAME =
            Comparator.comparing(Move::kind).thenComparing(Move::file).thenComparing(Move::target);

    public Move {
        target = target == null ? "" : target;
    }

    /** True for a change the model can be put through. */
    public boolean triable() {
        return kind == Kind.CUT || kind == Kind.MOVE;
    }

    /** The change in a few words: "cut a -> b", "move f to g", "split f", "test f". */
    public String label() {
        return switch (kind) {
            case CUT -> "cut " + file + " -> " + target;
            case MOVE -> "move " + file + " to " + target;
            case SPLIT -> "split " + file;
            case TEST -> "test " + file;
        };
    }
}
