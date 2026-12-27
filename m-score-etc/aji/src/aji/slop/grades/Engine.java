package aji.slop.grades;

import aji.lex.Lexer;
import aji.lex.Token;
import aji.shape.Provenance;
import aji.shape.SourceFile;
import aji.slop.Finding;
import aji.slop.Findings;
import aji.slop.Fix;
import aji.slop.Rule;
import aji.slop.Rules;
import aji.spec.Settings;
import aji.text.Words;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;

/**
 * Runs the rules over a project: chooses the rules that are on, collects what they report,
 * removes what a suppression comment covers, and switches off a rule that describes the
 * project's own style.
 */
public final class Engine {

    private Engine() {
    }

    /** With recorded provenance, the fewest lines by a person that a house rate is taken from. */
    static final int HOUSE_LINES = 500;

    /** Without it, the fewest files that a house share is taken from. */
    static final int HOUSE_FILES = 4;

    /**
     * The rules that run: those written for the language, on by default or switched on by the
     * project file, not switched off by it, and named in {@code only} when that is not null.
     */
    public static List<Rule> enabled(List<Rule> rules, Settings settings, Lexer.Dialect dialect,
                                     Set<String> only) {
        List<Rule> out = new ArrayList<>();

        for (Rule r : rules) {
            Rule.Info i = r.info();
            Settings.RuleSetting set = settings.rule(i.id());
            boolean on = set != null && set.enabled() != null ? set.enabled() : i.onByDefault();
            boolean language = dialect == Lexer.Dialect.JAVA ? i.java() : i.cpp();
            if (on && language && (only == null || only.contains(i.id()))) {
                out.add(r);
            }
        }

        return out;
    }

    /**
     * @param rules the rules to run, already chosen with {@link #enabled}
     */
    public static Findings run(Rule.Context context, List<Rule> rules) {
        Collector sink = new Collector(context);

        for (SourceFile f : context.corpus().inScope()) {
            for (Rule r : rules) {
                r.find(context, f, sink);
            }
        }

        for (Rule r : rules) {
            r.findAcross(context, sink);
        }

        List<Findings.Found> found = new ArrayList<>(sink.found);
        Set<String> known = new HashSet<>();
        Rules.table().forEach(i -> known.add(i.id()));
        rules.forEach(r -> known.add(r.info().id()));

        // The suppressions go first, so that a rule which gives way to the style of the house is
        // judged by what is left.
        int before = found.size();
        suppress(context, known, found);
        int suppressed = before - (int) found.stream()
                .filter(x -> !x.finding().rule().equals(Rules.SUPPRESSION.id())).count();
        List<String> off = new ArrayList<>();

        for (Rule r : rules) {
            String reason = houseStyle(context, r.info(), found);
            if (reason != null) {
                found.removeIf(x -> x.finding().rule().equals(r.info().id()));
                off.add(r.info().id() + ": " + reason);
            }
        }

        found.sort(Comparator.comparing((Findings.Found x) -> x.finding().file())
                .thenComparingInt(x -> x.finding().fromLine())
                .thenComparing(x -> x.finding().rule()));
        List<Rule.Info> ran = new ArrayList<>();
        rules.forEach(r -> ran.add(r.info()));
        return new Findings(found, sink.duplicates, ran, off, suppressed);
    }

    /** What the one-file rules report for one file, before suppression; a patch's trial uses it. */
    public static List<Findings.Found> inFile(Rule.Context context, List<Rule> rules,
                                              SourceFile file) {
        Collector sink = new Collector(context);

        for (Rule r : rules) {
            r.find(context, file, sink);
        }

        return sink.found;
    }

    private static final class Collector implements Rule.Sink {

        private final Rule.Context context;
        private final List<Findings.Found> found = new ArrayList<>();
        private final Map<String, BitSet> duplicates = new LinkedHashMap<>();

        Collector(Rule.Context context) {
            this.context = context;
        }

        @Override
        public void report(Finding finding, Fix fix) {
            SourceFile f = context.corpus().get(finding.file());
            if (f != null && f.inScope()) {
                found.add(new Findings.Found(finding, fix));
            }
        }

