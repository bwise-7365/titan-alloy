package demo.slop;

import java.util.ArrayList;
import java.util.List;

class GuardNotes {

    int afterNew() {
        List<String> names = new ArrayList<>();
        if (names != null) {
            names.add("a");
        }
        return names.size();
    }

    int loop(List<String> names) {
        int n = 0;
        if (!names.isEmpty()) {
            for (String s : names) {
                n += s.length();
            }
        }
        return n;
    }

    String cast(String text) {
        String copy = (String) text;
        return copy;
    }

    int direct(int a) {
        int twice = a * 2;
        return twice;
    }
}
