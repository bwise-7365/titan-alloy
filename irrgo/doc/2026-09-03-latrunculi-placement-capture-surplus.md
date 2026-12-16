<!-- Copyright Ben Paul Wise. All Rights Reserved. -->

# Latrunculi — why placement produces a movement phase that opens with captures

Written 2026-09-03. Analysis and a measurement plan; nothing here is implemented
yet. Companion to `doc/2026-08-24-latrunculi-placement-heuristics.md`, which
derived the placement terms, and to `doc/2026-08-24-latrunculi-placement-
heuristics-plan.md`, which staged their implementation.

## 1. The observation and the question

Negamax-versus-negamax games under the placement heuristics arrive at the end of
the placement phase with a large number of custodial captures available to both
sides. The first ten or so movement plies consist of nothing but captures. One
of the heuristics, `oneMoveCapturable` (penalty A1), exists specifically to
prevent this. The question is whether the negamax lookahead is at fault.

The short answer is that the alpha-beta code is correct and the defect is in the
evaluation. Four evaluation mechanisms contribute (sections 3 through 6), two
limitations of the search explain why lookahead cannot correct them (sections 7
and 8), and one experimental confound inflates the observed figure (section 8).
The search problems account for the absence of a correction, not for the quality
of the positions.

The remainder of this document establishes each mechanism from the code, checks
it against the existing sweep record, and proposes measurements that separate
the mechanisms before any further weight tuning.

## 2. What the search actually does during placement

`AbsGame::Searcher::negaMax` (`absgame/negamax.cpp`) is a fail-soft alpha-beta
negamax with iterative deepening. Three properties were checked and are correct:

- The window negation `-negaMax(*child, d - 1, -beta, -alpha, ...)` is standard
  and the sign handling is consistent.
- An iteration cut off by the deadline is discarded whole (`negamax.cpp`, the
  `if (aborted) { break; }` before `best = iterationBest`), so the returned move
  is always the answer of the deepest iteration that completed. `SearchStats::
  completedDepth` reports that depth and not the depth attempted.
- `Game::placementMove(int square)` is the identity (`Game.h:232`), so the
  `b[mv] = freeCell(me)` in the placement branch of `Game::moveOrderScore`
  (`Game.cpp:923`) writes to the square the move names. There is no index
  confusion between the two encodings.

`Game::staticEval` (`Game.cpp:812`) is antisymmetric: every term is a
me-minus-opponent difference, so `staticEval` from one side is the negation of
`staticEval` from the other. During placement the score is

    material + positional + placement

where `material` is a constant across all leaves of a fixed-depth iteration
(each placement ply adds exactly one disc, so every leaf at depth d has the same
disc counts), `positional` applies the movement-phase terms — including `threat`
at weight 0.25 — in both phases, and `placement` applies the terms of
`PlacementEval.h`.

The placement phase is 2 × perSide plies. At perSide = 20 that is 40 plies. A
search line crosses into the movement phase only when the placements remaining
are fewer than the search depth.

## 3. Finding 1 — symmetric exposure is scored zero

Because `staticEval` is a pure difference, a position in which each side has k
discs capturable in one move scores exactly the same as a position in which
neither side has any: both are zero. The `oneMoveCapturable` contributions
cancel term for term.

Two engines running the same evaluation converge on symmetric positions. The
evaluation therefore has no way to express the proposition that k-against-k
mutual exposure is worse for both sides than zero-against-zero, and no weight
assigned to `oneMoveCapturable` changes that, because the weight multiplies both
sides of the subtraction.

This is the primary mechanism. It is a property of the antisymmetric form, not
of the weights, and it is why the round-2 sweep of `oneMoveCapturable` could not
move the result (section 9).

