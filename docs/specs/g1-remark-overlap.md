# G1 remarks during five-recipient delivery

[Issue #817](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/817) · [Engine review #550](game-engine-review-adr.md) · [Prior investigation #813](live-delivery-latency.md) · [Outcome](g1-remark-overlap-outcome.md)

**Remarks overlapped delivery on three of four slow traced moves.**
One clean control breached the 5 ms p99 budget. Its timestamps cannot
establish the cause of that breach. [See the operation breakdown](#where-the-pauses-landed).

## Reference series

On 20 December 2026 the reference Ryzen 7 5700X ran Ubuntu on WSL2
(16 logical processors, 20,001 MiB visible, Linux storage). Both series
used `8b94e45c99d6e273719945893774753a8eda7c23`, Temurin 21.0.11+10,
Maven 3.9.9, Node 26.7.0 and Chromium 151.0.7922.34. Each invocation of the
[storage gate](../../tools/diagnostics/storage-gate/run.sh) started a fresh
Compose MariaDB 11.8.9 and a new G1 JVM with a 768 MiB maximum heap.
Three clean controls ran serially before the separate instrumented checkout.
Pairs share a base and workload. Match length, decisions and GC timing can vary.

The [ADR 0014](../adr/0014-match-state-records-and-live-sync.md#budgets)
limit is 5 ms p99 per group. Each cell gives **count / median / p99 / maximum /
count above 5 ms**, in milliseconds. The gate excludes the terminal action,
classifies by half before the decision and treats multiples of 32 as keyframes.
For each ordinary group the fifth slowest decides the verdict. For keyframes
the maximum decides. HOLD covers the whole gate.

### Untouched controls

| Run and capture | Gate | Final revision | Early ordinary | Early keyframe | Late ordinary | Late keyframe |
| --- | --- | ---: | --- | --- | --- | --- |
| C1 k33vRHAK | HOLD | 892 | 438 / 0.853 / 3.821 / 6.904 / 1 | 14 / 0.816 / 1.369 / 1.369 / 0 | 426 / 0.667 / 1.109 / 1.306 / 0 | 13 / 0.622 / 0.830 / 0.830 / 0 |
| C2 nWHaI2lO | HOLD | 891 | 429 / 0.866 / **5.825** / 7.561 / 5 | 13 / 0.892 / 1.383 / 1.383 / 0 | 434 / 0.661 / 0.992 / 1.178 / 0 | 14 / 0.694 / 0.910 / 0.910 / 0 |
| C3 s8vP4kgL | PASS | 841 | 438 / 0.799 / 3.125 / 4.122 / 0 | 14 / 0.909 / 1.482 / 1.482 / 0 | 376 / 0.596 / 1.341 / 2.972 / 0 | 12 / 0.540 / 0.731 / 0.731 / 0 |

Controls took 126, 113 and 107 seconds including Compose. Five-second
guest CPU use before launch was 0.14%, 0.36% and 0.09%. No other Java
processes or running containers appeared at preflight. This describes the
guest only. A Windows CPU reading during C2 was 30% including the workload.
All 2,624 revisions reached both coaches and all three spectators with
zero deferred reloads. Each spectator's frame count matched the final revision.
All three Chromium playback checks passed.

C1 missed write and worker budgets for both early groups and late ordinary
moves. Its only slow delivery was revision 130. C2 failed only early ordinary
delivery. Revisions 98, 102, 151, 177 and 186 exceeded 5 ms. Restricting
the search to 110–170 would have missed four of the five.
The last early moves (452, 442, 452) took 4.268, 4.122 and 4.122 ms.

The [whole-request screen](live-delivery-latency.md#checking-the-reference-pause-counts)
found remarks during 1/1 slow and 1/437 within-budget early ordinary moves
in C1 and 5/5 and 12/424 in C2. C3 had one match among 438 within budget.
Counts held with either clock estimate and with 20 ms padding.
This uses millisecond UTC timestamps and
estimated JVM origins. It cannot locate a pause within delivery.

### Diagnostic method

Repeat the [temporary probe](live-delivery-latency.md#repeating-the-diagnostic-separately)
in a second checkout. Capture each worker task's queue, start and finish,
publication retry entry, the existing outermost live timer readings and
successive operation marks. Sample current thread CPU at each mark.
Include admitted mandatory and optional UTF-8 byte counts, bracket the
immediate write and its sink call, and correlate successful callback entry
with write initiation by monotonic timestamp and thread. Flush callback
records at JVM shutdown. Keep all traces local.

On this Linux JVM the unified log's `timenanos` and `System.nanoTime()`
use the monotonic clock. Match GC start and completion by GC number.
Compare `timenanos − uptimenanos` throughout the log and check the elapsed
interval against the printed pause duration. Estimate safepoint windows by
subtracting Total from the completion timestamp. Total includes time reaching
the safepoint. Logging latency and time to stop individual threads limit
precision. CPU samples follow the elapsed timestamps and include probe work.

For each interval [a,b) and pause [s,e), count
`max(0, min(b,e) − max(a,s))` nanoseconds. Sum over disjoint intervals.
Keep handling, coach offer, publication, GC, safepoints and nested writes
separate. For example, [2,9) covers five units of [1,4) and [6,10)
combined. The gap contributes nothing. Tests also covered touching endpoints,
containment, multiple pauses and zero length.

### Instrumented diagnostics

| Run and capture | Gate | Final revision | Early ordinary | Early keyframe | Late ordinary | Late keyframe |
| --- | --- | ---: | --- | --- | --- | --- |
| T1 Pr3CfYiA | PASS | 892 | 437 / 0.976 / 4.096 / 8.892 / 2 | 14 / 0.926 / 1.582 / 1.582 / 0 | 427 / 0.773 / 1.154 / 3.211 / 0 | 13 / 0.763 / 0.984 / 0.984 / 0 |
| T2 Pd1c4mzc | HOLD | 891 | 438 / 1.020 / 4.116 / 4.927 / 0 | 14 / 1.008 / 2.032 / 2.032 / 0 | 425 / 0.914 / 1.391 / 3.902 / 0 | 13 / 0.821 / 1.203 / 1.203 / 0 |
| T3 hK4YuUv5 | PASS | 892 | 438 / 0.866 / 4.067 / 7.103 / 2 | 14 / 0.802 / 3.585 / 3.585 / 0 | 426 / 0.668 / 1.067 / 3.391 / 0 | 13 / 0.683 / 0.804 / 0.804 / 0 |

T1–T3 took 116, 131 and 107 seconds. Five-second preflight CPU use
(excluding idle and I/O wait) was 0.07%, 1.10% and 0.10% with no other
Java processes or running containers. T2 failed late ordinary and late
keyframe write and worker checks. All 2,675 revisions reached both coaches
and each spectator, with matching frame counts, no deferred reloads and
three successful Chromium playbacks.

## Where the pauses landed

[Selected timelines](g1-remark-timelines.md) give both elapsed time and
remark overlap for all seven intervals on every slow move, every remark
during move handling, the same revisions in other runs, typical moves and
half transitions. All four slow moves were early ordinary. Of 1,313 early
ordinary moves, remarks overlapped handling on 3/4 slow and 4/1,309
within budget. They overlapped delivery on 3/4 and 0/1,309 respectively.
No remark touched the peer, reservation or any spectator in any group.

| Move | Live ms | Pause window in ms from worker entry | Location | Live ms less overlapping GC |
| --- | ---: | --- | --- | ---: |
| T1 117 | 8.892 | 49.735–55.485 | Remark inside shared projection (49.592–55.757) | 3.142 |
| T1 124 | 6.763 | 39.577–43.894 | Remark inside acting coach's send | 2.446 |
| T3 15 | 5.578 | 51.834–54.739 | Young collection during acting coach's encoding and byte check | 2.674 |
| T3 123 | 7.103 | 40.401–45.618 | Remark between encoding and reply callback entry for acting coach | 1.886 |

Subtracting overlap is a sensitivity check. It does not predict performance
without GC. In T2, revision 115's remark ended at 33.404 ms, before delivery
began at 76.533 ms. At 121 and 129 the remarks fit between reservation and
peer delivery. The same happened at T3 revision 130. These four pauses
lasted 5.029–6.362 ms while delivery took only 1.867–2.890 ms.
No slow move had another task queued during handling. Queue waits were
0.060–0.129 ms on slow moves. T2 revision 129 waited 5.914 ms before
handling and still delivered in 2.890 ms.

**Write initiation.** At T1 revision 124 the five outer writes took
5.274 ms but used 0.796 ms of worker CPU. Of 5.242 ms inside the sink,
4.317 ms coincided with the remark. The first callback entered 39.443 ms
after worker entry, before the pause. The nested write began at 43.999 ms,
after it. The pause occurred while processing the inline callback.
T2 and T3 delivered revision 124 in 1.028 and 0.929 ms with similar
total bytes (28,442 versus 28,689). The three other slow moves spent
0.590–1.473 ms in writes. No single write operation explains the tail.

Each traced nonterminal move had five outer writes and two nested coach
writes. All 13,360 outer callbacks entered on the sending thread before
return. All 5,344 nested callbacks also ran on that thread but entered after
the nested write returned. These observations do not establish client receipt
time. The last early moves carried 117,339–118,059 bytes compared with
roughly 30,000 at the overall median. They took 3.696–4.467 ms with no
remark overlap.

## Uncertainty and decision

The monotonic clock offset varied by at most 151 ns within a run.
The largest difference between log endpoints and printed GC duration was
0.045 ms. Expanding or shrinking each remark by 0.100 ms per endpoint
left the early ordinary p99s after subtracting overlap at 3.473, 4.116
and 3.728 ms. This perturbation is a sensitivity test, not an error bound.
The seven disjoint intervals reproduced the stock elapsed field to the
nanosecond on all 2,672 nonterminal moves. No handling intervals overlapped
among 4,966, 4,978 and 4,958 tasks respectively. No publication retry ran.

Early ordinary medians rose by 0.123, 0.155 and 0.067 ms across corresponding
control and trace runs. Logging, allocations, CPU samples and callbacks
perturb execution. Run variability prevents isolating that overhead.
On the four slow moves elapsed delivery exceeded measured worker CPU by
3.126–6.428 ms. Safepoints account for similar durations. Boundary sampling
can give CPU slightly above elapsed time on short operations. Kernel scheduler
events were unavailable to the unprivileged WSL user, so the residual cannot
be split into descheduling, blocking and probe cost. Unassigned tails after
the last marks are included in the timelines.

**Keep the budget and defer production tuning.** G1 can push individual
moves over 5 ms at several unrelated points. Only C2 breached p99 and its
stock timestamps cannot show whether delivery contained the pauses.
The three diagnostics passed all delivery groups. Storage and live-sync
maintainers should next capture a recurring breach with a lower-overhead
buffer of just the seven timer pairs and GC timestamps, alongside untouched
controls. Add scheduler switch and wakeup events on the reference host
with tracing access if unexplained off-CPU time remains. Look for repeat
on-CPU cost at the same operation after separating pauses before selecting
a fix.
