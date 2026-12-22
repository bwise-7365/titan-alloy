package aji.slop.rules;

import aji.lex.Lexer;
import aji.lex.Token;
import aji.measure.Move;
import aji.shape.CommentBlock;
import aji.shape.Function;
import aji.shape.Shapes;
import aji.shape.SourceFile;
import aji.slop.Finding;
import aji.slop.Fix;
import aji.slop.Rule;
import aji.slop.Rules;
import aji.slop.cuts.Extract;
import aji.slop.cuts.Slice;
import aji.style.Feature;
import aji.style.Tally;
import aji.text.Blocks;
import aji.text.Variables;
import aji.text.Words;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Rule 20 of PLAN-slop.md: a function of cyclomatic complexity above {@link #COMPLEX} (10).
 * These functions make up the erosion grade of Orlanski et al. (2026, Section 2.3), who take
 * the limit of 10 from the tool Radon.
 *
 * <p>The fix is a move, Extract Method (Fowler), with the places to cut found and ranked as
 * in Silva, Terra and Valente, "Recommending Automated Extract Method Refactorings" (ICPC
 * 2014), the method of their tool JExtract:
 *
 * <ul>
 * <li>A candidate is a run of statements that follow one another in one block, at any depth
 * of the function (their Section 3.1). A statement brings the statements of its own blocks
 * with it.</li>
 * <li>The candidate has at least {@link #K} (3) statements, counted with those of its blocks,
 * and leaves the function at least as many; 3 is the value the paper found best.</li>
 * <li>It assigns at most one variable that other statements use, since a function returns
 * one value.</li>
 * <li>The candidates are ranked by how little they have to do with the rest of the function.
 * The paper compares the variables, the types and the packages that the candidate and the
 * rest depend on, by the Kulczynski distance {@code 1 - (a/(a+b) + a/(a+c)) / 2}, where a
 * dependencies are common, b are the candidate's alone and c the rest's alone; the three
 * distances have equal weight, and the largest is best. The best three are given, as the
 * tool does.</li>
 * </ul>
 *
 * <p>aji departs from the paper in these points. It reads tokens, so a variable is a name
 * that begins with a small letter and a type a name written with a capital and small
 * letters; packages are not read, and the score is the mean of the two distances that
 * remain. The paper leaves the other preconditions to Eclipse; aji asks that the candidate
 * hold no {@code return} or {@code goto}, and no {@code break} or {@code continue} that
 * leaves it, which is rule A1 of Tsantalis and Chatzigeorgiou, "Identification of Extract
 * Method Refactoring Opportunities" (CSMR 2009). Of its own, aji asks that the candidate hold a
 * decision and not be above the limit itself, puts first the candidates that bring the rest of the
 * function to the limit or under it, counts a step header of rule 3 above a candidate for
 * it, and gives no two candidates that overlap. The first is tried on the erosion grade. A
 * function with no candidate gets advice that names its heaviest statement.
 *
 * <p>A second kind of candidate is the whole computation of one variable, which need not be
 * statements in a row: the method of that CSMR paper, in {@link Slice}. The best one is named
 * after the runs, and where no run can be cut out it is the move that is tried.
 *
 * <p>The option {@code complexity} of the project file sets another limit. Where the baseline
 * shows that more than a tenth of the author's own functions are above the limit, the rule
 * gives way: such functions are that author's ordinary way of writing (PLAN-slop.md, C8).
 */
public final class ErodedFunction implements Rule {

    static final double COMPLEX = Extract.COMPLEX;

    /** The fewest statements of a candidate, and of what it leaves (the paper's K). */
    static final int K = 3;

    /** The share of the author's functions above the limit at which the rule gives way. */
    static final double ORDINARY = 0.10;

    /** A block of more statements is too long to try every run of. */
    private static final int MOST_STATEMENTS = 80;

    private static final Info INFO = Rules.info("eroded-function");

    @Override
    public Info info() {
        return INFO;
    }

    /** One place to cut: the code tokens from {@code first} to {@code last}. */
    private record Cut(int first, int last, double score, Extract extract, List<String> takes) {
    }

    @Override
    public void find(Context context, SourceFile file, Sink sink) {
        double limit = Rule.option(context, INFO.id(), "complexity", COMPLEX);
        Tally b = context.baseline();

        // An author whose own functions are often this complex gets no finding, unless the project
        // file sets a limit of its own.
        if (b != null && limit == COMPLEX) {
            double functions = b.base(Feature.COMPLEX_FUNCTIONS);
            if (functions >= 30 && b.hits(Feature.COMPLEX_FUNCTIONS) / functions > ORDINARY) {
                return;
            }
        }

        boolean java = context.corpus().dialect() == Lexer.Dialect.JAVA;
        List<Token> code = file.code();

        for (Function fn : file.shape().functions()) {
            if (fn.complexity() <= limit) {
                continue;
            }
            List<Cut> cuts = cuts(file, fn, java, limit);
            Slice slice = Slice.best(file, fn, java, limit);
            String whole;

            if (slice == null) {
                whole = "";
            } else {
                whole = String.format(Locale.ROOT, "the whole computation of %s, which is not one"
                        + " run: lines %s (complexity %d, leaving %d; %s; takes %s)",
                        slice.variable(), slice.lines(), slice.extract().complexityNew(),
                        slice.extract().complexityRest(), staying(slice), taken(slice));
            }

            List<String> sliceChecked = List.of("the computation holds no return, break or"
                    + " continue, and a statement that stays in both calls nothing but queries,"
                    + " as far as their names say");
            List<String> sliceLeft = List.of("that no call between the first of the lines and"
                    + " the last changes what the computation reads, and that the calls taken"
                    + " for queries are queries");
            Finding finding = new Finding(INFO.id(), file.path(), fn.fromLine(), fn.toLine(),
                    fn.name(), 1.0, String.format(Locale.ROOT, "its cyclomatic complexity is %d,"
                    + " above %.0f, in %d code lines", fn.complexity(), limit, fn.codeLines()));
            // A run of statements is easier to cut out than a computation spread over the function,
            // so the slice stands alone only where there is no run.
            if (cuts.isEmpty() && slice != null) {
                Move move = new Move(Move.Kind.EXTRACT, file.path(), fn.name() + ":"
                        + fn.fromLine(), INFO.id(), "complexity " + fn.complexity(),
                        new Move.Delta(List.of(), List.of(), List.of(), List.of(),
                                slice.extract().change()));
                sink.report(finding, Fix.move(move, "extract a function from " + whole
                        + "; no run of three or more statements can be cut out as it stands",
                        sliceChecked, sliceLeft));
                continue;
            }
            if (cuts.isEmpty()) {
                sink.report(finding, Fix.advice("divide the function by what it is responsible"
                        + " for; no run of three or more of its statements can be cut out as"
                        + " it stands, since each holds a return, leaves more than"
                        + " one result, or would itself be above the limit" + heaviest(file, fn,
                        java), ""));
                continue;
            }
            StringBuilder advice = new StringBuilder("extract a function from one of these runs"
                    + " of statements, the best first:");
            for (Cut c : cuts) {
                advice.append(String.format(Locale.ROOT, " lines %d to %d (complexity %d, leaving"
                                + " %d; takes %s);", code.get(c.first()).line(),
                        code.get(c.last()).endLine(), c.extract().complexityNew(),
                        c.extract().complexityRest(),
                        c.takes().isEmpty() ? "nothing" : String.join(", ", c.takes())));
            }
            advice.setLength(advice.length() - 1);
            List<String> checked = new ArrayList<>(List.of("each run holds no return, and at"
                    + " most one name it assigns is used outside it"));
            List<String> left = new ArrayList<>(List.of("that the names taken are all the run"
                    + " needs, and their types"));
            if (slice != null) {
                advice.append("; or ").append(whole);
                checked.addAll(sliceChecked);
                left.addAll(sliceLeft);
            }
            Cut best = cuts.get(0);
            Move move = new Move(Move.Kind.EXTRACT, file.path(), fn.name() + ":" + fn.fromLine(),
                    INFO.id(), "complexity " + fn.complexity(), new Move.Delta(List.of(),
                    List.of(), List.of(), List.of(), best.extract().change()));
            sink.report(finding, Fix.move(move, advice.toString(), checked, left));
        }
    }

    /** What stays in both functions when a slice is taken out. */
    private static String staying(Slice slice) {
        if (slice.stayingLines().isEmpty()) {
            return "nothing stays in both";
        }

        return "the statements at lines " + join(slice.stayingLines()) + " stay in both";
    }

    private static String taken(Slice slice) {
        return slice.takes().isEmpty() ? "nothing" : String.join(", ", slice.takes());
    }

    private static String join(List<Integer> lines) {
        StringBuilder b = new StringBuilder();

        for (int k = 0; k < lines.size(); k++) {
            if (k > 0) {
                b.append(k == lines.size() - 1 ? " and " : ", ");
            }
            b.append(lines.get(k));
        }

        return b.toString();
    }

    /** The statement that holds the most decisions, as the place to begin; "" without one. */
    private static String heaviest(SourceFile file, Function fn, boolean java) {
        Function.Statement most = null;
        int decisions = 0;

        for (Function.Statement s : fn.statements()) {
            int d = Shapes.decisions(file.code(), s.first(), s.last(), java);
            if (d > decisions) {
                most = s;
                decisions = d;
            }
        }

        if (most == null) {
            return "";
        }

        return "; its heaviest statement is at lines " + most.fromLine() + " to "
                + most.toLine() + ", with " + decisions + " of its " + (fn.complexity() - 1)
                + " decisions";
    }

    /** The best three places to cut a function, the best first. */
    private static List<Cut> cuts(SourceFile file, Function fn, boolean java, double limit) {
        List<Token> code = file.code();
        int[] match = Blocks.partners(code);
        int all = statements(code, match, fn.bodyOpen(), fn.bodyClose());
        List<Cut> out = new ArrayList<>();

        for (int open : Blocks.blocksIn(code, match, fn.bodyOpen(), fn.bodyClose())) {
            List<Blocks.Span> s = Blocks.statements(code, match, open, match[open]);
            if (s.size() > MOST_STATEMENTS || Blocks.innermost(file, fn, open) != fn) {
                continue;
            }
            boolean looped = looped(code, match, fn.bodyOpen(), open);
            // Every run of whole statements of one block is a candidate.
            for (int first = 0; first < s.size(); first++) {
                for (int last = first; last < s.size(); last++) {
                    int from = s.get(first).first();
                    int to = s.get(last).last();
                    int inside = last - first + 1 + statements(code, match, from, to);
                    if (all - inside < K || Blocks.leaves(code, match, from, to)) {
                        break;                          // A longer run does so too
                    }
                    Cut cut = inside < K ? null : cut(file, fn, from, to, looped, java, limit);
                    if (cut != null) {
                        out.add(cut);
                    }
                }
            }
        }

        // A cut that brings the rest under the limit goes before one that does not, whatever their
        // scores.
        out.sort(Comparator.comparingInt((Cut x) -> x.extract().complexityRest() <= limit ? 0 : 1)
                .thenComparingDouble(x -> -x.score())
                .thenComparingDouble(x -> x.extract().change().erodedMass())
                .thenComparingInt(Cut::first).thenComparingInt(Cut::last));
        List<Cut> best = new ArrayList<>();

        for (Cut x : out) {                             // The best three that do not overlap
            if (best.stream().noneMatch(y -> x.first() <= y.last() && y.first() <= x.last())) {
                best.add(x);
            }
            if (best.size() == 3) {
                break;
            }
        }

        return best;
    }

    /** One candidate with its score, or null when it does not meet the conditions. */
    private static Cut cut(SourceFile file, Function fn, int from, int to, boolean looped,
                           boolean java, double limit) {
        List<Token> code = file.code();
        Extract extract = Extract.ofTokens(file, fn, from, to, java);

        if (extract.complexityNew() < 2 || extract.complexityNew() > limit) {
            return null;
        }

        Set<String> inside = Variables.names(code, from, to);
        Set<String> before = Variables.names(code, fn.bodyOpen() + 1, from - 1);
        Set<String> after = Variables.names(code, to + 1, fn.bodyClose() - 1);
        Set<String> rest = new LinkedHashSet<>(before);
        rest.addAll(after);
        Set<String> readOutside = looped ? rest : after;    // A loop comes round to what is before
        long results = Variables.assigned(code, from, to).stream().filter(readOutside::contains)
                .count();

        // A function returns one value, so a run that leaves two results cannot become one.
        if (results > 1 || inside.isEmpty()) {
            return null;
        }

        Set<String> restTypes = types(code, fn.bodyOpen() + 1, from - 1);
        restTypes.addAll(types(code, to + 1, fn.bodyClose() - 1));

        // The less a run shares with the rest, in names and in types, the more it is a thing of its
        // own; a comment above it says that the author thought so too.
        double score = (distance(inside, rest) + distance(types(code, from, to), restTypes)) / 2
                + (stepHeader(file, code.get(from).line()) ? 0.25 : 0);
        List<String> takes = new ArrayList<>();

        for (String n : inside) {
            if ((before.contains(n) || fn.params().contains(n)) && takes.size() < 6) {
                takes.add(n);
            }
        }

        return new Cut(from, to, score, extract, takes);
    }

    /**
     * The Kulczynski distance of two sets: 1 less the mean of the shares of each set that the
     * other holds too. An empty set shares nothing.
     */
    public static double distance(Set<String> a, Set<String> b) {
        double common = a.stream().filter(b::contains).count();
        double ofA = a.isEmpty() ? 0 : common / a.size();
        double ofB = b.isEmpty() ? 0 : common / b.size();
        return 1 - (ofA + ofB) / 2;
    }

    /** The types that a run of tokens names: names with a capital first and a small letter. */
    private static Set<String> types(List<Token> code, int from, int to) {
        Set<String> out = new LinkedHashSet<>();

        for (int k = from; k <= to; k++) {
            String t = code.get(k).text();
            if (code.get(k).isIdent() && Character.isUpperCase(t.charAt(0))
                    && !t.equals(t.toUpperCase(Locale.ROOT))) {
                out.add(t);
            }
        }

        return out;
    }

    /** The number of statements in the blocks of a run of tokens, at every depth. */
    private static int statements(List<Token> code, int[] match, int from, int to) {
        int n = 0;
        for (int open : Blocks.blocksIn(code, match, from, to)) {
            n += Blocks.statements(code, match, open, match[open]).size();
        }
        return n;
    }

    /** Whether a block of a function lies in a loop of that function. */
    private static boolean looped(List<Token> code, int[] match, int body, int open) {
        for (int k = body + 1; k < open; k++) {
            Token t = code.get(k);
            if ((t.isIdent("for") || t.isIdent("while") || t.isIdent("do"))
                    && Blocks.statementEnd(code, match, k) >= open) {
                return true;
            }
        }

        return false;
    }

    /** Whether a comment with a step mark of rule 3 stands directly above a line. */
    private static boolean stepHeader(SourceFile file, int line) {
        for (CommentBlock b : file.shape().comments()) {
            if (!b.trailing() && b.nextCodeLine() == line && b.toLine() == line - 1
                    && Words.stepMark(b.joined()) > 0) {
                return true;
            }
        }

        return false;
    }
}
