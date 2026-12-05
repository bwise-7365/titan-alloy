# Plan: four more measures, each with suggestions

Written 8 November 2026. aji scores a code base with the M-score and explains where the score is lost. This plan adds four measures that ask different questions of the same dependency graph, each reported in the same form as the M-score, a grade followed by ranked moves with their gains, and ends with one combined list of moves that shows which measures each move improves. Ben chose the four and their order on 8 November 2026; the design notes at the end are his tasks 5 and 6.

The constraints stand: the JDK only; every measure a pure function of a `SystemModel` (files, dependencies, layers); formulas taken from the published papers, never from another tool's code; the folder `out/` left to IntelliJ; aji reads the code it measures and changes nothing in it.

## 0. Shared ground

- [x] **Grouping of files.** Measures 2 and 3 work on groups of files. The default group is the file's folder (its parent directory, which for Java is the package) for Java and the component (the path above the first `include`, `src`, `source`, `test` or `tests` folder, or failing those `gui`) for C++, where the folder would part every source from its own headers. `--group folder|component|top|layer` overrides. One option, read once in `Main`, passed to the measures as a `Map<String, String>` from file to group name.
- [x] **Package `aji.measure`** (layer 3 of aji, beside `score`): one class per measure, each returning a record with the grade, its parts, and a list of `Move` records. A `Move` is one of: `CUT a -> b` (drop one dependency), `MOVE f -> group` (give a file another group), `SPLIT f` (divide a file: an interface part and an internal part), `TEST f` (write a test that reaches f). Only `CUT` and `MOVE` can be tried on the model; `SPLIT` and `TEST` are advice.
- [x] **Report sections** in `ReportWriter`, one per measure, in the order below, after WHY THE COSTLIEST MODULES LOSE POINTS and before LAYERING VIOLATIONS. `--measures all` (default) prints them; `--measures mscore` gives the report as it was.
- [x] **Self-test fixtures by hand**, one small graph per measure with answers worked out on paper, in `SelfTest`.
- [x] **Project tests.** `ProjectRun` gains the general checks of each measure (bounds, parts that add up, every move offered improves its measure). The two project tests keep their counts of architecture checks.

## 1. Reach: Lakos's CCD, ACD and NCCD

Source: J. Lakos, *Large-Scale C++ Software Design*, Addison-Wesley 1996, chapter 4. Thirty years old, so past any patent; the formulas are in the book.

