package aji.diagnose;

import aji.diagnose.Diagnosis.Count;
import aji.diagnose.Diagnosis.Crossings;
import aji.diagnose.Diagnosis.Cycle;
import aji.diagnose.Diagnosis.Finest;
import aji.diagnose.Diagnosis.Link;
import aji.diagnose.Diagnosis.Mutual;
import aji.diagnose.Diagnosis.Part;
import aji.diagnose.Diagnosis.WhatIf;
import aji.graph.Graphs;
import aji.model.Dep;
import aji.model.FileNode;
import aji.model.Module;
import aji.model.Params;
import aji.model.SystemModel;
import aji.score.MScore;
import aji.score.ModuleScore;
import aji.score.Result;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Works out the {@link Diagnosis} of the modules that lose the most points. Every function here is
 * pure.
 */
public final class Explainer {

    /** How many joining files are tried as layers of their own: those that cut off the most. */
    public static final int FILES_TRIED = 5;

    /** How many folders are tried as layers of their own: the largest. */
    public static final int FOLDERS_TRIED = 24;

    private static final double EPS = 1e-12;

    private Explainer() {
    }

    /**
     * Explains the modules that lose the most.
     *
     * @param maxModules how many modules to explain at most
     */
    public static List<Diagnosis> of(Result result, int maxModules) {
        List<ModuleScore> worst = new ArrayList<>();
        Map<String, Integer> rank = new HashMap<>();

        for (ModuleScore ms : result.modules()) {
            if (ms.lost() > EPS) {
                worst.add(ms);
            }
            for (String f : ms.module().files()) {
                rank.put(f, ms.module().layer());
            }
        }

        worst.sort(ModuleScore.BY_LOSS);
        List<Diagnosis> out = new ArrayList<>();

        for (int k = 0; k < worst.size() && k < maxModules; k++) {
            out.add(explain(result, worst.get(k), rank));
        }

        return out;
    }

    private static Diagnosis explain(Result result, ModuleScore ms, Map<String, Integer> rank) {
        Module module = ms.module();
        List<String> files = module.files();
        int n = files.size();
        Map<String, Integer> index = new HashMap<>();
        for (int k = 0; k < n; k++) {
            index.put(files.get(k), k);
        }
        // The dependencies inside the module, and how many each file has in each direction.
        Set<Dep> inside = new LinkedHashSet<>();
        List<int[]> edges = new ArrayList<>();
        int[] uses = new int[n];
        int[] usedBy = new int[n];
        for (Dep d : result.model().deps()) {
            Integer a = index.get(d.from());
            Integer b = index.get(d.to());
            if (a != null && b != null) {
                inside.add(d);
                edges.add(new int[] {a, b});
                uses[a]++;
                usedBy[b]++;
            }
        }
        // Names are paths below the directory that the module's files share.
        List<String> names = new ArrayList<>();
        int prefix = module.directory().length();
        for (String f : files) {
            names.add(f.substring(prefix));
        }

        List<Part> joining = new ArrayList<>();
        List<Part> folders = new ArrayList<>();
        List<Link> links = new ArrayList<>();
        List<WhatIf> whatIfs = new ArrayList<>();
        Finest finest = null;
        if (n >= Diagnosis.MIN_FILES) {
            int[][] without = Graphs.piecesWithoutEach(n, edges);
            for (int k = 0; k < n; k++) {
                if (without[k].length >= 2) {
                    joining.add(new Part(names.get(k), List.of(files.get(k)), uses[k],
                            usedBy[k], boxed(without[k])));
                }
            }
            joining.sort(Comparator.comparingInt((Part p) -> -p.cutOff())
                    .thenComparing(Part::name));
            Map<String, List<String>> groups = module.folders();
            if (groups.size() >= 2) {
                fillFolders(groups, index, edges, folders, links);
            }
            whatIfs = tryWhatIfs(result, module, folders, joining);
            finest = finestLayering(result, module, inside);
        }
        return new Diagnosis(ms, folders, links, joining, whatIfs, findCycles(names, edges),
                finest, findCrossings(result, module, rank, prefix));
    }

