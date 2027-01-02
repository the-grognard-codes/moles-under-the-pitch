# Staged placements and durable Quick Snap entries

[Issue #835](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/835) ·
[Map #550](game-engine-review-adr.md) · [Decision provider #833](engine-rules-decisions-outcome.md) ·
[ADR 0015](../adr/0015-engine-separation.md#staged-placements-and-revoked-access)

The comparison base is `d13128dd57e3110ccbf93718af11c8f2022d4738`. The PR
identifies the candidate. The [Stage 1 observation](engine-stage-1-outcome.md#quick-snap-trap-door-gap)
and [maintainer decision](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/792#issuecomment-7939958824)
explain the change to the V2 offer.

## Ownership and limits

The selected decision provider supplies [StagingRules](../../ffb-server/src/main/java/com/fumbbl/ffb/server/engine/StagingRules.java)
for the current pause. [BB2025](../../ffb-server/src/main/java/com/fumbbl/ffb/server/engine/bb2025/Bb2025Staging.java)
declares eligible players and their original squares, adjustments, endings
and legality. A staged edit must identify its confirmation and change only
positions or selections. A test provider declares a roll, disclosure,
opponent decision or reaction alongside a move. Each declaration fails
before calling the placement code or changing the overlay.

[SetupSession](../../ffb-server/src/main/java/com/fumbbl/ffb/server/match/SetupSession.java)
checks revision, actor and the visible offer. The same classification controls
storage admission and dispatch. [SetupStaging](../../ffb-server/src/main/java/com/fumbbl/ffb/server/match/SetupStaging.java)
owns the overlay, request identities, limits and [fallback](../adr/0008-staged-placements.md#disconnect-and-clock-expiry).
Human and computer coaches get 100 adjustments per setup and 50 per
kick-off stage, including adjustments already committed in that stage.
Exhaustion removes adjustments and rejects an excess request with
`INVALID_OPTION`. It leaves the ending available. A retry of an accepted
edit consumes no allowance. A High Kick test provider starts at 49 and
keeps offering its original destinations. The application still permits
only End after the 50th adjustment.

The worker checks legality at the cap and again on forced confirmation.
A resident reconnect sees the provisional board. A cold restart loses the
unconfirmed edits and their request IDs. Concession discards them. The
controlled confirmation entry has no timer or disconnect trigger.
Standalone frame authorization remains as specified in ADR 0015.

| Procedure | Result and repeatable controls |
| --- | --- |
| Setup | [Placement tests](../../ffb-server/src/test/java/com/fumbbl/ffb/server/match/SetupSessionPlacementTest.java) cover swaps, reserves, saved formations, manual setup, 99–101, duplicate IDs and one durable confirmation. An illegal layout at the limit reverts to a legal base if possible. When deployment is needed, try the first saved formation, the built-in template and then the line of scrimmage. Expiry also covers one through ten available players. |
| Solid Defence, Quick Snap and Charge selection | The same tests cover toggles through 49–51, reconnect, decline and forced confirmation. Confirm passes the group in native offer order. An explicit ordered group replaces the toggles after validation. [Computer coach controls](../../ffb-server/src/test/java/com/fumbbl/ffb/server/match/ComputerCoachNativeDecisionTest.java) check limits and durable Charge play. |
| Solid Defence movement | Only selected players redeploy. Confirm checks the whole setup. An illegal 50th adjustment restores the base and leaves confirmation open. Forced confirmation of an illegal layout restores the base and ends the event. |
| Safe Quick Snap and High Kick | End commits legal moves. The placement tests invalidate a destination before End, check rejection and force a revert. [Native movement tests](../../ffb-statetest/src/test/java/com/fumbbl/ffb/test/KickoffSelectionMovementTest.java) check restored counters, both orientations, the landing square and exhausted offers. Kicking and touchback stay durable. |
| Quick Snap trap door | [Recovery scenarios](../../ffb-statetest/src/test/java/com/fumbbl/ffb/test/RecoveryScenariosTest.java) check the visible board, the next queued die, ordered records, a pending apothecary choice, retries and stale input. [Authenticated V2 requests](../../ffb-server/src/test/java/com/fumbbl/ffb/server/match/MatchRequestFlowTest.java) check an uncertain write, spectator publication after commit and both private receipts after restart. |

An entry commits the preceding safe moves, including a move that vacated
the door. Their counters advance without replaying their commands. The
[native continuation](../../ffb-server/src/main/java/com/fumbbl/ffb/server/step/bb2025/kickoff/StepApplyKickoffResult.java)
resolves one D6 for that entry and finishes any resulting decisions before
the next move. A 1 followed by injury dice 2, 2 leaves the player off the
pitch and the door open. The second player enters on a fresh 5. A first
roll of 2 leaves the square occupied and the rejected second entry consumes
no die. End remains explicit after the last entry.

## Compatibility and evidence

Before the move, 22 placement and native movement tests passed on the
base. The new V2 test first reproduced the missing destination. The
[recorded replay](engine-recorded-replay.md#run-from-the-repository-root)
uses corpus SHA-256 `e925b72230a5d144eda98817eed6c041b4c4a2086e3e96f1f1a1b0a01d5a7453`.
Write the base checkpoint with `FFB_REPLAY_WRITE_CHECKPOINT` and read it on
the candidate with `FFB_REPLAY_READ_CHECKPOINT`. Event 466, draw 155,
revision 465 resumed to the same offers, draws and ordered records as
uninterrupted play. The comparison caught a Charge ordering difference
at revision 664. Preserving the native group order restored parity.

The final replay matched 932 decisions, 284 draws, 397 faces, four staged
picks, one confirmation, eight reactions, 13 rerolls, 929 records, 2,640
ordered outcomes and 30 keyframes through the 0–1 result. The separate
trap-door cases above supply the new expected behavior.

Checkpoint 4, format 4, the V2 wire format and the single worker remain
unchanged. The [dependency inventory](../../ffb-server/src/test/resources/engine-dependency-exceptions.tsv)
retires one formation use and carries forward the same presentation uses
under the updated dispatch signature, leaving 1,800 rows and 1,962 uses.
The native board, actions and Steps still live in the server. Extracting
the provider now would require a dependency back to the server.

## Worker checks

All four Java 21 shards passed across 202 suites. The final focused
rerun passed 106 tests with zero skips, including the new mode override,
setup, concession, computer coach, request, admission, logging, dependency,
movement and recovery checks.

The 131 browser unit checks in `kickoff-choice`, `setup-protocol`,
`setup-recovery`, `setup-drag` and `v2-client` passed. The local review
and computer player job passed with its Windows-only Docker Desktop
mount test skipped on Linux.

The MariaDB contracts passed 88 tests in ten isolated schemas, including
V2 runtime recovery and rollback. These samples in milliseconds combine
ordinary and keyframe work. Restore reports p90. They cannot establish
the desktop budgets.

| Sample | Write p99 | Restore p90 | Worker p99 | Full-time worker p99 |
| --- | ---: | ---: | ---: | ---: |
| Early | 6.63 | 8.19 | 24.85 | 23.86 |
| Late | 4.47 | 7.30 | 19.43 | 14.82 |

## Before merge

**Reference desktop measurements are outstanding.** Run the
[short matched comparison](engine-performance-runner-outcome.md#choose-a-comparison)
against the clean merge base and [host baseline](engine-ubuntu-baseline-outcome.md).
Include worker offers and decisions, replay and ordered capture, storage,
cold restore, teams and training. Check the [worker](../adr/0006-single-engine-worker.md)
and [record and sync](../adr/0014-match-state-records-and-live-sync.md)
absolute budgets independently in each half, separating ordinary and
keyframe work. Repeat breaches with fresh controls. Noisy or mismatched
results are inconclusive. Hold reproducible regressions or cumulative
drift in either build for correction or evidence-backed maintainer
recalibration under the [comparison rule](game-engine-review-adr.md#checks-for-each-production-slice).
