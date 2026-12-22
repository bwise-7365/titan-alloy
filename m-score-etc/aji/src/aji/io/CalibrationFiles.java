package aji.io;

import aji.slop.grades.Calibration;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Reads the table that a run wrote as calibration.csv, so that the weights measured on one
 * project can be used for the estimate of another.
 */
public final class CalibrationFiles {

    private CalibrationFiles() {
    }

    static final String HEADER = "rule,in_ai_lines,in_person_lines,in_other_lines,"
            + "per_1000_ai_lines,per_1000_person_lines,weight";

    /**
     * @throws IOException when the file is no such table or a number in it is none
     */
    public static Calibration read(Path file) throws IOException {
        List<String> rows = Files.readAllLines(file, StandardCharsets.UTF_8);

        if (rows.isEmpty() || !rows.get(0).strip().equals(HEADER)) {
            throw new IOException(file + ": not a calibration table written by aji");
        }

        long[] lines = new long[3];
        List<Calibration.Row> out = new ArrayList<>();

        try {
            for (String row : rows.subList(1, rows.size())) {
                if (row.isBlank()) {
                    continue;
                }
                String[] cells = row.strip().split(",", -1);
                if (cells.length != 7) {
                    throw new IOException(file + ": a row has " + cells.length + " cells, not 7");
                }
                if (cells[0].startsWith("(")) {             // The row of the line counts
                    for (int k = 0; k < 3; k++) {
                        lines[k] = Long.parseLong(cells[k + 1]);
                    }
                    continue;
                }
                out.add(new Calibration.Row(cells[0], Integer.parseInt(cells[1]),
                        Integer.parseInt(cells[2]), Integer.parseInt(cells[3]), rate(cells[4]),
                        rate(cells[5]), Double.parseDouble(cells[6])));
            }
        } catch (NumberFormatException ex) {
            throw new IOException(file + ": a number in the table is none: " + ex.getMessage());
        }

        return new Calibration(lines[0], lines[1], lines[2], out, file.toString());
    }

    private static double rate(String cell) {
        return cell.isEmpty() ? Double.NaN : Double.parseDouble(cell);
    }
}
