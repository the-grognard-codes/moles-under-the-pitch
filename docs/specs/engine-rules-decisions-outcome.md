# Offers and dispatch through the selected rules session

[Issue #833](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/833) ·
[Map #550](game-engine-review-adr.md) ·
[ADR 0015](../adr/0015-engine-separation.md#ownership-and-allowed-dependencies)

The comparison base is `9eefd834fa97acd015ef345992741d3a5017006a`. The PR
identifies the candidate. BB2025 remains the only production binding.
The native executor, Step stack, worker count, V2 protocol, checkpoint 4
and format-4 records are unchanged.

## Who handles a pause

The [registration inventory](engine-explicit-ruleset-dependencies.md),
[implicit assumptions](engine-implicit-ruleset-assumptions.md) and
[command traces](engine-structure-review.md#representative-decisions)
identify the paths below. On activation and restore, [RulesSession](../../ffb-server/src/main/java/com/fumbbl/ffb/server/engine/RulesSession.java)
supplies a [decision provider](../../ffb-server/src/main/java/com/fumbbl/ffb/server/engine/DecisionRules.java)
for that native board. The application checks access, lifecycle, deadlines,
receipts, revision and actor. It projects the offer for the caller and
records a settled decision once, even when several native commands run.
Phase mapping, presentation and the staged overlay remain in the application.

| Path | BB2025 responsibilities and controls |
| --- | --- |
| Coin, receive, setup and kick-off | [Bb2025Decisions](../../ffb-server/src/main/java/com/fumbbl/ffb/server/engine/bb2025/Bb2025Decisions.java) supplies the prompt, validates the choice and resolves the exact offered ID and ordered selection. [Setup](../../ffb-server/src/main/java/com/fumbbl/ffb/server/engine/bb2025/Bb2025Setup.java) validates placements, swaps, frozen jersey assignments and confirmation. [Placement](../../ffb-server/src/test/java/com/fumbbl/ffb/server/match/SetupSessionPlacementTest.java) and [kick-off](../../ffb-statetest/src/test/java/com/fumbbl/ffb/test/KickoffSelectionMovementTest.java) tests cover both sides. |
| Turns, movement and end of turn | [Movement](../../ffb-server/src/main/java/com/fumbbl/ffb/server/engine/bb2025/Bb2025Movement.java) validates the plan, queues declarations and rechecks the route against fresh choices after interruptions. [Activation recovery](../../ffb-server/src/test/java/com/fumbbl/ffb/server/match/PlayerActivationRecoveryTest.java) and [route tests](../../ffb-server/src/test/java/com/fumbbl/ffb/server/match/RoutePlannerTest.java) cover continuation and rejection. The provider reports pending turn-end facts for the reserve clock and drive counter. |
| Reactions and expiry | [DecisionOwner](../../ffb-server/src/main/java/com/fumbbl/ffb/server/engine/bb2025/DecisionOwner.java) reads the native pause. [ReactiveDecision](../../ffb-server/src/main/java/com/fumbbl/ffb/server/engine/bb2025/ReactiveDecision.java) preserves the interrupted clock, allowance and legal timeout choice. [Reaction tests](../../ffb-server/src/test/java/com/fumbbl/ffb/server/match/ReactiveSkillDecisionTest.java) vary the selected opening offer, reject a second dispatch and change Dodge and Sidestep labels. [Reroll controls](../../ffb-server/src/test/java/com/fumbbl/ffb/server/match/OptionalRerollSkillUseTest.java) cover successful, failed, spent and declined rerolls. Skill types, properties and reroll sources select behavior. Pending choices retain the original native skill key. |
| Ordered targets, throws and interceptions | [Block tests](../../ffb-server/src/test/java/com/fumbbl/ffb/server/match/BlockVisibilityTest.java) check each order, frozen assists, dice and chooser handoff. [Pass recovery](../../ffb-server/src/test/java/com/fumbbl/ffb/server/match/PassPromptRecoveryTest.java) compares coach views, dice and ordered reports after accepting or declining an interception. Wrong actor, stale revision and an absent target leave the dice, revision and pending capture untouched. [Possession tests](../../ffb-statetest/src/test/java/com/fumbbl/ffb/test/BallAndFoulActionsTest.java) distinguish the interceptor from the intended receiver. |

The [boundary inventory](../../ffb-server/src/test/resources/engine-dependency-exceptions.tsv)
fell from 1,880 rows and 2,064 uses to 1,800 rows and 1,963 uses. The
remaining signatures reflect the shared action type and frozen formation
adapter. The decision implementation still needs the server's native
`GameState`, Steps and command executor. A separate Maven module would
require a dependency back to the server.

## Fixed inputs and compatibility

Before moving the handlers, 38 focused tests exercised rerolls, ordered
targets, reactions and passing, including the interception rejection and
recovery control. The [recorded replay](engine-recorded-replay.md#run-from-the-repository-root)
then supplied two base checkpoints. For the second run, use a private copy
of the corpus with only the header's checkpoint changed to event 196,
draw 54, revision 195. Recompute the manifest digest over the input bytes
and uncompressed expected bytes. Keep every request, draw and expectation.

| Base checkpoint loaded by the candidate | Corpus SHA-256 |
| --- | --- |
| Event 466, draw 155, revision 465 | `e925b72230a5d144eda98817eed6c041b4c4a2086e3e96f1f1a1b0a01d5a7453` |
| Away Dodge reroll at event 196, draw 54, revision 195 | `db72f1f926818963d8e857ea94b5246e49f6c8b21e1bb5a4fd84d93a6df8066c` |

Both runs matched uninterrupted play through full time. They checked 932
decisions, 284 draws, 397 faces, four staged picks, one confirmation, eight
reactions, 13 rerolls, 929 records, 2,640 ordered outcomes and 30 keyframes.
The final score was 0–1.

### Check both block orders and a saved timeout

Use the [server test classpath](engine-recorded-replay.md#run-from-the-repository-root)
for each build in a separate JVM. Compile the same
[synthetic probe](../../ffb-server/src/test/java/com/fumbbl/ffb/server/match/DecisionComparison.java)
in both builds, adding only that test source to a base which predates it.
Run the candidate's [comparison driver](../../tools/validation/decision-comparison.mjs)
from each build root with a new output filename. Run the final command
once with both files available.

```sh
node tools/validation/decision-comparison.mjs capture base.json
node tools/validation/decision-comparison.mjs capture candidate.json
node tools/validation/decision-comparison.mjs compare base.json candidate.json
```

The seed 43 probe matched home, away and spectator views before and after
both Multiple Block orders, with seven ordered outcomes per branch. The
away coach's saved Stand Firm choice paused the home clock for a 30-second
allowance. Expiry returned play to home with the same outcomes, next offers
and dice state after restore. The [stage 1 comparator](../../tools/validation/engine-comparison.mjs)
first reported `decision.reaction.actor` when ownership changed from away
to home and `decision.block.choices[0].actionId` when the ordered pairs
were reversed.

## Worker checks

The focused reruns passed 80 server tests and all 21 state tests in
`BallAndFoulActionsTest`. The state fixtures now bind the injected board,
decision provider and staging overlay together. The performance runner
rejected edits to its two pinned fixtures during development. Both are
back to their original bytes. A test-only route adapter keeps the measured
movement-budget call intact.

All five comparator tests and all 20 replay tests passed, including
`FFB_REPLAY_INTEGRATION=1` controls for changed requests, draws, offers,
records and keyframes. The five Chromium viewer expiry scenarios passed
with `MUTP_VIEWER_EXPIRY=1` and `-DforkCount=0`.

All four Java 21 shards passed 1,266 tests in 202 suites. The 13 opt-in
cases ran separately through MariaDB, Chromium and the two diagnostics below.
The startup and local review jobs passed. The architecture classification
test passed inside `mutp-ci local-review-tools`. The direct Node invocation
inherited the dispatcher's read-only Git location on both builds, so its
temporary repository could not initialize. The Windows Docker Desktop mount
test requires Windows and was skipped on Linux.

The MariaDB job passed 88 tests in ten isolated schemas, including V2
recovery and rollback controls. The following candidate samples are in
milliseconds. They mix ordinary and keyframe work and the restore probe
reports p90. They cannot establish the per-half desktop p99 results.

| Sample | Decision write p99 | Restore p90 | Worker p99 | Full-time worker p99 |
| --- | ---: | ---: | ---: | ---: |
| Early | 5.58 | 7.90 | 21.51 | 24.27 |
| Late | 4.40 | 6.97 | 20.19 | 12.53 |

**Two opt-in diagnostics failed identically on the candidate and base.**

- `PREVIEW_COPY_WORKLOAD=true` reached an empty action list at
  `BogrukEngineFixture.recordedDecision` line 165 before any copy timings.
- `R2_RECOVERY_INSPECT` used the synthetic revision 465 checkpoint and its
  preparation. The full native serializer and compact snapshot differed
  at `continuation`, `gameLog` and `ballAndChainRush` in steps 18 and 19.
  The compact replay check above resumed this same checkpoint.

### Route planning after review

Against `09770d824`, renaming the first pickup check in a preview made a
return jump show a second pickup. Jump and approach planning now check
whether an earlier step landed on the loose ball. The
[jump test](../../ffb-server/src/test/java/com/fumbbl/ffb/server/match/JumpPlanningTest.java)
checks that renaming either pickup or scatter leaves the options unchanged
and that a detour still allows first contact. The
[approach test](../../ffb-server/src/test/java/com/fumbbl/ffb/server/match/RoutePlannerTest.java)
pins the Blitz and Foul approach squares before and after contact.

The revised build matched the decision probe from `09770d824`, including
both mutation controls. It also resumed that build's event 466 checkpoint
and matched uninterrupted play through full time on the same corpus.

## Desktop evidence required before merge

The [reference desktop](engine-ubuntu-baseline-outcome.md) is unavailable
to the worker. Run the [short matched comparison](engine-performance-runner-outcome.md#choose-a-comparison)
on the candidate and clean merge base. Include worker decisions and offer
construction, replay and ordered capture, storage, cold restore, team
preparation and training. The pinned replay and training fixtures are unchanged.
Apply the [worker](../adr/0006-single-engine-worker.md) and
[record and live sync](../adr/0014-match-state-records-and-live-sync.md)
absolute budgets independently in each half, separating ordinary and
keyframe work. Repeat breaches with fresh controls. Treat noisy or mismatched
runs as inconclusive. Hold reproducible regressions or cumulative drift in
either build for correction or documented maintainer-approved recalibration.
