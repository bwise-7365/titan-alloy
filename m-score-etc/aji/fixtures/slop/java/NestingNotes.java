package fixtures.slop;

import java.util.List;

/**
 * Fixture for rule 19: conditions that wrap the rest of a function, and the functions that
 * must be left alone.
 */
class NestingNotes {

    private int total;

    void add(List<int[]> rows, boolean on) {
        total = 0;
        if (on) {
            if (rows != null) {
                for (int[] row : rows) {
                    for (int v : row) {
                        if (v > 0) {
                            total += v;
                        }
                    }
                }
                total++;
            }
        }
    }

    int count(List<int[]> rows) {
        int n = 0;
        if (!rows.isEmpty()) {
            for (int[] row : rows) {
                for (int v : row) {
                    if (v > 0) {
                        n++;
                    }
                }
            }
            n *= 2;
        }
        return 0;
    }

    int sum(List<int[]> rows) {
        int n = 0;
        if (rows != null) {
            for (int[] row : rows) {
                for (int v : row) {
                    if (v > 0) {
                        n += v;
                    }
                }
            }
            n *= 2;
        }
        return n;
    }

    void both(List<int[]> rows) {
        if (rows != null) {
            for (int[] row : rows) {
                for (int v : row) {
                    if (v > 0) {
                        total += v;
                    }
                }
            }
            total++;
        } else {
            total = -1;
        }
    }

    void shallow(List<Integer> row) {
        if (row != null) {
            for (int v : row) {
                if (v > 0) {
                    total += v;
                }
            }
            total++;
        }
    }
}
