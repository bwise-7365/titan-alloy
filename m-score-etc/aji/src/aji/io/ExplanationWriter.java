package aji.io;

import aji.diagnose.Diagnosis;
import aji.model.Module;
import aji.model.Params;
import aji.score.ModuleScore;
import aji.text.Words;

import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;

/** The section of the report that explains where the costliest modules lose their points. */
public final class ExplanationWriter {

    private ExplanationWriter() {
    }

    /**
     * Why the modules that lose the most lose their points: what joins a large module and what the
     * score would be with a part of it as a layer of its own, the dependency cycles inside it, and
     * the dependencies on it from lower layers.
     */
    public static String text(List<Diagnosis> explained) {
        StringBuilder b = new StringBuilder();
        b.append("WHY THE COSTLIEST MODULES LOSE POINTS (").append(explained.size())
                .append(" explained)\n");
        b.append("  \"Pieces\" are what is left of a module without one folder or one file:"
                + " groups of files\n  that are no longer linked to one another.\n");

        for (Diagnosis diagnosis : explained) {
            b.append('\n');
            ModuleScore ms = diagnosis.module();
            Module module = ms.module();
            b.append("  ").append(module.label()).append(", layer ").append(module.layer())
                    .append(": loses ").append(Format.points(ms.lost())).append(" points (")
                    .append(Format.points(ms.sizeLoss())).append(" to size, ")
                   .append(Format.points(ms.crossLoss()))
                    .append(" to dependencies from lower layers, ")
                    .append(Format.points(ms.innerLoss())).append(" to dependencies inside)\n");
            if (diagnosis.sized()) {
                b.append(size(diagnosis));
            }
            b.append(cycles(diagnosis));
            b.append(crossings(diagnosis));
        }

        return b.toString();
    }

    /** What joins a module of five or more files, and what could divide it. */
    private static String size(Diagnosis diagnosis) {
        StringBuilder b = new StringBuilder();
        Module module = diagnosis.module().module();
        String dir = module.directory().isEmpty() ? "the project root" : module.directory();
        b.append(folders(diagnosis, dir));
        b.append(joiningFiles(diagnosis));
        b.append(whatIfs(diagnosis, module));
        return b.toString();
    }

    /** The folders of a module, and how many pieces are left without each. */
    private static String folders(Diagnosis diagnosis, String dir) {
        StringBuilder b = new StringBuilder();

        if (diagnosis.folders().isEmpty()) {
            b.append("    Folders: none. All its files are directly in ").append(dir).append(".\n");
        } else {
            b.append("    Folders directly below ").append(dir).append(" (\"uses\" and \"used by\""
                    + " count dependencies on and from the module's other folders)\n");
            b.append(String.format(Locale.ROOT, "    %7s %6s %8s  %-28s %s%n", "files", "uses",
                    "used by", "folder", "the rest of the module without it"));
            for (Diagnosis.Part p : Format.first(diagnosis.folders(), 12)) {
                b.append(String.format(Locale.ROOT, "    %7d %6d %8d  %-28s %s%n",
                        p.files().size(), p.uses(), p.usedBy(), Format.clip(p.name(), 28),
                        pieces(p)));
            }
            b.append(more(diagnosis.folders().size(), 12));
            b.append("    Dependencies between the folders\n");
            for (Diagnosis.Link l : Format.first(diagnosis.links(), 8)) {
                b.append(String.format(Locale.ROOT, "    %7d  %s -> %s%n", l.deps(), l.from(),
                        l.to()));
            }
            b.append(more(diagnosis.links().size(), 8));
        }

        return b.toString();
    }

    /** The files without which the rest of a module falls apart. */
    private static String joiningFiles(Diagnosis diagnosis) {
        StringBuilder b = new StringBuilder();

        if (diagnosis.joiningFiles().isEmpty()) {
            b.append("    Joining files: none. Without any one file, the rest of the module"
                    + " stays in one piece.\n");
        } else {
            b.append("    Joining files (").append(diagnosis.joiningFiles().size())
                    .append("; those that cut off the most files first)\n");
            for (Diagnosis.Part p : Format.first(diagnosis.joiningFiles(), 5)) {
                b.append(String.format(Locale.ROOT, "      %-48s %s%n", Format.clip(p.name(), 48),
                        pieces(p)));
            }
            b.append(more(diagnosis.joiningFiles().size(), 5));
        }

        return b.toString();
    }

    /** The score with one folder or file as a layer of its own. */
    private static String whatIfs(Diagnosis diagnosis, Module module) {
        StringBuilder b = new StringBuilder();

        if (diagnosis.whatIfs().isEmpty()) {
            b.append("    What if: nothing to offer. No folder, and none of the joining files"
                    + " tried, can become a layer\n    of its own with a gain and without a new"
                    + " layering violation.\n");
        } else {
            b.append("    What if (one change at a time; none adds a layering violation)\n");
            for (Diagnosis.WhatIf w : Format.first(diagnosis.whatIfs(), 5)) {
                Diagnosis.Part p = w.part();
                String what;

                if (!p.name().endsWith("/") && p.files().size() == 1) {
                    what = p.name();
                } else {
                    what = p.name() + " (" + Words.counted(p.files().size(), "file", "files") + ")";
                }

                b.append(String.format(Locale.ROOT, "      %+7.3f  %s as a layer of its own just"
                                + " %s layer %d: M-score %s %%, %d modules in place of 1,"
                                + " the largest of %d files%n",
                        100 * w.gain(), what, w.above() ? "above" : "below", module.layer(),
                        Format.points(w.mScore()), w.modules(), w.largest()));
            }
            b.append(more(diagnosis.whatIfs().size(), 5));
        }

        return b.toString();
    }

