# Live delivery investigation outcome

[Issue #813](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/813) · [Parent #550](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/550) · [Baseline #793](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/793) · [PR #810](https://github.com/the-grognard-codes/moles-under-the-pitch/pull/810) · [Investigation and reproduction](live-delivery-latency.md)

**Keep the 5 ms target. Measure when G1 remark pauses occur before tuning delivery.**

One of three quiet WSL2 runs repeated the early ordinary breach. L2 reached
5.52 ms p99, close to run C’s 5.33 ms. Each had five early ordinary
moves above 5 ms. All ten requests coincided with a G1 remark pause, as did ten
within-budget early ordinary requests across the same two runs. The stock
logs cannot locate those pauses within individual delivery operations.
Three of six separate Windows controls missed at least one delivery budget.

| Acceptance question | Result |
| --- | --- |
| Did run C recur under comparable conditions? | Yes. [Three quiet gates](live-delivery-latency.md#quiet-reference-runs) on clean `35436db8f` gave PASS, HOLD, PASS. Only L2’s early ordinary delivery row missed. |
| Which operation or recipient took the most time (AC2)? | **Unresolved on quiet WSL2.** The logs give no breakdown by recipient or operation for any of the 11 slow early ordinary moves in C, L1 and L2. |
| Did all recipients receive the revision? | Both coaches and three spectators advanced without reload through 2,673 WSL revisions, 5,089 Windows control revisions and 1,732 diagnostic revisions. An incomplete trace attempt and a base rerun with a deferred reload are disclosed separately. One successful diagnostic request lacks the peer and spectator timing intervals. |
| Did GC or worker activity explain the breach (AC3, FR2)? | **Unresolved on quiet WSL2.** In [C and L2](live-delivery-latency.md#what-happened-in-run-c), remarks coincided with 10/10 slow and 10/858 within-budget early ordinary requests. Queue wait preceded handling. The clock estimates differed by up to 4.01 ms and the logs lack delivery interval timestamps. |
| What did the busy Windows traces show? | Only [T1 and T2](live-delivery-latency.md#separate-diagnostic-runs) align recipient work, GC and worker events. Connection sends took the most time. In [T2](live-delivery-latency.md#admission-or-write), 190.31 of 194.76 ms of slow send time elapsed inside write initiation, and 37 of 43 slow moves had no GC overlap during delivery. These findings cannot explain the WSL2 breach on their own. |
| Who follows up? | [Live-sync and storage maintainers](live-delivery-latency.md#decision-and-verification) should first check G1 remark overlap inside each delivery interval on quiet WSL2 ([#817](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/817)). Storage and recovery maintainers should investigate the Windows watch failure and deferred reload ([#818](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/818)). |

The [#550 map](game-engine-review-adr.md#scope-and-deliverables) and
[#793 baseline](engine-performance-baseline.md#sustained-evidence-and-limits)
link the investigation.
There is no change to the runtime, data formats, UI, budgets, gate, CI or
public release history. The investigation excludes hosted load, the sustained
soak, replay benchmarking and training.

## Reference verification

In the original WSL2 verification, all 12 delivery groups in L1–L3
matched independently recomputed nearest ranks.
The three regenerated gate summaries matched the originals byte for byte.
Each capture passed workload, terminal count, receipt, frame and playback
checks. The diagnostic runs remain separate from the reference verdict.

The [run C comparison](live-delivery-latency.md#what-happened-in-run-c)
uses the published #793 group counts and p99s. The Windows review checkout
lacked capture `yK5MxOYj` and access to WSL2 and Docker. To verify the
correction against the original files, [run the audit](live-delivery-latency.md#reproduce-and-audit)
on that capture. Check `fiveRecipientRevisions` for 893 and compare the
423rd of 427 sorted late ordinary timings with the 0.81 ms p99 in #793
and the original `summary.md` before regenerating it.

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

## Original Windows worker verification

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

## PR #816 verification

Comparing `cbd1dcc4` with `35436db8f` confirmed identical server, common,
diagnostics, browser source and gate playback files. The review checked
the sample totals and breach counts in all 44 published L, W and T groups.
On synthetic data, the audit agreed with the gate on both sides of the
early ordinary cutoff and rejected missing or inconsistent deliveries.
The original captures were unavailable for a fresh percentile calculation.

The Windows Maven clean install completed in two stages, restarting
`ffb-statetest` with eight Surefire forks. The modules reported 1,224 tests,
13 skips and no failures or errors. The standard build hit the same path
access errors on the PR and base. The retry used the investigation's
[Windows build settings](live-delivery-latency.md#reproduce-and-audit).
All seven recovery scenarios and the separate viewer-expiry test passed.

All 678 browser units, 13 site units, 13 hosted suites and
76 interaction suites passed, including playback and recovery. Shard 4
needed a checkout-local cadence evidence directory. Browser coverage,
Static delivery and both Hosting artifacts passed with the local copy
fallbacks described above. The restore reporter's directory link failed
on both the PR and base. Its malformed-input checks passed on direct invocation.

## Tracked follow-ups

| Investigation | Owner | Evidence needed |
| --- | --- | --- |
| [#817](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/817) Quiet WSL2 reference traces | Storage and live-sync maintainers | Pair untouched gates with separate traces. Compare G1 remark overlap for both coaches, three spectators and both shared intervals on slow and typical moves. Check queue wait, scheduling, frame sizes and write callbacks. |
| [#818](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/818) Windows storage-gate anomalies and [#857](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/857) capture | Storage and live-sync maintainers | [Controlled cases](windows-storage-recovery-outcome.md) distinguish the full-time WATCH failure, a post-commit receipt and a delayed notice. Use the [no-delay procedure](windows-storage-recovery.md#repeat-the-capture) for spontaneous attribution. The historical causes remain unknown. |

## Other proposed follow-up issues

These checks are outside #813. The first two also appear in the
[injury report verification](injury-report-order-outcome.md). During review,
the preview-copy workload failed again at the same line on both the PR
and its base `36216074e`. The playback failure was observed during the
parallel WSL2 run and cleared on the isolated retry.

| Proposed issue | Suggested owner | How to verify |
| --- | --- | --- |
| Handle the empty action list in the preview-copy workload | Engine test maintainers | Run `PreviewCopyWorkloadTest` with `PREVIEW_COPY_WORKLOAD=true`. Reproduce the empty list in `BogrukEngineFixture.recordedDecision` and verify the workload reaches both measurement points and full time. |
| Check the synthetic checkpoint against the recovery inspection contract | Storage and recovery maintainers | Compare `RecoveryArtifactInspectionTest` on the adapted fixture and a retained checkpoint. Determine which should include continuation and game-log paths before changing either the fixture or the assertion. |
| Reproduce the playback clock failure under parallel load | Browser playback maintainers | Compare interaction shard 4 alone and alongside the other three shards. Record the page clock and requested pause time, then verify repeated parallel runs never request a pause in the past. |
