# BB2025 injury report order — outcome

[Issue #803](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/803)
· [Ordering contract](injury-report-order.md)

## Report and display

`ReportModifierOrderTest` checks all three exact arrays and transformed
copies for empty, single and paired modifiers in 100 fresh contexts. It
also decodes both observed injury orders through the BB2025 factories and
checks byte-for-byte reserialization and transformation. The browser
match-log test checks both orders with armour 5 + 5 = 10 and injury 1 + 6 = 7.
No wire fields, rules, comparator or UI code changed.

After integrating #801, native shard 1 runs the regression tests by default.
The original opt-in measurement is now `ReportModifierOrderMeasurementTest`.
It observed one order in 100 samples for each group, with Armour A before
Armour B, Mighty Blow before Thick Skull and Casualty A before Casualty B.

## Seed 43

The checkout at `120fe64ee` predates the comparison harness. For this check,
the [PR #801 driver](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/661c4404e2d1479d6dbf1480a889a8e46b0e14f7/tools/validation/engine-comparison.mjs)
and parity game helper ran locally with its three Java test overlays compiled
against the modified checkout's Surefire classpath. The Windows path helper
from the linked procedure was active. JVM identity hashing used the default.
All five driver controls passed, including the reversed injury array.

At request 568, revision 548, both injury reports in command 1511 contained
`["Mighty Blow","Thick Skull"]` in the native output and format-4 record.
The fresh capture, autonomous comparison and request replay ran in separate
Temurin 21.0.11 JVMs. No difference appeared through full time (1–1).
All three produced 1,165 requests, 1,120 records, 3,103 native outcomes,
35 keyframes and 353 rolls, with the same row SHA-256
`afbbc8682b69edb90cbdd60e492c05d21c818c3dc297213f1ca4d35ad2841e23`.

After integrating `68a9255c3`, the checkout's own comparison driver and
compiled tests reproduced that digest in all three modes with default JVM
hashing. The historical fixtures below reproduced both history boundaries.

## Historical compatibility

Two synthetic histories used the captured records, one with the order above
and one with both injury arrays in command 1511 reversed. The latter failed
strict comparison at `injuryModifiers[0]` as expected. The browser parity
verifier reduced each through all 1,120 records and 35 keyframes to full time.

For each fixture, the first 549 records supplied a SHA-256 history chain in
place of the parity harness's zero digest. The boundaries began with
`1e1d636d96d1` (Mighty Blow first) and `570f6d320290` (Thick Skull first).
`Format4Json.readRecord` preserved each record. `SetupSession.restoreCompactSnapshot`
restored revision 548 with no pending capture and reproduced the checkpoint
byte for byte. The source records remained unchanged. This exercises the
checkpoint and record readers with synthetic data, without a database migration.

## Worker validation

- The focused Java order tests and the compact snapshot suite passed. Initial
  Firebase and JDBC timing failures under concurrent load cleared on rerun,
  including the clean server build. The clean install completed in two stages,
  resuming at ffb-statetest with eight Surefire forks. Across common, server
  and state tests, 1,202 passed and 13 skipped by default. The three opt-in
  cases were run separately. Chromium viewer expiry passed and the two
  diagnostic results are below.
- All 673 browser unit tests, 13 hosted suites, 76 interaction suites and
  13 site unit tests passed. The hosted workbench suite was restarted after
  it stalled. The final interaction suites used a checkout-local evidence path.
- Static checks passed for 594 assets, BB2025 source, the site, environment
  configuration and both dev and prod Hosting artifacts. Windows denied hard
  links and ancestor metadata queries on base and branch. Local test helpers
  copied files for the asset fixture and site assembly. No helper ships.
- Ten MariaDB integration cases require isolated schemas. None were configured
  and the worker could not access the Docker engine.

Two additional opt-in diagnostics failed identically on base and branch.
`PreviewCopyWorkloadTest` indexed an empty array at
`BogrukEngineFixture.recordedDecision` line 152. Running
`RecoveryArtifactInspectionTest` on each synthetic checkpoint reported
`native/continuation`, `native/gameLog` and `native/stepStack/steps/17/moveStart`
differences. That check compares raw GameState serialization before the
compact restore. The production checkpoint check above uses SetupSession,
which explicitly restores the continuation and excludes gameLog.