    /** The dependency cycles of a module, and how far layers inside it could divide it. */
    private static String cycles(Diagnosis diagnosis) {
        StringBuilder b = new StringBuilder();

        if (diagnosis.module().module().size() < 2) {
            return b.toString();
        }

        if (diagnosis.cycles().isEmpty()) {
            b.append("    Cycles: none.\n");
        } else {
            int held = 0;
            for (Diagnosis.Cycle c : diagnosis.cycles()) {
                held += c.files().size();
            }
            b.append("    Cycles (").append(diagnosis.cycles().size()).append(", holding ")
                    .append(held)
                    .append(" of its files; the files of a cycle cannot be put in different"
                            + " layers)\n");
            for (Diagnosis.Cycle c : Format.first(diagnosis.cycles(), 5)) {
                b.append("      ").append(c.files().size()).append(" files, ").append(c.deps())
                        .append(" dependencies: ").append(listed(c.files(), 8)).append('\n');
                if (!c.mutual().isEmpty()) {
                    List<String> pairs = c.mutual().stream()
                            .map(p -> p.a() + " <-> " + p.b()).toList();
                    b.append("        depend on each other directly: ").append(listed(pairs, 6))
                            .append('\n');
                } else if (!c.example().isEmpty()) {
                    b.append("        for example ").append(String.join(" -> ", c.example()))
                            .append(" -> ").append(c.example().get(0)).append('\n');
                }
            }
            b.append(more(diagnosis.cycles().size(), 5));
        }

        b.append(finest(diagnosis.finest()));
        return b.toString();
    }

    /** The score with as many layers inside a module as its cycles allow. */
    private static String finest(Diagnosis.Finest finest) {
        StringBuilder b = new StringBuilder();

        if (finest != null && finest.modules() == 1) {
            b.append("    Layers inside it cannot divide it: all its files are in one cycle.\n");
        } else if (finest != null) {
            String sizes;

            if (finest.largest() == 1) {
                sizes = " of one file each";
            } else {
                sizes = ", the largest of " + finest.largest() + " files";
            }

            b.append(String.format(Locale.ROOT, "    Layered as finely as its cycles allow"
                            + " (%d layers), it would be %d modules%s: M-score %s %% (%+.3f)\n",
                    finest.layers(), finest.modules(), sizes, Format.points(finest.mScore()),
                    100 * finest.gain()));
        }

        return b.toString();
    }

    /** The dependencies on a module from lower layers: how many, on which files, from which. */
    private static String crossings(Diagnosis diagnosis) {
        StringBuilder b = new StringBuilder();
        ModuleScore ms = diagnosis.module();
        Diagnosis.Crossings crossings = diagnosis.crossings();

        if (ms.lowerFiles() == 0) {
            b.append("    From lower layers: nothing. It is in the bottom layer.\n");
            return b.toString();
        }

        String below;

        if (crossings.scope() == Params.LowerScope.ALL) {
            below = "the layers below";
        } else {
            below = "the next layer down";
        }

        if (crossings.pairs() == 0) {
            b.append("    From lower layers: no dependencies from the ").append(ms.lowerFiles())
                    .append(" files of ").append(below).append(".\n");
            return b.toString();
        }

        int size = ms.module().size();
        b.append(String.format(Locale.ROOT, "    From lower layers: %d dependencies, from %d of"
                + " the %d files of %s", crossings.pairs(), crossings.sources().size(),
                ms.lowerFiles(), below));

        if (size > 1) {
            b.append(String.format(Locale.ROOT, ", on %d of its %d files",
                    crossings.targets().size(), size));
        }

        b.append('\n');
        String counted;

        if (crossings.counted() == Params.CrossCount.PAIRS) {
            counted = "dependencies";
        } else {
            counted = "lower files";
        }

        b.append(String.format(Locale.ROOT, "      The score counts %d %s against %d possible"
                        + " (CLDDP %.3f). Each one costs %.4f points.\n",
                ms.lowerDeps(), counted, (long) ms.lowerFiles() * size, ms.clddp(),
                100 * ms.costPerLowerDep()));

        if (size > 1) {
            b.append("      Its files most depended upon from below\n");
            b.append(counts(crossings.targets()));
        }

        b.append("      The lower files that depend on ")
                .append(size > 1 ? "the most of its files\n" : "it\n");
        b.append(counts(crossings.sources()));

        return b.toString();
    }

    private static String counts(List<Diagnosis.Count> counts) {
        StringBuilder b = new StringBuilder();

        for (Diagnosis.Count c : Format.first(counts, 5)) {
            b.append(String.format(Locale.ROOT, "      %7d  %s\n", c.deps(), c.name()));
        }

        b.append(more(counts.size(), 5));

        return b.toString();
    }

    /** The first items of a list, separated by commas, and how many are left out. */
    private static String listed(List<String> items, int max) {
        return String.join(", ", Format.first(items, max))
                + (items.size() > max ? ", ... (" + (items.size() - max) + " more)" : "");
    }

    /** "1 piece", or the number of pieces and the sizes of the ten largest. */
    private static String pieces(Diagnosis.Part p) {
        List<Integer> sizes = p.pieces();

        if (sizes.size() == 1) {
            return "1 piece";
        }

        return sizes.size() + " pieces: " + Format.first(sizes, 10).stream().map(String::valueOf)
                .collect(Collectors.joining(", ")) + (sizes.size() > 10 ? ", ..." : "");
    }

    private static String more(int size, int shown) {
        return size > shown ? "      ... " + (size - shown) + " more\n" : "";
    }
}
