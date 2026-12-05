# Bounded replay, results and Game Log

Issue #669 implements ticket 9b using the range reader delivered in #668. [Issue #669](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/669) · [Ticket 9b](match-state-sync-tickets.md#9b-replay-results-and-the-match-log-use-ranges) · [ADR 0014](../adr/0014-match-state-records-and-live-sync.md#match-log-chat-and-replay)

The result loads the final score, display names and at most 36 turn stops without requesting any gameplay records. Each stop is the first recorded play for its half, acting side and turn. The compact store updates the index in the transaction that writes the record and committed boundary. The legacy reader derives the same index from the existing validated artifact.

Format 4 reads start at a keyframe and apply the shared record reducer. A keyframe's own record supplies the dice and log for that revision. A seek keeps up to 15 nearby records for the displayed board and forward steps. Game Log navigation in both replay surfaces can read an independent window of up to eight records, including a page far from revision zero. Seeks present the target as a baseline. A reconnect clears pending pages and requires an authorized result read before further replay.

Formats 2 and 3 use their existing full-board transcript pages. Format 1 retains its single-event reader. When Hosting is newer than the server, formats 2 and 3 retain single-event replay and recover the full turn list from the transcript. Format 4 keeps the native action wording and turnover cause as text fragments and player references. Replay resolves names against the frozen rosters and reads the kickoff and weather catalogue from the same rules definitions as live announcements. Earlier artifacts keep their recorded wording. Ticket 16 owns live log and chat caching. The compact result reader uses a terminal boundary while the production full-time write remains with ticket 10.

## Acceptance evidence

- The hosted browser test opens the same fixture in formats 3 and 4. It checks that loading makes zero record requests and that stepping within the window makes zero additional reads. It compares rendered dice, player position, turn labels, the accepted action description, a failed-dodge turnover and paired kickoff and weather text. It also exercises a seek across a keyframe, earlier and later log pages, the final event, a backward seek and the full turn list on an older server.
- The compact MariaDB regression compares the committed turn index to the recorded BB2025 board facts through cold restores, then reads the result after replacing the private snapshot with invalid bytes. The legacy result test checks the bounded index and the existing result, event, transcript and chat replies across formats 1–3.

## Dispatcher validation

- The Java 21 focused run passed 137 tests, including 33 compact-store tests on MariaDB. The compact workload measured worker p99 of 37.36 ms early and 38.84 ms late. Record range p99 stayed below 9 ms at revisions 0, 8,192 and 16,384 in that run.
- All 616 browser unit tests and 43 hosted browser cases passed. The replay cadence, live transcript catch-up, Game Menu log, native check log, Multiple Block dice and playback-motion suites passed. The mounted replay fixture exercised both legacy and format-4 payloads through the result route.
- Browser and site builds, asset generation checks, BB2025 source audit, 13 site tests, 98 computer-player tests, local review tooling, the standalone game-service build, Firebase DEV and PROD artifact verification, WIF script fixtures and a redacted Gitleaks scan passed. Local workflow lint passed with the existing Node 20 deprecation advisory excluded.
- The pinned Playwright download was unavailable from the worker network. Browser runs used Chromium 152 and 158 from the package registry, with local fonts. PowerShell and Docker checks were unavailable on the worker. Deployed replay, live Firebase and manual Android and Windows checks require the hosted fixture, credentials or the corresponding platform.
- The format-4 parity harness matched the engine at all 3,152 revisions, 8,799 native outcomes and 100 keyframes across three full matches. Worker p99 without database I/O was 52.7, 49.2 and 61.7 ms.
- The full interaction matrix did not pass on this worker. Interaction shard 3 repeatedly stopped at the movement-alignment browser test, which reproduced the same frame-sampling assertion on the supplied base. Interaction shard 2 and the isolated movement-flow retry passed. Other broad interaction attempts ended early on timing failures.
- After the reactor command reached its timeout in `ffb-statetest`, a targeted Maven install completed the remaining state-test classes. The combined Surefire reports passed the native coverage gate with 210 suites, 1,367 passes and 24 allowed opt-in skips. A separate loopback MariaDB retry passed all 11 JDBC bounds and recovery-journal tests, and the current-schema V2 integration passed all three cases.

## Recovery on main

The binary patch from the dispatcher base `e9dbc7481` applied over `57c838cac`. The compact write keeps main's snapshot admission check, row summary and `playable_until` and commits the turn index alongside them. The worker restores the index with the committed row and advances the resident index only after a durable commit. Indexed results read the summary directly. Format 4 remains test-only until the cutover clears existing matches. An unindexed compact summary is treated as corrupt so replay and recovery can stay bounded.

The pinned Playwright Chromium reproduced `Sampled multiple browser frames` at the same provisional-motion assertion on unchanged `57c838cac` and on this branch. [Issue #711](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/711).

## PR 719 review fixes

Action descriptions use the known target when players share a display name. Turnover text with a shared name preserves the display name through a roster reference that makes no claim about which player caused the turnover. Replay also restores the native names of raised players and Riotous Rookies whose IDs were absent from the starting roster.

- All 617 browser unit tests and 44 hosted browser cases passed. The hosted replay fixture exercises exact accepted-action wording, a failed dodge, the shared kickoff and weather catalogue, and the full turn list on an older format-3 server.
- The Java 21 native coverage gate passed all 210 suites with 1,397 tests passing and 21 permitted opt-in skips. All three current-schema V2 integration cases passed against MariaDB across the initial run and retry.
- The three full-match parity runs matched 3,152 revisions, 8,799 native outcomes and 100 keyframes.
- The compact-store suite passed all 38 MariaDB tests. A concurrent run measured worker p99 of 51.91 ms early and 102.93 ms late. The workload retry with two JVM-visible processors measured 40.96 ms early and 51.88 ms late.
- Replay playback, burst playback, motion, cadence, the Game Menu log and live transcript catch-up passed. Chromium 152 reproduced both the movement frame-sampling assertion and the touchdown splash ordering assertion on the fixed checkout and unchanged `57c838cac`. Full browser coverage remains red. [Issue #711](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/711)