    /**
     * Fills in the folders of a module and the dependencies between them.
     *
     * @param groups the module's files by folder
     * @param index  each file's number in the module
     * @param edges  the dependencies inside the module, as pairs of file numbers
     */
    private static void fillFolders(Map<String, List<String>> groups,
                                    Map<String, Integer> index, List<int[]> edges,
                                    List<Part> folders, List<Link> links) {
        int n = index.size();
        List<String> names = new ArrayList<>(groups.keySet());
        int g = names.size();
        int[] groupOf = new int[n];

        for (int k = 0; k < g; k++) {
            for (String f : groups.get(names.get(k))) {
                groupOf[index.get(f)] = k;
            }
        }

        Map<Long, Integer> count = new HashMap<>();
        int[] uses = new int[g];
        int[] usedBy = new int[g];

        for (int[] e : edges) {
            int a = groupOf[e[0]];
            int b = groupOf[e[1]];
            if (a != b) {
                count.merge((long) a * g + b, 1, Integer::sum);
                uses[a]++;
                usedBy[b]++;
            }
        }

        for (Map.Entry<Long, Integer> e : count.entrySet()) {
            int a = (int) (e.getKey() / g);
            int b = (int) (e.getKey() % g);
            links.add(new Link(shown(names.get(a)), shown(names.get(b)), e.getValue()));
        }

        links.sort(Comparator.comparingInt((Link l) -> -l.deps()).thenComparing(Link::from)
                .thenComparing(Link::to));

        for (int k = 0; k < g; k++) {
            boolean[] removed = new boolean[n];
            for (int j = 0; j < n; j++) {
                removed[j] = groupOf[j] == k;
            }
            folders.add(new Part(shown(names.get(k)), groups.get(names.get(k)), uses[k],
                    usedBy[k], boxed(Graphs.pieceSizes(n, edges, removed))));
        }

        folders.sort(Comparator.comparingInt((Part p) -> -p.pieces().size())
                .thenComparingInt(p -> -p.files().size()).thenComparing(Part::name));
    }

    /**
     * Tries folders and joining files as layers of their own: the largest folders first, then
     * the joining files that are not a folder alone. Keeps the changes that raise the score.
     */
    private static List<WhatIf> tryWhatIfs(Result result, Module module, List<Part> folders,
                                           List<Part> joining) {
        List<Part> largest = new ArrayList<>(folders);
        largest.sort((x, y) -> Integer.compare(y.files().size(), x.files().size()));
        List<WhatIf> whatIfs = new ArrayList<>();
        Set<String> alone = new HashSet<>();

        for (Part p : largest.subList(0, Math.min(FOLDERS_TRIED, largest.size()))) {
            if (p.files().size() == 1) {
                alone.add(p.files().get(0));
            }
            if (p.oneWay()) {
                whatIfs.add(whatIf(result, module, p));
            }
        }

        if (folders.size() == 2 && whatIfs.size() == 2) {
            // Two folders are the two halves of one division: keep the better placement.
            whatIfs.remove(whatIfs.get(0).gain() >= whatIfs.get(1).gain() ? 1 : 0);
        }

        for (Part p : joining.subList(0, Math.min(FILES_TRIED, joining.size()))) {
            if (p.oneWay() && !alone.contains(p.files().get(0))) {
                whatIfs.add(whatIf(result, module, p));
            }
        }

        whatIfs.removeIf(w -> w.gain() <= EPS);
        whatIfs.sort(Comparator.comparingDouble((WhatIf w) -> -w.gain())
                .thenComparing(w -> w.part().name()));
        return whatIfs;
    }

    /**
     * Scores the system with one part of a module as a layer of its own. The layer numbers
     * are doubled to make room for the new layer next to the module's layer.
     */
    private static WhatIf whatIf(Result result, Module module, Part part) {
        boolean above = part.uses() == 0;
        int layer = result.declaredLayers().get(module.layer() - 1);
        int itsLayer = above ? 2 * layer - 1 : 2 * layer + 1;
        Set<String> moved = new HashSet<>(part.files());
        Map<String, Integer> layers = new HashMap<>();

        for (FileNode f : result.model().files()) {
            layers.put(f.id(), moved.contains(f.id()) ? itsLayer : 2 * f.layer());
        }

        Result w = rescored(result, layers);
        int[] formed = formed(w, module);
        return new WhatIf(part, above, w.mScore(), w.mScore() - result.mScore(), formed[0],
                formed[1]);
    }

    /**
     * Scores the system with a module's files in layers derived from the dependencies among
     * them. The other layer numbers are multiplied to make room for those layers.
     */
    private static Finest finestLayering(Result result, Module module, Set<Dep> inside) {
        List<FileNode> nodes = new ArrayList<>();

        for (String f : module.files()) {
            nodes.add(new FileNode(f, FileNode.UNASSIGNED));
        }

        Map<String, Integer> own = Graphs.derivedLayers(new SystemModel("module", nodes, inside));
        int depth = 1;

        for (int l : own.values()) {
            depth = Math.max(depth, l);
        }

        // Every other layer keeps its place: each number is spread out so that the new layers fit
        // between.
        int layer = result.declaredLayers().get(module.layer() - 1);
        Map<String, Integer> layers = new HashMap<>();

        for (FileNode f : result.model().files()) {
            Integer within = own.get(f.id());
            layers.put(f.id(), within == null ? f.layer() * depth : layer * depth + within - 1);
        }

        Result w = rescored(result, layers);
        int[] formed = formed(w, module);
        return new Finest(depth, w.mScore(), w.mScore() - result.mScore(), formed[0], formed[1]);
    }

    /** The same files and dependencies scored with other layers. */
    private static Result rescored(Result r, Map<String, Integer> layers) {
        return MScore.evaluate(r.model().withLayers(layers, Map.of()),
                r.params().with(Params.UpwardPolicy.EXCLUDE), r.propagationCost());
    }

