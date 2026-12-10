# Format-4 storage cutover decision (#678)

**Proceed with #680 once the storage gate passes under Docker Compose on the maintainer’s host.** The isolated run on PR head `f1df1aac` passed every measured ADR 0014 decision 29 budget and the ADR 0006 whole-worker limit. Both coaches and all three spectators received live changes. The merge from main at `f1df1aac` brought in #753, which fixed spectator delivery (#754) and the resident tail cap (#755). The maintainer accepted the risk of the earlier revision-132 Game Log failure.

## Reproduce the gate

From the checkout root, install the browser dependencies with `npm ci --prefix browser-client` and install Playwright Chromium (or configure the existing browser-suite Chromium executable). With the project's Java 21, Maven, Node, OpenSSL and Docker Compose on PATH, run the following command.

```sh
tools/diagnostics/storage-gate/run.sh
```

The script creates a separate Compose project, an empty MariaDB schema and a G1 worker with a 768 MiB maximum heap. The worker alternative, `tools/diagnostics/storage-gate/run.sh --local-mariadb`, starts a private MariaDB instance and requires Python 3 plus the MariaDB client, server and installation utility. Both modes remove their database at exit. Raw socket captures, worker timing, GC logs, screenshots and the generated report stay in the printed directory under ignored `.tools/`. A missed target, incomplete workload or failed browser assertion returns a nonzero exit status.

The gate records the checkout revision and flags working tree changes. Maven and workload output stream to stdout and to the local evidence directory.

## What the measurements cover

- The workload connects two coaches and three spectators over authenticated V2 WebSockets to Jetty and the single engine worker. It uses the production rules, authorization, JDBC reader/writer and delivery code. Firebase SDK responses are local doubles. Ticket 7a’s opt-in wiring selects the compact store alongside the legacy reader. The disposable schema adds the indexed `playable_until` column used by the ticket 7b rehearsal. Production provisioning of that column is a cutover prerequisite. A sixth connection reads another match while the worker accepts decisions in the long match. Thirty-two human matches are loaded before play.
- The long match spends players' safe movement allowance through ordinary native decisions until full time. Each coach independently reads the result and last eight Game Log records. The observer audits all durable records and keyframes and reads the complete history through bounded public pages. After timing, a scratch concession verifies the hard limits. A 512 KiB + 1 byte record travels alone, and the reader refuses both a record and a keyframe padded beyond 8 MiB. Rows and bytes below are logical payloads, excluding indexes and InnoDB overhead.
- The labels *early* and *late* mean first and second half. Percentiles use nearest rank and give the sample count. In the smaller keyframe and read groups, the empirical p99 is the slowest sample. The 713 revisions observed in #596 set the workload length check. Write time covers the compact commit. Whole-task time runs from worker dequeue to completion, including authorization and publication. Queue wait is measured separately. The 5 ms row uses `liveDeliveryMs`. It covers the public projection and record (including a durable read on a tail miss), the spectator status patch and coach patch against an already-built view, encoding, send reservations, and enqueueing the five deliveries with their final local role checks. The commit, publication grant acquisition, compact reply decoration, both private coach views and computer-coach notification fall outside this phase. The offer and notification have separate informational p99s. Phases can overlap the whole worker, and percentiles cannot be added. Socket clients independently check the revision they receive.
- Every 32 revisions the workload discards the volatile engine before measuring a real coach load through native reconstruction. The gate also times the coach snapshot and its single-record repair baseline. Separate eight-record repair and coach Game Log reads cross a keyframe. Chromium replays captured WebSocket frames into the production V2 client. Starting at revision 27, the revision-100 offer must trigger a coach load followed by a durable baseline read. The browser also rebuilds the missing Game Log interval from nine eight-record pages, applies the live record and private offer, and compares the reconstructed role view with an independent coach load. It plays the last eight coach records through full time in the replay UI and checks the pitch and Game Log at desktop and mobile sizes.
- The early terminal sample is a concession. The late sample uses the natural final native decision. In each case the gate times the original decision and 99 fresh submissions after restoring the isolated database to the committed penultimate boundary, reloading the engine and enrolling all five recipients. It does not count idempotent retries as fresh full-time tasks.
- Peak heap is the maximum of 100 ms samples and pre-collection occupancies. Retained heap is sampled after full time, both coach reads and an explicit collection. Release and eviction counts come from the application. Restore p99 and sustained soak belong to ticket 19b.

