package fixtures.slop;

/** Fixture for rule 28: bodies without braces, and the bodies that must be left alone. */
class BraceNotes {

    int sign(int a) {
        if (a > 0) return 1;
        else if (a < 0) return -1;
        else return 0;
    }

    int sum(int[] values) {
        int total = 0;
        for (int v : values)
            if (v > 0)
                total += v; // only the positive ones
            else
                total -= v;
        return total;
    }

    int settle(int n) {
        while (n > 100) n /= 2;
        do n++; while (n < 10);
        while (step(n));
        return n;
    }

    int first(int[] values) {
        for (int v : values) {
            if (v < 0) continue;
            if (v > 9) break;
            return v;
        }
        return 0;
    }

    int kept(int a) {
        if (a > 0) {
            return 1;
        } else if (a < 0) {
            return -1;
        }
        for (int i = 0; i < a; i++) {
            a--;
        }
        return 0;
    }

    boolean step(int n) {
        return n < 0;
    }
}
