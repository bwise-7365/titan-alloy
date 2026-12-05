package demo.slop;

import java.util.List;

class BlankNotes {

    int total(List<Integer> values) {
        int sum = 0;
        int count = 0;
        for (int v : values) {
            sum += v;
            count++;
        }
        // The mean, rounded down.
        int mean = count == 0 ? 0 : sum / count;
        return Math.max(mean, 0);
    }

    int plain(int a) {
        int b = a + 1;
        int c = b + 2;
        int d = c + 3;
        int e = d + 4;
        int f = e + 5;
        return e + f;
    }

    int spaced(int a) {
        int b = a + 1;
        int c = b + 2;

        int d = c + 3;
        int e = d + 4;
        int f = e + 5;
        return e + f;
    }

    int small(int a) {
        int b = a + 1;
        return b * b;
    }
}
