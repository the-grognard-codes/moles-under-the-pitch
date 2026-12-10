# Format-4 storage cutover decision (#678)

**Hold the cutover.** The published ADR 0014 decision 29 budgets and ADR 0006 whole-worker limit were the targets before the run. Decision 30 also requires live changes for both coaches and spectators. In the measured pre-#753 run, all three spectators requested changes and received full snapshots. The resident delivery predicate admitted a 65,537-byte ASCII record before charging the keyframe or envelope. Five-recipient projection and delivery missed 5 ms in both halves. Ticket 11b remains on hold pending a passing run on the integrated code.

## Reproduce the gate

From the checkout root, install the browser dependencies with `npm ci --prefix browser-client` and install Playwright Chromium (or configure the existing browser-suite Chromium executable). With the project's Java 21, Maven, Node, OpenSSL and Docker Compose on PATH, run the following command.

```sh
tools/diagnostics/storage-gate/run.sh
```

The script creates a separate Compose project, an empty MariaDB schema and a G1 worker with a 768 MiB maximum heap. The worker alternative, `tools/diagnostics/storage-gate/run.sh --local-mariadb`, starts a private MariaDB instance and requires Python 3 plus the MariaDB client, server and installation utility. Both modes remove their database at exit. Raw socket captures, worker timing, GC logs, screenshots and the generated report stay in the printed directory under ignored `.tools/`. A missed target, incomplete workload or failed browser assertion returns a nonzero exit status.

The gate now samples the resident catch-up tail added by #753, including its encoded keyframe and envelopes. The results below describe the earlier checkout.

## What the measurements cover

- The workload connects two coaches and three spectators over authenticated V2 WebSockets to Jetty and the single engine worker. It uses the production rules, authorization, JDBC reader/writer and delivery code. Firebase SDK responses are local doubles. Ticket 7a’s opt-in wiring selects the compact store alongside the legacy reader. The disposable schema adds the indexed `playable_until` column used by the ticket 7b rehearsal. Production provisioning of that column is a cutover prerequisite. A sixth connection reads another match while the worker accepts decisions in the long match. Thirty-two human matches are loaded before play.
- The long match spends players' safe movement allowance through ordinary native decisions until full time. Each coach independently reads the result and last eight Game Log records. The observer audits all durable records and keyframes and reads the complete history through bounded public pages. After timing, a scratch concession verifies the hard limits. A 512 KiB + 1 byte record travels alone, and the reader refuses both a record and a keyframe padded beyond 8 MiB. Rows and bytes below are logical payloads, excluding indexes and InnoDB overhead.
- The labels *early* and *late* mean first and second half. Percentiles use nearest rank and give the sample count. In the smaller keyframe and read groups, the empirical p99 is the slowest sample. The 713 revisions observed in #596 set the workload length check. Write time covers the compact commit. Whole-task time runs from worker dequeue to completion, including authorization and publication. Queue wait is measured separately. Projection and delivery count server work constructing and sending replies. Socket clients independently check the revision they receive.
- Every 32 revisions the workload discards the volatile engine before measuring a real coach load through native reconstruction. The gate also times the coach snapshot and its single-record repair baseline. Separate eight-record repair and coach Game Log reads cross a keyframe. Chromium replays captured WebSocket frames into the production V2 client. Starting at revision 27, the revision-100 offer must trigger a coach load followed by a durable baseline read. The browser also rebuilds the missing Game Log interval from nine eight-record pages, applies the live record and private offer, and compares the reconstructed role view with an independent coach load. It plays the last eight coach records through full time in the replay UI and checks the pitch and Game Log at desktop and mobile sizes.
- The early terminal sample is a concession. The late sample uses the natural final native decision. In each case the gate times the original decision and 99 fresh submissions after restoring the isolated database to the committed penultimate boundary, reloading the engine and enrolling all five recipients. It does not count idempotent retries as fresh full-time tasks.
- Peak heap is the maximum of 100 ms samples and pre-collection occupancies. Retained heap is sampled after full time, both coach reads and an explicit collection. Release and eviction counts come from the application. Restore p99 and sustained soak belong to ticket 19b.

## Worker capture

The final 2026-12-09 worker run completed 890 revisions after the other validation jobs ended. The checkout included the #678 measurement changes on top of the commit below. Both storage readers were wired. Thirty-one short matches occupied the other resident slots. Both coaches received live changes and all three spectators received snapshots. During a separate run that overlapped CI, the revision-132 coach Game Log read returned `PERSISTENCE_FAILED`. That incomplete run also held the gate.

Checkout `44b476a90a3f943427ff21ed16dd49fc8f5c47c1`.

MariaDB 11.8.9-MariaDB-deb12, Java 21.0.11+10-LTS (16 available processors), Chromium 151.0.7922.34.

