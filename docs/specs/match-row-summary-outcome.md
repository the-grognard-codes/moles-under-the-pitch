# Match row summaries and computer probes

The lobby can list legacy and format-4 matches on one page. A parked computer worker can verify that a match is still waiting for the human and return its slot without loading a snapshot. [Issue #665](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/665) · [Ticket 7b](match-state-sync-tickets.md#7b-the-lobby-and-the-computer-coach-work-with-both-storages) · [ADR 0014](../adr/0014-match-state-records-and-live-sync.md#row-summary-lobby-and-computer-coach)

## Persistence and compatibility

A compact commit writes the scoreboard, gameplay revision, decision owners, save state, deadlines and indexed `playable_until` alongside the snapshot. Legacy checkpoint replacement, journal append and administrative concession write a companion row in the same generation-CAS transaction. A legacy read joins on match ID and generation. The snapshot still supplies a full reply whenever the summary cannot certify the answer.

The pre-cutover production path activates legacy matches. Compact activation and mixed-storage rehearsal use the format-4 harness from ticket 7a. The companion table definition is in `ffb-server/src/test/resources/compact-match/legacy-summary.sql`. Marker 11 installations without this table, and older rows without a current projection, use the legacy reader. Production provisioning and backfill belong to ticket 7c. Changing the 1,024-match limit belongs to ticket 10.

The lobby and the index use the same retention rule. Zero denotes unplayable and the largest signed BIGINT denotes open-ended. A computer proposal or active reaction must precede retention strictly to take priority. A suspended reaction pauses, while a resume proposal can still expire. Both the quiet period before displaying a countdown and the per-account dismissal path retain their existing behavior.

## Dispatcher and admission

The child reports its observed gameplay revision and storage generation when it parks. On a retry the daemon passes both to its next worker. Only an authorized computer load can request the abbreviated reply. A changed generation, expired clock, pending proposal, suspension, pending reaction, failed or terminal engine, or computer-owned decision takes the ordinary full-reply path. Legacy servers can receive a plain load after declining the optional probe fields.

The inventory reads the stored work deadline for both formats. The existing move, save, suspension and resume notifications still reach the daemon. Compact restoration checks the shared resident slot and byte budgets before decoding the snapshot. Commit admission accounts for the new snapshot size.

## Reproduce the database checks

Use an empty, disposable loopback MariaDB schema named `mutp_compact_match` or `ffb_compact_match_test`, with `max_allowed_packet=128M`. Set `COMPACT_MATCH_TEST_JDBC_URL` to its JDBC URL with an explicit port and `COMPACT_MATCH_TEST_JDBC_PASSWORD` to the test root password. The existing compact suite creates both layouts and removes its tables between cases. CI database provisioning is tracked in [#578](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/578).

```sh
mvn -pl ffb-server -am test -Dtest=CompactMatchStoreTest -Dsurefire.failIfNoSpecifiedTests=false
```

## Evidence from this checkout

On MariaDB 10.11.19, the mixed-page case deliberately replaced both snapshots with unreadable data. The lobby returned both scoreboards and their resume deadlines, and both matching probes returned `UNCHANGED` with zero resident sessions. A stale generation and a due clock required full recovery and detected the damaged compact snapshot. The save/resume inventory case covered four generation changes at revision zero. A cold resume at the suspension deadline recorded abandonment and left the indexed value at zero.

The 100-entry legacy lobby test retained its two-connection page budget, including the first read before the repository knows whether the companion table exists. The dispatcher transport test passed a real generation across child processes, received the abbreviated reply and parked again.

The compact workload measured whole-worker p99 of 72.78 ms early and 86.02 ms late. Another run overlapping other builds measured 143.39 ms early and 87.73 ms late. This run did not establish the 100 ms bound under contention.

## Validation

- The focused Java run passed 76 tests, including all 29 compact-store cases. Two passing runs measured early/late whole-worker p99 of 55.61/72.99 ms and 105.49/68.30 ms respectively. The fixed-budget JDBC lobby case passed separately on MariaDB. The JDBC pool, bounds, probe, publication, authorization, recovery-budget, healthy-worker and empty-schema bootstrap checks passed. Both V2 runtime integration cases passed, including the unknown terminal commit and exact retry. The full-time smoke test also passed.
- All 99 computer-player tests, 613 browser unit tests and 40 hosted browser tests passed. The lobby read bounds, expiry, preparation lifecycle, computer selection and skill-prompt journeys passed with pinned Chrome for Testing 151.0.7922.34. The preparation and selection reruns served an empty stylesheet for the unreachable Google Fonts import and used local fallback fonts.
- The standalone game-service build, asset and site checks, DEV and PROD Hosting artifact verification, both deployment-identity workflow checks, PowerShell bootstrap and tooling checks passed. The two Node tooling groups passed with the synthetic Git fixture tests isolated from the dispatcher's Git environment.
- The operating-envelope workload stopped before completing its measurements. The archived seed returned `RECOVERY_UNSUPPORTED`. A freshly generated seed failed the workload's regular-turn precondition.
- Docker was unavailable for the pinned workflow lint. A substitute actionlint run flagged deprecated Node 20 actions in unchanged workflows. The Windows Docker Desktop check needs Windows. Live Firebase acceptance, deployment and the GitHub-hosted history scan require external credentials or services unavailable here.
- A local redacted Gitleaks scan of the existing commit history reported 63 findings. That history predates this uncommitted change. The changed-file scan passed.
- All 73 registered browser interaction suites ran. Across retries, 69 passed. Four still failed: `reroll-choices-ui`, `reroll-readiness-ui`, `roundup6-presentation-ui` and `movement-alignment-ui`. The reroll cases timed out or lost their browser target. Movement alignment collected too few animation frames. The Roundup 6 touchdown splash assertion also failed against the unchanged browser source. The browser interaction gate remained red. The isolated retries of reroll accounting and Hail Mary Pass passed.
- All Maven modules packaged with tests skipped. Unsharded `mvn clean install` attempts lost the Surefire process with exit 137 during native tests. All four Java 21 Maven verification shards and the native coverage gate subsequently passed.