The consequence is indifference rather than a positive preference for contact.
Consider a position in which the opponent has just built a spearhead against one
of my discs. By the default weights (`EvalWeights.h:26, 46-52`) that placement
gave the opponent `spearheadPairs` 0.15, `threat` 0.25 and `pair` 0.02, a total
of 0.42, and gave me `oneMoveCapturable` × `seamRamp(progress)`. My two
replies are close in value:

- Block the completing square. This removes the opponent's `threat` and
  `spearheadPairs` (both require the square beyond the target to be empty) and
  removes my own exposure: 0.40 + 0.9 · ramp.
- Build the mirror spearhead against one of the opponent's discs: 0.42 +
  0.9 · ramp for the opponent's new exposure.

The evaluation is close to indifferent between defending and counter-attacking,
and after either reply the score returns to approximately zero. Nothing in the
evaluation prefers the quiet board, so the choice falls to the small terms and
to move ordering, and the position accumulates mutual threats until placement
ends.

## 4. Finding 2 — the first movement ply is worth more than the evaluation can express

Section 3 would be tolerable if k-against-k exposure were in fact equal. Under
the Latrunculi rules it is not, for a reason that is specific to this game.

`Game::pinnedOn` (`Game.cpp:289-312`) tests `freeAt` on the flanking squares: an
already-Bound disc does not pin. A custodial capture binds the enemy disc rather
than removing it (`Game::moveAndCapture`, `Game.cpp:322-329`). Therefore the
first capture in an exchange can destroy the opponent's counter-threat, because
the bound disc stops functioning as a flanker and stops functioning as a mover.

Player 0 always moves first in the movement phase: `Game::applyMove` flips the
phase when both counts reach perSide and then advances `current_`
(`Game.cpp:706-718`), and player 0 places first, so player 1 places last. The
side to move first at the phase boundary converts its threats first, and each
conversion may remove one of the opponent's. A boundary position with k threats
each way is favourable to the first mover by an amount that grows with k. The
evaluation scores it zero.

The remedy is a term that is not a pure difference — see section 11.3.

## 5. Finding 3 — the progress ramp is inverted with respect to actionability

`seamRamp(p) = kSeamRampFloor + (1 - kSeamRampFloor) · p³` with
`kSeamRampFloor = 0.25` (`PlacementEval.cpp:15, 105`). The `oneMoveCapturable`
weight is multiplied by this ramp (`PlacementEval.cpp:263`).

Solve for the progress at which the penalty for accepting a fresh exposure
exceeds the 0.42 an aggressive placement collects:

    0.9 · (0.25 + 0.75 p³) > 0.42
    p³ > 0.2889
    p > 0.661

At perSide = 20 that is the fourteenth placement. For the first thirteen of
twenty placements, the evaluation's own arithmetic says that stepping into
contact is worth more than the exposure it costs.

The ramp reaches full strength only when the decision it governs is no longer
available. Twenty-six of the forty discs are already committed at p = 0.66, and
a placement cannot be withdrawn. The only lever remaining at p = 0.9 is where
the last two discs of each side go.

The rationale given for the ramp (`PlacementEval.h`, fact F10: early in
placement an exposed disc is not yet a liability because the enemy must still
spend placements to exploit it) rests on a premise that does not hold. The enemy
spends nothing. Once the half-pin exists and a Free disc can reach the
completing square, the threat is fixed, and the defender has no move with which
to answer it, because there is no movement during placement. The only defences
are a placement that occupies the completing square or a placement that breaks
`canOccupy`'s ray, and each costs a placement that could have been spent
elsewhere. A disc that is one move from capture during placement is worth close
to a full disc at any progress, not one quarter of one at the start.

## 6. Finding 4 — offensive terms are unbounded, defensive terms are capped or small

Of the placement weights, only `oneMoveCapturable` (−0.9) has a magnitude
comparable to material, and section 5 shows it discounted by up to a factor of
four. The remaining defensive terms are `vulnerableAxes` (−0.03),
`notchExposure` (−0.12), `deniedSquares` (+0.04) and `diagonalSupport` (+0.06).
`strikers` (+0.05) saturates at `max(3, perSide / 5)` = 4 discs
(`PlacementEval.cpp:260`), so from the fifth placement onward it contributes
nothing to the choice between siblings.

