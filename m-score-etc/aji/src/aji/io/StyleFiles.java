package aji.io;

import aji.style.Feature;
import aji.style.Profile;
import aji.style.Tally;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Writes and reads a style profile as a table: a few rows that say where the code came from,
 * then one row for each feature with its two counts. The file holds counts alone and no
 * source text.
 */
public final class StyleFiles {

    private StyleFiles() {
    }

    static final String FIRST_ROW = "aji-profile,1";
    static final String HEADER = "feature,hits,base";

    /** What stands before the identifier of a rule in the rows of the rules. */
    static final String RULE = "rule:";

    public static String profileCsv(Profile profile) {
        StringBuilder b = new StringBuilder();
        b.append(FIRST_ROW).append('\n');
        b.append("project,").append(profile.project().replace(',', ' ')).append('\n');
        b.append("language,").append(profile.language()).append('\n');
        b.append("as_of,").append(profile.asOf()).append('\n');
        b.append("revision,").append(profile.revision()).append('\n');
        b.append("files,").append(profile.files()).append('\n');
        b.append("lines,").append(profile.lines()).append('\n');
        b.append(HEADER).append('\n');

        for (Feature f : Feature.values()) {
            b.append(f.id()).append(',').append(number(profile.tally().hits(f))).append(',')
                    .append(number(profile.tally().base(f))).append('\n');
        }

        profile.rules().forEach((rule, c) -> b.append(RULE).append(rule).append(',')
                .append(number(c[0])).append(',').append(number(c[1])).append('\n'));
        return b.toString();
    }

    /**
     * @throws IOException when the file is no profile, or names a feature this aji does not
     *                     know, or a count is no number
     */
    public static Profile readProfile(Path file) throws IOException {
        List<String> rows = Files.readAllLines(file, StandardCharsets.UTF_8);

        if (rows.isEmpty() || !rows.get(0).strip().equals(FIRST_ROW)) {
            throw new IOException(file + ": not a profile written by aji");
        }

        Map<String, String> about = new HashMap<>();
        Tally tally = new Tally();
        Map<String, double[]> rules = new LinkedHashMap<>();
        boolean counts = false;

        for (String row : rows.subList(1, rows.size())) {
            if (row.isBlank()) {
                continue;
            }
            String[] cells = row.strip().split(",", -1);
            // The table has two parts: rows that say what was read, then a header and the counts.
            if (!counts) {
                counts = row.strip().equals(HEADER);
                if (!counts && cells.length >= 2) {
                    about.put(cells[0], cells[1]);
                }
                continue;
            }
            Feature feature = cells.length == 3 ? Feature.of(cells[0]) : null;
            boolean rule = cells.length == 3 && cells[0].startsWith(RULE);
            if (feature == null && !rule) {
                throw new IOException(file + ": no feature is called " + cells[0]);
            }
            try {
                if (rule) {
                    rules.put(cells[0].substring(RULE.length()), new double[] {
                            Double.parseDouble(cells[1]), Double.parseDouble(cells[2])});
                    continue;
                }
                tally.add(feature, Double.parseDouble(cells[1]), Double.parseDouble(cells[2]));
            } catch (NumberFormatException ex) {
                throw new IOException(file + ": a count of " + cells[0] + " is no number");
            }
        }

        try {
            return new Profile(about.getOrDefault("project", "?"),
                    about.getOrDefault("language", "?"), about.getOrDefault("as_of", "now"),
                    about.getOrDefault("revision", ""),
                    Integer.parseInt(about.getOrDefault("files", "0")),
                    Long.parseLong(about.getOrDefault("lines", "0")), tally, rules);
        } catch (NumberFormatException ex) {
            throw new IOException(file + ": the number of files or of lines is no number");
        }
    }

    static String number(double v) {
        if (v == Math.rint(v)) {
            return String.format(Locale.ROOT, "%.0f", v);
        }

        return String.format(Locale.ROOT, "%.6f", v);
    }
}
