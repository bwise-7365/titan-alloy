package aji.measure;

import aji.model.FileNode;
import aji.model.SystemModel;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * How files are grouped for the measures that work on groups: by folder (the parent
 * directory, which for Java is the package); by component (the path up to the first folder
 * named {@code include}, {@code src}, {@code source}, {@code test} or {@code tests}, or
 * failing those {@code gui}, which is the unit a C++ tree is laid out in); by the first
 * segment of the path; or by the declared layer. The default is the folder for Java and the
 * component for C++.
 */
public enum Grouping {
    FOLDER, COMPONENT, TOP, LAYER;

    private static final Set<String> LAYOUT_FOLDERS =
            Set.of("include", "src", "source", "test", "tests");

    public static Grouping parse(String s) {
        try {
            return valueOf(s.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException("--group takes folder, component, top or layer");
        }
    }

    /** The default for a language: the folder for Java, the component for C++. */
    public static Grouping defaultFor(boolean cpp) {
        return cpp ? COMPONENT : FOLDER;
    }

    /** The group of every file, in the order of the model's files. */
    public Map<String, String> of(SystemModel model) {
        Map<String, String> groups = new LinkedHashMap<>();
        for (FileNode f : model.files()) {
            groups.put(f.id(), groupOf(f));
        }
        return groups;
    }

    private String groupOf(FileNode f) {
        String id = f.id();
        return switch (this) {
            case FOLDER -> {
                int slash = id.lastIndexOf('/');
                yield slash < 0 ? "(root)" : id.substring(0, slash);
            }
            case COMPONENT -> {
                String[] parts = id.split("/");
                int end = parts.length - 1;   // The folders are parts[0 .. end-1]
                int cut = end;
                for (int k = 0; k < end; k++) {
                    if (LAYOUT_FOLDERS.contains(parts[k].toLowerCase(Locale.ROOT))) {
                        cut = k;
                        break;
                    }
                }
                // A folder named gui is a layout folder only when no include or src folder
                // follows it: facilities/gui/src/x.cpp is the component facilities/gui, while
                // apps/fleet/gui/x.cpp belongs to apps/fleet.
                if (cut == end) {
                    for (int k = 0; k < end; k++) {
                        if (parts[k].equalsIgnoreCase("gui")) {
                            cut = k;
                            break;
                        }
                    }
                }
                String g = String.join("/", Arrays.copyOfRange(parts, 0, cut));
                yield g.isEmpty() ? "(root)" : g;
            }
            case TOP -> {
                int slash = id.indexOf('/');
                yield slash < 0 ? "(root)" : id.substring(0, slash);
            }
            case LAYER -> "layer " + f.layer();
        };
    }

    public String label() {
        return switch (this) {
            case FOLDER -> "folders";
            case COMPONENT -> "components: the path above include, src, gui or tests";
            case TOP -> "top-level folders";
            case LAYER -> "declared layers";
        };
    }
}