Against that, `spearheadPairs` (+0.15) and `threat` (+0.25) are unbounded: every
new contact relation pays in full. As the board fills, the marginal placement is
therefore scored almost entirely by the offensive terms, because the defensive
terms are either saturated or an order of magnitude smaller.

`threat` deserves separate attention. It is a movement-phase weight, calibrated
in the 2026-07-22 campaign against a movement game in which a threatened disc can
run away. `Game::staticEval` applies it in both phases (`Game.cpp:842`). A threat
constructed during placement cannot be answered by moving the target. Pricing it
at the movement rate understates it for the aggressor and, in combination with
section 5, understates it far more for the defender.

## 7. Finding 5 — the search cannot correct any of this

For approximately ninety per cent of the placement phase, every leaf of the
search is itself a placement position. No capture appears anywhere in the tree.
Placement play is therefore determined entirely by the static evaluation, and
sections 3 through 6 are not subject to search correction.

This is by design. The purpose of the 2026-08-24 heuristics work was to obtain
placement play from static terms precisely because deep search is infeasible at
a branching factor near 60 over 40 plies. The finding is not that the search
should be deeper; it is that a defect in terms which the search cannot correct
must be corrected in the terms.

Two secondary points follow from the shallow depth.

First, the depth actually reached in placement is unknown. `bench.cpp` reports
one pooled figure — "mean depth 3.60 over 678 searched opening plies" in
`doc/bench/2026-08-24-bench-placement-after-10g-1000ms.txt` — over a window that
is the placement phase plus an equal number of movement plies
(`bench.cpp:365-383`). At 8×10 with perSide 20 that window is 80 plies per game,
of which 40 are placements and 27.8 on average were searched (see section 8),
so the identity is

    40 · D_movement + 27.8 · D_placement = 244

for the observed mean. D_placement = 2 implies D_movement = 4.7; D_placement = 4
implies D_movement = 3.3. Which of those holds cannot be determined from the
pooled figure, and the two are not obviously ordered: placement branching falls
from about 78 to about 40 as the board fills, while early movement branching
under Slide is at least as large. Separating the two counters is the first
measurement (section 10.1).

Second, at depth two or three the odd-even parity effect is severe. A single
contact relation is worth roughly 0.65 in the difference, which is larger than
every other placement term combined, so whether the last ply of the search is
mine or the opponent's changes the chosen move. Iterative deepening normally
damps this by averaging across successive depths; there is not enough depth here
for that to happen.

## 8. Finding 6 — per-node search cost, and Finding 7 — unsearched placements

Three costs limit the placement depth, none of them intrinsic to the problem:

1. `auto child = game.clone()` at every node (`negamax.cpp:61` and `:109`) copies
   the whole `Game`, which includes `moveHistory_` — a `std::vector<Move>` whose
   elements each own a heap-allocated `std::vector<int> path` — and
   `seenPositions_`, a node-based `std::unordered_set` (`Game.h:254-258`). At ply
   30 that is on the order of sixty heap allocations per node. `moveHistory_` is
   never read by the search; only the GUI, the move log and `GameXml` read it.
2. `orderedMoves` (`negamax.cpp:19-40`) calls `moveOrderScore` on every legal
   move at every node, and the placement branch runs two full `placementTerms`
   sweeps of the board per candidate. The ordering cost per node is therefore
   O(b · rows · columns) before a single child is evaluated. Adding one disc
   perturbs the terms only within a 5×5 neighbourhood of the placed square, so
   the sweep is replaceable by an incremental update.
3. There is no transposition table, although `Game` already maintains a correct
   incremental Zobrist hash (`Game.h:262`). Placement is the most
   transposition-dense part of the game: placing X then Y reaches the same
   position as placing Y then X, so a depth-d placement subtree contains d!
   paths to each node. A transposition table is worth more in this phase than
   anywhere else in the engine.

