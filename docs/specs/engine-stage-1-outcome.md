# ADR 0015 Stage 1 inventory and characterization

Stage 1 starts from `cee783ca10c85d8943d29ea1e7d2c4a5993c35da`, the clean main
revision used for the Stage 0 qualification. This change adds tests and their
fixtures. Both stage exits are required before production restructuring or
module extraction. [ADR 0015](../adr/0015-engine-separation.md) ·
[#792](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/792) ·
[Stage 0 qualification](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/792#issuecomment-7933937936)

## Current dependencies

The existing diagnostic covers 1,657 Java production sources across common and
server. Its import graph has 24 directed cross-area edges and one cycle that
includes all seven areas. Counts are import occurrences. The same scan finds 45
shared files with explicit BB2025 references, seven concrete BB2025 Steps used
by match code, and 12 match files importing the local adapter package.
[Area map and diagnostic](../../tools/diagnostics/engine-review)

| Source area | Import targets and counts |
| --- | --- |
| Match application | Persistence 5, presentation 2, rules 11, shared engine 450, teams 12, transport 7 |
| Persistence | Shared engine 2, teams 6, transport 10 |
| Presentation | Match application 2, rules 8, shared engine 191, teams 1 |
| Rules | Shared engine 7,754, transport 1 |
| Shared engine | Rules 25, transport 4 |
| Teams | Shared engine 9, transport 1 |
| Transport | Match application 40, persistence 15, presentation 4, shared engine 28, teams 13 |

The Maven guard adds a compiler-resolved ledger with 2,357 keys and 2,629
occurrences across 810 files. The keys include resolved dependencies forbidden
by the area matrix, 786 registration declarations, 70 keys for known selector
literals, and three direct enum selections. The compiler resolves use sites
even when an import already exists. The guard records the source path,
enclosing member, operation, target and permitted count. Line numbers appear
in differences for diagnosis. The fixture lists each source path once above
its member rows. Additions and retired exceptions fail
independently. The failure writes the measured inventory in the server build
directory. Review individual changes against ADR 0015 before updating the
fixture. [Named Java inventory](../../ffb-server/src/test/resources/engine-dependency-exceptions.tsv)

The area map identifies only `MatchSplashRules` and `SkillMarkerProjection`
as BB2025 presenters. Their only permitted dependencies on BB2025 rules are
reports under `com.fumbbl.ffb.report.bb2025`. The guard checks the package,
so reviewers still need to verify that report access is read-only.
`MatchSplashRules` already uses the fully qualified BB2025 `KickoffResult`
in `kickoffPresentation`, `isChangingWeather` and `replayCatalogue`. The
ledger records those 11 type, field and method references individually.
`DecisionPeriodEnd` belongs to rules because it advances the step stack.

The existing registration test separately exercises the discovered BB2025
registrations. The browser contract tests pin the edition, catalog, preset
and version at each local and account draft field and preserve the historical
saved-document reader fields. They also run the prepared-match and result
decoder suites. The two saved-team migrations pin `catalog_version` on their
respective tables. Saved-team reads verify that the column, JSON header and
draft agree. The computer policy tests exercise the published kickoff and
resource offers. A compact checkpoint round trip pins the historical
`passState.originalBomber` key. Reading the coach offers, spectator view and
recorded view at the covered pauses also leaves the serialized continuation
intact.
[Selectors and schemas](engine-explicit-ruleset-dependencies.md#browser-schemas-and-other-identifiers) ·
[Implicit ruleset audit](engine-implicit-ruleset-assumptions-outcome.md)

## Behavioral evidence

| Decision | Characterization |
| --- | --- |
| Post-deviation Kick | Both landing squares and the pending skill choice survive restart. The continued decision gives equal coach views, spectator view and ordered outcomes. |
| Quick Snap | The selection can resume from a durable checkpoint. Safe moves stay provisional and can be reapplied after a restart. Early finish, the movement limit and stale revisions remain covered. |
| High Kick and touchback | The receiving offers survive restart. High Kick discards the overlay, then replayed placement draws one successful catch roll on confirmation. Touchback assigns the same player in both continuations. |
| Quick Snap trap door | The native move enters the square and consumes exactly one die for either orientation. V2 excludes the same destination and rejects a stale offer before and after recovery while preserving the checkpoint. |
| Defending interception | The defending team keeps the offer after restart. Selecting the interception and declining it each resume with the expected ball carrier and ordered outcomes. |
| Pass reroll | The pending team reroll survives restart. When the captain does not save the resource, one reroll is spent, the recorded pass roll is 6 and the intended receiver keeps the ball. |
| Referee argument | The coach retains the appeal after a doubles foul. Resuming it with a 6 produces one successful argument report for the fouler. |
| Apothecary | Both the treatment offer and the choice between distinct casualty outcomes resume. One apothecary is spent and the replacement injury applies to the defending player. |

The transcript comparisons omit each execution's capture timestamp and keep
revision, native outcomes, presentation markers and resulting state in the
comparison. [Recovery fixtures](../../ffb-statetest/src/test/java/com/fumbbl/ffb/test/RecoveryScenariosTest.java)

### Concrete Step dependencies and restart coverage

| Match code | BB2025 Step | Evidence |
| --- | --- | --- |
| `CorePromptActions`, `PublicMatchDecision`, `NativeRollPresentation` | `StepBlockRoll` | `RecoveryScenariosTest.blockProCheckAndRerollDieSelectionResumeIndependently` restores V2 before retrying Pro and again before choosing the die. It checks the replacement roll and the reroll spent. `defendingTeamBlockDecisionCheckpointRestoresNativeState` covers the defending chooser. `ManualSkillRerollTest.pendingProTestAndDieChoiceRecoverWithoutRepeatingTheTest` checks native recovery for either coach. |
| `ReactiveDecision`, `ReactiveSkillActions` | `StepPushback` | `ReactiveSkillDecisionTest` covers the atomic Side Step decision for either coach and recovery at expiry with Side Step already committed. |
| `ReactiveSkillActions` | `StepTrickster` | `ReactiveSkillDecisionTest.tricksterAndSafePairOfHandsHaveAtomicTargetsAndCanDeclineBeforeCommitting` covers restored targets and the option to decline. |
| `ReactiveDecision`, `ReactiveSkillActions` | `StepPlaceBall` | The same test covers Safe Pair of Hands. `ownTurnBallPlacementRetainsClockOwnershipAndTeamControlAcrossRecovery` checks control of the ball placement decision. |
| `ReactiveDecision` | `StepMoveDodge` | `CompactMatchSnapshotTest.restoresDodgeRerollBeforeDivingTackleAndKeepsTheOriginalRollOnDecline` restores the reroll offer. Declining hands the opponent the Diving Tackle choice with the original roll of 4. |
| `SetupSession` | `StepEndTurn` | `CompactMatchSnapshotTest.restoresDeferredHalftimeFromCompactSnapshotAndCapturesItOnce` checks the deferred transition. `MatchAnnouncementPresentationTest` restores the send-off chain for both coaches. |
| `MovementChecks` | `StepSteadyFooting` | The dependency reads the minimum roll and creates no pause. `CompactMatchSnapshotTest.steadyFootingRestoresAFailedRushAndADeferredBlockKnockdown` exercises both continuations. |

## Quick Snap trap-door gap

`StepApplyKickoffResult.handleQuickSnap()` handles the native
`ClientCommandSetupPlayer` and enqueues the trap-door and apothecary Steps.
The native fixture takes that path with a 2 and leaves the next queued die
untouched. In V2, `SetupStaging.isStagedRequest()` classifies Quick Snap
`event-*` placements as provisional. `KickoffActions` omits trap-door
destinations when building staged offers. `SetupSession.offeredAction()`
validates against those offers, which rejects a stale action ID before the
native Step can roll. The overlay path cannot substitute for native durable
execution.

**V2 coaches currently cannot choose this legal Quick Snap move.**
The follow-up belongs to [#792](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/792)
under the [Stage 4 exit criteria](game-engine-review-adr.md#implementation-stages).
**Timing remains open for the maintainer to confirm or bring forward.**
Stage 1 preserves both observations. The fix must expose
the legal move as a durable decision and verify a single committed roll,
ordered outcome, receipt and replay after recovery. The existing V2 rejection
fixture can then become the positive durable-path check.

## Verification

- Before review, the focused Maven reactor passed 92 tests on WSL2 with
  Temurin 21.0.11 and Maven 3.9.9. The revised selection adds the presenter
  guard, both Pro pauses and the dodge reroll before Diving Tackle. Run it
  from the repository root.

  ```text
  mvn -B -ntp -pl ffb-statetest -am "-Dtest=EngineDependencyBoundaryTest,RecoveryScenariosTest,RecoverySessionTest,SolidDefenceRedeploymentTest,KickoffSelectionMovementTest,Bb2025RegistrationTest,BallAndFoulActionsTest,Format4ParityTest,BrowserSavedTeamJsonTest,JdbcSavedTeamRepositoryTest,CompactMatchSnapshotTest#restoresDodgeRerollBeforeDivingTackleAndKeepsTheOriginalRollOnDecline" "-Dsurefire.failIfNoSpecifiedTests=false" test
  ```

- On Windows, the revised selection passed all 95 tests with four processors
  available to the JVM. An earlier run hit a class-loading error during
  recovery in a child JVM. That test passed on the base and in the wider
  review run, which passed 228 tests across the server and
  state-test modules. The one opt-in test, Chromium viewer expiry, passed
  separately. **Unmodified Maven verification failed on both the PR and its
  base** when the JDK could not resolve dependency JAR paths. The local
  rerun used a temporary Java agent to normalize readable paths on access
  errors, preloaded Mockito and used a JVM hosts file containing localhost.
  These settings apply only to local validation.
- The focused browser protocol, computer policy and diagnostic checks passed
  40 tests with Node 26.7.0 and again with Node 26.12.1 during review.
  The native shard validator passed its 21 checks.
  The dependency guard is listed in the first native shard.
- The presenter fixture found zero of five forbidden dependencies with the
  original scanner and all five with the revised scanner. The fixture also
  checks that both presenters can read BB2025 reports and that
  `DecisionPeriodEnd` can use a BB2025 Step.
- The guard detected equal-count replacements of a cross-area call, selector
  literal and registration. In a disposable validation checkout, changing
  the High Kick catch report from 6 to 5 failed the expected-roll assertion.

## Exit and review

Review the named exceptions, contract tests and checkpoint results before
landing Stage 1. The observed V2 trap-door restriction is evidence for the
Stage 4 staging split. Immutable interfaces, new game modes and module
extraction remain subject to their own exit checks. Keep #817 tracing
deferred under the Stage 0 trigger recorded in #792.
