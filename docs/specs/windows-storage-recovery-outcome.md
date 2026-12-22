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

**The original timing comparison for `watch-close-f4fe0dcce2` is withdrawn.** It put S2 connection cleanup below both the enclosed timer and the forced sleep. The checkout supplied for review had no retained trace for `envelope-1707` and `envelope-1708`. Neither column, including the remaining budget and timer 124449, can be rechecked. The cause of the discrepancy is unknown. The original run stays in the seven-attempt record above as an incomplete HOLD.

### Replacement forced control

On 20 December 2026 a separate `watch-close-d443797b74` run used the clean `a0240e54a669c2a20d5c37336fb876fc2e33b6fa` sources and disposable probe. The Windows edition, build, CPU, memory, tools, JVM options and loopback database matched the environment above. Physical host identity remains unverified. No other builds or suites ran alongside this one forced attempt. It did not extend either no-delay search.

The adjacent terminal rewatches at revision 841 both traversed spectator transcript access, the authorized page and two reauthorizations before the STATE grant. Each had four local authorization checks and zero live delivery time. The first two rows use the matching request IDs in `run.log`. The rest use the `terminal-grant` marks in `trace.tsv`. Row access runs from the first `row.next` through the last `end.row.next`, excluding result set close.

| Elapsed ms unless stated | S1 success, envelope-1622 | S2 failure, envelope-1623 |
| --- | ---: | ---: |
| Queue / handling | 0.074301 / 4.385800 | 0.018701 / 113.551500 |
| Local authorization | 2.166199 | 111.733801 |
| Grant checkout including pooled check | 0.004500 | 0.004700 |
| Pooled check (no idle query) | 0.001200 | 0.001299 |
| Grant execute / first to last row access | 0.457100 / 0.023699 | 0.406500 / 0.016201 |
| Connection cleanup | 0.242 | 106.844 |
| 50 ms timer serial / arm to disarm | 118037 / 0.174 | 118073 / 105.938 |
| Arm to expiry | No expiry | 50.100 |
| Forced sleep | None | 105.748 |
| Remaining at cleanup end | 1995.916 | 1887.193 |
| Breaker state and failure count | closed 0 → closed 0 | closed 0 → closed 1 |

The [timing check](../../tools/diagnostics/storage-gate/probe/watch-timing.mjs) pairs each cleanup with its own timer and subtracts integer nanoseconds before rounding to three decimal places. The [regression fixture](../../tools/diagnostics/storage-gate/probe/watch-timing.test.mjs) retains the selected relative marks. From S2 cleanup start, the timer armed at 2,399 ns, sleep began at 29,099 ns, expiry fired at 50,101,900 ns, the worker woke at 105,777,500 ns, disarm ran at 105,940,600 ns and cleanup ended at 106,843,900 ns. The remaining budget at that final mark was 1,887,192,900 ns.

The deadline thread expired the socket while `envelope-single-engine` slept. The adapter caught `java.sql.SQLTimeoutException`, “JDBC connection cleanup exceeded its deadline”, state 08000, vendor 0, no nested cause. The first project frame was `JdbcRequestConnections$Bounded.cleanup` in the probe copy, extracted from [Bounded.close](../../ffb-server/src/main/java/com/fumbbl/ffb/server/db/JdbcRequestConnections.java#L306). S1 received full time. S2 received only `PERSISTENCE_FAILED`. S3's rewatch was never reached.

S2 cleanup included 17 TIMED_WAITING samples, one RUNNABLE sample and no measured worker CPU increment. S1 cleanup included one RUNNABLE sample. No GC pause or safepoint overlapped S2 using the [uptime alignment](windows-storage-recovery.md#probe-map). The last full GC safepoint ended about 0.78 ms before the estimated start of S1, within the uncertainty of millisecond uptime sampling. A JVM pause can delay both timer and worker.

**The replacement also held.** Java exited 1 at `repeatFullTime`. The supplemental audit confirmed all five recipients through 841, 841 changes per spectator, one successful terminal rewatch and no observed repair. The coaches read matching results and last pages, the slot was released and the workload recorded 106 bounded pages. Chromium exited 0 after playback and outside-tail recovery at both viewports. Delivery p99 values were 2.72 / 1.88 / 2.18 / 1.63 ms in the order above. Terminal repetitions, the final repair count and durable-limit checks remain incomplete. Rerunning the unchanged report reproduced the summary byte for byte.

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

All 25 shard 4 suites passed both independently and in the full site run. The unmodified base also passed without the delay in a nested export where the parent directory was writable. Its cadence artifacts landed outside the export. The revised default and an explicit override both produced two screenshots and frame data in the requested directories. The full run passed 13 hosted suites (44 cases) and 76 interaction suites without skips. Both local coverage gates accepted all five reports. The [subsequent review](https://github.com/the-grognard-codes/moles-under-the-pitch/pull/858#pullrequestreview-6434260822) reports all 15 GitHub checks passing at `a0240e54a`, including Browser verification.

On this rerun, `mvn clean install` and `mvn test` both passed with the documented Windows path accommodations and three forks. Each reported 19 common, 941 server and 271 state tests with 9 server and 4 state opt-in skips. The earlier Node path errors and a native socket-accept crash in `BrowserV2RouteTest` reproduced on the base. The focused run passed all 97 tests with Chromium viewer expiry enabled. The 19 MariaDB tests, 36 probe and authorization tests, both audit tests and Static delivery also passed. An extra restore-report test could not create a directory junction on either revision. Its malformed-input assertions passed with direct invocation. These checks did not extend either exhausted capture budget.

## Verification of the replacement comparison

All six Node probe tests passed. They include the two recipient audits, checkout and export checks, a comparison of the published rows against the relative marks, and rejection of impossible nesting, ambiguous or mismatched timers and missing evidence. Running the timing check against the private trace produced the same five rows. The runner rejected a mismatched revision and a stale probe before database startup. The revised builder produced the same Java sources as the capture copy. The 36 probe and authorization tests passed again. The new CI step runs the Node tests and checks probe placement without starting a capture. The commands passed locally. **The revised workflow has not yet run on GitHub.**

With the documented Windows path accommodations, `mvn clean install` in the checkout (three forks) and `mvn test` in an isolated export of the revised sources (five forks) both passed. Each reported 19 common, 941 server and 271 state tests, with nine server and four state opt-in skips. The tools module has no tests.

All 166 focused server tests passed, including Chromium viewer expiry and 19 MariaDB tests. Browser units (678), site checks and units (13), the BB2025 audit and Static delivery passed with the local Windows accommodations above. The initial site run timed out waiting for “Refresh games” in `preparation-lifecycle-ui.mjs`. The test passed alone and in the full 25-suite shard 4 rerun on both the PR and `cee783ca1`. **The cause of that timeout is unknown.** Both local coverage gates accepted the five reports covering 13 hosted suites (44 cases) and 76 interaction suites without skips.

The existing local review tools and computer-player checks had identical failures on the revision and base. Git Bash could not start for four game-service fixtures and a shallow clone. Windows denied a hard link and a directory junction in two CLI tests. The computer-player runs reported three real-path failures and 13 process cleanup failures, then hung. Bounded reruns of the affected files confirmed all 16 failures on both revisions.
