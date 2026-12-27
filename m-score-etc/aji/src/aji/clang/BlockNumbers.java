package aji.clang;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The numbers of blocks in the names that the Microsoft compiler gives. A lambda or a static
 * object inside a function is named after the block that holds it, as in {@code x@?1??f@@}, so a
 * new pair of braces changes the names of all that follow.
 */
final class BlockNumbers {

    /** A digit stands for the number after it; a larger number has the digits A to P. */
    private static final Pattern NUMBER = Pattern.compile("\\?([0-9]|[A-P]+@)(?=\\?\\?)");

    private BlockNumbers() {
    }

    /**
     * Each name without its block numbers. Names that then are equal get their rank by those
     * numbers instead, so that different names stay different.
     */
    static Map<String, String> without(Collection<String> names) {
        Map<String, List<String>> groups = new TreeMap<>();

        for (String name : new TreeSet<>(names)) {
            groups.computeIfAbsent(NUMBER.matcher(name).replaceAll("?#"),
                    k -> new ArrayList<>()).add(name);
        }

        Map<String, String> out = new HashMap<>();

        groups.forEach((plain, group) -> {
            group.sort(Comparator.comparing(BlockNumbers::numbers));
            for (int k = 0; k < group.size(); k++) {
                out.put(group.get(k), plain + "#" + k);
            }
        });

        return out;
    }

    /** The numbers of a name, written so that their order is that of the texts. */
    private static String numbers(String name) {
        StringBuilder b = new StringBuilder();

        for (Matcher m = NUMBER.matcher(name); m.find(); ) {
            b.append(String.format("%010d ", value(m.group(1))));
        }

        return b.toString();
    }

    private static long value(String digits) {
        if (Character.isDigit(digits.charAt(0))) {
            return digits.charAt(0) - '0' + 1;
        }

        return digits.chars().limit(digits.length() - 1).asLongStream()
                .reduce(0, (sum, c) -> 16 * sum + c - 'A');
    }
}
