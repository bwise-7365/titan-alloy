# aji: notes for Claude sessions

aji estimates the modularity of a Java 17 or C++ code base with the M-score and reports where the score is lost. This note tells a session how to run aji from any directory and how to use what it writes. `README.md` in this folder is the full reference, and the section numbers cited below are its sections.

aji lives in `C:\repos\ghub-per\titan-alloy\m-score-etc\aji`. It is written in Java 17 and needs only a JDK. Every command in this note was run on 6 November 2026 from outside this folder.

## 1. Build

Compile the sources into a scratch folder of the session. The `out/` folder here belongs to IntelliJ, so leave it alone. Ben approved compiling and running aji in a scratch folder on 6 November 2026. Whether a session may build or test the repository being analysed is decided by that repository's own instructions.

Git Bash. Write the paths with a drive letter and forward slashes, so that the argument file holds paths `javac` can read:

```bash
AJI=C:/repos/ghub-per/titan-alloy/m-score-etc/aji
WORK=C:/path/to/the/session/scratch/folder
find "$AJI/src" "$AJI/test" -name '*.java' > "$WORK/aji-sources.txt"
javac -encoding UTF-8 -d "$WORK/aji-classes" @"$WORK/aji-sources.txt"
java -cp "$WORK/aji-classes" aji.selftest.SelfTest "$AJI/fixtures"
```

PowerShell:

```powershell
$aji = 'C:\repos\ghub-per\titan-alloy\m-score-etc\aji'
$work = 'C:\path\to\the\session\scratch\folder'
$src = Get-ChildItem "$aji\src", "$aji\test" -Recurse -Filter *.java | % FullName
javac -encoding UTF-8 -d "$work\aji-classes" $src
java -cp "$work\aji-classes" aji.selftest.SelfTest "$aji\fixtures"
```

The self-test ends with `314 passed, 0 failed`. The build takes a few seconds, so rebuild at the start of a session and whenever aji's source has changed.

## 2. Run

```bash
java -cp "$WORK/aji-classes" aji.app.Main PROJECT.aji.xml --out "$WORK/aji-out/NAME" --quiet
```

aji reads the source tree and changes nothing in it. It writes `report.txt`, `modules.csv`, `measures.csv`, `moves.csv` and `model.xml` to the output folder, and its last line on the console names that folder. Without `--out` the folder is `aji-out/NAME` under the current directory, which is the repository the session is working in. Pass `--out` to keep that repository clean.

With `--quiet` the report is written and not printed. Read `report.txt` afterwards; for the four projects here it is 250 to 500 lines, of which the M-score part is the first 100 to 180.

| Option | Use |
|---|---|
| `--explain K` | The number of modules whose loss the report explains (default 3). Raise it when the first three are settled. |
| `--top K` | The number of modules in the ranked list (default 25). |
| `--upward FAIL` | Stop with exit status 2 when a dependency breaks the declared order of the layers. |
| `--layers derived` | Ignore the declared layers and derive them from the dependencies. |
| `--cross`, `--lower` | The two open choices of the published definition (README Section 7). The report gives the score under all four combinations in any case. |
| `--measures mscore` | The M-score alone, without the four measures and the moves (README Section 12). |
| `--group folder|component|top|layer` | How files are grouped for direction and partition fit. The default, folder for Java and component for C++, is right for the projects here. |
| `--findings report` or `fixes` | Read the text of the project as well: the sections FINDINGS and ORIGIN (Section 10 below). The default is `off`, and with it the output is what it always was. |
| `--provenance git`, `--adopted DATE` | Who wrote each line, from the git history, for the share of AI-written code. Needs `--findings`. |
| `--baseline FILE[,FILE]`, `--profile DATE` | The style profiles to compare the project with, and writing one (Section 11 below). Need `--findings`. |

Exit status is 0 on success and 1 for a usage or input error. It is 3 when a patch of aji turned out to be wrong when it was compiled (README Section 25); tell Dr. Wise, since that is a fault in aji.

## 3. The project file

A project file names the root of a source tree, the language, and the layers. The four in `projects/` are `aji`, `hexkrieg`, `expert-goggles` and `expert-goggles-shared-layer`. A project file may be kept anywhere: `root` is absolute, or relative to the folder of the project file.

