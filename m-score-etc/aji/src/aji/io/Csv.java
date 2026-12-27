package aji.io;

import java.util.Locale;

/** The cells and rows that the tables of a run have in common. */
final class Csv {

    private Csv() {
    }

    /** A text as one cell, in quotation marks. */
    static String cell(String s) {
        return "\"" + s.replace("\"", "\"\"") + "\"";
    }

    /** A number with nine decimals; an empty cell where there is none. */
    static String number(double v) {
        return number(v, 9);
    }

    /** A number with some decimals; an empty cell where there is none. */
    static String number(double v, int decimals) {
        return Double.isNaN(v) ? "" : String.format(Locale.ROOT, "%." + decimals + "f", v);
    }

    /** One row of measures.csv: the name, the grade and the detail. */
    static String grade(String name, double v, String detail) {
        return name + "," + number(v) + "," + cell(detail) + "\n";
    }
}
