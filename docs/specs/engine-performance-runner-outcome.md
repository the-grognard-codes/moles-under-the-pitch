# Desktop performance comparison

[Issue #865](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/865) · [Requirements](engine-performance-runner.md) · [ADR 0015](../adr/0015-engine-separation.md#measuring-a-slice) · [Per-slice rules](game-engine-review-adr.md#checks-for-each-production-slice)

Run from the **trusted runner checkout** on the reference desktop. Leave the application checkout alone.
Use PowerShell at the repository root. Supply an **open** PR from this repository.
The example uses #874. Substitute the current number if it has closed.
The original #862 and #863 runs are [archived below](#reference-desktop-results).

```powershell
.\tools\engine-performance.ps1 -PR 874
```

To inspect scope and exact revisions from another machine without building or running PR code,
use `-PlanOnly` with Windows Node 26. The plan alone cannot approve a change.

```powershell
.\tools\engine-performance.ps1 -PR 874 -Profile Full -PlanOnly
```

**This runner measures only the historical WSL2 environment.**
Under [ADR 0015](../adr/0015-engine-separation.md#baselines-and-run-conditions),
WSL2 relative results are advisory pending an approved native Ubuntu baseline.
Do not apply the WSL2 limits on native Linux. [#878](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/878)
covers the new host, alternating runs, team limits and final verdict rules.

## Setup and evidence

- Use the [qualified Ryzen 7 5700X desktop](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/792#issuecomment-7933937936)
  with 16 logical processors and about 20,002 MiB visible under Ubuntu 26.04.1
  on WSL2. Keep the machine idle throughout. Pause other builds, training, fuzzing
  and benchmarking first. A local lock prevents overlapping runner invocations.
- The default distribution is `Ubuntu-26.04`. Supply `-Distribution NAME` if necessary.
  WSL needs Git, Bash, util-linux, bubblewrap with usable user namespaces, Node 26.7.0,
  Temurin 21.0.11+10, Maven 3.9.9 and network access for public GitHub and package downloads.
  [The launcher](../../tools/engine-performance/launch.sh) first checks the Stage 0 tool
  locations, then uses the login shell's PATH. Keep JAVA_HOME aligned with Maven.
- Storage requires a running Docker engine, Docker Compose 5.8.1, the pinned MariaDB
  11.8.9 image, and Playwright Chromium 151.0.7922.34 with Linux dependencies.
  Install the project's Playwright browser in WSL with `npm ci --prefix browser-client`
  and `(cd browser-client && npx playwright install --with-deps chromium)` if missing.
  Use the default browser cache or set PLAYWRIGHT_BROWSERS_PATH before launching.
- Only run reviewed, trusted changes from the same public repository. The runner rejects forks.
  It queries GitHub without a token. Builds and probes run in separate bubblewrap mount
  and process namespaces with a private home, the selected toolchain, the current checkout,
  synthetic fixtures and trial directory. The parent runs the trusted Compose controller
  and disposes of each database. Network access remains available for builds and loopback
  tests. This is a local developer tool for trusted code.
- Allow several GiB per checkout plus dependencies and retained evidence. Sources are
  cached in `~/.local/state/mutp/engine-performance/source.git` on Linux storage.
  Each invocation creates fresh detached checkouts and discards its private build
  directory on completion. A failed fetch, mismatched SHA, modified checkout or changed
  PR head or target invalidates the result. The common ancestor is resolved from the two
  exact commit IDs, including when the target advanced after branching.
- Run from a clean runner checkout. The Windows launcher records its commit.
  Each run prints its Linux output directory under `~/.local/state/mutp/engine-performance/`.
  Open `report.md` for the PR summary. Keep `result.json` for comparisons over time
  and the named subdirectories for raw evidence, including unsuccessful runs.
  The launcher posts nothing. Review the Markdown before sharing it. Keep raw build,
  test and browser logs private. Rerun after a change of head or merge base.

## Coverage and interpretation

| Profile | Workloads |
| --- | --- |
| Auto | Full for current PRs. Historically Teams for #862 and Worker for #863. |
| Teams | Worker assertions, recorded replay, storage, cold restore and saved-team probes |
| Worker | Worker assertions, recorded replay, storage, cold restore and the training matrix |
| Full | All six workloads |
| Replay, Training, Storage | Just the selected diagnostic. Storage includes cold restore. |

Only the named operations contribute to a profile verdict. Use Full if a change crosses
these boundaries. A partial diagnostic cannot clear a broader PR. Live sign-in, general
compatibility tests, CI, review, cloud measurements and the sustained soak remain separate.

The exit code describes the historical diagnostic. Apply ADR 0015 separately to
the merge decision. These runs group three base controls before the candidate
and use a fresh pair on warning. They do not implement the new alternating schedule.

| Exit | Screen result | Action |
| --- | --- | --- |
| 0 | PASS | Check the head, scope, controls and independent budgets before relying on the evidence. |
| 1 | FAIL | Investigate the repeated warning. WSL2 relative failures are advisory. Check absolute misses separately for the base and candidate. |
| 2 | INCONCLUSIVE | Inspect the gap, including missing qualification, noise or an unsupported host. Do not infer clearance. |

See `advisory` and `budgetMisses` in each assessed workload in `result.json`.
A base-only miss does not establish a candidate regression. For a shared intermittent
latency miss, [ADR 0015](../adr/0015-engine-separation.md#measuring-a-slice)
requires evidence that the candidate misses no more often and by no more than the
unchanged base under the same conditions and a rule fixed in advance. Too few
observations are inconclusive. A larger or more frequent miss holds the change.
An exception needs an open issue with the observed rate and owner, plus maintainer
acceptance on the PR linked to the evidence. Wrong outcomes, failed recovery and
breaches of the 2,000 ms failure ceiling always hold the change.

**Teams and Full cannot return PASS while the team limits await maintainer
approval.** A confirmed regression still returns FAIL. The runner has no
automatic promotion or approval switch. A clean comparison with provisional
limits returns INCONCLUSIVE (2). See the per-operation `provisional` flag in
`result.json` and the corresponding labels in `report.md`.

Use [#822's accepted reference](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/822#issuecomment-7939545526),
`cee783ca10c85d8943d29ea1e7d2c4a5993c35da`. The runner preserves
[the original measurements](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/792#issuecomment-7926161979)
and uses the [later qualified limits](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/792#issuecomment-7933937936)
for the 12 revised operations. Other phase measurements remain supporting screens.
Historical #793 thresholds are specific to their original build.

1. Run three clean controls on the PR's merge base and one candidate.
   For historical elapsed times, round the maximum plus the range up to a tenth.
   For throughput, round the minimum minus the range down to a tenth.
   Compare the candidate to that limit and both sides against desktop history.
2. Before building, the [controller](../../tools/engine-performance/harness.mjs)
   hashes each selected harness file on the clean base and head, normalizing
   CRLF. See `harnesses` in `result.json` for both SHA-256 values and changed
   paths. Changes to training, storage or restore harnesses block that workload
   with INCONCLUSIVE. Other workloads still run. Storage and restore
   require the same reviewed harness on the controller, base and head.
   The [pins](../../tools/engine-performance/storage.mjs) include the analyzers,
   `OperatingEnvelopeTest.java` and its seed fixture. Stage 0 uses the nested
   `SetupSessionMovementTest.Fixture`. #877 extracted the same constructor
   into `MatchTurnFixture.java` at `4bdb18e40`. Use a runner checkout with the
   matching harness. The accepted timing limits are unchanged. Missing files block
   the affected workload. **Inspect changed worker test files in the report**
   because PRs can add deadline cases. The plan records `deadlineCasesRequired`
   and the candidate must also retain deadline coverage found on the base.
   The trusted checkout supplies the team probe and fixtures.

   Replay uses the recorded seed-44 corpus with both integrity passes, revision 465 restore,
   zero extra warmups and three calibration matches in one JVM. If a PR changes only
   the replay launcher or the Java driver and probe, the controller can use the same
   trusted reader, corpus and Java sources on both revisions. The trusted harness
   must match the clean base. The controller compiles those Java sources against each
   revision in the trial directory, without editing the checkout. The report retains
   the source hashes and lists the changed checkout files. Changes to the supporting
   harness files still block replay. Training compares
   two seed-42 games under each worker/JVM/recycle configuration, including
   startup and checking decision hashes, scores and other outcomes.
3. The [team probe](../../tools/engine-performance/fixtures/teams/README.md)
   compiles against the reference, base and head before measurements begin.
   Check `build/<side>/teams-compile.log` for incompatibilities. Preparation and
   joining go through the V2 browser adapter with in-memory storage, including
   request decoding, freezing and response encoding on both service APIs.
   The runner sorts object fields recursively for the behavior fingerprint
   while preserving array order and the exact stored document strings.
   The raw observations in `teams.json` retain the original field order.
   Compare only runs using this same probe boundary. No historical
   team-specific timings were published. It builds the pinned reference and
   derives **provisional** limits from three trials. Round the maximum plus
   the range up to 0.001 ms for both the pinned controls and the merge base.
   Use two untouched holdouts. A single warning requires one more clean
   confirmation. Repeated warnings or a noisy confirmation are inconclusive.
   Two separate trials add one measured call duration to each timed call.
   Both must cross each limit with the same behavior. These results never
   update the accepted desktop limits. The probe excludes database and network latency.
   The Markdown control table and `results.teams.referenceRows` retain all
   seven sets of calibration medians, provisional limits, holdouts, optional
   confirmation and delayed medians, even for noisy controls. The first
   detectable increase is the distance from the middle of the three calibration
   medians to the limit plus 1 ns. Equality passes the screen. This describes
   the numerical boundary. Actual sensitivity depends on measurement noise.

   Under the printed run directory keep `teams/calibration-{0,1,2}/`,
   `teams/holdouts-{0,1}/`, `teams/confirmation/` when requested and
   `teams/slowed-{0,1}/`. Each has a `teams.json` with all 240 timings per
   operation, the slowdown flag, observations and fingerprint, plus the JVM
   output in `teams-run.log`. Keep these files outside source control.
4. The worker tests assert the failed-request ceiling on a stalled loopback
   operation. The #863 cases also probe nested deadlines, resident p99 and
   expiry after native work. The [stock gate](../../tools/diagnostics/storage-gate/run.sh)
   checks separate halves and ordinary/keyframe classes, full time, all five
   recipients, playback, growth and resource limits. Cold restore uses two
   separate matches and requires at least 100 qualifying active restores per half.
5. A warning triggers a fresh base and candidate pair for the affected workload.
   Investigate a repeatable candidate slowdown with a clean control as an advisory WSL2 result.
   Repeated historical warnings on the base are reported as drift. A fresh
   control that also misses the base comparison makes attribution inconclusive.
   Independent [worker](../adr/0006-single-engine-worker.md#aggregate-budget)
   and [per-half](../adr/0014-match-state-records-and-live-sync.md#budgets)
   budgets still apply. Unconfirmed absolute breaches and recurring worker
   tasks above 250 ms require investigation. Only the maintainer can approve
   recalibration on evidence.

## Validation and remaining acceptance

```sh
node --test tools/engine-performance/*.test.mjs tools/diagnostics/storage-gate/restore-report.test.mjs tools/test/engine-replay.test.mjs computer-player/test/training-determinism.test.mjs
```

The original 2026-12-22 run passed 48 tests under WSL, including local Git isolation,
a changed PR head, both threshold directions, incomplete samples, noisy repeats,
cumulative drift and independent tail budgets. The Windows entry point originally selected
the following plans against clean merge base `7ef06d0f6`.

| Acceptance case | Head inspected | Initial functional checks |
| --- | --- | --- |
| [#862](https://github.com/the-grognard-codes/moles-under-the-pitch/pull/862) | `3c9a80ee1` | Seven team-operation medians, unchanged behavior under an injected delay and matching synthetic team observations across the base and changed code. |
| [#863](https://github.com/the-grognard-codes/moles-under-the-pitch/pull/863) | `64c65bb4f` | Six worker suites, recorded replay and all three training configurations exercised. Stock and cold-restore smoke runs extracted 19 and four measurements respectively. |

The laptop preflight returned **INCONCLUSIVE** with exit code 2 for both PRs.
The Stage 0 and #862 Linux builds produced the same team fingerprint as the base
smoke check. An exploratory 240-iteration warmup produced variable catalog
timings. The original probe used 800 warmups with synchronous compilation and
Stage 0 rounding. The laptop report described detection of both 1 ms injections. One
clean holdout warned on preparation and joining. A single additional control
cleared both warnings without changing the limits. No laptop measurements
were promoted to desktop thresholds. **The original laptop medians and raw
log location were unavailable for review.** Those observations do not verify
the revised precision or proportional slowdown.

Five prior complete storage captures and three cold-restore captures parsed
under WSL. An incomplete capture was excluded. A fresh stock workload and
cold restore also ran with isolated Maven and Chromium processes and private
MariaDB containers. The first temporary smoke checkout ran short of space on
the laptop's memory-backed filesystem. The remaining checks completed on
Linux disk, where the runner creates its builds.

### Review revision

Run the command above for the regression tests.
The [report test](../../tools/engine-performance/runner.test.mjs)
uses the following deterministic inputs for each of list, load, edit, validate,
catalog, prepare and join. The table uses synthetic inputs in milliseconds,
except for the first increase in nanoseconds.

| Calibration and base | Limit | First increase | Holdouts | Confirmation | Delayed |
| --- | ---: | ---: | --- | --- | --- |
| 0.020 / 0.021 / 0.019 | 0.023 | 3,001 ns | 0.022 / 0.021 | Unneeded | 0.040 / 0.042 |

A candidate at 0.023 clears the numerical comparisons and remains INCONCLUSIVE
pending approval. A 0.040 candidate repeated at 0.040 with a fresh 0.020 base
fails. Both delayed controls exceed the screen. The old 0.1 ms rounding would
have missed both. Historical operations still use tenths.

Before merge, the Windows plan checks resolved both heads in the acceptance table again.
Comparing the selected sources at those heads with the merge base, without
running either PR, found no harness changes for #862. **#863 at `64c65bb4f`
changes `RecordedMatch.java` and `tools/validation/engine-replay.mjs`.**
The runner uses the trusted sources for both replay measurements and lists four
worker tests for review (`BrowserEngineQueueTest`, `BrowserMatchTransportTest`,
`JdbcDeadlineSocketTest` and `CompactResidentAdmissionTest`).

All 27 runner tests passed with Windows Node 26.12.1. The combined command
passed 49 of 50 tests. The worker denied creation of a directory junction in
the existing restore-report test on both the PR and its base. The Git fixture
uses local bundles on Windows and the original directory transport on Linux.
The Windows worker also denied WSL access and Java path resolution.

### Reference desktop results

The [desktop evidence summary](https://github.com/the-grognard-codes/moles-under-the-pitch/pull/867#issuecomment-7969917349)
records two serial rounds on the qualified Ryzen 7 5700X under WSL2. Both
acceptance PRs have since merged. The links preserve the screen results at
the measured heads. The raw artifacts remain in the operator's local history.

| PR and measured head | Original runner `fed4f14f6` | Revised runner `159bef6f8` |
| --- | --- | --- |
| #862 `3c9a80ee1` | [FAIL](https://github.com/the-grognard-codes/moles-under-the-pitch/pull/862#issuecomment-7966375091) with base drift and a transient delivery miss | [FAIL](https://github.com/the-grognard-codes/moles-under-the-pitch/pull/862#issuecomment-7968785714) with repeated activation and early ordinary worker warnings |
| #863 `64c65bb4f` | [PASS audited as INCONCLUSIVE](https://github.com/the-grognard-codes/moles-under-the-pitch/pull/863#issuecomment-7967344156) because the replay harness differed | [FAIL](https://github.com/the-grognard-codes/moles-under-the-pitch/pull/863#issuecomment-7969840637) with repeated delivery misses and drift on the clean base |

Both revised candidates met the measured absolute budgets. The #863 rerun used
identical trusted replay inputs on both sides and repeats. Different warnings
on the initial candidate and repeat left replay timing inconclusive.

**Team qualification remains incomplete.** In the revised #862 desktop run,
both validation holdouts exceeded 0.048 ms. The two proportional catalog
slowdowns measured 0.048320 and 0.051175 ms, both below the 0.069 ms screen.
The runner withheld the team verdict. The catalog operation still lacks the
slowdown detection required by the fourth acceptance criterion. The measurements
do not approve team limits or recalibrate any historical threshold.

### Follow-up verification

Before the fingerprint fix, the combined command passed all 52 tests on Linux with Node 26.13.1.
The `local-review-tools` job runs the runner tests, including the fixture
pins, advisory labels, budget attribution and compilation order. All 15 tests
in `runner.test.mjs` and `storage.test.mjs` also passed with the #877 harness
sources. The seed constructors match after the class rename and indentation
change. A change to the seed fixture invalidated both workloads.

A Java 21 smoke check exercised all seven operations with and without delay on
the original JSON service and a synthetic service with the reported typed
signature. All four runs produced the same behavior fingerprint.

The [reviewer's functional check](https://github.com/the-grognard-codes/moles-under-the-pitch/pull/867#discussion_r5086961396)
confirmed that the probe at `9e1fd0e29` compiled and ran with and without delay
on this branch and on the exact #874 head `35595fb95`. All four scenarios
matched in value. Field order in the preparation and join replies differed,
which produced different fingerprints before the fix.

After the fix, all 54 tests in the combined command passed on Linux with
Node 26.13.1. The new tests reproduce the field reordering and check that
changed values, reordered arrays and edits to stored strings still change
the fingerprint. **The revised fingerprint has not been checked against
live #874 captures. Qualified desktop timings for this probe remain unverified.**