```xml
<aji-project name="myproject" root="C:/repos/ghub-per/MyProject" language="java">
  <exclude glob="test/**"/>
  <layer number="1" name="foundation">
    <path glob="src/core/**"/>
  </layer>
  <layer number="2" name="application">
    <path glob="src/**"/>
  </layer>
</aji-project>
```

- Layer 1 is the top: the code that the most other code depends on. A larger number is a lower layer, and a lower layer depends on the layers above it. In the report, "from lower layers" therefore means "from the code that uses this module".
- A file belongs to the first layer whose pattern matches it, so a specific pattern must come before a general one. A pattern may name one file.
- With declared layers, a file that matches no layer is left out of the score. The report counts such files under INPUT and lists them under FILES LEFT OUT at its end. Check that list after every change to the patterns.
- `language` is `java` or `cpp`. For Java the package comes from the `package` statement, so source roots need no declaration. For C++, `<include dir="..."/>` names include folders.
- `<tests glob="..."/>` names the test files. They stay out of the score, and the test-reach measure reads their dependencies. Keep the `<exclude>` line for the same folder as well: the tests pattern is matched first, so both together mean "not scored, but read as tests".
- References to code outside the root are ignored. For HexKrieg that is the sibling repository HexRules.
- Folders named `.git`, `.idea`, `.vs`, `.vscode`, `build`, `cmake-build-*`, `out`, `target` and `node_modules` are excluded unless `default-excludes="false"` is given.

Take the layers from the architecture the repository documents (its `CLAUDE.md`, its README, its build files). Where it documents none, run once with no `<layer>` element. aji then derives the layers, and `model.xml` gives the derived layer of every file, which is a starting point for an order. Section 5 of the README has the whole format.

## 4. Reading the report

The sections come in this order.

- INPUT gives the number of files and of dependencies. A restructuring that only moves files between packages or folders leaves the number of dependencies unchanged. HexKrieg had 394 before and after each of its three steps. A change in the number means that the code changed, or that a name now resolves differently.
- RESULT gives the M-score, the score under the four readings, and the score with derived layers. The derived score is lenient, since only dependency cycles form modules under it.
- WHERE THE SCORE IS LOST divides the loss among module size (SP), dependencies from lower layers (CLDDP) and dependencies inside modules (IMCP). The largest of the three decides what kind of change can help.
- LAYERS gives the files, the modules and the largest module of each layer. A layer whose files all form one large module is where a size loss comes from.
- MODULES THAT LOSE THE MOST ranks the modules by the points they cost. Work from the top of this list.
- WHY THE COSTLIEST MODULES LOSE POINTS explains the first modules of that list (README Section 9).
- REACH, DIRECTION, PARTITION FIT and TEST REACH are the four measures beside the M-score, each with a grade, its source, its parts and MOVES (README Section 12). REACH is Lakos's NCCD, lower is better, with the dependencies whose cut shortens the most reach. DIRECTION is the share of dependencies between groups that point toward a group at least as stable (Martin), with the violating pairs and the hub files. PARTITION FIT is the modularity Q of the groups and the share of hidden files, with the files that belong with another group and the transit files. TEST REACH is the share of production files (headers, in C++) that some test depends on, with the folders no test reaches.
- MOVES THAT HELP MORE THAN ONE MEASURE tries every cut and move the measures suggested and shows, with `+`, `-` and `.`, which of the six grades each one improves. Work from the top of this list when asked for changes that several measures agree on; the splits and tests under it are advice that cannot be tried.
- LAYERING VIOLATIONS lists the dependencies that point from a higher layer to a lower one.

A module is computed, never declared: it is a set of files of one layer that dependencies inside the layer link together. Its label is the folder its files share and its size, so several modules can carry the same folder. The column `first_file` of `modules.csv` tells them apart.

The explanation of a module has these parts.

| Part | What it tells | What to do with it |
|---|---|---|
| Folders, joining files | Which folders or single files link the rest of the module together. | A folder or file that leaves several pieces is a candidate for a layer of its own. |
| What if | The score with one folder or one joining file as a layer of its own, with the gain in points. | These are trial results that cost nothing. Each is one change taken alone. |
| Cycles | Groups of files that depend on each other, directly or through others. | The files of a cycle cannot be put in different layers. Dividing them needs a change to the code that removes one direction of a mutual dependency. |
| Layered as finely as its cycles allow | The score if the module were divided as far as layers can divide it. | This is the most that new layers inside the module can gain. When it is small, leave the module alone. |
| From lower layers | The number of dependencies on the module from below, what each one costs, the files most used from below, and the lower files that use the most of it. | The loss falls when the code below uses fewer of the module's files. |