        @Override
        public void duplicate(String file, int fromLine, int toLine) {
            SourceFile f = context.corpus().get(file);
            if (f != null && f.inScope() && fromLine >= 1 && toLine >= fromLine) {
                duplicates.computeIfAbsent(file, k -> new BitSet()).set(fromLine, toLine + 1);
            }
        }
    }

    // ---- suppression ------------------------------------------------------------------------

    /**
     * Removes the findings that a comment {@code aji:ignore RULE reason} covers: those of that
     * rule that start on the comment's line or on the line after it. A suppression that gives
     * no reason, or names no rule that exists, removes nothing and is reported itself. A
     * comment that mentions the form in code marks or quotation marks is no suppression.
     */
    private static void suppress(Rule.Context context, Set<String> known,
                                 List<Findings.Found> found) {
        for (SourceFile file : context.corpus().inScope()) {
            for (Token t : file.tokens()) {
                if (!t.isComment()) {
                    continue;
                }
                Matcher m = Words.IGNORE.matcher(t.text());
                if (!m.find()) {
                    continue;
                }
                String before = t.text().substring(0, m.start());
                if (before.endsWith("{@code ") || before.endsWith("`") || before.endsWith("\"")) {
                    continue;                           // The comment mentions the form
                }
                String rule = m.group(1);
                String reason = m.group(2).replace("*/", "").strip();
                String fault;

                if (rule == null) {
                    fault = "it names no rule";
                } else if (!known.contains(rule)) {
                    fault = "no rule is called " + rule;
                } else if (reason.isEmpty()) {
                    fault = "it gives no reason";
                } else {
                    fault = null;
                }

                if (fault != null) {
                    found.add(new Findings.Found(new Finding(Rules.SUPPRESSION.id(), file.path(),
                            t.line(), t.endLine(), "", 1.0, "the suppression is not applied: "
                            + fault),
                            Fix.advice("write the comment as aji:ignore RULE reason", "")));
                    continue;
                }
                found.removeIf(x -> x.finding().file().equals(file.path())
                        && x.finding().rule().equals(rule)
                        && (x.finding().fromLine() == t.line()
                        || x.finding().fromLine() == t.endLine() + 1));
            }
        }
    }

    // ---- the style of the house -------------------------------------------------------------

    /**
     * The reason why a rule gives way to the project's style, or null when it stays on. With
     * recorded provenance the rule gives way when it fires often enough in the lines a person
     * wrote before the adoption date. With or without it, the rule gives way when more than a
     * stated share of the files have a finding: a convention can be put on old files late, and
     * the lines then carry no old date.
     */
    private static String houseStyle(Rule.Context context, Rule.Info info,
                                     List<Findings.Found> found) {
        if (info.house() == null) {
            return null;
        }

        Provenance provenance = context.provenance();

        if (provenance != null && provenance.recorded()) {
            long personLines = 0;
            for (SourceFile file : context.corpus().inScope()) {
                for (int line = 1; line <= file.shape().lines(); line++) {
                    if (provenance.label(file.path(), line) == Provenance.PERSON
                            && !file.line(line).isBlank()) {
                        personLines++;
                    }
                }
            }
            // A rate over fewer lines says little of anyone's habit.
            if (personLines >= HOUSE_LINES) {
                long hits = found.stream().filter(x -> x.finding().rule().equals(info.id())
                        && provenance.label(x.finding().file(), x.finding().fromLine())
                        == Provenance.PERSON).count();
                double rate = 1000.0 * hits / personLines;
                if (rate >= info.house().ratePer1000()) {
                    return String.format(Locale.ROOT, "the project's code from before the adoption"
                                    + " date does this, %.1f times in 1000 lines (the limit is %.1f)",
                            rate, info.house().ratePer1000());
                }
            }
        }

        List<SourceFile> files = context.corpus().inScope();

        if (files.size() < HOUSE_FILES) {
            return null;
        }

        Set<String> with = new HashSet<>();

        for (Findings.Found x : found) {
            if (x.finding().rule().equals(info.id())) {
                with.add(x.finding().file());
            }
        }

        double share = (double) with.size() / files.size();

        if (share > info.house().fileShare()) {
            return String.format(Locale.ROOT,
                    "%d of the %d files do this, more than the limit of %.0f %%", with.size(),
                    files.size(), 100 * info.house().fileShare());
        }

        return null;
    }
}