Separately, a substantial fraction of the placements in the games observed were
never searched at all. Both drivers use `PlacementPolicy`: each side's first
placement is random, then a run of two or three searched placements, then random
again (`PlacementPolicy.cpp:17-28`). This applies to the self-play driver
(`selfplay.cpp:185-192`) and to the graphical interface's automatic play
(`MainWindow.cpp:527-546`), so a negamax-versus-negamax game observed in either
one is not a pure negamax placement.

The bench figure quantifies it: the window is 80 plies per game and all 40
movement plies are searched, so 678 searched plies over 10 games gives 27.8
searched placements per game out of 40. **30.5 per cent of placements were
random.**

`PlacementPolicy::pickRandomPlacement` (`PlacementPolicy.cpp:57-85`) takes its
first tier to be squares that are off the border and orthogonally clear of every
piece already on the board. Those are the most exposed squares available: two
open flanking axes, no friendly blocker, no support. Roughly six discs per side
are therefore placed on the squares the heuristics were written to avoid, and no
search reconsiders them.

## 9. Consistency with the sweep record

The 2026-08-26 round-2 confirmation runs (`doc/bench/sweeps/2026-08-26-round2/
confirm.csv`) each played 310 pairs, i.e. 620 games, at 500 ms per searched ply.
Wins for the candidate side were 310, 313, 329, 310 and 312 out of 620. The
standard deviation of a fair binomial at n = 620 is 12.4 wins, so the largest
deviation (`spearheadPairs` × 1.4, +19) is about 1.5σ and none of the five is
significant at the 95 per cent level. The round-2 candidates were
`vulnerableAxes`, `oneMoveCapturable`, `spearheadPairs`, `diagonalSupport` and
`strikers` — that is, the placement-specific terms.

Round 1 (`doc/bench/sweeps/2026-08-24/confirm.csv`) did produce measurable
effects. The largest was `mobility` 0.02 → 0.005 at 385-235, 62.1 per cent, a
shared movement-phase term. The composed candidate `centre` 0.2 with
`spearheadPairs` 0.6 gave 384-236 and 389-231; `spearheadPairs` 0.6 alone gave
332-288, 53.5 per cent, one win over the promotion threshold.

Two observations follow, and they point in different directions.

First, the placement-specific defensive terms produced nothing measurable in
either round. That is what section 3 predicts: changing such a weight moves both
engines identically and the difference form cancels the change, so the match
returns 50 per cent. The terms that did move the result were either shared with
the movement phase (`mobility`, `centre`), where the positions genuinely
diverge, or the one placement term that is offensive rather than defensive
(`spearheadPairs`).

Second, and more important for the present question, every candidate that bought
win rate in this campaign did so while raising the quiet-game share:
`mobility` 0.005 reached 62.1 per cent at a quiet share of 81.45 against a
guardrail of 75.5, and the composed candidate reached 62.3 per cent pooled at a
quiet share of 77.50. The guardrail rejected all of them. The campaign's
objective — win rate against a mirror engine, bounded by a quiet-share
guardrail — therefore measures the opposite end of the game from the boundary
capture surplus. A weight change that reduced the surplus would show up in the
campaign only through whatever effect it had on the eventual result, and the
campaign closed on 2026-08-27 with no weight changes shipped (`centre` 0.2 was
rejected on the pooled 6×6 replication under the pre-committed rule; the shipped
defaults in `EvalWeights.h` stand, now validated). The surplus was never a
measured quantity in it. That is the case for the boundary term report of
section 10.2 as a first-class metric rather than an inference from win rate.

Two specific data points bear directly on the proposals below.