`model.xml` holds the files with their layers and every dependency as `<dep from="A" to="B"/>`, meaning that A depends on B. Search it to see what uses a file. Compare the sorted `<dep` lines of two runs to see which dependencies a change added or removed. It is also a valid input to aji.

`modules.csv` has one row for each module with every term of the formula. Its values are fractions of 1, where the report gives percentage points. `measures.csv` has one row per grade, and `moves.csv` every move tried with the six grades after it, for trend tracking and for sorting in a spreadsheet.

## 5. From a report to a change

This method produced the three steps on HexKrieg (37.8 % to 84.6 %) and the three on aji itself (59.1 % to 75.3 %).

1. Run aji with the layers of the documented architecture. Confirm that no file is left out by mistake and that the violations are the ones expected.
2. Take the modules that lose the most. Use the explanation to find what holds each one together.
3. Try a candidate layering before moving any file. Copy the project file to the scratch folder, give it an absolute `root`, and assign single files to new layers with patterns placed before the general ones. This was the trial for HexKrieg's front ends, when `HexPanel` and `SwingControls` were still directly in `src-gui/`:

   ```xml
   <layer number="10" name="trial: base of the front ends">
     <path glob="src-gui/HexPanel.java"/>
     <path glob="src-gui/SwingControls.java"/>
   </layer>
   <layer number="11" name="front ends">
     <path glob="src-gui/**"/>
     <path glob="src-hksim/**"/>
   </layer>
   ```

   The score of the trial is the score the real change will give, provided the change moves files and leaves the dependencies as they are. On HexKrieg the trials gave 81.182 % and 84.615 %, and the runs after the real changes gave the same figures. Quote the trial score when recommending a change.
4. Make the change in the code so that packages or folders follow the new layers, and shorten the patterns to match. Run aji again and compare three figures with the trial: the score, the number of dependencies, and the number of violations.
5. Record the rules of the architecture as checks (Section 7 below).

When asked for the best improvements, rank the candidates by the points their trials gain, and say for each one whether it only declares or moves layers or also changes code. When asked for changes that help more than the M-score, take them from MOVES THAT HELP MORE THAN ONE MEASURE, which has already tried each one under all six grades; a cut there is a dependency to take out of the users' reach by one of Lakos's remedies, not an include to delete.

## 6. Points that are easy to misread

- Upward dependencies are left out of the score. A wrong order of layers therefore does not lower the score by itself. Read the score as a statement about the declared architecture only when LAYERING VIOLATIONS is 0.
- A module of fewer than five files pays no size penalty and no penalty for the dependencies inside it. Part of the gain from taking a five-file module down to four files is this threshold. Say so when reporting such a gain.
- In a small system a few dependencies fill a large share of the possible pairs, so the loss to dependencies from lower layers is high. aji itself, with 31 files, loses all its points that way.
- A what-if gives what the metric would give. Whether a new layer describes the architecture is for a person to decide. For a C++ library, declaring the headers a layer above the sources raises the score with no change to the code.
- Scores from aji can be compared with each other when the layers were declared in the same way. They cannot be compared with the scores published in the paper (README Section 1).
- A type named only in a comment or in Javadoc is no dependency. A local variable or method with the name of a type in scope is taken for that type, which is rare under Java naming conventions (README Section 6).
- The M-score serves better for following one project over time and for choosing what to review than as a pass or fail threshold.

## 7. Tests on the projects

`aji.app.HexKriegTest` and `aji.app.ExpertGogglesTest` run aji on a project and check the outputs, the formula and the rules of that project's architecture. Each takes the project file as its argument and writes to `aji-out/NAME` under the current directory, so run them from the scratch folder:

```bash
cd "$WORK" && java -cp aji-classes aji.app.HexKriegTest "$AJI/projects/hexkrieg.aji.xml"
```

