package aji.text;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The word lists that the rules and the provenance reader share. They are constants because
 * the build compiles Java files and copies no resources.
 */
public final class Words {

    private Words() {
    }

    /**
     * Words that make a comment state a reason. A comment block that holds one, or a ticket
     * reference, or a documentation tag, passes the reason test and is exempt from the comment
     * rules 1 to 4 of PLAN-slop.md.
     */
    public static final Pattern REASON = Pattern.compile("\\b(?:because|since|otherwise|unless"
            + "|however|although|despite|whereas|must|workaround|caveat|warning|assumes?"
            + "|to\\s+avoid|to\\s+prevent|to\\s+ensure|in\\s+order\\s+to|so\\s+that|by\\s+design"
            + "|on\\s+purpose|trade-?off|e\\.g\\.|i\\.e\\.|note:|reason:)",
            Pattern.CASE_INSENSITIVE);

    /** A reference to a ticket or an issue: a URL, {@code #123}, or a key such as ABC-123. */
    public static final Pattern TICKET = Pattern.compile(
            "https?://|#\\d+|\\b[A-Z][A-Z0-9]+-\\d+\\b|\\b(?:issue|ticket|bug)\\s+\\d+",
            Pattern.CASE_INSENSITIVE);

    /** A documentation tag at the start of a line of prose: {@code @param}, {@code \return}. */
    public static final Pattern DOC_TAG = Pattern.compile("^\\s*[@\\\\][A-Za-z]+\\b");

    /** The marks of a license header. */
    public static final Pattern LICENSE = Pattern.compile(
            "copyright|licen[cs]e|spdx-license-identifier|all rights reserved",
            Pattern.CASE_INSENSITIVE);

    /** A suppression: {@code aji:ignore RULE reason}. Group 1 is the rule, group 2 the reason. */
    public static final Pattern IGNORE = Pattern.compile("aji:ignore(?:\\s+([A-Za-z0-9-]+))?(.*)");

    /**
     * The built-in marks of a commit written with an AI tool, matched without regard to case
     * against the author's name and address and against each line of the message. A project
     * file adds its own with {@code <provenance ai="..."/>}.
     */
    public static final List<String> AI_COMMIT_MARKS = List.of(
            "^co-authored-by:.*\\b(?:claude|copilot|cursor|codex|chatgpt|openai|gemini|aider"
                    + "|devin|windsurf|codewhisperer|amazon q|jules)\\b",
            "generated with \\[?claude code",
            "\\(aider\\)",
            "copilot-swe-agent|\\bcursoragent\\b|noreply@anthropic\\.com|devin-ai-integration");

    // ---- rule 1: comments about the process ----------------------------------------------------

    private static Pattern phrases(String... alternatives) {
        return Pattern.compile(String.join("|", alternatives), Pattern.CASE_INSENSITIVE);
    }

    /**
     * Phrases that refer to a prompt, a plan of work or a review. The four lists of rule 1 are
     * aji's own. A sentence is matched alone, so {@code ^} is the start of a sentence.
     */
    public static final Pattern PROMPT = phrases(
            "\\bas\\s+per\\s+(?:the\\s+|your\\s+|our\\s+)?(?:requirements?|instructions?|request"
                    + "|prompt|discussion|feedback|review)\\b",
            "\\bper\\s+(?:the\\s+|your\\s+)(?:requirements?|instructions?|request|prompt|feedback"
                    + "|review)\\b",
            "\\bas\\s+(?:you\\s+(?:asked|requested)|the\\s+user\\s+(?:asked|requested)"
                    + "|discussed|agreed)\\b",
            "\\b(?:in|from)\\s+the\\s+(?:prompt|task\\s+description|problem\\s+statement)\\b",
            "\\bthe\\s+(?:requirements?|instructions?|prompt)\\s+(?:says?|states?|asks?"
                    + "|calls?\\s+for|requires?|specif(?:y|ies))\\b",
            "\\b(?:step|phase|stage|item)\\s+\\d+(?:\\.\\d+)*\\s+of\\s+the\\s+(?:plan|task"
                    + "|implementation|migration|refactor(?:ing)?)\\b",
            "\\b(?:per|following|address(?:es|ed|ing)?)\\s+(?:the\\s+)?(?:code\\s+)?review\\b",
            "\\breview(?:er(?:'s)?)?\\s+(?:feedback|comments?|suggestions?)\\b");

