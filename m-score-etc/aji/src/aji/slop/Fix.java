package aji.slop;

import aji.measure.Move;

import java.util.ArrayList;
import java.util.List;

/**
 * The change suggested for a finding. aji writes it down and never applies it.
 *
 * <p>A fix is of one of three classes. A <em>patch</em> is a list of edits to the text of the
 * finding's file; it is tried on the text before it is offered. A <em>move</em> is a change to
 * the model, tried with the other moves. <em>Advice</em> is text for a person, with a sketch
 * of the change where one can be generated; it cannot be tried.
 *
 * @param kind      the class of the fix
 * @param edits     the edits of a patch; empty otherwise
 * @param move      the move; null otherwise
 * @param advice    what to do, in words; every fix has it
 * @param sketch    code that shows the change, or ""
 * @param checked   the preconditions that the rule checked
 * @param unchecked the preconditions left to the reader
 * @param changesDependencies whether a patch is meant to change the dependencies of its file,
 *                  as the removal of an import does; the trial of a patch otherwise requires
 *                  that they stay as they are
 */
public record Fix(Kind kind, List<Edit> edits, Move move, String advice, String sketch,
                  List<String> checked, List<String> unchecked, boolean changesDependencies) {

    public enum Kind { PATCH, MOVE, ADVICE }

    /**
     * One edit: the characters from {@code start} to {@code end} (exclusive) of the file's text
     * are replaced. An edit with equal offsets inserts; one with an empty replacement deletes.
     */
    public record Edit(int start, int end, String replacement) {

        public Edit {
            if (start < 0 || end < start) {
                throw new IllegalArgumentException("edit from " + start + " to " + end);
            }
        }
    }

    public Fix {
        edits = List.copyOf(edits);
        sketch = sketch == null ? "" : sketch;
        checked = List.copyOf(checked);
        unchecked = List.copyOf(unchecked);
    }

    public static Fix patch(List<Edit> edits, String advice, List<String> checked,
                            List<String> unchecked) {
        return new Fix(Kind.PATCH, edits, null, advice, "", checked, unchecked, false);
    }

    /** A patch that is meant to change the dependencies of its file. */
    public Fix changingDependencies() {
        return new Fix(kind, edits, move, advice, sketch, checked, unchecked, true);
    }

    public static Fix move(Move move, String advice, List<String> checked,
                           List<String> unchecked) {
        return new Fix(Kind.MOVE, List.of(), move, advice, "", checked, unchecked, false);
    }

    public static Fix advice(String advice, String sketch) {
        return new Fix(Kind.ADVICE, List.of(), null, advice, sketch, List.of(), List.of(), false);
    }

    /** This patch once it has been compiled to the same machine code: nothing is left open. */
    public Fix proved() {
        List<String> all = new ArrayList<>(checked);
        all.add("the machine code is the same");
        return new Fix(kind, edits, move, advice, sketch, all, List.of(), changesDependencies);
    }

    /** This fix as advice, for a patch that failed its trial. */
    public Fix demoted(String reason) {
        return new Fix(Kind.ADVICE, List.of(), null, advice + " (no patch is offered: " + reason
                + ")", sketch, checked, unchecked, false);
    }
}
