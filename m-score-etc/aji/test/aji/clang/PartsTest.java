package aji.clang;

import aji.testing.Checks;

import java.io.IOException;
import java.util.List;
import java.util.Map;

/** Checks the parts of this package that need neither Clang nor a compiler. */
public final class PartsTest {

    private PartsTest() {
    }

    public static void run(Checks c) throws IOException {
        json(c);
        commandLine(c);
        storedText(c);
        ObjectFileTest.run(c);
    }

    private static void json(Checks c) {
        String text = "{\"a\": [1, -2.5e1, true, null], \"b\": {\"c\": \"x\\n\\u0041\\\\\"},"
                + " \"d\": [], \"e\": {}}";
        Map<String, Object> read = Json.object(Json.parse(text));
        c.check("json: numbers, words, escapes and empty values are read, and what is written"
                        + " reads back the same",
                Json.array(read.get("a")).get(1).equals(-25.0)
                        && Json.array(read.get("a")).get(3) == null
                        && Json.object(read.get("b")).get("c").equals("x\nA\\")
                        && Json.parse(Json.write(read)).equals(read), Json.write(read));

        int refused = 0;

        for (String bad : List.of("", "{\"a\" 1}", "[1, 2", "\"open", "{} {}", "[1,]", "nul")) {
            try {
                Json.parse(bad);
            } catch (IllegalArgumentException ex) {
                refused++;
            }
        }

        c.check("json: seven texts that are not JSON are refused", refused == 7,
                refused + " refused");
    }

    private static void storedText(Checks c) {
        String before = "report((a == 1 && c), \"a == 1 && c\"); say(\"(x)\");";
        String after = "report(((a == 1) && c), \"(a == 1) && c\"); say(\"(x)\");";
        String other = "report(((a == 1) && c), \"(a == 2) && c\"); say(\"(x)\");";
        c.check("stored text: a string that gained parentheses gets its old text back, and the"
                        + " code around it stays as it is",
                "report(((a == 1) && c), \"a == 1 && c\"); say(\"(x)\");".equals(
                        StoredText.level(before, after)), StoredText.level(before, after));
        c.check("stored text: a string that lost a namespace behind a parenthesis gets it back",
                "\"poll(std::nullopt)\"".equals(StoredText.level("\"poll(std::nullopt)\"",
                        "\"poll(nullopt)\"")), "");
        c.check("stored text: a string that differs in more, or one string more, is refused, and"
                        + " a changed constant of the source is seen",
                StoredText.level(before, other) == null
                        && StoredText.level(before, after + " say(\"\");") == null
                        && StoredText.sameConstants("f(\"(x)\", a);", "f(\"(x)\", (a));")
                        && !StoredText.sameConstants("f(\"(x)\");", "f(\"x\");"), "");
    }

    private static void commandLine(Checks c) {
        List<String> parts = CommandLine.split("\"C:\\Program Files\\cl.exe\"  /nologo -IC:\\a\\b"
                + " \"/DNAME=\\\"two words\\\"\" /DPATH=\\\"C:\\x\\\\\\\" \"\" end\\");
        c.check("command line: a backslash is itself unless a quotation mark follows it",
                parts.equals(List.of("C:\\Program Files\\cl.exe", "/nologo", "-IC:\\a\\b",
                        "/DNAME=\"two words\"", "/DPATH=\"C:\\x\\\"", "", "end\\")),
                parts.toString());
        boolean back = parts.stream().allMatch(p -> CommandLine.split(CommandLine.microsoft(p))
                .equals(List.of(p)));
        c.check("command line: an argument written for the Microsoft compiler reads back the"
                        + " same, and one for GCC has its marks escaped",
                back && CommandLine.gnu("a\\b \"c\"").equals("\"a\\\\b \\\"c\\\"\""),
                CommandLine.gnu("a\\b \"c\""));
    }
}
