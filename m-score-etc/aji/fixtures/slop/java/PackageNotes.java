package notes;

import java.util.List;

/** Keeps names. Holds what the rule on types written with their package must find. */
class PackageNotes {

    private final java.util.Set<String> seen = new java.util.TreeSet<>();
    private final List<String> names = new java.util.ArrayList<>();
    private final java.util.List<String> more = new java.util.ArrayList<>();
    private java.awt.List shown;
    private java.sql.Date day;
    private java.util.Date hour;

    int size() {
        return seen.size() + names.size() + more.size();
    }

    boolean dated() {
        return shown != null && day != null && hour != null;
    }

    java.util.Map.Entry<String, Integer> none() {
        return null;
    }
}
