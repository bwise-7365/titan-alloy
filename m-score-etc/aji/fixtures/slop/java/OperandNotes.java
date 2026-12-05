package demo.slop;

import java.util.List;

class OperandNotes {

    boolean inside(int x, int lo, int hi, List<Integer> v) {
        if (x >= lo && x <= hi) {
            return true;
        }
        boolean odd = x % 2 == 1 || v.isEmpty();
        boolean big = (x > 100) && (lo < 0);
        return odd && big || v.stream().anyMatch(n -> n > hi && n != x);
    }

    boolean typed(Object o, List<String> names) {
        return o instanceof String && names.size() < 3;
    }
}
