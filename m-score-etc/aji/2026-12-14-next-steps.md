# Next steps for aji and for DCVRP and LogAdj (written 6 December 2026, with additions of 14 December 2026)

This note records three lists that were proposed on 6 December 2026 and not yet chosen from: five things for aji itself, five things for the DCVRP and LogAdj modules of clever-monkey, and two smaller things for those modules. Section 4 adds three candidates for aji, taken on 14 December 2026 from the notes of 11 December on simplifying AI-written code. Nothing in the lists has been started.

The figures for DCVRP and LogAdj come from aji's run on the working tree of clever-monkey as it stood on the evening of 6 December 2026: 112 production files, 46 functions of cyclomatic complexity above 10, erosion 24.6 %, 7.27 weighted findings per 1000 code lines. Erosion is the share of complexity mass that lies in functions of complexity above 10, where the mass of a function is its complexity times the square root of its code lines.

## 0. The suite run (done on 6 December 2026)

Ben ran the suite on 6 December 2026, from 08:57 to 11:11, on the 74 staged files. No test changed outcome against the goldens of 5 December: DCVRP 216 tests (214 passed, 2 ignored), LogAdj 101 passed, no golden mismatch, no assertion failure, no error, and no message type changed its count. No log holds a warning of `ItineraryBuilder`, so the change to `bestSplice` never came into play. Everything staged in clever-monkey is now proved by the suite, except the splits of `drawOverlay` and `handleClick`, which no test reaches (Section 3). The run is in `diag/runs/2026-12-06-splits5`.

What the run was for: the five splits of 5 December (`printNodeCapacitySection`, `drawOverlay`, `bestSplice`, `handleClick`, `planResupply`) and the change to `bestSplice` (a detour is taken only when it is well formed and feasible) had not been run through the test suite. The import changes of 6 December are proved by identical bytecode and needed no run of their own, but the same run covered them. The command, from the root of clever-monkey:

```bash
diag/run-suite.sh --mode CompGolden --profile off --modules "DCVRP LogAdj" --run diag/runs/2026-12-06-splits5 --compare diag/runs/2026-12-05-goldens
```

The run takes about 2 hours 15 minutes. It is complete when `progress.txt` in the run folder has 67 lines. The result to expect in `digest.md` is no golden mismatch, no assertion failure and no error, and in its Section 6 "No test changed outcome."

State of the two repositories on the evening of 6 December 2026:

- clever-monkey, branch `27-basic-uofa`: 72 Java files and the two aji project files are staged. Nothing is committed.
- aji: 27 files are staged (rules 30, 31 and 32, with their helpers, fixtures, tests and documentation). Nothing is committed. This note is staged with them.

## 1. Five things for aji, in the order proposed

1. **Prove Java patches by bytecode inside aji's workflow.** Compile the project before and after a patch, compare the `javap -c -p` listings of every class, and mark the patch "proved" where they are the same. This covers the patches for blank lines, braces, parentheses and imports. The import change to 17 files of clever-monkey was proved this way in minutes on 6 December; each earlier step of the restyle needed a run of the suite. It needs the classpath of the project in the project file. The numbers of the constant pool and the runs of blanks must be taken out of the listings before they are compared.

2. **Make the extraction of an eroded function a patch.** Rule 20 names the lines to cut out and what they take. The new function and its call are still written by hand. That hand work gave the largest structural gain in DCVRP and LogAdj: erosion went from 47.5 % to 24.6 % over 24 splits. The first case to write is the simple one: a run of statements with one result and no jump out of it.

3. **Find needless guards across functions.** Rule 12 sees only what the same function already guarantees. The new measure would ask whether a value can be null at all by the text of the project: it is set from `new`, it is a final field set in every constructor, or it is a parameter that no caller passes null. This is the largest gap left between DCVRP and LogAdj and Ben's baseline: 31.3 comparisons with null in 1000 lines against 14.1, and 30.6 early exits against 17.9.

4. **Turn a nested or many-line conditional operator into a braced if and else.** DCVRP and LogAdj have 10.6 conditional operators in 1000 lines against Ben's 5.1. Three were rewritten by hand (`transitNote`, `variantName`, `islandMember`). A patch is feasible for an assignment, a declaration and a return.

5. **Use the habits of importing and of `using` as evidence in the estimate of the AI-written share.** The contrast in C++ is sharp: rule 32 finds 280 names to declare in expert-goggles and 11 in pershing, which is four times its size. The estimate for Java by function is still weak (4 % to 8 % of the AI-written functions found). Any new evidence must first pass the trials against Ben's limit: at most 5 % of his own code judged AI-written.

The first comes before the others because the second and the fourth change code and need a quick way to be trusted.

