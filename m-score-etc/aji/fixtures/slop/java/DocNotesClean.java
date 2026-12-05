package demo.slop;

/** A counter on the map, with its strength in steps. */
class DocNotesClean {

    /** 9.62, 9.63. */
    int steps() {
        return 2;
    }

    /** The year of {@code turn}: turns 1 to 4 are 1941. */
    int yearOf(int turn) {
        return 1941 + (turn + 1) / 6;
    }

    /**
     * {@inheritDoc}
     */
    public String toString() {
        return "x";
    }

    /**
     * @param lt Time
     * @throws IllegalStateException when the clock runs backwards
     */
    void setLast(double lt) { // no body: only the signature matters here
    }

    // Gets the name.
    String getName() {
        return "";
    }

    /** Gets the title. */

    String title() {
        return "";
    }
}