- `threat` was swept in round 1 and peaked sharply at its current 0.25: ×0.25
  gave 18.8 per cent, ×0.5 gave 48.8 per cent, ×2 gave 21 per cent, ×4 gave 1.3
  per cent. Lowering it is catastrophic. That result was obtained with `threat`
  applied in **both** phases, so it says that the movement game needs `threat` at
  0.25 and says nothing about the placement phase. Section 11.1 is what makes
  the placement half separately testable.
- `oneMoveCapturable` was swept in round 2. At 40 pairs, −0.63 gave 44-36 (55.0
  per cent) and −1.26 gave 34-46 (42.5 per cent), which reads as a preference
  for a softer penalty and therefore against section 5. Both figures are within
  noise: σ at n = 80 is 4.5 wins, so the deviations are +0.9σ and −1.3σ, and the
  620-game confirmation of −0.63 returned 313-307. More to the point, that sweep
  scaled the weight, which multiplies the penalty uniformly at every progress.
  Section 5 proposes changing `kSeamRampFloor`, which multiplies the early
  penalty by up to four and leaves the late penalty untouched. The two
  interventions are not the same and the second has never been tested.

## 10. Measurement plan

The measurements come before any further tuning, because sections 3 and 8 both
predict a null sweep result and the two require different remedies.

### 10.1 Split the depth statistic by phase

`WindowStats` (`bench.cpp:381`) holds one `searched` counter and one `depthSum`.
Split each into a placement pair and a movement pair, and print two columns.
This resolves the identity in section 7 and tells us whether placement is being
searched at depth 2 or depth 4. Every later decision depends on the answer.

### 10.2 Report the terms at the phase boundary

At the ply on which `phase_` flips to `Movement`, print for each side:
`oneMoveCapturable`, `threats` (from `PositionalTerms`), `notchExposure`,
`vulnerableAxes`, and the count of Free discs. Aggregate over the run.

The prediction of section 3 is specific: both sides arrive with approximately
equal counts of `oneMoveCapturable`, in the range of five to fifteen at perSide
20, and the difference between the two sides is near zero. If that is what the
report shows, the evaluation is the whole story and the search work in section
11.5 can be deferred.

### 10.3 Time ladder to a consistently completed depth 4

Run the bench at 1, 2, 4, 8, 16 and 32 seconds per searched ply and record the
distribution of `completedDepth` over placement plies at each budget, using the
counters from 10.1. Report the fraction of placement plies at each completed
depth, not only the mean.

The target is the smallest budget at which at least 90 per cent of placement
plies complete depth 4. Because an incomplete iteration is discarded whole,
"completed depth 4" means the engine searched depth 4 in full and abandoned a
partial depth 5, which is the condition asked for. Ten games per rung is enough
to locate the budget; the diagnostic run at the chosen budget should be larger.

The budget required can be estimated from data already collected. The pooled
window depth is 2.71 at 200 ms, 3.20 at 500 ms and 3.60 at 1000 ms
(`doc/2026-07-22-latrunculi-further-improvements.md`, section 3.4), giving an
effective branching factor of 6 to 9, i.e. roughly a sevenfold budget increase
per additional ply. Extrapolating, a pooled mean of 4 falls near 4 to 8 seconds
and a pooled mean of 5 near 40 to 60 seconds, which is why the ladder stops at
32 seconds. Requiring 90 per cent of *placement* plies at completed depth 4 is a
stricter condition than a pooled mean of 4, so the answer is likely in the 8 to
16 second rung. At 16 seconds a 40-ply placement phase costs about 11 minutes
per game, which is affordable for a ten-game diagnostic and not for a sweep. The
ladder is a measuring instrument. It is not a proposal for how the engine should
be configured.

The purpose of the ladder is diagnostic separation. If placement positions at a
consistently completed depth 4 still arrive at the boundary with ten mutual
threats, the evaluation is confirmed as the cause and no amount of search will
help. If the boundary positions improve markedly at depth 4, then part of the
problem is that the terms are correct but the search is too shallow to apply
them, and the search costs in section 11.5 become the priority.