    /** Phrases that refer to a prompt or a plan less surely: each has an innocent reading. */
    public static final Pattern PROMPT_WEAK = phrases(
            "\\b(?:as\\s+)?per\\s+(?:the\\s+)?spec(?:ification)?s?\\b",
            "\\bthe\\s+spec(?:ification)?\\s+(?:says?|states?|requires?|calls?\\s+for)\\b",
            "\\bas\\s+(?:requested|instructed)\\b(?!\\s+by\\b)");

    /** Phrases that tell the history of a change. */
    public static final Pattern HISTORY = phrases(
            "\\b(?:is|are|was|were)\\s+no\\s+longer\\s+(?:needed|necessary|required|used)\\b",
            "^no\\s+longer\\s+(?:needed|necessary|required|used)\\b",
            "\\breplace[ds]\\s+the\\s+(?:old|previous|former|original|legacy)\\s+(?:implementation"
                    + "|code|approach|logic|class|method|function|loop|helper)\\b",
            "\\b(?:was|were|been|got)\\s+(?:renamed|rewritten)\\b",
            "\\b(?:renamed|rewritten)\\s+(?:from|to|into|as|for)\\b",
            "\\brefactored\\s+(?:from|out\\s+of)\\b",
            "\\bused\\s+to\\s+(?:be|live|return|call|use|have|take|throw)\\b",
            "\\bformerly\\b",
            "^originally\\b",
            "\\boriginally\\s+(?:called|named|was|in)\\b",
            "^previously\\b",
            "(?<!\\b(?:was|were|been|be|is|are|the|a|an|any|each|every|all)\\s)"
                    + "\\bpreviously\\s+(?:had|was|were|did|threw|would|could|\\w+'d)\\b",
            "\\b(?:old|previous|original|earlier|prior)\\s+(?:implementation|approach|logic)\\b",
            // "the old code for Germany" names a number, not source text
            "\\b(?:old|previous|original|earlier|prior)\\s+code\\b(?!\\s+(?:for|of)\\b)",
            "\\bthis\\s+(?:change|commit|patch|pr|pull\\s+request|diff|refactor(?:ing)?)\\s+"
                    + "(?:adds?|removes?|fixes|changes?|makes?|introduces?|updates?|ensures?|is|was"
                    + "|moves?|renames?|replaces?)\\b",
            "\\b(?:in|from|since)\\s+(?:the\\s+)?(?:previous|last|earlier|prior)\\s+(?:commit"
                    + "|revision|attempt|refactor(?:ing)?)\\b",
            "\\bpreviously[,:]?\\s+(?:this|it|we|the\\s+(?:code|method|function|class))\\b",
            "\\b(?:this|it|which)\\s+(?:was\\s+)?previously\\b",
            "\\b(?:removed|deleted|dropped)\\s+(?:the\\s+)?(?:unused|dead|redundant|duplicated?"
                    + "|obsolete|old|legacy|unnecessary)\\b",
            "\\bmoved\\s+(?:here\\s+)?from\\s+(?:the\\s+)?(?:old\\s+)?\\w+\\.(?:java|cpp|cc|hpp|h)\\b",
            "\\bno\\s+changes?\\s+(?:needed|required|here)\\b");

