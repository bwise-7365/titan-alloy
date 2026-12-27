package aji.app;

import aji.clang.Clang;
import aji.io.XmlFiles;
import aji.lex.Lexer;
import aji.moves.FixTrials;
import aji.moves.Proof;
import aji.shape.Corpus;
import aji.shape.SourceFile;
import aji.slop.Finding;
import aji.slop.Findings;
import aji.slop.Fix;
import aji.testing.Checks;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;
import aji.io.UnifiedDiff;

/**
 * Checks the reading of C++ with clangd and the proof of its patches with a compiler, on two
 * fixtures, and checks that each fault in the settings stops aji with a message that names it:
 *
 * <pre>  java -cp out aji.app.ClangTest FIXTURES CLANGD COMPILER [ENVIRONMENT]</pre>
 *
 * COMPILER is g++, clang++ or cl. ENVIRONMENT is the batch file that sets up cl.
 */
public final class ClangTest {

    private static final String RULE = "bare-operands";
    private static final String OPERANDS = "slop/cpp/operands10";
    private static final String TEMPLATES = "slop/cpp/operands16";
    private static final String BLOCKS = "slop/cpp/blocks";
    private static final String AFTER_TEMPLATE = "template <class T>\nconstexpr bool one = true;\n\n"
            + "bool f(int x) {\n    return one<int> && x == 1;\n}\n";

    private final Path work;
    private final Path clangd;
    private final Path compiler;
    private final String environment;
    private final Checks c = new Checks();

    private ClangTest(Path work, String[] args) {
        this.work = work;
        this.clangd = Path.of(args[1]);
        this.compiler = Path.of(args[2]);
        this.environment = args.length == 4 ? slashes(Path.of(args[3])) : "";
    }

    public static void main(String[] args) throws IOException {
        if (args.length != 3 && args.length != 4) {
            System.err.println("usage: aji.app.ClangTest FIXTURES CLANGD COMPILER [ENVIRONMENT]");
            System.exit(1);
        }

        Path work = Files.createTempDirectory("aji-clang-test-");
        ClangTest test = new ClangTest(work, args);
        int status;

        try {
            test.patches(Path.of(args[0]));
            test.wrongPatches(Path.of(args[0]));
            test.numbersOfBlocks(Path.of(args[0]));
            test.settings();
            test.sources();
            status = test.c.finish();
        } finally {
            delete(work);
        }

        System.exit(status);
    }

    // ---- a small project --------------------------------------------------------------------

    /** Writes a project of sources, each with its command, and its project file. */
    private Path project(String name, String clang, String... namesAndTexts) throws IOException {
        Path root = Files.createDirectories(work.resolve(name));
        StringBuilder commands = new StringBuilder();

        for (int k = 0; k < namesAndTexts.length; k += 2) {
            Files.writeString(root.resolve(namesAndTexts[k]), namesAndTexts[k + 1]);
            if (namesAndTexts[k].endsWith(".cpp")) {
                commands.append(commands.isEmpty() ? "" : ",").append(command(root,
                        namesAndTexts[k]));
            }
        }

        Files.writeString(root.resolve("compile_commands.json"), "[" + commands + "]");
        return projectFile(root, clang);
    }

    private String command(Path root, String source) {
        String options = compiler.getFileName().toString().matches("(?i)cl(\\.exe)?")
                ? "/nologo /std:c++20 /O1 /Zi /Fox.obj /c " : "-std=c++20 -O1 -g -o x.o -c ";
        return "{\"directory\": \"" + slashes(root) + "\", \"file\": \"" + source
                + "\", \"command\": \"\\\"" + slashes(compiler) + "\\\" " + options + source + "\"}";
    }

    private static Path projectFile(Path root, String clang) throws IOException {
        Path file = root.resolve("p.aji.xml");
        Files.writeString(file, "<aji-project name=\"p\" root=\".\" language=\"cpp\">\n" + clang
                + "\n  <rule id=\"" + RULE + "\" always=\"true\"/>\n</aji-project>\n");
        return file;
    }

    private String clang(String inside) {
        return clang(environment, inside);
    }