Each check prints PASS or FAIL, and a failed rule names up to five of the dependencies that break it. On 4 December 2026 ExpertGogglesTest passed its 52 checks and HexKriegTest its 54. They did so again on 22 December 2026. Seventeen of each are the checks on the text (README Section 13): they run aji twice more, with `--findings fixes --provenance git` and then from the provenance table (for a C++ project with `--findings report`, unless `fixes` follows the project file, since compiling the patches takes many minutes), and write `aji-out/NAME-findings` and `aji-out/NAME-findings-table`. When HexKrieg adds a game that plays another game's rules, add the pair to `RULES_PLAYED` in `HexKriegTest`. To give another project such a test, write a class like `test/aji/app/HexKriegTest.java`. `ProjectRun.test` runs aji and the general checks; `run.deps(...)` and `run.files(...)` select dependencies and files for the project's own rules.

## 8. Reference figures (4 December 2026, and 23 December for aji; default options)

| Project file | Root | Files | Dependencies | Layers | M-score | NCCD | Direction | Q | Test reach |
|---|---|---|---|---|---|---|---|---|---|
| `projects/aji.aji.xml` | this folder | 159 | 1078 | 12 | 77.784 % | 3.641 | 92.284 % | 0.035 | not declared |
| `projects/hexkrieg.aji.xml` | `C:\repos\ghub-per\HexKrieg` | 112 | 631 | 13 | 80.404 % | 2.976 | 99.248 % | 0.051 | 96.429 % |
| `projects/expert-goggles.aji.xml` | `C:\repos\ghub-per\expert-goggles` | 404 | 840 | 15 | 85.791 % | 2.031 | 90.764 % | 0.542 | 93.846 % |
| `projects/expert-goggles-shared-layer.aji.xml` | the same | 404 | 840 | 6 | 53.513 % | the same | the same | the same | the same |

None of the four has a layering violation. aji on aji needs only this folder, so it is the quickest check that a build works. Its figures move whenever aji's own source changes: on 6 November it had 31 files, 118 dependencies and 75.155 %; the measures added seven files (39 files, 71.526 % on 8 November); the infrastructure for findings added 29 on 4 December (68 files, 75.973 %), the first six rules nine more (77 files, 76.847 %), the style profile nine more, the rules of Stages 2 to 4 the rest (112 files), the estimate by commit one more (113 files), the additions of README Section 22 three more (116 files, 852 dependencies and 77.296 % on 4 December), the two rules of README Section 23 three more (119 files, 878 dependencies and 77.335 %), and the rule of README Section 24 two more (121 files, 897 dependencies and 77.239 % on 6 December), and the division of the longest functions and of `aji.slop` into packages the rest (138 files, 986 dependencies and 80.319 % on 22 December), and the reading and compiling of C++ of README Section 25 another 21 (the row above, 23 December). HexKrieg's figures moved with HexKrieg (83 files and 84.615 % on 6 November; 102 files and 84.136 % on 8 November), and expert-goggles's with expert-goggles (335 files and 85.691 % on 8 November). clever-monkey keeps its own two project files in `C:\repos\ghub-per\clever-monkey\aji`; on 4 December `dcvrp-logadj` had 112 files, 535 dependencies and 87.717 %, and `nwu-desim` 67 files, 212 dependencies and 81.978 %.

## 9. Changing aji

aji uses only the JDK; keep it so. Its packages are its layers, declared in `projects/aji.aji.xml` and listed in Section 11 of the README. After a change, run the self-test, the two project tests, and aji on aji, and bring the README up to date where behaviour or recorded figures changed. A new measure goes in `aji.measure` as a record with `of` (everything) and `grade` (the grade alone, for the trials), returns its suggestions as `Move`s, gets a section in `MeasureWriter` in the same four parts as the others, a column in `Trials.Grades` if the trials are to recompute it, a hand-worked case in the self-test, and a paragraph in README Section 12. `PLAN.md` is the plan the four measures of 8 November were built to.

