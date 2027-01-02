# Native Ubuntu performance baseline

[Issue #878](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/878) · [Runner instructions](engine-performance-runner-outcome.md) · [ADR 0015](../adr/0015-engine-separation.md#baselines-and-run-conditions) · [Results of every run](engine-ubuntu-baseline-results.json)

| Question | Answer |
| --- | --- |
| Is the native Ubuntu baseline usable? | Yes. `dbe384101` compared with itself gave no false alarm and no budget miss, and every targeted slowdown was detected. |
| Did #825 slow anything down? | **No repeated regression.** Cold restore finished 8 of 10 pairs, which the maintainer [accepted](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/878#issuecomment-8208205837). |
| Did #827 slow anything down? | **No repeated regression.** All 10 pairs finished in every workload. |
| What are the native limits? | [The tables below](#limits), from the same formula as WSL2. |

The maintainer accepted the three sessions as the baseline on 2026-12-30 and
chose the WSL2 formula for the limits. Merging this report approves the numbers.
They apply only to the host below. No ADR 0006 or ADR 0014 budget changes.

## Host and method

- **Host:** Ryzen 7 5700X with 16 logical processors, 30,988 MiB, Ubuntu
  26.04.1 LTS, kernel 7.0.0-56-generic, ext4. Database storage stayed on the
  same NVMe drive.
- **Toolchain:** Temurin 21.0.11+10, Maven 3.9.9, Node 26.7.0, Chromium
  151.0.7922.34, Compose 5.8.1 and MariaDB 11.8.9.
- **Background load:** the dispatcher, file sync and all other containers were
  off. The one-minute load average was 0.06 before the first session.
- **Runner:** `da14f739a` for every session.
- **Plan:** [recorded before the first run](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/878#issuecomment-8201215926).
  Ten alternating pairs per workload. An operation is slower when the candidate
  is more than 10% slower in at least 9 of 10 pairs. The accepted false-alarm
  rate is 5% for a whole comparison.

| Session | Base | Candidate | Started (UTC) |
| --- | --- | --- | --- |
| 1, baseline | `dbe384101` | `dbe384101` | 2026-12-29 22:00 |
| 2, #825 | `dbe384101` | `1587e31a3` | 2026-12-30 00:41 |
| 3, #827 | `5a0326346` | `4325e189f` | 2026-12-30 02:48 |

Behavior matched on both sides of every session: replay reproduced the recorded
corpus, and training and team operations gave identical fingerprints. The runner
reported INCONCLUSIVE for all three because it had no built-in native limits
at the time.

In the tables, **†** marks a percentile that rests on one or two observations
in each run. It can warn but never hold a change.

## Limits

**Formula:** `worst + (worst − best)`, rounded up. For training, where higher is
better, it is `worst − (best − worst)`, rounded down. This is the formula used
for the [WSL2 limits](engine-performance-runner-outcome.md#archived-wsl2-limits-and-results),
with two adjustments:

- **More runs.** WSL2 used three. These use every base-version run from the three
  sessions, and both sides of session 1: 40 for replay and storage (except
  [early concession](#early-concession)), 38 for cold
  restore and 30 for team operations and training. Limits from only the first
  three runs would have flagged many clean results.
- **Finer rounding.** Team operations and timings under 1 ms round to 0.001 ms.
  Everything else rounds to 0.1, as before.

**How to use them:**

1. The paired rule still decides whether a change is slower than its base. The
   limits also catch slow drift across many merges.
2. One run outside a limit is a warning. Repeat the workload in a separate
   session with a fresh base.
3. If only the candidate is outside again, hold and investigate it. If the base
   is outside too, investigate the drift before blaming the change.
4. The absolute budgets always apply separately.

**Original baseline check.** All 732 candidate results from sessions 2 and 3
stayed within the original limits. Those runs shared sessions with the
calibration runs, so a later session is a stronger test. Every targeted
slowdown run fell outside its original limit, including all 20 for the team
catalog, which WSL2 missed. The team checks used pooled timings and the
original 0.028 ms catalog limit.

### Replay

| Operation | Unit | Median | Worst | Limit | WSL2 limit |
| --- | --- | ---: | ---: | ---: | ---: |
| elapsed | s | 11 | 11.28 | **11.8** | 14.5 |
| activationP50 † | ms | 8.316 | 9.891 | **12.3** | 10.4 |
| decisionP50 | ms | 0.4812 | 0.49 | **0.51** | 0.7 |
| stepP50 | ms | 1.185 | 1.23 | **1.4** | 1.5 |
| offerP50 | ms | 0.2752 | 0.2852 | **0.304** | 0.4 |
| recordEncodeP50 | ms | 0.1418 | 0.1591 | **0.186** | 0.3 |
| checkpointWriteP50 | ms | 1.057 | 1.091 | **1.2** | 1.3 |
| recordDecodeP50 | ms | 0.05657 | 0.06317 | **0.074** | 0.1 |
| restoreP50 † | ms | 5.299 | 7.355 | **9.8** | 12.7 |

### Storage and delivery

| Operation | Unit | Median | Worst | Limit | WSL2 limit |
| --- | --- | ---: | ---: | ---: | ---: |
| liveOfferP50 | ms | 7.409 | 7.816 | **9.6** | 11 |
| sessionApplicationP50 | ms | 8.13 | 8.745 | **10.8** | 12 |
| earlyKeyframeWorkerP90 † | ms | 26.48 | 32.7 | **43** | 67.1 |
| earlyKeyframeDeliveryP90 † | ms | 0.8873 | 1.13 | **1.564** | 2 |
| lateKeyframeWorkerP90 † | ms | 21.15 | 27.36 | **37.6** | 51.8 |
| lateKeyframeDeliveryP90 † | ms | 0.5612 | 0.6659 | **0.865** | 0.9 |
| earlyRestoreLoadWorkerP90 † | ms | 22.72 | 27.65 | **34.4** | 48.6 |
| lateHistoryWorkerP90 † | ms | 10.24 | 11.35 | **13.1** | 27.9 |
| earlyOrdinaryWriteP99 | ms | 6.964 | 7.653 | **9.2** | 18.1 |
| earlyKeyframeWriteP99 † | ms | 5.833 | 7.166 | **9.8** | 14 |
| lateOrdinaryWriteP99 | ms | 4.833 | 5.838 | **7.3** | 16.2 |
| lateKeyframeWriteP99 † | ms | 4.608 | 6.435 | **9** | 18.6 |
| earlyOrdinaryWorkerP99 | ms | 36.45 | 40.86 | **49.2** | 89.4 |
| lateOrdinaryWorkerP99 | ms | 28.96 | 32.27 | **38.5** | 60.9 |
| earlyOrdinaryDeliveryP99 | ms | 1.53 | 2.375 | **3.5** | 4.7 |
| lateOrdinaryDeliveryP99 | ms | 0.7942 | 1.211 | **1.759** | 1.5 |
| earlyFullTimeWorkerP99 † | ms | 18.96 | 20.26 | **22.2** | 37.5 |
| lateFullTimeWorkerP99 † | ms | 16.5 | 18.41 | **21.6** | 44.9 |
| otherMatchWorkerP99 | ms | 4.622 | 6.659 | **9.3** | 10.8 |

#### Early concession

In all six pairs from the [first comparison](https://github.com/the-grognard-codes/moles-under-the-pitch/pull/909#issuecomment-8298132606)
and the [repeat](https://github.com/the-grognard-codes/moles-under-the-pitch/pull/909#issuecomment-8299727940)
of PR #909, early concession worker time rose from about 13 ms to about 19 ms.
Checking stored match history before concession likely explains the increase,
though it has yet to be profiled. The maintainer accepted the increase on
2027-01-02. Merging the PR for #914 approves the new warning-only limit.

The original 40 runs gave a median of 13.254775 ms, a worst time of 13.998612 ms
and a limit of 15.8 ms. The new limit uses just six PR runs recorded under
`earlyConcessionCalibration`. Rounding up to 0.1 ms gives
`20.257523 + (20.257523 − 18.354796) = 22.160250` → **22.2 ms**.
The new limit would still flag the fastest historical run with the injected
10 ms delay (23.56 ms).

### Cold restore

| Operation | Unit | Median | Worst | Limit | WSL2 limit |
| --- | --- | ---: | ---: | ---: | ---: |
| earlyNativeRestoreP99 † | ms | 10.18 | 16.27 | **23.8** | 18.7 |
| lateNativeRestoreP99 † | ms | 7.344 | 8.372 | **9.8** | 25.8 |
| earlyColdWorkerP90 | ms | 22.37 | 23.58 | **26.7** | 41.3 |
| lateColdWorkerP90 | ms | 19.41 | 20.64 | **23.4** | 39.2 |

### Team operations

[#891](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/891)
recalculates the same 30 runs from the saved samples. The pooled 120th
sample sat at the boundary between Human and Orc catalogs. One unusually
slow Human call could push it into the Orc group, while a sustained Orc
slowdown could go unnoticed. Each operation now averages the four scenario
medians, giving both catalogs equal weight.

The [results](engine-ubuntu-baseline-results.json) record both sides of
session 1 and the base of session 3 under `teamCalibration`. The same
worst plus range rule applies, rounded up to 0.001 ms. Merging the #891
change approves these limits.

In the 119 desktop runs without an injected slowdown reported in #891,
all seven operations stayed within their revised limits. Across three
sessions of 10 pairs each, the paired rule detected the injected slowdowns
for all seven operations.

| Operation | Unit | Median | Worst | Limit | WSL2 limit |
| --- | --- | ---: | ---: | ---: | ---: |
| teams.list.meanOfScenarioMedians | ms | 0.160968 | 0.169548 | **0.181** | none |
| teams.load.meanOfScenarioMedians | ms | 0.065342 | 0.068865 | **0.074** | none |
| teams.edit.meanOfScenarioMedians | ms | 0.164291 | 0.171985 | **0.182** | none |
| teams.validate.meanOfScenarioMedians | ms | 0.039367 | 0.042247 | **0.046** | none |
| teams.catalog.meanOfScenarioMedians | ms | 0.485902 | 0.510534 | **0.551** | none |
| teams.prepare.meanOfScenarioMedians | ms | 0.697149 | 0.731347 | **0.772** | none |
| teams.join.meanOfScenarioMedians | ms | 1.571126 | 1.665085 | **1.772** | none |

#### Original team limits (historical)

The session tables below retain the original pooled timings. Compare them
only with these superseded limits.

| Operation | Unit | Median | Worst | Limit | WSL2 limit |
| --- | --- | ---: | ---: | ---: | ---: |
| teams.list.p50 | ms | 0.1609 | 0.1695 | **0.181** | none |
| teams.load.p50 | ms | 0.0658 | 0.07889 | **0.099** | none |
| teams.edit.p50 | ms | 0.1722 | 0.1801 | **0.191** | none |
| teams.validate.p50 | ms | 0.04072 | 0.04864 | **0.061** | none |
| teams.catalog.p50 | ms | 0.01693 | 0.02014 | **0.028** | none |
| teams.prepare.p50 | ms | 0.7086 | 0.7438 | **0.786** | none |
| teams.join.p50 | ms | 1.588 | 1.683 | **1.794** | none |

### Training

| Operation | Unit | Median | Worst | Limit | WSL2 limit |
| --- | --- | ---: | ---: | ---: | ---: |
| 1/1/1 | matches/min | 7.777 | 7.616 | **7.3** | 6 |
| 1/2/50 | matches/min | 9.841 | 9.587 | **9.1** | 7.6 |
| 2/1/50 | matches/min | 13.07 | 12.72 | **12** | 9.7 |

Three limits are looser than on WSL2 although typical times are faster:
`activationP50`, `lateOrdinaryDeliveryP99` and `earlyNativeRestoreP99`. They vary
widely between identical runs, and about 40 runs show more of that than three did.

## Session 1: baseline

No budget misses in 20 runs. The highest count was 4 of 10 pairs, below the 9
needed. Injected slowdowns were detected in 10 of 10 pairs for every targeted
operation, and the smallest catalog slowdown was 77%. Based on the variation in
this session, the estimated false-alarm chance is well under 1% for a whole
comparison. Each half had at least 138 qualifying cold restores in the compared
runs, and at least 124 including the slowdown checks.

| Operation | Base | Candidate | Median change | Pairs over 10% |
| --- | ---: | ---: | ---: | ---: |
| elapsed | 10.99 (10.82–11.24) | 10.97 (10.9–11.24) | -0.3% | 0 of 10 |
| activationP50 † | 8.005 (7.583–9.01) | 8.442 (7.579–9.784) | +1.3% | 2 of 10 |
| decisionP50 | 0.4815 (0.47–0.4868) | 0.4761 (0.4717–0.4858) | -1.5% | 0 of 10 |
| stepP50 | 1.176 (1.15–1.23) | 1.172 (1.146–1.2) | +0.3% | 0 of 10 |
| offerP50 | 0.2766 (0.268–0.285) | 0.2737 (0.2669–0.2802) | -1.4% | 0 of 10 |
| recordEncodeP50 | 0.141 (0.1327–0.158) | 0.1476 (0.1364–0.157) | +0.0% | 4 of 10 |
| checkpointWriteP50 | 1.052 (1.031–1.076) | 1.051 (1.03–1.073) | -0.2% | 0 of 10 |
| recordDecodeP50 | 0.05853 (0.05307–0.06317) | 0.05443 (0.05326–0.06172) | -5.7% | 2 of 10 |
| restoreP50 † | 5.381 (5.135–5.5) | 5.313 (5.009–5.555) | -2.1% | 0 of 10 |
| liveOfferP50 | 7.238 (6.117–7.528) | 7.16 (6.884–7.689) | -3.4% | 2 of 10 |
| sessionApplicationP50 | 7.939 (6.697–8.357) | 7.824 (7.574–8.426) | -3.8% | 2 of 10 |
| earlyKeyframeWorkerP90 † | 27.3 (23.24–29.29) | 26.21 (23.12–28.51) | -2.2% | 0 of 10 |
| earlyKeyframeDeliveryP90 † | 0.9037 (0.7142–1.13) | 0.8619 (0.7575–1.095) | +0.1% | 2 of 10 |
| lateKeyframeWorkerP90 † | 22.01 (17.21–27.36) | 19.57 (17.26–23.42) | -8.2% | 1 of 10 |
| lateKeyframeDeliveryP90 † | 0.5849 (0.4716–0.6659) | 0.5446 (0.4675–0.596) | -8.2% | 2 of 10 |
| earlyRestoreLoadWorkerP90 † | 22.55 (20.92–24.79) | 23.69 (21.87–24.96) | +4.5% | 3 of 10 |
| lateHistoryWorkerP90 † | 10.26 (9.69–10.77) | 10.41 (9.667–10.99) | +1.8% | 2 of 10 |
| earlyOrdinaryWriteP99 | 6.985 (6.115–7.471) | 6.76 (6.316–7.307) | -0.8% | 1 of 10 |
| earlyKeyframeWriteP99 † | 5.912 (4.669–6.879) | 5.506 (4.597–6.269) | -4.2% | 1 of 10 |
| lateOrdinaryWriteP99 | 4.766 (4.673–5.61) | 4.791 (4.385–5.241) | +1.9% | 0 of 10 |
| lateKeyframeWriteP99 † | 4.853 (3.963–5.538) | 4.539 (4.058–5.543) | +0.6% | 3 of 10 |
| earlyOrdinaryWorkerP99 | 35.6 (32.55–39.55) | 36.8 (34.43–40.86) | +1.6% | 2 of 10 |
| lateOrdinaryWorkerP99 | 29.14 (26.81–32.27) | 28.58 (26.05–29.81) | -0.6% | 0 of 10 |
| earlyOrdinaryDeliveryP99 | 1.476 (1.306–1.672) | 1.549 (1.322–1.767) | +8.9% | 4 of 10 |
| lateOrdinaryDeliveryP99 | 0.7769 (0.6664–1.211) | 0.9163 (0.6971–1.192) | -1.9% | 3 of 10 |
| earlyFullTimeWorkerP99 † | 13.39 (12.28–13.97) | 13.26 (12.49–13.93) | -1.3% | 1 of 10 |
| lateFullTimeWorkerP99 † | 16.7 (15.65–18.03) | 16.69 (15.25–18.08) | -1.3% | 1 of 10 |
| otherMatchWorkerP99 | 4.55 (4.104–5.101) | 4.498 (4.274–6.659) | +1.2% | 2 of 10 |
| earlyNativeRestoreP99 † | 10.54 (9.542–14.4) | 10.06 (9.022–11.85) | -7.0% | 3 of 10 |
| lateNativeRestoreP99 † | 7.44 (7.095–8.054) | 7.372 (7.022–8.293) | -1.1% | 0 of 10 |
| earlyColdWorkerP90 | 22.47 (21.66–22.83) | 22.5 (21.25–23.51) | +0.5% | 0 of 10 |
| lateColdWorkerP90 | 19.41 (19.14–20.28) | 19.3 (17.95–19.93) | -1.9% | 0 of 10 |
| teams.list.p50 | 0.1602 (0.1589–0.1612) | 0.1594 (0.1583–0.1616) | -0.3% | 0 of 10 |
| teams.load.p50 | 0.06356 (0.05946–0.07643) | 0.06132 (0.05898–0.07437) | -3.7% | 2 of 10 |
| teams.edit.p50 | 0.1717 (0.1701–0.173) | 0.1713 (0.1698–0.1729) | -0.1% | 0 of 10 |
| teams.validate.p50 | 0.041 (0.03797–0.04599) | 0.03886 (0.03713–0.04457) | -2.6% | 1 of 10 |
| teams.catalog.p50 | 0.01729 (0.0129–0.01969) | 0.01678 (0.01326–0.01737) | -3.0% | 3 of 10 |
| teams.prepare.p50 | 0.7068 (0.7016–0.7102) | 0.7069 (0.702–0.713) | -0.2% | 0 of 10 |
| teams.join.p50 | 1.582 (1.573–1.596) | 1.585 (1.576–1.598) | +0.2% | 0 of 10 |
| 1/1/1 | 7.817 (7.693–7.894) | 7.756 (7.719–7.848) | +0.8% | 0 of 10 |
| 1/2/50 | 9.898 (9.587–9.983) | 9.802 (9.725–9.913) | +0.7% | 0 of 10 |
| 2/1/50 | 13.15 (12.79–13.4) | 13.02 (12.72–13.38) | +0.8% | 0 of 10 |

## Session 2: #825

**Verdict: no repeated regression.** No operation signalled and no budget was
missed. The worker deadline cases ran and passed on every candidate run.
Slowdowns were detected in replay, storage and training.

**Cold restore stopped at the ninth base run**, on `dbe384101` without #825's
change. In the first half of a simulated match the deciding coach had no prompt
and no actions. This is probably [#866](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/866),
which neither version includes. It is not confirmed, because the workload did
not save the match state. The cold restore slowdown check did not run in this
session, but session 1 detected it on the same base version.

| Operation | Base | Candidate | Median change | Pairs over 10% |
| --- | ---: | ---: | ---: | ---: |
| elapsed | 11.04 (10.78–11.2) | 11.14 (10.94–11.43) | +1.3% | 0 of 10 |
| activationP50 † | 7.872 (7.663–9.891) | 8.56 (7.779–9.045) | +0.7% | 2 of 10 |
| decisionP50 | 0.4816 (0.4728–0.4886) | 0.4832 (0.4786–0.4928) | +0.7% | 0 of 10 |
| stepP50 | 1.192 (1.171–1.202) | 1.182 (1.17–1.202) | -0.2% | 0 of 10 |
| offerP50 | 0.2745 (0.2701–0.2852) | 0.2787 (0.2715–0.2848) | +1.9% | 0 of 10 |
| recordEncodeP50 | 0.1428 (0.1353–0.1591) | 0.1472 (0.1311–0.1567) | +0.4% | 2 of 10 |
| checkpointWriteP50 | 1.06 (1.042–1.087) | 1.06 (1.03–1.087) | +0.1% | 0 of 10 |
| recordDecodeP50 | 0.0561 (0.05326–0.05761) | 0.05768 (0.05159–0.06091) | +2.9% | 0 of 10 |
| restoreP50 † | 5.328 (5.143–7.355) | 5.402 (5.237–7.351) | +1.2% | 1 of 10 |
| liveOfferP50 | 7.551 (7.028–7.789) | 7.506 (6.878–7.969) | +0.3% | 1 of 10 |
| sessionApplicationP50 | 8.256 (7.65–8.686) | 8.272 (7.534–8.781) | +0.6% | 1 of 10 |
| earlyKeyframeWorkerP90 † | 26.51 (22.41–30.8) | 27.5 (24.73–30.36) | +6.7% | 3 of 10 |
| earlyKeyframeDeliveryP90 † | 0.9006 (0.7446–1.027) | 0.9383 (0.7147–1.057) | -2.1% | 2 of 10 |
| lateKeyframeWorkerP90 † | 21.25 (19.39–25.17) | 21.91 (18.07–28.56) | +5.5% | 4 of 10 |
| lateKeyframeDeliveryP90 † | 0.5959 (0.5053–0.6215) | 0.6112 (0.5303–0.7163) | +3.9% | 3 of 10 |
| earlyRestoreLoadWorkerP90 † | 22.74 (21.23–27.65) | 23.69 (20.73–25.6) | -0.1% | 1 of 10 |
| lateHistoryWorkerP90 † | 10.17 (9.716–11.01) | 10.3 (9.783–10.71) | +1.0% | 0 of 10 |
| earlyOrdinaryWriteP99 | 7.098 (6.611–7.653) | 6.905 (6.46–7.628) | -3.3% | 0 of 10 |
| earlyKeyframeWriteP99 † | 5.996 (5.725–6.745) | 6.059 (5.028–7.923) | +1.6% | 2 of 10 |
| lateOrdinaryWriteP99 | 4.978 (4.539–5.433) | 5.019 (4.636–5.674) | -0.0% | 2 of 10 |
| lateKeyframeWriteP99 † | 4.693 (4.166–5.298) | 4.582 (3.854–5.923) | -5.7% | 3 of 10 |
| earlyOrdinaryWorkerP99 | 36.45 (33.93–38.92) | 35.8 (33.61–40.17) | -1.4% | 1 of 10 |
| lateOrdinaryWorkerP99 | 28.94 (27.03–30.38) | 29.06 (27.66–33.52) | +0.7% | 3 of 10 |
| earlyOrdinaryDeliveryP99 | 1.508 (1.426–2.375) | 1.558 (1.408–1.893) | +4.7% | 3 of 10 |
| lateOrdinaryDeliveryP99 | 0.7767 (0.6718–1.192) | 0.7945 (0.6519–1.213) | +1.6% | 3 of 10 |
| earlyFullTimeWorkerP99 † | 13.55 (12.64–14) | 13.72 (12.25–14.03) | +1.1% | 1 of 10 |
| lateFullTimeWorkerP99 † | 16.05 (15.56–16.88) | 16.38 (15.46–18.04) | +2.6% | 1 of 10 |
| otherMatchWorkerP99 | 4.594 (4.409–5.103) | 4.562 (4.381–4.72) | +0.3% | 0 of 10 |
| earlyNativeRestoreP99 † | 10.21 (8.755–12.42) | 10.27 (9.639–13.93) | +0.3% | 1 of 8 |
| lateNativeRestoreP99 † | 7.255 (7.121–7.602) | 7.278 (6.87–7.696) | +0.1% | 0 of 8 |
| earlyColdWorkerP90 | 22.33 (21.03–23.28) | 22.36 (21.66–23.43) | -0.5% | 1 of 8 |
| lateColdWorkerP90 | 19.34 (18.44–20.26) | 19.22 (18.36–19.83) | -0.1% | 0 of 8 |
| 1/1/1 | 7.749 (7.616–7.825) | 7.747 (7.599–7.835) | -0.1% | 0 of 10 |
| 1/2/50 | 9.86 (9.609–9.954) | 9.79 (9.699–9.993) | +0.7% | 0 of 10 |
| 2/1/50 | 12.96 (12.89–13.21) | 13.12 (12.92–13.34) | -1.6% | 0 of 10 |

## Session 3: #827

**Verdict: no repeated regression.** No operation signalled and no budget was
missed. Slowdowns were detected in all four timed workloads. Each half had at
least 115 qualifying cold restores.

Early ordinary delivery p99 reached 5.983 ms when #827 was accepted on WSL2. Here
it peaked at 1.98 ms on either side, against the 5 ms budget.

All seven team operations were slower than in session 1 on **both** sides, by about
5% for the steadiest four (list, edit, prepare and join). The base here also
includes #825, and session 2 did not measure team operations, so this could be
#825 or a difference between sessions. The limits include these runs.

| Operation | Base | Candidate | Median change | Pairs over 10% |
| --- | ---: | ---: | ---: | ---: |
| elapsed | 11.06 (10.92–11.28) | 11.17 (11.07–11.56) | +1.6% | 0 of 10 |
| activationP50 † | 8.717 (7.767–8.838) | 8.31 (7.755–8.959) | +0.6% | 2 of 10 |
| decisionP50 | 0.484 (0.4738–0.49) | 0.4857 (0.4792–0.4918) | +0.4% | 0 of 10 |
| stepP50 | 1.192 (1.174–1.2) | 1.2 (1.179–1.218) | +0.9% | 0 of 10 |
| offerP50 | 0.2769 (0.2678–0.2809) | 0.2787 (0.271–0.2842) | +1.1% | 0 of 10 |
| recordEncodeP50 | 0.139 (0.1377–0.1541) | 0.1427 (0.1366–0.1613) | +3.4% | 3 of 10 |
| checkpointWriteP50 | 1.057 (1.045–1.091) | 1.062 (1.047–1.09) | +0.5% | 0 of 10 |
| recordDecodeP50 | 0.05743 (0.05509–0.05967) | 0.05678 (0.05514–0.06094) | -0.8% | 0 of 10 |
| restoreP50 † | 5.211 (5.014–5.409) | 5.412 (5.202–6.888) | +5.0% | 1 of 10 |
| liveOfferP50 | 7.444 (7.059–7.816) | 7.404 (7.219–7.683) | -0.9% | 0 of 10 |
| sessionApplicationP50 | 8.13 (7.713–8.745) | 8.081 (7.834–8.509) | -0.1% | 0 of 10 |
| earlyKeyframeWorkerP90 † | 25.57 (24.17–32.7) | 26.4 (23.94–28.23) | +2.6% | 1 of 10 |
| earlyKeyframeDeliveryP90 † | 0.8545 (0.6973–0.9721) | 0.8979 (0.7651–1.054) | +4.2% | 3 of 10 |
| lateKeyframeWorkerP90 † | 21.32 (17.3–26.9) | 20.1 (17.68–26.93) | +7.1% | 3 of 10 |
| lateKeyframeDeliveryP90 † | 0.5428 (0.5007–0.6614) | 0.5655 (0.4874–0.7074) | +2.6% | 3 of 10 |
| earlyRestoreLoadWorkerP90 † | 22.59 (21.52–24.76) | 23.41 (22.43–25.57) | +4.5% | 2 of 10 |
| lateHistoryWorkerP90 † | 10.31 (9.749–11.35) | 10.52 (9.535–11.46) | +0.4% | 1 of 10 |
| earlyOrdinaryWriteP99 | 6.821 (6.214–7.604) | 6.941 (6.306–7.415) | +1.3% | 2 of 10 |
| earlyKeyframeWriteP99 † | 5.813 (4.697–7.166) | 5.922 (5.667–6.611) | +7.9% | 4 of 10 |
| lateOrdinaryWriteP99 | 4.984 (4.532–5.838) | 5.068 (4.735–5.951) | +4.5% | 2 of 10 |
| lateKeyframeWriteP99 † | 4.659 (4.132–6.435) | 4.869 (4.347–5.996) | +6.3% | 2 of 10 |
| earlyOrdinaryWorkerP99 | 36.32 (34.51–39.5) | 37.67 (35.51–43.2) | +5.7% | 3 of 10 |
| lateOrdinaryWorkerP99 | 29.04 (26.51–31.28) | 29.85 (26.92–33.7) | +2.7% | 2 of 10 |
| earlyOrdinaryDeliveryP99 | 1.607 (1.37–1.849) | 1.588 (1.446–1.975) | -0.1% | 3 of 10 |
| lateOrdinaryDeliveryP99 | 0.7942 (0.6631–1.176) | 0.861 (0.7276–1.171) | +7.8% | 4 of 10 |
| earlyFullTimeWorkerP99 † | 13.07 (12.87–13.99) | 13.63 (13.21–14.17) | +3.9% | 0 of 10 |
| lateFullTimeWorkerP99 † | 16.48 (15.36–18.41) | 16.43 (15.7–18.18) | +0.3% | 2 of 10 |
| otherMatchWorkerP99 | 4.758 (4.479–5.328) | 4.542 (4.267–4.908) | -4.3% | 0 of 10 |
| earlyNativeRestoreP99 † | 10.46 (9.256–16.27) | 10.25 (9.426–13.92) | +1.1% | 2 of 10 |
| lateNativeRestoreP99 † | 7.296 (7.043–8.372) | 7.585 (6.936–8.568) | +2.9% | 2 of 10 |
| earlyColdWorkerP90 | 21.88 (20.56–23.58) | 22.11 (20.6–22.99) | -1.1% | 1 of 10 |
| lateColdWorkerP90 | 19.63 (19.05–20.64) | 19.67 (18.59–20.18) | -0.1% | 0 of 10 |
| teams.list.p50 | 0.1675 (0.1666–0.1695) | 0.1683 (0.167–0.1706) | +0.3% | 0 of 10 |
| teams.load.p50 | 0.07228 (0.06184–0.07889) | 0.06717 (0.06205–0.08044) | -1.5% | 2 of 10 |
| teams.edit.p50 | 0.1789 (0.1771–0.1801) | 0.1792 (0.1778–0.183) | +0.4% | 0 of 10 |
| teams.validate.p50 | 0.04229 (0.04013–0.04864) | 0.04179 (0.03895–0.04941) | -2.4% | 3 of 10 |
| teams.catalog.p50 | 0.01716 (0.01351–0.02014) | 0.01816 (0.01438–0.02044) | +3.3% | 2 of 10 |
| teams.prepare.p50 | 0.7375 (0.7327–0.7438) | 0.7398 (0.7334–0.7455) | +0.0% | 0 of 10 |
| teams.join.p50 | 1.669 (1.648–1.683) | 1.674 (1.655–1.687) | -0.0% | 0 of 10 |

## Using the baseline

- **Runner:** since #885, the [performance runner](engine-performance-runner-outcome.md#reading-the-result)
  applies these limits to base and candidate runs. Compare reports from
  separate sessions by hand when a repeat is needed.
- **[#817](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/817):**
  no delivery budget miss occurred in the 60 storage runs here. The maintainer
  decides whether the WSL2 investigation is still needed.
- **New baseline:** a kernel, toolchain or hardware change needs a new one.