    /** Phrases that tell the history of a change less surely. */
    public static final Pattern HISTORY_WEAK = phrases(
            "^(?:added|removed|changed|updated|fixed|modified|refactored|renamed|deleted|replaced"
                    + "|switched|converted|simplified|introduced)\\s+(?:the\\s+|a\\s+|an\\s+"
                    + "|this\\s+|to\\s+use\\b|to\\s+(?:a|an|the)\\s+|from\\b|support\\b|handling\\b"
                    + "|checks?\\b|missing\\b|new\\b|error\\b|null\\b|validation\\b|logging\\b)",
            "\\bnow\\s+(?:uses?|returns?|handles?|supports?|delegates?|calls?|takes?|accepts?"
                    + "|throws?)\\b",
            "\\b(?:new|updated|improved|revised)\\s+(?:implementation|version|approach|logic)\\b",
            "\\b(?:bug\\s?fix|hot\\s?fix)\\b",
            "\\binstead\\s+of\\s+the\\s+(?:old|previous|original)\\b");

    /**
     * What stands before "is no longer needed" when the words describe the running program
     * ("free the buffer when it is no longer needed") and tell no history.
     */
    private static final Pattern CONDITION_BEFORE = Pattern.compile(
            "\\b(?:when|if|once|until|while|after|whether)\\s+(?:\\w+\\s+){0,3}$",
            Pattern.CASE_INSENSITIVE);

    /**
     * A phrase found in a sentence.
     *
     * @param text        the phrase as written
     * @param wordsBefore the number of words of the sentence that stand before it
     */
    public record Phrase(String text, int wordsBefore) {
    }

    /**
     * The first phrase of a list that a sentence uses, or null. A phrase between quotation
     * marks is mentioned and not used, and "no longer needed" after "when" or "if" describes
     * the running program; neither counts.
     */
    public static Phrase phrase(Pattern list, String sentence) {
        Matcher m = list.matcher(sentence);

        while (m.find()) {
            String before = sentence.substring(0, m.start());
            long marks = before.chars().filter(c -> c == '"').count();
            long open = before.chars().filter(c -> c == '“').count()
                    - before.chars().filter(c -> c == '”').count();
            boolean quoted = marks % 2 == 1 || open > 0;
            boolean condition = m.group().toLowerCase(Locale.ROOT).contains("no longer")
                    && CONDITION_BEFORE.matcher(before).find();
            if (!quoted && !condition) {
                return new Phrase(m.group().strip(), words(before).size());
            }
        }

        return null;
    }

    private static final Pattern SENTENCE_END = Pattern.compile("(?<=[.!?;])\\s+");

    /** The sentences of a comment's prose, each trimmed; a line break ends no sentence. */
    public static List<String> sentences(String joined) {
        List<String> out = new ArrayList<>();

        for (String s : SENTENCE_END.split(joined)) {
            if (!s.isBlank()) {
                out.add(s.strip());
            }
        }

        return out;
    }

    // ---- rule 2: comments that restate the code ------------------------------------------------

    /**
     * The verbs that open a comment which says what the statement below it does, in the base
     * form, each with what stands for it in code. A word ("new", "make") stands for the verb
     * when it is a word of a name or a keyword of the statement; a mark stands for it when the
     * statement holds the mark, where "=" is an assignment and "(" a call. The verb always
     * stands for itself, so "sort" above a call of {@code sort} needs no entry of its own.
     * {@link #restatingVerb} also accepts the forms in -s and -ing. The list is aji's own.
     */
    public static final Map<String, List<String>> RESTATING = restating();

