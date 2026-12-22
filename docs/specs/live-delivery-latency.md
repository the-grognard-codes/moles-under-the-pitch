# Live delivery to five recipients

The [WSL2 follow-up for #817](g1-remark-overlap.md) measures G1 overlap inside each delivery interval.

[Investigation #813](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/813) · [Engine review #550](game-engine-review-adr.md#scope-and-deliverables) · [Baseline #793 / PR #810](engine-performance-baseline.md#accepted-budgets-and-local-observations) · [Outcome](live-delivery-latency-outcome.md)

**The early ordinary breach recurred in one of three quiet WSL2 runs.** L2 reached 5.52 ms p99 against the 5 ms limit. Run C and L2 each had five slow requests clustered around G1 remark pauses. The stock timer cannot attribute those pauses to delivery. Keep the budget and measure pause overlap across all seven delivery intervals before choosing a production change.

## What the gate measures

[ADR 0014](../adr/0014-match-state-records-and-live-sync.md#budgets) requires **p99 ≤ 5 ms** on `liveDeliveryMs` in each half. The [report](../../tools/diagnostics/storage-gate/report.mjs) calls this “projection and delivery”. Its four move groups separate ordinary and every 32nd revision within each game half, excluding the final action. The nearest rank is `ceil(0.99 × n)` in ascending order. For 438 ordinary moves the fifth slowest decides the verdict. For 14 keyframes the maximum does. A single request over 5 ms and a group breach are different observations.

In [ActiveMatchPublisher](../../ffb-server/src/main/java/com/fumbbl/ffb/server/local/ActiveMatchPublisher.java#L267), the timer runs in **seven separate intervals** for the normal five-recipient path. There is one per coach, one shared projection, one shared reservation and one per spectator. The [timer](../../ffb-server/src/main/java/com/fumbbl/ffb/server/local/BrowserRequestTiming.java#L224) counts the union. Gaps between intervals, the durable commit, queue wait, asynchronous socket completion, browser receipt and paint are outside. The peer's resident reply is prepared before its interval.

ADR 0014 calls for separate reporting of `coachOfferMs`, `publicationMs` and the broader `projectionDeliveryMs`. These spans overlap, so do not sum them. The standard gate has no separate `projectionDeliveryMs` field.

## Quiet reference runs

On 19 December 2026 the three serial runs used clean `35436db8f5d8df615a3b7186d47a7d0bca97dc9f` (#810) on the [reference desktop](engine-performance-baseline.md#reference-and-procedure). The server, common module, gate and playback driver match run C's `cbd1dcc4`. This pins the comparison before #807 changed publication. The reference was a Ryzen 7 5700X, 16 logical processors, 20,001 MiB visible in Ubuntu 26.04.1 on WSL2 (6.18.58.1), Linux storage, Temurin 21.0.11+10, Maven 3.9.9, Node 26.7.0 and Chromium 151.0.7922.34. Compose 5.8.1 started a fresh pinned MariaDB 11.8.9 per run. The unchanged gate used G1 and a 768 MiB heap.

No other Java processes or running Docker containers appeared at each preflight. Five-second WSL CPU utilization before launch was 0.03%, 0.13% and 0.09% respectively. These samples describe guest activity before each run. They cannot exclude host scheduling effects during a run. Validation builds waited for the series to finish.

The [workload](../../ffb-server/src/test/java/com/fumbbl/ffb/server/match/StorageAcceptanceWorkload.java#L130) fills 32 resident slots, interleaves reads of another match and delivers moves to two coaches and three spectators. Each cell gives **sample count / nearest-rank median / p99 / maximum / count over 5 ms**, with times in milliseconds. Duration includes Compose startup and teardown. Capture IDs are suffixes of local `.tools/storage-gate-*` directories.

| Run | Capture | Seconds | Final revision | Gate | Early ordinary | Early keyframe | Late ordinary | Late keyframe |
| --- | --- | ---: | ---: | --- | --- | --- | --- | --- |
| L1 | kO1aEeKO | 103 | 891 | PASS | 437 / 0.75 / 2.81 / 6.33 / 1 | 14 / 0.70 / 1.18 / 1.18 / 0 | 426 / 0.55 / 2.78 / 3.03 / 0 | 13 / 0.52 / 0.75 / 0.75 / 0 |
| L2 | UmR7JvzL | 102 | 892 | HOLD | 430 / 0.72 / **5.52** / 6.60 / 5 | 13 / 0.67 / 1.24 / 1.24 / 0 | 434 / 0.58 / 0.95 / 1.06 / 0 | 14 / 0.61 / 0.79 / 0.79 / 0 |
| L3 | DCD3yCXL | 103 | 890 | PASS | 436 / 0.75 / 2.79 / 4.12 / 0 | 14 / 0.71 / 1.32 / 1.32 / 0 | 426 / 0.54 / 0.78 / 0.91 / 0 | 13 / 0.52 / 0.63 / 0.63 / 0 |

Early ordinary delivery missed in 1/3 runs. Each other group missed in 0/3. L2's only failed row was early ordinary delivery. The earlier baseline had one miss in five clean gates. Both samples are too small to infer a change in frequency. Variable match lengths and half boundaries account for the differing group sizes. Across all 2,673 revisions, the five recipients advanced with zero deferred reloads. Each spectator's frame count equalled the final revision in every run. All three playback checks passed.

### What happened in run C?

For [run C](engine-performance-baseline.md#sensitivity) (`yK5MxOYj`, 101 s), the [baseline](engine-performance-baseline.md#accepted-budgets-and-local-observations) reports delivery p99s of **5.33**, 1.47, 0.81 and 0.74 ms in table order. Its four groups contain 438 + 14 + 427 + 13 = 892 nonterminal moves. Counting the excluded final action gives **final revision 893** on the same basis as L1–L3.

Run C had exactly five early ordinary moves above 5 ms. All five fell within 3.19 seconds, at revisions 123, 137, 153, 164 and 169. In L2 the five were 112, 118, 138, 145 and 165, within 3.78 seconds. Both groups crossed the limit on the fifth slowest move. The last move of the first half was outside both clusters.

Actual early ordinary requests, in milliseconds. The median is the request at the nearest-rank p50 of delivery. The last column gives the duration of a G1 remark pause near the request, with timing uncertainty described below.

| Run and rank | Revision | Delivery | Queue wait | Handling | Coach offer | Publication | Remark |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| C median | 328 | 0.707 | 0.052 | 30.31 | 7.70 | 8.50 | None |
| C p99 | 164 | 5.335 | 0.052 | 56.37 | 17.11 | 19.69 | 3.979 |
| C maximum | 169 | 6.462 | 0.048 | 53.16 | 12.02 | 20.19 | 4.023 |
| L2 median | 135 | 0.718 | 0.050 | 35.77 | 9.27 | 10.34 | None |
| L2 p99 | 145 | 5.518 | 5.815 | 63.60 | 22.07 | 19.73 | 3.965 |
| L2 maximum | 112 | 6.599 | 0.061 | 60.23 | 15.83 | 21.66 | 4.302 |

Queue wait preceded delivery. L2 revision 145 had an unusually long wait, while the other nine outliers across C and L2 spent just 0.048–0.061 ms queued. Neither the queue nor the Windows half-transition pattern explains the two clusters.

**G1 remark warrants a closer look.** In run C, a remark pause coincided with all five slow requests and 4 of the 433 within budget. In L2 the counts were 5/5 and 6/425. Even L1's only slow request (revision 127, 6.33 ms) coincided with a 4.66 ms remark. Two early ordinary requests in L3 coincided with remarks and both stayed within budget.

This retrospective screen compares the entire request's UTC start and end with each `Pause Remark` interval in `gc.log`. Estimate JVM start using either file creation time or last modification minus final logged uptime. Subtract each pause duration from its completion time to locate its start. The two clock estimates differed by up to 4.01 ms. Both estimates gave the same counts for C and L2, including when padding both ends of requests by 20 ms. File write delays and millisecond timestamp precision limit alignment. The stock log cannot place the pause within any particular delivery interval. The screen is exploratory and the sampled moves share a JVM. A remark during another phase could leave delivery unaffected. The separate Windows traces below show how often whole-request and delivery overlap disagree.

## Windows controls

The Windows controls used a clean archive of **35436db8f5d8df615a3b7186d47a7d0bca97dc9f** before any diagnostic edits. This is the merge of #810. Comparing with run C's `cbd1dcc4` gives no changes under `ffb-common`, `ffb-server`, `tools/diagnostics`, `browser-client/src` or the gate playback driver. Its 5.33 ms early ordinary p99 was the only live miss in five clean gates.

The CPU matches the reference Ryzen 7 5700X, 8 cores / 16 threads. This worker ran Windows 11 Pro 10.0.26300, 32,693 MiB visible, native storage, Temurin 21.0.11+10, Maven 3.9.9, Node 26.12.1 and Chromium 151.0.7922.34. WSL2 and Docker daemon access were denied. Each serial gate used a new loopback MariaDB 11.8.9 Windows instance and data directory, 256 MiB packet limit, and a new G1 JVM capped at 768 MiB. The baseline used Ubuntu 26.04.1 on WSL2, Linux storage, 20,001 MiB visible, Compose MariaDB 11.8.9 and Node 26.7.0. Keep the series separate.

The [storage workload](../../ffb-server/src/test/java/com/fumbbl/ffb/server/match/StorageAcceptanceWorkload.java#L130) fills 32 resident slots, runs a routine match with two coaches and three spectators on V2 sockets, interleaves reads of another match and exercises restore and history reads. It measures 100 full-time requests per half separately. Match lengths vary. Each row below gives the **number of moves, median, p99, maximum and number over 5 ms**, in that order. Times are milliseconds. Full gate duration includes database setup through reporting. The verdict comes from the unchanged gate.

| Run | Seconds | Final revision | Gate | Early ordinary | Early keyframe | Late ordinary | Late keyframe |
| --- | ---: | ---: | --- | --- | --- | --- | --- |
| W1 | 102 | 643 | HOLD | 437 / 1.26 / 2.87 / 5.82 / 1 | 14 / 1.28 / 1.81 / 1.81 / 0 | 185 / 1.32 / 2.54 / 2.74 / 0 | 6 / 1.18 / 1.42 / 1.42 / 0 |
| W2 | 121 | 879 | HOLD | 436 / 1.59 / 4.52 / 14.85 / 3 | 14 / 1.66 / 4.07 / 4.07 / 0 | 415 / 2.56 / 4.76 / 7.44 / 2 | 13 / 2.63 / **5.39** / 5.39 / 1 |
| W3 | 148 | 892 | HOLD | 430 / 3.26 / **8.78** / 12.46 / 38 | 13 / 3.13 / 4.35 / 4.35 / 0 | 434 / 2.83 / **7.03** / 9.48 / 12 | 14 / 3.00 / **5.48** / 5.48 / 2 |
| W4 | 137 | 892 | HOLD | 429 / 1.70 / 3.83 / 8.70 / 2 | 13 / 1.89 / 3.02 / 3.02 / 0 | 435 / 1.61 / 4.50 / 5.70 / 2 | 14 / 1.45 / 3.38 / 3.38 / 0 |
| W5 | 179 | 891 | HOLD | 429 / 2.06 / **6.43** / 8.65 / 8 | 13 / 2.29 / 3.07 / 3.07 / 0 | 434 / 1.81 / 4.56 / 9.99 / 3 | 14 / 1.62 / **5.44** / 5.44 / 1 |
| W6 | 98 | 892 | PASS | 437 / 1.37 / 3.17 / 5.41 / 1 | 14 / 1.24 / 1.90 / 1.90 / 0 | 427 / 1.44 / 2.98 / 3.35 / 0 | 13 / 1.58 / 2.51 / 2.51 / 0 |

**Breach frequency** in table order was 2/6 early ordinary, 0/6 early keyframe, 1/6 late ordinary and 3/6 late keyframe. Limiting the comparison to the five runs meeting the length requirement leaves the numerators unchanged. All six passed the workload and playback checks for both coaches and three spectators. Each spectator received exactly the final revision count in change frames. There were 5,089 contiguous revisions including six final actions, zero deferred repairs and 76 individual nonterminal moves over 5 ms. The independent recalculation agreed with the gate in all 24 groups.

W1 finished short of the 713-revision coverage requirement. W2 failed only late keyframe delivery. W3 also failed ordinary worker p99 in both halves (167.10 / 140.20 ms), late keyframe worker (110.03 ms) and late ordinary write (64.18 ms). The earlier WSL run C passed all worker and write checks.

W4 passed all four delivery groups but missed ordinary worker (101.55 / 129.71 ms) and full-time worker (100.39 / 105.32 ms). This is counterevidence to treating a broad slowdown as sufficient for a live miss.

W5 missed all four worker groups, late whole-worker restore and snapshot loads in addition to early ordinary and late keyframe delivery.

No other builds or suites from this investigation ran alongside the gates. Host-wide utilization was unavailable for W1–W2. Sampling began during W3's last 15 seconds of movement (median 65% busy). For W4–W6, a five-second mean below 20% was sought for up to 150 seconds before each run. All three waits expired. Median busy fractions during movement were 48%, 73% and 26% respectively, from 74, 103 and 50 one-second samples of aggregate CPU tick deltas including the workload. W6 was the least busy of those runs and passed. The numbers cannot isolate competing work, scheduling or a platform effect.

**The final early move** took 5.82, 14.85, 11.03, 6.44, 8.65 and 5.41 ms in order. It was ordinary each time and among the three slowest first-half moves in every run. The immediately preceding move took only 0.93–2.36 ms. The workload assigns the half from the view *before* the decision. This repeatable boundary cost supplies only one of the five slow moves needed to breach the ordinary p99. W3 and W5 have 37 and seven other early moves above budget. All gate calculations include the boundary.

**Exclusions.** A first instrumented attempt failed on a watch during full-time repetitions (`PERSISTENCE_FAILED`, 106.45 ms local authorization, zero live time). It contributes no samples to the aggregates. A subsequent uninstrumented base rerun finished in 148 s with 887 revisions but needed a deferred reload on early move 6. Its unchanged gate said HOLD. Its four raw groups in table order were 438 / 2.80 / 8.36 / 18.84 / 37, 14 / 2.54 / 4.98 / 4.98 / 0, 421 / 2.12 / 5.40 / 6.98 / 8 and 13 / 2.64 / 3.98 / 3.98 / 0. Including this run would give four live holds in seven stock attempts. It cannot establish uninterrupted five-recipient performance.

See [#818 and #857](windows-storage-recovery.md#historical-evidence) for the independent Windows watch and recovery investigations, the limits of the 887-revision evidence and the [capture procedure](windows-storage-recovery.md#repeat-the-capture).

### Worker and queue

Each pair compares the actual move at the median delivery rank with the slowest move of the same run, half and type. All columns after revision are milliseconds. Handling includes other work. The last two columns are descriptive, overlapping spans.

| Group | Revision | Live | Queue | Handling | Coach offer | Publication |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| W2 early ordinary | 238 | 1.59 | 0.025 | 43.10 | 16.08 | 13.80 |
| | 450 | 14.85 | 0.020 | 48.67 | 0.98 | 23.91 |
| W2 late keyframe | 576 | 2.63 | 0.027 | 47.15 | 11.24 | 10.10 |
| | 800 | 5.39 | 0.027 | 64.94 | 23.94 | 36.57 |
| W3 early ordinary | 366 | 3.26 | 0.025 | 52.99 | 23.50 | 12.60 |
| | 184 | 12.46 | 0.056 | 138.46 | 31.02 | 52.24 |
| W3 late ordinary | 578 | 2.83 | 0.037 | 54.09 | 22.11 | 17.92 |
| | 697 | 9.48 | 0.027 | 92.74 | 43.37 | 24.67 |
| W5 early ordinary | 104 | 2.06 | 0.046 | 61.62 | 35.26 | 13.43 |
| | 442 | 8.65 | 0.040 | 54.48 | 1.90 | 20.73 |

W2's six moves above 5 ms waited 0.020–0.065 ms. Only revision 450 had a paired other-match read. That read waited 48.52 ms while the move took 48.67 ms on the worker. W3's 52 waited 0.026–0.611 ms, eight with paired reads. W3's other-match **queue** p99 rose to 116.62 ms across 348 reads including terminal repetitions, while read **handling** p99 was 21.10 ms. A busy worker can delay the next task. Queue time precedes [worker entry](../../ffb-server/src/main/java/com/fumbbl/ffb/server/local/BrowserMatchTransport.java#L209) and cannot arithmetically increase live time.

### GC proximity in the controls

Stock timings give integer UTC milliseconds for the whole request. GC completion uptime is rounded to milliseconds. For a coarse screen, estimate JVM time zero two ways, from GC log creation and from last modification minus the last logged uptime. The estimates differed by 4.6–9.1 ms. Take the union of the resulting request windows, pad by 20 ms on each side and look for a pause ending in or extending into that window. File timestamp delays are unbounded. This sensitivity check cannot place a pause within a live interval.

An 8.36 ms pause was near W3 revision 184. Only a 1.00 ms pause was near W2 revision 450. No pause was found even in the expanded windows for 19 of the 76 moves over 5 ms, including W2 revision 800, W3 revision 212, W5 revision 570 and W6 revision 451. The separate traces below test overlap directly.

## Separate diagnostic runs

T1 and T2 ran on the busy Windows host. The probes subdivided each live interval without moving its endpoints. These runs are excluded from the control frequency. Same units and cell order as above.

| Run | Seconds | Final revision | Gate | Early ordinary | Early keyframe | Late ordinary | Late keyframe |
| --- | ---: | ---: | --- | --- | --- | --- | --- |
| T1 | 162 | 891 | HOLD | 428 / 3.59 / 9.15 / 15.81 / 53 | 13 / 3.86 / 5.62 / 5.62 / 3 | 435 / 3.06 / 6.34 / 8.14 / 32 | 14 / 3.21 / 4.95 / 4.95 / 0 |
| T2 | 181 | 841 | HOLD | 389 / 3.08 / 10.15 / 15.41 / 28 | 12 / 3.12 / 4.59 / 4.59 / 0 | 425 / 2.32 / 8.33 / 14.92 / 15 | 14 / 1.94 / 3.92 / 3.92 / 0 |

Both completed with five recipients, zero reloads and the expected three equal spectator counts. Both also missed worker budgets. T2 missed write budgets in both halves. Host utilization during movement had medians of 58% and 74%. These are busy-host diagnostics.

### Who took the time?

Actual T1 moves in ms. The median rows are selected by live time within the same group. S1–S3 are spectator positions in send order. Shared includes projection and reservation. These six disjoint columns account for live time before rounding. Send and GC show time **inside** those columns and can overlap each other.

| Half / type | Revision | Live | Acting coach | Peer | S1 | S2 | S3 | Shared | Send | GC |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| Early ordinary median | 312 | 3.59 | 1.84 | 0.64 | 0.35 | 0.27 | 0.23 | 0.26 | 2.88 | 0 |
| Early ordinary p99 | 218 | 9.15 | 4.96 | 1.69 | 0.72 | 0.62 | 0.57 | 0.58 | 6.62 | 0.16 |
| Early ordinary | 179 | 11.65 | 1.51 | 8.09 | 1.05 | 0.38 | 0.34 | 0.28 | 10.83 | 7.13 |
| Early ordinary | 219 | 14.96 | 12.13 | 1.16 | 0.45 | 0.30 | 0.32 | 0.60 | 13.51 | 8.34 |
| Early ordinary maximum | 441 | 15.81 | 4.53 | 2.51 | 3.62 | 2.71 | 1.91 | 0.52 | 12.95 | 0 |
| Early keyframe median | 32 | 3.86 | 1.86 | 0.84 | 0.36 | 0.26 | 0.28 | 0.27 | 3.06 | 0 |
| Early keyframe maximum | 64 | 5.62 | 2.79 | 0.95 | 0.61 | 0.33 | 0.41 | 0.52 | 4.13 | 0 |
| Late ordinary median | 732 | 3.06 | 1.13 | 0.65 | 0.39 | 0.29 | 0.31 | 0.30 | 1.98 | 0 |
| Late ordinary maximum | 629 | 8.14 | 0.66 | 0.27 | 0.18 | 0.05 | 6.64 | 0.34 | 7.20 | 0 |

**Send calls dominated.** Across the 88 T1 moves above budget, 411.69 of 541.69 ms (76%) elapsed inside the five connection sends. A coach send was the largest single operation on 83 of 88 (67 acting, 16 peer). On the other 801 fully traced moves, sends still consumed 1,918.40 of 2,605.06 ms (74%). The similar shares suggest that the costliest step in a typical request is also expensive in the tail. These are elapsed times, including pauses and descheduling within the calls.

The table partitions the slow moves in both traces by operation. The unassigned time is the remainder after the last mark in each interval. It was at most 0.014 ms per slow move in T1 and 0.013 ms in T2. Totals use unrounded readings.

| Operation | T1, 88 moves (ms) | T2, 43 moves (ms) |
| --- | ---: | ---: |
| Five connection sends | 411.69 | 194.76 |
| Coach patches and spectator change construction or reuse | 52.48 | 42.79 |
| Encoding and reservation | 44.67 | 53.87 |
| Shared projection | 18.38 | 10.08 |
| Coach public record lookup | 9.33 | 6.55 |
| Reply entry, admission, role checks and bookkeeping | 4.74 | 2.78 |
| Unassigned | 0.394 | 0.185 |
| **Total delivery** | **541.69** | **311.01** |

Revision 441 was the half transition. The stored record was 22,593 bytes against a 1,692-byte early ordinary median. The two coach sends took 3.37 and 2.35 ms, spectator sends 2.62, 2.71 and 1.91 ms. The other match waited 81.53 ms behind the 81.54 ms move. By contrast revision 219 had a 1,595-byte record and no paired read. Stored bytes are a size indicator only, since the wire frames also include envelopes and viewer-specific data.

**GC sometimes mattered.** In T1, 30 of the 88 slow moves overlapped a pause somewhere during handling, only 13 during live delivery (35.07 ms total). Eight moves at or below 5 ms also overlapped GC in delivery. At revision 218, only 0.16 of 10.52 ms of handling-time GC fell inside delivery. At 179 and 219, the live overlaps were large. Even subtracting all measured overlap as a sensitivity check leaves 80 slow moves over 5 ms. No adjustments enter the gate.

**Worker activity.** Across 5,007 logged tasks in T1, no two handling intervals overlapped. The slow moves' queue median was 0.042 ms, maximum 0.158 ms, against a median 0.034 ms on fully traced moves within budget. Another task was queued before handling ended on 27 of the 88. The queue is neither necessary nor a component of delivery time. Revision 629 took 53.05 ms on the worker versus 52.79 ms at 732. It had no GC overlap or waiting follower, yet 6.64 ms went to a single spectator.

**Coverage gap.** The socket assertions passed, including revision 413. Its request had 583.29 ms handling and 515.70 ms local authorization but just three live intervals (actor and shared work, 1.8298 ms). There is no timing attribution for the peer or spectators on that request. A later control task is consistent with a retry, without enough correlation to prove it. Keep 413 in the gate and exclude it from operation comparisons. The remaining 889 nonterminal requests had all seven intervals.

### Admission or write?

T2 split each connection send around [the call to write](../../ffb-server/src/main/java/com/fumbbl/ffb/server/local/BrowserMatchDelivery.java#L172). All 840 nonterminal moves had seven intervals and five calls initiating writes. Of the 194.76 ms in sends on slow moves, **190.31 ms were inside `write(next)`**, 4.29 ms before it including queue admission and 0.16 ms after. The sink calls Jetty's `sendString`. This measures elapsed time on the calling thread, including any inline callbacks. It cannot distinguish transport CPU, scheduling stalls and synchronous completion work. It does not wait for browser receipt.

GC overlapped 11.26 ms of those writes across two slow moves. Even on the 37 slow moves with no GC inside delivery, writes occupied 158.91 of 241.67 ms (66%). Writes also occupied 1,418.05 of 2,217.62 ms (64%) on the 797 moves within budget. These shares alone do not establish a transport defect.

For early ordinary moves with `liveDeliveryMs > 5`, median combined send time was 4.26 ms. It was 2.09 ms on moves within budget. Late ordinary medians were 4.02 and 1.38 ms respectively. Revision 401, the last early move, again had the largest stored record (22,566 bytes versus a 1,648-byte early ordinary median). Live time was 10.21 ms including 2.20 ms for the acting coach's record and 6.51 ms across sends, with no GC overlap.

The timeline below uses **ms relative to worker entry**. Queue wait ends at zero. Pause endpoints come from matched GC start and finish lines. The request may include other pauses outside the listed operation.

| T2 revision | Queue wait | Handling | Live | Interval within handling | GC inside that interval |
| --- | ---: | ---: | ---: | --- | --- |
| 273, early ordinary median | 0.040 | 63.62 | 3.08 | All five writes took 2.04 ms combined | None |
| 115, early maximum | 0.079 | 109.72 | 15.41 | Actor write 82.79–95.35 | 83.34–92.76 |
| 124 | 0.052 | 100.34 | 13.81 | Shared spectator reservation 76.98–85.90 | 77.18–85.69 |
| 155, early p99 | 0.034 | 94.27 | 10.15 | Actor patch and offer 76.18–82.36 | 76.39–82.27 |
| 642, late ordinary median | 0.054 | 346.78 | 2.32 | All five writes took 0.92 ms combined | None |
| 641 | 0.055 | 257.83 | 12.00 | Peer write 247.25–256.52 | None |
| 652 | 0.055 | 468.65 | 14.10 | Actor encoding 436.36–448.55 | 436.49–448.17 |
| 698, late maximum | 0.065 | 212.96 | 14.92 | Actor encoding 149.29–155.72 and S1 change 207.32–212.04 | None |

Only six of 43 slow moves overlapped GC during delivery. Revision 698's one GC was at 10.63–12.06 ms, well before either operation. Another request was waiting during 13 of 43 slow moves. At 641, the other match queued at +0.032 ms and began at +258.084 ms. No handling intervals overlapped across 4,879 observed tasks. The slow queue median was 0.049 ms versus 0.040 ms within budget.

### Precision and overhead

The smallest positive difference between successive marks was 100 ns. Across both runs the within-run spread of the difference between JVM nanosecond time and uptime decorations was below 2 µs. Converting the probe's monotonic clock to uptime agreed with the integer management clock to within 1 ms. All 499 and 480 logged GC pauses paired. Log event placement, safepoint entry and clock sampling limit overlap accuracy. For example, T2 revision 115 had 9.42 ms GC overlap and approximately 9.51 ms overlap using the entire safepoint instead. Do not sum them.

T1 added 29 clock marks and copied 14 existing interval edges. T2 added ten more marks. A separate warmed Java 21 loop with a thread-local 64-slot buffer, 50 warm-up and 200 measured batches of 1,000 sets each, took 0.95 / 1.43 µs per set at median / p99 batch cost for T1 and 1.23 / 1.46 µs for T2. This only estimates reading the clock and storing labels and times. It excludes allocation, logging after handling, extra GC logging and changes to compilation or scheduling. Early ordinary medians were 3.59 and 3.08 ms versus 1.26–3.26 ms across controls. With varying loads and matches there is no isolated estimate of end-to-end probe cost.

## Decision and verification

**Keep the 5 ms budget and defer production tuning.** None of the 11 slow early ordinary requests in C, L1 and L2 has a breakdown by operation or recipient. The Windows traces cannot establish which step dominated on WSL2. Keep ADR 0014 unchanged. Any proposal to change its budget needs a separate explicit architecture decision.

In [#817](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/817), storage and live-sync maintainers should first [repeat the probe](#repeating-the-diagnostic-separately) on the quiet WSL2 desktop. For each slow move and matched control, report elapsed time and GC overlap for each coach, each spectator and both shared intervals, alongside worker and queue events. Report any time left unattributed. Investigate write initiation as a cause of the reference breach only if those traces implicate it. Storage and recovery maintainers will investigate the Windows watch failure and deferred reload separately in [#818](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/818).

Pair untouched gates with separate diagnostic captures. Test whether G1 remark pauses fall inside the delivery intervals of early ordinary moves, especially revisions 110–170. Compare with within-budget requests that also span remarks. Collect traces with worker CPU and runnable/off-CPU intervals, GC and safepoints, encoded byte counts, callback thread and timing, and correlation across publication retries. Compare matched ordinary moves, including the half transition, with and without pauses. A concentration of excess **on-CPU** work inside a specific send or encoding step on repeat breaches would justify a targeted fix. Long elapsed gaps while the worker is off CPU call for a scheduling investigation. A fix should pass all four groups on repeated untouched runs with every revision received by all five sockets, zero repairs and no regression in the other gate rows.

## Reproduce and audit

1. Use the [reference setup](engine-performance-baseline.md#reference-and-procedure) and run `tools/diagnostics/storage-gate/run.sh` serially at least three times on one clean revision. Retain the ignored evidence directories, including failures. Record wall time, tool versions and competing host activity. Save the original `summary.md` before running `node tools/diagnostics/storage-gate/report.mjs DIR` again. Compare the summaries and preserve the exit status and verdict, including any unrelated holds.
2. To reproduce the Windows variant, export the named source with `git archive`, install browser dependencies and sync the assets, then precompile with `mvn -B -pl ffb-server -am test-compile`. Use the same Maven test selector, environment, JVM options, playback and report steps as [run.sh](../../tools/diagnostics/storage-gate/run.sh) with native Windows paths. Replace only the database provisioning with the official 11.8.9 x64 archive verified against its SHA-256 list. Run `mariadb-install-db` with a fresh private data directory and random root password, start `mariadbd --no-defaults` bound to 127.0.0.1 on a free port with `--max-allowed-packet=256M`, create `ffb_envelope_test`, and shut down after each gate. Keep credentials out of published output.
3. This restricted Windows worker needed local tooling accommodations. It disabled JVM shared performance memory, loaded the project's Mockito 5.23.0 as a startup agent and used Node's preserve-symlinks options. A temporary build helper substituted absolute normalized paths for real-path lookups in javac file handling, the ZIP file system provider and ClassGraph because parent-directory traversal failed. There were no edits to application classes, the harness or the report for controls. Keep these accommodations consistent across comparisons here. They are unnecessary on the reference setup.
4. Use the following independent check with each capture directory. A failed assertion means the evidence needs inspection. Each result is the group size, median, p99, maximum and count above budget. The [workload](../../ffb-server/src/test/java/com/fumbbl/ffb/server/match/StorageAcceptanceWorkload.java#L206) checks the acting reply and record, the peer's offer and record, and each spectator's revision before advancing. A receipt fallback or delayed publication increments the repair count. The subsequent intentional outside-tail playback repair is a separate test.

```sh
python3 - "$DIR" <<'PY'
import json, math, pathlib, re, sys

p = pathlib.Path(sys.argv[1])
def read(name):
    return (p / name).read_text(encoding='utf-8')

w = json.loads(read('workload.json'))
last = w['fiveRecipientRevisions']
assert read('java.exit').strip() == read('browser.exit').strip() == '0'
assert w['completed'] and w['longCompleted'] and w['cadenceErrors'] == 0
assert w['rows'] == last + 1 and w['receiptRows'] == last
assert w['repairedDeliveries'] == 0 and w['spectatorChanges'] == 3
assert w['spectatorChangeFrames'] == [last] * 3
browser = json.loads(read('browser.json'))
assert w['bothCoachesRead'] and browser['revision'] == last and browser['repaired']
rows = [json.loads(line.split(' ', 1)[1]) for line in read('run.log').splitlines()
        if line.startswith('FFB_BROWSER_TIMING ')]
moves = [r for r in rows if re.fullmatch(r'(early|late)-move-[0-9]+', r['requestId'])]
assert len(moves) == last and moves[-1]['requestId'] == f'late-move-{last}'
assert all(r['requestId'].endswith(f'-move-{i}') for i, r in enumerate(moves, 1))
halves = [r['requestId'].split('-')[0] for r in moves]
assert halves == sorted(halves)
for stage in ('early', 'late'):
    terminal = [r['requestId'] for r in rows
                if re.fullmatch(stage + '-terminal-[0-9]+', r['requestId'])]
    # The final move is itself one of the 100 late full-time samples.
    assert len(set(terminal)) == len(terminal) == (100 if stage == 'early' else 99)
    for kind in ('ordinary', 'keyframe'):
        v = sorted(r['liveDeliveryMs'] for i, r in enumerate(moves[:-1], 1)
                   if r['requestId'].startswith(stage) and (i % 32 == 0) == (kind == 'keyframe'))
        n = len(v)
        assert n and all(math.isfinite(t) and t > 0 for t in v)
        tail = v[math.ceil(.99 * n) - 1]
        label = f'{stage} {kind} projection and delivery p99'
        line, = [s for s in read('summary.md').splitlines() if s.startswith('| ' + label)]
        assert f'(n={n})' in line and ('PASS' in line) == (tail <= 5)
        assert abs(float(line.split('|')[2].split()[0]) - tail) <= .0050001
        print(stage, kind, n, v[(n-1)//2], tail, v[-1], sum(t > 5 for t in v))
PY
```

### Checking the reference pause counts

For original WSL captures on Linux storage, insert this block before the closing `PY` above. Use the original GC file because copying it can change its timestamps. Each row counts requests with at least one overlapping remark in the estimated window.

```python
# Optional WSL check using GNU stat and the stock G1 log
import datetime, subprocess
gc = p / 'gc.log'
created = subprocess.check_output(['stat', '-c', '%w', str(gc)], text=True).strip()
birth = datetime.datetime.fromisoformat(created).timestamp() * 1000
log = read('gc.log')
last_uptime = float(log.splitlines()[-1].split('s]')[0][1:]) * 1000
remarks = [(float(t) * 1000, float(d)) for t, d in re.findall(
    r'^\[([\d.]+)s\].*Pause Remark .*? ([\d.]+)ms$', log, re.M)]
early = [r for i, r in enumerate(moves[:-1], 1)
         if r['requestId'].startswith('early-') and i % 32]
for origin in (birth, gc.stat().st_mtime * 1000 - last_uptime):
    for pad in (0, 20):
        def intersects(r):
            return any(origin + end >= r['serverStartUtcMs'] - pad and
                       origin + end - duration <= r['serverEndUtcMs'] + pad
                       for end, duration in remarks)
        for slow in (True, False):
            group = [r for r in early if (r['liveDeliveryMs'] > 5) == slow]
            print('pad', pad, 'over budget', slow, sum(map(intersects, group)), '/', len(group))
```

### Repeating the diagnostic separately

Use a second copy of the same sources. Keep the workload, heap, timer boundaries, gate and database settings. The temporary probe used these points in the server's `local` package. Recompile before measuring.

1. In `BrowserRequestTiming`, record the existing queued, started and finished nanosecond readings for worker tasks, including uncorrelated controls. For move requests reserve 64 pairs of label and nanosecond timestamp on request selection. Copy the existing outermost `LIVE_DELIVERY` start and end readings from `span` and append the intervening marks below using `System.nanoTime()`. Write the array with the request timing after the final handling reading. Use only operation labels, synthetic request sequence and timings.
2. In [sendCoachChange](../../ffb-server/src/main/java/com/fumbbl/ffb/server/local/ActiveMatchPublisher.java#L267) mark completion of public record lookup, patch and offer creation, encoding including byte check, entry to the reply callback, return from admission, return from the optional predecessor send and keyframe bookkeeping. The correlated coach is first. Apply the same marks to the peer. Their `LiveMatchTranscript` [shares the public record](../../ffb-server/src/main/java/com/fumbbl/ffb/server/local/LiveMatchTranscript.java#L51).
3. In [publish](../../ffb-server/src/main/java/com/fumbbl/ffb/server/local/ActiveMatchPublisher.java#L379) mark completion of shared view projection, the spectator reservation including view serialization, and the remaining reservation including `transcript.retainedCharacters()`. Within each spectator interval mark return from `spectator.change`, the role recheck, `send` and bookkeeping. Number spectators in delivery order. The [frame cache](../../ffb-server/src/main/java/com/fumbbl/ffb/server/local/ActiveMatchPublisher.java#L476) allows subsequent calls to reuse the first frame.
4. In T2 only, mark either side of the immediate `write(next)` in `BrowserMatchDelivery.sendWithOptionalPredecessor` while a live interval is open. Count a queued send with an existing write separately. After the gate, read `OCTET_LENGTH(record_json)` by revision for the long match in `compact_record` before destroying the database.
5. Keep the normal GC log. Add `-Xlog:gc,gc+start,safepoint:file=DETAIL:timenanos,uptimenanos,level,tags` using a separate file. Check the difference between the first two decorations against `System.nanoTime()` bracketing `RuntimeMXBean.getUptime()` on each move, in common units. Subtract that clock offset to place queue entries, handling and marks on JVM uptime. Compare GC start and end lines by GC number. Check safepoint totals separately. Intersect each pause with each live interval, never with just the enclosing request to infer delivery overlap.
6. In each interval take successive differences up to each named mark, and count the remainder to its end as unattributed. Require exactly two coach, three spectator and two shared intervals, monotonic stamps inside handling and agreement with `liveDeliveryMs` to the nanosecond. Check the worker timeline for other executions and queued requests. Keep raw traces, payloads and logs local under ignored `.tools/`.
