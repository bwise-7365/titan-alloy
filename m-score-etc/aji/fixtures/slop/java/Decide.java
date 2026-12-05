package demo;

import java.util.List;
import java.util.Map;

class Decide {

    int grade(int score, List<? extends Number> extra, Map<String, ?> notes) {
        int g = 0;
        List<?> copy = extra;
        if (score > 90 && extra != null) {
            g = 4;
        } else if (score > 80 || notes.isEmpty()) {
            g = 3;
        } else {
            g = score > 50 ? 2 : 1;
        }
        for (Number n : extra) {
            while (g < 10) {
                g += n.intValue();
            }
        }
        do {
            g--;
        } while (g > 5);
        switch (g) {
            case 1:
            case 2:
                g = 0;
                break;
            default:
                g = 1;
        }
        try {
            notes.clear();
        } catch (UnsupportedOperationException ex) {
            g = -1;
        } finally {
            g++;
        }
        return g;
    }

    boolean plain(int a) { return a > 0; }
}
