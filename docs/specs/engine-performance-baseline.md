# Engine performance baseline

[Issue #793](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/793) · [Engine separation #550](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/550) · 19 December 2026

Use the local storage workload to check for regressions in **coach-offer construction**. On the reference desktop at `cbd1dcc4`, flag a run when the nearest-rank median of nonterminal move `coachOfferMs` exceeds **10.8 ms**. Keep the storage report's independent ADR verdict. A fast offer cannot clear a slow delivery. For changes to step execution, also inspect the [broader timings](#command-application-and-worker-time). This is a local regression signal with no new accepted budget or CI requirement.

## Reference and procedure

All new measurements below use the reference desktop, Ryzen 7 5700X (8 cores, 16 threads), 32 GiB installed (nominal), 20,001 MiB visible in Ubuntu 26.04.1 on WSL2 3.0.5.0, kernel 6.18.58.1-microsoft-standard-WSL2. The checkout used Linux storage. Temurin 21.0.11, Maven 3.9.9, Node 26.7.0, Chromium 151.0.7922.34. Docker Compose 5.8.1 with the pinned MariaDB 11.8.9 image and a fresh database per gate. No competing builds, soaks, Codex sessions or containers observed at preflight. Run serially.

Unless specified, measurements used clean origin/main **cbd1dcc4c4003ecfabbfbc322a5497336310a093** (base). Source locations below refer to the base. M denotes `ffb-server/src/main/java/com/fumbbl/ffb/server/match/`, T the same package under src/test/java, G `tools/diagnostics/storage-gate/`. Evidence identifiers are suffixes of ignored local .tools/storage-gate-* directories. The tables preserve the results without publishing raw logs or match data.

1. Follow tools/setup-ubuntu.sh, expose the pinned JDK, Maven and Node on PATH and install Chromium with its Linux dependencies. Run `mvn -B install -DskipTests`, `mvn -B -pl ffb-server -am test-compile`, `node --test tools/diagnostics/storage-gate/restore-report.test.mjs` and `npm ci --prefix browser-client`. Verify Chromium launches.
2. Run `tools/diagnostics/storage-gate/run.sh` once per sample, allowing roughly two minutes. Check revision, checkout-status, java.exit, browser.exit, workload.json, run.log, gc.log and summary.md. Reject incomplete captures. Rebuild the summary with `node tools/diagnostics/storage-gate/report.mjs DIR`. Use the separate restore command below for cold loads. G/run.sh:12–37,67–100 and G/report.mjs:17–44,68–127 define capture, grouping and nearest ranks.
3. Recalibrate whenever the base revision, machine, environment or workload changes. Run three clean gates on the PR's merge base. For each capture set `DIR` to its directory and run the command below with `LIMIT_MS=calibrate`. Use the three offer medians to set `LIMIT_MS` to `max + (max − min)`, rounded **up** to the next tenth of a millisecond. For A–C this gives `LIMIT_MS=10.8`.
4. Rebuild the PR head and run the same workload with that numeric limit. Repeat any breach alongside a fresh clean base control on the same idle machine. If clean controls also breach the limit, investigate variability before attributing a slowdown to the PR. Check the ADR rows independently even when the screen passes.

Run from the repository root. Exit 0 means within the limit or a valid calibration sample, 1 means above the limit, and 2 means unusable input. Only the offer median determines the verdict.

```sh
python3 - "$DIR" "$LIMIT_MS" <<'PY'
import json, math, pathlib, re, sys

def positive(v):
    return type(v) in (int, float) and math.isfinite(v) and v > 0

try:
    p = pathlib.Path(sys.argv[1])
    limit = None if sys.argv[2] == 'calibrate' else float(sys.argv[2])
    if limit is not None and not positive(limit):
        raise ValueError('invalid offer limit')
    for name in ('java.exit', 'browser.exit'):
        if (p / name).read_text().strip() != '0':
            raise ValueError(name + ' indicates failure')
    w = json.loads((p / 'workload.json').read_text())
    last = w['fiveRecipientRevisions']
    if w['completed'] is not True or w['longCompleted'] is not True or type(last) is not int or last < 2:
        raise ValueError('incomplete workload')
    rows = [json.loads(s.split(' ', 1)[1]) for s in (p / 'run.log').read_text().splitlines()
            if s.startswith('FFB_BROWSER_TIMING ')]
    moves = [r for r in rows if re.fullmatch(r'(early|late)-move-[0-9]+', r['requestId'])]
    if len(moves) != last or any(int(r['requestId'].split('-')[-1]) != i for i, r in enumerate(moves, 1)):
        raise ValueError('missing or out-of-order moves')
    medians = {}
    for field in ('coachOfferMs', 'sessionApplyMs', 'handlingMs'):
        values = [r[field] for r in moves[:-1]]
        if not all(map(positive, values)):
            raise ValueError('invalid ' + field)
        medians[field] = sorted(values)[(len(values)-1)//2]
except (OSError, KeyError, TypeError, ValueError, OverflowError) as error:
    print('Invalid input:', error, file=sys.stderr)
    sys.exit(2)
print('Nonterminal moves', last - 1, 'p50', medians)
sys.exit(int(limit is not None and medians['coachOfferMs'] > limit))
PY
```

## Sensitivity

Use both ordinary and keyframe moves, excluding the last action and terminal repetitions. Pool only for this typical-offer screen. Pilot A, repeat pilot B and C gave 8.9451–9.8454 ms, a 0.9003 ms range. Round the maximum plus one range (10.7457) upward to a tenth. D and E are held-out clean controls. This margin is empirical, not a confidence interval. Each run is a new process. The first pilot included dependency downloads. The 60 s training pilot originally failed, so the entire pilot was repeated after the harness fix. Both storage captures were clean and complete. Match lengths varied from 771 to 892 nonterminal moves.

| Run | Capture | Time | Moves | Offer p50 | Offer p99 | Worker p50 | Publication p99 | Screen | Gate |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| A | WDPS286J | 108s | 892 | 9.8454 | 23.705 | 34.3421 | 30.8972 | Pass | PASS |
| B | IQJNK2xb | 102s | 890 | 8.9451 | 25.6424 | 32.7179 | 30.3243 | Pass | PASS |
| C | yK5MxOYj | 101s | 892 | 9.1222 | 23.6244 | 33.1212 | 29.8757 | Pass | HOLD |
| D | nLOfOHTd | 90s | 771 | 8.8334 | 23.4458 | 32.7406 | 30.6048 | Pass | PASS |
| E | CtsSulOX | 101s | 891 | 9.1291 | 21.4774 | 33.158 | 29.3375 | Pass | PASS |
| F | qFtW2d8i | 118s | 890 | 15.1228 | 30.7634 | 38.9744 | 36.3947 | Fail | PASS |
| G | usYs40sz | 108s | 890 | 15.1778 | 27.9324 | 39.5842 | 31.7102 | Fail | PASS |

Latency columns are in milliseconds. Clean runs took 90–108 s. The five clean medians span 8.8334–9.8454 ms. For F and G only, start from the same base and insert the following immediately inside the COACH_OFFER span in M/SetupSession.java:1167–1171 before constructing the reply. Use the same command, then remove the probe and recompile. No storage code changes. The spin waits for 3 ms of elapsed time per offer call and consumes CPU. A request can construct more than one offer. This is a sensitivity test, not a model of a particular refactor.

```java
long offerStart793 = System.nanoTime();
while (System.nanoTime() - offerStart793 < 3_000_000L) Thread.onSpinWait();
```

Both controls passed and both slowed builds failed the offer check. The stock gate alone missed the injected cost on both F and G. The slowest clean median was 9.8454 ms and the fastest slowed median was 15.1228 ms, a gap of 5.2774 ms. Run C shows why a gate failure alone also cannot identify an engine regression. A delivery p99 over budget needs investigation even if the offer median is normal. The 10.8 ms check cannot exclude smaller changes, tail-only regressions or extra work outside reply construction.

### Command application and worker time

The same calculation on the recorded **worker** medians gives a secondary warning at **36.0 ms** on this base and host. A–C span 32.7179–34.3421 ms. Adding the 1.6242 ms range to 34.3421 gives 35.9663 ms before rounding. Both held-out controls (32.7406 and 33.1580) are below it and both offer perturbations (38.9744 and 39.5842) exceed it. A rise in `handlingMs` with flat offer time warrants investigation. Worker time includes storage and publication, so it cannot identify step cost. This comparison is retrospective and F/G only slowed offers.

For a narrower measure, `sessionApplyMs` brackets command application through the reply, before the compact checkpoint (M/SetupApplication.java:317–333, M/SetupSession.java:853–873,1016–1031 and server/local/BrowserRequestTiming.java:85–104). Reapplying the command above to the original WSL captures gave these medians in ms, in A–G order. Calibration A–C measured 10.6654, 9.7486 and 9.8998. Clean controls D/E measured 9.7514 and 10.0113. Offer slowdowns F/G measured 12.8483 and 13.2456. The same rounding rule gives 11.6 ms retrospectively. This only demonstrates sensitivity to the offer slowdown.

For the replay investigation, calibrate this field separately on three clean runs and check fresh controls. Repeat the 3 ms perturbation twice in the command path at M/SetupSession.java:1016, before handling the command and outside the reply span. Compare all three medians and check the ADR rows. No such step-side run was measured here. Until it reliably separates the controls, a passing offer screen leaves step regressions open.

### Follow-up for #550

See the [portable replay contract and commands](engine-recorded-replay.md) and
[step and offer experiments](engine-recorded-replay-outcome.md) for #811.

[Issue #811](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/811) tracks a portable, in-process replay check before relying on this baseline for broad step refactors or a language port. No replay prototype was measured here. Freeze versioned recorded format-4 matches with initial state and teams, rules and catalogue versions, ordered actor requests, staged edits, clock and dice inputs, accepted decisions, expected offers for both roles, records and restorable checkpoints. Include normal play, choices and rare actions. Retain inputs that the public transcript omits in a sanitized companion file. Pin a schema and corpus digest. Do not reconstruct missing choices from a Java policy.

Run without database or network. Compare decisions, offers and decoded records by revision and stage sequence, verifying final scores and continuation after checkpoint reload. Normalize only declared volatile fields. Stop at first mismatch before comparing timings. Report independent decision, offer, record encode, record decode and restore distributions and complete matches per second over repeated warm runs with fixed inputs. Recalibrate with clean controls and step and offer perturbations. Only the current adapter, JVM warm-up and instrumentation need Java (T/BogrukEngineFixture.java:38–67, T/TrainingEngineHost.java:24–69, T/Format4ParityCapture.java:14–31). A port supplies its own adapter and consumes the same data.

## Accepted budgets and local observations

[ADR 0014](../adr/0014-match-state-records-and-live-sync.md#budgets) lines 188–204 and [ADR 0006](../adr/0006-single-engine-worker.md#aggregate-budget) lines 37–45. Base, five clean gate runs. One routine long match, two coaches and three spectators, another match read alongside play, 32 resident sessions. T/StorageAcceptanceWorkload.java:167–197 groups by game half. G/report.mjs:68–101 assigns each 32nd revision to keyframes. Each pair below is ordinary / keyframe (O / K), p99 ms except counts. Full time uses 100 terminal samples per half. Keyframe p99 is the maximum at these small counts. The repeated terminal workload and synthetic gate groups differ from a sustained soak.

| Run | n O / K | Write ≤60 | Worker ≤100 | Live ≤5 | Full time ≤100 |
| --- | --- | --- | --- | --- | --- |
| A early | 438 / 14 | 14.13 / 11.33 | 58.61 / 49.48 | 3.49 / 1.57 | 29.86 |
| A late | 427 / 13 | 12.07 / 10.41 | 44.76 / 39.32 | 1.10 / 0.73 | 33.31 |
| B early | 436 / 14 | 15.58 / 11.41 | 70.51 / 40.76 | 3.68 / 1.20 | 28.18 |
| B late | 427 / 13 | 11.73 / 10.76 | 47.33 / 34.54 | 0.84 / 0.68 | 34.16 |
| C early | 438 / 14 | 15.75 / 11.68 | 58.58 / 49.72 | 5.33 / 1.47 | 27.88 |
| C late | 427 / 13 | 11.99 / 11.62 | 45.32 / 35.94 | 0.81 / 0.74 | 38.79 |
| D early | 428 / 13 | 14.19 / 13.35 | 59.07 / 53.63 | 2.81 / 1.36 | 28.87 |
| D late | 319 / 11 | 12.05 / 11.34 | 41.65 / 37.99 | 0.91 / 0.73 | 33.99 |
| E early | 430 / 13 | 14.50 / 12.51 | 57.99 / 46.77 | 2.64 / 1.31 | 28.44 |
| E late | 434 / 14 | 11.62 / 11.40 | 43.28 / 38.87 | 0.80 / 0.76 | 34.38 |

**One miss** across the five clean gates. C early ordinary live delivery measured 5.33 ms against 5 ms. All write, whole-worker, full-time and snapshot checks passed. Live delivery excludes the commit, browser receipt and paint. The offer and publication figures above are descriptive and overlap other spans. The ordinary timing log has no distinct projectionDeliveryMs field (server/local/BrowserRequestTiming.java:90–104). Do not sum the spans. No failed-request stress test here for ADR 0006's 2,000 ms ceiling.

### Memory and other-match responsiveness

One JVM per capture with G1 and a 768 MiB heap. Peak combines GC logs with heap samples and can miss peaks. Retained is one post-GC reading per run. Snapshot maxima are sampled every 32 revisions. Late growth stayed below 1% in every run against a 25% ceiling. Other reads all met the healthy-worker p99 limit of 100 ms. Queue times in ms are separate from handling and have no independent target. Each other queue count equals the read count. Move queue counts include the terminal move (table above plus one). See G/report.mjs:59–69,102–124.

| Run | Peak MiB | Retained MiB | Snapshot bytes early / late | Other read p99 | Other queue p99 | Move queue p99 |
| --- | --- | --- | --- | --- | --- | --- |
| A | 174.0 | 49.42 | 89631 / 89689 | 11.50 ms (n=348) | 47.90 | 6.04 |
| B | 248.0 | 49.29 | 89643 / 89727 | 9.85 ms (n=347) | 46.31 | 5.76 |
| C | 191.0 | 49.4 | 89628 / 89689 | 10.02 ms (n=348) | 46.91 | 5.93 |
| D | 170.0 | 49.12 | 89675 / 89748 | 9.06 ms (n=329) | 45.65 | 5.80 |
| E | 183.0 | 49.46 | 89682 / 89717 | 10.05 ms (n=348) | 48.59 | 5.89 |

## Creation and serialization

Base on the reference host, clean recompile, one Java 21 JVM with -Xmx768m and the test classpath from computer-player/training/prepare.sh:5–10. These are local baselines without accepted latency budgets. The standalone probe lived under .tools/793-probe. Reproduction details follow so neither the ignored probe nor private captures are required.

| Operation | Measured n | p50 | p99 |
| --- | ---: | ---: | ---: |
| Create format-4 fixture | 100 | 12.888 ms | 50.859 ms |
| Start record to JSON | 10,000 | 6.402 µs | 14.817 µs |
| Start parse and validate | 10,000 | 26.569 µs | 61.414 µs |
| Turn record to JSON | 10,000 | 3.166 µs | 5.531 µs |
| Turn parse and validate | 10,000 | 18.875 µs | 47.659 µs |

In the test package, bracket `new BogrukEngineFixture("Human", "Orc", 42, true, BogrukEngineFixture.Mode.FORMAT4)` with System.nanoTime, then close before the next iteration. Discard 10 warm-ups. This includes synthetic roster and fixture setup (T/BogrukEngineFixture.java:38–67,88–115). It excludes lobby, authentication, database admission and first network reply.

In the same JVM read browser-client/test/fixtures/match-format-4.json:6,254 once. For start then turn, time JsonObject.toString and immediately time M/Format4Json.java:44–65 readRecord on that string. Verify equality outside the timers. Discard the first 2,000 pairs per record, sort remaining nanoseconds and use nearest ranks. This isolates string serialization and strict reading for two repeated shapes. It excludes record construction, byte conversion, snapshots and database writes. The gate's storageEncodeMs field was zero and cannot estimate those costs.

## Cold restore

Base, same host and database. Run `tools/diagnostics/storage-gate/run.sh --restore-samples` and parse with `node tools/diagnostics/storage-gate/restore-report.mjs DIR` (G/restore-report.mjs:60–171). Two sequential matches, sampling every six revisions. No warm, duplicate, failed, rejected or timed-out loads. The ordinary gate's sparse p90 cannot establish the required p99. Each elapsed-time half below independently exceeds 100 qualifying restores and passes both the 60 ms native and 100 ms whole-worker tests.

| Capture | Seconds | n by half | Native p99 ms | Worker p99 ms | Queue p99 ms |
| --- | ---: | --- | --- | --- | --- |
| b3GEDyup | 117 | 147 / 149 | 16.620 / 13.512 | 49.909 / 44.281 | 0.125 / 0.132 |
| Qv4PYAG1 | 116 | 146 / 150 | 16.775 / 12.510 | 45.092 / 36.259 | 0.180 / 0.122 |

## Full matches

On the base, `node computer-player/training/benchmark.mjs --budgetSeconds 60` took 9 s and yielded zero completions from six starts. At revision 5, seed 42 repeatedly toggled Solid Defence player 4. Staging intentionally leaves revision unchanged (M/SetupStaging.java:59–70,109–114). The revision-keyed draw selected the same action until the guard stopped decision 16 (computer-player/training/match.mjs:56,96–97). Even a successful selection would leave a 60-decision cap (benchmark.mjs:7–14).

The following results use **8ea7b847c65aa013c113d9189924d932027f80af**, same host and unchanged Java engine. Training Gobbo now confirms staged choices and finishes optional placement. The guard remains. The benchmark uses the runner's 4,000-decision default and flags incomplete pairs (computer-player/training/match.mjs:11–27,73,113–114, benchmark.mjs:5–16, config.mjs:43–45 at that revision). Run `sh computer-player/training/prepare.sh` and the command above. The 44 s pass wrote .tools/training/benchmark.json plus individual summary.json files. All three configurations reported uncontended.

| Workers / matches per JVM / recycle | Full matches | Decisions per game | Elapsed s | Observed matches/h |
| --- | ---: | --- | ---: | ---: |
| 1 / 1 / 1 | 2 | 544, 710 | 18.018 | 401.2 |
| 1 / 2 / 50 | 2 | 601, 710 | 14.397 | 502.7 |
| 2 / 1 / 50 | 2 | 601, 710 | 11.322 | 640.2 |

Each pair swaps Human and Orc, Gobbo vs Gobbo, seed 42. Rates are the runner's last samples before final bookkeeping (computer-player/training/run.mjs:24–31,41–51). They include startup and coach work. The host uses the simulated fixture with mocked services (T/TrainingEngineHost.java:29–32,48–53). One pair per configuration and unequal decision counts preclude a scaling claim or a stable throughput threshold. No accepted full-match rate.

**Open reproducibility finding.** The training harness maintainers own [#812](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/812). [Training harness FR5](computer-coach-training-harness.md#a-simulation) (lines 139–140) requires the same decisions and result for the same engine build, seeds, rosters and parameters. In the original seed-42 WSL summaries, Human vs Orc took 544 decisions in 1/1/1 (decision hash prefix `85a83b9351a0`) and 601 in both 1/2/50 and 2/1/50 (`621e8e8f1d5f`). The reverse pairing took 710 with prefix `8cfc64f9b505` in all three. The first pairing diverged even though all games finished.

Test concurrent load and wall-clock timing first. Both 601-decision runs played two matches concurrently, while 1/1/1 and 2/1/50 both started the first pairing in a fresh JVM. This pattern does not establish causation. The summaries lack per-decision traces. Compare recorded requests, offers and records by revision and stage sequence to locate the first divergence. [#787's modifier-order finding](engine-build-comparison-outcome.md#modifier-order-in-injury-reports) concerned report order and was fixed for new reports in #803. There is no evidence that it explains these different match lengths.

To repeat with the revised harness, use the [current benchmark instructions](../../computer-player/training/README.md#resource-controls). Its default 180 s budget is shared across the three pairs. Training Gobbo selects one participant when permitted and skips optional kick-off positioning, which narrows coverage in these matches and in training evaluations.

## Sustained evidence and limits

The [15 December soak](../reviews/2026-12-15-integrated-format4-soak.md#the-runs) (lines 11–19,25–47,73–74) **predates #797** (bd35616f2). On the Windows desktop with local Docker MariaDB, 768 MiB heap, real DEV authentication and five Chrome contexts, a2a2f5a9c plus local instrumentation ran routine movement one match at a time for 4 h 04 min 44 s. Of 119 matches, 118 finished before interruption. All recorded budgets passed, including ordinary worker p99 65.08 / 65.16 ms, keyframe 68.79 / 65.60 and native restore 24.08 / 24.51 (1,661 / 1,671). No final memory census. The earlier six-hour run on 72e53bff4 completed 163 matches but missed the worker budget due to Firebase waits. Neither run was repeated or pooled with this baseline.

One local desktop, routine movement, synthetic opponents and a second read stream cannot establish hosted capacity, rare-action costs, long-term memory stability or responsiveness under many simultaneous decision makers. The [#813 investigation](live-delivery-latency.md) reproduced the run C delivery breach in one of three quiet WSL2 runs. Only the busy Windows runs had per-recipient traces. The cause on WSL2 remains open. [#817](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/817) tracks whether G1 remark pauses overlap individual delivery intervals on the reference desktop. The #550 engine team should own the replay check and isolated step timings. The service team should measure end-to-end admission and hosted concurrency with real infrastructure before making capacity decisions.