    private String clang(String batch, String inside) {
        return "<clang clangd=\"" + slashes(clangd) + "\" compile-commands=\"compile_commands.json\""
                + (batch.isEmpty() ? "" : " environment=\"" + batch + "\"") + ">" + inside
                + "</clang>";
    }

    private static String slashes(Path p) {
        return p.toString().replace('\\', '/');
    }

    private static int run(Path file, String findings) throws IOException {
        return Main.run(Options.parse(new String[] {file.toString(), "--out",
                file.resolveSibling("out").toString(), "--quiet", "--findings", findings, "--rule",
                RULE}));
    }

    /** What aji says when it refuses a project, or "" when it does not. */
    private static String refusal(Path file, String findings) {
        try {
            run(file, findings);
            return "";
        } catch (IOException ex) {
            return ex.getMessage();
        }
    }

    // ---- what is found and proved -----------------------------------------------------------

    private void patches(Path fixtures) throws IOException {
        System.out.println("Conditions read by clangd, and patches proved by the compiler");
        Path file = project("sound", clang(""), "a.cpp", read(fixtures, OPERANDS + ".cpp"),
                "b.cpp", read(fixtures, TEMPLATES + ".cpp"), "c.cpp", AFTER_TEMPLATE);
        int status = run(file, "fixes");
        Path out = file.resolveSibling("out");
        String patch = Files.readString(out.resolve("fixes/" + RULE + ".patch"));
        c.check("the plain comparisons get their parentheses", status == 0
                && patched(file, patch, "a.cpp").equals(read(fixtures, OPERANDS + ".after.txt")),
                patched(file, patch, "a.cpp"));
        c.check("template arguments are left alone, whatever they hold, and every comparison"
                        + " beside them is put in parentheses as a whole",
                patched(file, patch, "b.cpp").equals(read(fixtures, TEMPLATES + ".after.txt")),
                patched(file, patch, "b.cpp"));
        c.check("a file whose only && follows a template goes to Clang as well",
                patched(file, patch, "c.cpp").contains("one<int> && (x == 1);"),
                patched(file, patch, "c.cpp"));
        String fixes = Files.readString(out.resolve("fixes.csv"));
        c.check("every patch was compiled to the same machine code, and the patch file says so",
                fixes.lines().skip(1).allMatch(l -> l.contains("SAME_CODE: compiled; the machine"
                        + " code of 1 source is the same"))
                        && patch.contains("the machine code is the same as before")
                        && !patch.contains("Left to the reader"), fixes);
        String report = Files.readString(out.resolve("report.txt"));
        c.check("the source with a macro that stores its argument is named",
                report.contains("a macro such as assert stores: b.cpp"), report);
        long line = read(fixtures, TEMPLATES + ".cpp").lines()
                .takeWhile(l -> !l.contains("a < b && b < 3")).count() + 1;
        c.check("the report names what read the code and the line that the build leaves out",
                report.contains("The conditions were read by clangd version ")
                        && report.contains("&& or || in b.cpp, lines [" + line + "]")
                        && report.contains("compiled: 3 sources, before and after"), report);
    }

    private static String read(Path fixtures, String name) throws IOException {
        return Files.readString(fixtures.resolve(name), StandardCharsets.UTF_8);
    }

    private static String patched(Path file, String patch, String name) throws IOException {
        int from = patch.indexOf("--- a/" + name);
        int to = patch.indexOf("\n--- a/", from);
        String text = Files.readString(file.resolveSibling(name));
        return from < 0 ? text : UnifiedDiff.apply(text,
                patch.substring(from, to < 0 ? patch.length() : to + 1));
    }

