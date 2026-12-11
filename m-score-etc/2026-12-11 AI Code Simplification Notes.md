# Measuring and Reducing Unnecessary Complexity in AI-Generated Code

**Date:** 2026-12-11  
**Focus:** Why AI coding agents produce overly complex/verbose code, how to measure it, and a practical workflow to simplify existing code using frontier models + a problem/test library as the correctness oracle.

## 1. The December 2026 Amazon Paper

**Title:** Don’t Over-Engineer It: AI Coding Agents Write Too Much Code, and a Short Prompt Reduces It  
**Authors:** Jay Desai, Fanyou Wu, Srinivasan H. Sengamedu (Amazon)  
**arXiv:** [2612.04613](https://arxiv.org/abs/2612.04613) (submitted 2 Dec 2026)  
**PDF:** https://arxiv.org/pdf/2612.04613

### Key Contribution: Over-Engineering Score (OES)
OES is a family of metrics that compare an agent’s patch to a human reference solution on size and location:

- **OES_lines**: (agent added + removed lines) / (reference changed lines)
- **OES_scope**: lines changed in files the reference also touches / reference lines
- **OES_creep**: lines changed in files the reference does *not* touch / reference lines
- **OES_focus**: fraction of agent changes that land in reference-touched files
- Variants that exclude tests, comments, blanks, or non-functional lines

### Main Findings
- Over-engineering is pervasive: median OES ranges from ~0.67× to 8.20× the reference size across 14 public agents on SWE-bench Verified (6,790 agent–task pairs).
- A “Goldilocks zone” of 1–1.5× the reference has the highest resolution rate (59.6% vs. 34.8% for patches >10×).
- A short system-prompt constraint (“make the minimal change and do not add tests, documentation, type annotations, error handling or refactoring unless asked”) reduces mean OES by ~40% (median per-model 43%) across 14 models from 7 providers, mostly by stopping edits to files the reference does not touch. Much of the removed volume is unrequested test code.
- Resolution rates stay roughly the same; input tokens often drop.

Related concurrent work on “code slop” (volume + complexity + maintainability debt beyond task requirements):  
[Evaluating Code Slop in Long-Horizon Coding Agents](https://arxiv.org/abs/2612.01914) (1 Dec 2026).

## 2. The aicomplex / Slop Score Metric

**Package:** [aicomplex](https://www.npmjs.com/package/aicomplex)  
**Install / run:** `npx aicomplex scan .`

Measures structural “slop” from the viewpoint of an AI agent trying to navigate and modify the codebase (not authorship detection). Produces a single 0–100 score (higher = worse) plus a letter grade.

### Pillars and Metrics (higher is worse; each normalized 0–100 against documented anchors)
- **Findability**: symbol-collision, orphan-files, barrel-depth
- **Traceability**: import-cycles, cross-file-connectivity
- **Context Cost**: god-files (>400 LOC), function-complexity (branchy or deeply nested)
- **Slop Signals**: duplication (structural AST twins), error-masking, dead-exports
- **Change Risk** (reported, not scored): CRAP score (complexity² × (1−coverage)³ + complexity)

Pillar averages → overall score; size itself adds up to 10 points of burden. Weights scale with codebase size. Supports TypeScript/TSX, JavaScript, Python, Go via tree-sitter. Run `aicomplex --why` for thresholds.

## 3. Algorithms in Lizard, Radon, and Sonar

### Lizard (multi-language CCN)
- **Repo:** https://github.com/terryyin/lizard  
- **Theory notes:** https://github.com/terryyin/lizard/blob/master/theory.rst  
- Computes **Cyclomatic Complexity Number (CCN)** mostly compatible with McCabe (1976): +1 for each decision point (`if`, `for`, `while`, `&&`, `||`, ternary, etc.).  
- Switch/case is counted by number of cases (not a single switch); use `-Emccabe` for strict McCabe.  
- Also reports NLOC, token count, parameter count, nesting depth.  
- Nested functions/closures are handled separately from the outer function’s CFG.  
- Extensions exist for ignoring asserts, etc.

### Radon (Python)
- **Docs:** https://radon.readthedocs.io/en/stable/intro.html  
- **Repo:** https://github.com/rubik/radon  
- **Cyclomatic Complexity**: AST visitor; base 1 + increments for `if`/`elif` (+1), `for`/`while` (+1), `except` (+1), boolean operators (+1), comprehensions (+1), `assert` (+1), `with` (+1), etc. `else` and `finally` add 0.  
- **Halstead metrics**: distinct/total operators & operands → vocabulary, length, volume, difficulty, effort, estimated bugs.  
- **Maintainability Index**:
  \[
  MI = \max\left(0,\ 100 \times \frac{171 - 5.2\ln V - 0.23 G - 16.2\ln L + 50\sin(\sqrt{2.4\,C})}{171}\right)
  \]
  where \(V\) = Halstead volume, \(G\) = total CC, \(L\) = SLOC, \(C\) = comment percentage.

### Sonar Cognitive Complexity
- **Canonical description:** [Cognitive Complexity, Because Testability ≠ Understandability](https://www.sonarsource.com/blog/cognitive-complexity-because-testability-understandability/) (SonarSource, 2016)  
- Three core rules:
  1. Increment for every break in the linear (top-to-bottom, left-to-right) flow (`if`, loop, `catch`, jump, logical sequence change, etc.).
  2. Increment extra when those structures are nested (nesting level adds to the cost).
  3. Ignore readable shorthand structures that condense multiple statements into one.
- Differs from pure McCabe/CCN by weighting nesting and readability rather than raw path count; a flat chain of `if`s costs less than deep nesting. Switch is typically cheaper than an equivalent `if`/`else if` ladder.  
- Used in SonarQube/SonarCloud as a maintainability metric (default warning often around 15).

## 4. Why AI-Generated Code Is Full of Unnecessary Stuff

Typical contributing factors:

1. **Training-data bias** — Models see large amounts of production code that includes defensive checks, logging, comments, type annotations, and “complete” solutions.
2. **Preference optimization (RLHF / similar)** — Rewards for helpfulness, safety, completeness, and “looking professional” dominate over minimality.
3. **Insufficient or noisy context** — Agents invent helpers, abstractions, or duplicate logic when they lack full codebase awareness.
4. **Unsolicited completeness** — Tendency to add tests, documentation, error handling, type annotations, and light refactoring even when not requested.
5. **Agentic accumulation** — Multi-step trajectories and iterative refinement often increase volume and complexity even when functional utility plateaus (see “code slop” results).
6. **Prompt defaults** — Vague or open-ended instructions (“implement X”) favor expansive rather than minimal patches.

Subjectively this appears as high NLOC, elevated CCN/cognitive complexity, duplication, god files, and low focus relative to a minimal correct solution.

## 5. Practical Workflow: Simplify Existing Code with a Frontier Model + Problem Library

**Goal:** Aggressively reduce size and complexity while preserving semantic equivalence (exact behavior on a library of problems/tests). Prefer deletion and inlining over addition.

### Steps

1. **Build / curate the oracle**  
   Assemble a strong, representative library of tests or problem instances (unit, integration, edge cases, property-based if applicable). This is the specification of “correct.”

2. **Measure baseline**  
   Run lizard, radon, Sonar (or equivalent), and/or aicomplex. Record NLOC, average/max CCN, cognitive complexity, Slop Score, duplication, etc.

3. **Minimal-change prompts** (inspired by the Amazon paper)  
 
   First example system or user constraint:  
   > Simplify and reduce the following code as much as possible while still correctly solving every problem in the attached test library. Make only the minimal changes necessary. Prefer deletion, inlining, and removal of dead or redundant code. Do **not** add tests, documentation, type annotations, extra error handling, logging, or refactoring unless required for correctness. Preserve exact observable behavior on the test suite.

   Second example:
   > Rewrite this to the smallest possible correct implementation that still passes every test in the library. Prefer deletion, inlining, and removal of unnecessary abstractions, error handling, comments, type annotations, and defensive code unless a test requires them. Minimize lines of code, cyclomatic complexity, and nesting. Do **not** add features, logging, or future-proofing. Output only the simplified code.

4. **Generate candidate**  
   Supply the current code + the test library (or a summary + ability to run tests). Ask for a rewritten version.

5. **Verify and iterate**  
   - Run the full test suite.  
   - If failures occur, feed the failing cases and error messages back and ask for a correction that still minimizes size.  
   - Optionally measure intermediate complexity metrics and reject candidates that increase them without necessity.

6. **Accept and re-measure**  
   Accept only when all tests pass and complexity metrics are equal or better. Re-run the measurement tools. Repeat the loop for further gains if desired.

7. **Optional enhancements**  
   - Use the Amazon-style short constraint as a standing system prompt.  
   - Periodic or monitor-triggered cleanup passes (as explored in the code-slop paper).  
   - Compare against a known-good minimal reference with OES when one exists.  
   - Gate CI on rising CCN, cognitive complexity, or Slop Score.

### Expected Outcome
With a strong test oracle and an explicit minimality prompt, frontier models can produce substantial reductions in LOC and control-flow complexity while preserving correctness. The Amazon study showed ~40% mean OES reduction with no aggregate resolution drop; similar gains are achievable on existing codebases when the problem library is the ground truth.

---

## Verified Links Summary

| Resource | Link |
|----------|------|
| Amazon OES paper (abs) | https://arxiv.org/abs/2612.04613 |
| Amazon OES paper (PDF) | https://arxiv.org/pdf/2612.04613 |
| Code slop paper | https://arxiv.org/abs/2612.01914 |
| aicomplex (Slop Score) | https://www.npmjs.com/package/aicomplex |
| Lizard repo | https://github.com/terryyin/lizard |
| Lizard theory | https://github.com/terryyin/lizard/blob/master/theory.rst |
| Radon docs | https://radon.readthedocs.io/en/stable/intro.html |
| Radon repo | https://github.com/rubik/radon |
| Sonar Cognitive Complexity | https://www.sonarsource.com/blog/cognitive-complexity-because-testability-understandability/ |

*All links verified as of December 2026.*
