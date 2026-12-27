package aji.clang;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Reads and writes JSON: an object is a {@code Map}, an array a {@code List}, and the rest are
 * {@code String}, {@code Double}, {@code Boolean} and null.
 */
final class Json {

    private final String text;
    private int at;

    private Json(String text) {
        this.text = text;
    }

    /** @throws IllegalArgumentException when the text is not JSON */
    static Object parse(String text) {
        Json reader = new Json(text);
        Object value = reader.value();
        reader.blanks();

        if (reader.at != text.length()) {
            throw reader.fault("the end");
        }

        return value;
    }

    // ---- reading a parsed value -------------------------------------------------------------

    @SuppressWarnings("unchecked")
    static Map<String, Object> object(Object value) {
        return value instanceof Map ? (Map<String, Object>) value : Map.of();
    }

    @SuppressWarnings("unchecked")
    static List<Object> array(Object value) {
        return value instanceof List ? (List<Object>) value : List.of();
    }

    static String string(Object value) {
        return value instanceof String s ? s : "";
    }

    static int whole(Object value) {
        return value instanceof Double d ? d.intValue() : 0;
    }

    // ---- parsing ----------------------------------------------------------------------------

    private Object value() {
        blanks();

        switch (peek()) {
            case '{':
                return members();
            case '[':
                return elements();
            case '"':
                return quoted();
            case 't':
                return word("true", Boolean.TRUE);
            case 'f':
                return word("false", Boolean.FALSE);
            case 'n':
                return word("null", null);
            default:
                return number();
        }
    }

    private Map<String, Object> members() {
        Map<String, Object> out = new LinkedHashMap<>();
        at++;
        blanks();

        if (peek() == '}') {
            at++;
            return out;
        }

        while (true) {
            blanks();
            String key = quoted();
            blanks();
            expect(':');
            out.put(key, value());
            blanks();
            if (peek() == '}') {
                at++;
                return out;
            }
            expect(',');
        }
    }

    private List<Object> elements() {
        List<Object> out = new ArrayList<>();
        at++;
        blanks();

        if (peek() == ']') {
            at++;
            return out;
        }

        while (true) {
            out.add(value());
            blanks();
            if (peek() == ']') {
                at++;
                return out;
            }
            expect(',');
        }
    }

    private String quoted() {
        expect('"');
        StringBuilder b = new StringBuilder();

        while (peek() != '"') {
            char c = text.charAt(at++);
            b.append(c == '\\' ? escaped() : c);
        }

        at++;
        return b.toString();
    }

    private char escaped() {
        char c = peek();
        at++;

        switch (c) {
            case 'n':
                return '\n';
            case 't':
                return '\t';
            case 'r':
                return '\r';
            case 'b':
                return '\b';
            case 'f':
                return '\f';
            case 'u':
                return unicode();
            default:
                return c;
        }
    }

    private char unicode() {
        if (at + 4 > text.length()) {
            throw fault("four digits");
        }

        at += 4;
        return (char) Integer.parseInt(text.substring(at - 4, at), 16);
    }

    private Object word(String word, Object value) {
        if (!text.startsWith(word, at)) {
            throw fault(word);
        }

        at += word.length();
        return value;
    }

    private Double number() {
        int from = at;

        while (at < text.length() && "+-.0123456789eE".indexOf(text.charAt(at)) >= 0) {
            at++;
        }

        if (from == at) {
            throw fault("a value");
        }

        return Double.valueOf(text.substring(from, at));
    }

    private void blanks() {
        while (at < text.length() && Character.isWhitespace(text.charAt(at))) {
            at++;
        }
    }

    private char peek() {
        if (at >= text.length()) {
            throw fault("more text");
        }

        return text.charAt(at);
    }

    private void expect(char c) {
        if (peek() != c) {
            throw fault("'" + c + "'");
        }

        at++;
    }

    private IllegalArgumentException fault(String expected) {
        return new IllegalArgumentException("not JSON: expected " + expected + " at character "
                + at);
    }

    // ---- writing ----------------------------------------------------------------------------

    static String write(Object value) {
        StringBuilder b = new StringBuilder();
        write(value, b);
        return b.toString();
    }

    private static void write(Object value, StringBuilder b) {
        if (value instanceof Map<?, ?> map) {
            String mark = "{";
            for (Map.Entry<?, ?> e : map.entrySet()) {
                b.append(mark);
                write(e.getKey(), b);
                b.append(':');
                write(e.getValue(), b);
                mark = ",";
            }
            b.append(map.isEmpty() ? "{}" : "}");
        } else if (value instanceof List<?> list) {
            String mark = "[";
            for (Object item : list) {
                b.append(mark);
                write(item, b);
                mark = ",";
            }
            b.append(list.isEmpty() ? "[]" : "]");
        } else if (value instanceof String s) {
            quote(s, b);
        } else {
            b.append(value);                            // A number, true, false or null
        }
    }

    private static void quote(String s, StringBuilder b) {
        b.append('"');

        for (int k = 0; k < s.length(); k++) {
            char c = s.charAt(k);
            if (c == '"' || c == '\\') {
                b.append('\\').append(c);
            } else if (c < ' ') {
                b.append(String.format("\\u%04x", (int) c));
            } else {
                b.append(c);
            }
        }

        b.append('"');
    }
}