    private static Map<String, List<String>> restating() {
        Map<String, List<String>> m = new LinkedHashMap<>();
        verbs(m, List.of("=", "init", "new", "create", "make"), "initialize", "initialise", "init");
        verbs(m, List.of("="), "set", "assign", "store", "save", "declare", "define");
        verbs(m, List.of("=", "++", "--"), "update");
        verbs(m, List.of("=", "reset", "clear"), "reset", "clear");
        verbs(m, List.of("if", "assert", "expect", "require", "check", "verify", "validate",
                "ensure"), "check", "verify", "validate", "ensure", "determine");
        verbs(m, List.of("for", "while", "do", "each"), "loop", "iterate");
        verbs(m, List.of("new", "make", "create", "build", "alloc"), "create", "construct",
                "instantiate", "build", "allocate", "generate");
        verbs(m, List.of("add", "append", "insert", "push", "put", "emplace", "+="), "add",
                "append", "insert", "push", "register", "collect");
        verbs(m, List.of("remove", "erase", "delete", "pop", "clear", "release", "free"), "remove",
                "delete", "pop", "release");
        verbs(m, List.of("++", "+="), "increment");
        verbs(m, List.of("--", "-="), "decrement");
        verbs(m, List.of("("), "call", "invoke", "execute", "run", "perform");
        verbs(m, List.of("print", "println", "printf", "log", "cout", "cerr", "write", "puts",
                "debug", "info", "warn"), "print", "log", "display", "show", "emit", "write");
        verbs(m, List.of("get", "find", "fetch", "load", "read", "lookup"), "get", "fetch",
                "retrieve", "find", "load", "read");
        verbs(m, List.of("add", "put", "fill"), "populate", "fill");
        verbs(m, List.of("return"), "return", "exit");
        verbs(m, List.of(), "calculate", "compute", "count", "sum", "throw", "catch", "parse",
                "convert", "sort", "filter", "merge", "split", "join", "copy", "swap", "apply",
                "process", "handle", "send", "start", "stop", "open", "close", "connect", "notify",
                "break", "continue", "import", "render", "draw", "format", "extract", "prepare",
                "configure", "enable", "disable");
        return Collections.unmodifiableMap(m);
    }

    private static void verbs(Map<String, List<String>> m, List<String> inCode, String... verbs) {
        for (String v : verbs) {
            m.put(v, inCode);
        }
    }

    /** Each form of a verb of {@link #RESTATING} with its base form. */
    private static final Map<String, String> RESTATING_FORMS = restatingForms();

    private static Map<String, String> restatingForms() {
        Set<String> doubled = Set.of("set", "get", "stop", "swap", "log", "run", "pop", "sum",
                "emit", "put");
        Map<String, String> out = new HashMap<>();

        for (String v : RESTATING.keySet()) {
            out.put(v, v);
            char last = v.charAt(v.length() - 1);
            char before = v.charAt(v.length() - 2);
            boolean vowelBefore = "aeiou".indexOf(before) >= 0;
            if (last == 'e') {
                out.put(v + "s", v);
                out.put(v.substring(0, v.length() - 1) + "ing", v);
            } else if (last == 'y' && !vowelBefore) {
                out.put(v.substring(0, v.length() - 1) + "ies", v);
                out.put(v + "ing", v);
            } else if (last == 's' || last == 'x' || last == 'z' || v.endsWith("ch")
                    || v.endsWith("sh")) {
                out.put(v + "es", v);
                out.put(v + "ing", v);
            } else {
                out.put(v + "s", v);
                out.put(doubled.contains(v) ? v + last + "ing" : v + "ing", v);
            }
        }

        return Map.copyOf(out);
    }

    /**
     * A verb that opens a comment.
     *
     * @param written the verb as the comment writes it
     * @param base    its base form, a key of {@link #RESTATING}
     */
    public record Verb(String written, String base) {
    }

    private static final Pattern FIRST_WORD = Pattern.compile("^([A-Za-z]+)\\b(?!['-])");

    /** The verb that opens a text when it is a form of one in {@link #RESTATING}, or null. */
    public static Verb restatingVerb(String text) {
        Matcher m = FIRST_WORD.matcher(text);
        String base = m.find() ? RESTATING_FORMS.get(m.group(1).toLowerCase(Locale.ROOT)) : null;
        return base == null ? null : new Verb(m.group(1), base);
    }

    /** Small words that carry no content when a comment is compared with code. */
    public static final Set<String> STOP_WORDS = Set.of("the", "a", "an", "of", "to", "for", "in",
            "on", "and", "or", "if", "is", "are", "be", "was", "were", "been", "this", "that",
            "these", "those", "each", "all", "both", "with", "from", "by", "it", "its", "we",
            "our", "their", "them", "they", "new", "as", "at", "into", "over", "through", "then",
            "than", "but", "so", "up", "out", "any", "every", "some", "there", "here", "which",
            "has", "have", "not", "no", "when", "while", "also", "just", "now", "only", "still",
            "can", "will", "should", "do", "does", "one", "two");