Two candidates that were left out of the five: a measure of the member names that several classes share (`DataField`, `Stop`), and a measure of functions that are nearly the same, which waits for the two papers of Tsantalis that have not been read.

### A task recorded and done on 22 December 2026: one check of the project tests failed

`ExpertGogglesTest` passed 51 checks and failed 1, and `HexKriegTest` passed 53 and failed 1. It was the same check in both: "style: the report has the section STYLE, and for each of the 35 features the counts of the AI-written, the person's and the other lines add up to the profile of the files as they stand". It failed before the restructuring of 22 December 2026 as well as after it. With the correction below the tests pass all 52 and all 54 checks.

**The cause.** Only one of the 35 features was at fault, `erosion`. The other 34 count whole things, so their sums are exact. The counts of erosion are sums of square roots, and `StyleFiles.number` writes them with six decimals. The check added three such numbers and compared the sum with a fourth by `==`. The figures of aji were right; the check was wrong.

**The correction.** `TextChecks.addsUp` allows a difference below 1e-5. Rounding can cause 2e-6 at most, and a real fault is at least 1, since no function has a mass below 1. The check was tried on tables of HexKrieg with one fault planted in each, and it failed as it should for a mass of 1 taken from the hits, a mass of 1 taken from the base, a base off by 0.0001, and one conditional operator too many.

**The next check.** It compares by `==` as well, and rightly. It reads a number that aji has written, read and written again, and the second writing changes nothing: 1,500,000 random counts from 1 to 1e9 all came back the same.

**When it began to fail.** The day is not known, and nothing in aji need have changed. By a simulation with counts of the present size, the comparison by `==` holds in about 31 % of cases for expert-goggles and 20 % for HexKrieg, as the rounding falls. Any commit in either project could turn it one way or the other, so the pass recorded on 4 December 2026 was probably luck.

## 2. Five things for DCVRP and LogAdj, in the order proposed

1. **`ItineraryBuilder` and its pairs of a classic and a Long form.** The file has 2209 lines. It holds 10 of the 46 eroded functions, both duplicate blocks that remain, and five of the ten heaviest functions (about 700 points of mass). Three pairs run in parallel: `itineraryFromSortedSerials` and `itineraryFromSortedSerialsLong`, `bestSplice` and `bestSpliceLong`, `potentialIntermediateEdges` and `potentialIntermediateEdgesLong`. aji measures only the 21 lines that are the same in both. The pairs have not been read side by side; that reading is the first step. Whether to merge a pair is Ben's decision, since the two modes may be kept apart on purpose.

2. **Guards that write a warning and then go on.** Three were seen in `ItineraryBuilder`: `if (null == itnry) { ...warn... }` followed by a use of `itnry` whatever the test said, in `bestSplice`, in `setLoadsAndTimes`, and before the call of `bestSplice`. Such a guard handles nothing. aji has no rule for it. The step is to add the rule, count the cases, and turn each into an assertion, as was done for the unread `totalWD` in `reorderCircularItinerary`. Five files hold 236 of the comparisons with null: `ItineraryBuilder` 56, `TransportController` 54, `TEntity` 50, `RelocationPlanner` 38, `Itinerary` 38.

3. **The five heaviest functions outside those pairs.** `ScenarioGenerator.placeBonusVehicles` (complexity 19), `TransportController.planDeliveries` (18), `StopOrderImprover.improve` (17), `ReplayModel.stateAt` (16) and `TransportController.selectSource` (17). Splitting them would take erosion to about 20.7 %. `ReplayModel.stateAt` has a test (`ReplayModelTest`); the other four are covered by the golden suite.

4. **The seventeen classes named `DataField`.** Each CSV reader names its record `DataField`, and the code writes a reader's name before `DataField` 395 times. A name for each reader's record would say what the record is, and would let rule 30 import it. The rename is mechanical and the suite can prove it. The bytecode will not be the same, since class names change.

5. **Failures and output in the analysis and viz code.** Six failures are discarded: three empty catches (`CapabilityGraphGenerator.parseLogFile` twice, `MapCanvas.zoomAbout`), one catch that returns null (`VizPaths.codeSourceDir`), and two functions of `LogAdjViz` that declare `throws Exception` (`confirmUndeliverable`, `runAdjudication`). Twenty-six console prints stand outside a `main`: `Itinerary` 7, `MultiRunCapabilityAnalyzer` 5, `ReadDCVRScenarioCSV` 4, `CapabilityGraphGenerator` 4, and six more in four files. Before a print is changed, check whether a golden file captures it; that has not been checked.

## 3. Two smaller things for DCVRP and LogAdj

