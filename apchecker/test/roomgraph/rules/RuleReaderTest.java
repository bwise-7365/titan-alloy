package roomgraph.rules;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * Checks that a faulty rule file is rejected when it is loaded. The conformance
 * suite cannot show this, because it runs only the one, correct, rule file.
 *
 * Each case also records whether rules.xsd catches the fault. The reader must
 * reject every case either way, since the schema is optional.
 *
 * <pre>
 *   java -cp build roomgraph.rules.RuleReaderTest [path to rules.xsd]
 * </pre>
 *
 * Exit status is 0 when every case behaves as stated and 1 otherwise.
 */
public final class RuleReaderTest {

    private static final String BATHS = "<kind value='BATH'/>";
    private static final String FOR_ALL_BATHS = "<forAll var='x'>" + BATHS;
    private static final String SOME_X = "<nonempty><neighbors><var name='x'/></neighbors></nonempty>";

    /** A rule body, its message, a fragment of the expected complaint, and whether the schema catches it. */
    private record Case(String name, String message, String body, String complaint, boolean schemaCatches) {
    }

    private static final List<Case> FAULTS = List.of(
            new Case("variable outside a forAll", "m", SOME_X, "outside any forAll", false),
            new Case("variable in its own domain", "m",
                    "<forAll var='x'><neighbors><var name='x'/></neighbors>" + SOME_X + "</forAll>",
                    "outside any forAll", false),
            new Case("unbound variable in a given", "m",
                    "<given>" + SOME_X + "</given><nonempty><all/></nonempty>", "outside any forAll", false),
            new Case("shadowed variable", "m", FOR_ALL_BATHS + FOR_ALL_BATHS + SOME_X + "</forAll></forAll>",
                    "already in scope", false),
            new Case("unknown placeholder", "{nobody}", "<isEmpty>" + BATHS + "</isEmpty>",
                    "cannot supply: [nobody]", false),
            new Case("placeholder only the given supplies", "{room}",
                    "<given><isEmpty>" + BATHS + "</isEmpty></given><nonempty><all/></nonempty>",
                    "cannot supply: [room]", false),
            new Case("placeholder only an antecedent supplies", "{room}",
                    "<implies><isEmpty>" + BATHS + "</isEmpty><nonempty><all/></nonempty></implies>",
                    "cannot supply: [room]", false),
            new Case("placeholder lost under a not", "{room}", "<not><isEmpty>" + BATHS + "</isEmpty></not>",
                    "cannot supply: [room]", false),
            new Case("misspelled primitive", "m", "<nonempty><reachabel/></nonempty>",
                    "<reachabel> is not a set expression", true),
            new Case("scalar in a set position", "m", "<nonempty><literal value='3'/></nonempty>",
                    "<literal> is not a set expression", true),
            new Case("unknown room kind", "m", "<nonempty><kind value='CELLAR'/></nonempty>", "'CELLAR'", true),
            new Case("noEdge without via", "m", "<noEdge>" + BATHS + BATHS + "</noEdge>", "'via'", true),
            new Case("attribute that does not belong", "m", "<nonempty><exterior kind='STREET'/></nonempty>",
                    "does not take the attribute 'kind'", true),
            new Case("one operand too few", "m", "<subset>" + BATHS + "</subset>", "exactly 2", true),
            new Case("arguments out of order", "m",
                    "<nonempty><reachable><avoid><all/></avoid><from><all/></from></reachable></nonempty>",
                    "in that order", true),
            new Case("attrOf of a set", "m",
                    "<compare op='LT'><attrOf name='lengthFeet'><all/></attrOf><infinity/></compare>",
                    "takes a <var>", true),
            new Case("number that is not a decimal", "m",
                    "<compare op='LT'><literal value='1e3'/><infinity/></compare>", "not a decimal", true),
            new Case("no assertion", "m", "<given><nonempty><all/></nonempty></given>", "exactly 2", true));

    private RuleReaderTest() {
        // Entry point only.
    }

    public static void main(String[] args) throws IOException, RuleFormatException {
        Path schema = Path.of(args.length > 0 ? args[0] : "rules.xsd");
        int failed = 0;
        for (Case one : FAULTS) {
            String problem = problemWith(one, schema);
            System.out.println((problem.isEmpty() ? "  ok    " : " FAIL   ") + one.name() + problem);
            failed += problem.isEmpty() ? 0 : 1;
        }
        System.out.println();
        System.out.println(FAULTS.size() + " cases, " + failed + " failed.");
        System.exit(failed == 0 ? 0 : 1);
    }

    /** Empty when the reader and the schema both behave as the case states. */
    private static String problemWith(Case one, Path schema) throws IOException {
        Path file = Files.createTempFile("rules-", ".xml");
        try {
            Files.writeString(file, "<rules name='test'><rule id='R' severity='ADVICE' message='" + one.message()
                    + "'>" + one.body() + "</rule></rules>");
            String complaint = complaint(() -> RuleReader.read(file));
            boolean caught = !complaint(() -> RuleSchema.validate(file, schema)).isEmpty();
            if (!complaint.contains(one.complaint())) {
                return ": expected \"" + one.complaint() + "\", got \"" + complaint + "\"";
            }
            return caught == one.schemaCatches() ? "" : ": the schema " + (caught ? "rejects" : "accepts") + " it";
        } finally {
            Files.deleteIfExists(file);
        }
    }

    private interface Loading {
        void run() throws RuleFormatException;
    }

    /** What was wrong with the file, or an empty string when nothing was. */
    private static String complaint(Loading loading) {
        try {
            loading.run();
            return "";
        } catch (RuleFormatException failure) {
            return failure.getMessage();
        }
    }
}
