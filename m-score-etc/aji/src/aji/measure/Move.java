package aji.measure;

import aji.model.Dep;
import aji.model.FileNode;

import java.util.Comparator;
import java.util.List;

/**
 * One change that a measure or a rule suggests.
 *
 * <p>A {@code CUT} drops the dependency {@code file -> target}; a {@code MOVE} gives
 * {@code file} the group {@code target}. Both can be tried on the model, so the combined list
 * of moves recomputes every measure with them. A {@code SPLIT} divides {@code file} into an
 * interface part and an internal part, and a {@code TEST} asks for a test that reaches
 * {@code file} (or every file of a folder); neither can be tried, so they are advice.
 *
 * <p>The rules for findings add four kinds. An {@code INLINE} removes a function that only
 * forwards its parameters and lets its callers call the inner function. A {@code MERGE} makes
 * {@code file} use the copy of a duplicated function kept in {@code target}. A {@code DELETE}
 * removes {@code file}. An {@code EXTRACT} moves a run of statements of a function of
 * {@code file} into a function of its own. A {@code RELOCATE} moves a function of
 * {@code file} to another file; its target is the function, a {@code >} and that file. The rule
 * that suggests one of these works out what it does to the model and to the text and states it as a
 * {@link Delta}; with a delta the move can be tried, and without one it is advice. For {@code
 * INLINE} and {@code EXTRACT} the target names the function, so that two moves in one file stay
 * apart.
 *
 * @param kind    what the change is
 * @param file    the file (or folder, for a {@code TEST}) the change acts on
 * @param target  the other end of a {@code CUT}, the destination of a {@code MOVE} or
 *                {@code MERGE}, or the function of an {@code INLINE} or {@code EXTRACT}; empty
 *                otherwise
 * @param measure the measure or rule that suggests it: "reach", "direction", "fit", "tests",
 *                or the identifier of a rule
 * @param why     the reason in the measure's own terms, for the report
 * @param delta   what the change does to the model and the text, for the four kinds that the
 *                rules add; null otherwise
 */
public record Move(Kind kind, String file, String target, String measure, String why,
                   Delta delta) {

    public enum Kind { CUT, MOVE, SPLIT, TEST, INLINE, MERGE, DELETE, EXTRACT, RELOCATE }

    /**
     * What a change does: the files and dependencies it adds and removes, and the change to
     * the counts that the text grades are made of. Removing a file removes its dependencies
     * with it, so those need not be listed.
     */
    public record Delta(List<FileNode> addFiles, List<String> removeFiles, List<Dep> addDeps,
                        List<Dep> removeDeps, TextChange text) {

        public Delta {
            addFiles = List.copyOf(addFiles);
            removeFiles = List.copyOf(removeFiles);
            addDeps = List.copyOf(addDeps);
            removeDeps = List.copyOf(removeDeps);
            text = text == null ? TextChange.NONE : text;
        }

        /** A change to the text alone. */
        public static Delta ofText(TextChange text) {
            return new Delta(List.of(), List.of(), List.of(), List.of(), text);
        }

        /** Whether the change touches the files or the dependencies of the model. */
        public boolean changesModel() {
            return !(addFiles.isEmpty() && removeFiles.isEmpty() && addDeps.isEmpty()
                    && removeDeps.isEmpty());
        }
    }

    /**
     * The change that a fix makes to the counts behind the text grades; each number is added
     * to the project's total.
     *
     * @param lines          non-blank lines
     * @param duplicateLines lines inside a duplicate
     * @param findings       weighted findings
     * @param erodedMass     complexity mass of the functions with complexity above 10
     * @param mass           complexity mass of all functions
     */
    public record TextChange(double lines, double duplicateLines, double findings,
                             double erodedMass, double mass) {

        public static final TextChange NONE = new TextChange(0, 0, 0, 0, 0);
    }

    /** Two moves are the same change when their kind, file and target agree. */
    public static final Comparator<Move> SAME =
            Comparator.comparing(Move::kind).thenComparing(Move::file).thenComparing(Move::target);

    public Move {
        target = target == null ? "" : target;
    }

    public Move(Kind kind, String file, String target, String measure, String why) {
        this(kind, file, target, measure, why, null);
    }

    /** True for a change the model, or the text counts, can be put through. */
    public boolean triable() {
        return kind == Kind.CUT || kind == Kind.MOVE || delta != null;
    }

    /** The change in a few words: "cut a -> b", "move f to g", "split f", "test f". */
    public String label() {
        return switch (kind) {
            case CUT -> "cut " + file + " -> " + target;
            case MOVE -> "move " + file + " to " + target;
            case SPLIT -> "split " + file;
            case TEST -> "test " + file;
            case INLINE -> "inline " + target + " of " + file;
            case MERGE -> "merge " + file + " into " + target;
            case DELETE -> "delete " + file;
            case EXTRACT -> "extract from " + target + " of " + file;
            case RELOCATE -> "move function " + target.replace(">", " of " + file + " to ");
        };
    }
}