- [x] **Definitions.** For each file, its *reach* is the set of files it depends on, directly or through others, counting itself. CCD is the sum of the reach sizes over all files. ACD = CCD / N. NCCD = CCD / CCD of a balanced binary tree of N files, which is (N + 1) log2 (N + 1) − N. A tree-shaped system scores 1.0; a chain of N files scores about N / (2 log2 N). Files in one cycle reach one another, so a cycle inflates CCD, as in Lakos.
- [x] **Computation.** Transitive closure over the condensation graph with bit sets, as `Graphs.propagationCost` already does; share that code. Propagation cost is CCD / N², so it moves to the same section as a second reading.
- [x] **Grade.** NCCD at six decimals, with CCD, ACD and the number of levels (the derived layering already gives them).
- [x] **Parts.** The ten files with the largest reach (the heaviest users) and the ten most reached (the heaviest dependencies), each with the count.
- [x] **Moves.** For each dependency a -> b, CCD without it; rank by the fall in CCD; report the ten largest as `CUT a -> b: CCD −k (NCCD x.xxx)`. The section's preamble names Lakos's three remedies for a costly dependency: escalate the shared part to a higher level, demote it to a lower one, or insulate it (move the include from the header to the source, which takes the dependency out of every user's reach).
- [x] **Self-test.** A chain of 4 (CCD 10, NCCD 10 / (5 log2 5 − 4) = 1.314…, and the cut b -> c lowers it most, to 6), a star of 1 + 3 (CCD 7), a balanced tree of 7 (CCD 17, NCCD 1), a 3-cycle (CCD 9; any cut leaves a chain, CCD 6), and the cycle with a chord, which exercises the guard against skipping a cut that another dependency seems to cover.

## 2. Direction: Martin's instability, the Stable Dependencies Principle, and hubs

Source: R. C. Martin, "OO Design Quality Metrics: An Analysis of Dependencies", 1994, and *Agile Software Development*, 2002, chapter 20. Hub-like files follow the idea of Arcan (Fontana et al., 2016); the threshold rule below is aji's own and is said to be.

- [x] **Definitions.** For each group g: Ca(g), the files outside g that depend on a file of g; Ce(g), the files of g that depend on a file outside g; I(g) = Ce / (Ca + Ce), undefined when both are zero. Abstractness and the distance from the main sequence need a parser and are left out, with a note.
- [x] **Grade.** The share of dependencies between groups that point toward a group at least as stable: I(from) ≥ I(to). 100 % means that every dependency obeys the principle.
- [x] **Parts.** A table of the groups: files, Ca, Ce, I, and the dependencies out of the group that break the principle.
- [x] **Moves.** The violating group pairs, ranked by the dependencies they carry times the difference in instability, printed as `g -> h: k dependencies, I 0.1 -> 0.8`; each with its first three file pairs. Hubs: files whose fan-in and fan-out are both at or above the 90th percentile of all files and both at least 3, printed as `SPLIT f: fan-in a, fan-out b`.
- [x] **Self-test.** Three groups of 2, 2 and 1 files in a line with one back-edge: I = 2/3, 1/2, 1/3; one violation; the grade 4/5.

## 3. Partition fit: modularity Q and dependency profiles

Sources: M. E. J. Newman and M. Girvan, "Finding and evaluating community structure in networks", *Physical Review E* 69, 2004 (Q); E. Bouwers, A. van Deursen and J. Visser, "Dependency profiles for software architecture evaluations", ICSM 2011 (the four categories). Q is past any patent; the profiles are an academic paper with, as far as is known, no patent, which the README says.

- [x] **Q.** The dependency graph taken as undirected and unweighted, m edges; Q = (1 / 2m) Σ over pairs in one group of (A_ij − k_i k_j / 2m). A graph whose groups are two separate equal cliques has Q = 0.5; one group has Q = 0.
- [x] **Grade.** Q at six decimals, with the share of dependencies inside groups as the plain reading beside it.
- [x] **Moves.** For each file, each group that holds a neighbour of it; recompute Q with the file moved; keep the moves with a gain, ranked, printed as `MOVE f -> g: Q +0.0xx (uses k files there, k here)`. Q is recomputed in full for each candidate, which is cheap at this size and easy to check.
- [x] **Dependency profiles.** For each group, each file is hidden (no dependency crosses the group's boundary in either direction), inbound (used from outside, uses nothing outside), outbound (uses outside, not used from outside), or transit (both). The share of hidden files is reported for the system and per group; transit files ranked by crossing dependencies in times crossing dependencies out, as `SPLIT f`.
- [x] **Self-test.** Two triangles joined by one edge: Q = 12/14 − 1/4 − 1/4 = 5/14; no move is offered, since moving the joining file lowers Q; profiles: four hidden, one inbound, one outbound. Also one group (Q = 0), two separate cliques (Q = 0.5), and a file with one neighbour at home and three away, which is offered its move (Q 0.1172 to 0.1797).

## 4. Test reach

A folk measure; the SIG test-quality model has a version. No legal question.

- [x] **Input.** A project file names its tests with `<tests glob="..."/>` elements. Test files stay out of the production model and the score, as now, but their dependencies are read. For C++ the include folders apply to them as to the rest.
- [x] **Definition.** A production file is reached when a test depends on it directly or through production dependencies. For C++ the reach stops at headers: sources are linked, never included, so the share is taken over the headers (files that the project treats as headers: extension `.h`, `.hpp`, `.hh`, `.hxx`, `.inl`, `.ipp`), and the report says so. For Java every file counts.
- [x] **Grade.** The share of countable files reached, with the count of test files read.
- [x] **Parts.** The share per layer; the unreached files grouped by folder, folders with the most unreached files first.
- [x] **Moves.** `TEST folder`: a folder none of whose countable files is reached, with the count. Also the ten unreached files that the most other files depend on (the ones a test would be worth most for).
- [x] **Model.** `model.xml` gains `<test id="..."/>` lines and the test dependencies as `<dep from="test" to="file" test="true"/>`, so that a saved model can be scored again with the same result. The `<system>` reader accepts them.
- [x] **Self-test.** Four production files in a chain, one test on the second: 3 of 4 reached (Java rules).
- [x] **Project files.** `expert-goggles.aji.xml` declares `<tests glob="**/tests/**"/>`, `hexkrieg.aji.xml` `<tests glob="test/**"/>`, `aji.aji.xml` none (its tests are a layer).

## 5. Design note: one report form for every measure

- [x] Every section has the same four parts in the same order: the grade line (six decimals where the grade is a fraction of 1), a line naming the source, the parts (tables at three decimals), and MOVES (ranked, gains at three decimals, at most ten unless `--top` says more). The M-score section is left as it is; the new sections take its shape.
- [x] One `measures.csv` with a row per measure: name, grade, parts, for trend tracking beside `modules.csv`.

## 6. Design note: the combined list of moves

- [x] **Package `aji.moves`** (layer 4, beside `diagnose`): collects the `CUT` and `MOVE` moves of every measure, removes duplicates, and tries each one on the model: `CUT` drops the dependency; `MOVE` gives the file the group and, for the M-score, the layer that most files of the destination group have. For each move it recomputes the M-score, NCCD, the direction grade, Q, the hidden share and, for a `CUT`, test reach (a cut can take a file out of a test's reach).
- [x] **Ranking.** By the number of measures the move improves, then by the gain in M-score points. A move that adds a layering violation is marked.
- [x] **Report.** Section MOVES THAT HELP MORE THAN ONE MEASURE: a table with one column per measure, `+`/`−`/blank, then the gains; the first twenty. `moves.csv` holds them all.
- [x] **Advice list.** `SPLIT` and `TEST` moves cannot be tried; they follow in a short list under the table, each naming the measure that asked for it.

## 7. Closing

- [x] README: a section for each measure (definition, source, what the moves mean), the report order, the new options and file formats, reference figures for the four projects.
- [x] CLAUDE.md: the new sections of the report and how to read them; the counts of the self-test and the project tests.
- [x] `projects/aji.aji.xml`: the new packages in their layers.
- [x] Run the self-test, the two project tests and aji on aji; record the figures.

Done means: every box ticked, the self-test and both project tests passing, and the four reports read through once for sense.

**Done 8 November 2026.** Self-test 55 of 55. `ExpertGogglesTest` 35 of 35 on both project files. `HexKriegTest` 37 of 37, after two of HexKrieg's rules were revised for the games that play another game's rules (PGK plays PGG's), which HexKrieg's own changes of the same day had broken. The reference figures are in README Section 11 and CLAUDE.md Section 8. Nothing is committed; Ben commits.