    private static final Pattern WORD_BREAK =
            Pattern.compile("[^A-Za-z]+|(?<=[a-z])(?=[A-Z])|(?<=[A-Z])(?=[A-Z][a-z])");

    /**
     * The words of a text or of a name, in lower case: {@code maxRetryCount} and
     * {@code max_retry_count} both give max, retry and count.
     */
    public static List<String> words(String text) {
        List<String> out = new ArrayList<>();

        for (String w : WORD_BREAK.split(text)) {
            if (!w.isEmpty()) {
                out.add(w.toLowerCase(Locale.ROOT));
            }
        }

        return out;
    }

    /**
     * Whether two words are the same for the comparison of a comment with code: equal but for
     * a final s, or one the start of the other and at least four letters long.
     */
    public static boolean sameWord(String a, String b) {
        String x = a.length() > 3 && a.endsWith("s") ? a.substring(0, a.length() - 1) : a;
        String y = b.length() > 3 && b.endsWith("s") ? b.substring(0, b.length() - 1) : b;

        if (x.equals(y)) {
            return true;
        }

        String shorter = x.length() <= y.length() ? x : y;
        String longer = x.length() <= y.length() ? y : x;
        return shorter.length() >= 4 && longer.startsWith(shorter);
    }

    // ---- rule 3: narration openers and step headers -------------------------------------------

    /** How a comment opens when it narrates what the declared thing is. The lists are aji's own. */
    public static final Pattern NARRATION = phrases(
            "^this\\s+(?:method|function|class|constructor|interface|enum|struct|field|variable"
                    + "|module|file|helper|utility|routine|procedure|test)\\b",
            "^it\\s+(?:handles|manages|takes|returns|does|performs|processes"
                    + "|is\\s+responsible)\\b",
            "^(?:a|an)\\s+(?:helper|utility|wrapper|simple|basic|convenience)\\s+(?:method"
                    + "|function|class)\\b",
            "^(?:helper|utility|convenience)\\s+(?:method|function|class)\\b",
            "^(?:is\\s+)?responsible\\s+for\\b",
            "^(?:used|serves)\\s+to\\b");

    /**
     * The mark of a step at the start of a comment inside a body: "Step 2:", "First,", "Then,",
     * "Finally,", or a number as in "1." and "2)".
     */
    public static final Pattern STEP = Pattern.compile(
            "^(?:(?:step|phase|stage|part)\\s+\\d+[a-z]?\\s*(?:[:.)\\-–—]+\\s*|$)"
                    + "|(?:first|second|third|then|next|finally|lastly|now)\\s*,\\s*"
                    + "|\\(?\\d+[.)]\\s+(?=\\p{L}))", Pattern.CASE_INSENSITIVE);

    /** The length of the step mark that opens a text, or 0 when it opens with none. */
    public static int stepMark(String text) {
        Matcher m = STEP.matcher(text);
        return m.find() ? m.end() : 0;
    }

    // ---- rule 5: documentation that restates the name ------------------------------------------

    /**
     * Words that a documentation comment may add to the words of the name it documents and
     * still say nothing more than the name.
     */
    public static final Set<String> DOC_FILLER = Set.of("gets", "sets", "returns", "creates",
            "constructs", "get", "set", "return", "create", "construct", "getter", "setter",
            "accessor", "class", "method", "function", "constructor", "object", "instance",
            "value", "field", "member", "property", "variable", "given", "specified", "default",
            "current", "simple");

    /**
     * The small words of a documentation comment. The list is shorter than
     * {@link #STOP_WORDS}: in a summary "every", "one", "only" and "not" say something.
     */
    public static final Set<String> DOC_SMALL = Set.of("the", "a", "an", "of", "to", "for", "in",
            "on", "at", "by", "with", "from", "as", "and", "or", "is", "are", "be", "this", "that",
            "it", "its", "which");

