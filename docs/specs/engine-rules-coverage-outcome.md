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
- [Expected outcomes](engine-rules-coverage.md#which-outcomes-would-fail-a-test)
  account for assertions across suites and their committed fixtures. These
  pin the failed pickup target, Both Down postures and pass ranges. The jump
  report, per-player block count and interception report have gaps even
  when the corresponding action succeeds.
- The [new capture](engine-rules-coverage.md#what-the-three-matches-actually-did)
  had no pass rolls in 3,152 revisions. Seed 44 played out differently on
  unchanged game sources. [#787](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/787)
  needs to establish repeatability before comparing builds.
  The [seed evidence and limits](engine-rules-coverage.md#how-far-the-seeds-can-protect-a-change)
  identify additional observations, missed code and unmeasured questions in
  every area.
- [Commands and selectors](engine-rules-coverage.md#reproduce-the-measurement)
  describe how to reconcile the [inventory](engine-rules-coverage.md#inventory-reconciliation)
  and count probes. Only the report, its index and a local counting diagnostic
  with fixture tests changed. Gameplay, CI and the parity driver are unchanged.

## Local verification

Both the instrumented install and the separate Maven test run passed with
the documented Windows workarounds. The default inventory had 1,199 passes
and 13 allowed skips. All 188 native suites matched the four manifest lists.
The three seeded matches passed format-4 parity. All five diagnostic tests
passed, including the [registry and area checks](../../tools/diagnostics/engine-review/test_rules_coverage.py).
The per-line counts and recorded events reproduced the report tables.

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
restrictions. No isolated MariaDB target or retained private checkpoint was
available. The assessment gives no credit for those contracts.