## Isolated capture on the published PR head

No other validation jobs ran during the capture. The 32 resident slots were occupied, the long match reached revision 884, and both coaches read the result. Chromium repaired the 73-revision gap and rendered the final Game Log at 1280 × 660 and 390 × 844.

The earlier spectator failure came from `SetupApplication.supportsSpectatorChanges` requiring the legacy transcript. PR #753 made it delegate to `supportsCoachChanges`, which accepts compact storage. The same PR made the tail count the encoded public record and anchor toward the 64 KiB cap. Both fixes reached this branch through the merge from main at `f1df1aac`. All three spectators received changes and the tail rejected the oversized probe, providing end-to-end evidence for closing #754 and #755 as completed by #753. Decision 29 permits a one-record or empty tail. `MatchCatchupTailTest` also checks eviction on the 33rd record and the exact 64 KiB boundary, including the page available after eviction.

The revision-132 Game Log read previously returned `PERSISTENCE_FAILED`. That checkout omitted history reads from persistence exception logging, and the original raw log is unavailable here. On this head the away coach requested records 124–131 across the revision-128 keyframe. The gate checked all eight revisions and continued. The log contains no `phase=history-read` failure. The original exception, SQL state and resource limit remain unknown. The maintainer accepted this risk for #680. If the failure recurs, the `history-read` entry from `MatchPersistenceLog` will record the request ID, exception class, SQL state and driver error code for diagnosis.

The earlier whole-worker run on `1738fdc94` exceeded 100 ms for ordinary and keyframe moves in both halves and for late restore loads. The isolated measurements below meet that limit. Host sensitivity remains a reason to check the maintainer’s Compose run.

Checkout `f1df1aac2fe480597a4657f27e674f357a3f1011`.

MariaDB 11.8.9-MariaDB-deb12, Java 21.0.11+10-LTS (16 available processors), Chromium 151.0.7922.34.

