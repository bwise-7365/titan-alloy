package fixtures.slop;

import java.util.List;

/**
 * Fixture for rule 15: the other file. glue is join of CopyA with other names for the
 * parameters and locals. small is the same in both and too short to count, and count differs
 * from the other count in one operator.
 */
class CopyB {

    private int limit = 80;

    String glue(List<String> items, String between) {
        StringBuilder text = new StringBuilder();
        for (int k = 0; k < items.size(); k++) {
            if (k > 0) {
                text.append(between);
            }
            String item = items.get(k);
            text.append(item.length() > limit ? item.substring(0, limit) : item);
        }
        return text.toString();
    }

    int small(int a) {
        return a * 2 + 1;
    }

    int count(List<String> parts) {
        int n = 0;
        for (String p : parts) {
            if (p.length() > limit || !p.isEmpty() && p.charAt(0) != '#' && p.charAt(0) != ';') {
                n++;
            }
        }
        return n;
    }
}
