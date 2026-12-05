package fixtures.slop;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Fixture for rules 13, 16, 17 and 20. The function total only passes its parameters on;
 * fill repeats one statement with other literals; grade has a cyclomatic complexity of 12;
 * and south repeats eleven lines of north.
 */
class StructureNotes {

    private final List<String> names = new ArrayList<>();

    int total(int a, int b) {
        return sum(a, b);
    }

    int sum(int a, int b) {
        return a + b + names.size();
    }

    void fill(Map<String, Integer> prices) {
        prices.put("ale", 3);
        prices.put("bread", 2);
        prices.put("cheese", 7);
        prices.put("dates", 5);
        prices.put("eggs", 4);
    }

    int grade(int[] marks, int bonus) {
        int best = 0;
        for (int m : marks) {
            if (m > best && m < 100) {
                best = m;
            }
            if (m < 0 || m > 100) {
                best = 0;
            }
        }
        int scaled = best * 2;
        if (bonus > 0 && bonus < 10) {
            scaled += bonus;
        }
        if (scaled > 150 || scaled < 0) {
            scaled = 150;
        }
        if (scaled == 0 && bonus == 0) {
            scaled = 1;
        }
        return scaled;
    }

    String north(List<String> rows) {
        StringBuilder b = new StringBuilder();
        b.append("north");
        int width = 12;
        for (String r : rows) {
            if (r.length() > width) {
                b.append(r, 0, width);
            } else {
                b.append(r);
            }
            b.append(';');
        }
        b.append(rows.size());
        return b.toString();
    }

    String south(List<String> rows) {
        StringBuilder b = new StringBuilder();
        b.append("south");
        int width = 20;
        for (String r : rows) {
            if (r.length() > width) {
                b.append(r, 0, width);
            } else {
                b.append(r);
            }
            b.append(';');
        }
        b.append(rows.isEmpty());
        return b.toString().trim();
    }
}
