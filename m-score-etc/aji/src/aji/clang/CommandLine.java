package aji.clang;

import java.util.ArrayList;
import java.util.List;

/** Splits a command line into its arguments, and writes arguments for a response file. */
final class CommandLine {

    private CommandLine() {
    }

    /**
     * The arguments of a command line by the rules of Windows: a backslash is itself unless a
     * run of backslashes stands before a quotation mark.
     */
    static List<String> split(String line) {
        Splitter splitter = new Splitter(line);

        while (splitter.at < line.length()) {
            splitter.step();
        }

        splitter.endArgument();
        return splitter.arguments;
    }

    /** The place in a command line, with what has been read of the argument there. */
    private static final class Splitter {
        private final String line;
        private final List<String> arguments = new ArrayList<>();
        private final StringBuilder argument = new StringBuilder();
        private int at;
        private boolean quoted;
        private boolean begun;

        private Splitter(String line) {
            this.line = line;
        }

        private void step() {
            char c = line.charAt(at);

            if (c == '\\') {
                backslashes();
                return;
            }

            if (Character.isWhitespace(c) && !quoted) {
                endArgument();
            } else if (c == '"') {
                quoted = !quoted;
                begun = true;
            } else {
                argument.append(c);
                begun = true;
            }

            at++;
        }

        /** Two backslashes before a quotation mark are one, and an odd one makes it a letter. */
        private void backslashes() {
            int from = at;

            while (at < line.length() && line.charAt(at) == '\\') {
                at++;
            }

            int run = at - from;
            boolean mark = at < line.length() && line.charAt(at) == '"';
            argument.append("\\".repeat(mark ? run / 2 : run));
            begun = true;

            if (mark && run % 2 == 1) {
                argument.append('"');
                at++;
            }
        }

        private void endArgument() {
            if (begun) {
                arguments.add(argument.toString());
                argument.setLength(0);
                begun = false;
            }
        }
    }

    /** One argument as a response file of the Microsoft compiler holds it. */
    static String microsoft(String argument) {
        StringBuilder b = new StringBuilder("\"");
        int run = 0;

        for (int k = 0; k < argument.length(); k++) {
            char c = argument.charAt(k);
            if (c == '\\') {
                run++;
            } else {
                b.append("\\".repeat(c == '"' ? 2 * run + 1 : run)).append(c);
                run = 0;
            }
        }

        return b.append("\\".repeat(2 * run)).append('"').toString();
    }

    /** One argument as a response file of GCC or Clang holds it. */
    static String gnu(String argument) {
        return '"' + argument.replace("\\", "\\\\").replace("\"", "\\\"") + '"';
    }
}
