package aji.slop.rules;

import aji.lex.Token;
import aji.shape.CommentBlock;
import aji.shape.Function;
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
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Rule 5 of PLAN-slop.md: a documentation comment that says only what the name it documents
 * says, such as "Gets the name." above {@code getName()}, or the tag {@code @param name the
 * name}.
 *
 * <p>The comment is a Javadoc or Doxygen block directly above a declaration. Its summary is
 * the text before the first tag. The summary <em>restates</em> when every word of it, apart
 * from the small words and those of {@link Words#DOC_FILLER} ("gets", "returns", "the given"),
 * is a word of the declared name, of the type that owns it, or of a parameter, and it holds
 * no number. A {@code @return} tag restates on the same test. A {@code @param} tag restates
 * when its text holds only words of the parameter's own name: "the name" for {@code name}
 * restates, and "Time" for {@code lt} does not. A tag with no text says nothing at all.
 *
 * <p>Two cases are found, each with its fix:
 * <ul>
 * <li>Nothing in the block says more than the names: the summary restates or is absent, and
 *     every tag restates. The fix is a patch that deletes the block.</li>
 * <li>The summary says something and some tags restate. The fix is a patch that deletes those
 *     tags, and the blank lines they leave at the end of the block.</li>
 * </ul>
 * A block whose summary restates beside a tag that says something keeps the tag, and gets
 * advice for the summary. With the option {@code keepDocBlocks="true"} no block is deleted:
 * the fix of the first case is advice to add what the name cannot say, such as the unit, the
 * range, who owns the object, or whether null is allowed.
 *
 * <p>The idea comes from aislop and from Louis et al. (2018).
 */
public final class DocRestatesName implements Rule {

    /** The strength of a finding in which only tags restate. */
    static final double TAGS = 0.5;

    private static final Info INFO = Rules.info("doc-restates-name");
    private static final Pattern TAG = Pattern.compile("^[@\\\\]([A-Za-z]+)\\b(?:\\[[^\\]]*\\])?\\s*");
    private static final Pattern INLINE_TAG = Pattern.compile("\\{@\\w+\\s*([^}]*)\\}");
    private static final Pattern MARKUP = Pattern.compile("</?[A-Za-z][^>]*>");
    private static final Set<String> SUMMARY_TAGS = Set.of("brief", "short", "details");
    private static final Set<String> TYPE_WORDS = Set.of("class", "interface", "enum", "record",
            "struct", "union", "namespace");

    @Override
    public Info info() {
        return INFO;
    }

    /** What a documentation block stands above. */
    private record Declared(String name, String owner, List<String> params) {

        /** The words that a restating comment may use. */
        List<String> words() {
            List<String> out = new ArrayList<>(Words.words(name));
            out.addAll(Words.words(owner));
            params.forEach(p -> out.addAll(Words.words(p)));
            return out;
        }
    }

    /** One tag of a block with the lines it fills. */
    private record Tag(String name, String text, List<Comments.Line> lines) {
    }

    @Override
    public void find(Context context, SourceFile file, Sink sink) {
        boolean keep = Rule.flag(context, INFO.id(), "keepDocBlocks");

        for (CommentBlock block : file.shape().comments()) {
            if (block.form() != CommentBlock.Form.DOC || block.trailing()
                    || block.nextCodeLine() != block.toLine() + 1
                    || Words.IGNORE.matcher(block.joined()).find()) {
                continue;
            }
            Declared declared = declared(file, block.nextCodeLine());
            if (declared == null) {
                continue;
            }
            check(file, block, declared, keep, sink);
        }
    }

    private static void check(SourceFile file, CommentBlock block, Declared declared,
                              boolean keep, Sink sink) {
        List<Comments.Line> lines = Comments.lines(file, block);
        Parts parts = parts(lines);
        List<Tag> tags = parts.tags();
        List<String> names = declared.words();
        String text = plain(parts.summary());
        boolean summaryAbsent = Words.words(text).isEmpty()
                && !text.chars().anyMatch(Character::isDigit);
        boolean summaryRestates = !summaryAbsent && onlyWordsOf(text, names);
        List<Tag> restating = new ArrayList<>();
        int saying = 0;

        for (Tag tag : tags) {
            if (restates(tag, names)) {
                restating.add(tag);
            } else {
                saying++;
            }
        }

        if (summaryAbsent && tags.isEmpty()) {
            return;                                     // An empty block is not this rule's
        }

        String function = Rule.functionAt(file, block.nextCodeLine());

        if ((summaryRestates || summaryAbsent) && saying == 0) {
            Finding finding = new Finding(INFO.id(), file.path(), block.fromLine(), block.toLine(),
                    function, 1.0, "it says only what the name " + declared.name() + " says"
                    + (restating.isEmpty() ? "" : ", its tags included"));
            sink.report(finding, wholeBlock(file, block, keep));
        } else if (summaryRestates) {
            sink.report(new Finding(INFO.id(), file.path(), block.fromLine(), block.toLine(),
                            function, TAGS, "its summary says only what the name "
                            + declared.name() + " says"),
                    Fix.advice("say in the summary what the name cannot say, such as the unit,"
                            + " the range, who owns the object or whether null is allowed", ""));
        } else if (!restating.isEmpty()) {
            Finding finding = new Finding(INFO.id(), file.path(), block.fromLine(), block.toLine(),
                    function, TAGS, Words.counted(restating.size(), "tag says", "tags say")
                    + " only what the names say (" + label(restating) + ")");
            sink.report(finding, someTags(file, lines, restating));
        }
    }

    /** The fix for a block that says only what the name says. */
    private static Fix wholeBlock(SourceFile file, CommentBlock block, boolean keep) {
        if (keep) {
            return Fix.advice("add what the name cannot say, such as the unit, the range, who"
                    + " owns the object or whether null is allowed, or delete the comment", "");
        }

        return Fix.patch(List.of(Edits.deleteComment(file, block)),
                "delete the comment; the declaration says the same",
                List.of("every word of the summary and of the tags is a word of the name, of"
                        + " its owner or of a parameter"),
                List.of("that no rule of the project asks for a documentation comment here"));
    }

    /** The fix for tags that say only what the names say. */
    private static Fix someTags(SourceFile file, List<Comments.Line> lines, List<Tag> restating) {
        List<Fix.Edit> edits = deletion(file, lines, restating);

        if (edits == null) {
            return Fix.advice("delete the tags that say only what the names say, or say more"
                    + " in them", "");
        }

        return Fix.patch(edits, "delete the tags that say only what the names say",
                List.of("the summary and the other tags are kept"),
                List.of("that the build does not ask for a tag for every parameter"));
    }

    /** The two parts of a documentation block: the summary, and the tags in their order. */
    private record Parts(String summary, List<Tag> tags) {
    }

    /** A line without a tag belongs to the tag above it, or to the summary when none is. */
    private static Parts parts(List<Comments.Line> lines) {
        StringBuilder summary = new StringBuilder();
        List<Tag> tags = new ArrayList<>();

        for (Comments.Line line : lines) {
            Matcher m = TAG.matcher(line.text());
            if (m.find() && !SUMMARY_TAGS.contains(m.group(1).toLowerCase(Locale.ROOT))) {
                List<Comments.Line> own = new ArrayList<>();
                own.add(line);
                tags.add(new Tag(m.group(1).toLowerCase(Locale.ROOT),
                        line.text().substring(m.end()), own));
            } else if (tags.isEmpty()) {
                int from = m.reset().find() ? m.end() : 0;
                summary.append(' ').append(line.text().substring(from));
            } else if (!line.text().isEmpty()) {
                Tag last = tags.remove(tags.size() - 1);
                last.lines().add(line);
                tags.add(new Tag(last.name(), last.text() + " " + line.text(), last.lines()));
            }
        }

        return new Parts(summary.toString(), tags);
    }

    private static String label(List<Tag> tags) {
        List<String> out = new ArrayList<>();

        for (Tag t : tags) {
            String first = t.text().isBlank() ? "" : " " + t.text().strip().split("\\s+")[0];
            out.add("@" + t.name() + (t.name().startsWith("param") ? first : ""));
        }

        return String.join(", ", out);
    }

    /**
     * The edits that delete the lines of some tags, with the blank comment lines that would
     * then end the block; null when a line to delete does not stand alone.
     */
    private static List<Fix.Edit> deletion(SourceFile file, List<Comments.Line> lines,
                                           List<Tag> tags) {
        boolean[] gone = new boolean[lines.size()];

        for (Tag t : tags) {
            for (Comments.Line l : t.lines()) {
                if (!l.alone()) {
                    return null;
                }
                gone[lines.indexOf(l)] = true;
            }
        }

        int last = lines.size() - 1;
        boolean blockForm = !lines.get(last).alone();           // The line of the closing mark

        for (int k = blockForm ? last - 1 : last; k >= 0; k--) {
            if (gone[k]) {
                continue;
            }
            if (!lines.get(k).text().isEmpty() || !lines.get(k).alone()) {
                break;
            }
            gone[k] = true;                                     // A blank line left at the end
        }

        List<Fix.Edit> edits = new ArrayList<>();

        for (int k = 0; k < gone.length; k++) {
            if (gone[k]) {
                int to = k;
                while (to + 1 < gone.length && gone[to + 1]) {
                    to++;
                }
                edits.add(Edits.deleteLines(file, lines.get(k).number(), lines.get(to).number()));
                k = to;
            }
        }

        return edits;
    }

    private static String plain(String text) {
        return MARKUP.matcher(INLINE_TAG.matcher(text).replaceAll("$1")).replaceAll(" ");
    }

    /**
     * Whether a text says nothing beyond the names: it holds no number, and every word of it
     * that carries content is a word of the names. A text with no word at all says nothing.
     */
    private static boolean onlyWordsOf(String text, List<String> names) {
        if (text.chars().anyMatch(Character::isDigit)) {
            return false;
        }

        for (String w : Words.words(text)) {
            if (Words.DOC_SMALL.contains(w) || Words.DOC_FILLER.contains(w)) {
                continue;
            }
            if (names.stream().noneMatch(n -> Words.sameWord(w, n))) {
                return false;
            }
        }

        return true;
    }

    private static boolean restates(Tag tag, List<String> names) {
        String text = plain(tag.text()).strip();

        switch (tag.name()) {
            case "param", "tparam" -> {
                String[] parts = text.split("\\s+", 2);
                return parts.length < 2 || onlyWordsOf(parts[1], Words.words(parts[0]));
            }
            case "return", "returns", "result" -> {
                return onlyWordsOf(text, names);
            }
            default -> {
                return false;
            }
        }
    }

    // ---- what the block documents -----------------------------------------------------------

    private static Declared declared(SourceFile file, int line) {
        for (Function f : file.shape().functions()) {
            if (f.fromLine() == line) {
                return new Declared(f.name(), f.owner(), f.params());
            }
        }

        List<Token> statement = Comments.statement(file, line);
        String lastName = null;

        for (int k = pastAnnotations(statement); k < statement.size(); k++) {
            Token t = statement.get(k);
            if (t.isIdent() && TYPE_WORDS.contains(t.text())) {
                return typeAfter(statement, k);
            }
            if (t.isPunct("(")) {
                if (lastName == null) {
                    return null;
                }

                return new Declared(lastName, "", params(statement, k));
            }
            if (t.isPunct("=") || t.isPunct(";") || t.isPunct("{") || t.isPunct(",")) {
                break;
            }
            if (t.isIdent()) {
                lastName = t.text();
            }
        }

        return lastName == null ? null : new Declared(lastName, "", List.of());
    }

    /** The position behind the annotations that a statement begins with. */
    private static int pastAnnotations(List<Token> statement) {
        int at = 0;

        while (at < statement.size() && statement.get(at).isPunct("@")) {
            at += 2;
            while (at + 1 < statement.size() && statement.get(at).isPunct(".")) {
                at += 2;
            }
            if (at < statement.size() && statement.get(at).isPunct("(")) {
                int depth = 0;
                do {
                    if (statement.get(at).isPunct("(")) {
                        depth++;
                    } else if (statement.get(at).isPunct(")")) {
                        depth--;
                    }

                    at++;
                } while (at < statement.size() && depth > 0);
            }
        }

        return at;
    }

    /** The type that is named after the type word at k, or null when no name follows. */
    private static Declared typeAfter(List<Token> statement, int k) {
        for (int n = k + 1; n < statement.size(); n++) {
            if (statement.get(n).isIdent() && !TYPE_WORDS.contains(statement.get(n).text())) {
                return new Declared(statement.get(n).text(), "", List.of());
            }
        }

        return null;
    }

    /** The parameter names of a declaration: the name before each comma and before the end. */
    private static List<String> params(List<Token> statement, int open) {
        List<String> out = new ArrayList<>();
        int depth = 0;
        String name = null;

        for (int k = open; k < statement.size(); k++) {
            Token t = statement.get(k);
            if (t.isPunct("(") || t.isPunct("<") || t.isPunct("[")) {
                depth++;
            } else if (t.isPunct(")") || t.isPunct(">") || t.isPunct("]")) {
                depth--;
                if (depth == 0) {
                    if (name != null) {
                        out.add(name);
                    }
                    break;
                }
            } else if (depth == 1 && t.isPunct(",")) {
                if (name != null) {
                    out.add(name);
                }
                name = null;
            } else if (depth == 1 && t.isIdent()) {
                name = t.text();
            }
        }

        return out;
    }
}
