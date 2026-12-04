# Match row summaries and computer probes

The lobby can list legacy and format-4 matches on one page. A parked computer worker can verify that a match is still waiting for the human and return its slot without loading a snapshot. [Issue #665](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/665) · [Ticket 7b](match-state-sync-tickets.md#7b-the-lobby-and-the-computer-coach-work-with-both-storages) · [ADR 0014](../adr/0014-match-state-records-and-live-sync.md#row-summary-lobby-and-computer-coach)

## Persistence and compatibility

A compact commit writes the scoreboard, gameplay revision, decision owners, save state, deadlines and indexed `playable_until` alongside the snapshot. Legacy checkpoint replacement, journal append and administrative concession write a companion row in the same generation-CAS transaction. A legacy read joins on match ID and generation. The snapshot still supplies a full reply whenever the summary cannot certify the answer.

The pre-cutover production path activates legacy matches. Compact activation and mixed-storage rehearsal use the format-4 harness from ticket 7a. The harness applies the marker-12 migration, then adds the indexed `playable_until` column to its dedicated test database. The legacy companion table definition is in `ffb-server/src/test/resources/compact-match/legacy-summary.sql`. Installations without the companion table, and older rows without a current projection, use the legacy reader. Production provisioning and backfill of the companion table are still pending after #713. Changing the 1,024-match limit belongs to ticket 10.

The lobby and the index use the same retention rule. Zero denotes unplayable and the largest signed BIGINT denotes open-ended. A computer proposal or active reaction must precede retention strictly to take priority. A suspended reaction pauses, while a resume proposal can still expire. Both the quiet period before displaying a countdown and the per-account dismissal path retain their existing behavior.

## Dispatcher and admission

The child reports its observed gameplay revision and storage generation when it parks. On a retry the daemon passes both to its next worker. An authorized computer load opts the worker into generation-bearing replies and publications for that match. Its first retry after acting or receiving a publication can use the abbreviated reply. A changed generation, expired clock, pending proposal, suspension, pending reaction, failed or terminal engine, or computer-owned decision takes the ordinary full-reply path. Legacy servers can receive a plain load after declining the optional probe fields.

The inventory reads the stored work deadline for both formats. The existing move, save, suspension and resume notifications still reach the daemon. Compact restoration checks the shared resident slot and byte budgets before decoding the snapshot. Commit admission accounts for the new snapshot size.

## Reproduce the database checks

Use an empty, disposable loopback MariaDB schema named `mutp_compact_match` or `ffb_compact_match_test`, with `max_allowed_packet=128M`. Set `COMPACT_MATCH_TEST_JDBC_URL` to its JDBC URL with an explicit port and `COMPACT_MATCH_TEST_JDBC_PASSWORD` to the test root password. The existing compact suite creates both layouts and removes its tables between cases. CI database provisioning is tracked in [#578](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/578).

```sh
mvn -pl ffb-server -am test -Dtest=CompactMatchStoreTest -Dsurefire.failIfNoSpecifiedTests=false
```

## Evidence from this checkout

On MariaDB 10.11.19, the mixed-page case deliberately replaced both snapshots with unreadable data. The lobby returned both scoreboards and their resume deadlines, and both matching probes returned `UNCHANGED` with zero resident sessions. Stale generations required full recovery in both stores. The due clock also forced compact recovery. Starting from a human-owned decision, the save/resume inventory case checked each newly committed generation at a fixed gameplay revision. The probe returned `UNCHANGED` before saving and after the accepted resume, and returned full replies during both proposals and the suspension. A cold resume at the suspension deadline recorded abandonment and left the indexed value at zero.

The 100-entry legacy lobby test retained its two-connection page budget, including the first read before the repository knows whether the companion table exists. The dispatcher transport test passed a real generation across child processes, received the abbreviated reply and parked again.

The compact workload measured whole-worker p99 of 72.78 ms early and 86.02 ms late. Another run overlapping other builds measured 143.39 ms early and 87.73 ms late. This run did not establish the 100 ms bound under contention.

## Validation before review

- The focused Java run passed 76 tests, including all 29 compact-store cases. Two passing runs measured early/late whole-worker p99 of 55.61/72.99 ms and 105.49/68.30 ms respectively. The fixed-budget JDBC lobby case passed separately on MariaDB. The JDBC pool, bounds, probe, publication, authorization, recovery-budget, healthy-worker and empty-schema bootstrap checks passed. Both V2 runtime integration cases passed, including the unknown terminal commit and exact retry. The full-time smoke test also passed.
- All 99 computer-player tests, 613 browser unit tests and 40 hosted browser tests passed. The lobby read bounds, expiry, preparation lifecycle, computer selection and skill-prompt journeys passed with pinned Chrome for Testing 151.0.7922.34. The preparation and selection reruns served an empty stylesheet for the unreachable Google Fonts import and used local fallback fonts.
- The standalone game-service build, asset and site checks, DEV and PROD Hosting artifact verification, both deployment-identity workflow checks, PowerShell bootstrap and tooling checks passed. The two Node tooling groups passed with the synthetic Git fixture tests isolated from the dispatcher's Git environment.
- The operating-envelope workload stopped before completing its measurements. The archived seed returned `RECOVERY_UNSUPPORTED`. A freshly generated seed failed the workload's regular-turn precondition.
- Docker was unavailable for the pinned workflow lint. A substitute actionlint run flagged deprecated Node 20 actions in unchanged workflows. The Windows Docker Desktop check needs Windows. Live Firebase acceptance, deployment and the GitHub-hosted history scan require external credentials or services unavailable here.
- A local redacted Gitleaks scan of the existing commit history reported 63 findings. That history predates this uncommitted change. The changed-file scan passed.
- All 73 registered browser interaction suites ran. Across retries, 69 passed. Four still failed: `reroll-choices-ui`, `reroll-readiness-ui`, `roundup6-presentation-ui` and `movement-alignment-ui`. The reroll cases timed out or lost their browser target. Movement alignment collected too few animation frames. The Roundup 6 touchdown splash assertion also failed against the unchanged browser source. The browser interaction gate remained red. The isolated retries of reroll accounting and Hail Mary Pass passed.
- All Maven modules packaged with tests skipped. Unsharded `mvn clean install` attempts lost the Surefire process with exit 137 during native tests. All four Java 21 Maven verification shards and the native coverage gate subsequently passed.

## PR review verification

The computer proposed the save at gameplay revision 1 while the human owed the decision. Removing the proposal check made the generation-3 probe incorrectly return `UNCHANGED`. Removing the suspension check separately made a suspended row with a running human clock certify a wait. Both regressions failed their tests in isolated builds. With both checks present, the save/resume sequence, stale legacy recovery, computer action reply and publication checks passed.

Whole-worker p99 on MariaDB 10.11.19 was 36.07 ms early and 45.40 ms late in the focused run. The native shard measured 74.54 ms early and 87.20 ms late.

The 613 browser unit tests and 40 hosted browser cases passed. All 76 interaction suites ran with Chromium 158 from the npm registry because the pinned Chrome 151 download was unavailable. On retry, 74 passed. Reroll choices timed out and Roundup 6 displayed the drive tracker before the touchdown splash. The preparation and computer-selection retries used local fallback fonts. All 99 computer-player tests passed together on rerun.

The operating-envelope workload still stopped before it could measure p99. The archived seed returned `RECOVERY_UNSUPPORTED`. With a generated seed, the first ordinary action succeeded and the following current-match listing returned `PERSISTENCE_FAILED`. The workload creates a marker-9 database. The listing queries the membership dismissal column introduced at marker 11.

An unsharded Java 21 `mvn clean install` passed all modules with a 2,200 MiB Surefire heap. The native coverage gate verified all 210 registered suites from the four Java 21 shards, including 1,390 passing tests and 16 allowed skips. The JDBC healthy-worker and V2 terminal-commit cases passed on sequential retry. All 82 browser-boundary, adapter and publisher tests passed. The standalone game-service build passed all 29 tests. Static assets, site checks, DEV and PROD Hosting artifacts, deployment identity checks, Node tooling and the changed-file secret scan passed.

The substitute workflow linter flagged existing Node 20 actions. The redacted local history scan found 63 findings in existing commits. PowerShell tooling, pinned Docker workflow lint and the Windows Docker Desktop case did not run because the worker lacked the tools or platform. Live Firebase acceptance and deployment and the GitHub-hosted secret scan require external services or credentials.

## Merge verification against `f892fa517`

The compact writer reads the chat watermark on the same connection it uses for the state write. The generation-checked write includes the row summary and indexed cutoff after resident admission. A publication carries the chat watermark forward and sends the storage generation only to a computer connection that requested probes.

A MariaDB regression sent one message to a legacy match and another to a compact match through the same worker. A fresh worker recovered both conversations. Only the compact spectator view carried a chat watermark. All 37 compact-store cases passed, including the save/resume probes, mixed cold lobby, chat repair, and stale-generation tests. The native shard measured whole-worker p99 of 72.44 ms early and 96.36 ms late.

An unsharded Java 21 `mvn clean install` passed all modules in an isolated copy of the merged source. Its compact workload measured whole-worker p99 of 50.11 ms early and 65.77 ms late. All four Maven shards passed. The native coverage gate verified 210 suites, 1,400 passing tests and 15 allowed skips. PowerShell was unavailable, so Maven used the repository's shard manifest directly and the gate consumed reports derived from Surefire XML. The three V2 MariaDB runtime cases passed, including the lost terminal acknowledgement and exact retry.

The 99 computer-player tests, 615 browser unit tests and 40 hosted browser tests passed. Of 76 interaction suites, 74 passed across retries. Roundup 6 exposed the drive tracker during the touchdown splash. Movement alignment collected too few animation frames. Both assertions also failed on the unchanged `f892fa517` browser source. The aggregate browser gate remained red. The worker used Chromium 158 because it could not download pinned Chrome 151. The preparation and computer-selection retries used local fonts.

The standalone game service passed all 29 tests. Browser startup, asset and BB2025 source checks, site tests, DEV and PROD Hosting artifacts, deployment identity fixtures, Node tooling and the changed-file secret scan passed. The operating-envelope harness stopped on both seeds. The archived seed returned `RECOVERY_UNSUPPORTED`, and the generated seed reached a current-match listing that returned `PERSISTENCE_FAILED`. Substitute workflow lint flagged existing Node 20 actions. The local history scan reported 63 existing findings.

The pinned PowerShell tooling and Docker lint require tools absent here. The Docker Desktop check requires Windows. Live Firebase acceptance, deployment and the GitHub-hosted secret scan require external services or credentials.
