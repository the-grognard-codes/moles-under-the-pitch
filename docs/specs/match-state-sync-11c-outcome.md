# Ticket 11c outcome

[#681] removes the legacy recovery writer and reader after the format-4 cutover.
This report records the follow-up to [Claude's review] of [PR #762].

| Review findings | Resolution |
| --- | --- |
| S1, T3 | Java fixtures use the format-4 checkpoint, records and receipts. Session fixtures wrap the native session. Retired journal, size-limit and deferred-result tests were removed after checking current coverage for retries, restart, corruption, authorization, retained concessions and terminal commit outcomes. |
| S2, S3, T1 | The server and browser share the same diagnostic phase list. The format-4 storage path times database reads, writes, commits and rollbacks. The analysis tool names the write and commit metrics by their contents. |
| S4 | The isolated browser restart fixture compares the committed format-4 snapshot, records and receipts. It checks both a committed retry and a terminal write interrupted before the result seal commits. |
| S5 | Marker 14 drops the two retired recovery tables after checking both for rows. The migration preserves format-4 data and can finish an interrupted upgrade from marker 13. |
| S6, T2 | The current protocol and operations guides describe format-4 storage. The glossary records that a checkpoint excludes staged placements. |
| S7 | The cache budget accounts for the engine, catch-up tail and one shared snapshot workspace. One 64 MiB snapshot fits the standard 768 MiB heap with the reserved headroom. The factors are admission estimates. |
| T4, T5 | The inventory and result handlers use current request shapes. Terminal metadata is typed, and transcript reads and preparation loads reuse the existing services. The result envelope retains its reserved null field for client compatibility. |

The fixture migration also verified that detached movement previews leave
live model changes untouched and that timed reactions read the current
skill-use preferences before resuming the engine.

## Validation

- The original PR head failed Java test compilation against deleted recovery APIs.
  The follow-up compiled the server and state-test fixtures. The focused JDK 21
  run passed 124 tests, including 55 format-4 tests against MariaDB with process
  death before and after commit. A committed decision reported positive write
  and commit times. The three V2 native integration cases passed on an isolated
  marker-14 database with zero skips, including terminal rollback and lost
  commit acknowledgement.
- The 643 browser unit tests, 96 computer-player tests, 29 game-session tests,
  and static DEV and PROD Hosting artifact checks passed locally.
- The migrated lobby, bounded-provider and socket-envelope workloads passed
  against disposable MariaDB. The Windows Docker test run measured ordinary
  write p99 above the ADR's 60 ms target. Performance acceptance still depends
  on the designated workload and environment.
- All browser interaction cases passed across the shard runs and focused reruns.
  Hosted replay passed at 1440px and 390px, and the focused hosted results, lobby
  and spectator run passed eight tests. A separate chat restore assertion fails at
  390px on both the original PR head and this revision. The three Windows cloud
  cleanup tests also fail on both revisions because the test PowerShell could
  not resolve `Get-FileHash`. The changed diagnostics and schema tool tests passed.
- The isolated native browser process-kill mode and the two-build Linux cutover
  rehearsal remain unrun. Existing local services occupy the standard browser
  acceptance ports. The marker-14 guard and interrupted migration were exercised
  on disposable MariaDB.

## Rollout

Follow the [marker-14 runbook]. Stop writers before applying the migration to
a backed-up marker-13 database. A populated legacy table prevents either drop.
The rollout to hosted DEV and PROD remains a deployment operation.

[#681]: https://github.com/the-grognard-codes/moles-under-the-pitch/issues/681
[PR #762]: https://github.com/the-grognard-codes/moles-under-the-pitch/pull/762
[Claude's review]: https://github.com/the-grognard-codes/moles-under-the-pitch/pull/762#pullrequestreview-6300231004
[marker-14 runbook]: ../operations/recovery-journal-schema.md#marker-14-and-legacy-recovery-retirement