A rule for findings goes in `aji.slop.rules` as one class that implements `Rule` and depends on no other rule. It takes its entry from the table of `Rules`, keeps its word lists in `Words`, reports each finding with a fix, and is added to `Rulebook.implemented()`. It gets a fixture in `fixtures/slop` that it must find, with the text its patches must leave (`NAME.after.txt`), and one that it must not; hand-worked checks in `SlopRulesSelfTest`; a reading of its findings on the real projects for precision; and a paragraph in README Section 13. Run a new rule on the five projects before writing its fixtures: five of the first six rules changed after their first run on real code. A helper that several rules need goes in `Words` or `Blocks` of `aji.text` (word lists; braces and statements), `Comments` (a comment line by line, and where it stands), `JavaNames` (what a Java file imports and declares, and what a bare name stands for) or `CppNames` (the namespaces of a C++ project and the scopes that declare each name), so that no rule depends on another. The packages under `aji.slop` are layers of their own (`edits` and `cuts`, then `rules`, then `grades`), so put a new class in the package of its layer; aji on aji reports a layering violation when it is in the wrong one. `PLAN-slop.md` is the plan; all its rules are written, 1 to 25 and the three of the author's style, 26 to 28. Rule 29, `misplaced-function`, was added after the plan (README Section 22), and rules 30 to 32, on qualified names, on 6 December 2026 (README Sections 23 and 24). A rule whose fix is a patch reads one file at a time (`find`, not `findAcross`), since the trial of a patch runs the one-file rules again; it reaches the other files through the corpus of its context. For a patch to Java, also parse the files before and after and compare the syntax trees (`aji-out/regression-2026-12-04/astcheck.sh`, which builds nothing). Before offering a patch to Java that changes code, apply it to a copy of some code that compiles and compile the copy: that check found a fault in rule 27 that the token trial had passed. For C++ aji does this itself (README Section 25). A rule that must know what a piece of C++ means asks Clang through `Context.conditions()` and says so in `readsConditions`; it must not judge `<` or `&&` by the tokens around it. A measure that describes the code, as ORIGIN does, has no moves and no column in `Trials.Grades`.

To check that a change leaves the old output alone, run `aji-out/regression-2026-12-04/regress.sh CLASSES OUTDIR` and compare with `compare.py BEFORE AFTER`. The folder `before` there holds the output of 14 runs of aji as it was on 1 December 2026 (commit e95add8) on expert-goggles, clever-monkey and HexKrieg. A comparison with that folder needs `--sort-asked-by`, since that build listed the measures that asked for a move in an order that varied from run to run. The folder is ignored by git; the README records the result.

## 10. The text of a project (4 December 2026)

README Section 13 is the reference. In brief:

```bash
java -cp "$WORK/aji-classes" aji.app.Main PROJECT.aji.xml --out "$WORK/aji-out/NAME" --quiet \
    --findings report --provenance git
```

