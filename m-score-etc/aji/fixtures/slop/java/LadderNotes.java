package fixtures.slop;

/**
 * Fixture for rule 18: a ladder of comparisons with constants, a ladder of type tests, and
 * the ladders that must be left alone.
 */
class LadderNotes {

    static final int OPEN = 1;
    static final int SHUT = 2;
    static final int AJAR = 3;
    static final int LOCKED = 4;

    String name(int state) {
        if (state == OPEN) {
            return "open";
        } else if (state == SHUT || state == LOCKED) {
            return "shut";
        } else if (AJAR == state) {
            return "ajar";
        } else if (state == 9) {
            return "broken";
        } else {
            return "unknown";
        }
    }

    double area(Object shape) {
        if (shape instanceof Circle) {
            return 3.0;
        }
        if (shape instanceof Square s) {
            return s.side * s.side;
        }
        if (shape instanceof Strip) {
            return 0.0;
        }
        if (shape instanceof Dot) {
            return 0.0;
        }
        return -1.0;
    }

    String word(String key) {
        if (key.equals("a")) {
            return "alpha";
        } else if ("b".equals(key)) {
            return "beta";
        } else if (key.equals("c")) {
            return "gamma";
        } else if (key.equals("d")) {
            return "delta";
        }
        return key;
    }

    String three(int state) {
        if (state == OPEN) {
            return "open";
        } else if (state == SHUT) {
            return "shut";
        } else if (state == AJAR) {
            return "ajar";
        }
        return "unknown";
    }

    String mixed(int state, int other) {
        if (state == OPEN) {
            return "open";
        } else if (other == SHUT) {
            return "shut";
        } else if (state == AJAR) {
            return "ajar";
        } else if (state > LOCKED) {
            return "locked";
        }
        return "unknown";
    }

    static class Circle { }
    static class Square { double side; }
    static class Strip { }
    static class Dot { }
}
