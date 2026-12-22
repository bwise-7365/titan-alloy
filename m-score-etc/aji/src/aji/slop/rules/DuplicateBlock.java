package aji.slop.rules;

import aji.lex.Token;
import aji.shape.Function;
import aji.shape.SourceFile;
import aji.slop.Finding;
import aji.slop.Fix;
import aji.slop.Rule;
import aji.slop.Rules;
import aji.text.Blocks;
import aji.text.Variables;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Rule 16 of PLAN-slop.md: the same block twice in one file. The lines that hold code are
 * compared with each string replaced by one placeholder, each number by another, and the
 * spacing set aside. A window of {@link #WINDOW} (10) such lines that is equal at two places
 * which do not overlap, and holds at least {@link #DISTINCT} (7) different lines, is a
 * duplicate; windows that follow one another are joined into one block.
 *
 * <p>The later copy is reported, and the lines of both count as duplicated. The fix is
 * advice with a sketch: one function, whose parameters are the literals at which the copies
 * differ. The sketch is withheld when a jump leaves the block or when the block assigns more
 * than one variable that is used after it, since then no one function can take its place.
 * These are three of the preconditions for merging two clones of Tsantalis, Mazinanian and
 * Krishnan (IEEE TSE, 2015): at most one variable returned, no return on a condition, and a
 * {@code break} or {@code continue} only with its loop. aji is stricter in refusing every
 * {@code return}. In C++ a function can give back several variables by reference, so there
 * the sketch is withheld more often than it need be. The preconditions are taken from the
 * thesis of AlWaqfi (Concordia, 2017, Section 2.8), of the same group, and the earlier work of
 * Krishnan (Concordia, 2014), and not from the paper itself.
 *
 * <p>The idea comes from aislop (duplicate block) and from the detectors of copied code that
 * compare lines, such as jscpd and PMD CPD.
 */
public final class DuplicateBlock implements Rule {

    static final int WINDOW = 10;
    static final int DISTINCT = 7;

    private static final Info INFO = Rules.info("duplicate-block");

    @Override
    public Info info() {
        return INFO;
    }

    /** One line that holds code: its number, its tokens, and its text with literals replaced. */
    private record Line(int number, int first, int last, String plain) {
    }

    @Override
    public void find(Context context, SourceFile file, Sink sink) {
        if (file.test()) {
            return;
        }

        int window = (int) Rule.option(context, INFO.id(), "window", WINDOW);
        int distinct = (int) Rule.option(context, INFO.id(), "distinct", DISTINCT);
        List<Token> code = file.code();
        List<Line> lines = lines(code);
        int n = lines.size();
        Map<String, List<Integer>> at = new HashMap<>();

        for (int i = 0; i + window <= n; i++) {
            StringBuilder b = new StringBuilder();
            Set<String> different = new HashSet<>();
            for (int k = i; k < i + window; k++) {
                b.append(lines.get(k).plain()).append('\n');
                different.add(lines.get(k).plain());
            }
            // A run of closing braces or of like assignments repeats in any file and is no
            // duplicate.
            if (different.size() >= distinct) {
                at.computeIfAbsent(b.toString(), k -> new ArrayList<>()).add(i);
            }
        }

        int[] match = Blocks.partners(code);

        // A block that stands three times is told at its second and third place, once each.
        BitSet told = new BitSet();                             // Lines of the later copies

        for (int i = 0; i + window <= n; i++) {
            StringBuilder b = new StringBuilder();
            for (int k = i; k < i + window; k++) {
                b.append(lines.get(k).plain()).append('\n');
            }
            for (int j : at.getOrDefault(b.toString(), List.of())) {
                if (j < i + window || told.get(j)) {
                    continue;                           // Overlaps, or told with a longer block
                }
                int length = window;                    // Join the windows that follow
                while (j + length < n && i + length < j
                        && lines.get(i + length).plain().equals(lines.get(j + length).plain())) {
                    length++;
                }
                told.set(j, j + length);
                Line a = lines.get(i);
                Line z = lines.get(i + length - 1);
                Line a2 = lines.get(j);
                Line z2 = lines.get(j + length - 1);
                Rule.duplicate(sink, file, a.first(), z.last());
                Rule.duplicate(sink, file, a2.first(), z2.last());
                sink.report(new Finding(INFO.id(), file.path(), a2.number(), z2.number(),
                                Rule.functionAt(file, a2.number()), 1.0, "these " + length
                                + " code lines repeat lines " + a.number() + " to " + z.number()
                                + ", literals aside"),
                        Fix.advice("put the block in one function and call it at both places",
                                sketch(file, match, a, z, a2, z2)));
                i += length - 1;                        // Go on behind the block
                break;
            }
        }
    }

    /** The lines that hold code, each with the tokens that begin on it. */
    private static List<Line> lines(List<Token> code) {
        List<Line> out = new ArrayList<>();
        int k = 0;

        while (k < code.size()) {
            int line = code.get(k).line();
            int first = k;
            StringBuilder b = new StringBuilder();
            while (k < code.size() && code.get(k).line() == line) {
                b.append(Blocks.plain(code.get(k))).append(' ');
                k++;
            }
            out.add(new Line(line, first, k - 1, b.toString()));
        }

        return out;
    }

    /** What the one function takes, or "" when no one function can take the block's place. */
    private static String sketch(SourceFile file, int[] match, Line a, Line z, Line a2,
                                 Line z2) {
        List<Token> code = file.code();

        if (Blocks.leaves(code, match, a.first(), z.last())) {
            return "";
        }

        Function fn = file.shape().functionAt(z.number());      // What follows in its function
        Set<String> after;

        if (fn == null) {
            after = Set.of();
        } else {
            after = Variables.names(code, z.last() + 1, fn.bodyClose() - 1);
        }

        long results = Variables.assigned(code, a.first(),
                z.last()).stream().filter(after::contains)
                .count();

        if (results > 1) {
            return "";
        }

        List<String> differ = new ArrayList<>();
        int length = Math.min(z.last() - a.first(), z2.last() - a2.first());

        for (int k = 0; k <= length && differ.size() < 8; k++) {
            Token x = code.get(a.first() + k);
            Token y = code.get(a2.first() + k);
            if (!x.text().equals(y.text())) {
                differ.add(x.text() + " at line " + x.line() + ", " + y.text() + " at line "
                        + y.line());
            }
        }

        StringBuilder b = new StringBuilder("one function for lines " + a.number() + " to "
                + z.number() + " and lines " + a2.number() + " to " + z2.number() + "\n");

        if (differ.isEmpty()) {
            b.append("the two copies are the same, so it takes only the variables they use\n");
        } else {
            b.append("one parameter for each place where the copies differ:\n");
            differ.forEach(d -> b.append("  ").append(d).append('\n'));
        }

        return b.toString();
    }
}
