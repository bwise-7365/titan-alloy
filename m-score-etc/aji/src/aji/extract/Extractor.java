package aji.extract;

import aji.deps.CppDeps;
import aji.deps.Found;
import aji.deps.JavaDeps;
import aji.deps.SourceUnit;
import aji.lex.Lexer;
import aji.model.Dep;
import aji.model.FileNode;
import aji.model.SystemModel;
import aji.shape.Corpus;
import aji.shape.SourceFile;
import aji.spec.Glob;
import aji.spec.Language;
import aji.spec.LayerRule;
import aji.spec.ProjectSpec;
import aji.spec.Settings;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Turns a {@link ProjectSpec} into a {@link SystemModel}: finds the source files, applies the
 * exclusions and the declared layers, and extracts the dependencies. When no layers are
 * declared (or the caller asks to ignore them), the files are left unassigned, and the caller
 * derives layers from the dependencies. Reading the source files is its only side effect.
 */
public final class Extractor {

    private Extractor() {
    }

    /**
     * The extracted model and how it was made.
     *
     * @param model       files, layers (or none) and dependencies
     * @param layering    "declared", or "none" when the files have no layers yet
     * @param unlayered   files dropped because no declared layer matched them
     * @param notes       remarks from dependency extraction
     * @param sources     the text of every file of the model, for the findings
     * @param testSources the text of every test file
     */
    public record Extraction(SystemModel model, String layering, List<String> unlayered,
                             List<String> notes, List<SourceUnit> sources,
                             List<SourceUnit> testSources) {
    }

    /**
     * The text of the project as the findings read it. Building it lexes every file again and
     * finds its units, so it is asked for only when the findings are wanted.
     */
    public static Corpus corpus(ProjectSpec spec, Extraction x) {
        Lexer.Dialect dialect = spec.language().dialect();
        Settings set = spec.settings();
        List<SourceFile> files = new ArrayList<>();

        for (SourceUnit u : x.sources()) {
            files.add(SourceFile.of(u.path(), u.text(), dialect, false, set.isGenerated(u.path()),
                    set.isVendored(u.path()), set.isEntry(u.path())));
        }

        for (SourceUnit u : x.testSources()) {
            files.add(SourceFile.of(u.path(), u.text(), dialect, true, set.isGenerated(u.path()),
                    set.isVendored(u.path()), set.isEntry(u.path())));
        }

        return new Corpus(dialect, files);
    }

    /**
     * @param derive when true, leave the files without layers even if the project declares
     *               layers; the declared layers then serve only to select the files
     */
    public static Extraction run(ProjectSpec spec, boolean derive) throws IOException {
        List<String> paths = listSources(spec);
        Map<String, Integer> declared = new HashMap<>();
        List<String> unlayered = new ArrayList<>();
        List<String> kept = new ArrayList<>();

        for (String p : paths) {
            if (spec.isTest(p)) {
                continue;   // Read below, with the other tests
            }
            if (!spec.declaresLayers()) {
                kept.add(p);
                continue;
            }
            LayerRule rule = spec.layers().stream().filter(r -> r.matches(p)).findFirst()
                    .orElse(null);
            // With declared layers a file outside all of them is left out of the score and listed.
            if (rule == null) {
                unlayered.add(p);
            } else {
                declared.put(p, rule.layer());
                kept.add(p);
            }
        }

        List<SourceUnit> units = new ArrayList<>();

        for (String p : kept) {
            units.add(new SourceUnit(p, read(spec.root().resolve(p))));
        }

        Found found;

        if (spec.language() == Language.JAVA) {
            found = JavaDeps.find(units);
        } else {
            found = CppDeps.find(units, spec.includeDirs());
        }

        // Derived layers need the dependencies first, so the files stay unassigned until the caller
        // has them.
        boolean useDeclared = spec.declaresLayers() && !derive;
        List<FileNode> nodes = new ArrayList<>();

        for (String p : kept) {
            nodes.add(new FileNode(p, useDeclared ? declared.get(p) : FileNode.UNASSIGNED));
        }

        SystemModel model = new SystemModel(spec.name(), nodes, found.deps(),
                useDeclared ? layerNames(spec) : Map.of());
        List<String> notes = new ArrayList<>(found.notes());
        List<SourceUnit> testUnits = new ArrayList<>();

        if (spec.declaresTests()) {
            model = withTests(spec, model, units, notes, testUnits);
        }

        return new Extraction(model, useDeclared ? "declared" : "none", unlayered, notes, units,
                testUnits);
    }

