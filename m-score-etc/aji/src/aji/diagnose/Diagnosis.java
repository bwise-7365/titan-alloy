package aji.diagnose;

import aji.model.Params;
import aji.score.ModuleScore;

import java.util.List;

/**
 * Why one module loses points, part by part of the formula.
 *
 * <p><em>Size.</em> A large module loses most of its share of the score to the size penalty,
 * so the question to ask of it is which folders and files hold it together, and what the
 * M-score would be with a part of the module as a layer of its own. A <em>piece</em> is a
 * group of the module's files that stay linked to one another, directly or indirectly, when a
 * folder or a file is taken out of the module.
 *
 * <p><em>Cycles.</em> The files of a dependency cycle cannot be put in different layers
 * without a layering violation, so the cycles are what no layering inside the module can
 * divide.
 *
 * <p><em>Crossings.</em> The dependencies from lower layers are counted by the file depended
 * upon and by the file that depends.
 *
 * <p>Every function here is pure.
 *
 * @param module       the module and its terms in the score
 * @param folders      the folders directly below the module's directory, those that leave the
 *                     most pieces first; empty when all the files are in one folder
 * @param links        the dependencies between those folders, the most numerous first
 * @param joiningFiles the files without which the rest of the module falls into two or more
 *                     pieces, those that cut off the most files first
 * @param whatIfs      the changes tried that raise the M-score, the largest gain first
 * @param cycles       the dependency cycles inside the module, the largest first
 * @param finest       the score with the module layered as finely as its cycles allow, or
 *                     null for a module of fewer than {@link #MIN_FILES} files
 * @param crossings    the dependencies on the module from lower layers
 */
public record Diagnosis(ModuleScore module, List<Part> folders, List<Link> links,
                        List<Part> joiningFiles, List<WhatIf> whatIfs, List<Cycle> cycles,
                        Finest finest, Crossings crossings) {

    /**
     * A smaller module pays no penalty for its size or for the dependencies inside it, so
     * there is nothing to gain by dividing it. Its folders, joining files and what-ifs are
     * left empty.
     */
    public static final int MIN_FILES = 5;

    /** The name given to the files directly in the module's directory, as one "folder". */
    public static final String OWN_FILES = "(its own files)";

    public Diagnosis {
        folders = List.copyOf(folders);
        links = List.copyOf(links);
        joiningFiles = List.copyOf(joiningFiles);
        whatIfs = List.copyOf(whatIfs);
        cycles = List.copyOf(cycles);
    }

    /** True when the module is large enough to pay for its size. */
    public boolean sized() {
        return module.module().size() >= MIN_FILES;
    }

    /**
     * A folder or a single file of a module.
     *
     * @param name   its path below the module's directory; a folder's name ends with a slash
     * @param files  the files in it, by their paths below the module's directory
     * @param uses   the dependencies of its files on the rest of the module
     * @param usedBy the dependencies of the rest of the module on its files
     * @param pieces the sizes, largest first, of the pieces of the rest of the module when it
     *               is taken out
     */
    public record Part(String name, List<String> files, int uses, int usedBy,
                       List<Integer> pieces) {

        public Part {
            files = List.copyOf(files);
            pieces = List.copyOf(pieces);
        }

        /** The files of the rest of the module that are outside its largest piece. */
        public int cutOff() {
            int rest = 0;
            for (int p : pieces) {
                rest += p;
            }
            return pieces.isEmpty() ? 0 : rest - pieces.get(0);
        }

        /**
         * True when it uses the rest of the module or is used by it, and not both. Only then
         * can it be a layer of its own without a layering violation.
         */
        public boolean oneWay() {
            return (uses == 0) != (usedBy == 0);
        }
    }

    /** The dependencies of the files of one folder on the files of another. */
    public record Link(String from, String to, int deps) {
    }

    /**
     * The score with one part of the module as a layer of its own, directly above or below
     * the module's layer, and everything else as it is.
     *
     * @param part    the folder or file moved
     * @param above   true when the new layer is above the module's layer (the rest of the
     *                module uses the part), false when it is below (the part uses the rest)
     * @param mScore  the M-score after the change, a fraction
     * @param gain    that M-score minus the present one
     * @param modules the number of modules that the present module's files then form
     * @param largest the number of files in the largest of those modules
     */
    public record WhatIf(Part part, boolean above, double mScore, double gain, int modules,
                         int largest) {
    }

    /**
     * A dependency cycle: two or more files of a module, each of which depends on every other,
     * directly or through the others.
     *
     * @param files   the files, by their paths below the module's directory, in order
     * @param deps    the dependencies among them
     * @param mutual  the pairs of them that depend on each other directly
     * @param example one of the shortest cycles among them: each file depends on the next, and
     *                the last on the first
     */
    public record Cycle(List<String> files, int deps, List<Mutual> mutual, List<String> example) {

        public Cycle {
            files = List.copyOf(files);
            mutual = List.copyOf(mutual);
            example = List.copyOf(example);
        }
    }

    /** Two files that depend on each other directly. */
    public record Mutual(String a, String b) {
    }

    /**
     * The score with the module's files in layers derived from the dependencies among them,
     * and everything else as it is. Each cycle is then a module, and every other file is a
     * module of its own: no layering inside the module can divide it further.
     *
     * @param layers  the number of layers the module's files then occupy
     * @param mScore  the M-score after the change, a fraction
     * @param gain    that M-score minus the present one
     * @param modules the number of modules that the present module's files then form
     * @param largest the number of files in the largest of those modules
     */
    public record Finest(int layers, double mScore, double gain, int modules, int largest) {
    }

    /**
     * The dependencies on a module from the files of lower layers that the score counts.
     *
     * @param counted whether the score counts dependency pairs or lower files
     * @param scope   whether all lower layers count or the next one only
     * @param pairs   the dependencies, as pairs of a lower file and a file of the module
     * @param targets the module's files depended upon, the most depended upon first
     * @param sources the lower files that depend, those that depend on the most files first
     */
    public record Crossings(Params.CrossCount counted, Params.LowerScope scope, int pairs,
                            List<Count> targets, List<Count> sources) {

        public Crossings {
            targets = List.copyOf(targets);
            sources = List.copyOf(sources);
        }
    }

    /** A file and a number of dependencies on it or from it. */
    public record Count(String name, int deps) {
    }
}