### 10.4 Control run with the placement policy disabled

Repeat 10.2 with `PlacementPolicy` forced to search every placement, and compare
the boundary report against the default. This isolates the contribution of the
30.5 per cent random placements identified in section 8. Run it at the standard
budget and again at the 10.3 budget.

The policy exists to give openings variety and should not be removed from the
product on the strength of this. The control run only establishes how much of
the observed capture surplus it accounts for.

## 11. Remedies

Ordered by expected effect, with the evaluation changes first because sections 3
through 7 place the defect there.

### 11.1 Phase-dependent weight sets

`EvalWeights` is currently one struct applied in both phases. `threat`, `pair`,
`mobility` and `centre` are movement-phase weights calibrated against a movement
game, and `Game::staticEval` applies them unchanged during placement. The sweep
campaign could therefore not lower `threat` for placement without also lowering
it for movement, where the 2026-07-22 campaign had already established it as the
largest positional weight. The most likely offender in the placement phase was
in practice frozen.

Proposal: `Game` holds two `EvalWeights`, selected by `phase_`.

- `Game::setEvalWeights(Phase, const EvalWeights&)`, with the existing
  single-argument setter retained as "set both" so no caller breaks.
- `Game::staticEval` and the placement branch of `Game::moveOrderScore` select
  by `phase_`.
- Both sets default to the current defaults, so the engine's behaviour is
  unchanged until a sweep moves one of them.
- The bench's `wA.` and `wB.` key parser gains a phase segment, e.g.
  `wA.placement.threat=0.10`, with the unqualified form continuing to set both.

The gain is not only additional freedom. It decouples the two sweeps: the
movement weights are already tuned and can be frozen, and the placement sweep
then varies a set that affects nothing else. This also removes the confound in
which a placement candidate wins or loses because of its effect on the movement
game.

The cost is that the sweep dimension doubles. Since only the placement half needs
sweeping, and the movement half is held at the 2026-07-22 values, the practical
dimension is unchanged.

### 11.2 Flatten or remove the progress ramp

Raise `kSeamRampFloor` toward 1.0, or drop the ramp and let the weight stand
alone. Section 5 gives the argument: during placement a threatened disc cannot
run away, so the discount has no basis, and the ramp reaches full strength only
after the placements that could have prevented the exposure are spent.

This is a one-constant change and should be the first candidate in the next
sweep, tested at several floor values rather than as a single alternative.

### 11.3 A tempo term at the phase boundary

Sections 3 and 4 together call for a term that is not a pure difference. The
proposal is to score mutual exposure as a wash and the excess as value, plus a
term for the side that moves first:

    exposureValue = w_excess · (theirCapturable - myCapturable)
                  + w_tempo · min(theirCapturable, myCapturable) · firstMoverSign

where `firstMoverSign` is +1 for the side that will move first in the movement
phase and −1 for the other, and is nonzero only when the remaining placements
are few enough that the boundary is imminent. Section 4 establishes that the
`min` term is genuinely valuable rather than a tuning artifact: a capture binds
the enemy disc, a bound disc does not pin (`Game.cpp:289-312`), so converting
first removes the opponent's counter-threats.

This is the only proposal here that changes the shape of the evaluation rather
than a weight, and it is the only one that can express "k against k is bad for
both of us". It should be implemented behind a weight that defaults to zero, so
that the sweep decides whether it earns its place.

### 11.4 Price a placement-phase threat separately from a movement-phase threat

Follows from 11.1 once the phase split exists. Two directions worth sweeping,
which are not mutually exclusive:

- Lower `placement.threat` below the movement value, on the grounds that a threat
  built early cannot be executed for another thirty plies and the opponent has
  thirty placements with which to answer it; or
- gate `placement.threat` on progress so that it rises as the boundary
  approaches, which is the mirror image of what `seamRamp` currently does to the
  defensive term.

