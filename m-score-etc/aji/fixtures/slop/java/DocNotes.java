package demo.slop;

/** The unit. */
class Unit {

    private String name;
    private int strength;

    /**
     * Gets the name.
     *
     * @return the name
     */
    String getName() {
        return name;
    }

    /**
     * Sets the strength, which must not be negative.
     *
     * @param strength the strength
     */
    void setStrength(int strength) {
        this.strength = strength;
    }

    /**
     * Moves the unit.
     *
     * @param hex the hex
     * @param turns the number of turns the move takes
     */
    void move(int hex, int turns) { // no body: only the signature matters here
    }

    /**
     * The strength after a loss, never below 1.
     * @param loss
     * @return
     */
    int after(int loss) {
        return Math.max(1, strength - loss);
    }
}