    /**
     * Reads the test files and finds their dependencies on the production files. The tests are
     * resolved together with the production units, so that a test's reference resolves as it
     * would in the build; the production dependencies themselves are the ones found without
     * the tests, so that a test file never changes them.
     */
    private static SystemModel withTests(ProjectSpec spec, SystemModel model,
                                         List<SourceUnit> production, List<String> notes,
                                         List<SourceUnit> testUnits) throws IOException {
        List<String> testPaths = listTests(spec);

        if (testPaths.isEmpty()) {
            notes.add("no file matches the <tests> patterns");
            return model;
        }

        Set<String> tests = new LinkedHashSet<>(testPaths);
        List<SourceUnit> all = new ArrayList<>(production);

        for (String p : testPaths) {
            testUnits.add(new SourceUnit(p, read(spec.root().resolve(p))));
        }

        all.addAll(testUnits);
        Found found;

        if (spec.language() == Language.JAVA) {
            found = JavaDeps.find(all);
        } else {
            found = CppDeps.find(all, spec.includeDirs());
        }

        Set<String> productionIds = new HashSet<>();
        production.forEach(u -> productionIds.add(u.path()));
        Set<Dep> testDeps = new LinkedHashSet<>();

        for (Dep d : found.deps()) {
            if (tests.contains(d.from()) && productionIds.contains(d.to())) {
                testDeps.add(d);
            }
        }

        return model.withTests(new ArrayList<>(tests), testDeps);
    }

    /**
     * Relative paths of the test files: those under the source directories that match a
     * {@code <tests>} pattern. Only the default exclusions apply to them, so that a project
     * may exclude its test folder from the score and still name it as tests.
     */
    static List<String> listTests(ProjectSpec spec) throws IOException {
        if (!spec.declaresTests()) {
            return List.of();
        }

        ProjectSpec testsOnly = new ProjectSpec(spec.name(), spec.root(), spec.language(),
                spec.sourceDirs(), spec.includeDirs(), List.of(), spec.defaultExcludes(),
                spec.tests(), List.of());
        List<String> tests = new ArrayList<>();

        for (String p : listSources(testsOnly)) {
            if (spec.isTest(p)) {
                tests.add(p);
            }
        }

        return tests;
    }

    /** Relative paths (forward slashes, sorted) of the source files that are not excluded. */
    static List<String> listSources(ProjectSpec spec) throws IOException {
        Path root = spec.root().toAbsolutePath().normalize();
        if (!Files.isDirectory(root)) {
            throw new IOException("project root is not a directory: " + root);
        }
        List<Glob> excludes = spec.allExcludes();
        List<Path> starts = new ArrayList<>();
        if (spec.sourceDirs().isEmpty()) {
            starts.add(root);
        } else {
            for (String d : spec.sourceDirs()) {
                starts.add(root.resolve(d).normalize());
            }
        }
        // A sorted set, since two source folders may overlap and the order of the files must not
        // depend on the disk.
        TreeSet<String> found = new TreeSet<>();
        for (Path start : starts) {
            if (!Files.isDirectory(start)) {
                throw new IOException("source directory not found: " + start);
            }
            Files.walkFileTree(start, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                    String rel = relative(root, dir);
                    if (!rel.isEmpty() && excluded(excludes, rel + "/")) {
                        return FileVisitResult.SKIP_SUBTREE;
                    }
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                    String rel = relative(root, file);
                    if (attrs.isRegularFile() && spec.language().accepts(file.getFileName()
                            .toString())
                            && !excluded(excludes, rel)) {
                        found.add(rel);
                    }
                    return FileVisitResult.CONTINUE;
                }
            });
        }
        return new ArrayList<>(found);
    }

    private static boolean excluded(List<Glob> excludes, String rel) {
        return excludes.stream().anyMatch(g -> g.matches(rel));
    }

    private static String relative(Path root, Path p) {
        return root.relativize(p.toAbsolutePath().normalize()).toString().replace('\\', '/');
    }

    private static String read(Path p) throws IOException {
        String s = new String(Files.readAllBytes(p), StandardCharsets.UTF_8);
        return s.startsWith("﻿") ? s.substring(1) : s;
    }

    private static Map<Integer, String> layerNames(ProjectSpec spec) {
        Map<Integer, String> names = new TreeMap<>();

        for (LayerRule r : spec.layers()) {
            if (!r.name().isBlank()) {
                names.merge(r.layer(), r.name(), (a, b) -> a.equals(b) ? a : a + ", " + b);
            }
        }

        return names;
    }
}
