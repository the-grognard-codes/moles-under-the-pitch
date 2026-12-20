# Live delivery investigation outcome

[Issue #813](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/813) · [Parent #550](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/550) · [Baseline #793](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/793) · [PR #810](https://github.com/the-grognard-codes/moles-under-the-pitch/pull/810) · [Investigation and reproduction](live-delivery-latency.md)

**Keep the 5 ms target. Measure when G1 remark pauses occur before tuning delivery.**

One of three quiet WSL2 runs repeated the early ordinary breach. L2 reached
5.52 ms p99, close to run C’s 5.33 ms. Both runs had exactly five slow
moves. All ten requests coincided with a G1 remark pause, as did ten
within-budget early ordinary requests across the same two runs. The stock
logs cannot locate those pauses within individual delivery operations.
Three of six separate Windows controls missed at least one delivery budget.

| Acceptance question | Result |
| --- | --- |
| Did run C recur under comparable conditions? | Yes. [Three quiet gates](live-delivery-latency.md#quiet-reference-runs) on clean `35436db8` gave PASS, HOLD, PASS. Only L2’s early ordinary delivery row missed. |
| What took time? | [Two independent traces](live-delivery-latency.md#separate-diagnostic-runs) locate the largest share of slow delivery time in connection sends. T2 places 190.31 of 194.76 ms of slow send time inside the call initiating a write. Allocation, scheduling and inline transport work remain unresolved. |
| Did all recipients receive the revision? | Both coaches and three spectators advanced without reload through 2,673 WSL revisions, 5,089 Windows control revisions and 1,732 diagnostic revisions. An incomplete trace attempt and a base rerun with a deferred reload are disclosed separately. One successful diagnostic request lacks the peer and spectator timing intervals. |
| Do pauses or the worker queue explain it? | [Worker comparisons](live-delivery-latency.md#worker-and-queue) and the [aligned timeline](live-delivery-latency.md#admission-or-write) show some GC pauses inside slow operations and many slow deliveries without GC. Queue wait preceded handling. |
| Who follows up? | [Live-sync and storage maintainers](live-delivery-latency.md#decision-and-verification) should pair clean and traced reference runs with thread scheduling, frame sizes and write callbacks before choosing a fix. |

The [#550 map](game-engine-review-adr.md#scope-and-deliverables) and
[#793 baseline](engine-performance-baseline.md#sustained-evidence-and-limits)
link the investigation.
There is no change to the runtime, data formats, UI, budgets, gate, CI or
public release history. The investigation excludes hosted load, the sustained
soak, replay benchmarking and training.

## Reference verification

All 12 delivery groups matched independently recomputed nearest ranks.
The three regenerated gate summaries matched the originals byte for byte.
Each capture passed workload, terminal count, receipt, frame and playback
checks. The diagnostic runs remain separate from the reference verdict.

### Delivery checks

The documentation was applied to `36216074e` after #807 changed publication.
All latency values above refer to earlier revisions. On that delivery base
in WSL2, `mvn -B clean install` passed in 10 min 27 s. Maven reported 1,224
tests with 13 opt-in skips and zero failures or errors. All seven recovery
scenarios passed. All seven storage restore reporter tests passed as well.

Browser units (678), site units (13), site checks, BB2025 source checks,
asset verification, Firebase environment checks, both Hosting builds and
their artifact checks passed. The asset fixture initially failed to link
across filesystems. Setting `TMPDIR` under the checkout allowed the stock
hard-link check to pass. The Static delivery gate passed.

All 13 hosted and 76 interaction suites passed with complete coverage.
The site browser command reached a suite that expected system Chrome.
The interaction shards used the Playwright executable override. During
parallel execution the playback test tried to pause the clock in the past.
The full fourth shard passed in isolation with Chrome Headless Shell.

## Windows worker verification

- Independent nearest-rank calculations agreed with every delivery group
  in the six controls and two complete traces. All 32 write and worker
  groups were also checked against the gate. The audit checked contiguous
  moves, final-action exclusion, terminal repetitions, recipient counts,
  repairs and playback. The inline audit passed a boundary case and rejected
  17 malformed or inconsistent inputs. Separate interval checks exercised
  order, coverage, totals, partial overlap and gaps. Regenerating the stock
  reports reproduced all nine completed summaries byte for byte, including
  the run with a deferred reload.
- The stock gate ran Chromium playback, Game Log and outside-tail recovery at
  1280 × 660 and 390 × 844. Capture directories, temporary probes and local
  tooling remain outside the change under ignored `.tools/`.
- The browser unit suite passed all 675 tests. Site checks and all 13 site
  unit tests passed. BB2025 source validation, the 595-file browser asset
  comparison, Firebase environment checks and both development and production
  Hosting assembly and verification passed.
- The first site browser run failed a support-page focus assertion. That case
  passed on the clean base and on retry. All 13 hosted suites and all 76
  interaction suites passed across the four interaction shards. The browser
  coverage check confirmed the full inventory.
- Windows denied hard links in the asset fixture on both the checkout and
  the clean base. The stock static gate reflected that failure. With a local
  copy fallback for fixtures, the asset checks and static gate passed.
  Hosting assembly also used a local directory copy fallback. The storage
  restore reporter passed six of seven cases on both trees. Windows denied
  creation of the symbolic link for the seventh case.
- All ten database contract suites passed separately on fresh loopback
  MariaDB schemas (75 cases). This includes the three V2 runtime recovery
  cases. The compact store suite needed the Windows JVM workaround in
  child processes and a retry after local socket contention. The opt-in
  Chromium viewer-expiry test passed. The optional preview-copy workload
  failed on both trees when `BogrukEngineFixture.recordedDecision` read
  an empty action array at line 152.

The full Windows Maven run failed three recovery scenarios with child-JVM
access errors on both trees. All seven scenarios passed on a focused retry
with the worker’s JVM workaround. An optional inspection of an adapted
synthetic checkpoint failed on both trees with missing continuation and
game-log paths. The worker timed out during a later clean build.