The second is more likely to be correct, because it makes contact worth building
when it can be converted and worth nothing when it cannot. Note that this and
11.2 together invert the current progress profile of the evaluation: exposure
charged at full rate throughout, contact paid for only near the boundary.

### 11.5 Reduce the per-node cost, and add a transposition table

Secondary, and explicitly not the primary objective — the design intent stated
in section 7 is that placement play should come from the terms, not from depth.
These are worth doing because they make the 10.3 diagnostic affordable and
because they cost nothing at the terms level.

In order of expected return:

1. A search-mode clone that omits `moveHistory_`. The search never reads it.
   `seenPositions_` is read, by the super-ko test, and needs either sharing with
   an undo record or a make/unmake path rather than a copy.
2. A transposition table on the existing Zobrist hash, keyed by hash, side to
   move and depth. This is already specified as a pending task in
   `doc/2026-07-22-latrunculi-further-improvements.md` section 3.4, with the
   side-to-move key, the `abs_game` shared-library implications and the
   replacement policy worked out. Nothing here changes that specification; the
   measurement in section 10.3 raises its priority, because a transposition
   table attacks the branching factor structurally and is the only item on this
   list that could make a consistently completed depth 4 affordable at a normal
   budget.
3. Incremental placement-term scoring in `moveOrderScore`, exploiting the fact
   that one placement perturbs the terms only within a 5×5 neighbourhood.

### 11.6 Quiescence extension

`negaMax` returns `negamaxEval()` at depth zero unconditionally, so a leaf may
fall in the middle of a capture exchange and the first capture of a chain is
systematically overvalued. Extending the search on capturing and removing moves
would correct that. This affects the movement phase primarily and is listed here
for completeness; it does not bear on the placement question.

## 12. What this analysis does not change

The premise of the 2026-08-24 work stands. Placement play must come from static
terms, because the branching factor and the phase length put deep search out of
reach, and nothing found here suggests otherwise. The terms identified in that
document — the derivation of what is and is not capturable from the flanking
rules, the striker floor, the corner cases — are not in question. What is in
question is the arithmetic that combines them: the difference form of section 3,
the ramp of section 5, and the relative magnitudes of section 6.

The time ladder of section 10.3 is a measuring instrument for separating an
evaluation defect from a search defect. It is not a proposal to configure the
engine for deep placement search.

## 13. Open questions

1. What is the placement-only completed depth at the current 1000 ms budget?
   Section 7 gives an identity with two plausible solutions and no way to choose
   between them from the pooled figure.
2. Do both sides in fact arrive at the phase boundary with approximately equal
   `oneMoveCapturable` counts? Section 3 predicts they do. If the counts are
   markedly unequal, the difference form is not the primary mechanism and the
   analysis needs revisiting.
3. How much of the observed capture surplus is attributable to the 30.5 per cent
   random placements? Section 10.4 measures it.
4. Is the correct treatment of contact during placement to suppress it early and
   pay for it near the boundary (section 11.4), or to suppress it throughout? The
   first assumes that a threat built in the last few placements is executable and
   valuable; the second assumes that any contact built during placement is
   answered symmetrically and therefore worthless. The boundary report of
   section 10.2 does not distinguish these; a separate measurement of how many
   boundary threats actually convert in the first ten movement plies would.
5. Is the boundary capture surplus a strength problem at all? The 2026-08-25/27
   campaign found that every candidate which improved win rate did so by making
   games quieter, and the quiet-share guardrail rejected each one. It is
   possible that the capture surplus is a playability defect — the opening ten
   plies of the movement phase are uninteresting to watch — without being a
   strength defect, in which case the remedies of section 11 should be judged
   against the boundary report of section 10.2 and the observed liveliness of
   the resulting games, not against win rate. The distinction determines what
   the acceptance criterion for section 11 should be, and it should be settled
   before the criterion is written.

<!-- Copyright Ben Paul Wise. All Rights Reserved. -->
