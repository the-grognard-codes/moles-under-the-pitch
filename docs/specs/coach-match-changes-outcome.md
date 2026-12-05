# Coach changes and snapshot repair

Coach changes are implemented for legacy-storage matches with a format-2 paged transcript. Issue #709 tracks format-4 live delivery. The recovered implementation was rebased onto `main` at `3bc095a18`, preserving the compact replay range reader, schema-12 fixtures and touchdown presentation changes. [Issue #672](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/672) · [Issue #709](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/709) · [Parent specification and dependencies](match-state-sync-tickets.md) · [Delivery decisions](../adr/0014-match-state-records-and-live-sync.md#live-delivery-gaps-and-repair)

## Delivery and recovery

- A coach opts in during authentication. An authorized match load confirms the capability for a session with a legacy paged transcript. Each participating socket receives a shared public record followed by its own role's envelope. Only the initiating socket gets the request ID. When a second device authenticates for play on the same account, it replaces the first play socket and can load the match again. The account’s preparation socket remains independent. Compact matches, older sessions without a paged transcript, computer players and spectators continue with full states.
- The server creates the record from adjacent committed transcript entries. It reads the role view from the resident session and checks a local authorization grant at send time. A revoked actor can still receive the receipt for a move that already committed. A discarded deferred publication schedules an authorized snapshot notification, even for the last move of a match. A failed authorization read retains the coach in the bounded repair queue until a fresh grant permits delivery or denies access.
- The client checks the match and base revision. It settles its pending intent independently of the optional record. A missing base, oversized record or repair notification triggers a single authorized load. Transient failures and snapshots behind a known missing revision retry with capped backoff. The snapshot carries the chat watermark, and the latest page establishes the next record's public base.
- Forward playback advances its own completed revision. A state repair can advance the live board while playback waits for intervening transcript pages. Reconnect and hidden-tab recovery establish a new presentation baseline. Staged placements retain their sequence within the committed revision.

## Bytes per move

The recovered November 30 run used seed 43 from #650's Human–Orc capture workload. The table counts application JSON bytes before WebSocket framing for one accepted move to two coaches, including the acting coach's request ID. The published #650 values count full role views. The same-run legacy column also includes both live transcript frames. [Baseline measurements](match-state-sync-measurement-outcome.md)

| Revision | #650 role views, combined | Same-run legacy delivery | Shared record, per socket | Home record + offer | Away record + offer | Combined saving against legacy delivery |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| 50 | 62,769 | 74,469 | 1,427 | 19,613 | 1,703 | 71.4% |
| 928 | 51,765 | 69,972 | 1,210 | 1,469 | 14,135 | 77.7% |
| 929, full time | 27,556 | 76,917 | 21,332 | 21,591 | 21,623 | 43.8% |

The terminal record includes the last native outcomes. The new pair of terminal deliveries totals 43,214 bytes, which exceeds #650's two role views alone. These three observations do not estimate a match-wide mean.

## Validation

Two browser clients applied Java-encoded changes across all 929 committed moves of seed 43. Each reconstructed public state matched the independently exported transcript. At the three sampled checkpoints the full reconstructed home and away views also matched the saved role views. A Java-to-TypeScript regression test covers both sides of real skill-reroll fixtures. The soak compares the browser's applied public state with an independent, authorized read of the same revision and checks the terminal revision before recording a completed match. A standalone observer check accepted a matching revision, ignored an interleaved diagnostic frame and flagged deliberate drift.

Format-4 parity independently matched all 3,152 revisions across seeds 43, 44 and 45, including 8,799 native outcomes and 100 keyframes. This exercises the schema and shared patch logic. Production delivery and range repair for compact storage remain unverified.

### Worker timing from the recovered run

The two-coach probe used the healthy JDBC workload, one warm-up match, 20 measured repetitions, 200 accepted end-turn actions and 800 loads. The action timer included role authorization, native execution, checkpoint persistence, the actor grant and reply, and peer authorization and serialization. Both recipients required a real encoded record and offer. The probe used MariaDB on loopback, a bounded provider double and in-memory socket admission.

| Connection mode | Action p99 | Load p99 |
| --- | ---: | ---: |
| Production JDBC pool | 87.2 ms | 25.8 ms |
| Fresh connections, alongside other tests | 117.0 ms | 44.2 ms |
| Fresh connections, repeat | 111.8 ms | 38.1 ms |

The pooled action workload met ADR 0006's 100 ms target. Both fresh-connection runs exceeded it. These timings cover the synthetic healthy workload. Full-time network delivery, real provider latency and the deployed service require separate measurements.

### Validation from the recovered run

- Maven installed every reactor module. The initial clean install exposed stale integration assertions. After correcting them, the complete state-test module passed on resume. Across the reactor, 1,384 tests passed and 14 opt-in tests were skipped (live Firebase, profiling, and historical recovery exercises). The corrected runs had zero failures and errors.

- The Java and TypeScript protocol fixtures, browser recovery and playback unit suites passed. The browser suite passed all 614 tests. Both DEV and PROD builds passed TypeScript checking, Vite compilation, hosting assembly and route/configuration verification.
- The standalone game-service build and its 29 tests passed. Native MariaDB checks exercised authorization, deferral, recovery journals, provider and database outages, lobby reads, and the operating envelope. The enabled database fixtures use the current schema and select legal actions from the acting coach's view. Two-account runtime checks verified native recovery and exactly one final publication after the result store lost its acknowledgement.
- The computer-player suite passed 98 tests, and the site suite passed 13. Asset validation checked 594 browser game assets. The public-site, BB2025 source, disabled-test and native validation-manifest checks passed. The native CI tool tests passed with one Windows-specific test skipped.
- Playwright browser recovery and playback, real-server browser acceptance, and the overnight soak were not run through a browser. Chromium was missing and its download host could not be resolved. The soak also requires a signed-in DEV profile. Docker process-recovery acceptance was not run because Docker was unavailable. The PowerShell launcher and platform-specific Windows and Android checks were not run because this worker provides Linux without PowerShell, Windows or Android. Live provider checks require credentials.

## Verification after rebasing

- All 622 browser unit tests passed. The Chromium checks passed for match-log catch-up, reconnect and retained requests, terminal playback repair, match log, skill prompts and the touchdown drive tracker. The live catch-up test used the production play page with a negotiated coach offer whose record was dropped.
- The Linux MariaDB operating-envelope test passed with two coaches and a spectator on real local WebSockets. The Java-to-TypeScript test matched the recorded state and the role's applied state against independent fixture exports. The publication tests covered a failed terminal authorization read, revocation before retry, and an oversized terminal update.
- The site build, 32 asset checks and eight Linux game-service startup tests passed. The Windows hosted support test hit a focus timing failure on unchanged static pages. Its Linux run passed.
- Signed-in real-server browser acceptance and the live overnight soak still require a configured DEV profile and test identities. The soak observer checks the applied state against an authorized transcript page and requires a verified terminal revision.
