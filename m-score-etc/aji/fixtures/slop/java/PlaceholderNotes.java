package demo.slop;

class PlaceholderNotes {

    // TODO: read the rates from a file
    private double rate = 0.07;

    double tax(double amount) {
        // For now the rate is flat.
        return amount * rate;
    }

    /**
     * Rounds an amount. In a real implementation this would
     * follow the rules of the tax office.
     */
    double round(double amount) {
        return Math.rint(amount * 100) / 100; // FIXME rounds half to even
    }

    double discount(double amount) {
        // This is a placeholder until the price list arrives.
        return amount;
    }
}