    /** Patches that cut a template in two, or that put part of an operand in parentheses. */
    private void wrongPatches(Path fixtures) throws IOException {
        String text = "bool f(int a, int b, bool c) {\n  return a + 1 < b || c;\n}\n";
        String macro = "void report(bool ok, const char* text);\n#define EXPECT(x) report((x), #x)\n"
                + "void f(int a, int b, bool c) {\n  EXPECT(a + 1 == b && c);\n}\n";
        Path file = project("wrong", clang(""), "a.cpp", read(fixtures, TEMPLATES + ".cpp"),
                "b.cpp", text, "c.cpp", macro);
        String first = read(fixtures, TEMPLATES + ".cpp");
        int right = first.indexOf("is_same_v<T, Right>");
        int inner = first.indexOf("char>>::value == x");
        List<Findings.Found> wrong = List.of(wrap("a.cpp", right, right + 11),
                wrap("a.cpp", inner, inner + 18),
                wrap("b.cpp", text.indexOf("1 < b"), text.indexOf("1 < b") + 5),
                wrap("c.cpp", macro.indexOf("1 == b"), macro.indexOf("1 == b") + 6));
        List<String> reasons = faults(file, List.of("a.cpp", "b.cpp", "c.cpp"), wrong);
        c.check("two patches that cut the arguments of a template do not compile, and two that"
                        + " compile but change the meaning, one of them inside a macro that stores"
                        + " its text, are found by their machine code",
                reasons.size() == 4 && reasons.get(0).contains("error")
                        && reasons.get(1).contains("error")
                        && reasons.get(2).equals("b.cpp: the machine code is not the same")
                        && reasons.get(3).equals("c.cpp: the machine code is not the same"),
                reasons.toString());
    }

    /** Braces, which change the names of the lambdas after them, and two lambdas exchanged. */
    private void numbersOfBlocks(Path fixtures) throws IOException {
        String text = read(fixtures, BLOCKS + ".cpp");
        Path file = project("blocks", clang(""), "a.cpp", text, "b.cpp", text);
        int body = text.indexOf("sum += i;");
        Findings.Found braces = patch("a.cpp", new Fix.Edit(body, body, "{ "),
                new Fix.Edit(body + 9, body + 9, " }"));
        int one = text.indexOf("x + 1");
        int two = text.indexOf("x + 2");
        Findings.Found exchanged = patch("b.cpp", new Fix.Edit(one, one + 5, "x + 2"),
                new Fix.Edit(two, two + 5, "x + 1"));
        List<String> reasons = faults(file, List.of("a.cpp", "b.cpp"), List.of(braces, exchanged));
        c.check("braces that change the numbers of the blocks leave the machine code the same, and"
                        + " two lambdas that are exchanged do not",
                reasons.equals(List.of("b.cpp: the machine code is not the same")),
                reasons.toString());
    }

    /** Why the proof rejects patches of a project, one reason for each patch at fault. */
    private static List<String> faults(Path file, List<String> names,
                                       List<Findings.Found> patches) throws IOException {
        List<SourceFile> sources = new ArrayList<>();

        for (String name : names) {
            sources.add(SourceFile.of(name, Files.readString(file.resolveSibling(name)),
                    Lexer.Dialect.CPP, false, false, false, false));
        }

        Corpus corpus = new Corpus(Lexer.Dialect.CPP, sources);
        FixTrials.Result tried = new FixTrials.Result(Findings.none().withFixes(patches),
                patches.stream().map(f -> new FixTrials.Outcome(f, FixTrials.Status.PASSED, ""))
                        .toList());

        try (Clang clang = Clang.of(XmlFiles.readProject(file), corpus)) {
            return Proof.of(corpus, tried, clang.build(), line -> { }).faults().stream()
                    .map(Proof.Fault::reason).toList();
        }
    }

    private static Findings.Found patch(String file, Fix.Edit... edits) {
        return new Findings.Found(new Finding(RULE, file, 1, 1, "", 1.0, ""),
                Fix.patch(List.of(edits), "", List.of(), List.of()));
    }

    private static Findings.Found wrap(String file, int start, int end) {
        return patch(file, new Fix.Edit(start, start, "("), new Fix.Edit(end, end, ")"));
    }

    // ---- what stops a run -------------------------------------------------------------------

    private void refused(String name, String message, String part) {
        c.check(name, message.contains(part), message.isEmpty() ? "not refused" : message);
    }