- **Tests for the viz package.** No test reaches five of the seven files of `LogAdj/src/groupw/LogAdj/viz`: `MapCanvas`, `CapabilityChartFrame`, `Region`, `ReplayOverlay` and `LogAdjViz`. For that reason the suite proves nothing about the splits of `drawOverlay` and `handleClick`. The helpers that were split out of `handleClick` (`hitName`, `transitNote`, `routeLine`, `transportLines`) are static and can be tested without a window. Adding tests is outside the scope Ben set for the restyle, which left every test as it was, so it needs his word.

- **The project file.** `clever-monkey/aji/dcvrp-logadj.aji.xml` names no baseline, still counts the 15 findings of a rule that Ben rejected (`local-returned-at-once`), and does not switch rule 30 on. Three lines would make aji's figures follow his choices: a `<baseline file="..."/>` line for `baselines/fluffy-robot.profile.csv`, `<rule id="local-returned-at-once" enabled="false"/>`, and `<rule id="repeated-outer-name" always="true"/>`. The rule `wrapping-condition` was rejected for the same reason and has one finding left.

## 4. Three candidates from the notes of 11 December 2026 (added 14 December 2026)

The notes `../2026-12-11 AI Code Simplification Notes.md` summarize two papers of December 2026 and several tools that measure complexity. They were compared with this note and with aji on 14 December 2026. Most of their measures are already in aji: rules 7 to 11, 13, 15, 16, 22 and 23, REACH, and the cycles of the M-score. The rest measure code against a minimal or reference solution, where aji measures it against Ben's baselines. Their workflow, which asks a model for the shortest code that passes the tests, works against Ben's style, since that style adds lines (blank lines between phases, braces on every body, parentheses around the operands of `&&`). It also treats code that no test reaches as free to delete. Three items were kept.

1. **Count a `switch` once, and weigh nesting.** aji adds 1 for every `case`, as Lizard does by default. Sonar's cognitive complexity ([SonarSource, 2016](https://www.sonarsource.com/blog/cognitive-complexity-because-testability-understandability/)) counts a `switch` once and adds a cost for each level of nesting. A dispatch `switch` that is easy to read can therefore count as an eroded function under aji. The first step is a count: how many of the 46 eroded functions of DCVRP and LogAdj are above 10 mainly because of their cases. Cognitive complexity could then become a feature of the style profile, compared with the baselines of pershing, panj and fluffy-robot, and kept only if it separates Ben's lines from the AI-written lines. It should not become a target by itself. It rewards early exits, because they lower nesting, and Ben's baseline has fewer early exits than DCVRP and LogAdj (17.9 against 30.6 in 1000 lines).

2. **Ask for less code, and check while the work goes on.** `style-brief.md` tells an AI tool how Ben writes. It does not tell the tool to write less. Desai, Wu and Sengamedu ([arXiv 2612.04613](https://arxiv.org/abs/2612.04613)) found that one instruction to make the minimal change, and to add no tests, documentation, type annotations, error handling or refactoring that were not asked for, cut the mean size of agents' patches by 40 % over 14 models, with no significant change in the share of tasks solved. With the test files left out, the cut was 14 %. Such an instruction could be added to the brief. Gandhi et al. ([arXiv 2612.01914](https://arxiv.org/abs/2612.01914)) found that one cleanup pass at the end of a long task barely reduced slop, and that a cleanup triggered by a monitor reduced it most, at about 25 % less cost than the strongest periodic schedule. For aji this suggests a check that runs during AI work, for example on each commit, and reports when findings or erosion rise.

3. **Mark which eroded functions a test reaches.** TEST REACH is measured per file. A mark per function, saying whether a test calls the function directly or through other functions, would show beside each finding of rule 20 whether the suite can prove its split. The splits of `drawOverlay` and `handleClick` (Section 3) were found to have no test only after they were made. The idea follows the CRAP score, which combines complexity with test coverage. aji would read calls in the text and run nothing, so the mark would say that a test can reach the function, not that a test runs it. aji now resolves dependencies between files only, so the mark needs calls between functions.

## 5. Points to keep in mind

- Ben's scope for clever-monkey: change no Java outside `DCVRP/src` and `LogAdj/src`, and alter no test result. DESim and ServiceDecon are frozen.
- A change of behaviour is made only on purpose, with the baselines regenerated and reviewed. The change to `bestSplice` is such a change; no "bad splice" warning appeared in the run of 5 December, so the golden files are expected to stay as they are.
- No patch of rule 32 has been applied to pershing or panj, and none was compiled. What a library outside the project declares is not seen by that rule; compile after any of its patches.
- The run of Section 0 passed, so the staged state of clever-monkey in git is the proved state. The earlier copies in the scratch folder (`before5`, `before6`) are no longer needed.
