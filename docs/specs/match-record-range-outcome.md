# Format-4 match history range reads

[Issue #668](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/668) implements [ticket 9a](match-state-sync-tickets.md#9a-records-and-keyframes-are-read-by-range) of [#651](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/651).

An indexed check of the prepared document version keeps the unpublished activation seed private. A seek reads the committed revision from the compact state row, looks up the expected keyframe by primary key, and reads up to eight following revisions. A continuation reads directly from its cursor. The queries use the composite match and revision index. The byte calculation examines at most eight rows and the driver receives payloads only for records that fit. The reader uses immutable records and the high-water mark captured on open, so a concurrent append becomes visible on the next request. It checks contiguity against that mark, including at the last page. A missing expected row or keyframe fails the read.

The format-4 decoder checks each stored payload and its match and revision before delivery. The public range interface exposes records and recorded keyframes. Result metadata and the participant replay remain behind the participant interface. Every V2 request resolves membership or reauthorizes the registered spectator before opening history. Browser seeks and continuations run the shared record reducer for each revision. The legacy result and transcript protocols continue to use the ticket 4 reader. The compact store retains ticket 7a's test-only activation.

## Acceptance evidence

- A terminal concession fixture exercises the public reader with an unreadable private snapshot. The reader returns the recorded keyframe and final move. Database tests also remove a middle row, the final row and the expected keyframe, and inject a private field into a stored record.
- The socket regression starts with a connected spectator, seals the fixture by ending active visibility, reads its public history, denies result and replay requests, and denies a repeat history request after registration is revoked. Existing tests exercise participant result and legacy replay reads.
- The browser tests reconstruct the baseline and each following recorded view through a correlated request, check the terminal cursor and reject a foreign match, missing revision, result field or offer.

## Reproducing the storage checks

Use the dedicated loopback MariaDB schema and environment variables described in [the compact storage report](compact-match-storage-outcome.md#running-the-database-cases). Until [#578](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/578) provisions database tests in CI, run the suite explicitly.

```sh
mvn -pl ffb-server -am test -Dtest=CompactMatchStoreTest -Dsurefire.failIfNoSpecifiedTests=false
```

The range test inserts 16,393 revisions with fixed-size patches and one keyframe every 32 revisions. It alternates between the first, middle and last full eight-record windows for three warm-ups and 101 timed samples each. The measurement covers checking publication in the prepared-match table, opening history, reading and validating the keyframe and records, and building the response page. The timing excludes membership authorization and socket delivery.

| Starting revision | Median | p99 |
| ---: | ---: | ---: |
| 0 | 4.41 ms | 9.13 ms |
| 8,192 | 4.38 ms | 10.77 ms |
| 16,384 | 4.35 ms | 7.21 ms |

All 25 compact-store tests passed on real MariaDB. The same run measured whole-worker p99 of 33.88 ms early and 43.83 ms late in the existing compact workload. The focused access, delivery, timing, service and storage run passed all 136 cases. The final parity run matched the browser reducer to the engine at all 3,052 revisions in three full matches, including 8,526 native outcomes and 97 keyframes. Worker p99 without database I/O was 39.3, 52.6 and 47.0 ms.

The legacy reroll browser fixture was also sending a live coach's action menu inside its synthetic public transcript. On the unchanged base both away-coach suites disconnected when the client rejected that transcript. The fixture now omits the four coach-only offer fields when constructing recorded snapshots.

## Project validation

- The Java 21 reactor passed `mvn clean install` with 1,338 passes and 28 opt-in skips. The native coverage gate accepted the Surefire reports and skip reasons. All four native Java test shards also passed with the available database fixtures enabled. Additional real MariaDB runs passed for schema verification and preparation. The standalone game-service build passed all 29 tests, and its three deployment scripts passed Bash syntax checks.
- The browser build and 612 unit tests passed. The site passed 13 unit tests and all 40 hosted browser cases. Of 76 interaction suites, 75 passed. The remaining suite reported only the next-drive tracker appearing before the touchdown splash ended. The maintainer waived that assertion on issue #668.
- The interaction runs used Chromium 152 and 158 from the npm registry. The pinned Playwright Chromium 151 run was unavailable because its download host was unreachable. For cases that required web fonts, the browser loaded local copies of the font files.
- The site build, asset checks, BB2025 source check, 98 computer-player tests, local review tooling, Firebase configuration and DEV/PROD Hosting artifact checks passed. Both Firebase trust-migration script tests passed. Gitleaks found no secrets in the changes. Local workflow lint passed with the alternate linter's Node 20 deprecation warning excluded.
- PowerShell launcher, tooling, native-shard wrapper and cloud-wrapper checks were not run because PowerShell was unavailable. The pinned workflow-lint container and Windows Docker Desktop check were not run because Docker and Windows were unavailable. Live Firebase/JDBC checks were not run because DEV credentials were unavailable. The restored-browser check was not run because it needs a deployed recovery fixture.

## PR #710 review fixes

The browser admits one outstanding record read per connection. A record page gets its usual two-second socket write deadline plus transfer time at 256 KiB/s. A delayed-sink regression completes a one-MiB page and verifies the following live message gets the ordinary deadline.

Seek and continuation have separate application methods with documented failure codes. The format-4 contract supplies the keyframe interval to the writer and both readers. The premature public changelog entry was removed.

A seek uses a pooled primary-key lookup for the keyframe. The page reader checks lengths and contiguous revisions over the entire requested window, then fetches the immutable payloads through the last revision that fits. A MariaDB regression samples session handler counters before and after the actual keyframe and page reads at revisions 0, 8,192 and 16,384. Each seek reused one physical connection and stayed within 19 handler reads, allowing one keyframe lookup and two eight-row index ranges with end probes. All 25 compact-store tests passed. On the revised queries, median end-to-end reads at these anchors were 4.31, 4.23 and 4.23 ms. The corresponding p99 values were 6.57, 6.12 and 6.23 ms.

The opt-in legacy V2 integration test now runs against schema marker 11. It injects a lost result-write acknowledgement after the final move is durable, checks immediate full-time publication to the coaches and spectator, then retries the move twice. The checkpoint, result-write count and publication counts stay fixed. The participant can open the legacy result and replay, and the spectator is denied the result. This matches the [deferred completion contract](remove-completion-pending-outcome.md).

The revised browser passed all 612 unit tests and 40 hosted cases. Of 76 interaction suites, 75 passed on Chromium 152 and 158. The sole failing assertion was the touchdown splash waived on #668. The shared reducer matched the native engine at all 3,152 revisions in three full matches. Worker p99 without database I/O was 38.9, 44.3 and 48.4 ms.

The Java 21 reactor passed `mvn clean install`. All four native Maven shards passed, and the coverage gate verified 210 suites with their recorded skip reasons. The standalone game-service build and its 29 tests passed. The site, asset, computer-player, tooling, Firebase configuration, DEV and PROD Hosting artifact, and trust-migration checks passed. Local actionlint passed with its Node 20 deprecation advisory excluded, and Gitleaks found no secrets in the fix.

The worker lacked PowerShell, Windows and Docker for the platform-specific wrappers, Docker Desktop check and pinned lint container. Chromium 151 was unavailable from the permitted package hosts. Live Firebase/JDBC validation requires DEV credentials. The restored-browser check requires a deployed recovery fixture.