| Gate check | Observed | Result |
| --- | ---: | --- |
| Complete workload and terminal repetitions | true | PASS |
| Contiguous moves delivered to five clients | 890 | PASS |
| All three spectators negotiated and received changes | 0 negotiated, frames [0, 0, 0] | FAIL |
| Workload covers the 713-revision match in #596 | 891 | PASS |
| Second game served alongside the terminal action | 890 | PASS |
| No provider reads for idle spectators during publication | 0 | PASS |
| Terminal commit released the playable slot | true | PASS |
| Both coaches read the same result and final page | true | PASS |
| Chromium played through full time and rendered the Game Log | 151.0.7922.34 | PASS |
| Outside-tail gap repaired and live offer reconstructed | true | PASS |
| Resident cache at admission ceiling | 32 | PASS |
| 33rd cold match refused while 32 are resident | ACTIVATION_LIMIT | PASS |
| Oversized page record travels alone, >8 MiB record and keyframe refused | true | PASS |
| Every 32nd revision has a keyframe | 0 | PASS |
| Record and keyframe each ≤ 8 MiB | 22590 / 10162 bytes | PASS |
| Durable page ≤ 8 records and 512 KiB (one oversized record allowed) | 112 | PASS |
| Bounded catch-up tail (32 records / 64 KiB including envelopes) | maximum resident count 1, 14224 bytes with anchor, up to 4 recent frames fit. 65,537-byte admission: true | FAIL |
| Late snapshot ≤ 125% of early | 89608 / 89859 bytes | PASS |
| Long-match snapshot leaves ≥ 25% append headroom (#596) | 89859 of 41943040 bytes | PASS |
| early ordinary write p99 ≤ 60 ms | 15.57 ms (n=436) | PASS |
| early ordinary worker p99 ≤ 100 ms | 97.61 ms (n=436) | PASS |
| early ordinary projection and delivery p99 ≤ 5 ms | 81.95 ms (n=436) | FAIL |
| early keyframe write p99 ≤ 60 ms | 9.27 ms (n=14) | PASS |
| early keyframe worker p99 ≤ 100 ms | 88.01 ms (n=14) | PASS |
| early keyframe projection and delivery p99 ≤ 5 ms | 72.34 ms (n=14) | FAIL |
| early active restore p90 ≤ 60 ms | 17.27 ms (n=15) | PASS |
| early restore load, whole worker p99 ≤ 100 ms | 85.94 ms (n=15) | PASS |
| early snapshot load, whole worker p99 ≤ 100 ms | 81.38 ms (n=11) | PASS |
| early repair baseline (one record), whole worker p99 ≤ 100 ms | 17.74 ms (n=11) | PASS |
| early repair worker (8 records across keyframe) p99 ≤ 100 ms | 36.60 ms (n=11) | PASS |
| early log worker (8 records across keyframe) p99 ≤ 100 ms | 29.74 ms (n=11) | PASS |
| early full time worker p99 ≤ 100 ms | 40.63 ms (n=100) | PASS |
| late ordinary write p99 ≤ 60 ms | 11.73 ms (n=426) | PASS |
| late ordinary worker p99 ≤ 100 ms | 97.17 ms (n=426) | PASS |
| late ordinary projection and delivery p99 ≤ 5 ms | 85.70 ms (n=426) | FAIL |
| late keyframe write p99 ≤ 60 ms | 10.26 ms (n=13) | PASS |
| late keyframe worker p99 ≤ 100 ms | 68.23 ms (n=13) | PASS |
| late keyframe projection and delivery p99 ≤ 5 ms | 55.43 ms (n=13) | FAIL |
| late active restore p90 ≤ 60 ms | 18.01 ms (n=13) | PASS |
| late restore load, whole worker p99 ≤ 100 ms | 96.72 ms (n=13) | PASS |
| late snapshot load, whole worker p99 ≤ 100 ms | 36.24 ms (n=14) | PASS |
| late repair baseline (one record), whole worker p99 ≤ 100 ms | 13.56 ms (n=14) | PASS |
| late repair worker (8 records across keyframe) p99 ≤ 100 ms | 22.81 ms (n=14) | PASS |
| late log worker (8 records across keyframe) p99 ≤ 100 ms | 20.59 ms (n=14) | PASS |
| late full time worker p99 ≤ 100 ms | 40.02 ms (n=100) | PASS |
| Completion within 768 MiB without to-space exhaustion | 176.0 MiB peak observed | PASS |
| Other match read on worker p99 ≤ 100 ms | 11.59 ms (n=347) | PASS |

Move queue wait p99 5.39 ms, maximum 11.55 ms.
Second match queue wait p99 94.27 ms (n=347).
Deferred recipient repairs during the workload: 0.
Full GCs 1, live MiB after each full GC [49], longest GC pause 83.861 ms.
Observed heap margin 592.0 MiB.
Terminal snapshot 75686 bytes. Durable records 1834878 bytes, keyframes 282681 bytes. Receipts 890 rows and 108032 variable-field bytes.
Retained heap after GC 51627416 bytes. Residents after completion 32, completed releases 0, terminal-completion releases 0, idle releases 0, failed releases 0, evictions 0.

## Validation

- The Java 21 target gate passed all four shards, all 11 MariaDB contract suites and native coverage verification. Baseline, game-session and local-review-tools passed. All Maven modules packaged and installed with tests skipped.
- All 635 browser unit tests, static delivery (including Hosting artifacts), hosted browser journeys and the replay harness type check passed. The separate site browser command timed out in reroll choices on both the candidate and its base. The aggregate interaction shards also encountered Chromium renderer crashes on both.
- Unsharded Maven test and clean install runs lost Surefire forks with exit 137 on both checkouts. The fresh-fork build also encountered the Firebase transport deadline failure reproduced on the base. The legacy operating-envelope capture rejected its archived seed with `RECOVERY_UNSUPPORTED` on both.
- Docker Compose was not run because the worker lacks Docker. The gate ran with a private native MariaDB 11.8.9 instance, the same database version pinned in Compose.

### Playback verification after #676

A fresh native MariaDB run on `1738fdc94` with the updated playback harness reached full time at revision 834. Playwright's bundled Chromium repaired the gap from revision 27 to 100, matched the independent coach load, and rendered the final Game Log at 1280 × 660 and 390 × 844. The Java workload and both browser checks passed.

The cutover remains on hold. All three spectators received snapshots, the resident tail retained one of four frames that fit, and the admission check accepted a 65,537-byte record. During this run, which overlapped other validation jobs, ordinary five-recipient delivery took 90.94 ms p99 early and 95.30 ms late against the 5 ms budget. Whole-worker p99 also exceeded 100 ms for ordinary and keyframe moves in both halves and for late restore loads.
