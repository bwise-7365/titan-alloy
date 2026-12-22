package aji.measure;

import aji.model.Dep;
import aji.model.FileNode;
import aji.model.SystemModel;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Which production files the tests reach: a file is reached when a test depends on it
 * directly, or on a file that reaches it through production dependencies.
 *
 * <p>In C++ a test includes headers, and sources are linked rather than included, so the
 * share is taken over the headers alone (by extension: {@code .h .hpp .hh .hxx .inl .ipp}) and
 * the report says so. In Java every file counts.
 *
 * @param tests       the number of test files read
 * @param headersOnly whether only headers count
 * @param countable   the files that count
 * @param reached     those among them that a test reaches
 * @param byLayer     the two counts per layer, in layer order
 * @param byFolder    the folders with unreached files, most unreached first
 * @param wanted      unreached files that the most other files depend on, most first
 */
public record TestReach(int tests, boolean headersOnly, int countable, int reached,
                        List<LayerShare> byLayer, List<FolderShare> byFolder, List<Wanted> wanted) {

    public static final int LISTED = 10;
    private static final Set<String> HEADER_EXTENSIONS =
            Set.of("h", "hpp", "hh", "hxx", "inl", "ipp");
    private static final Set<String> CPP_SOURCE_EXTENSIONS = Set.of("cpp", "cc", "cxx", "c");

    public TestReach {
        byLayer = List.copyOf(byLayer);
        byFolder = List.copyOf(byFolder);
        wanted = List.copyOf(wanted);
    }

    public record LayerShare(int layer, int countable, int reached) {
    }

    public record FolderShare(String folder, int countable, int unreached) {
    }

    /** An unreached file and the number of files that depend on it. */
    public record Wanted(String file, int users) {
    }

    /** The share of countable files reached, or NaN when nothing counts. */
    public double grade() {
        return countable == 0 ? Double.NaN : (double) reached / countable;
    }

    /** True when the model looks like C++: some file has a C++ source extension. */
    public static boolean looksLikeCpp(SystemModel m) {
        return m.files().stream().anyMatch(f -> CPP_SOURCE_EXTENSIONS.contains(extension(f.id())));
    }

    static String extension(String id) {
        int dot = id.lastIndexOf('.');
        int slash = id.lastIndexOf('/');
        return dot > slash ? id.substring(dot + 1).toLowerCase(Locale.ROOT) : "";
    }

    public static TestReach of(SystemModel m, boolean headersOnly) {
        return of(m, headersOnly, true);
    }

    public static TestReach grade(SystemModel m, boolean headersOnly) {
        return of(m, headersOnly, false);
    }

    private static TestReach of(SystemModel model, boolean headersOnly, boolean full) {
        Map<String, List<String>> out = new HashMap<>();
        Map<String, Integer> users = new HashMap<>();

        for (Dep d : model.deps()) {
            out.computeIfAbsent(d.from(), k -> new ArrayList<>()).add(d.to());
            users.merge(d.to(), 1, Integer::sum);
        }

        Set<String> reached = new HashSet<>();
        Deque<String> queue = new ArrayDeque<>();

        // The search starts from what the tests name and follows the dependencies of the production
        // files.
        for (Dep d : model.testDeps()) {
            if (reached.add(d.to())) {
                queue.add(d.to());
            }
        }

        while (!queue.isEmpty()) {
            for (String b : out.getOrDefault(queue.poll(), List.of())) {
                if (reached.add(b)) {
                    queue.add(b);
                }
            }
        }

        int countable = 0;
        int hit = 0;
        Map<Integer, int[]> layers = new TreeMap<>();
        Map<String, int[]> folders = new TreeMap<>();
        List<Wanted> wanted = new ArrayList<>();

        for (FileNode f : model.files()) {
            if (headersOnly && !HEADER_EXTENSIONS.contains(extension(f.id()))) {
                continue;
            }
            boolean r = reached.contains(f.id());
            countable++;
            int[] l = layers.computeIfAbsent(f.layer(), k -> new int[2]);
            int[] d = folders.computeIfAbsent(folderOf(f.id()), k -> new int[2]);
            l[0]++;
            d[0]++;
            if (r) {
                hit++;
                l[1]++;
            } else {
                d[1]++;
                wanted.add(new Wanted(f.id(), users.getOrDefault(f.id(), 0)));
            }
        }

        if (!full) {
            return new TestReach(model.tests().size(), headersOnly, countable, hit, List.of(),
                    List.of(), List.of());
        }

        List<LayerShare> byLayer = new ArrayList<>();
        layers.forEach((layer, c) -> byLayer.add(new LayerShare(layer, c[0], c[1])));
        List<FolderShare> byFolder = new ArrayList<>();
        folders.forEach((folder, c) -> {
            if (c[1] > 0) {
                byFolder.add(new FolderShare(folder, c[0], c[1]));
            }
        });
        byFolder.sort(Comparator.comparingInt((FolderShare f) -> -f.unreached())
                .thenComparing(FolderShare::folder));
        wanted.sort(Comparator.comparingInt((Wanted w) -> -w.users()).thenComparing(Wanted::file));
        return new TestReach(model.tests().size(), headersOnly, countable, hit, byLayer, byFolder,
                wanted.subList(0, Math.min(LISTED, wanted.size())));
    }

    static String folderOf(String id) {
        int slash = id.lastIndexOf('/');
        return slash < 0 ? "(root)" : id.substring(0, slash);
    }

    /** A test for each folder none of whose countable files is reached, largest first. */
    public List<Move> moves() {
        List<Move> moves = new ArrayList<>();

        for (FolderShare f : byFolder) {
            if (f.unreached() == f.countable()) {
                moves.add(new Move(Move.Kind.TEST, f.folder() + "/", "", "tests",
                        "no test reaches any of its " + f.countable()
                                + (f.countable() == 1 ? " file" : " files")));
            }
        }

        return moves;
    }
}
