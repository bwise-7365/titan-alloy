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

    void scale(List<int[]> rows, int mode, boolean on, boolean ready) {
        if (rows != null && !rows.isEmpty()) {
            total = 0;
            if ((mode == 2) || (mode > 7)) {
                for (int[] row : rows) {
                    for (int v : row) {
                        total += v;
                    }
                }
                total++;
            }
        }
    }

    void gate(List<int[]> rows, int mode, boolean on, boolean ready) {
        if (!(on && ready)) {
            total = 2;
            if (on && ready || mode < 0) {
                for (int[] row : rows) {
                    for (int v : row) {
                        total += v;
                    }
                }
                total++;
            }
        }
    }

    void mask(List<int[]> rows, int flags) {
        if (rows.size() == flags >> 1) {
            total = 0;
            if ((flags & 4) != 0 || !ready(rows, flags) || rows instanceof java.util.ArrayList) {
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

    private boolean ready(List<int[]> rows, int flags) {
        return rows.size() > flags;
    }
}