    private void settings() throws IOException {
        System.out.println();
        System.out.println("Faults in the settings, each of which stops the run");
        String text = "bool f(int a, bool c) {\n  return a < 1 && c;\n}\n";
        refused("no line <clang .../>", refusal(project("s1", "", "a.cpp", text), "report"),
                "the project file has no line <clang");
        refused("no line <clang .../>, when only patches would need it", refusal(project("s2",
                "<rule id=\"" + RULE + "\" enabled=\"false\"/>", "a.cpp", text), "fixes"),
                "the project file has no line <clang");
        refused("a clangd that does not exist", refusal(project("s3", clang("")
                .replace(slashes(clangd), "gone.exe"), "a.cpp", text), "report"), "no clangd at");
        refused("a program that is not clangd", refusal(project("s4", clang("")
                .replace(slashes(clangd), slashes(compiler)), "a.cpp", text), "report"),
                "stopped before it was done");
        refused("no compile commands", refusal(project("s5", clang("")
                .replace("compile_commands.json", "gone.json"), "a.cpp", text), "report"),
                "no compile commands at");
        refused("a skip that fits no file", refusal(project("s6",
                clang("<skip glob=\"old/**\" reason=\"gone\"/>"), "a.cpp", text), "report"),
                "matches no file");
        refused("a skip without a reason", refusal(project("s7", clang("<skip glob=\"a.cpp\"/>"),
                "a.cpp", text), "report"), "<skip> needs the attribute reason");
        refused("a batch file that does not exist", refusal(project("s8",
                clang("gone.bat", ""), "a.cpp", text), "fixes"),
                "no batch file at");
        Path broken = project("s9", clang(""), "a.cpp", text);
        Files.writeString(broken.resolveSibling("compile_commands.json"), "[{\"directory\": ");
        refused("compile commands that are not JSON", refusal(broken, "report"), "not JSON");
    }

    private void sources() throws IOException {
        System.out.println();
        System.out.println("Faults in the project, each of which stops the run");
        String text = "bool f(int a, bool c) {\n  return a < 1 && c;\n}\n";
        Path alone = project("p1", clang(""), "a.cpp", text, "lost.hpp", text);
        refused("a header that no source includes", refusal(alone, "report"),
                "lost.hpp: no source that is compiled includes it");
        Path excepted = project("p2", clang("<skip glob=\"lost.hpp\" reason=\"kept as a note\"/>"),
                "a.cpp", text, "lost.hpp", text);
        int status = run(excepted, "report");
        String report = Files.readString(excepted.resolveSibling("out/report.txt"));
        c.check("the same header, excepted: the run goes on and the report names it", status == 0
                && report.contains("lost.hpp (kept as a note)"), report);
        refused("code that Clang finds an error in", refusal(project("p3", clang(""), "a.cpp",
                text, "b.cpp", "bool g(bool c) {\n  return missing < 1 && c;\n}\n"), "report"),
                "b.cpp: line 2: ");
        refused("a header with an error, read with the command of its source", refusal(
                project("p4", clang(""), "a.cpp", "#include \"b.hpp\"\n", "b.hpp",
                        "inline bool g(bool c) {\n  return missing < 1 && c;\n}\n"), "report"),
                "b.hpp: line 2: ");
        refused("an error in a header, found through a source that includes it: the place in the"
                        + " header is named", refusal(project("p6", clang(""), "a.cpp",
                "#include \"b.hpp\"\n" + text, "b.hpp", "\nint g(missing x);\n"), "report"),
                "b.hpp:2:7)");
        Path library = Files.createDirectories(work.resolve("library")).resolve("row.hpp");
        Files.writeString(library, "template <class T>\nstruct Row {\n  T cells[2];\n};\n");
        refused("an error that comes to light in a library: the place in the project that uses it"
                        + " is named", refusal(project("p7", clang(""), "a.cpp",
                "#include \"b.hpp\"\n" + text, "b.hpp", "#include \"../library/row.hpp\"\n"
                        + "struct Later;\nextern Row<Later> rows;\n"
                        + "const auto size = sizeof(rows);\n"), "report"), "b.hpp:4:");
        refused("a source that the compiler refuses though Clang can read it", refusal(
                project("p5", clang(""), "a.cpp", text, "b.cpp",
                        "#ifndef __clang__\n#error no\n#endif\n" + text), "fixes"),
                "the project does not compile as it stands");
    }

    private static void delete(Path folder) throws IOException {
        try (Stream<Path> all = Files.walk(folder)) {
            for (Path p : all.sorted(Comparator.reverseOrder()).toList()) {
                Files.delete(p);
            }
        }
    }
}
