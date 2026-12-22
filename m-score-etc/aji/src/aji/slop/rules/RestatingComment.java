package aji.slop.rules;

import aji.lex.Token;
import aji.shape.CommentBlock;
import aji.shape.SourceFile;
import aji.slop.Finding;
import aji.slop.Fix;
import aji.slop.Rule;
import aji.slop.Rules;
import aji.slop.edits.Comments;
import aji.slop.edits.Edits;
import aji.text.Words;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Rule 2 of PLAN-slop.md: a comment that says what the statement below it says, such as
 * "Initialize the counter" above {@code counter = 0}.
 *
 * <p>A candidate is a comment of one line inside a function body that stands directly above
 * code, is at most {@code maxLength} characters long (60), opens with a verb of
 * {@link Words#RESTATING}, and holds no code character. A comment that states a reason, cites
 * a ticket or carries a documentation tag is no candidate, and neither is a comment above a
 * declaration, which says what the declared thing is for.
 *
 * <p>A candidate is reported when the statement below it holds at least {@code overlap} (one
 * half) of its words: the verb counts when the statement holds what stands for it in code (a
 * call for "Execute", {@code new} for "Create"), and every other word counts when it is a word
 * of a name in the statement. This is the test of Louis et al. (2018), who call a comment
 * redundant when the code predicts it, in a form that needs no trained model. A comment that
 * heads a paragraph of code and names what the paragraph is for shares few words with its
 * first statement and is not reported. The share of words is the strength of the finding.
 *
 * <p>With the option {@code share} above 0, the findings of a file are reported only when
 * they number more than that share of its code lines. The fix is a patch that deletes the
 * comment. The idea of the rule comes from aislop and code-provenance; the verb list is aji's
 * own.
 */
public final class RestatingComment implements Rule {

    static final double MAX_LENGTH = 60;
    static final double OVERLAP = 0.5;
    static final double SHARE = 0;

    private static final Info INFO = Rules.info("restating-comment");
    private static final Pattern CODE_CHARACTER = Pattern.compile("[(){}\\[\\];=<>`]|->|::");
    private static final Pattern ASSIGNMENT = Pattern.compile("(?<![=!<>])=(?!=)");

    @Override
    public Info info() {
        return INFO;
    }

    /** A candidate with the words of it that the statement below holds. */
    private record Restated(CommentBlock block, Words.Verb verb, List<String> held, int words) {

        double overlap() {
            return (double) held.size() / words;
        }
    }

    @Override
    public void find(Context context, SourceFile file, Sink sink) {
        double maxLength = Rule.option(context, INFO.id(), "maxLength", MAX_LENGTH);
        double overlap = Rule.option(context, INFO.id(), "overlap", OVERLAP);
        double share = Rule.option(context, INFO.id(), "share", SHARE);
        List<Restated> found = new ArrayList<>();

        for (CommentBlock block : file.shape().comments()) {
            if (candidate(block, maxLength) && Comments.bodyAt(file, block.fromLine()) != null) {
                Restated r = restated(file, block);
                if (r.overlap() >= overlap) {
                    found.add(r);
                }
            }
        }

        int codeLines = file.shape().codeLines();

        if (found.isEmpty() || found.size() <= share * codeLines) {
            return;
        }

        for (Restated r : found) {
            String why = String.format(Locale.ROOT, "it says what the statement below it does:"
                            + " %d of its %d words are in that statement (%s)", r.held().size(),
                    r.words(), String.join(", ", r.held()));
            sink.report(new Finding(INFO.id(), file.path(), r.block().fromLine(),
                            r.block().toLine(), Rule.functionAt(file, r.block().fromLine()),
                            r.overlap(), why),
                    Fix.patch(List.of(Edits.deleteComment(file, r.block())),
                            "delete the comment; the statement below it says the same",
                            List.of("the comment is one line, holds no code and states no reason"),
                            List.of()));
        }
    }

    private static boolean candidate(CommentBlock block, double maxLength) {
        if (block.form() == CommentBlock.Form.DOC || block.fromLine() != block.toLine()
                || block.trailing() || block.header()
                || block.nextCodeLine() != block.toLine() + 1) {
            return false;
        }

        String text = words(block);
        return !text.isEmpty() && text.length() <= maxLength
                && Words.restatingVerb(text) != null && !CODE_CHARACTER.matcher(text).find()
                && !text.endsWith("?") && !Words.statesReason(block.prose())
                && !Words.IGNORE.matcher(text).find();
    }

    /** The words of a block, without the step mark that rule 3 finds ("Step 2:", "Then,"). */
    private static String words(CommentBlock block) {
        String text = block.joined();
        return text.substring(Words.stepMark(text)).strip();
    }

    /** The words of a candidate that the statement below it holds. */
    private static Restated restated(SourceFile file, CommentBlock block) {
        String text = words(block);
        Words.Verb verb = Words.restatingVerb(text);
        List<String> words = Words.words(text.substring(verb.written().length()));
        words.removeIf(Words.STOP_WORDS::contains);

        List<Token> statement = Comments.statement(file, block.nextCodeLine());
        String source;

        if (statement.isEmpty()) {
            source = "";
        } else {
            source = file.text().substring(statement.get(0).start(),
                    statement.get(statement.size() - 1).end());
        }

        List<String> names = new ArrayList<>();
        boolean call = false;
        for (int k = 0; k < statement.size(); k++) {
            Token t = statement.get(k);
            if (t.kind() == Token.Kind.IDENT) {
                names.addAll(Words.words(t.text()));
                call |= k + 1 < statement.size() && statement.get(k + 1).isPunct("(")
                        && !CONTROL.contains(t.text());
            }
        }
        List<String> held = new ArrayList<>();
        if (verbHeld(verb.base(), names, source, call)) {
            held.add("\"" + verb.written() + "\"");
        }
        for (String w : words) {
            if (names.stream().anyMatch(n -> Words.sameWord(w, n))) {
                held.add(w);
            }
        }
        return new Restated(block, verb, held, 1 + words.size());
    }

    private static final List<String> CONTROL = List.of("if", "for", "while", "switch", "catch",
            "return", "sizeof", "synchronized");

    /** Whether a statement holds the verb, or what stands for it in code. */
    private static boolean verbHeld(String base, List<String> names, String source, boolean call) {
        if (names.stream().anyMatch(n -> Words.sameWord(base, n))) {
            return true;
        }

        for (String stand : Words.RESTATING.get(base)) {
            boolean held = switch (stand) {
                case "=" -> ASSIGNMENT.matcher(source).find();
                case "(" -> call;
                default -> stands(stand, names, source);
            };
            if (held) {
                return true;
            }
        }

        return false;
    }

    /** Whether a word is one of the names or the beginning of one, or a sign is in the source. */
    private static boolean stands(String stand, List<String> names, String source) {
        if (!Character.isLetter(stand.charAt(0))) {
            return source.contains(stand);
        }

        return names.stream().anyMatch(n -> n.equals(stand)
                || (stand.length() >= 4 && n.startsWith(stand)));
    }
}
