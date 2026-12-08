package notes;

import java.util.HashMap;
import java.util.Map;

/** Counts words. Holds what the rule on names written with their outer class must find. */
class OuterNotes {

    static final int WIDTH = 3;

    private final Map<String, Integer> counts = new HashMap<>();

    Map.Entry<String, Integer> first() {
        for (Map.Entry<String, Integer> e : counts.entrySet()) {
            return e;
        }
        return null;
    }

    int total() {
        int sum = 0;
        for (Map.Entry<String, Integer> e : counts.entrySet()) {
            sum += e.getValue();
        }
        return sum;
    }

    String longest() {
        Map.Entry<String, Integer> best = null;
        for (Map.Entry<String, Integer> e : counts.entrySet()) {
            if (best == null || e.getKey().length() > best.getKey().length()) {
                best = e;
            }
        }
        return best == null ? "" : best.getKey();
    }

    boolean has(Map.Entry<String, Integer> e) {
        return counts.containsKey(e.getKey());
    }

    int wide() {
        int two = OuterNotes.WIDTH + OuterNotes.WIDTH;
        int four = two + OuterNotes.WIDTH + OuterNotes.WIDTH;
        return four + OuterNotes.WIDTH + OuterNotes.WIDTH;
    }

    boolean idle(Thread a, Thread b) {
        Thread.State waiting = Thread.State.WAITING;
        Thread.State made = Thread.State.NEW;
        return a.getState() == waiting && b.getState() == made
                && Thread.State.valueOf("NEW") == made;
    }

    double most() {
        return Double.MAX_VALUE + Double.MAX_VALUE + Double.MAX_VALUE + Double.MAX_VALUE
                + Double.MAX_VALUE + Double.MAX_VALUE;
    }
}
