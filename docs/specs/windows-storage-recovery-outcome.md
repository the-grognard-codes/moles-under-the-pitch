# Windows WATCH and recipient capture outcome

[Issue #857](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/857) · [Investigation #818](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/818) · [Reproduction and retention](windows-storage-recovery.md#repeat-the-capture)

## Decision

**Both spontaneous searches exhausted their three-attempt budgets.** Terminal WATCH failures occurred in **0/3** no-delay runs (0/1,782 terminal rewatches, 4,626 total WATCH requests). Incidental reloads occurred in **0/3** no-delay runs (2,674 long-match revisions, 13,370 slot observations). No counted payload failures, notice attempts or socket expiries appeared in those traces. Each search would have stopped at its first occurrence. These small, instrumented samples leave both historical causes open. One run missed a delivery budget even though every slot advanced directly.

Keep the [historical 887-revision HOLD](windows-storage-recovery.md#historical-evidence) and the existing budgets. A forced worker pause suffices to produce either symptom in separate runs. A different forced path also increments the same repair counter. No evidence identifies the historical recipient or justifies a timeout, access, protocol or retry change. No production sources, gate logic or UI changed. The [ADR 0015 baseline condition](../adr/0015-engine-separation.md#before-any-production-restructuring) stands. WSL2 latency belongs to #817.

## Environment and evidence

20 December 2026, native Windows 11 Pro build 26300, AMD Ryzen 7 5700X (8 cores / 16 threads), 32,693 MiB visible memory, Temurin 21.0.11+10, G1 at 768 MiB, Maven 3.9.9, Node 26.12.1 and Chromium 151.0.7922.34. These observable properties match the [W series](live-delivery-latency.md#windows-controls). **Physical host identity is unverified.** The restricted worker used the documented path accommodations, disabled shared JVM performance memory, Mockito 5.23.0 as a startup agent and Node preserve-symlinks options. No other test suites or builds ran alongside the serial gates. Host-wide contention was not measured. Each attempt used a fresh verified MariaDB 11.8.9 Windows instance on loopback with 256 MiB packets.

Source was `cee783ca10c85d8943d29ea1e7d2c4a5993c35da`, the same base as the [#856 record](windows-storage-recovery.md#controls-from-pr-856). Stock used unchanged Java sources. All six diagnostics used one disposable copy with browser timing, monotonic events, GC and safepoint logging. After capture, the builder also gained separate correlation for discarded-payload repair notices and per-slot exception labeling for failed sends. The recorded notice control used the pending payload retry path. Keep instrumented timings separate from stock. The observer adds clock reads, queueing, allocation, sampling and file output.

IDs below are the actual local directory names after `.tools/storage-gate-`. The delivery column gives p99 milliseconds in early ordinary, early keyframe, late ordinary, late keyframe order. Rerunning the unchanged report reproduced all seven original summaries byte for byte.

| Attempt ID | Last revision | S1 / S2 / S3 changes | Incidental recovery | Java / browser exit | Delivery p99 ms | Gate |
| --- | ---: | --- | --- | --- | --- | --- |
| stock-f8a3445c23 | 893 | 893 / 893 / 893 | 0 | 0 / 0 | 2.67 / 1.83 / 1.71 / 1.15 | PASS |
| receipt-close-af38b8a2bd | 891 | 891 / 891 / 891 | C2 receipt | 0 / 0 | 2.72 / 2.00 / 2.15 / 1.77 | HOLD |
| watch-close-f4fe0dcce2 | 891 | 891 / 891 / 891 | Incomplete | 1 / 0 | 8.35 / 4.96 / 7.52 / 5.06 | HOLD |
| notice-fa2c851055 | 893 | 893 / 893 / 892 | S3 notice | 0 / 0 | 2.57 / 3.47 / 1.96 / 1.25 | HOLD |
| observe-80697b6d4f | 892 | 892 / 892 / 892 | 0 | 0 / 0 | **6.54** / 2.88 / 4.03 / 3.14 | HOLD |
| observe-ffb5a72539 | 890 | 890 / 890 / 890 | 0 | 0 / 0 | 4.71 / 4.34 / 4.29 / 4.43 | PASS |
| observe-55b86bd9d5 | 892 | 892 / 892 / 892 | 0 | 0 / 0 | 2.56 / 1.68 / 1.66 / 0.97 | PASS |

Stock had neither symptom in one attempt (1,542 watches). Each of the three forced cases produced its targeted symptom once in one attempt. The two recovery controls held solely for the reload. The first observe run held solely for exceeding 5 ms on early ordinary delivery. The forced watch also missed three delivery groups and left terminal repetitions, the aggregate repair count and durable-limit checks incomplete.

## Terminal WATCH control

In `watch-close-f4fe0dcce2`, both adjacent requests were terminal rewatches at revision 891. Both traversed spectator transcript access, the authorized page and its two reauthorizations before the STATE grant. The four local checks aggregate multiple operations. Both watches reported zero live time.

| Elapsed ms unless stated | S1 success, envelope-1707 | S2 failure, envelope-1708 |
| --- | ---: | ---: |
| Queue / handling | 0.069 / 4.424 | 0.014 / 114.571 |
| Local authorization | 1.995 | 112.158 |
| Grant checkout including pooled check | 0.004 | 0.005 |
| Pooled check (no idle query) | 0.001 | 0.002 |
| Grant execute / first to last row access | 0.457 / 0.020 | 0.414 / 0.018 |
| Connection cleanup | 0.174 | 105.287 |
| 50 ms timer serial / arm to disarm | 124413 / 0.120 | 124449 / 105.647 |
| Arm to expiry | No expiry | 50.782 |
| Remaining at cleanup end | 1,995.868 | 1,886.396 |
| Breaker state and failure count | closed 0 → closed 0 | closed 0 → closed 1 |

S2 slept 105.439 ms on `envelope-single-engine`. The deadline thread expired first. The adapter caught `java.sql.SQLTimeoutException`, “JDBC connection cleanup exceeded its deadline”, state 08000, vendor 0, no nested cause. The first project frame was `JdbcRequestConnections$Bounded.cleanup` in the probe copy, extracted from [Bounded.close](../../ffb-server/src/main/java/com/fumbbl/ffb/server/db/JdbcRequestConnections.java#L306). The socket received only `PERSISTENCE_FAILED`. S1 received full time. S3’s rewatch was never reached. The preceding long match and playback had completed.

The sampler saw 18 TIMED_WAITING samples during S2 and no worker CPU increment across cleanup. It saw one RUNNABLE sample during S1. Neither interval overlapped a logged GC pause or safepoint using the [uptime alignment](windows-storage-recovery.md#probe-map). A sampled state is approximate. A JVM pause can delay the timer as well as the worker.

## Move 6 controls

- In `receipt-close-af38b8a2bd`, C2's post-commit grant had a 4.55 ms checkout, a 0.61 ms query and 106.83 ms cleanup. Timer 4037 expired 50.95 ms after arming. The worker slept 105.50 ms (17 TIMED_WAITING samples in the commit interval, no CPU increment during cleanup, no overlapping logged pause). The breaker stayed closed, moving from zero failures to one. The same exception class, message, SQL metadata and cleanup frame reached the fallback with 1,827 ms left. Local authorization was 117.85 ms versus 8.13 ms stock. C2 received only the accepted receipt, then its authorized setup load took 34.69 ms handling and returned revision 6. C1 got its offer and record. S1–S3 got changes directly. There were no counted failures or notices.
- In `notice-fa2c851055`, both coaches got offers and records and S1 and S2 got changes. S3’s three eligible payload attempts each failed after authorization with the injected read exception (no SQL state, vendor 0). A later fresh notice grant allowed one `publicationDelayed`. S3’s authorized WATCH reloaded 6 in 9.32 ms handling. The one fewer change frame agrees with the observed reload. The injection exercises the delayed lane covered by [#519](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/519). It supplies no evidence of a supersession or retry defect. Neither a direct watch exception nor an acting coach’s receipt goes through that lane.

Both runs used the same synthetic recovery ID `early-move-6-delivery-repair-1`. Only the trace identifies who reloaded and why. Both coaches and all three spectators received revision 7 directly in each run. All five progressed one revision at a time through the final revision in every long match. Every completed workload verified 99 terminal rewatches per spectator in each of two repetition sets (594 total). Both coaches read equal results and equal last eight-record transcript pages ending at FULL_TIME in all seven runs. The durable audit, terminal slot release, one receipt per revision, revision-zero record and 112 bounded pages per run agreed. Chromium verified replay, Game Log and the separate outside-tail recovery at 1280 × 660 and 390 × 844 in each run. No observed gap, divergent final result or unbounded retry requires a separate escalation.

## Validation

- The copied reactor passed `StorageTraceTest` and `PublicationAuthorizationTest` (36 tests). The former injects SQL exceptions separately at the terminal transcript read, authorized page and reauthorization callback. It returns a null authorization snapshot at both STATE grant sites. The adapter emitted only the correlated error. The committed actor got only the receipt. Trace assertions checked each stage, redaction, cause chain, SQL metadata including absent state and vendor zero, and first project frame.
- Both Node audit tests passed, including synthetic receipt, peer notice and spectator notice attribution and rejection of missing grants, wrong enqueues, gaps, wrong slots, divergent reloads, frame counts and incomplete results. A pending notice needs evidence of its own grant even if a previous payload grant succeeded. The final audit passed the five complete diagnostic captures and returned incomplete for the forced WATCH. Stock has no trace. None of these checks feeds the gate verdict.
- The 91 focused server tests passed on retry with Chromium viewer expiry enabled. An initial JVM crashed in native Windows socket accept during `BrowserV2RouteTest`. The base and working-tree reruns both passed. All 19 additional MariaDB tests passed across `JdbcPoolMariaDbTest`, `JdbcAuthorizationMariaDbTest` and `JdbcPublicationMariaDbTest` with isolated schemas.
- Browser units (678), site checks and units (13), BB2025 source audit, Firebase environment and both Hosting artifact verifiers passed. Windows denied hard links in the asset fixture and parent-path checks during the site build used by both Hosting assemblies and the browser runner. These reproduced on the unchanged base. The stock Static delivery gate reflected that failure. With a local file-copy fallback for the fixture and directory copies, all 32 asset tests, the 595-file comparison, both assemblies and Static delivery including the browser inventory passed. No fallback ships in the product.
- With the same local fallback, `npm run test:browser --prefix site` passed all 13 hosted and 76 interaction suites, including live play, replay and recovery. The local browser and static coverage gates verified all five reports against the suite inventory.
- **Both `mvn test` and `mvn clean install` stopped in the server module** on a cold Firebase certificate timeout at `FirebaseOwnedTransportCandidateTest:187`. This also failed on the unchanged base in a focused run. It is intermittent. All 14 tests in that class passed on retry. `mvn install -DskipTests` built the full reactor. Separate test runs passed for common and server (19 and 941 tests, 9 server opt-in skips, two forks with `-XX:TieredStopAtLevel=1`) and state tests (271 tests, 4 opt-in skips, six forks). The tools module has no tests. These totals describe the default test selection. The focused integrations and captures above ran separately.

## Browser verification follow-up

[Interaction shard 4](https://github.com/the-grognard-codes/moles-under-the-pitch/actions/runs/50704376308/job/156460672511) failed on `93ddf217d`. **The failing assertion is unknown.** The public annotations gave only exit code 1. The following failures were reproduced locally.

- Running `node tools/validation/browser-suites.mjs --family interaction --shard 4` from the repository root made the cadence test try to create its evidence directory above the checkout. This Windows worker denied the write. The test now resolves its default from the module location, keeping the output in `.tools/cadence-evidence` and preserving the `CADENCE_EVIDENCE` override.
- Delaying Playwright's `pauseAt` call by 350 ms made movement flow, cadence and provisional movement fail with “Cannot fast-forward to the past” on both the PR and its base. All three tests had set a target just 100 ms ahead. They now use the [shared clock helper](../../browser-client/test/browser-test-clock.mjs) to hold wall time until the pause takes effect. All three passed with the same delay. The test assertions, animation durations and storage capture budgets are unchanged.

All 25 shard 4 suites passed both independently and in the full site run. The unmodified base also passed without the delay in a nested export where the parent directory was writable. Its cadence artifacts landed outside the export. The revised default and an explicit override both produced two screenshots and frame data in the requested directories. The full run passed 13 hosted suites (44 cases) and 76 interaction suites without skips. Both local coverage gates accepted all five reports. **The GitHub result for the revision remains unverified.**

On this rerun, `mvn clean install` and `mvn test` both passed with the documented Windows path accommodations and three forks. Each reported 19 common, 941 server and 271 state tests with 9 server and 4 state opt-in skips. The earlier Node path errors and a native socket-accept crash in `BrowserV2RouteTest` reproduced on the base. The focused run passed all 97 tests with Chromium viewer expiry enabled. The 19 MariaDB tests, 36 probe and authorization tests, both audit tests and Static delivery also passed. An extra restore-report test could not create a directory junction on either revision. Its malformed-input assertions passed with direct invocation. These checks did not extend either exhausted capture budget.
