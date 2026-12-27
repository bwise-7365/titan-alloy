# aji: an approximate M-score evaluator for Java and C++

*aji* (味, "taste") is the Go term for the latent possibilities, good or bad, in a shape of stones. This program estimates the modularity of a code base with the **M-score** of Pisch, Cai, Kazman, Lefever and Fang (ESEM 2024), and reports where the score is lost. The background, the definition and its ambiguities are in `../mscore-session-notes.md`.

aji is written in Java 17 and uses only the JDK. It reads Java 17 or C++ source, finds the dependencies between files, applies the M-score formula, and writes a report.

## 1. Why the result is an approximation

The published M-score has three ingredients: a file dependency graph, a division of the files into **layers** and **modules**, and the formula. aji reproduces the formula exactly; the self-test confirms every worked example in the paper that the text allows to be rebuilt. The other two ingredients differ from the authors' setup.

1. **Dependencies.** The authors extracted dependencies with Understand, a commercial tool. aji finds type references and imports in Java, and `#include` lines in C++ (Section 6).
2. **Layers and modules.** The authors built layers with the Design Rule Hierarchy (DRH) clustering in their DV8 tool. That clustering method is the subject of a Drexel University patent application (US 2013/0219362), so aji does **not** implement it. aji takes the layers instead from one of two sources:
   - **Declared layers** (the main use): you state which folders form which layer, following your own architecture.
   - **Derived layers** (a fallback): a textbook longest-path layering of the dependency graph (Section 7).

   In both cases the modules of a layer are its *weakly connected components*: files of one layer that are linked, in either direction, by dependencies within that layer.

Scores from aji are therefore comparable with one another, for one project over time or between projects measured the same way. They are not directly comparable with the paper's published scores.

## 2. Intellectual Property

