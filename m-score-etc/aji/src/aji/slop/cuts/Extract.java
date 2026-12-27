package aji.slop.cuts;

import aji.measure.Move;
import aji.shape.Function;
import aji.shape.Shapes;
import aji.shape.SourceFile;

import java.util.BitSet;

/**
 * The trial of an Extract Method on a function: what the complexity and the mass become when
 * a run of the function's top-level statements moves into a function of its own.
 *
 * <p>The decisions inside the run go with it. The new function has complexity 1 plus those
 * decisions, and the code lines of the run plus two, for its first line and its closing brace.
 * The rest keeps the other decisions, and its lines less those of the run plus one, for the
 * call.
 *
 * @param complexityNew  the complexity of the extracted function
 * @param complexityRest the complexity of what stays
 * @param linesNew       the code lines of the extracted function
 * @param linesRest      the code lines of what stays
 * @param change         the change to the counts behind the text grades
 */
public record Extract(int complexityNew, int complexityRest, int linesNew, int linesRest,
                      Move.TextChange change) {

    /** A function is eroded when its cyclomatic complexity is above this. */
    public static final int COMPLEX = 10;

    /**
     * @param first the index of the first statement of the run, in {@link Function#statements}
     * @param last  the index of the last
     */
    public static Extract of(SourceFile file, Function fn, int first, int last, boolean java) {
        return ofTokens(file, fn, fn.statements().get(first).first(),
                fn.statements().get(last).last(), java);
    }

    /**
     * @param from the first code token of the run, which may lie in a block of the function
     * @param to   its last code token
     */
    public static Extract ofTokens(SourceFile file, Function fn, int from, int to, boolean java) {
        int decisions = Shapes.decisions(file.code(), from, to, java);
        BitSet lines = new BitSet();

        for (int k = from; k <= to; k++) {
            lines.set(file.code().get(k).line(), file.code().get(k).endLine() + 1);
        }

        int complexityNew = 1 + decisions;
        int complexityRest = fn.complexity() - decisions;
        int linesNew = lines.cardinality() + 2;
        int linesRest = Math.max(1, fn.codeLines() - lines.cardinality() + 1);
        double massNew = complexityNew * Math.sqrt(linesNew);
        double massRest = complexityRest * Math.sqrt(linesRest);
        double erodedBefore = fn.complexity() > COMPLEX ? fn.mass() : 0;
        double erodedAfter = (complexityNew > COMPLEX ? massNew : 0)
                + (complexityRest > COMPLEX ? massRest : 0);
        return new Extract(complexityNew, complexityRest, linesNew, linesRest,
                new Move.TextChange(3, 0, 0, erodedAfter - erodedBefore,
                        massNew + massRest - fn.mass()));
    }
}