- The first six rules are on comments: `process-comment` (the prompt, the plan or the history of a change), `restating-comment` (says what the statement below it says), `narration-comment` ("This method…", "Step 2:"), `section-decoration` (rules of dashes and framed titles), `doc-restates-name` ("Gets the name." above `getName`), and `placeholder-remark` ("for now", a TODO without a ticket). FINDINGS lists what they find, each with a patch or advice. `section-decoration` gives way to the style of the house, and the report says so under "Switched off"; a project that divides its files with such rules on purpose can also switch it off with `<rule id="section-decoration" enabled="false"/>`. Duplication is the share of code lines inside a copy that rule 15 or rule 16 found. Erosion needs no rule: it is the share of complexity mass in functions of cyclomatic complexity above 10, and its list of the heaviest functions is the place to start a review of a long function.
- ORIGIN gives the share of AI-written code lines as an interval. The lower end is what the git history records (a commit with an AI co-author trailer); the upper end adds every line with no record. Report both ends. The estimate adds lines only where a rule has a weight in `calibration.csv`; on 4 December 2026 that was the NWUtilities and DESim part of clever-monkey alone, where rule 1 has the weight 3.0 (3.58 findings in 1000 AI-written lines against 0.12 in a person's) and rules 5 and 6 have weights near -1.4 (their findings there are a person's empty tags and TODO marks); the estimate added 6 lines.
- The estimated part of the share is worth quoting only where the project file names both sides of the estimate, a baseline of the author and a profile of AI-written lines (README Section 15). ORIGIN then shows the trial: how many of a person's functions the estimate calls AI-written, and how many of the AI-written functions it finds. Quote those two rates with the share. On 4 December 2026 they were 0.7 % and 39 % (68 % of the lines) for C++, with Ben's own code as the baseline, and 1.1 % and 4 % to 8 % for Java, which is too weak to rest on. Those are the rates by function alone; with the commits judged as well (Section 12 below, README Section 21) Java is no longer too weak where the project has a git record. Without both sides the old estimate by weights runs, and it adds almost nothing.
- Ben's limit (4 December 2026): at most 5 % of the author's own code judged AI-written. The default threshold of 4 keeps every measured case under it; `--threshold 3` stays under it for his C++ and not for HexKrieg. Do not lower the default without measuring again on pershing, panj and HexKrieg.
- The estimate measures style and not authorship. Say so when reporting it, and do not use it on a project without a baseline from its own authors.
- The adoption date is in the project files here as 2026-07-01, which Ben set on 4 December 2026 for all Java and C++ in ghub-per. clever-monkey's two project files carry the same line. A line from an unmarked commit before that date counts as a person's. Where a commit before the date is marked as AI-written, the mark decides (Ben, 4 December 2026): its lines count as AI-written, and the report counts them. In HexKrieg and clever-monkey the marked commits begin on 6 July 2026, so with this date that count is zero.
- "files whose functions were not found" are files whose braces do not match as the lexer sees them. Their comments and line counts are still read.
- With `--findings fixes` aji writes patch files and a brief. It applies nothing. A patch file says how its patches were tried: proved safe (comments and spacing alone), compiled to the same machine code, compiled, or, for Java, only checked on tokens.
- For C++ aji reads the conditions with Clang and, with `fixes`, compiles every patch that changes code before and after (README Section 25). The project file says how, in its `<clang>` line. When something is missing or broken aji stops with an error that names it. Correct the cause; do not switch the rule off or add a `<skip>` to get past it without Dr. Wise's word. He does not want such problems papered over. A run with `fixes` on expert-goggles takes many minutes, so give `--rule ID` to prove one rule at a time, and run it in the background.
- After a change to `aji.clang`, `Proof`, `Conditions` or rule 27 in C++, run `aji.app.ClangTest` with GCC and with the Microsoft compiler as well as the self-test (README Section 25). Each takes less than a minute.

## 11. The style of a project against a baseline (4 December 2026)

README Section 14 is the reference. With `--findings`, the report has a section STYLE: 35 features of how the code is written (braces, blank lines, comments, names, parentheses, guards, namespaces), each for the lines recorded as AI-written, for the lines that are a person's by the date, and for a baseline.

- The baseline is one or more profiles named in the project file with `<baseline file="..."/>` or on the command line with `--baseline`. The folder `baselines/` holds three profiles of Ben's own code as of 2026-07-01: `pershing.profile.csv` and `panj.profile.csv` (C++, 323,952 lines together) and `fluffy-robot.profile.csv` (Java, 9849 lines). For a C++ project of Ben's use the first two, for a Java project the third.
- To write a profile, run aji on a project file with `--findings report --profile DATE`. It reads the files of the last commit before DATE from git, so it gives the code as it stood then, whatever was changed later. Copy the `profile.csv` it writes to where the baseline is kept. Name third-party code in the project file with `<vendored glob="..."/>` first.
- Read the table from the top: the features are listed with the furthest from the baseline first, each with a word (slightly, clearly, strongly more or less). "too few to compare" means fewer than 30 cases or 300 lines on one side.
- The section describes and suggests no move. On 4 December 2026 the AI-written lines of expert-goggles and of HexKrieg differed most from the baseline in the same ways: almost no blank lines inside function bodies, many more conditional operators and early exits, more decisions in the same number of lines, and none of the parentheses that Ben writes around the operands of `&&`.
- A new feature goes in `aji.style.Feature` with its counting in `Style`, and gets its expected counts in the two tables of `StyleSelfTest`, worked out by hand from `fixtures/slop/java/StyleNotes.java` and `fixtures/slop/cpp/style9.cpp`. A new feature makes older profiles lack a row, which reads as nothing counted; write the profiles again.

## 12. The estimate by function (4 December 2026)

README Section 15 is the reference.