The M-score formula itself belongs to no one. Under United States law an abstract idea, an algorithm or a mathematical formula cannot be patented: the Supreme Court held so for an algorithm in [*Gottschalk v. Benson*, 409 U.S. 63 (1972)](https://www.law.cornell.edu/supremecourt/text/409/63), and set the present test in [*Alice Corp. v. CLS Bank International*, 573 U.S. 208 (2014)](https://www.law.cornell.edu/supremecourt/text/13-298). Copyright protects the text of a paper or a program, not the method it describes: [*Baker v. Selden*, 101 U.S. 99 (1879)](https://www.law.cornell.edu/supremecourt/text/101/99), now written into [17 U.S.C. § 102(b)](https://www.law.cornell.edu/uscode/text/17/102). An algorithm can be protected as a trade secret, but only while it is kept secret. The owner must take reasonable measures to keep it so; perfect secrecy is not required ([18 U.S.C. § 1839(3)](https://www.law.cornell.edu/uscode/text/18/1839)). The protection does not reach someone who finds the method by fair means, such as independent derivation or reverse engineering ([*Kewanee Oil Co. v. Bicron Corp.*, 416 U.S. 470 (1974)](https://www.law.cornell.edu/supremecourt/text/416/470)), and an owner who discloses the secret publicly loses it ([*Ruckelshaus v. Monsanto Co.*, 467 U.S. 986 (1984)](https://www.law.cornell.edu/supremecourt/text/467/986)). None of this applies to a published method such as the M-score. This is why aji may reproduce the published formula. The limit is that a concrete process that applies a formula can be patented as a whole ([*Diamond v. Diehr*, 450 U.S. 175 (1981)](https://www.law.cornell.edu/supremecourt/text/450/175)); a patent application may claim such a process, and since DRH clustering is the subject of one, aji leaves it out. 

A secret that someone else takes and publishes is a harder case, and what follows is not verified. The general rule appears to be that information that has become generally known ceases to be a trade secret, even when a wrongdoer made it known. The owner keeps a claim for damages against the person who took and published it. Courts weigh how widely the information spread: a posting removed quickly and seen by few may leave the protection in place, while wide copying on the Internet usually ends it. The case usually cited is *DVD Copy Control Ass'n v. Bunner* (California Court of Appeal, 2004), on the DeCSS program; its text could not be retrieved for this note, and the summary above has not been checked against it.

## 3. Building

**IntelliJ.** Open the `aji` folder as a project. The project expects a JDK named `corretto-17`. If yours has another name, choose it under *File > Project Structure > Project > SDK*. Seven run configurations are included:

| Run configuration | What it does |
|---|---|
| `aji selftest` | checks aji against the paper's examples and small hand-made inputs |
| `aji on aji` | scores aji's own source |
| `aji on hexkrieg` | scores `..\..\..\..\HexKrieg` |
| `aji on expert-goggles` | scores `..\..\..\..\expert-goggles` |
| `aji test hexkrieg` | scores HexKrieg, then checks the outputs and the rules of HexKrieg's architecture (Section 8) |
| `aji test expert-goggles` | the same for expert-goggles |
| `aji test clang` | tests the reading and compiling of C++ with CLion's clangd and GCC (Section 25) |

Each runs with the `aji` folder as the working directory. Reports go to `aji-out\<name>\`.

**Command line (PowerShell, from the `aji` folder):**

```powershell
$src = Get-ChildItem .\src, .\test -Recurse -Filter *.java | % FullName
javac -encoding UTF-8 -d out\cli $src
java -cp out\cli aji.selftest.SelfTest fixtures
java -cp out\cli aji.app.Main projects\expert-goggles.aji.xml
java -cp out\cli aji.app.HexKriegTest
java -cp out\cli aji.app.ExpertGogglesTest
```

## 4. Running

```text
aji INPUT.xml [options]
  INPUT.xml              an <aji-project> file (aji extracts the dependencies)
                         or a <system> dependency model (files, layers, dependencies)
  --cross PAIRS|FILES    cross-layer count: dependency pairs (default) or files
  --lower ALL|ADJACENT   lower layers that count: all (default) or the next one only
  --upward EXCLUDE|FAIL  upward dependencies: list them and leave them out of the
                         score (default), or stop with exit status 2
  --layers declared|derived   for a project file with <layer> rules: use them
                         (default) or derive layers from the dependencies
  --out DIR              output folder (default: aji-out/NAME)
  --top K                modules listed in the report (default 25)
  --explain K            modules for which the report explains the loss
                         (default 3; 0 for none; Section 9)
  --measures all|mscore  report the four measures beside the M-score and the moves
                         tried (default), or the M-score alone (Section 12)
  --group folder|component|top|layer   how files are grouped for the direction and
                         partition-fit measures (default: folder for Java, component
                         for C++; Section 12)
  --findings off|report|fixes   read the text of the project as well (default off;
                         Section 13); for C++, fixes also compiles every patch that
                         changes code (Section 25)
  --rule ID[,ID]         run these rules alone (Section 13)
  --provenance none|git|FILE    who wrote each line (default none; Section 13)
  --adopted DATE         the date before which every line counts as a person's
  --calibration FILE     weigh the rules as another run's calibration.csv states
  --profile DATE|now     also write the style profile of the files as they stood before
                         DATE, or as they stand (Section 14)
  --baseline FILE[,FILE] the style profiles to compare with (Section 14)
  --ai-profile FILE[,FILE]  profiles of lines recorded as AI-written (Section 15)
  --threshold X          the evidence at which a function is judged (default 4)
  --quiet                do not print the report on the console
```

The main class is `aji.app.Main`. It writes five files in the output folder, and more with `--findings` (Section 13):

- `report.txt`: the report, also printed on the console (Sections 9 and 12);
- `modules.csv`: one row per module with every term of the formula, at full precision;
- `measures.csv`: one row per grade (the M-score and the four measures), for trend tracking;
- `moves.csv`: every move tried, in rank order, with the grades after it (Section 12);
- `model.xml`: the files, layers and dependencies that were scored, and the tests with their dependencies, in the `<system>` format. You can edit it and score it again, or compare it between runs.

Exit status: 0 on success, 1 for a usage or input error, 2 when `--upward FAIL` finds a layering violation, 3 when a patch of aji turned out to be wrong when it was compiled (Section 25).

## 5. Input formats

### Project file

```xml
<aji-project name="expert-goggles" root="../../../../expert-goggles" language="cpp">
  <exclude glob="**/tests/**"/>
  <layer number="1" name="foundation">
    <path glob="foundation/**"/>
  </layer>
  <layer number="2" name="engines">
    <path glob="engines/**"/>
  </layer>
  ...
</aji-project>
```

| Element or attribute | Meaning |
|---|---|
| `root` | The project root, absolute or relative to the project file's folder. Every other path is relative to the root. |
| `language` | `java` or `cpp`. C++ covers `.h .hh .hpp .hxx .ipp .tpp .inl .ixx .c .cc .cpp .cxx .cppm`. |
| `name` | Used in the report and as the output folder's name. |
| `<source dir="..."/>` | Folders to search (optional, repeatable). By default aji searches the whole root. |
| `<include dir="..."/>` | C++ include folders to try first (optional, repeatable; Section 6). |
| `<exclude glob="..."/>` | Files to leave out (optional, repeatable). |
| `<tests glob="..."/>` | The test files (optional, repeatable). They stay out of the score, but aji reads their dependencies for the test-reach measure (Section 12). The patterns are matched before the exclusions, so a project may exclude its test folder and still name it here; the three project files do. |
| `default-excludes="false"` | Turns off the built-in exclusions: `.git`, `.idea`, `.vs`, `.vscode`, `build`, `cmake-build-*`, `out`, `target` and `node_modules` folders. |
| `<layer number="N" name="...">` | A declared layer, with one or more `<path glob="..."/>`. Layer 1 is the **top**, the layer most depended upon; larger numbers are lower layers. Several `<layer>` elements may share a number. A file belongs to the first layer whose pattern it matches. |

| `<clang clangd="..." compile-commands="...">` | How to read and compile the C++ (Section 25). |
| `<generated>`, `<vendored>`, `<entry>`, `<provenance>`, `<rule>` | Read with `--findings` and `--provenance` (Section 13). They take no part in the dependency model. |

When a project declares layers, files that match no layer are left out and listed at the end of the report. When it declares none, aji derives layers for all files.

**Patterns** match a file's path relative to the root, with forward slashes, ignoring case. `*` matches within one folder name, `?` matches one character, `**` matches any number of folders, a pattern ending in `/` matches everything below that folder, and a pattern without a slash matches a file name in any folder.

### Dependency model

This is the format of the session notes (Section 6.2), with optional layer names. The `layer` attribute may be left out; aji then derives layers for the whole model.

```xml
<system name="survey">
  <layer number="1" name="core"/>
  <file id="Survey.java"   layer="1"/>
  <file id="Question.java" layer="2"/>
  <file id="Logger.java"   layer="2"/>
  <dep from="Question.java" to="Survey.java"/>
</system>
```

`<dep from="A" to="B"/>` means that file A depends on file B. Each ordered pair counts once. The `fixtures` folder holds the paper's examples in this format. A model may also list tests, `<test id="..."/>`, and their dependencies on files, `<dep from="test" to="file" test="true"/>`; `model.xml` carries them, so a saved model gives the same test reach when measured again.

## 6. How dependencies are found

**Java.** File A depends on file B when A imports a type declared in B, or when A's code names such a type. A simple name is resolved as the Java language resolves it: single-type imports first, then A's own package, then on-demand (`.*`) imports. Qualified names (`HexRules.Abc`, `java.util.List`) are matched against the project's types. Nested types count as part of the file that declares them. Comments, string literals and text blocks are ignored, so a type mentioned only in Javadoc is not a dependency. The package comes from the `package` statement, not the folder, so flat source roots such as HexKrieg's `src/` work.

*Limits.* aji does not compile the code. A local variable or method that has the same name as a type in scope is mistaken for that type (Java naming conventions make this rare). Member types reached only through inheritance are not seen, but the inheriting file already depends on the parent class. References to code outside the project (libraries, sibling repositories) are ignored.

**C++.** File A depends on file B when A has `#include` for B. An include is resolved in this order: relative to A's folder (for the quoted form), then relative to each declared `<include dir>`, then by searching for project files whose path ends with the included path. If that search finds several files, the one nearest to A in the folder tree is used, and the report notes any ties. Includes that match no project file (the standard library, Eigen, Qt, GoogleTest) are ignored; the report gives their count.

*Limits.* This is the physical include graph. A file that uses a declaration reached only through another header is linked to that header, not to the declaring one, so aji finds fewer dependencies than a symbol-level tool such as Understand. Includes inside `#if 0` blocks are counted; includes inside comments are not.

## 7. Layers, modules and the formula

**Declared layers.** Each file takes the first layer whose pattern it matches. Empty layers are dropped and the rest are ranked 1 (top) to n (bottom), so `--lower ADJACENT` always means the next non-empty layer.

**Derived layers.** aji collapses each dependency cycle to one node and computes each node's height: 0 for files that nothing depends on, otherwise one more than the largest height among the files that depend on it. The layer is `H - height + 1`, where H is the largest height. Layer 1 is then the most depended-upon code, and the bottom layer holds every file that nothing depends on, isolated files included. This is a standard graph-drawing layering, not the DRH. Because every dependency then crosses layers, the only modules larger than one file are dependency cycles. The derived score is therefore **lenient**: it measures cycles and the density of dependencies between layers, but not module size. For example, expert-goggles' include graph has no cycles, so it scores 99.1 % with derived layers. The report shows the derived score beside the declared one for comparison.

**Dependency classes.** Each dependency is *internal* (both files in one module), *downward* (a lower-layer file depends on a higher-layer file: the normal case), or *upward* (a layering violation, which the M-score model assumes does not occur). Upward dependencies are listed in the report and left out of the score, or they stop the run under `--upward FAIL`. With declared layers, two modules of one layer can never be linked, because linked files form one module.

**Formula.** For each module M in layer L, with N files in the system:

```text
SP    = 1 / log5 |M|        if |M| >= 5,  else 1
SF    = |M| / N * SP
CLDDP = lower-layer dependencies / (lower-layer files * |M|),  and 0 in the bottom layer
IMCP  = internal dependencies / (|M| (|M| - 1))   if |M| >= 5,  else 0
M-score = sum over all modules of  SF * (1 - CLDDP) * (1 - IMCP)
```

The published definition leaves two choices open. aji makes each one a switch and reports the score under all four combinations.

- **`--cross`**: the paper's text calls the CLDDP numerator a count of lower-layer *files* that depend on the module, but its denominator counts file *pairs*. `PAIRS` (the default) counts dependency pairs, which makes CLDDP a density between 0 and 1. The paper's Fig. 3 supports `PAIRS`: its published 75.00 % needs a penalty of 0.5, and with two modules of four files the `FILES` reading can never exceed 0.25. That figure is still not fully reproduced, because the 6 and 2 crossing dependencies named in the text give neither published value.
- **`--lower`**: the definition says *all* lower layers count, but the paper's Fig. 2B (71.43 %) is reproduced only if the adjacent lower layer alone counts (all layers give 73.81 %). The default is `ALL`, as defined.

**Propagation cost** is also reported. It is the share of ordered file pairs (a, b), counting a = b, such that b can be reached from a by following dependencies (MacCormack, Rusnak and Baldwin). It depends on the number of files, so it is useful for following one project over time but not for comparing projects of different sizes.

## 8. Self-test

`aji.selftest.SelfTest` needs no test library. It checks:

- the paper's Figs. 2A, 2B, 4A and 4B, from the XML fixtures and from code that rebuilds them at N = 10,000, against the published values (tolerance 0.005 percentage points, since the published values are rounded);
- that Fig. 2B with all lower layers gives the expected 73.81 % (the known discrepancy);
- Fig. 3, printed for information only;
- the lexer, Java and C++ dependency resolution, derived layering, propagation cost and upward-dependency handling, on small hand-made inputs;
- the search for joining files against a small graph with known answers and against taking each node out in turn, and the explanation of a five-file module whose answers can be worked out by hand (Section 9);
- the cycles, the finest layering and the dependencies from a lower layer of a second small module, also worked out by hand;
- the four measures of Section 12 on graphs worked by hand: CCD of a chain, a star, a balanced tree and a cycle, with the cuts that lower it; Martin's Ca, Ce and I of three groups in a line with one back-edge; Q of two triangles, of one group, of two separate cliques, and of a file that belongs with the other group; the dependency profiles; test reach on a chain and on a C++ pair; the grouping rules; and the combined trials against direct recomputation.

- the infrastructure of Section 13, from the fixture files in `fixtures/slop` and from small texts, with every expected value worked by hand: the lexer with comments; the functions of six Java and six C++ files with their complexity, nesting, statements and parameters; the comment blocks and line counts; edits and unified diffs, which are also applied again; the engine with suppressions and the switch for the style of the house; the trial of patches (proved safe, passed, turned into advice); the moves that carry a delta, with nine grades; the three text grades and an extraction; the reading of a git log and a blame; the calibration and the origin; the output files; and the new lines of a project file. The test of these parts brings four small rules of its own.
- the rules of Section 13 that are written, rules 1 to 6: the word lists; for each rule a fixture file with the findings worked out by hand, the text that its patches must leave, a fixture file in which it must find nothing, and its options; and two C++ files read by all of them.

The self-test makes 314 checks: the 55 of 8 November, 79 for the infrastructure of Section 13, 40 for its rules, 16 for the style profile of Section 14, 4 for the estimate of Section 15 and 9 for that of Section 21, 9 for the additions of Section 22, 9 for the two rules of Section 16, 9 for the rules of Section 17, 15 for the rules of Section 18, 23 for the rules of Section 19, 12 for the rules of Section 23, 15 for the rule of Section 24, and 20 for Section 25. `aji.app.ClangTest` tests the reading and the compiling of C++ with the real programs (Section 25).

### Tests on HexKrieg and expert-goggles

`aji.app.HexKriegTest` and `aji.app.ExpertGogglesTest` run the command line on `projects/hexkrieg.aji.xml` and `projects/expert-goggles.aji.xml` with the default options, and then read the three files it wrote to `aji-out\<name>\`. They are in the package `aji.app` because they call `Main` directly. Both projects change from day to day, so the tests fix no file count and no score. They print the figures, the points lost to each of the three penalties, and the explanation of the modules that lose the most (Section 9). Then they check the following.

For every project:

- `model.xml` scored again gives the M-score of `report.txt`, and the contributions in `modules.csv` add up to it;
- `report.txt` holds the same explanation that `model.xml` gives when scored again;
- in that explanation, the pieces left without a folder or a joining file account for every other file of the module, and every change offered raises the M-score and divides its module;
- the cycles of a module share no file, and the finest layering of a module gives one module for each cycle and one for every other file;
- the dependencies from lower layers, counted by file, add up to the number that the score uses;
- every dependency falls into exactly one class, and every file into exactly one module;
- the three losses add up to 100 % minus the M-score;
- the M-score lies between 0 and 1 under all four readings, and `--cross FILES` never scores below `--cross PAIRS`;
- the propagation cost lies between 1/N and 1;
- derived layers leave no upward dependency;
- for the text (Section 13): a second run with `--findings fixes --provenance git` (`report` for C++, unless `fixes` is given after the project file; Section 25) has the report of the first with the new sections put before the combined list of moves, the same `modules.csv` and `model.xml`, and the same six grades for every move; in every file the tokens with comments, less the comments, are the tokens without; the code, comment and blank lines add up; the functions follow one another, each with a body and its statements inside it; the grades lie in their bounds; the kinds of line in `origin.csv` add up; every finding names a rule of the table and lines of its file; every patch offered was tried, and every patch file applies to the text as read and, where it says that it changes comments alone, leaves the code tokens as they were; and a third run that reads `provenance.csv` gives the same origin;
- for the measures of Section 12: CCD lies between N and N squared and agrees with the propagation cost; every cut offered lowers CCD by the amount stated; the dependencies that break the Stable Dependencies Principle add up by group and by pair; every instability lies in [0, 1]; the profile counts of every group add up to its files; every move offered raises Q by the amount stated; the reached and unreached files add up; the tests in `model.xml` depend on files only; every triable move is tried once and ranked by the measures it improves; and `report.txt` holds the sections that `model.xml` gives when measured again.

For HexKrieg: every declared layer but the tests holds files, the tests are left out, there is no layering violation (no package of the engine uses a later one, the engine uses no game and no front end, and no layer of the front ends uses a later one), no game uses another game's files except the game whose rules and counters it plays (Panzergruppe Kleist plays Panzergruppe Guderian's, so `src-pgk/` may use `src-pgg/`; the map `RULES_PLAYED` in the test names such pairs), each game uses the engine directly or through that game, both games of each such pair are in the tree, each front end uses the engine, of the Swing front end the simulation uses the widgets alone, and its vehicle and its tank use none of it. A game is a source root `src-NAME` other than `src-gui` and `src-hksim`.

For expert-goggles: every declared layer holds files, the tests are left out, no `#include` points away from the foundation, the libraries of the facilities layer are independent of one another, no application includes another, `appsupport` includes no application, the headers of each application are in its folder `include/NAME`, and the include graph has no cycle. These checks do not depend on how finely the layers are declared, so `ExpertGogglesTest` also accepts `projects/expert-goggles-shared-layer.aji.xml`, which declares one layer for each of the six folders.

A test ends with exit status 0 when every check passes and 1 otherwise. A failed architecture check names up to five of the dependencies that break the rule.

On 4 December 2026, with the seventeen checks on the text (two of them on the style profile of Section 14, one on the estimate of Section 15, one on that of Section 21 and one on the brief of Section 22), `ExpertGogglesTest` passed its 52 checks and `HexKriegTest` its 54, and they did so again on 22 December 2026. On 8 November 2026 `ExpertGogglesTest` passed its 35 checks on both project files, and `HexKriegTest` its 37. Two of HexKrieg's rules were revised that day, after HexKrieg's own changes broke them: a game may now use the game whose rules and counters it plays (PGK uses PGG and reaches the engine through it), where before no game used another.

## 9. Reading the report

- **RESULT** gives the M-score at six decimals, the four readings of the open choices, and, for a project with declared layers, the score with derived layers.
- **WHERE THE SCORE IS LOST** splits 100 % minus the M-score into three parts that add up exactly: module size (SP), dependencies from lower layers (CLDDP), and dependencies inside modules (IMCP). Each module's loss is split in that order: size first, then the cross-layer penalty on what remains, then the inner penalty.
- **LAYERS** shows each layer's files, modules and largest module.
- **MODULES THAT LOSE THE MOST** ranks modules by the percentage points they cost. Under this metric, these are the places to look first.
- **WHY THE COSTLIEST MODULES LOSE POINTS** explains the modules that lose the most (three of them, or the number given with `--explain`). It is described below.
- **REACH**, **DIRECTION**, **PARTITION FIT**, **TEST REACH** and **MOVES THAT HELP MORE THAN ONE MEASURE** are the four measures beside the M-score and the combined list of their moves (Section 12). `--measures mscore` leaves them out.
- **LAYERING VIOLATIONS** lists upward dependencies.

### Why a module loses points

For each module explained, the report first splits the module's loss among the three penalties. It then gives what bears on each: what joins the module, the cycles inside it, and the dependencies on it from lower layers.

**What joins it.** A large module loses most of its share of the score to the size penalty. The files of a module are one module only because dependencies link them, so the report shows which folders and files do the linking. A *piece* is a group of the module's files that are still linked to one another when a folder or a file is taken out. This part is given for modules of five or more files, since a smaller module pays nothing for its size. It has four items.

- **Folders.** The folders are those directly below the directory that all the module's files share. For each folder the table gives its files, the dependencies of its files on the module's other folders ("uses"), the dependencies of the other folders on it ("used by"), and the pieces that the rest of the module falls into without it. A folder that leaves several pieces is one that joins them. The files directly in the shared directory are counted as one folder, shown as `(its own files)`.
- **Dependencies between the folders.** Each line counts the dependencies from the files of one folder on the files of another.
- **Joining files.** A joining file is one without which the rest of the module falls into two or more pieces (in graph terms, an articulation point of the module's dependencies taken without direction). The files that cut off the most other files come first.
- **What if.** aji scores the system again with one folder, or one joining file, as a layer of its own directly above or below the module's layer, and reports the gain. The new layer goes above when the rest of the module uses the part, and below when the part uses the rest. A part that is linked to the rest in both directions cannot be a layer of its own without a layering violation, so no change is offered for it. Changes that lower the score are left out as well. aji tries every folder (the 24 largest when there are more) and the five joining files that cut off the most.

A what-if reports only what the metric would give. For a C++ library the largest gain often comes from declaring the headers a layer above the sources, which raises the score without changing any code. Whether a new layer describes the architecture is for a person to decide.

When a module has no folders, few joining files and no what-if, no one folder or file holds it together. Its cycles then show whether finer layers inside it could divide it.

**Cycles.** A cycle is a group of two or more files of the module, each of which depends on every other, directly or through the others (a strongly connected component of the dependencies inside the module). The files of a cycle cannot be put in different layers: whatever the order of the layers, one dependency of the cycle would point upward. The report lists each cycle's files and the number of dependencies among them. When some of the files depend on each other directly, it names those pairs. Otherwise it gives one of the shortest cycles as an example. A cycle that passes through several layers is not listed here; it contains an upward dependency, which appears under LAYERING VIOLATIONS.

For a module of five or more files, one more line gives the score with the module's files in layers derived from the dependencies among them (Section 7) and everything else unchanged. Each cycle is then one module and every other file is a module of its own, so layers inside the module cannot divide it further. The figure shows how much of the module's loss finer layers could remove. Like the derived score of the whole system, it is lenient.

**From lower layers.** The report counts the dependencies on the module from the files of lower layers (all of them, or the next layer only under `--lower ADJACENT`), and gives the cross-layer penalty they produce. It also gives what each one costs: the module's contribution falls by the same amount for every dependency added, or for every lower file added under `--cross FILES`. Two lists follow: the module's files that the most lower files depend on, and the lower files that depend on the most of the module's files. For a module of one file only the second list is given.

Following the session notes, the M-score is more useful for following trends and for choosing what a person should review first than as a pass/fail threshold.

## 10. Results on the test cases (5 November 2026)

| Project | Files | Deps | Layers | M-score | Derived | PC |
|---|---|---|---|---|---|---|
| aji | 26 | 84 | 6 declared (packages) | 56.067 % | 63.555 % | 22.189 % |
| HexKrieg (tests left out) | 83 | 393 | 2 declared (source roots) | 37.816 % | 87.074 % | 16.432 % |
| expert-goggles (tests left out) | 335 | 677 | 5 declared (README) | 45.719 % | 99.140 % | 4.348 % |
| expert-goggles, `apps/shared` as its own layer | 335 | 677 | 6 declared | 54.673 % | 99.140 % | 4.348 % |

What the reports show:

- **expert-goggles.** No layering violations: every include points down, as the architecture requires. Most of the loss (51.9 points) is module size. The largest single loss is the apps layer, which forms one module of 124 files because eight applications include `apps/shared`. Declaring `apps/shared` as its own layer (`projects/expert-goggles-shared-layer.aji.xml`) leaves each application a separate module and raises the score to 54.7 %.

  On 6 November expert-goggles was restructured on that finding and on two more. `apps/shared` became `appsupport/`, a folder of its own between the facilities and the applications, and the headers of each application moved to `apps/NAME/include/NAME/`. The project file (`projects/expert-goggles.aji.xml`) now declares 15 layers: in each library and in the applications the headers are a layer above the sources, and `appsupport/` is a layer of its own. The score rose from 45.719 % to 85.691 %, with the same 677 dependencies and no layering violation. Taken alone from 45.719 %, the headers of the applications give +20.9 points, the headers of the libraries +16.8, and `appsupport/` +9.0; the gains overlap, because the first and the third both divide the module of 124 files.

  Two cautions apply to that figure. The header layers change no code. They also rest on aji reading only `#include` lines, so that no source file appears to use another (Section 6). Of the 14.3 points still lost, 12.7 are in six groups of headers that include one another, the largest being the 20 public headers of logistics (3.0 points). `projects/expert-goggles-shared-layer.aji.xml` now declares the six folders as six layers; it gives the 54.673 % of 5 November, for comparison with the earlier figures.
- **HexKrieg.** `src/` is one declared layer of 63 files, and its dependencies connect all of them into one module. That module costs 49.9 points, almost all of it size. The two front ends form a second module because `HKSimFrame` uses `SwingControls` and `HKSimPanel` uses `HexPanel`. Declaring finer layers inside `src/` would give a more informative score.

  On 6 November HexKrieg was restructured on that finding. The engine in `src/` became six packages, one for each layer cut by depth of dependency, and Panzergruppe Guderian moved to a source root of its own, `src-pgg/`, with a package for what the game is and one for how it is played. With those layers declared (`projects/hexkrieg.aji.xml`), the score rose from 37.809 % to 73.976 %. The 394 dependencies between files are the same before and after. The two front ends were then still one module of 20 files, which cost 12.2 points.

  The same day the front ends were given a base layer. The map canvas and the shared controls became the package `HexKrieg.gui.widgets`, and the ground vehicle of the simulation, with its event and the entity data, became `HKSim.vehicle`. With the base declared as a layer below the rest of the front ends, the score is 81.182 %, again with the same 394 dependencies. The 20-file module was then nine modules. The largest was the rest of the simulation, 8 files, which cost 3.9 points.

  Last, the simulation was divided into three packages that are layers. The two route followers joined the ground vehicle in `HKSim.vehicle`, the tank with its events and the duel became `HKSim.tank`, and the viewer stayed in `HKSim`. With the widgets, the vehicle, the tank and the windows declared as four layers, the score is 84.615 %, with the same 394 dependencies. The largest module of HexKrieg now has five files, and no points are lost to size.
- **aji.** Its own first run showed that `extract` depended on `graph` (the extractor derived layers itself), which joined two packages that should be independent. Moving that step to the command line raised the score from 52.9 % to 56.1 %.

  On 6 November, with the explanation section and the tests on real projects added, aji had 31 files and scored 59.139 %. Three changes that the explanation pointed to raised the score to 75.289 %. The 117 dependencies between files are the same before and after; only the packages and their layers changed.

  1. The `extract` package held two groups of four files with no dependency between them, joined only by `Extractor`. It was split into `aji.spec` and `aji.deps`, and `Extractor` went one layer down, beside `score` (+10.0 points).
  2. `Params` and `Module`, which depend on nothing, moved from `score` to `aji.model` (+4.5). Of that gain, 3.3 points are a threshold effect: `score` now has four files, and a module of fewer than five files pays no inner penalty.
  3. `Checks` moved to a package of its own, in a layer above the tests that share it (+1.6).

  The 24.7 points still lost all come from dependencies from lower layers. In a program of 31 files, a few dependencies fill a large share of the possible pairs.

## 11. Code layout

The packages are aji's own layers, declared in `projects/aji.aji.xml`:

| Layer | Package | Contents |
|---|---|---|
| 1 | `aji.model` | `FileNode`, `Dep`, `SystemModel`: the input to the formula; `Params`: the switches for its open choices; `Module`: files of one layer that dependencies link |
| 1 | `aji.lex` | a lexer for Java and C++ that drops comments and literals, or keeps the comments with their positions |
| 2 | `aji.graph` | connected components, Tarjan's strongly connected components, the pieces left when nodes are taken out, a shortest cycle, derived layering, propagation cost |
| 2 | `aji.spec` | the project specification: declared layers, path patterns, languages |
| 2 | `aji.deps` | the Java and C++ dependency finders |
| 2 | `aji.shape` | the comment blocks, functions and line counts of a file (`Shapes`, with `Finder` and `HeadReader`, which find the functions); the text of a project (`Corpus`, `SourceFile`); who wrote each line (`Provenance`) |
| 3 | `aji.score` | the M-score: dependency classes, the per-module terms, the result |
| 3 | `aji.extract` | `Extractor`, which turns a project specification into a model, and reads the tests; `GitHistory`, which reads the provenance from git; `GitTree`, which reads the files of a commit |
| 3 | `aji.measure` | the four measures beside the M-score: `Reach`, `Direction`, `Fit`, `TestReach`; `Move`, one suggested change; `Grouping` |
| 3 | `aji.style` | the style profile: `Feature`, `Style` (the counts of a file), `Tally`, `Profile`, `Difference` |
| 3 | `aji.clang` | the reading and the compiling of C++ (Section 25): `Clang`, which the other packages use, with `Clangd` (the talk with clangd) and `ConditionReader` (the operands in a syntax tree); `Build`, with `StagedBuild` (the copy of the project), `Compiler`, `ObjectFile` and `BlockNumbers` (the machine code function by function) and `StoredText` (the text that macros store); `CompileCommands`, `CommandLine`, `Includes` and `Json` |
| 3 | `aji.text` | what several readers of text share: `Words` (the word lists), `Blocks` (braces, statements, and what a run of tokens names), `Variables` (what a run of tokens assigns and leaves), `Catches` (each catch block with the try it belongs to) |
| 4 | `aji.names` | `JavaNames` (what a Java file imports and declares, and what a bare name stands for) with `JavaIndex` (the types of a project); `CppNames` (the namespaces of a C++ project and the scopes that declare each name) with `CppFacts` (what one file declares) |
| 4 | `aji.slop` | the records: `Finding`, `Fix`, `Rule`, `Rules` (the rule table), `Findings` |
| 5 | `aji.slop.edits` | what a patch is made of: `Edits`, `Comments` (a comment line by line), `ImportEdits` |
| 5 | `aji.slop.cuts` | what can be cut out of a function: `Extract` (the trial of an extracted function), `StatementTree`, `Slice` (the whole computation of a variable) |
| 6 | `aji.slop.rules` | the rules, one class each: `ProcessComment`, `RestatingComment`, `NarrationComment`, `SectionDecoration`, `DocRestatesName`, `PlaceholderRemark`, `EmptyCatch`, `CatchWithoutCause`, `CatchReturnsDefault`, `CatchOnlyRethrows`, `BroadThrowsOrCatch`, `RedundantGuard`, `ThinWrapper`, `LocalReturnedAtOnce`, `DuplicateAcrossFiles`, `DuplicateBlock`, `LiteralOnlyRepetition`, `DispatchLadder`, `WrappingCondition`, `ErodedFunction`, `Stub`, `UnusedFunctionOrImport`, `OrphanFile`, `ConsoleOutput`, `IneffectiveTest`, `NoBlankLines`, `BareOperands`, `UnbracedBody`, with `NamespaceUses`, which the rule on C++ names reads |
| 7 | `aji.slop.grades` | `Rulebook` (the list of the rules), `Engine`, `Slop` (the three text grades), `Calibration`, `Evidence` (the estimate of Section 15), `CommitEvidence` (Section 21), `Origin` |
| 8 | `aji.diagnose` | why the modules that lose the most lose points: folders, joining files, what-if scores, cycles, dependencies from lower layers |
| 8 | `aji.moves` | `Trials`: every triable move tried on the model, with the change to every measure; `FixTrials`: every patch tried on the text; `Proof`: every C++ patch that changes code compiled |
| 9 | `aji.io` | XML input and output; the parts of the text report, one writer for each (`ReportWriter`, `ExplanationWriter`, `MeasureWriter`, `MovesWriter`, `SlopWriter`, `StyleWriter`, `EstimateWriter`, `OriginWriter`, `StyleBrief`); unified diffs; the tables of provenance, calibration and style; `Csv` and `Format`, which the writers share |
| 10 | `aji.app` | `Main` (one run), `Options` (the command line), `TextRun` and `StyleRun` (the part of a run that reads the text) |
| 11 | `aji.testing` (in `test/`) | `Checks`, which the tests share |
| 12 | `aji.selftest`, `aji.app` (in `test/`) | the self-test; the tests on HexKrieg and expert-goggles |

No rule depends on another, so each rule is a module of one file, and `Rulebook`, in the layer below, is the one class that names them all. The writers return strings. Files are read by `Extractor`, `XmlFiles`, `ProvenanceFiles`, `CalibrationFiles` and `StyleFiles`, git is run by `GitHistory` and `GitTree`, and the outputs are written by `Main`, `TextRun` and `XmlFiles.writeSystem`.

## 12. Four more measures, each with its moves (8 November 2026)

The M-score asks whether the modules are small and layered. Four measures added on 8 November 2026 ask different questions of the same dependency graph. Each is reported in the form of the M-score's own sections: the grade (six decimals where it is a fraction of 1), the source, the parts (three decimals), and MOVES, a ranked list of single changes with their gains. The formulas are taken from the papers named, never from another tool's code; the clustering of Decoupling Level is still not used (Section 1). All four read the include or import graph alone, so they share the M-score's blind spot (Section 6). `PLAN.md` records the design.

**Groups.** Direction and partition fit work on groups of files. `--group folder` is the parent directory, which for Java is the package; `--group component` is the path above the first folder named `include`, `src`, `source`, `test` or `tests`, or failing those `gui`, which is the unit a C++ tree is laid out in (`apps/fleet/include/fleet/gui/w.hpp` and `apps/fleet/gui/w.cpp` are both `apps/fleet`; `facilities/gui/src/v.cpp` is `facilities/gui`); `top` is the first segment of the path; `layer` the declared layer. The default is the folder for Java and the component for C++, where the folder would make every source a stray from its own headers.

### Reach (Lakos)

*Source.* J. Lakos, *Large-Scale C++ Software Design*, Addison-Wesley 1996, chapter 4; propagation cost from MacCormack, Rusnak and Baldwin, *Management Science* 52 (2006).

A file's reach is every file it depends on, directly or through others, counting itself. CCD, the cumulative component dependency, is the sum of the reach sizes over the files; ACD is CCD / N; NCCD divides CCD by that of a balanced binary tree of N files, (N + 1) log2 (N + 1) − N, so a tree-shaped system scores 1.0 and a chain of N about N / (2 log2 N). Files in one cycle reach one another, which inflates CCD as Lakos intends. Propagation cost is CCD / N², the same quantity as a density; the RESULT section keeps it.

The parts are the ten files with the largest reach (the heaviest users) and the ten reached by the most others (the heaviest dependencies). The moves are cuts: for every dependency on the edge of a file's reach aji recomputes CCD without it and lists the ten largest falls. A cut is not an instruction to delete an include; it marks a dependency worth taking out of the users' reach by one of Lakos's three remedies, named in the section: escalate the shared part to a level above both files, demote it below both, or insulate it by including it in the source instead of the header.

### Direction (Martin)

*Source.* R. C. Martin, "OO Design Quality Metrics: An Analysis of Dependencies", 1994, and *Agile Software Development*, 2002, chapter 20. The hub rule follows the idea of Arcan's hub-like dependency (Fontana and others, 2016); the threshold is aji's own.

For a group g, Ca is the number of files outside g that depend on a file of g, Ce the number of files of g that depend on a file outside g, and the instability I = Ce / (Ca + Ce), from 0 (wholly stable) to 1 (wholly unstable). The Stable Dependencies Principle asks that a group depend only on groups at least as stable as itself. The grade is the share of dependencies between groups that obey it. Abstractness, and with it the distance from the main sequence, needs a parser and is not computed.

The parts are a table of the groups with Ca, Ce, I and the dependencies out of each that break the principle. The moves are the violating group pairs, ranked by the dependencies they carry times the difference in instability, each with up to three of its dependencies, which enter the combined list as cuts; and the hubs, files whose fan-in and fan-out are both at or above the 90th percentile of the files and both at least 3, offered as splits.

Under this definition every layer between the top and the bottom has Ce > 0, since its files use the layers above, so a well-layered system can still show a middle layer as less stable than the layer that uses it. Read the violations as questions about those pairs, not as faults by themselves.

### Partition fit (Newman and Girvan; Bouwers, van Deursen and Visser)

*Sources.* M. E. J. Newman and M. Girvan, "Finding and evaluating community structure in networks", *Physical Review E* 69 (2004); E. Bouwers, A. van Deursen and J. Visser, "Dependency profiles for software architecture evaluations", ICSM 2011. Q is past any patent; the profiles are from an academic paper with, as far as is known, no patent.

The modularity Q takes the dependency graph as undirected and unweighted: with m edges, k_i the degree of file i and A_ij 1 when i and j are joined, Q = (1 / 2m) Σ over pairs in one group of (A_ij − k_i k_j / 2m). Dependencies inside groups raise Q; large groups are discounted by what they would hold by chance. One group gives 0, two separate equal cliques 0.5. The share of edges that stay inside groups is printed beside it as the plain reading.

The dependency profiles sort the files of a group by how their dependencies cross its boundary: hidden (none cross), inbound (used from outside only), outbound (uses outside only), transit (both). The share of hidden files is the second grade of the section.

The moves are single-file moves: for each file and each group that holds a neighbour of it, aji recomputes Q with the file moved and lists the ten largest gains, with the file's neighbours there and at home; and the transit files with the most crossing traffic, offered as splits into an interface part and an internal part.

### Test reach

A folk measure; the SIG test-quality model has a version. A project file names its tests with `<tests glob="..."/>` (Section 5). They stay out of the score, and aji reads their dependencies, resolving them together with the production files so that a reference resolves as it would in the build; the production dependencies themselves are the ones found without the tests, so a test file never changes them.

A production file is reached when a test depends on it directly or on a file that reaches it through production dependencies. In C++ a test includes headers and sources are linked, so the share is taken over the headers alone (by extension: `.h .hpp .hh .hxx .inl .ipp`) and the section says so; in Java every file counts. The parts are the share per layer, the unreached files by folder, and the unreached files that the most other files depend on, where a test would reach the most. The moves are `TEST folder` for every folder none of whose countable files is reached.

### The combined list of moves

MOVES THAT HELP MORE THAN ONE MEASURE takes every cut and move suggested above, tries each one alone on the model, and recomputes all six grades: the M-score, NCCD, the stable-direction share, Q, the hidden share and test reach. A cut drops the dependency. A move gives the file the other group and, for the M-score, the layer that most files of that group have (or the layer itself under `--group layer`); a move that adds an upward dependency is marked. Test reach is recomputed for cuts only, since a move changes no dependency, and a cut can take a file out of a test's reach.

A grade counts as improved or worsened when it changes by at least 0.001 (0.1 points for a share); smaller changes are what one dependency more or less does by itself and are shown as unchanged. The list is ranked by the number of measures improved, then by the number worsened (fewer first), then by the gain in M-score points. The table shows `+`, `-` or `.` under each measure, the measures that asked for the move, and the changes themselves; the first twenty are printed and all of them go to `moves.csv`. The splits and the tests, which the model cannot be put through, follow as advice with the measure that asked for each.

### Reference figures (8 November 2026, default options)

| Project | Files | Deps | M-score | NCCD | CCD | Direction | Q | Hidden | Test reach |
|---|---|---|---|---|---|---|---|---|---|
| expert-goggles (component groups) | 335 | 677 | 85.691 % | 1.963926 | 4880 | 91.429 % | 0.556049 | 43.284 % | 94.512 % of 164 headers, 115 tests |
| HexKrieg (package groups) | 102 | 557 | 84.136 % | 2.750935 | 1614 | 99.163 % | 0.031110 | 1.961 % | 96.078 % of 102 files, 68 tests |
| aji (package groups) | 39 | 179 | 71.526 % | 2.110686 | 367 | 89.677 % | 0.039949 | 0.000 % | not declared |

What the reports show, in brief. On expert-goggles the heaviest dependencies are the foundation headers (`types.hpp` is reached by 304 of 335 files), and the one cut that lowers CCD the most is `plan.hpp -> request.hpp` in the orchestration headers (CCD 4880 to 4198), which the M-score also rewards (+0.500 points); Martin's reading finds the orchestration headers depending on the less stable engines headers; Q is 0.556 over the components, with `solver_contract.hpp` the one foundation header whose neighbours are mostly in engines; 94.5 % of the headers are in some test's reach, and the headers kept in `src/` folders are the ones that are not. HexKrieg's packages are many and small, so Q is near 0 and almost nothing is hidden; its one weak point by these measures is NCCD 2.75, from a deep engine. aji's own figures moved with the new packages: 39 files, 179 dependencies, M-score 71.526 % (75.155 % before them, Section 10), with no layering violation.

## 13. The text of a project: units, findings, fixes and origin (4 December 2026)

Sections 1 to 12 read the dependency graph alone. `--findings report` makes aji read the text of the project as well. This section describes what is built: the infrastructure of `PLAN-slop.md`, Sections 1 and 2, and the first six of its 25 rules, which are the rules on comments. A run reports what those six rules find, the three grades of the text, of which erosion needs no rule, and, with `--provenance`, the share of the code that was written with an AI tool. The default is `--findings off`, and with it every output is what it was before (see "No change to what was there" below).

The ideas come from the sources named in `PLAN-slop.md`. No code of another tool is used.

### Units

The lexer can keep the comments and gives every token its position in the text. From the tokens of a file, `aji.shape` finds:

- the **comment blocks**: a run of line comments on adjacent lines, or one block comment, with its prose (the text without the markers), and whether it is the file header, a documentation comment, or a comment behind code;
- the **functions** that have a body: name, parameters, the words of the declaration (modifiers, annotations, qualifiers), the lines, the statements at the top level of the body, the deepest nesting of control blocks, and the cyclomatic complexity, counted as 1 plus the number of `if`, `for`, `while`, `case`, `catch`, `&&`, `||` and `?`;
- the **line counts**: every line is a code line, a comment line or a blank line.

No parser is used. A function is recognised by its form: outside any function body, a name, a parameter list, and an opening brace. Lambdas, anonymous classes and local classes belong to the function around them. A test macro such as `TEST(Suite, Name)` is a function named `Suite.Name`. Three limits follow. The `&&` of a C++ rvalue reference and the `?` of a Java wildcard are told from the operators by their neighbours, which is right for the common forms and not for all. A macro that hides a brace, or conditional compilation that opens a brace twice, leaves the braces of a file unmatched; such a file is reported as one "whose functions were not found", and its comments and line counts are still read. A constructor's initializer written with braces is handled; other uses of a brace before a body are not.

### Findings and fixes

A rule reports a finding (rule, file, lines, strength from 0 to 1, reason) together with a fix. A fix is of one of three classes.

| Class | What it is | How it is tried |
|---|---|---|
| Patch | Edits to the text of the file | Applied in memory and lexed again. The finding must be gone and no new finding may appear. If the code tokens are the same before and after, the patch changed comments or spacing alone and is **proved safe**. Otherwise the braces must still match and the dependencies of the file must be as they were (unless the fix says that it changes them); the patch **passed**, which means checked on tokens and not compiled. A patch that fails becomes advice, with the reason. With `--findings fixes` the patches of C++ that passed are then compiled (Section 25). |
| Move | A change to the model: `INLINE`, `MERGE`, `DELETE`, or `EXTRACT` | The rule states what the change does as a delta (files and dependencies added and removed, and the change to the counts behind the text grades). The move joins the combined list of Section 12 and is tried there. |
| Advice | Text for a person, with a sketch where one can be generated | Not tried. |

aji never applies a fix. With `--findings fixes` it writes `fixes/RULE.patch`, a unified diff for each rule that `git apply` accepts, and `brief.md`, the findings that have no patch, each with its lines of context and the advice, for a person or a coding agent.

A comment `aji:ignore RULE reason` removes the finding of that rule on its own line or on the line after it. A suppression that gives no reason, or names no rule, removes nothing and is itself reported. A comment that mentions the form in code marks or quotation marks is no suppression. A project file switches a rule off with `<rule id="..." enabled="false"/>`. A rule that describes the project's own style switches itself off: with recorded provenance, when it fires in the lines from before the adoption date at or above a stated rate; and in any case when more than a stated share of the files have a finding, since a convention can be put on old files late.

The table of the rules, the 25 of the plan and the three of the author's style, with identifier, family, tier and cap, is `aji.slop.Rules`. `aji.slop.grades.Rulebook` lists the rules that are written; each is one class of `aji.slop.rules`. The tiers and caps are first settings after aislop and are replaced by measured figures when the calibration has labelled code.

### The rules that are written (4 December 2026)

This section describes the first six rules, those on comments; Sections 16 to 19 describe the others. Their word lists are in `aji.text.Words` and are aji's own; the ideas come from aislop and code-provenance. Every patch of the six changes comment text alone and is proved safe: the code tokens are the same before and after. When a deleted comment stood between two blank lines, the patch takes one of them as well. A licence notice is exempt from rules 1, 3, 4 and 6 wherever it stands.

**Rule 1, `process-comment`.** A comment about the process that produced the code. It refers to a prompt, a plan of work or a review ("as per the requirements", "step 2 of the plan"), or it tells the history of a change ("previously this used a loop", "was renamed from", "no longer needed"). A reader of the code as it stands has no use for either, and the history belongs in the commit message.

- The comment is cut into sentences, and each sentence is matched against four lists of phrases: prompt and history, each in a sure and a less sure form. A finding from the less sure lists alone has strength 0.6.
- Three things are not found: a comment that states a reason, cites a ticket or carries a documentation tag; a phrase between quotation marks; and "no longer needed" after "when" or "if", which describes the running program.
- The fix is a patch that deletes the comment when every sentence of it opens with such a phrase (within its first three words). Otherwise the comment also describes the code, and the fix is advice to take the history out and keep the rest.

**Rule 2, `restating-comment`.** A comment that says what the statement below it says, such as "Initialize the counter" above `counter = 0`.

- A candidate is a comment of one line inside a function body, directly above code, of at most 60 characters, that opens with one of about 90 verbs (in the base form, or in -s or -ing) and holds no code character. A comment above a declaration is documentation and is no candidate.
- A candidate is reported when the statement below it holds at least half of its words. The verb counts when the statement holds what stands for it in code: an assignment for "Initialize" or "Set", `for` or `while` for "Loop", `if` or an assertion for "Check" or "Verify", `new` for "Create", a call for "Execute". Every other word counts when it is a word of a name in the statement. The share of words held is the strength of the finding.
- The test follows Louis et al. (2018), who call a comment redundant when the code predicts it; aji counts shared words in place of their trained model.
- The fix is a patch that deletes the comment.
- Options in the project file: `overlap` (0.5), `maxLength` (60), and `share` (0), which reports the findings of a file only when they number more than that share of its code lines.

Rule 2 departs from the plan. The plan reported every candidate of a file once the candidates passed 2 % of its code lines, and did not compare the words. On the five projects the form alone gave 25 candidates, most of which head a paragraph of code and say what the paragraph is for. The comparison of words keeps the 9 that restate a statement, so the threshold on the file became an option that is off.

**Rule 3, `narration-comment`.** A comment that narrates. It has two forms.

- *A narration opener* above a declaration: "This method…", "It handles…", "Helper function to…", "Responsible for…". The opener tells the reader that a method is a method. The fix is advice to say what the declaration does not show, such as the reason, the unit or the constraint.
- *A step header* inside a function body: "Step 2:", "First,", "Then,", "Finally,", or a number as in "1." The fix is a patch that takes the mark out and keeps the words ("Step 1: drop the totals" becomes "Drop the totals"), or deletes the comment when the mark is all of it. A mark without a number has strength 0.6.
- A step header in a function of cyclomatic complexity above 10 is left alone. It marks a place where rule 20 can cut the function, and rule 20 will use it.
- A comment that states a reason, cites a ticket or carries a documentation tag is exempt.

Rule 3 departs from the plan in two ways. The plan also found the openers "Represents", "Holds", "Manages" and "Encapsulates"; on the five projects those matched ordinary documentation written by a person, in the third person that Javadoc asks for, so they are left out. The plan deleted a comment whose every sentence is an opener; such a comment still says what the thing is for, so the fix for an opener is advice, and rule 5 deletes the comment that says no more than the name.

**Rule 4, `section-decoration`.** Decoration in a comment: a rule (a line of six or more of `- = * # ~ _ + /` and nothing else), a framed title (`=== Title ===`, or a title between two rules), and, outside function bodies, a numbered header such as "Phase 1: parsing".

- The fix is a patch that deletes the rules and keeps each title as a plain comment. A rule that shares its line with the start or the end of a block comment gets advice.
- A rule inside a comment of two or more lines of prose is left alone: there it underlines a table or sets off a formula.
- A comment that names a licence is exempt, wherever it stands, so the rule lines around a copyright notice are not found.
- The rule gives way to the style of the house. The engine switches it off when the project's code from before the adoption date does the same at 2 or more times in 1000 lines, or when more than half of the files have a finding. A project can also switch it off in its project file, as `projects/aji.aji.xml` does.

**Rule 5, `doc-restates-name`.** A Javadoc or Doxygen comment, directly above a declaration, that says only what the name says: "Gets the name." above `getName()`, or the tag `@param name the name`.

- The summary is the text before the first tag. It restates when it holds no number and every word of it, apart from small words and filler such as "gets", "returns" and "the given", is a word of the declared name, of the type that owns it, or of a parameter.
- A `@return` tag restates on the same test. A `@param` tag restates when its text holds only words of the parameter's own name. A tag with no text says nothing.
- When nothing in the block says more than the names, the fix is a patch that deletes the block. When the summary says something and some tags restate, the fix is a patch that deletes those tags.
- When the summary restates beside a tag that says something, the fix is advice.
- With `keepDocBlocks="true"` in the project file no block is deleted, and the fix is advice to add the unit, the range, who owns the object, or whether null is allowed. A patch names what it leaves to the reader: whether the project or its build asks for a comment or a tag there.

**Rule 6, `placeholder-remark`.** A remark that the code is not finished.

- *A placeholder phrase*: "in a real implementation", "for now", "simplified version", "is a placeholder", "not implemented", and about 15 more (`Words.PLACEHOLDER`).
- *A mark of work left to do*, TODO, FIXME, STUB, XXX or HACK, at the start of a comment line, in a comment that cites no ticket. Its strength is 0.5, since careful projects write such marks too.
- No patch can finish the work. The fix is advice to finish it, or to record it as a work item and cite the item. The advice gives the number of files that depend on the file, by which the items can be ranked.

Precision. Every finding of each rule on the five projects was read, except those of rule 4, of which 20 were read. The counts include test files:

| Rule | expert-goggles | HexKrieg | clever-monkey | aji | Right |
|---|---|---|---|---|---|
| `process-comment` | 1 | 3 | 11 | 0 | 14 of 15 |
| `restating-comment` | 1 | 8 | 2 | 0 | 11 of 11 |
| `narration-comment` | 0 | 6 | 1 | 0 | 7 of 7 |
| `section-decoration` | 139 before it was switched off | switched off | switched off | switched off | 20 of 20 read |
| `doc-restates-name` | 0 | 4 | 16 | 3 | 23 of 23 |
| `placeholder-remark` | 2 | 2 | 20 | 0 | 23 of 24 |

- Rule 1: the wrong finding is "the plan is not the even start it used to be" in a test of expert-goggles, where "used to be" describes a plan during a run. Its fix is advice, so no patch deletes it.
- Rule 2: two of HexKrieg's eight stand behind a step mark ("2. Execute combat…"), which rule 2 reads past since rule 3 exists.
- Rule 4: expert-goggles has no code from before the adoption date and has the decoration in 46 of its 542 files, so the rule did not give way by itself there. Its project file now switches the rule off, on the evidence of the next subsection. HexKrieg and one part of clever-monkey do the same in their older code (11.2 and 16.1 times in 1000 lines). In the other part of clever-monkey 157 of 183 files end with a rule line.
- Rule 5: the three findings in aji were tags such as `@param module the module`. They are corrected in aji's source, and aji now has none.
- Rule 6: the wrong finding is "Cost is a placeholder" in expert-goggles, which describes an argument that is not used. 22 of the 24 are TODO marks.
- `git apply --check` accepts every patch file.

Rule 1 was the first rule with a measured weight. In the NWUtilities and DESim part of clever-monkey it fires 9 times in the 2512 non-blank lines recorded as AI-written and once in the 8265 lines that are a person's by the date: 3.58 against 0.12 in 1000 lines, which gives the weight 3.0, the limit. Rules 5 and 6 go the other way there: 0.40 against 1.81, and 0.40 against 1.94, with weights near -1.4. The empty `@return` tags and the TODO marks of that code are a person's. A finding of those two rules is a matter of quality, and in this project it counts against an AI origin. The other projects have too few findings in labelled lines for a weight.

### What the six rules find in older code by one person (4 December 2026)

Ben named three repositories as his own work: the C++ of pershing and panj, some of it twenty years old, and the Java of fluffy-robot. aji was run on them with a project file that declares no layers, `--findings report --provenance git`, and the adoption date. The figures are findings in 1000 non-blank lines that are a person's by the date:

| Rule | pershing (281,063 lines) | panj (55,742) | fluffy-robot (2273) |
|---|---|---|---|
| `process-comment` | 0.10 | 0.07 | 0 |
| `restating-comment` | 0.56 | 0.52 | 3.96 |
| `narration-comment` | 0.31 | 0.02 | 0 |
| `section-decoration` | 19.7, switched off | 9.0, switched off | 13.6, switched off |
| `doc-restates-name` | 0.04 | 0 | 0.88 |
| `placeholder-remark` | 0.85 | 1.13 | 1.32 |

- Titled rules of dashes are this author's way of dividing a file, in C++ and in Java. `projects/expert-goggles.aji.xml` therefore switches rule 4 off; that repository has no code from before the adoption date from which aji could learn it.
- 52 of the 87 findings of rule 3 in pershing are comments that open "now,", "finally," or "first," in lower case. That part of rule 3 marks this author's habit.
- Short restating comments and TODO marks without a ticket occur in this author's code at about one in 1000 to 2000 lines.
- Rule 1 is rare in it: one in 10,000 lines, against 3.58 in 1000 in the AI-written lines of clever-monkey. Of the six rules it is the one that separates the two.
- The run found a fault in rule 1, which is corrected: 48 of its 75 findings in pershing were comments such as "(old code for Germany)" on an enumeration, where "code" is a number. "old code" followed by "for" or "of" is no longer found.
- fluffy-robot has 11,044 code lines, of which git dates 1873 before the adoption date; the rest were last changed later by commits without a mark. A baseline taken from it needs the author's word in place of the date.

A baseline from another repository is not built: aji compares the lines of one repository with one another.

### The three grades of the text

Each is lower when better and covers the production files (tests, generated files and vendored files are counted apart).

- **Finding density**: weighted findings per 1000 code lines. A finding weighs its strength times the weight of its rule's tier (1.0 strict and standard, 0.75 maintainability, 0.5 style, 0.25 advisory). The sum of one rule is capped at its cap times max(1, files / 10).
- **Erosion** (Orlanski et al., SlopCodeBench, 2026): the mass of a function is its cyclomatic complexity times the square root of its code lines. Erosion is the mass of the functions with complexity above 10 divided by the mass of all functions.
- **Duplication**: the share of code lines inside a duplicate. It is 0 until the two rules that find duplicates exist.

With six rules written, the finding density is 0.033 for expert-goggles (0.981 before rule 4 was switched off there), 0.429 for HexKrieg, 0.088 and 2.249 for the two parts of clever-monkey, and 0 for aji.

With `--findings` the combined list of moves has nine columns: the six of Section 12 and these three.

### Provenance and origin

`--provenance git` runs `git log` and `git blame` in the project root; git is needed at run time for this option alone and only reads. A line is:

- **AI-written** when the commit that last changed it carries a mark of an AI tool: a `Co-Authored-By` trailer naming one, a "Generated with" line, or an author that is an agent (`aji.text.Words.AI_COMMIT_MARKS`; a project adds patterns with `<provenance ai="..."/>`);
- **a person's** when that commit has no mark and precedes the adoption date (`<provenance adopted="2026-07-01"/>` in the project file, or `--adopted`);
- **not recorded** otherwise.

Where a commit is marked and also precedes the adoption date, the mark decides: the lines are AI-written, and the report counts them. A mark is evidence about its own commit, and the date is an assumption about the whole project. The record is a lower bound: a commit made with an AI tool and without a mark is not recorded.

Section ORIGIN gives the share of AI-written code lines as an interval. The lower end counts the lines recorded as AI-written and those estimated so; the upper end adds the unknown lines. The estimate weighs the findings in the function that holds a line by the weight of each rule, which `calibration.csv` takes from the rule's rate in the two kinds of labelled lines. Until rules exist no rule has a weight, and every line without a record is unknown. The section also gives the share by layer and for the modules that lose the most M-score points. It describes the code and suggests no move.

`provenance.csv` holds the labels, and `--provenance FILE` reads such a table in place of the git history, so that a run can be repeated without git. Since Section 21 the table also names the commit of each run of lines.

### The estimate tried on lines whose author is known (4 December 2026)

The estimate judges a function by its findings, and the record of a line plays no part in that. ORIGIN therefore also shows what the estimate says of the lines whose author is recorded: how many of the lines that are a person's it calls AI-written, which are the false positives, and how many of the lines recorded as AI-written it finds. `measures.csv` has the two rates as `ai_false_positive_rate` and `ai_found_rate`.

A project whose lines are all a person's has no AI-written lines from which to measure weights. `--calibration FILE` takes the weights from the `calibration.csv` of another run. A trial with another project's weights is a fair one; a trial with the project's own weights flatters.

The only weights that exist so far are those of the NWUtilities and DESim part of clever-monkey: rule 1 at +3.0, rules 5 and 6 near -1.4, the others 0. Tried with them:

| Code | Lines of a person's | Judged AI-written (false positives) | Lines recorded as AI-written | Found |
|---|---|---|---|---|
| pershing, Ben's own C++ | 202,089 | 777, 0.384 % | 0 | |
| panj, Ben's own C++ | 45,412 | 65, 0.143 % | 1703 | 27, 1.585 % |
| HexKrieg | 1926 | 2, 0.104 % | 9887 | 5, 0.051 % |
| expert-goggles | 0 | | 6318 | 0, 0 % |
| clever-monkey, `dcvrp-logadj` | 4387 | 0, 0 % | 3240 | 0, 0 % |
| clever-monkey, `nwu-desim` (its own weights) | 3488 | 188, 5.390 % | 1447 | 48, 3.317 % |

- The false positive rate on pershing is 0.384 % of the code lines: 11 of its 9904 functions hold a comment that rule 1 takes for the history of a change.
- The estimate finds almost none of the AI-written code: between 0 % and 1.6 % of the lines outside the project it was calibrated on. On HexKrieg it calls a larger share of a person's lines AI-written than of the AI-written lines.
- The estimate therefore tells nearly nothing yet, and the share of AI-written code rests on the record alone. The reason is that one rule carries the whole estimate, and that rule fires about once in 300 AI-written lines.
- The 5.4 % in the last row comes from old functions into which an AI-written change put a comment: the comment's line is AI-written, and the estimate gives its verdict to the whole function.
- The style profile of Section 14 separates the two kinds of code far better than the six rules do. Section 15 describes the estimate built on its features and on the rules together, which replaces this one where a project names both sides. The figures of this subsection are those of the estimate by weights, with a function counted by its lines one by one; ORIGIN now counts a function by the greater part of its lines.

To repeat the trial on pershing, with `$C` for the folder of aji's classes:

```bash
java -cp "$C" aji.app.Main baselines/pershing.aji.xml --out "$WORK/pershing" --quiet \
    --findings report --provenance git \
    --calibration baselines/clever-monkey-nwu-desim.calibration.csv
```

`baselines/clever-monkey-nwu-desim.calibration.csv` is the table that a run on `clever-monkey/aji/nwu-desim.aji.xml` with `--findings report --provenance git` wrote on 4 December 2026, kept so that the figures above can be had again. The lines "False positives" and "Found" of the section ORIGIN are the result.

### Options, project file and outputs

| Option | Use |
|---|---|
| `--findings off\|report\|fixes` | Off (default); the sections FINDINGS and ORIGIN and the tables; or those and the patch files and the brief. Needs a project file and `--measures all`. |
| `--rule ID[,ID]` | Run these rules alone. |
| `--provenance none\|git\|FILE` | Who wrote each line (default none). |
| `--adopted DATE` | The adoption date, overriding the project file. |
| `--calibration FILE` | Weigh the rules as the `calibration.csv` of another run states. Needs `--provenance`. |

| Project file line | Meaning |
|---|---|
| `<generated glob="..."/>`, `<vendored glob="..."/>` | Files left out of the findings and counted apart. A file is also generated when its first 512 characters hold `@generated`, `DO NOT EDIT`, `generated by` or `automatically generated`, or when a folder named `generated` holds it. These files stay in the dependency model. |
| `<entry glob="..."/>` | Files meant to have no users: programs, plug-ins, tools. |
| `<provenance adopted="DATE" ai="PATTERN"/>` | The adoption date; an extra mark of an AI commit. |
| `<rule id="ID" enabled="false"/>` | Switches a rule off; other attributes are the rule's thresholds. |

| File | Contents |
|---|---|
| `findings.csv`, `fixes.csv` | One row for each finding and for each fix. |
| `fixes/RULE.patch`, `brief.md` | With `--findings fixes`. |
| `origin.csv`, `calibration.csv` | With `--provenance`: code lines by who wrote them, for each file; the rate of each rule in the labelled lines. |
| `provenance.csv` | With `--provenance git`: the labels, as runs of lines. |
| `measures.csv` | Gains `finding_density`, `erosion`, `duplication`, and with provenance `ai_share_low` and `ai_share_high`. |

A run from a `<system>` model has no text, and its section says "FINDINGS: not available".

### No change to what was there

Before this work the outputs of aji were recorded for 14 runs: expert-goggles under seven sets of options, the two project files of clever-monkey under five, and HexKrieg under two. After it, with the default options, 102 of the 110 files are the same byte for byte, and the other 8 differ in one line each: the list of measures that asked for a move ("asked by"). That list was in an order that varied from run to run of the unchanged aji (5 of 8 runs gave "direction reach" and 3 gave "reach direction"), because `Trials.Trial` copied a sorted set into a set without an order. It is now in alphabetical order. With that list sorted on both sides, all 110 files are the same. With `--findings fixes --provenance git`, the 13 runs that are valid only add to the default output: the same report before the new sections and after the moves, the same `modules.csv` and `model.xml`, and the same six grades for every move. The records and the two scripts that compare them are in `aji-out/regression-2026-12-04`.

### Reference figures (4 December 2026, `--findings report --provenance git`)

| Project | Files read | Functions | Erosion | Recorded as AI-written | A person's by date | AI-written share |
|---|---|---|---|---|---|---|
| expert-goggles | 404 production, 138 tests | 2038 | 70.684 % | 6318 lines | 0 | 11.754 % to 100 % of 53,752 |
| HexKrieg | 112, 84 | 1414 | 48.433 % | 9887 | 1926 | 62.081 % to 87.907 % of 15,926 |
| clever-monkey, `dcvrp-logadj` | 112, 71 | 1172 | 47.517 % | 3240 | 4387 | 19.072 % to 74.176 % of 16,988 |
| clever-monkey, `nwu-desim` | 67, 38 | 589 | 31.325 % | 1447 | 3488 | 21.314 % to 48.834 % of 6817 |
| aji | 89 | 728 | 69.877 % | 25 | 0 | 29.029 % to 98.551 % of 13,249, with the estimate of Section 15 |

The functions of every file were found in all five. The adoption date is 2026-07-01 for all Java and C++ in ghub-per, which Ben set on 4 December 2026; clever-monkey's two project files carry the same line. The first commits marked as AI-written in HexKrieg and in clever-monkey are dated 6 July 2026, so no marked commit precedes the date. The date was first set to 2026-08-01, and 6395 lines of HexKrieg and 3616 and 1612 of the two parts of clever-monkey then came from a marked commit before it; Ben decided the same day that in such a case the mark decides. With the later date the unmarked commits of July 2026 counted as a person's, and the upper ends were 83.499 %, 65.511 % and 45.196 %.

The lower end for `nwu-desim` includes 6 lines that the estimate counts as AI-written, by the weight of rule 1; in every other row the estimate adds nothing yet.

aji on aji, on 23 December 2026, with the package `aji.clang` and the proof of Section 25: 159 files, 1078 dependencies, 12 layers, M-score 77.784 %, NCCD 3.641451, direction 92.284 %, Q 0.035117, no layering violation; erosion 59.918 % (217 of 1545 functions above complexity 10), duplication 0.075 %. On 22 December 2026, after its longest functions were divided and its packages set out as in Section 11: 138 files, 986 dependencies, 12 layers, M-score 80.319 %, NCCD 3.715652, direction 93.645 %, Q 0.008287, no layering violation; erosion 63.663 % (217 of 1300 functions above complexity 10, and none above 20 outside the tests), duplication 0.085 %.

On 6 December 2026, with the rules of Sections 23 and 24, it had 121 files, 897 dependencies, 11 layers, M-score 77.239 %, NCCD 4.192948, direction 91.604 %, Q -0.014120, no layering violation; erosion 76.991 % (218 of 1079 functions above complexity 10), duplication 0.092 %. With the rules of Section 23 alone it had 119 files, 878 dependencies and 77.335 %. On 4 December it had 116 files, 852 dependencies, M-score 77.296 %, NCCD 4.139088, direction 91.546 %, Q -0.007172, erosion 76.213 % (186 of 977 functions) and duplication 0.102 %. Before the estimate by commit of Section 21 it had 112 files, 803 dependencies and 79.007 %; after it, 113 files, 823 dependencies and 78.311 %. Before Stage 3 it had 99 files, 649 dependencies and 78.161 %; after it, 104 files, 709 dependencies and 77.817 %. With its Java baseline, rule 26 finds 350 of aji's own functions without a blank line between their phases. (77 files and 76.847 % before the style profile of Section 14; 68 files, 378 dependencies, 10 layers and 75.973 % before the rules; 72 files and 76.438 % with two rules).

## 14. The style profile: how the code is written, against a baseline (4 December 2026)

Section 13 looks for particular faults. This section measures how code is written, trait by trait, so that the code of a project can be compared with code that its owner calls his own style. It was built at Ben's request, outside the plan of 25 rules. With `--findings report` or `fixes` the report gains the section STYLE, after ORIGIN, and the output folder gains `style.csv`.

### Features

A feature is a quotient of two counts, hits over base. Counts add, so the feature of several files, or of several repositories, is read from the sums. There are 34, of three kinds (33 until erosion was added, Section 21): a *share* (the part of the base that has the trait), a *rate* (occurrences in 100 or 1000 lines), and a *mean*.

| Group | Features |
|---|---|
| Braces and layout | `braced-bodies` (bodies of `if`, `else`, `for`, `while`, `do` in braces); `function-brace-own-line`; `control-brace-own-line`; `cuddled-else` (`} else` on one line); `space-after-keyword`; `blank-lines-in-bodies` (in 100 code lines of bodies); `functions-with-blank` (functions of 8 or more code lines with a blank line inside); `long-lines` (over 100 characters); `tab-indent` |
| Comments | `comment-lines` (in 100 code lines); `trailing-comments`; `block-comments`; `lower-case-comments`; `commented-functions`; `comments-in-bodies` |
| Names | `name-length`; `short-names` (3 letters or fewer); `underscore-names`; `camel-names` |
| Expressions | `parenthesized-operands` (`&&` and `||` with a parenthesis on both sides); `return-parenthesized`; `ternaries` (in 1000 code lines) |
| Structure | `complex-functions` (complexity above 10); `decisions` (in 100 code lines of functions); `long-functions` (over 50 code lines); `deep-functions` (nesting of 4 or more); `function-length`; `early-exits` (an `if` whose body begins with `return`, `continue`, `break` or `throw`); `null-checks`; `catch-blocks` (the last three in 1000 code lines) |
| Namespaces and imports | `qualified-names` (a name written with its namespace or package, in 1000 code lines); `repeated-qualifier` (namespaces or packages written out more than 5 times in one file, of those written out at all); `repeated-outer-names` (Java names written with their outer class that belong to a name written so more than 5 times in one file, of all the names written with their outer class; Section 23); `wildcard-imports` (Java) |

`style.csv` names each feature in full and gives both counts for every set of lines.

The counts come from the tokens, the comment blocks, the functions and the lines, with no parser, so each is defined by the tokens around a place. Four limits follow. A name is an identifier that begins with a small letter and is not a keyword, a call, a member or a qualifier, counted once in a function; a type written in small letters, such as `string` after a `using`, counts as a name. An operand of `&&` counts as parenthesized when a parenthesis stands on both sides of the operator, so a call on the left and a parenthesis on the right also counts. A body is in braces when the token after the condition is a brace. What belongs to a whole function goes with the greater part of the function's lines, and what belongs to a whole file with the greater part of the file's.

### A project's lines, counted apart

The production files of the project are counted three times over: the lines recorded as AI-written, the lines that are a person's by the date, and the rest (Section 13, "Provenance and origin"). Without `--provenance` every line is in the rest.

### A baseline from another repository

`--profile DATE` also writes `profile.csv`: the counts of every feature over the project's files as they stood in git in the last commit before DATE (the start of that day, UTC). The files of that commit are chosen by the project's own patterns, and its tests, generated files and vendored files are left out. `--profile now` takes the files on disk. A profile holds counts and no source text.

Reading a repository as it stood on a date is the direct form of the statement "everything before this date is my own work". Dating single lines with `git blame` loses most of such code when the files were changed again later: fluffy-robot has 9849 lines in its commit before 1 July 2026, and 2273 lines that git still dates before it.

`--baseline FILE[,FILE]`, or `<baseline file="..."/>` lines in the project file, name the profiles to compare with; several are added together. The folder `baselines/` holds three, each with the project file that wrote it:

| Profile | Code | Files | Non-blank lines |
|---|---|---|---|
| `baselines/pershing.profile.csv` | Ben's own C++, some of it twenty years old | 1260 | 268,648 |
| `baselines/panj.profile.csv` | Ben's own C++ | 263 | 55,304 |
| `baselines/fluffy-robot.profile.csv` | Ben's own Java | 72 | 9849 |

All three are as of 2026-07-01. The xtoys programs of Michael Creutz and TinyXML are left out of pershing; a generated parser and two headers by Richard Lesh are left out of panj. `projects/expert-goggles.aji.xml` names the two C++ profiles, and `projects/hexkrieg.aji.xml` and `projects/aji.aji.xml` the Java one. A profile of one language can be read for a project of the other; the counts are the same kind of thing, but function length and complexity differ between the languages for reasons that are not style.

### The comparison

STYLE compares the lines recorded as AI-written, when there are 300 or more of them, and otherwise all the lines, with the baseline. Without a baseline it compares the AI-written lines with the project's own lines that are a person's by the date. For each feature it gives the distance and a word for it:

- two shares by Cohen's h (Cohen, 1988), twice the arcsine of the root of one share less twice that of the other: 0.2 is a slight difference, 0.5 a clear one, 0.8 a strong one;
- two rates or two means by the logarithm of their ratio, with half an occurrence added to each count: the ratios 1.25, 1.5 and 2.

A share counted fewer than 30 times on either side, or a rate over fewer than 300 lines, is not compared. The features are listed with the furthest first. The measure describes the code and suggests no move.

### What it shows (4 December 2026)

expert-goggles, its 7508 lines recorded as AI-written against the C++ baseline of 323,952 lines; 25 of the 33 features differ:

| Feature | Baseline | AI-written |
|---|---|---|
| `blank-lines-in-bodies`, in 100 code lines | 20.89 | 0.37 |
| `functions-with-blank` | 70.7 % | 2.1 % |
| `parenthesized-operands` | 83.4 % | 0.8 % |
| `ternaries`, in 1000 code lines | 0.67 | 15.83 |
| `early-exits`, in 1000 code lines | 3.81 | 21.05 |
| `null-checks`, in 1000 code lines | 20.55 | 0.00 |
| `catch-blocks`, in 1000 code lines | 0.16 | 1.90 |
| `qualified-names`, in 1000 code lines | 55.75 | 241.53 |
| `lower-case-comments` | 84.7 % | 33.1 % |
| `comments-in-bodies`, in 100 code lines | 6.86 | 2.39 |
| `function-brace-own-line` | 30.2 % | 100.0 % |
| `decisions`, in 100 code lines | 11.86 | 20.27 |
| `braced-bodies` | 73.2 % | 62.8 % |

HexKrieg has lines of all three kinds, so the project's own older lines can be set beside the baseline (the Java profile, 9849 lines) and the 12,832 lines recorded as AI-written:

| Feature | Baseline | A person's by the date | AI-written |
|---|---|---|---|
| `blank-lines-in-bodies` | 11.49 | 12.63 | 2.48 |
| `functions-with-blank` | 58.0 % | 41.5 % | 18.7 % |
| `ternaries` | 5.09 | 7.27 | 23.97 |
| `early-exits` | 17.94 | 23.36 | 36.92 |
| `decisions` | 12.83 | 17.71 | 26.18 |
| `null-checks` | 14.06 | 24.40 | 34.69 |
| `braced-bodies` | 56.0 % | 45.6 % | 34.1 % |

In each row the older lines of HexKrieg lie nearer the baseline than its AI-written lines do. Two things the baseline says about its own author are worth noting. The bodies of `if` and `else` are in braces in 73 % of the cases in the C++ and 56 % in the Java, not in all. And the section banners, the comments that open in lower case and the parentheses around every operand of `&&` are that author's habits, which the AI-written code does not have.

### Not built

The profile now feeds the estimate of Section 15. It does not yet set the thresholds of the rules of Section 13, and no fix is offered or withheld on its evidence; those are C5 to C8 of `PLAN-slop.md`, Section 12.

### Options, project file and outputs

| Option | Use |
|---|---|
| `--profile DATE` or `now` | With `--findings`: also write `profile.csv`, the style of the project's files as they stood before DATE, or as they stand. |
| `--baseline FILE[,FILE]` | With `--findings`: the profiles to compare with, overriding the project file. |

| Project file line | Meaning |
|---|---|
| `<baseline file="..."/>` | A profile to compare with; the path is relative to the project file. Several lines add up. |

| File | Contents |
|---|---|
| `style.csv` | With `--findings`: one row for each feature, with its counts for the baseline and for the three kinds of line, the distance and the word for it. |
| `profile.csv` | With `--profile`: where the code came from, and the two counts of each feature. |

The self-test checks the 35 counts of a Java file and of a C++ file against values worked out by hand, the counts kept apart by who wrote the lines, the distances, the profile as a file, and the section. The project tests check that the counts of the three kinds of line add up, to within the rounding of the tables, to the profile of the files as they stand, and that a run which reads that profile as its baseline finds every feature the same.

## 15. The estimate: each function judged by style and by rules (4 December 2026)

The estimate of Section 13 added the weights of the rules' findings in a function. Tried on known authors it found almost nothing. This section describes its replacement, `PLAN-slop.md` Section 12, C1 to C4, which judges a function by how it is written (the features of Section 14) and by what the rules find in it, together.

### Two sides

The estimate needs two bodies of reference, each a profile:

- the **author's own code**: the baseline of Section 14, named with `<baseline file="..."/>` or `--baseline`;
- **lines recorded as AI-written**: a run with `--provenance git` writes `profile-ai.csv`, the counts over the lines that git records as AI-written, when there are 300 or more. Other runs name it with `<ai-profile file="..."/>` or `--ai-profile`.

A profile now also holds, for each rule that ran, the number of its findings and the lines they were found in. When a project names both sides, the estimate of this section replaces the weights of Section 13. Without them the old weights are used.

### The evidence of a function

For each of 18 features, and for each rule, the function's own counts are more likely under one side than under the other. The logarithm of the ratio of the two likelihoods is that feature's part of the evidence: a binomial likelihood for a share, a Poisson likelihood for a rate or for the findings of a rule, with one occurrence added to each count of a share and half a one to each count of a rate. No part may exceed 2.0 either way, so that no single habit decides. The parts are added.

- A function is **judged AI-written** at +4.0 or more, **the author's** at -4.0 or less, and is **not judged** between. `--threshold X` sets another value.
- A function of fewer than 5 code lines is not judged.
- The features that a formatter sets are left out: where a brace stands, `} else`, the blank after `if`, tabs, and the length of a line. They tell how a repository is configured and not who wrote a function. The 18 that are used: `braced-bodies`, `blank-lines-in-bodies`, `comments-in-bodies`, `lower-case-comments`, `trailing-comments`, `block-comments`, `commented-functions`, `short-names`, `underscore-names`, `camel-names`, `parenthesized-operands`, `return-parenthesized`, `ternaries`, `decisions`, `early-exits`, `null-checks`, `catch-blocks`, `qualified-names`. A feature or rule counted too rarely on either side (fewer than 30 cases, or 300 lines) is left out of a run.
- This is a naive Bayes classifier. It treats the features as independent, which they are not, so the sum is no probability. The threshold is justified by the error rates measured below and not by the arithmetic.

The verdict of a function goes to its lines that have no record, and so into the share of ORIGIN.

### The fixes that apply

The section ESTIMATE lists the functions judged AI-written, the surest first, each with the parts of its evidence and the number of fixes that the rules offer inside it. `judged.csv` has a row for every function. With `--findings fixes`, `fixes/ai-written.patch` holds the patches that apply to AI-written code: those whose finding starts on a line that git records as AI-written, or in a function judged AI-written. Where two of them overlap, the later is left out and named. aji applies none of them.

### The trial (4 December 2026)

ORIGIN tries the estimate on the functions whose author is recorded. A function counts as AI-written, or as a person's, when the greater part of its code lines is recorded so. In every row below, neither side of the estimate was taken from the code it is tried on.

The figures of this section and the next were measured again later on 4 December 2026, with the profiles written anew and a rule that gave way left out of the evidence (Section 21). The C++ figures did not move; those for Java moved by a little, and the tables hold the new ones.

C++, at the threshold 4.0:

| Tried on | Author's side from | AI-written side from | A person's functions judged AI-written | AI-written functions found |
|---|---|---|---|---|
| pershing | panj | expert-goggles | 0.69 % of 9904 (0.83 % of their lines) | |
| panj | pershing | expert-goggles | 1.57 % of 2295 (1.69 %) | 14.1 % of 78 (29.3 % of their lines) |
| expert-goggles | pershing and panj | panj | | 39.2 % of 283 (68.0 %) |

The same three at other thresholds:

| Threshold | pershing, false positives | panj, false positives | expert-goggles, found (functions, lines) |
|---|---|---|---|
| 3 | 1.63 % | 3.36 % | 47.7 %, 74.6 % |
| 4 | 0.69 % | 1.57 % | 39.2 %, 68.0 % |
| 5 | 0.23 % | 0.87 % | 31.8 %, 59.4 % |
| 6 | 0.09 % | 0.52 % | 26.1 %, 52.8 % |

Java, at 4.0, with fluffy-robot as the author's side:

| Tried on | AI-written side from | A person's functions judged AI-written | AI-written functions found |
|---|---|---|---|
| HexKrieg | clever-monkey | 1.09 % of 184 (1.70 %) | 3.6 % of 896 (10.4 %) |
| clever-monkey, `dcvrp-logadj` | HexKrieg | 1.69 % of 354 (3.10 %) | 8.1 % of 221 (18.3 %) |
| clever-monkey, `nwu-desim` | HexKrieg | 0 % of 299 | 8.0 % of 112 (21.5 %) |
| fluffy-robot as it stands | HexKrieg (author's side: the C++ profiles) | 2.42 % of 124 (2.67 %) | |

What the trial shows:

- **C++.** With the threshold at 4.0, the estimate calls 0.7 % of the functions of pershing AI-written, and finds 39 % of the AI-written functions of expert-goggles, which hold 68 % of their code lines. The old estimate found 0 % there. The larger functions are found more often than the small ones, so the share of lines is the better figure for an estimate of lines.
- **Java.** (Section 21 gives the remedy that was built: a commit judged as one unit.) The estimate finds 4 % to 8 % of the AI-written functions. Two things work against it. The author's side is small, 9849 lines against 323,952 for C++. And the AI-written code of the Java projects is not written alike: its braces and its names follow each project, so the profile of one project's AI-written lines describes another's poorly. The Java figures are not good enough to rest an estimate on.
- **panj.** Only 14 % of its 78 AI-written functions are found. They were written into a body of the author's own code, and a tool that changes old code follows much of the style around it.
- **What the estimate measures.** It measures style, not authorship. Code by another person, or by the author in a new style, will look AI-written, and AI-written code that follows the author's style will not. It should be used only with a baseline from the project's own authors.

### The limit on false positives

Ben set the limit on 4 December 2026: at most 5 % of the author's own code may be judged AI-written. He also judged the result for expert-goggles, 50 % to 97 %, good enough, and withdrew a wish that its lower end reach 90 %; expert-goggles is known to be AI-written almost throughout.

At the default threshold of 4.0 every trial above is inside the limit. By code lines of a person's functions: pershing 0.83 %, panj 1.69 %, HexKrieg 1.70 %, clever-monkey 3.10 % and 0 %, fluffy-robot 2.67 %.

A threshold of 3.0 finds more in C++ (47.7 % of the AI-written functions of expert-goggles, with 74.6 % of their lines) and keeps pershing at 1.50 % and panj at 3.56 %, but it puts HexKrieg at 6.85 %, over the limit. At 2.0 panj is at 5.94 %. The default therefore stays at 4.0. A C++ project of Ben's can be run at `--threshold 3` inside the limit.

The lower end for expert-goggles cannot reach 90 % by the threshold alone. About a fifth of its code lines lie outside any function that can be judged: declarations, and functions of fewer than 5 lines. A step that gave such lines the verdict of their file was begun and taken out again when the wish was withdrawn.

With the estimate, the share for expert-goggles is 50.2 % to 97.4 %, where the record alone gave 11.8 % to 100 %: 6318 code lines are recorded as AI-written, and 20,680 more lie in functions judged so. For HexKrieg it is 62.9 % to 86.1 %; the record alone gave 62.1 % to 87.9 %. These are the shares by functions alone; Section 21 gives them with the commits judged as well.

`projects/expert-goggles.aji.xml` names `baselines/panj.ai.profile.csv` as the AI-written side, and `projects/hexkrieg.aji.xml` the two profiles of clever-monkey, so that each project's own trial stays a fair one. The folder `baselines/` holds five such profiles, each written by a run with `--provenance git` on 4 December 2026:

| Profile | Lines recorded as AI-written |
|---|---|
| `expert-goggles.ai.profile.csv` | 7508 |
| `panj.ai.profile.csv` | 2198 |
| `hexkrieg.ai.profile.csv` | 12,832 |
| `clever-monkey-dcvrp-logadj.ai.profile.csv` | 3499 |
| `clever-monkey-nwu-desim.ai.profile.csv` | 1830 |

### Options, project file and outputs

| Option | Use |
|---|---|
| `--ai-profile FILE[,FILE]` | With `--findings`: the profiles of AI-written lines, overriding the project file. |
| `--threshold X` | The evidence at which a function is judged (default 4). |

| Project file line | Meaning |
|---|---|
| `<ai-profile file="..."/>` | A profile of lines recorded as AI-written; the path is relative to the project file. Several lines add up. |

| File | Contents |
|---|---|
| `profile-ai.csv` | With `--provenance git` and 300 or more lines recorded as AI-written: their counts, for other runs. |
| `judged.csv` | With both sides named: one row for each function, with its evidence, its verdict, the fixes inside it and the parts of the evidence. |
| `fixes/ai-written.patch` | With `--findings fixes`: the patches that apply to AI-written code. |
| `measures.csv` | `ai_false_positive_rate` and `ai_found_rate`, from the trial. |

The self-test works the parts of the evidence by hand for a share, a rate and a rule, and judges three small functions. The project tests check that every verdict of `judged.csv` follows from its evidence.

## 16. Two rules of the author's style (4 December 2026)

Rules 26 and 27 (`PLAN-slop.md` Section 12, C5 and C6) are matters of one author's style and not faults in general. Each runs only where the baseline of Section 14 shows the habit: the feature named below holds in at least half of at least 30 cases of the baseline. A project file can make one run without a baseline with `<rule id="..." always="true"/>`, and switch one off with `enabled="false"`.

**Rule 26, `no-blank-lines`.** A function of 8 or more code lines with no blank line inside. It runs where `functions-with-blank` is a habit of the baseline (70.7 % in Ben's C++, 58.0 % in his Java).

- The fix is a patch that puts a blank line where a phase begins, among the statements at the top level of the body: before a comment that stands on its own line above a statement; after a statement that is a block, such as a loop; and before a control statement that follows a plain statement.
- The patch adds line ends alone and is proved safe.
- Where the body has no such place, as in a run of plain statements, the fix is advice.

**Rule 27, `bare-operands`.** A comparison that stands bare as an operand of `&&` or `||`: `a == b && c < d` where the author writes `(a == b) && (c < d)`. It runs where `parenthesized-operands` is a habit of the baseline (83.4 % in Ben's C++; 4.3 % in his Java, so it does not run for a Java project of his).

- In C++ the operands and what they are come from Clang (Section 25). What follows holds for Java.
- An operand runs from the operator to the nearest thing that binds more loosely: another `&&` or `||`, an assignment, `?`, `:`, a comma, a semicolon, a brace, the enclosing parenthesis, `return`, or the arrow of a lambda.
- An operand is put in parentheses when it holds exactly one comparison outside any parentheses of its own. One in which `<` or `>` may belong to a generic type or a shift is left alone, so some comparisons stay bare.
- The fix is a patch. A comparison binds tighter than `&&` and `||`, so the meaning is the same. In C++ the patch is compiled, and the machine code must be the same (Section 25). In Java it is checked on tokens and not compiled, and it names the build as left to the reader.

On the real projects, 4 December 2026:

| Project | `no-blank-lines` | of them with a patch | `bare-operands`, all with a patch |
|---|---|---|---|
| expert-goggles (with tests) | 2081 | 1054 | 1026 |
| HexKrieg (with tests) | 742 | 554 | does not run |

`git apply --check` accepts the patch files. As a stronger check, both rules were made to run on a copy of aji's own source with `always="true"`; the two patches were applied in turn (275 and 456 places), and after each the copy compiled and passed aji's whole self-test. That check found one fault, since corrected: the operand of a Java lambda was taken to start before the lambda's arrow.

The patch file of each rule is written against the files as read. After applying one, run aji again before applying another that touches the same files.

## 17. Rules 7 to 12 and 14: failures discarded, and two redundancies (4 December 2026)

Stage 2 of `PLAN-slop.md`. `aji.text` reads what these rules share: `Blocks` the partner of every brace and the statements of a block, and `Catches` each catch clause with the try it belongs to.

| Rule | Finds | Fix |
|---|---|---|
| 7, `empty-catch` | A catch block with no statement. Exempt: a block that holds a comment; a caught variable named `ignored`, `ignore`, `expected` or `unused`. | Advice: handle the failure, rethrow it, or say in a comment why it may be ignored. An empty handler is sometimes right, so no patch. |
| 8, `catch-without-cause` | A catch block made of print or log calls alone, where a call writes to the console (`printStackTrace`, `System.out`, `System.err`, `std::cout`, `std::cerr`, `printf`) or no logger call names the caught variable. | A patch that adds the caught variable as the last argument, when every call is `log.LEVEL(...)` with the level trace, debug, warn, error or fatal. Otherwise advice. |
| 9, `catch-returns-default` | A catch block with no throw that calls nothing and ends by returning `null`, `false`, `0`, `-1`, an empty string or collection, `Optional.empty()`, `{}`, `nullptr` or `std::nullopt`. A block that holds a comment is exempt. | Advice, with the files that use this one. |
| 10, `catch-only-rethrows` | A catch block that is exactly `throw e;` for the caught variable, or `throw;` in C++. | A patch that removes the try and the clause and keeps the body, when the try has one clause, no `finally` and no resources, and whole lines can go. Otherwise advice. |
| 11, `broad-throws-or-catch` | A Java method that declares `throws Exception` or `throws Throwable` (not `main`, `close`, `call`, tests or overrides); a catch of `Exception`, `Throwable`, `std::exception` or `...` whose body neither throws nor names what it caught. | Advice, with the failures found by name: those made by `throw new` in the code, and the `throws` lists of the functions of the same file that it calls. The list may be incomplete. |
| 12, `redundant-guard` | (a) a test for null of a variable that the statement before assigned from `new`; (b) C++ `if (p) delete p;`; (c) a test for emptiness whose whole body is one loop over the same collection; (d) in Java, a cast of a parameter or local to the type it was declared with. | A patch that removes the test, or the cast, and keeps the rest; advice where whole lines cannot go. |
| 14, `local-returned-at-once` | `T x = expr; return x;` as the last two statements of a function, with `x` named nowhere else. Exempt: a declared type that differs from the return type. | A patch: `return expr;`. |

The patches of rules 8, 10, 12 and 14 change code. They are checked on tokens, those of C++ are compiled as well (Section 25), and each names the build and the tests as left to the reader. The fixture files of these rules were compiled with `javac` before and after their patches, without error.

Departures from the plan, each from the first run on real code:

- Rule 9 does not find a catch that calls something before it returns. In HexKrieg such a catch showed a message to the user and then returned null, which is a report.
- Rule 12 (a) requires that the statement before be a plain assignment; an assignment inside a block before the test does not count. Rule 12 (d) does not find a cast in front of a longer expression, as in `(Element) root.item(0)`, which casts what the expression gives.
- Rule 11 does not find a C++ catch-all that takes `std::current_exception()`, which keeps the failure.
- Rule 8 names no logger in its advice; the plan had it name the logger type that the most files import.

On the five projects, 4 December 2026 (counts with tests):

| Rule | expert-goggles | HexKrieg | clever-monkey | aji |
|---|---|---|---|---|
| `empty-catch` | 2 | 0 | 3 | 0 |
| `catch-without-cause` | 0 | 0 | 2 | 0 |
| `catch-returns-default` | 1 | 1 | 2 | 0 |
| `catch-only-rethrows` | 0 | 0 | 0 | 0 |
| `broad-throws-or-catch` | 4 | 32 | 2 | 2 |
| `redundant-guard` | 0 | 0 | 0 | 0 |
| `local-returned-at-once` | 0 | 0 | 55 | 0 |

- Every finding of rules 7, 8 and 9 was read, and all 11 are what the rule describes.
- Rule 11: 31 of HexKrieg's 32 are methods that declare `throws Exception`. The four in expert-goggles are catches of `std::exception` or `...` that handle the failure by another call or by setting a message; they fit the rule, and whether to narrow them is a matter of judgment.
- Rule 14: all 55 are in clever-monkey, most in lines that are a person's by the date; `git apply --check` accepts the patch file.
- Rules 10 and 12 find nothing in these projects after the corrections above; before them rule 12 gave five findings, all wrong.

## 18. Rules 13, 15, 16, 17 and 20: wrappers, copies and eroded functions (4 December 2026)

Stage 3 of `PLAN-slop.md`. These are the first rules whose fix is a move: a change that aji tries and does not write as a patch. Their moves stand in MOVES THAT HELP MORE THAN ONE MEASURE with the others, and rules 15 and 16 give the duplication grade its first lines. `Blocks` gained what these rules share: the variables that a run of tokens names and assigns, whether a jump leaves it, and a token with its literal set aside.

| Rule | Finds | Fix |
|---|---|---|
| 13, `thin-wrapper` | A function with at least one parameter whose body is one call that passes exactly its parameters, in order and unchanged. The call is unqualified, or qualified by a type, a namespace or `this`. Exempt: overrides, constructors, operators, tests, `main`, a call on a part of the object (`items.add(item)`), and a call of a name with a capital, which makes an object. | A move, `INLINE`: the callers call the inner function and the wrapper goes. Where the inner function is declared in one other file, each file that calls the wrapper gains a dependency on it, and the move is tried on the model. A wrapper whose removal would make a file depend on a lower layer is an interface and is not reported. |
| 15, `duplicate-across-files` | Two function bodies of at least 50 tokens, in two files, that are equal once each string, each number, and each parameter and local variable is replaced by a placeholder. Tests are not read. | A move, `MERGE`, with the place named. The file with the later copy uses the first copy, where it may depend on that file without an upward dependency or a cycle; else the other way round; else the function goes to a file both depend on, or to a new file in a layer at or above both. The advice counts the literals at which the copies differ, lists the names the copy uses and does not declare, and names those it assigns (Section 20). |
| 16, `duplicate-block` | Ten code lines, with at least seven different lines among them, that stand twice in one file without overlap, compared with strings and numbers set aside. Matches that follow one another are one block. Tests are not read. | Advice with a sketch: one function, with a parameter for each literal at which the copies differ. No sketch when a jump leaves the block or it assigns more than one variable that is used after it. |
| 17, `literal-only-repetition` | Five or more statements in a row that are equal once their literals are replaced and differ in at least one. Each has at least five tokens. Tests and the branches of a `switch` are not read. | Advice with a sketch: the table of the literals and the one statement of the loop. |
| 20, `eroded-function` | A function of cyclomatic complexity above 10, or above the option `complexity` of the project file. These are the functions of the erosion grade. | A move, `EXTRACT`, with up to three places to cut, the best first. Each is a run of statements in one block of the function, at any depth, with its lines, its complexity, what it leaves, and the names it takes. The first is tried on the erosion grade. A function with no such run gets advice that names its heaviest statement. |

The places to cut are found and ranked as in Silva, Terra and Valente, "Recommending Automated Extract Method Refactorings" (ICPC 2014), the method of their tool JExtract. The rule was first written from the idea alone and was rewritten on 4 December 2026 after the paper had been read.

- From the paper: a candidate is a run of statements that follow one another in one block, at any depth; it has at least 3 statements, counted with those of its own blocks, and leaves the function at least 3; it assigns at most one variable that other statements use. The candidates are ranked by the Kulczynski distance between what the candidate and the rest of the function depend on, `1 - (a/(a+b) + a/(a+c)) / 2`, where a dependencies are common, b the candidate's alone and c the rest's alone; the largest distance is best, and three are given.
- Where aji differs: it reads tokens, so it compares variables (names that begin with a small letter) and types (names with a capital and small letters) and not packages, and the score is the mean of those two distances. The paper leaves the remaining preconditions to Eclipse; aji asks that the run hold no `return` or `goto` and no `break` or `continue` that leaves it, which is rule A1 of Tsantalis and Chatzigeorgiou (CSMR 2009; Section 20).
- aji's own: the run holds a decision and is not itself above the limit; runs that bring the rest of the function to the limit or under it come first; a step header of rule 3 above a run counts for it; no two of the three overlap.

The first version read the top level of the body alone and ranked by the share of a run's names that the rest also uses. Reading every block is what the paper does, and it more than half again as often finds a place to cut.

Departures from the plan:

- Rule 13 leaves a call on a part of the object alone. The plan did not; such a function hides the part, which is a design and no wrapper. The plan also had the caller lose its dependency on the wrapper's file when it names nothing else there; aji cannot tell that, so the dependency stays.
- Rule 15 compares functions and not types.
- Rule 17 leaves tests alone. Before that it gave 21 findings in the five projects, all in tests: runs of assertions and of statements that set up data, which are written out on purpose.
- Rule 20 and C8. The plan took the limit from the baseline, as the value that 90 % of the author's functions stay under. That would mark one in ten of the author's own functions by its construction, and the profile holds the share above 10 and not the whole distribution. Built instead: the limit stays 10, and where more than a tenth of the author's own functions are above it, the rule gives way. In Ben's code 4.3 % (pershing), 4.7 % (panj) and 4.2 % (fluffy-robot) of the functions are above 10, so the rule runs.

On the five projects, 4 December 2026 (counts with tests):

| Rule | expert-goggles | HexKrieg | clever-monkey | aji |
|---|---|---|---|---|
| `thin-wrapper` | 5 | 5 | 7 | 0 |
| `duplicate-across-files` | 18 | 2 | 3 | 0 |
| `duplicate-block` | 17 | 2 | 10 | 1 |
| `literal-only-repetition` | 0 | 0 | 0 | 0 |
| `eroded-function` | 280 | 114 | 113 | 140 |

- Rule 13: all 17 were read and are what the rule describes. Three of HexKrieg's are the three steps of `TurnEngine`, each one call of an adjudicator; whether that front is wanted is for a person to say. Before the exemptions the rule also gave a call operator and a function that makes an object.
- Rule 15: the 23 were read by the names of the two functions and their files; the bodies are equal by the rule's construction and were not read one by one. In expert-goggles five are functions of the two main windows of the fleet and GLRA applications, and four are one small function, `number`, in four files. Run on aji, the rule found two helpers that two files each held; both are now in one place.
- Rule 16: the 29 outside aji were checked against the source by a script that does not use aji's lexer: it removes comments and spacing, replaces the literals, and compares the two ranges line for line. All 29 are equal. Two were also read in full.
- Rule 20: in production code the functions above 10 are 12.9 % in expert-goggles (262 of 2038), 6.2 % in HexKrieg, 5.6 % and 2.7 % in the two parts of clever-monkey, and 17.0 % in aji, against 4.2 % to 4.7 % in Ben's own code. A place to cut is offered for 259 of the 280 in expert-goggles and 106 of the 114 in HexKrieg (150 and 67 before the rule read every block; 244 and 104 while a `throw` still barred a run).
- Duplication: 1.633 % of the code lines of expert-goggles (878 of 53,752), 0.515 % of HexKrieg, 1.095 % and 1.174 % of clever-monkey, 0.128 % of aji.

## 19. Rules 18, 19, 21 to 25 and 28: ladders, nesting, unfinished code, tests and braces (4 December 2026)

Stage 4 of `PLAN-slop.md`, and item C7. With these, every rule of the plan is written. `Blocks` gained the end of a statement (an `if` with its `else`, a `do` with its `while`, a `try` with its clauses) and the blocks of a function; `Edits` gained the deletion of a function with the comment above it.

| Rule | Finds | Fix |
|---|---|---|
| 18, `dispatch-ladder` | Four or more branches in a row that compare one thing with constants (`x == C`, `x.equals(C)`, several joined by `\|\|`) or test the type of one thing (`instanceof`, `dynamic_cast`). The branches are joined by `else if`, or each ends by leaving and the next `if` follows. | Advice with a sketch: for constants, the `switch` with the constants of each branch as its labels; for types, one function on the tested types, with the files that declare them. |
| 19, `wrapping-condition` | A function nested four or more deep whose body ends with one `if (c) { ... }` that has no `else` and nothing after it but, at most, the return of a constant. The block holds more than one statement, or a statement with a block. The same form inside the block counts again. | A patch: an early exit on the opposite of each condition, with the constant where the function returns one, and the block at the level of the function. The opposite is written as a person would write it: `!c` for a name or a call, `a == b` for `a != b`, `!a \|\| !b` for `a && b` (each part by the same rules), and `!(c)` only where no shorter form says the same. All levels are done in one patch. |
| 21, `stub` | A function whose one statement throws, asserts or fails with "not implemented", "unimplemented" or "TODO"; a function with an empty body and no comment in it. | A patch that deletes the function and the comment above it when no file of the project names it. Otherwise advice, with the files that name it. |
| 22, `unused-function-or-import` | A function that only its file can call and that the file names nowhere else (Java `private`; C++ `static` or in an anonymous namespace, outside a header). A Java import whose last name stands in no code and no comment. An import or `#include` of a header that the file has already. | A patch that deletes the lines. |
| 23, `orphan-file` | A production file that no file and no test depends on, whose name stands in no other file, that declares no `main` and is no `<entry>`. In C++, a header, with the source file of its name. Also a file whose name is another's with `V2`, `New`, `Old`, `Enhanced`, `Improved`, `Simple`, `Copy`, `Backup` or `2` added, where the two share two function names and neither depends on the other. | For an orphan, a move, `DELETE`, tried on the model. For a variant, advice: which of the two has users, and what they share. |
| 24, `console-output` | `System.out`, `System.err`, `printStackTrace()`, `std::cout`, `std::cerr`, `printf`, `puts`, in a file with no `main`. Statements in a row are one finding. | A patch that deletes the statements when what they print calls nothing and other statements stay in the block; for all the output of a function or none. Otherwise advice. |
| 25, `ineffective-test` | A test function that calls no assertion and no function of its file that holds one. An assertion of a test framework whose arguments are literals and which therefore always holds (`assertTrue(true)`, `EXPECT_EQ(1, 1)`). | For the first, the production files that the test file depends on, the most used first. For the second, a patch that deletes the assertion. |
| 28, `unbraced-body` | A body of `if`, `else`, `for`, `while` or `do` that is one statement without braces. One finding covers an `if` with its chain of `else` and a body under a body. Runs where the baseline has braces in half of the cases or more, like rules 26 and 27. | A patch that puts each body in braces. A body of one word on the line of its head stays there (`if (c) { return; }`, and so `break;` and `continue;`). Any other body gets a line of its own, one step in, with the closing brace on a new line under the head. An `else` that stood on the body's line goes behind the closing brace where the baseline writes `} else {` in half of the cases or more (Ben's Java), and otherwise on its own line (his C++). |

Who is exempt:

- Rule 18: in C++, a ladder that compares with strings, since no switch takes a string and the ladder is the usual way to read a command line.
- Rule 19: a function that returns a value and does not end with the return of a constant; a condition that declares or assigns.
- Rule 21: tests, constructors, destructors, `main`; for the empty body also an override, the `default` of an interface and a `protected` function, where doing nothing is an answer.
- Rule 22: a method with an annotation, an operator, the private methods that Java serialisation calls by name, an import of a whole package, an include of a file that is no header, and two includes with an `#if` or `#else` between them.
- Rule 24: tests, `<entry>` files, the body of a catch (rule 8), and a function whose name says that printing is its work (`print`, `dump`, `show`, `trace`, `debug`, `log`, `usage`, `report`). A project that prints as its way of reporting switches the rule off as the style of the house.
- Rule 25: a test declared to expect a failure, a test that is switched off (`DISABLED_`, `@Disabled`, `@Ignore`), an assertion that never holds and so fails on purpose, and an asserting function of the project itself.

Departures from the plan:

- Rule 18 gives no patch to a `switch`. A branch that holds a `break` means something else inside a switch, and the token trial cannot tell.
- Rule 19 was to repeat "while the form holds"; it does, in one patch, since a patch that left the form standing would fail its trial.
- Rule 21 and rule 22 read one file at a time, so that the trial of a patch finds the rule again.
- Rule 25 names the production files in a move of the kind `TEST`, which cannot be tried.
- Rule 28 follows the baseline, at one half, where the plan waited for Ben's word; Ben gave it on 4 December 2026. His baselines have braces in 73 % of the bodies in C++ and 56 % in Java, so the rule runs for both.

On the five projects, 4 December 2026 (counts with tests):

| Rule | expert-goggles | HexKrieg | clever-monkey | aji |
|---|---|---|---|---|
| `dispatch-ladder` | 0 | 0 | 1 | 0 |
| `wrapping-condition` | 0 | 0 | 2 | 0 |
| `stub` | 0 | 0 | 0 | 0 |
| `unused-function-or-import` | 1 | 7 | 21 | 0 |
| `orphan-file` | 0 | 1 | 3 | 0 |
| `console-output` | 36 | 4 | 0 | 14 |
| `ineffective-test` | 0 | 4 | 9 | 0 |
| `unbraced-body` | 1489 | 1808 | not run | 0 |

Of the 1489 and 1808, 1489 and 1803 are patches.

clever-monkey's project files name no baseline, so rule 28 does not run there.

What the first run on real code changed:

- Rule 25 gave 132 findings in expert-goggles and now gives none: its tests hand a function of the file to a runner, which is a call, and 15 are switched off. In HexKrieg it called 17 uses of the project's own `assertRow` assertions on literals. In clever-monkey it offered to delete `assertTrue("...", false)`, which fails on purpose.
- Rule 22 called an import unused when only the header of the class named it (`extends JPanel`): 30 findings in HexKrieg became 7, and 8 in aji became none. It also called an operator in an anonymous namespace unused.
- Rule 21 called the `default` methods of an interface and `protected` empty functions stubs: 6 findings became none.
- Rule 18 gave 28 findings in expert-goggles, all the reading of a command line by a ladder of strings.
- Rule 19 found an `if` round one plain statement after rule 28 had put it in braces.
- Rule 19 wrote `if (!(x != null))` in clever-monkey. Since 5 December 2026 it turns a comparison of equality round (`x == null`) and takes `&&` and `||` apart by De Morgan's rule. A comparison of size keeps its operator, since `!(a < b)` and `a >= b` differ where a number is not a number; a condition that mixes `&&` with `||` is left whole. The two patches for clever-monkey were applied to a copy, which compiled.
- Rule 24 offered to delete part of the output of a function and leave the rest.

What was read:

- Rule 22: all 29 by their lines; ten of the imports were searched for in their files, and each name stands once.
- Rule 23: the four orphans were searched for by name. `StateVector` (HexKrieg) and `ScanEntity` (clever-monkey) are named nowhere else. `DTDErrorHandler` and `LoggerSetup` are used by the tests of `Logistics`, a part of clever-monkey that the project file leaves out; the fix says that what lies outside the project is not checked.
- Rule 25: the 13 by their first lines. They are tests that display something, tests named for completing without a failure, and the tests of a test runner.
- Rules 18 and 19: the three, in full.

Rule 28 was checked in two ways that do not use aji's lexer. Neither project was built.

- HexKrieg: `git apply` takes the patch file (1803 patches, 172 files). Each file was parsed before and after by the parser of the JDK, with a block of one statement written as that statement; all 172 have the same syntax tree. With braces and white space set aside the files are the same, and 2193 pairs of braces were added.
- expert-goggles: `git apply` takes the patch file (1489 patches, 156 files). With braces and white space set aside, each of the 156 files is the same before and after, and 1869 pairs of braces were added.
- 5 patches in HexKrieg are turned into advice by their trial, because with the braces rule 19 finds its form. A patch of one of the three rules of style is no longer refused for bringing a finding of another of them: braces add lines, and a function that reaches eight lines is then asked for a blank line by rule 26, which is the next thing to do and no fault of the patch. Before that change the trial refused 39.

The two tools, `AstSame.java` and `onlybraces.py`, are kept with `astcheck.sh` in `aji-out/regression-2026-12-04/`, which git ignores.

## 20. The rules against their sources, and the limit on complexity (4 December 2026)

`PLAN-slop.md` asks that a rule which follows a paper be written from the paper. The rules of Sections 17 to 19 were first written from the idea alone. On Ben's word the four papers of the plan's reading list were then looked for and the rules checked against them. Two were read in full. The site that holds the other two refused every connection from this machine, and no other open copy was found; those two were checked against what other papers say of them.

| Paper | Read | What changed in aji |
|---|---|---|
| Silva, Terra and Valente, "Recommending Automated Extract Method Refactorings" (ICPC 2014), and the paper on the tool JExtract (arXiv 1506.06086) | In full | Rule 20 was rewritten (Section 18): candidates from every block, at least 3 statements in the candidate and in what is left, and the Kulczynski distance. |
| Orlanski et al., "SlopCodeBench" (arXiv 2603.24755v2, 2026) | In full | Nothing in the measures: erosion is as aji has it (mass = complexity times the root of the code lines; the share of mass in functions above 10; the limit taken from the tool Radon; the paper tried 8, 10 and 12 and found the result stable). The comments of rules 12, 14, 17, 18 and 19 were corrected: the paper has no list of patterns. It names "extra defensive checks", "casts to get around type checking", "variables that are only used a single time", "trivial wrappers", "heavy nesting" and "if/else ladders" in the prompts it gives an agent (Appendix C.4); the patterns are rules of its tool, scb-check. Rule 17 has no source there and is aji's own. |
| Tsantalis, Mazinanian and Krishnan, "Assessing the Refactorability of Software Clones" (IEEE TSE, 2015) | Not opened. Read instead: its eight preconditions as the thesis of AlWaqfi (Concordia, 2017, Section 2.8) restates them, and Krishnan's thesis of 2014. | Rule 16 already withheld its sketch on three of the eight (at most one variable returned, no return, a `break` or `continue` only with its loop). Rule 15 now counts the literals at which the copies differ, which become parameters, and names a field that the copy assigns, which cannot become one. |
| Tsantalis and Chatzigeorgiou, "Identification of Move Method Refactoring Opportunities" (IEEE TSE, 2009) | Not opened. Read instead: its abstract, and what Bavota et al. (Methodbook) and Terra et al. (JMove) say of it. | Nothing. By those accounts a move is suggested when it improves a measure of the whole system and passes preconditions of three kinds; aji's trials do the first for its own measures and check only the layering of the second. |

Where aji's measures are not the paper's: verbosity in SlopCodeBench is the share of lines that one of 137 AST-Grep rules or a clone detector marks. aji's finding density and duplication stand beside erosion as measures of its own and are not that verbosity.

### Three papers from Ben, read from the files (4 December 2026)

Ben supplied three papers as files; they are kept in `references/`. Two are not the two papers of Tsantalis that the plan names, which stay unread.

| Paper | What it is | What it changed in aji |
|---|---|---|
| Tsantalis and Chatzigeorgiou, "Identification of Extract Method Refactoring Opportunities" (CSMR 2009) | The same authors and year as the Move Method paper of the plan, on another subject: it extracts the whole computation of one variable, found by slicing, and refuses a suggestion by six rules. | Its rule A1 refuses `break`, `continue` and `return` in what is extracted and says nothing of `throw`. aji had refused a `throw` as well, on no source; it no longer does, in rules 16 and 20. The comment of `Blocks.leaves` cites A1. |
| Rahman, Rahman and Hossain, "Recommendation of Move Method Refactoring to Optimize Modularization Using Conceptual Similarity" (IJITCS 2017) | A method belongs in the class whose methods use the same things: the Jaccard similarity of the sets of class names that two methods call or read, averaged over a class. It cites the Move Method paper of the plan and gives it one paragraph. | Nothing. aji places files and not functions. |
| Orlanski et al., "SlopCodeBench" (arXiv 2603.24755v2) | The paper already read on the web, now from the file. | Nothing more. Section 3.3 and Appendix D give the figures below. |

**Erosion beside the paper's figures.** The paper measures 473 Python repositories written by people at 0.34 with a spread of 0.22, and the code of agents at 0.68 with a spread of 0.20 (its Table 2). aji on C++ and Java, 4 December 2026:

| Code | Erosion |
|---|---|
| pershing, panj (Ben's C++) | 48.2 %, 49.4 % |
| fluffy-robot (Ben's Java) | 34.4 % |
| expert-goggles (C++, AI-written almost throughout) | 70.7 % |
| aji (Java, AI-written) | 74.0 % |
| HexKrieg (Java, 63 % to 86 % AI-written) | 48.4 % |
| clever-monkey, two parts | 47.5 %, 31.3 % |

The two code bases that are AI-written throughout stand where the paper puts agents, and Ben's Java where it puts people. His C++ is higher than the paper's people, and HexKrieg is no higher than his C++. The paper's figures are for Python and for another counter of complexity, so they place a project roughly and prove nothing about one.

**Duplication is no sign of an AI tool in this code.** The paper finds that duplication is what grows under an agent (by 96 %, where the density of rule findings grows by 0.3 %). Whether aji should therefore count duplication as evidence, or find more of it with a shorter window, was measured:

| Window of rule 16 (lines / different lines) | pershing | panj | fluffy-robot | expert-goggles | HexKrieg | clever-monkey |
|---|---|---|---|---|---|---|
| 10 / 7, as built | 24.6 % | 5.0 % | 1.6 % | 1.6 % | 0.5 % | 1.1 %, 1.2 % |
| 6 / 5 | 27.0 % | 7.1 % | 3.2 % | 2.7 % | 0.5 % | 2.7 %, 2.3 % |
| 5 / 4 | 28.7 % | 8.9 % | 4.2 % | 3.7 % | 0.9 % | 4.0 %, 4.6 % |

Ben's own code holds more duplication than the AI-written code at every window: a quarter of pershing's lines stand in a function that another file has too. Duplication therefore stays out of the estimate of Section 15, and the window stays at 10.

### The limit on complexity (item C8)

The plan would take the limit of rule 20 from the baseline: the value that 90 % of the author's functions stay under. Measured on Ben's code as it stands on 4 December 2026, with the limit set to 0 so that every function is listed:

| Code | Functions | 90 % stay at or under | 95 % | 99 % | Above 10 |
|---|---|---|---|---|---|
| pershing (C++) | 9904 | 6 | 9 | 25 | 4.3 % |
| panj (C++) | 2916 | 6 | 10 | 24 | 4.6 % |
| fluffy-robot (Java) | 916 | 5 | 8 | 16 | 2.1 % |

By the plan the limit would be 6 for C++ and 5 for Java. A tenth of the author's own functions would then be findings, by the construction of the number, and the rule would no longer mark the functions of the erosion grade, whose limit of 10 the paper takes from Radon. As built, the limit stays 10, the option `complexity` of the project file sets another, and the rule gives way where more than a tenth of the author's functions are above the limit. Ben chose on 4 December 2026: the limit stays 10.

## 21. The estimate by commit, and erosion beside the share (4 December 2026)

Section 15 ends with an estimate for Java that finds 4 % to 10 % of the AI-written functions. This section records what was tried to mend it, what was built, and two additions on erosion. Ben asked for the three on 4 December 2026.

### What was tried first, and refused

Ben's Java grew out of his C++, so the first trial judged Java against the C++ baseline for the features that carry over (blank lines, comments, names, parentheses, conditional operators, early exits, null checks, decisions) and against fluffy-robot for the rest. It found more, 33 % to 41 % of the AI-written code lines, and it called 13 % to 19 % of a person's code lines in HexKrieg and in `dcvrp-logadj` AI-written, against the limit of 5 %. The Java that a person wrote in those two projects has more early exits and conditional operators than Ben's C++ has, so the C++ baseline takes it for AI-written. The idea was dropped.

Two more were measured and dropped. Leaving out the features in which the AI-written lines of one project differ from those of another (braces, names, comments above functions) found about 30 % and misjudged 7 % to 8 % in HexKrieg and in `dcvrp-logadj`. Taking both sides from the project's own recorded lines, and judging each function with its own file left out, found 17 % to 30 % inside the limit at a threshold of 3, which is better and not enough: a function of ten lines has too few cases of most features to say much, whatever it is compared with.

### A commit as the unit

The record of who wrote a line is a record of commits: a mark names a commit, and the adoption date divides commits. As far as the record can say, the lines of one commit have one author. A commit also holds far more than a function: its lines are counted in hundreds. `aji.slop.grades.CommitEvidence` therefore judges all the lines that one commit last changed as one unit, in whatever files and functions they stand.

- **The record keeps the commit of each line.** `--provenance git` already ran `git blame`; the commit of each line is now kept, with its time and its label. `provenance.csv` gains two columns, `commit` and `time`, and rows with the label `none` for the lines of a commit with no record, so that a run from the table judges the same commits. A table in the old form, without the two columns, is still read; no commit is judged from it.
- **Two pairs of references.** The evidence of a commit is counted as that of a function is (Section 15), twice. *Outside*: under the baseline and the AI-written profile that the project names, which come from other code. *Own*: under the lines of this project that the record gives to a person and those it gives to an AI tool, with the lines of the commit that is judged left out; this pair is used when each side then still has 300 code lines. The two sums are added. The first pair knows much code and not this project's habits; the second knows the project's habits from few lines.
- **The threshold.** A commit is judged at twice the threshold of a function, 8.0 by default: with both pairs their mean must reach the threshold, and one pair alone must reach twice as much. Outside references alone, at the threshold of a function, called 10.5 % of a person's lines in `dcvrp-logadj` AI-written in the replay; at twice the threshold, none.
- **The verdict of a commit goes before that of a function**, and it reaches the lines outside every function. A function decides only where the commit of a line is not judged.
- **The two sides are never mixed.** A person's side from the project with an AI-written side from outside called 79 % of a person's lines in `nwu-desim` AI-written in the replay.
- **Smoothing.** For a function, one hit and one miss are added to a share and half an occurrence to a rate (Section 15). Two sides of different sizes then get slightly different values where neither has a single case. Over the lines of a function that comes to nothing; over the 2313 lines of one commit of `dcvrp-logadj` it came to +0.2 for each of several rules that neither side had a finding of, and to more for a feature without a case; the commit, a person's, was judged AI-written. For a commit the cases are therefore added at the value of the two sides taken together. Two sides that show the same then give no evidence whatever their sizes, and a feature or rule that neither side has a case of is no evidence.
- **The order of the commits.** A function goes to the commit that holds the greater part of its lines, and of equal parts to the commit with the lower number. The commits are therefore numbered by their time, then their hash, so that a run from git and a run from its table count alike.

With hundreds of lines most features reach their limit of 2.0 one way or the other, so the evidence of a commit is close to a vote of the features.

### The trial

Each project was run with references from other code, as in Section 15, at the default threshold. A recorded commit is judged with its own lines left out of the project's own sides, so the trial is a fair one. The first two columns are the code lines whose author is recorded, under the verdicts of commits and functions together.

| Project | A person's lines judged AI-written | AI-written lines found | Found by functions alone (Section 15) | Share, by functions alone | Share now |
|---|---|---|---|---|---|
| HexKrieg | 0.67 % of 1926 | 62.5 % of 9887 | 10.4 % | 62.9 % to 86.1 % | 79.5 % to 84.8 % |
| clever-monkey, `dcvrp-logadj` | 2.28 % of 4387 | 40.3 % of 3240 | 18.3 % | 24.2 % to 69.8 % | 46.1 % to 69.6 % |
| clever-monkey, `nwu-desim` | 0 % of 3488 | 17.7 % of 1447 | 21.5 % | 21.2 % to 45.8 % | 22.4 % to 40.8 % |
| panj (C++) | 1.12 % of 45,412 | 83.3 % of 1703 | 29.3 % | 6.1 % to 15.5 % | 7.3 % to 14.0 % |
| expert-goggles (C++) | no line of a person is recorded | 100 % of 6318 | 68.0 % | 50.2 % to 97.4 % | 97.5 % to 99.5 % |

By commits: in HexKrieg none of the 29 commits of a person is judged AI-written and 24 of the 93 AI-written commits are, with 6114 of their 9887 code lines; in `dcvrp-logadj` none of 43 and 9 of 41; in panj 5 of 357, with 306 of 45,412 lines, and 2 of 7. On pershing, where every commit is Ben's, none of the 139 commits is judged AI-written and 37 of them, with 196,365 of the 202,092 code lines, are judged his; the verdicts of the commits take the lines misjudged from 0.83 % (by functions alone) to 0.04 %.

What the trial shows:

- **Every case is inside the limit of 5 %.** The false positives that remain come mostly from the functions, as before.
- **Java.** The estimate now finds 63 % and 40 % of the AI-written lines in two of the three Java cases, where it found 10 % and 18 %. In `nwu-desim` it finds less than before: no AI-written commit there reaches the threshold, and two small ones are judged a person's.
- **expert-goggles.** Its 26 commits with no record hold 47,434 code lines; 18 of them, with 45,598 lines, are judged AI-written. The lower end of the share is 97.5 %. Ben knows this code to be AI-written almost throughout.
- **The figures move in steps.** A project has tens of commits, and a few of them hold most of the lines. One commit judged otherwise moves a share by several points: in `nwu-desim` one AI-written commit holds 782 of the 1447 recorded lines. Read the list of judged commits in ESTIMATE; a person who knows the history can check a verdict against it.
- **What it rests on.** A commit that mixes a person's lines and an AI tool's gets one verdict. A history that was squashed into one commit gives one unit. And as in Section 15 the estimate measures style, not authorship.

Without a baseline and an AI-written profile, the project's own record is the only pair of references, and no function is judged. In the replay that pair alone, at twice the threshold, misjudged no commit of a person and found 66 %, 32 %, 0 % and 14 % of the AI-written lines of the four projects that have both kinds of record.

### A profile must not record a rule that did not run

Writing the profiles again for the erosion row below showed a fault. A profile listed every rule with its findings, also a rule that had given way to the style of the house, and also the three rules of style, which do not run without a baseline. Such a rule stood in the profile with zero findings, as if it had looked and found nothing. The profiles in `baselines/` were written before most of the rules existed and hold the six rules on comments alone, so the trials of Section 15 did not meet the fault. Tried with profiles written today, the estimate by function called 17.8 % of a person's code lines in HexKrieg AI-written.

- A rule that gave way now has no row in a profile.
- Only the rules on comments are evidence, in `Evidence` and so for functions and commits alike. Tried with the rules of Sections 17 to 19 as well (the three of style left out), the estimate by function called 6.9 % of a person's lines in HexKrieg AI-written, over the limit.
- The rules of the author's style have no row either: they run only against a baseline, and what they find is counted as a feature already.
- A rule that gave way in the project that is judged is no evidence there. Its findings were taken out, so no function has one, and that had counted for the side with fewer: in the Java trials a function without a rule of dashes had gained up to 0.3 toward AI-written for it.
- The eight profiles in `baselines/` were written again on 4 December 2026 with the mended writer, each from the same commit as before. Their features are the same to the digit. Six of them had held a row of zero for `section-decoration`, which had given way in those projects; that row is gone. The trials of Section 15 and of this section were then run again, each from the provenance table of one run from git, and the tables hold the new figures. C++ did not move. For Java the estimate by function finds a little less and misjudges less (HexKrieg 1.70 % of a person's lines where it was 2.58 %, `nwu-desim` none where it was 0.49 %), since the gain for having no rule of dashes is gone.

One more case belongs here as a warning. fluffy-robot as it stands was judged with the C++ profiles as the author's side, as in the last row of the Java table of Section 15. Its one commit with no record, of 19 November 2026 with 9171 code lines, is then judged AI-written, at +17.1 from the outside references alone. That is the first idea of this section failing again, now on one unit that is most of a repository: do not judge code against a baseline of another language.

### Erosion beside the share

Erosion (Section 13) is now also one of the features of Section 14, `erosion`: the mass of the functions of complexity above 10 over the mass of all functions. That makes 34 features. Like every feature it is counted apart by who wrote the lines, it is in every profile, and the profiles of several repositories add. The eight profiles of `baselines/` have the row. It is no evidence in the estimate: it says something of a body of code and nothing of one function.

STYLE sets it out by itself, under "Erosion beside the share of ORIGIN": the project as it stands; the project as it stood in the last commit before the adoption date, which a run with `--provenance git` reads from git; the lines recorded as AI-written, those that are a person's, and those with no record; and the baseline. A function counts with the lines that are the greater part of it. `measures.csv` gains `erosion_before_adoption`.

| Code | As it stands | Before 2026-07-01 | Lines recorded as AI-written | A person's by the date | No record | Baseline |
|---|---|---|---|---|---|---|
| HexKrieg | 48.4 % | 50.7 % (275 functions) | 49.9 % | 46.7 % | 44.6 % | 43.4 % |
| clever-monkey, `dcvrp-logadj` | 47.5 % | 21.2 % (149 functions) | 44.4 % | 51.6 % | 46.1 % | 43.4 % |
| clever-monkey, `nwu-desim` | 31.3 % | 15.6 % (292 functions) | 40.3 % | 31.7 % | 20.2 % | 43.4 % |
| panj | 49.4 % | 48.5 % (2339 functions) | 54.8 % | 49.0 % | 50.3 % | 48.2 % |
| expert-goggles | 70.7 % | no commit before the date | 55.6 % | none | 72.4 % | 48.2 % |

The baselines are the profiles as of 2026-07-01: fluffy-robot 43.4 % for Java (it stands at 34.4 % now), pershing 48.2 % and panj 48.5 % for C++. aji itself stands at 75.0 %.

What the figures show:

- **Between projects.** The two code bases that are AI-written throughout, expert-goggles and aji, stand at 71 % and 75 %; Ben's own code and the mixed projects stand between 31 % and 51 %. Orlanski et al. (2026) measure 0.34 for code by people and 0.68 for code by agents, in Python.
- **Inside a project it separates little.** The AI-written lines are above the person's by 3 to 9 points in three projects and below them in `dcvrp-logadj`. Erosion therefore stays a description beside the share.
- **Over time.** HexKrieg and panj stand where they stood before the date. The two parts of clever-monkey have risen, from 21 % to 48 % and from 16 % to 31 %.
- **A caution on the earlier figure.** The commit before the date is read with the patterns of today's project file. Where files were moved since, it holds only a part of the old code. The number of functions shows it: `dcvrp-logadj` had 149 functions under today's patterns then, and 361 functions of today are a person's by the date.

### Options, project file and outputs

No option is new. The estimate by commit runs with `--findings` and `--provenance git`, or with a provenance table that names the commits.

| File | Contents |
|---|---|
| `judged-commits.csv` | One row for each commit of the record: its date, its record, its code lines and files, the evidence from outside and from the project's own record, the sum, the verdict and the parts. |
| `provenance.csv` | Now also the commit of each run of lines and its time. |
| `measures.csv` | Gains `ai_false_positive_rate_with_commits` and `ai_found_rate_with_commits` (the trial by commits and functions together) and `erosion_before_adoption`. |

The self-test works the evidence of a commit by hand: the smoothing, a project of seven commits judged by its own record and by outside references, the only commit of a person, which cannot be judged, and the share that results. The project tests check that every verdict of `judged-commits.csv` follows from the two sums, that the code lines of the recorded commits are the recorded lines of `origin.csv`, and that a run from the provenance table judges the commits as the run from git does.

## 22. Three additions: a brief of the author's style, the whole computation of a variable, and a function in the wrong file (4 December 2026)

Ben asked for these three on 4 December 2026. Each was run on the five projects and its findings read before its tests were written.

### A brief of the author's style

A run with `--findings` whose project names a baseline writes `style-brief.md`: the habits of the author, as the baseline shows them, worded as instructions for a tool that writes code. It is meant to be copied into the instructions that such a tool reads, for Claude Code the file `CLAUDE.md` of the repository, so that new code begins closer to the author's style and needs fewer of the fixes of Sections 16 and 19.

- The brief is made from the comparison of STYLE (Section 14): the lines recorded as AI-written, or all the lines where too few are recorded, against the baseline. A feature that differs becomes one line, worded for the direction in which the code departs, with the figure of the baseline, the figure of the code, and the name of the feature.
- Features that differ clearly or strongly come first; those that differ slightly follow under a heading of their own.
- A share gives an instruction only where the code leaves what the author does in most cases. Where the author indents 8 % of his lines with tabs and the code none, the code is on the author's side already, and nothing is asked.
- Nothing is asked in a direction that would ask for worse code: more complex functions, deeper nesting, more comparisons with null, more catch blocks.

For expert-goggles the brief has 12 clear lines and 4 slight ones. The first are: leave a blank line between the steps of a function (the author 20.9 in 100 lines, the AI-written lines 0.4); write if and else in place of the conditional operator (0.7 against 15.8 in 1000 lines); catch fewer exceptions; put parentheses around each operand of `&&` and `||` (83.4 % against 0.8 %). For HexKrieg it has 11 and 2.

### The whole computation of a variable (rule 20)

Rule 20 proposed runs of statements to cut out of a function above the limit (Section 18). It now also proposes the whole computation of one variable, whose statements need not stand in a row: the method of Tsantalis and Chatzigeorgiou, "Identification of Extract Method Refactoring Opportunities" (CSMR 2009, Section 5), which is in `references/`. `aji.slop.cuts.Slice` holds it.

The paper takes each statement that assigns the variable, computes its backward slice in the program dependence graph, and unites the slices. Some statements of the union can leave the method; the others are needed by what remains and stay in both. Six rules refuse a suggestion: the union holds no `break`, `continue` or `return` (A1); a statement that stays in both calls nothing that changes an object (A2); no statement that remains uses a variable before a removed statement, which now runs earlier, has changed it (A3); the variable is not the one the method returns (B1); the union holds more statements than assign the variable (B2); and not every statement that assigns it stays in both (B3).

aji reads tokens and builds no dependence graph. Where it differs:

- A statement is one at any depth; a statement with blocks stands for its head. It depends on the statements that enclose it, on the declaration of each variable it names, and on each earlier statement that assigns a variable it reads, unless a plain assignment that must run in between assigns that variable again. In a loop a later statement counts as earlier.
- A name stands for the variable that the nearest declaration in scope gives it. A call on a variable at the head of a statement (`list.add(x)`) counts as assigning it, and so do `++k` and `a[i] = x`.
- The paper tries every block-based region. aji tries one place for the call: where the first removed statement stood, which must be a statement of the function's body itself.
- For A2 a call is taken for a query by its name (`getName`, `isEmpty`, `startsWith`), a list that is in `Words`.
- Refused as well, each after a wrong suggestion was read in real code: a statement that follows a conditional `break`, `continue` or `return` in its block, since it depends on that jump; a removed statement inside a `try` that stays; a `while` or `do` that would stay in both, since what ends it is often changed by a call in its body; and a removed statement that reads what a remaining call, standing alone before it, was given (`sort(values)`).
- At least three statements must leave, and no more may stay in both than leave: the designer who judged the paper's suggestions refused those of two or three statements.

The fixture `fixtures/slop/java/SliceNotes.java` is the paper's own example, Figure 6. aji cuts the computation of `author` out of it as the paper's Figure 7 does: nine statements, two of which stay in both, a new function of complexity 5 and a rest of 4. It refuses `title` by rule A3.

The finding of rule 20 names the best computation after its runs ("or the whole computation of author, which is not one run: lines 10, 14 to 20, 30 to 31 ..."), with the lines that stay in both. Where no run can be cut out, the computation is the move that is tried. On the five projects it is offered for 10 of the 693 functions above the limit: expert-goggles 3, HexKrieg 1, aji 3, `dcvrp-logadj` 3. The paper too found few: 9 suggestions in 144 methods. Each of the ten that was read is a loop that computes two things, or a declaration with a loop some lines below it.

What tokens cannot show is left to the reader, and the fix says so: that no call between the first of the lines and the last changes what the computation reads, and that the calls taken for queries are queries.

### A function in the wrong file (rule 29, `misplaced-function`)

The measure is that of Rahman, Rahman and Hossain, "Recommendation of Move Method Refactoring to Optimize Modularization Using Conceptual Similarity" (IJITCS 2017), which is in `references/`. The entities of a method are the classes whose methods it calls and whose attributes it uses. The similarity of two methods is the Jaccard coefficient of their sets of entities; the similarity of a method to a class is the mean of its similarities to the methods of that class, itself left out. A method is recommended to move to the class it is most similar to, when that is more than its similarity to its own class. They report a precision of 56 % to 79 %. The paper that the plan names for this, Tsantalis and Chatzigeorgiou (IEEE TSE, 2009), is still unread.

In aji the unit is the file. A function uses a file when it names the type that the file is named after, calls a function that this file alone declares, or names something of its own file. A header and its source count as one.

- **What is reported.** A function that can move without its object (a `static` method in Java, a function outside every class in C++), of 5 code lines or more, no test and no `main`, whose similarity to a file that it uses is 0.3 or more and exceeds the one to its own file by 0.1.
- **What aji asks beyond the paper.** That measure alone found 116 functions on the five projects, and most of those read were helpers that belong where they are. aji therefore also asks that the function name nothing of its own file, that no other function of its own file call it, that a function of another file call it, and that its file have at least two other functions. Its file then neither uses it nor is used by it.
- **The layers.** The file it would go to may come to depend on what the function uses, and each caller on that file, without an upward dependency or a cycle; otherwise nothing is reported.
- **The fix** is a move of a new kind, `RELOCATE`, with the dependencies gained and lost. It is tried on the model and stands in MOVES THAT HELP MORE THAN ONE MEASURE.

On the five projects it reports 9 functions: HexKrieg 5, expert-goggles 2, aji 1, `dcvrp-logadj` 1. The one in aji is `Blocks.literal(Token)`, "whether a token is a literal", which uses `Token` alone and is a question about a token. Of the five in HexKrieg, `SeizeRegions.costFrom`, which only runs a `MoveSearch` and flattens its result, reads as right; `HexChecks.enemiesIn`, proposed for `Unit`, reads as a matter of taste. The findings are few and are advice to be judged, as the paper's precision says they must be.

### Options, project file and outputs

| File | Contents |
|---|---|
| `style-brief.md` | With `--findings` and a baseline: the author's habits as instructions, for the instructions of an AI tool. |

| Project file line | Meaning |
|---|---|
| `<rule id="misplaced-function" enabled="false"/>` | Switches rule 29 off, as for any rule. |

There are now 29 rules. The self-test adds nine checks: five for the whole computation of a variable (the paper's example, a result read too early, a loop that computes two things, four refusals, and the wording of the finding), one for the brief, and three for rule 29, with the similarities worked by hand. The project tests check that a brief is written when the project names a baseline and that each of its lines names a feature.

## 23. Two rules on qualified names: the outer class and the package (6 December 2026)

Ben asked for these on 6 December 2026. His habit, as he stated it: a name that is used more than four or five times is imported (Java) or declared with `using` (C++), to shorten the code, and where two names would clash, the one used more is imported. The two rules read Java. Nothing is written for C++ yet: a `using` declaration in a header reaches every file that includes the header, so the fix there needs conditions of its own.

**Rule 30, `repeated-outer-name`.** A name that a file writes with its outer class more than five times, as `Itinerary.Stop` or `Map.Entry`. The fix imports the name and writes it bare. Two kinds of name are read: a member type, of the project or of the JDK; and a static final field of a class of the project, which the fix imports with `import static`. Inside the class that declares the name, the bare name is the member itself, and the fix adds no import. Not reported:

- a constant of the JDK (`Double.MAX_VALUE`) and the constant of an enum (`Level.WARN`), which keep their class because the class carries the meaning. The enum itself is a member type and is read as one, so `NWLog.Level.WARN` becomes `Level.WARN`;
- a member type whose last name two or more types of the project give to a member, as the `DataField` of each CSV reader of clever-monkey: bare, the name would say too little;
- a member type with the name of a class of `java.lang`, as `Point2D.Double`: bare, it would be taken for that class;
- of two names with the same last part in one file, the one written less often, and both when they are written equally often. Where the file imports one of them already, that one has the name;
- a name whose bare form is not free in the file: the file writes it bare already, or a type that the file's types inherit from has a member of that name. The outer class is needed there;
- a name written in the file of its own class and outside that class. An import of a member of a private class would not compile.

**Rule 31, `package-qualified-name`.** A type that the code of a file writes with its package, as `java.util.Set<String>`. One use is enough. The fix imports the type and writes it without the package. A dotted name is read as a package and a type only where the part before the type is known to be a package: the project has it, an import of the file names it, it is the file's own package, or the JDK has the type in it. A name that only looks like one is passed over, since a variable and its fields are written the same way. For the same reason the rule reads the packages of clever-monkey, whose parts begin with a capital (`groupw.DCVRP.model`). Not reported: a type whose bare name stands for another type in the file, and of two types with one last name the one written less often.

**When they run.** Both are rules of the author's style, like rules 26 to 28.

- Rule 31 runs where the baseline writes a type with its package at most twice in 1000 code lines. fluffy-robot does so 0.61 times, so the rule runs for Ben's Java.
- Rule 30 runs where at most half of the baseline's names written with an outer class belong to a name written so more than five times in its file. Ben's own Java does not show that habit: in fluffy-robot as of 1 July 2026 the share is 315 of 567, or 55.6 %. With his baseline the rule therefore stays off, and a project switches it on.

| Project file line | Meaning |
|---|---|
| `<rule id="repeated-outer-name" always="true"/>` | Runs rule 30 whatever the baseline shows. |
| `<rule id="repeated-outer-name" limit="4"/>` | Reports a name written more than 4 times. The default is 5. |
| `<rule id="package-qualified-name" always="true"/>` | Runs rule 31 without a baseline. |

**The measure.** The feature `repeated-outer-names` of Section 14 is the share that rule 30 reads from the baseline: of the names written with their outer class, those that belong to a name written so more than five times in its file. It is counted from the tokens alone, as two names that begin with a capital, the second not written as a constant is. That makes 35 features. It is no evidence in the estimate of Section 15. `baselines/fluffy-robot.profile.csv` has its row; the other profiles lack it, which reads as nothing counted. `qualified-names`, the measure beside rule 31, is as it was.

**The patches.** One finding covers all the names of a file, so that its patch can also delete an import that the shortened names leave unused; rule 22 would otherwise report that import after the patch. A new import goes behind the last import of its kind. The helper `aji.names.JavaNames` reads what a file imports and declares and resolves a bare name in the order of the language. It asks the JDK that runs aji whether it has a class, without loading the class for use, so a finding on a type of the JDK can differ from one JDK to another.

Both patches change code tokens and are checked on tokens. An import changes how a name is written and not what it stands for, so the compiled classes must be the same before and after. That was checked on 6 December 2026:

| Code | Rule 30 | Rule 31 | Check |
|---|---|---|---|
| clever-monkey, production code of DCVRP and LogAdj | 12 files, 24 names, 245 uses | 10 files, 31 types, 50 uses | Both patches applied to the working tree, 17 files in all. The five modules compile, and the output of `javap -c -p` for the 523 classes is the same before and after, runs of blanks aside. |
| aji | 9 findings | 19 findings | Both patches applied to a scratch copy. The copy compiles and passes its self-test, and aji then finds neither rule and no unused import in it. |
| HexKrieg | 70 findings | 36 findings | Every patch passed its trial on tokens. Not compiled. |
| clever-monkey, NWUtilities and DESim | 11 findings | none | Every patch passed its trial on tokens. Not compiled. |

On clever-monkey the two patches took `qualified-names` from 2.38 to 0.00 in 1000 code lines and `repeated-outer-names` from 63.9 % to 53.2 %. The second stays high because of the names that are not reported, the `DataField` of the readers first among them. The dependencies (520) and the M-score did not change.

To compare the bytecode of a Java project before and after such a patch, compile both states into fresh folders, write `javap -c -p` of every class to a text file, and take out the numbers of the constant pool and the runs of blanks: javac numbers the pool in another order when a name is written in another way, and the instructions stay the same.

There are now 31 rules. The self-test adds twelve checks: one for the feature, the two fixtures with the text their patches leave (four checks), the wording of the two findings, the two gates, and four on projects of several files worked by hand: a constant and an enum of another class, the names that are not reported, a clash with an import left unused, and a package with a capital in its name.

## 24. A rule on C++ names written with their namespace (6 December 2026)

Ben asked for this on 6 December 2026, after a measurement of pershing and panj. His first form of the idea had two steps: declare a name with `using` in a function that writes it with its namespace more than five times, and declare it for a source file when more than five of its functions do so. Measured on his own C++, the first step found 7 functions in pershing and 13 in panj, and the second found nothing: no file has more than five functions that each write one name more than five times. A name seldom repeats inside one function (of 728 pairs of a function and a name in pershing, 535 are one use), and the names Ben uses often are already declared with `using` at the top of his source files (1257 such declarations in pershing, 548 in panj). The rule is therefore the form he chose after the measurement.

**Rule 32, `repeated-namespace-name`.** A name that C++ code writes with its namespace where `using` would do, as `std::vector`. The fix writes the name bare, and declares it with `using` where no declaration is there. Three cases are read:

- **A using statement is there already.** A using declaration for the name, or a using directive for its namespace, stands before the use and reaches it: to the end of the block that holds the statement, or of the file. The namespace goes, however few the uses are. Ben asked for this case on 6 December 2026, after the first two were written. A using declaration in the body of a class names a member of a base class and covers nothing here.
- **A source file.** A name written with its namespace more than five times in the file, wherever the uses stand, is declared at the top of the file: behind the last include or `using` statement that stands outside every brace and before the first use, with a blank line behind an include. The uses in the heads of functions count here, since a declaration inside a function does not reach that function's own return type and parameters. A header gets no such declaration, since it would reach every file that includes the header.
- **A function.** A name written so more than five times in the body of one function, and not settled for its file, is declared at the start of that body. This serves the functions in headers, and the names that the file rule had to leave.

The second and third case count only the uses that no using statement covers.

A name is the namespaces and the first name behind them: `std::chrono::seconds`, and `KBase::KMatrix` in `KBase::KMatrix::map`. A namespace is one that the project declares, `std` with the namespaces inside it that `CppNames.STD` lists, or one that the project file names. A name written with a class is no finding, since `using` cannot shorten a member of a class. A definition written with its qualifier (`int grid::area(...)`) keeps it.

**Three cases are refused.**

- **Two names of one scope with the same last part.** Neither is a finding.
- **A bare name that may stand for something else.** No finding where the scope already writes the bare name and no using statement covers it. And no finding, for a using statement outside the functions, where another declaration of the last name would be found first at a use, or would clash: one outside every namespace that the file sees through its includes; one in a namespace around a use; or, for a use in a class or in a function of one, a member of any class of the project. The code could then mean something else and still compile. A declaration at the start of a function is found before all of these, so the rule for a function asks only whether the function writes the bare name. A use that a using statement covers keeps its namespace where its function declares the last name itself, as a parameter or a local name. Under a directive alone, a name keeps it where the file has a directive for another namespace that declares the same last name.
- **A function.** Where every use of a name is a call, the finding has advice and no patch: a call without its namespace is also looked up in the namespaces of its arguments and can reach another function. A name has a patch where it is known to be a type: the project declares a class, struct, enum or alias of that name, it is one of the types of `std` that `CppNames.STD_TYPES` lists, or some use declares something with it.

The first version of the second test refused a name whenever the project declared the last name anywhere else. On pershing, which is many programs in one repository, that refused 35 of 44 names, most of them for a declaration in a program that the file never includes. The test now asks what can be found at the use.

**The warning.** aji reads only the files of the project. What a library outside the project declares is not seen, so a using statement can clash with such a name or change what a bare name means, and the rule cannot know. Every patch of the rule says so: in its advice ("compile afterwards: what a library outside the project declares is not seen"), among what it leaves to the reader, and at the head of the patch file. From this rule on, the head of a patch file that changes code lists what its patches leave to the reader, for every rule. In C++ aji now compiles the patches of this rule and compares the machine code (Section 25), which settles the question for the build that it was given.

**How the declarations are read.** `aji.names.CppNames` reads them from their form and compiles nothing: a class, struct, union or enum with its name; the enumerators of an enum that is not scoped; an alias; a function with a body; and, outside the bodies of functions, a name that a type precedes and that `=`, `;`, `[` or a parenthesis follows, which is the form of a typedef, a variable, a data member and a prototype. A constructor, a destructor, an operator and a friend declaration declare no name. An include is followed to every file of the project with that file name, whatever its folder, so that the include folders need not be declared. What a library outside the project declares is not seen; the patch says so among what it leaves to the reader.

**When it runs.** The rule is one of the author's style. It runs where at most half of the namespaces that a file of the baseline writes out are written out more than five times in it, which is the feature `repeated-qualifier` of Section 14. pershing has 28 % and panj 23 %, so the rule runs for Ben's C++.

| Project file line | Meaning |
|---|---|
| `<rule id="repeated-namespace-name" always="true"/>` | Runs the rule without a baseline. |
| `<rule id="repeated-namespace-name" limit="3"/>` | Reports a name written more than 3 times. The default is 5. |
| `<rule id="repeated-namespace-name" namespaces="arma,Eigen"/>` | Names namespaces from outside the project, which the rule cannot see declared. |

**On the projects (6 December 2026).** No patch was applied and none was compiled: no C++ compiler is on the path of the machine that ran aji.

| Project | Names written with a namespace | Covered by a using statement | Declared at the top of a file | Declared in a function | Advice (a function) |
|---|---|---|---|---|---|
| pershing | 4465 uses | 129 names in 91 files, 460 uses | 9 names, 101 uses | 2 names, 17 uses | 6 names, 25 uses |
| panj | 2131 uses | 27 names in 21 files, 60 uses | 19 names in 12 files, 221 uses | 1 name, 8 uses | 19 names, 115 uses |
| expert-goggles | not counted | 2 names, 2 uses | 272 names in 148 files, 2880 uses | 8 names, 64 uses | 187 names, 1965 uses |

A name is counted once for each file or function that it is found in. Every patch passed its trial on tokens. One patch for pershing puts `using AAA::InvariantViolation;` behind the `using AAA::evector;` and `using AAA::imin;` that `aaa/src/bnum.cc` has; another takes `AAA::` from `AAA::GVector* gv` in a constructor of `aaa/src/cluster.cc` that begins with `using AAA::GVector;`. Most of what the rule finds in Ben's own C++ is of the first kind: the using statement is there and the namespace is written all the same. In expert-goggles, which was written by AI tools, almost nothing is declared with `using`, and the rule finds much to declare.

**The full name, and where the declaration may stand (14 December 2026).** The first version put at the top of a file the name as the use wrote it. Inside a namespace a use may write a name relative to that namespace: `detail::ArgBase` inside `namespace modcurses`, `core::Vector` inside `namespace vimcp`. A declaration outside every namespace must write `modcurses::detail::ArgBase`, and `using detail::ArgBase;` at the top of the file does not compile. An alias failed in the same way: `using mt::Board;` stood above the line `namespace mt = mtetris;` that declares `mt`. Both faults were found when the patch for modcurses was compiled. A declaration at the top of a file now writes the full name. The first namespace of the name is looked up from the namespaces around the use outward, as C++ looks it up, and an alias gives way to the namespace it names. An alias counts only where the file sees it: one of the file itself or of a file that it includes, outside the bodies of functions, or one that the body of the function of the use declares. The declaration is put in only where a file that the file includes declares the name, or where the name is of `std` or of a namespace that the project file names; a name that only the file itself declares is not yet declared at the top. A name whose first namespace is not found in this way, as one reached through a using directive, is left to the rule for a function, which writes the name as the use does. That rule leaves alone a name whose namespace is an alias that the body of the function declares, since the declaration would stand before the alias. A using statement that writes the full name now also covers a use that writes the name relative to a namespace.

On modcurses, the patch of the corrected rule, applied unchanged to the code as it stood before it, compiled without a warning, and the 275 tests of the project passed. On expert-goggles the first version wrote 280 declarations and the corrected rule writes 274. Of these, 91 at the tops of files now carry the namespaces in front (`using vimcp::core::Vector;` where the first version wrote `using core::Vector;`). Six are refused: in four test files the first version put `using solve::Method;` and the like at the top, above the `using namespace vimcp;` inside an unnamed namespace that makes `solve` visible. One name moved from the top of a file into a function, since the file reaches its namespace through a using directive. Another moved from a function to the top of its file: `appsupport/nonlinear_solver.cpp` writes `core::Vector` after the alias `namespace core = vimcp::core;` in a function body, and `vimcp::core::Vector` in the head of that function. The first version took the two for different names, and its declaration `using core::Vector;` at the start of the function stood above that alias.

There are now 32 rules. The self-test adds fifteen checks: the two fixtures with the text their patches leave (four checks), the wording of the findings in a source file and in a header with what a patch leaves to the reader, a name that a using declaration covers, the gate, and five on projects of several files worked by hand: a type of the project with a definition that keeps its qualifier; the three kinds of name that are refused; a member of a class that the declaration in a function comes before; a using directive with a local name, a second directive and a call; a namespace inside `std`; a name written relative to a namespace or through an alias, with a using statement that writes it in full; and the two places where a declaration would stand before what it names.

## 25. C++ read by Clang, and its patches proved by the compiler (23 December 2026)

In C++ the meaning of `<` depends on declarations, which may stand in another file. `x < y && z > (w)` is two comparisons where `x` and `z` are variables, and one call of a function template where `x` is a template. The first version of rule 27 judged by tokens, and it wrote two kinds of wrong patch: `is_same_v<T, A> || is_same_v<T, B>` became `is_same_v<T, A> || (is_same_v<T), B>`, and `Box<Pair<int, char>>::value == x || y` became `Box<Pair<int, (char>>::value == x) || y`. Neither compiles. Since no rule on tokens can settle the question, aji now does two things, at Dr. Wise's direction:

1. **Clang reads the conditions.** The operands of `&&` and `||`, where each begins and ends, and whether it is a comparison all come from Clang's syntax tree. aji asks `clangd`, the language server that comes with Clang and with CLion, for the tree of every file that has a `&&` or `||`.
2. **The compiler proves the patches.** With `--findings fixes`, every C++ patch that changes code is applied to a copy of the project, and every source that reads a changed file is compiled before and after.

**There is no way round either.** Where one of them cannot be done as described, aji stops with exit status 1 and a message that names the cause. It does not go on with less.

### The project file

```xml
<clang clangd="C:/path/to/clangd.exe"
       compile-commands="C:/path/to/build/compile_commands.json"
       environment="C:/path/to/vcvars64.bat">
  <skip glob="apps/old/**" reason="no build compiles it"/>
</clang>
```

| Attribute or element | Meaning |
|---|---|
| `clangd` | The program. |
| `compile-commands` | The commands of a configured build. CMake writes the file with `CMAKE_EXPORT_COMPILE_COMMANDS=ON`; CLion always does. |
| `environment` | A batch file that sets the environment of the compiler. The Microsoft compiler needs `vcvars64.bat`; GCC needs none. |
| `<skip glob="..." reason="..."/>` | Files that are not to be read or compiled, with the reason, which is required. The report names each of these files. No rule that reads conditions finds anything in them, and a patch in a file that no build compiles becomes advice. |

Paths are absolute, or relative to the folder of the project file.

A project needs the line when its language is C++ and either a rule that reads conditions runs (rule 27, which needs a baseline with the habit, or `always="true"`) or `--findings fixes` is given. Other runs, and every run on Java, do without.

**What stops a run:**

- no `<clang>` line, no `clangd` at its path, or a program there that is not `clangd`;
- no compile commands at their path, or a file that is not JSON;
- a file of the project with no compile command, and a header that no compiled source includes, unless a `<skip>` names it;
- a `<skip>` without a reason, or one that fits no file;
- a file in which Clang finds an error, since what it says of such a file cannot be trusted; for an error in an included file the message also names the place in the project that it comes from;
- with `fixes`: a batch file that is missing or fails, a source that does not compile as it stands, or a compiler that does not give the same object file twice for the same source;
- `--profile` with a date while a rule reads conditions, since Clang reads the files with the commands of today's build.

A `&&` or `||` that is not in Clang's tree, as in a branch of `#if` that the build leaves out, does not stop the run. The report names its file and line.

### The proof

The patches of one rule are applied together, as its patch file would apply them, to a copy in a temporary folder. The project itself is not touched. Each source is compiled with its own command, without debug information, from the same path to the same object file.

- **A rule of the author's style** (for C++ rules 26, 27, 28 and 32) must leave the machine code as it was: every function, every constant and every reference between them. Its patches then say "compiled to the same machine code", and nothing is left to the reader.
- **Any other rule** may change what the code does; `console-output` deletes statements. There the proof is that the project still compiles, and the patch file says that the tests must be run.

Three things would make equal code differ, and all are taken out of the comparison:

- **The numbers of the lines**, which macros such as `assert` store. Where a patch adds lines, the text before it gets blank lines at the same places; where it takes lines out, the text after it does. aji checks that the blank lines left the tokens as they were.
- **The text of the code**, which such macros store as well. `EXPECT_TRUE(a == b && c)` keeps `a == b && c` as a string. Where the object files differ, both texts are run through the preprocessor, the strings of the second are set to those of the first, and the results are compiled and compared. That is done only when the strings differ in nothing but parentheses, braces, blanks and namespaces, and the patch leaves the string constants of the file alone. The report names each source that needed it.
- **The numbers of the blocks**, with the Microsoft compiler only. It names a lambda, or a static object inside a function, after the number of the block that holds it, and it sorts the functions of an object file by name. One new pair of braces can therefore rename and reorder functions whose code is the same. aji reads the object file and compares it function by function, with these numbers left out. Two names that differ only in such a number are told apart by their order, so exchanging two lambdas is still seen. The names that `typeid` gives for types inside functions hold such numbers too, and may change.

**A patch that fails is a fault of aji.** aji looks for the culprits, first by file and then patch by patch, withholds them, and proves the rest again without them. The report marks each as FAULT OF AJI, the console lists them with what the compiler said, and the exit status is 3. Please report such a fault: it is an error in a rule and not in the project.

**What the proof does not cover.** A template that no source uses gives no machine code, so for a patch inside one there is Clang's reading and a check of the syntax, and no comparison. The proof holds for the build whose commands were given, not for another compiler or for a branch of `#if` that this build leaves out. A source that several targets compile is compiled with the first of its commands.

The trial on tokens (Section 13) still comes first, for every patch. It decides whether the finding is gone and whether the patch brings another.

### clangd and its headers

GCC's library needs some headers that belong to Clang itself, and the `clangd` inside CLion comes without them; Microsoft's library does not need them. For a project built with GCC, name the `clangd` of a full installation of LLVM. With the wrong one the run stops, and the message names the missing header (`mm_malloc.h`).

### On expert-goggles

The first run on this project, on 23 December 2026, stopped with exit status 1. The header `facilities/gms/include/vimcp/gms/gmsast.hpp` defaulted the `operator==` of `LoopStmt` at a place where `IfStmt`, which a `LoopStmt` can hold, was not yet complete. The Microsoft compiler accepted that and Clang did not, so Clang reported an error in 14 of the 244 files that it read, and each message named the place in this one header. On 24 December 2026 the header was corrected: the operator is declared in the class and defaulted after `IfStmt`. The Microsoft compiler, GCC and Clang all accept it, and aji reads the whole project.

The figures below were taken on 23 December on a copy of the project with the same correction.

| Rule | Patches | Same machine code | May change it | Sources compiled |
|---|---|---|---|---|
| `unbraced-body` | 1439 | 1439 | - | 173 |
| `bare-operands` | 103 | 103 | - | 93 |
| `repeated-namespace-name` | 61 | 61 | - | 60 |
| `console-output` | 8 | - | 8 | 27 |
| `unused-function-or-import` | 1 | - | 1 | 1 |

No patch was found at fault. The first version of rule 27 found 52 patches here where Clang finds 103. Reading takes about 100 s, the brace rule about 7 minutes in all, and the other rules together about 13 minutes with other work on the computer. In 45 test sources the macros of GoogleTest had stored the text that a patch changed.

On modcurses, with a debug build, all 60 patches of the four rules that apply were proved in 140 s.

### Tests

`aji.app.ClangTest` runs aji with a real `clangd` and a real compiler on three fixtures, `operands10.cpp`, `operands16.cpp` and `blocks.cpp`, and needs neither project. Its 24 checks cover both known faults, the expression with two meanings, overloaded and rewritten operators, macros, fold expressions, references and a branch left out by `#if`; five wrong patches, which the proof must find; braces that change the names of the lambdas after them, which it must accept; and 16 faults in the settings and in the project, each of which must stop the run or, for a skip, be reported.

```powershell
java -cp out\cli aji.app.ClangTest fixtures CLANGD COMPILER [ENVIRONMENT]
```

On 23 December 2026 it passed with GCC 15.2 and with the Microsoft compiler 19.52, both with clangd 24.0.0git. The self-test needs none of these programs and makes 314 checks, 20 more than before. The new ones cover the reading of JSON and of command lines, the strings that macros store, object files that the test writes itself, the search for the patches at fault, with a build that only looks at the text, and rule 27 in C++ with conditions that are given to it.

For Java nothing changed: the output for aji and for HexKrieg, with rule 27 switched on, is byte for byte what it was.

`ExpertGogglesTest` runs aji four times, three of them with Clang, and takes up to ten minutes. It does not compile the patches of the project, and says so. To compile them as well, give `fixes` after the project file:

```powershell
java -cp out\cli aji.app.ExpertGogglesTest projects\expert-goggles.aji.xml fixes
```
