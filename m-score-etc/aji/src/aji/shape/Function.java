package aji.shape;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * One function, method or constructor that has a body. The token positions are indices into
 * the file's code tokens (the tokens without the comments).
 *
 * @param name        its name; for a test macro such as {@code TEST(Suite, Name)} the arguments
 *                    joined by a full stop
 * @param owner       the class or namespace qualifier it is declared in or for, or ""
 * @param params      the names of its parameters, where they could be read
 * @param marks       the words of its declaration that are not its name or parameters: the
 *                    modifiers and the return type before the name, the qualifiers after the
 *                    parameter list, and each annotation written with its {@code @}
 * @param head        the first token of the declaration
 * @param nameToken   the token of the name; it lies from {@code head} on and before
 *                    {@code bodyOpen}
 * @param paramsOpen  the opening parenthesis of the parameter list, or -1 when there is none
 * @param paramsClose its closing parenthesis, or -1
 * @param bodyOpen    the opening brace of the body
 * @param bodyClose   its closing brace
 * @param fromLine    the line of the first token of the declaration
 * @param toLine      the line of the closing brace
 * @param complexity  the cyclomatic complexity: 1 plus the number of {@code if}, {@code for},
 *                    {@code while}, {@code case}, {@code catch}, {@code &&}, {@code ||} and
 *                    {@code ?} in the body
 * @param nesting     the deepest nesting of control blocks in the body
 * @param codeLines   the lines of the declaration and body that hold code
 * @param statements  the statements at the top level of the body
 * @param test        whether it is a test: a test annotation in Java, a test macro in C++
 */
public record Function(String name, String owner, List<String> params, Set<String> marks,
                       int head, int nameToken, int paramsOpen, int paramsClose, int bodyOpen,
                       int bodyClose, int fromLine, int toLine, int complexity, int nesting,
                       int codeLines, List<Statement> statements, boolean test) {

    public Function {
        params = List.copyOf(params);
        marks = Collections.unmodifiableSet(new LinkedHashSet<>(marks));
        statements = List.copyOf(statements);
    }

    /**
     * One statement at the top level of a body.
     *
     * @param first    its first code token
     * @param last     its last code token
     * @param fromLine the line of the first token
     * @param toLine   the line of the last
     */
    public record Statement(int first, int last, int fromLine, int toLine) {
    }

    /**
     * The complexity mass of Orlanski et al. (2026): complexity times the root of the code lines.
     */
    public double mass() {
        return complexity * Math.sqrt(codeLines);
    }
}