- A project file names the author's side with `<baseline file="..."/>` and the AI-written side with `<ai-profile file="..."/>`. Take the AI-written side from another project than the one measured, so that the trial in ORIGIN stays a fair one. `baselines/` holds five such profiles; a run with `--provenance git` writes a new one as `profile-ai.csv`.
- The section ESTIMATE lists the functions judged AI-written, the surest first, with the parts of the evidence. `judged.csv` has every function. `fixes/ai-written.patch` (with `--findings fixes`) holds the patches for AI-written code: those on lines that git records as AI-written and those in functions judged so. aji applies nothing.
- `--threshold X` moves the trade: at 3 more is found and more of the author's code is misjudged; at 6 the reverse. The default is 4. README Section 15 has the table.
- With `--provenance git` the estimate also judges each commit as one unit, all the lines it last changed (README Section 21). A commit is judged at twice the threshold, under the outside references and under the project's own recorded lines, and its verdict goes before that of a function. ESTIMATE lists the judged commits that have no record, and `judged-commits.csv` has every commit. ORIGIN gives a second trial, "commits and functions"; quote those two rates with the share. On 4 December 2026: HexKrieg 0.7 % of a person's lines misjudged and 62.5 % of the AI-written lines found, share 79.5 % to 84.8 %; expert-goggles share 97.5 % to 99.5 %. The figures move in steps, since a few commits hold most of the lines: read the list of commits before quoting a share.
- Only the rules on comments are evidence in the estimate, and a rule that gave way in a project is none there. Do not widen that without measuring the trials of README Sections 15 and 21 again: with the other rules HexKrieg went over the limit (README Section 21). The eight profiles of `baselines/` were written again on 4 December 2026 and the trials measured with them; after writing one again, measure again. To do so without git each time, run once with `--provenance git`, keep its `provenance.csv`, and run the other thresholds with `--provenance` on that file. Never judge with a person's side from the project and an AI-written side from outside, and never against a baseline of another language: with the C++ profiles, the one large commit of fluffy-robot is judged AI-written.
- A run whose project names a baseline also writes `style-brief.md`: the author's habits as instructions, to copy into the instructions an AI tool reads (the `CLAUDE.md` of the repository that is measured). It asks nothing where the code is already on the author's side, and nothing that would make code worse (README Section 22).
- For a function above the limit, rule 20 now also names the whole computation of one variable where its statements are not one run (README Section 22, after the CSMR 2009 paper in `references/`; the code is `Slice`). It is offered for about one such function in seventy. The finding names the lines that leave and those that stay in both; check what it leaves to the reader before acting on it. A new refusal belongs in `Slice` with a self-test case: each of the present ones came from a wrong suggestion read in real code.
- Rule 29, `misplaced-function`, reports a static or free function that names nothing of its own file, is called from another file and not from its own, and uses what the functions of another file use (README Section 22, after the IJITCS 2017 paper in `references/`). Its findings are few (9 on the five projects) and are advice to be judged: read the function before recommending the move. Its fix is a move of the kind `RELOCATE`.
- STYLE sets out erosion by itself: the project now, as it stood before the adoption date, by who wrote the lines, and the baseline. It separates code bases that are AI-written throughout (71 % and 75 %) from Ben's own (43 % to 49 %) and separates little inside a mixed project. The figure before the date is read with today's patterns, so compare its number of functions before trusting it.
- To try the estimate on code of a known author, run it with references taken from other code and read the lines "False positives" and "Found" of ORIGIN.
- Two rules follow the author's style and run only where the project's baseline shows the habit (README Section 16): `no-blank-lines` puts blank lines between the phases of a function, and `bare-operands` puts parentheses around a comparison beside `&&` or `||`. With Ben's baselines the first runs for C++ and Java and the second for C++ alone. Their patch files are large (hundreds of places in expert-goggles and HexKrieg). The first is proved safe. The second changes code tokens: in C++ aji compiles it and compares the machine code, and in Java the project must be built and tested after it. Apply one rule's patch file, then run aji again before applying another to the same files.
- Rules 7 to 12 and 14 (README Section 17) find discarded failures (an empty catch, a catch that only prints, a catch that returns a default, a catch that only rethrows, `throws Exception`), guards that the code before them makes needless, and a local returned at once. Most of their fixes are advice. Those with a patch change code and may change what it does, so build and test after applying one.
- Rules 13, 15, 16, 17 and 20 (README Section 18) find a function that only passes its parameters on, the same function in two files, the same ten lines twice in one file, statements that differ only in literals, and functions of complexity above 10. Rules 13, 15 and 20 give moves (inline, merge, extract), which stand in MOVES THAT HELP MORE THAN ONE MEASURE; rules 16 and 17 give advice with a sketch, which `brief.md` shows. For a function above the limit, the finding names up to three runs of statements to cut out, with the complexity of both parts; they are found and ranked as in Silva, Terra and Valente (ICPC 2014), and the comment of `ErodedFunction` says where aji differs. A helper that several of these rules need goes in `Blocks`.
- Rules 18, 19 and 21 to 25 (README Section 19) find ladders of `if` that compare one thing with constants or test its type, a condition that wraps the rest of a deep function, functions that were not written, private functions and imports that nothing names, files with no user, console output in a file without `main`, and tests that assert nothing. Read the exemptions in that section before calling a finding wrong. The orphan rule sees only the project: a file used from a part that the project file leaves out is reported.
- Rule 28, `unbraced-body`, puts braces round a body of one statement. Ben asked for it on 4 December 2026. It follows the baseline like rules 26 and 27, and with Ben's baselines it runs for C++ and Java. Its patch files are the largest (1803 places in HexKrieg, 1489 in expert-goggles). By Ben's word of 4 December 2026 a body of one word stays on the line of its head (`if (c) { return; }`) and any other body gets a line of its own. A patch of a rule of style is not refused for bringing a finding of another rule of style.
- Rules 30 and 31 (README Section 23, Ben's word of 6 December 2026) shorten qualified names in Java. Rule 31, `package-qualified-name`, imports a type that the code writes with its package; it follows the baseline and runs for Ben's Java. Rule 30, `repeated-outer-name`, imports a name written with its outer class more than five times in a file (`Map.Entry`, a static final field of a project class). Ben's own Java does not show that habit (55.6 % in fluffy-robot), so the rule runs only where the project file says `<rule id="repeated-outer-name" always="true"/>`. It leaves a last name that two types of the project share (`DataField`), the constants of the JDK and of enums, and a name whose bare form is not free. Apply rule 30's patch, run aji again, then apply rule 31's. An import cannot change behaviour, so prove such a patch by the bytecode: `javap -c -p` of every class before and after, with the numbers of the constant pool and the runs of blanks taken out, must be the same.
- Rule 32, `repeated-namespace-name` (README Section 24, Ben's word of 6 December 2026), is the same for C++, in three cases. Where a using declaration or directive of the file already covers a name, the namespace goes, however few the uses. Of the uses that nothing covers, a name written with its namespace more than five times in a source file is declared with `using` at the top of the file, and one written so more than five times in a function body, and not settled for the file, at the start of that body. A header gets no declaration at its top. It follows the baseline (`repeated-qualifier`) and runs for Ben's C++. It refuses two names with one last part, a bare name that another declaration could hide or clash with, and gives advice without a patch for a name that is only ever called, since a call without its namespace is also looked up through its arguments. Its test of what a declaration could hide reads the project's text and compiles nothing, and it does not see what an outside library declares: name such a library's namespace with the option `namespaces`. Every patch carries that warning, in its advice and at the head of the patch file; pass it on with any patch of this rule, and build and test after it. On 6 December 2026 it offered patches for 140 names in pershing (129 of them already under a using statement), 47 in panj (27) and 282 in expert-goggles (2); none was applied or compiled, since Ben builds his C++ himself and no C++ compiler was on the path. On 14 December 2026 its patch for modcurses was compiled and failed: a declaration at the top of a file wrote a name relative to the namespace of its uses (`using detail::ArgBase;`) or above the alias it named. A declaration at the top now writes the full name, follows only the aliases the file sees, and is put in only where an included file declares the name (README Section 24); the corrected patch compiled and passed the project's tests.
- The papers that were read from files are in `references/`. Duplication is no evidence of an AI tool in Ben's code (pershing 24.6 %, expert-goggles 1.6 %; README Section 20): do not add it to the estimate, and do not shorten the window of rule 16, without measuring again.
- README Section 20 records which of the plan's papers were read and what each changed. Two were read in full (Silva, Terra and Valente; Orlanski et al.). The two papers of Tsantalis could not be opened from this machine and were checked through other papers; when a copy is at hand, read it and check rules 15 and 16 and the trials of moves again. Do not cite a paper for more than it was read for.
