# Step logging and match turn tests

[Issue #579](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/579)
covers [findings 4 and 5](test-suite-value-review.md#4-gamestateexecutesteptest-pins-logging-call-counts-judgement-call).

The step executor writes local diagnostics. No consumer was found that depends
on the number of writes. Removing the five count checks also removes their
temporary log and tracking subclass. The remaining tests use the debug log
already provided by `TestServer`.

The checkout contained 33 tests in `SetupSessionMovementTest`, up from the
28 recorded in the review. All 33 remain on native shard 3.

| Server suite | Tests |
| --- | ---: |
| `ActionDeclarationTest` | 6 |
| `BlitzActionTest` | 5 |
| `BlockPreviewTest` | 2 |
| `ModifierRecoveryTest` | 1 |
| `MovementRangeTest` | 4 |
| `ThreatGuidanceTest` | 2 |
| `TransferPlanningTest` | 13 |

The suites and existing fixture users now share `MatchTurnFixture`. Reflection
into `SetupSession` remains in scope for [#544](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/544).
Coordinate the merge with that change because both touch the fixture.

## Verification

Focused Maven Surefire runs passed before and after the split with no skips.
The server count stayed at 33 and `GameStateExecuteStepTest` went from 34 to
29, a total of 67 before and 62 after. Comparing source methods after
normalizing the fixture name confirmed all 33 server test bodies and all 29
remaining step test bodies were unchanged.

All four `mutp-ci target-shards` jobs passed. Their reports cover 200 suites
and 1,241 tests with 13 allowed skips and no failures or errors. The separate
`mutp-ci persistence-contracts` job passed 75 tests across 10 suites with no
skips, including `JdbcLobbyReadMariaDbTest`. The other native skips cover
opt-in Chromium viewer expiry, preview copy measurement and inspection of
a retained recovery artifact.
