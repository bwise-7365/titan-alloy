package fixtures.slop;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Fixture for rules 13, 16, 17 and 20: what they must leave alone. A call on a part of the
 * object, parameters passed in another order or with a constant, an override, four statements
 * where five make a repetition, statements that differ in a name, a function of complexity
 * 10, and nine lines repeated where ten make a duplicate.
 */
class StageThreeClean implements Comparable<StageThreeClean> {

    private final List<String> names = new ArrayList<>();

    void add(String name) {
        names.add(name);
    }

    int reversed(int a, int b) {
        return minus(b, a);
    }

    int twice(int a) {
        return scale(a, 2);
    }

    @Override
    public int compareTo(StageThreeClean other) {
        return order(other);
    }

    int order(StageThreeClean other) {
        return names.size() - other.names.size();
    }

    int minus(int a, int b) {
        return a - b + names.size();
    }

    int scale(int a, int by) {
        return a * by + names.size();
    }

    void four(Map<String, Integer> prices) {
        prices.put("ale", 3);
        prices.put("bread", 2);
        prices.put("cheese", 7);
        prices.put("dates", 5);
    }

    void named(Map<String, Integer> prices, int ale, int bread, int cheese) {
        prices.put("a", ale);
        prices.put("b", bread);
        prices.put("c", cheese);
        prices.put("d", ale);
        prices.put("e", bread);
    }

    int ten(int[] marks, int bonus) {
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
        return scaled;
    }

    String east(List<String> rows) {
        StringBuilder b = new StringBuilder();
        int width = 12;
        for (String r : rows) {
            if (r.length() > width) {
                b.append(r, 0, width);
            } else {
                b.append(r);
            }
        }
        return b.append(rows.size()).toString();
    }

    String west(List<String> rows) {
        StringBuilder b = new StringBuilder();
        int width = 20;
        for (String r : rows) {
            if (r.length() > width) {
                b.append(r, 0, width);
            } else {
                b.append(r);
            }
        }
        return b.append(rows.isEmpty()).toString();
    }
}
