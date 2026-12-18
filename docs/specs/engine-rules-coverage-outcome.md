# BB2025 coverage assessment outcome

[Issue #786](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/786) · [Parent #550](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/550) · [Review map](game-engine-review-adr.md#scope-and-deliverables) · [Reviewed revision](https://github.com/the-grognard-codes/moles-under-the-pitch/tree/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9)

**Use the existing tests to support narrow moves where a fixture already
checks the affected outcome.** Add a focused continuation test before splitting
an unprotected Step. Require durable retry, rollback and cold recovery evidence
before moving a commit or publication boundary. The [minimum evidence for each
change](engine-rules-coverage.md#minimum-protection-before-each-change) and
[ranked gaps](engine-rules-coverage.md#priorities-for-the-strategy-review)
inform the pending strategy decision.

## Evidence for resolution

- [Execution by area](engine-rules-coverage.md#execution-by-area) separates
  Server, State, the JUnit union and three engine JVMs across twelve areas.
  The revised selectors cover all 183 registered Steps and seven skill
  implementations. They exclude two overridden common Steps and assign
  routine participation and prayer expiry to Turn. JUnit reached 57.7% of
  selected lines and 43.3% of branches. State added 1,132 lines and 659
  branches to Server. The seeds added 39 lines and 43 branches to JUnit.
- The [scope limits](engine-rules-coverage.md#scope-limits) distinguish
  the two measured stalling Steps from the unmeasured eligibility check,
  roll and rock resolution in `StallingExtension`. Turn and Drive also
  exclude the touchdown and half-end checks. The diagnostic now lists
  all 388 excluded server files, including deferred commands, dice
  interpretation and block helpers. Both the listing and the coverage
  counts omit all 12 shared BB2025 mechanics in `ffb-common`, including
  the agility and pass targets and the armour break check. The coverage
  table retains the 335-file sample and the same three matches.
- [Expected outcomes](engine-rules-coverage.md#which-outcomes-would-fail-a-test)
  account for assertions across suites and their committed fixtures. These
  pin the failed pickup target, Both Down postures and pass ranges. The jump
  report, per-player block count and interception report have gaps even
  when the corresponding action succeeds.
- The [reported capture](engine-rules-coverage.md#what-the-three-matches-actually-did)
  had no pass rolls in 3,152 revisions. Seed 44 played out differently on
  unchanged game sources. [#787](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/787)
  needs to establish repeatability before comparing builds.
  The [seed evidence and limits](engine-rules-coverage.md#how-far-the-seeds-can-protect-a-change)
  identify additional observations, missed code and unmeasured questions in
  every area.
- [Commands and selectors](engine-rules-coverage.md#reproduce-the-measurement)
  describe how to reconcile the [inventory](engine-rules-coverage.md#inventory-reconciliation)
  and count probes. The [browser verification follow-up](#browser-verification-follow-up)
  changes one test's timing. Gameplay, CI and the parity driver are unchanged.

## Local verification

Both the instrumented install and the separate Maven test run passed with
the documented Windows workarounds. The default inventory had 1,199 passes
and 13 allowed skips. All 188 native suites matched the four manifest lists.
The three seeded matches passed format-4 parity. All eight diagnostic tests
passed, including the [registry, area and exclusion checks](../../tools/diagnostics/engine-review/test_rules_coverage.py).
The exclusion check accounts for every file under `step/`, including helpers
that have no Step registration. The shared mechanics check adds an executed
armour comparison to a server XML fixture and verifies that the counted
lines and branches stay the same. The tables use the per-line counts and
events from the reported capture.

The [Java 21 verification job](https://github.com/the-grognard-codes/moles-under-the-pitch/actions/runs/50190001687/job/154787325745)
at `bd823679b` followed a failure in the [shard 3 Maven step](https://github.com/the-grognard-codes/moles-under-the-pitch/actions/runs/50190001687/job/154784752626).
The public annotation gives exit code 1 without identifying a failed test.
I ran [shard 3 in isolation](engine-rules-coverage.md#inventory-reconciliation)
on `bd823679b` and the measured base `8edb18cf5` with the Windows workarounds.
Both reports listed the same 49 suites, 331 passes and two allowed database
skips. The local runs did not reproduce the CI failure. All four isolated
shards passed locally. The native coverage gate accepted their reports
with the [MariaDB job result](https://github.com/the-grognard-codes/moles-under-the-pitch/actions/runs/50190001687/job/154784752527)
from the same GitHub run.

To verify the module boundary, I repeated the three matches and checked
`seeds.xml` against the diagnostic. JaCoCo recorded a hit on the armour
comparison in [`StatsMechanic.armourIsBroken`](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-common/src/main/java/com/fumbbl/ffb/mechanics/bb2025/StatsMechanic.java#L23-L25).
The diagnostic omitted that file from both the Injury counts and
`--unmeasured` because it belongs to `ffb-common`. This rerun matched
the seed counts and extra reach in all twelve areas. The JUnit union
reached two additional lines and two additional branches in Kick-off.

During the shard 3 investigation, another ten-session run reproduced the
3,152 revisions, zero pass rolls and all twelve rows of seed counts. JUnit
reached 12,206 lines and 5,273 branches. Compared with the published table,
it reached four more lines and three more branches in Kick-off, one fewer
line and two fewer branches in Blocks, and one fewer line and branch in
Match. The seeds added 41 lines and 44 branches against this JUnit run.
The diagnostic at `bd823679b` and the updated script printed identical
tables from those XML files. **Extra reach depends on both sets of runs.**
Compare the Tests and Seeds columns separately before interpreting a
change in Seeds only.

In a separate [parity rerun](engine-rules-coverage.md#seed-selection-and-capture)
during the scope audit, all three matches passed with 1,120, 929 and 1,031
revisions and zero pass rolls. Seed 45 differed from the reported 1,103
revisions. It produced Quick Snap at revision 535 and a `handOver` report
at 738. The repeat JUnit run reached 12,208 lines and 5,273 branches.
The three matches added 23 lines and 37 branches in that run. The diagnostic
at `02d004488` and the revised version gave identical tables on the same
ten new JaCoCo sessions. The extra reach varies between captures.

The 672 browser unit tests, 13 site tests and all 89 headless suites passed.
Asset checks, the BB2025 source audit and the site check passed. Both dev and
prod Hosting artifacts built and verified. Local file copies handled Windows restrictions
on hard links and directory metadata. The fourth interaction shard passed
with `CADENCE_EVIDENCE` pointing inside the checkout.

The opt-in Chromium viewer expiry test passed separately. The optional
[preview workload](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-server/src/test/java/com/fumbbl/ffb/server/match/PreviewCopyWorkloadTest.java#L26-L43)
also failed on the clean base when the
[fixture](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-server/src/test/java/com/fumbbl/ffb/server/match/BogrukEngineFixture.java#L142-L155)
read the first element of an empty actions array. The computer-player suite
had the same 16 failures on the base under Windows filesystem and process
restrictions. Seven Node tooling tests also failed on both revisions where
Windows denied Bash startup or file links. No isolated MariaDB target or
retained private checkpoint was available. The assessment gives no credit
for those contracts.

## Browser verification follow-up

At `8e4da7453`, [interaction shard 1](https://github.com/the-grognard-codes/moles-under-the-pitch/actions/runs/50196918642/job/154808669465)
exited with code 1. The public annotation did not identify a suite. Locally,
the same shard failed at the [Sidestep clearance check](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/browser-client/test/skill-prompts-ui.mjs#L205-L225)
on both that head and `8edb18cf5`. At 390 × 844, the old prompt still fit
inside the viewport while the camera changed. Its pointer was about eight
pixels above the player's new center. The overlap cleared when placement
updated.

The [test](../../browser-client/test/skill-prompts-ui.mjs) now waits for the
pointer to reach the center of the combined marker and sprite bounds before
checking clearance. Five consecutive runs passed. Forcing the prompt over
the player after placement still failed the overlap assertion. All 24 suites
in shard 1 passed. The browser gate accepted all 89 suites after rerunning
shard 4 for a Hail Mary replay timeout.