| Gate check | Observed | Result |
| --- | ---: | --- |
| Complete workload and terminal repetitions | true | PASS |
| Contiguous moves delivered to five clients | 884 | PASS |
| All five recipients served without a deferred reload | 0 | PASS |
| All three spectators negotiated and received changes | 3 negotiated, frames [883, 883, 883] | PASS |
| Workload covers the 713-revision match in #596 | 885 | PASS |
| Second game served alongside the terminal action | 884 | PASS |
| No provider reads for idle spectators during publication | 0 | PASS |
| Terminal commit released the playable slot | true | PASS |
| Both coaches read the same result and final page | true | PASS |
| Chromium played through full time and rendered the Game Log | 151.0.7922.34 | PASS |
| Outside-tail gap repaired and live offer reconstructed | true | PASS |
| Resident cache at admission ceiling | 32 | PASS |
| 33rd cold match refused while 32 are resident | ACTIVATION_LIMIT | PASS |
| Oversized page record travels alone, >8 MiB record and keyframe refused | true | PASS |
| Every 32nd revision has a keyframe | 0 | PASS |
| Record and keyframe each ≤ 8 MiB | 22575 / 10162 bytes | PASS |
| Durable page ≤ 8 records and 512 KiB (one oversized record allowed) | 111 | PASS |
| Resident tail ≤ 32 records and ≤ 64 KiB including envelopes | maximum 4 records, 20974 bytes with anchor. 65,537-byte admission: false | PASS |
| Late snapshot ≤ 125% of early | 89663 / 89750 bytes | PASS |
| Long-match snapshot leaves ≥ 25% append headroom (#596) | 89750 of 41943040 bytes | PASS |
| early ordinary write p99 ≤ 60 ms | 9.13 ms (n=422) | PASS |
| early ordinary worker p99 ≤ 100 ms | 57.50 ms (n=422) | PASS |
| early ordinary projection and delivery p99 ≤ 5 ms | 2.96 ms (n=422) | PASS |
| early ordinary coach offer construction p99 | 34.50 ms (n=422) | INFO |
| early keyframe write p99 ≤ 60 ms | 5.37 ms (n=13) | PASS |
| early keyframe worker p99 ≤ 100 ms | 36.69 ms (n=13) | PASS |
| early keyframe projection and delivery p99 ≤ 5 ms | 1.37 ms (n=13) | PASS |
| early keyframe coach offer construction p99 | 22.24 ms (n=13) | INFO |
| early active restore p90 ≤ 60 ms | 10.84 ms (n=14) | PASS |
| early restore load, whole worker p99 ≤ 100 ms | 38.61 ms (n=14) | PASS |
| early snapshot load, whole worker p99 ≤ 100 ms | 20.12 ms (n=11) | PASS |
| early repair baseline (one record), whole worker p99 ≤ 100 ms | 2.20 ms (n=11) | PASS |
| early repair worker (8 records across keyframe) p99 ≤ 100 ms | 18.11 ms (n=11) | PASS |
| early log worker (8 records across keyframe) p99 ≤ 100 ms | 18.52 ms (n=11) | PASS |
| early full time worker p99 ≤ 100 ms | 17.51 ms (n=100) | PASS |
| late ordinary write p99 ≤ 60 ms | 7.01 ms (n=434) | PASS |
| late ordinary worker p99 ≤ 100 ms | 40.27 ms (n=434) | PASS |
| late ordinary projection and delivery p99 ≤ 5 ms | 2.99 ms (n=434) | PASS |
| late ordinary coach offer construction p99 | 27.32 ms (n=434) | INFO |
| late keyframe write p99 ≤ 60 ms | 6.53 ms (n=14) | PASS |
| late keyframe worker p99 ≤ 100 ms | 35.03 ms (n=14) | PASS |
| late keyframe projection and delivery p99 ≤ 5 ms | 0.78 ms (n=14) | PASS |
| late keyframe coach offer construction p99 | 20.63 ms (n=14) | INFO |
| late active restore p90 ≤ 60 ms | 8.35 ms (n=14) | PASS |
| late restore load, whole worker p99 ≤ 100 ms | 37.43 ms (n=14) | PASS |
| late snapshot load, whole worker p99 ≤ 100 ms | 21.23 ms (n=14) | PASS |
| late repair baseline (one record), whole worker p99 ≤ 100 ms | 2.09 ms (n=14) | PASS |
| late repair worker (8 records across keyframe) p99 ≤ 100 ms | 13.43 ms (n=14) | PASS |
| late log worker (8 records across keyframe) p99 ≤ 100 ms | 15.66 ms (n=14) | PASS |
| late full time worker p99 ≤ 100 ms | 19.46 ms (n=100) | PASS |
| Completion within 768 MiB without to-space exhaustion | 171.0 MiB peak observed | PASS |
| Other match read on worker p99 ≤ 100 ms | 6.16 ms (n=348) | PASS |

Move queue wait p99 0.11 ms, maximum 0.25 ms.
Second match queue wait p99 40.85 ms (n=348).
Deferred recipient repairs during the workload: 0.
Full GCs 1, live MiB after each full GC [49], longest GC pause 47.242 ms.
Observed heap margin 597.0 MiB.
Terminal snapshot 75578 bytes. Durable records 1826336 bytes, keyframes 282505 bytes. Receipts 884 rows and 107291 variable-field bytes.
Retained heap after GC 51546536 bytes. Residents after completion 32, completed releases 0, terminal-completion releases 0, idle releases 0, failed releases 0, evictions 0.

## Verification with the additional instrumentation

The second isolated capture used `f1df1aac` plus a `COMPUTER_NOTIFICATION` timing span and a resident-tail sample just before each engine release. The updated `run.sh` recorded the checkout revision and working tree status and streamed Maven output to stdout and the run log through `tee`. This capture passed all measured checks over 892 revisions, including terminal playback on desktop and mobile. The revision-132 Game Log read took 14.69 ms on the worker (13.11 ms in the clean-head run). Neither log contains a history-read exception.

| Move group | Samples | Five-recipient delivery p99 | Coach offer construction p99 | Computer-coach notification p99 | Whole worker p99 |
| --- | ---: | ---: | ---: | ---: | ---: |
| Early ordinary | 438 | 4.08 ms | 36.25 ms | 0.027 ms | 62.09 ms |
| Early keyframe | 14 | 1.30 ms | 17.83 ms | 0.007 ms | 33.72 ms |
| Late ordinary | 426 | 1.02 ms | 23.57 ms | 0.005 ms | 36.60 ms |
| Late keyframe | 13 | 0.74 ms | 15.23 ms | 0.003 ms | 28.20 ms |

All three spectators received 891 change frames each. Sampling immediately before engine release as well as four revisions after restore yielded 52 tail observations. The cap check passed at a maximum of 65,189 bytes including the anchor. Tail depth ranged from 4 to 31 records (INFO).