    // ---- rule 6: placeholder remarks -----------------------------------------------------------

    /** Phrases by which a comment says that the code is not finished. The list is aji's own. */
    public static final Pattern PLACEHOLDER = phrases(
            "\\bin\\s+a\\s+real(?:[- ]world)?\\s+(?:implementation|application|app|system|scenario"
                    + "|project|setting)\\b",
            "\\bin\\s+(?:a\\s+)?production(?:\\s+(?:code|system|environment|use|setting))?,?\\s+"
                    + "(?:you|we|this|it|one)\\s+(?:would|should|will|must|might|could)\\b",
            "\\bfor\\s+now\\b",
            "\\bsimplified\\s+(?:version|implementation|approach|logic)\\b",
            "\\bfor\\s+(?:demonstration|demo|illustration)\\s+purposes\\b",
            "\\b(?:is|as|just|only)\\s+a\\s+placeholder\\b",
            "^placeholder\\b",
            "\\bplaceholder\\s+(?:implementation|value|logic|code|until|method|function|class"
                    + "|data)\\b",
            "\\bnot\\s+(?:yet\\s+)?implemented\\b",
            "\\bto\\s+be\\s+(?:implemented|completed|filled\\s+in|written)\\b",
            "\\b(?:dummy|stub)\\s+implementation\\b",
            "\\btemporary\\s+(?:hack|workaround|fix|solution|implementation|measure)\\b",
            "\\byour\\s+(?:code|implementation|logic)\\s+(?:goes\\s+)?here\\b",
            "\\b(?:add|implement|insert)\\s+(?:your\\s+|the\\s+)?(?:actual|real|proper)\\s+\\w+",
            "\\.\\.\\.\\s*(?:existing|rest\\s+of|remaining)\\b",
            "\\b(?:rest|remainder)\\s+of\\s+(?:the\\s+)?(?:code|implementation|logic|method"
                    + "|function)\\s+(?:here|goes|unchanged|remains|omitted)\\b",
            "\\bwould\\s+(?:normally|typically|usually|ideally)\\b",
            "\\bin\\s+(?:the\\s+)?future,?\\s+(?:this|we|it)\\s+(?:could|should|might|will|can)\\b",
            "\\bquick\\s+(?:and\\s+dirty|hack|fix)\\b");

    /** A mark of work left to do. It is written in capitals, so the match regards case. */
    public static final Pattern TASK = Pattern.compile("\\b(?:TODO|FIXME|STUB|XXX|HACK)\\b");

    /** How the name of a function begins that asks a question and changes nothing. */
    private static final Pattern QUERY = Pattern.compile("^(?:get|is|has|can|should|contains"
            + "|starts|ends|equals|compare|size|length|count|empty|index|last|find|at|peek"
            + "|to|value|name|key|begin|end|front|back|min|max|abs|substr|substring|char|c_str"
            + "|data|first|second|ordinal|hash|matches)(?:[A-Z_].*)?$");

    /**
     * Whether a function is a query by its name: {@code getName}, {@code isEmpty},
     * {@code size}, {@code startsWith}. A name is no proof, so a caller that relies on this
     * says so to its reader.
     */
    public static boolean query(String function) {
        return QUERY.matcher(function).matches() || function.equals("isEmpty");
    }

    /** Whether a comment's prose states a reason, cites a ticket, or carries a doc tag. */
    public static boolean statesReason(List<String> prose) {
        for (String line : prose) {
            if (REASON.matcher(line).find() || TICKET.matcher(line).find()
                    || DOC_TAG.matcher(line).find()) {
                return true;
            }
        }

        return false;
    }

    /** Whether a comment's prose is a license or copyright notice. */
    public static boolean namesLicense(List<String> prose) {
        return prose.stream().anyMatch(line -> LICENSE.matcher(line).find());
    }

    /** A number with its words, in the singular or in the plural: "1 file uses", "3 files use". */
    public static String counted(int n, String one, String many) {
        return n + " " + (n == 1 ? one : many);
    }
}
