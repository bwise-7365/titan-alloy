package fixtures.slop;

import java.util.List;

/** Fixture for rule 15: one of two files that hold the same function, join here. */
class CopyA {

    private int limit = 40;

    String join(List<String> parts, String sep) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < parts.size(); i++) {
            if (i > 0) {
                out.append(sep);
            }
            String part = parts.get(i);
            out.append(part.length() > limit ? part.substring(0, limit) : part);
        }
        return out.toString();
    }

    int small(int a) {
        return a * 2 + 1;
    }

    int count(List<String> parts) {
        int n = 0;
        for (String p : parts) {
            if (p.length() > limit && !p.isEmpty() && p.charAt(0) != '#' && p.charAt(0) != ';') {
                n++;
            }
        }
        return n;
    }
}