    /** How many modules a module's files form in another result, and the largest one's size. */
    private static int[] formed(Result w, Module module) {
        Set<String> inModule = new HashSet<>(module.files());
        int modules = 0;
        int largest = 0;

        for (ModuleScore ms : w.modules()) {
            if (inModule.contains(ms.module().files().get(0))) {
                modules++;
                largest = Math.max(largest, ms.module().size());
            }
        }

        return new int[] {modules, largest};
    }

    /**
     * The dependency cycles of a module: its strongly connected components of two or more
     * files.
     *
     * @param names the module's files, in order
     * @param edges the dependencies inside the module, as pairs of file numbers
     */
    private static List<Cycle> findCycles(List<String> names, List<int[]> edges) {
        int n = names.size();
        int[] degree = new int[n];

        for (int[] e : edges) {
            degree[e[0]]++;
        }

        int[][] out = new int[n][];

        for (int k = 0; k < n; k++) {
            out[k] = new int[degree[k]];
        }

        int[] used = new int[n];
        Set<Long> have = new HashSet<>();

        for (int[] e : edges) {
            out[e[0]][used[e[0]]++] = e[1];
            have.add((long) e[0] * n + e[1]);
        }

        for (int[] row : out) {
            Arrays.sort(row);   // So that the example does not depend on the order of the edges
        }

        int[] comp = Graphs.strongComponents(out);
        Map<Integer, List<Integer>> members = new TreeMap<>();

        for (int k = 0; k < n; k++) {
            members.computeIfAbsent(comp[k], c -> new ArrayList<>()).add(k);
        }

        // Two files that depend on each other directly are named as a pair, since that pair is
        // where to begin.
        Map<Integer, Integer> deps = new HashMap<>();
        Map<Integer, List<Mutual>> mutual = new HashMap<>();

        for (int[] e : edges) {
            if (comp[e[0]] == comp[e[1]]) {
                deps.merge(comp[e[0]], 1, Integer::sum);
                if (e[0] < e[1] && have.contains((long) e[1] * n + e[0])) {
                    mutual.computeIfAbsent(comp[e[0]], c -> new ArrayList<>())
                            .add(new Mutual(names.get(e[0]), names.get(e[1])));
                }
            }
        }

        List<Cycle> cycles = new ArrayList<>();

        for (Map.Entry<Integer, List<Integer>> e : members.entrySet()) {
            if (e.getValue().size() < 2) {
                continue;
            }
            int[] nodes = e.getValue().stream().mapToInt(Integer::intValue).toArray();
            List<Mutual> pairs = mutual.getOrDefault(e.getKey(), new ArrayList<>());
            pairs.sort(Comparator.comparing(Mutual::a).thenComparing(Mutual::b));
            cycles.add(new Cycle(named(names, nodes), deps.get(e.getKey()), pairs,
                    named(names, Graphs.shortestCycle(out, nodes))));
        }

        cycles.sort(Comparator.comparingInt((Cycle c) -> -c.files().size())
                .thenComparing(c -> c.files().get(0)));
        return cycles;
    }

    /**
     * The dependencies on a module from lower layers that the score counts, by file.
     *
     * @param rank   each file's layer rank
     * @param prefix the length of the module's directory, which is left off its files' names
     */
    private static Crossings findCrossings(Result result, Module module, Map<String, Integer> rank,
                                           int prefix) {
        Set<String> inModule = new HashSet<>(module.files());
        boolean all = result.params().lower() == Params.LowerScope.ALL;
        Map<String, Integer> targets = new HashMap<>();
        Map<String, Integer> sources = new HashMap<>();
        int pairs = 0;

        for (Dep d : result.edges().downward()) {
            if (inModule.contains(d.to()) && (all || rank.get(d.from()) == module.layer() + 1)) {
                pairs++;
                targets.merge(d.to().substring(prefix), 1, Integer::sum);
                sources.merge(d.from(), 1, Integer::sum);
            }
        }

        return new Crossings(result.params().cross(), result.params().lower(), pairs,
                counts(targets), counts(sources));
    }

    /** The entries of a map as counts, the largest first; equal counts in the order of names. */
    private static List<Count> counts(Map<String, Integer> byName) {
        List<Count> out = new ArrayList<>();
        byName.forEach((name, deps) -> out.add(new Count(name, deps)));
        out.sort(Comparator.comparingInt((Count c) -> -c.deps()).thenComparing(Count::name));
        return out;
    }

    private static List<String> named(List<String> names, int[] nodes) {
        List<String> out = new ArrayList<>();
        for (int k : nodes) {
            out.add(names.get(k));
        }
        return out;
    }

    private static String shown(String folder) {
        return folder.isEmpty() ? Diagnosis.OWN_FILES : folder;
    }

    private static List<Integer> boxed(int[] a) {
        return Arrays.stream(a).boxed().toList();
    }
}
