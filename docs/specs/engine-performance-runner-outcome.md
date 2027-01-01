# Desktop performance comparison

[Native Ubuntu runner #881](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/881) · [Original runner #865](engine-performance-runner.md) · [ADR 0015](../adr/0015-engine-separation.md#baselines-and-run-conditions) · [Calibration #878](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/878)

Run from a **clean, trusted checkout** at the repository root on native Ubuntu.
Use the Bash launcher for the desktop lock. The Windows and WSL2 launcher has been retired.
The [native Ubuntu baseline](engine-ubuntu-baseline-outcome.md) sets the limits for the reference desktop.
The trusted runner applies those limits to every base and candidate run.
Training rates must meet or exceed their minimums. All other values must be
at or below their maximums. Neither measured revision nor the plan sets these limits.

## Choose a comparison

- **Each engine PR** uses the short comparison across worker, replay, storage,
  cold restore, teams and training. Allow about 25 minutes. A signal requires
  a slowdown over 10% in all three pairs for the same operation. Expect a
  false signal somewhere in roughly one comparison in five. The estimate
  comes from 5 of 24 overlapping groups in [#889](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/889).
  Three pairs also miss intermittent budget breaches more often than ten.
- **Follow up each short finding** in a new session using the command in
  the terminal or report. It measures just that workload with fresh base
  runs and the full rule of over 10% in at least nine of ten pairs.
  Neither short runs nor follow-ups inject slowdowns. Compare reports by
  hand. Check that the revisions still match, since PR mode resolves the
  open PR again. If they changed, start a new short comparison. A clean
  follow-up means that finding did not repeat. It cannot clear another
  workload. Apply [ADR 0015](../adr/0015-engine-separation.md#measuring-a-slice)
  to repeated findings and budget misses.
- **Run the full comparison** with all six workloads and injected slowdowns
  after about every five engine separation merges. Compare current `main`
  against the `main` measured at the previous milestone to catch accumulated
  drift. Also run it for the final check in #850 and after changes to comparison
  or measurement code, the baseline or the reference desktop. Allow about
  2 hours 40 minutes. Keep the previous milestone commit and both reports.

## Prepare the desktop

1. Check the [reviewed host record](../../tools/engine-performance/host.mjs).
   The reference machine has a Ryzen 7 5700X, 16 logical processors, 30,988 MiB,
   Ubuntu 26.04.1 LTS, kernel 7.0.0-56-generic and ext4 storage.
   Install Git, Bash, OpenSSL, util-linux (including flock, findmnt and lsblk),
   bubblewrap with usable user namespaces, Node 26.7.0 with npm,
   Temurin JDK 21.0.11+10 and Apache Maven 3.9.9. Set JAVA_HOME and put
   the matching java, javac, jar, mvn, node and npm on PATH.
2. Use local Docker Engine with Compose 5.8.1. The stock gate pins MariaDB
   11.8.9 by digest. Keep Docker's local volumes on the same drive across runs.
   The runner maps Docker's volume mount to its backing disk through findmnt
   and lsblk. Check `databaseDrive` before comparing reports. It records kernel
   device names without filesystem paths, drive serials or UUIDs.
3. Install Chromium 151.0.7922.34 with `npm ci --prefix browser-client` and
   `(cd browser-client && npx playwright install --with-deps chromium)`.
   Use the default browser cache or set PLAYWRIGHT_BROWSERS_PATH.
4. Fetch the public repository's main branch with full history into
   `origin/main`. Named comparisons check both full commit IDs against that
   tip before and after measurement. The report keeps the starting tip.
   An advance is harmless if both commits remain on main.
   A detached checkout without the ref can verify history through the
   reviewed main snapshot `e42e6d281`. PR mode queries the public GitHub API
   without credentials, requires an open same-repository PR and rechecks
   its head, target and merge base at the end.
5. Stop the dispatcher and all other containers before measurement. Pause
   builds, training and other load. The runner refuses a busy or unavailable
   Docker engine. It names running containers only in the local terminal and
   saves their count. Check the one-, five- and fifteen-minute load averages
   at startup and for each run. An unqualified host gives INCONCLUSIVE with
   the differing fields.

## Short comparisons and follow-ups

Use the built-in settings from the trusted checkout. The runner records
them before building. Use one mode per invocation, without `--profile`
or `--plan`. Substitute the open PR number or full commits on main.

```sh
runner=tools/engine-performance/launch.sh
bash "$runner" --pr 874 --short --plan-only
bash "$runner" --pr 874 --short

# Example for a cold restore finding
bash "$runner" --pr 874 --follow-up restore

# Time a short self-comparison and record the duration and verdict
tip=$(git rev-parse origin/main)
time bash "$runner" --base "$tip" --candidate "$tip" --short
```

The follow-up names are `worker`, `replay`, `storage`, `restore`, `teams`
and `training`. In particular, `--follow-up storage` excludes cold restore.
Use `--deadlines` for named comparisons requiring worker deadline cases.

## Record the full plan first

Save this approved #878 plan outside the checkout before measuring.
Use `--plan FILE` for the full comparison. Only exact matches for the two
plans in the trusted runner can pass. Other valid settings are diagnostic.

```json
{
  "pairs": 10,
  "rule": { "percent": 10, "requiredPairs": 9 },
  "falseAlarmRate": 0.05,
  "delaysMs": { "storage": 10, "restore": 10, "training": 5000, "replay": 1 }
}
```

Each workload runs one base then one candidate per pair, with a fresh
invocation each time. For each operation the runner counts pairs whose
slowdown strictly exceeds `percent` of that pair's base. A higher latency or
lower throughput is slower. At least `requiredPairs` hits give a relative
signal. The false-alarm rate is a fraction across the whole comparison.
Verify it with self-comparisons. Recording it does not establish that rate.
A percentile with at most two observations at or above its nearest rank
in any run is warning-only. Absolute budgets retain their own sampling rules.

The runner copies the exact bytes to `plan.json` before building and includes
the settings, SHA-256 and run order in the evidence. It checks the original
file (when supplied) and copy before each capture and after the final revision check.
A missing, invalid or changed plan invalidates the comparison. Never edit
a plan in place during a run.

## Commands for #878

Set PLAN to the saved plan. Preview all three comparisons first. This reads
local Git blobs and prints full revisions, workload lists, order, changed
harnesses and gaps without running builds, Docker or measured code.

```sh
PLAN="$HOME/engine-performance-plan.json"
bash tools/engine-performance/launch.sh --plan "$PLAN" --plan-only --878
```

Once the measurement plan is settled, run each command separately on the
idle reference machine. Keep every report, including inconclusive runs.

```sh
baseline=dbe384101c9e729a0f1fe85822685794775acd46
worker=1587e31a36fb37990f9f72b8254565f852a5b176
beforeTeams=5a0326346b7e8f636e44b09167bd6e55c90c4406
teams=4325e189f1305fff5974b3ad66278322d60839c7
runner=tools/engine-performance/launch.sh

# First establish the native baseline and check false alarms and delay detection.
bash "$runner" --plan "$PLAN" --base "$baseline" --candidate "$baseline" --profile full

# Remeasure #863 with candidate deadline assertions, then #862.
bash "$runner" --plan "$PLAN" --base "$baseline" --candidate "$worker" --profile worker --deadlines
bash "$runner" --plan "$PLAN" --base "$beforeTeams" --candidate "$teams" --profile teams

# For a PR requiring full verification, substitute its number.
bash "$runner" --plan "$PLAN" --pr 874 --profile full
```

Use `--plan-only` on any individual command to preview its scope. For a PR
whose commits are missing locally the preview reports a harness gap.
Measurements fetch public snapshots into a separate cache. The full profile
includes worker, replay, storage, cold restore, teams and training. The worker
profile omits teams and the teams profile omits training. The diagnostic
profiles are replay, training and storage (including restore). A partial
diagnostic cannot clear a broader change.

## Controls and evidence

- In the full comparison each relative workload follows its real pairs with the same number of
  unchanged-base control and delayed-base pairs. These never enter the
  candidate comparison, native limit checks or absolute budget totals. Identical outcomes and
  the same decision rule are required. Check every missed target. A missing
  injection or a failed capture leaves a gap and cannot yield PASS.
- The [delay agent](../../tools/engine-performance/fixtures/DelayAgent.java)
  uses the existing Byte Buddy dependency inside the trial sandbox. Both
  controls load it, with zero delay for the first. It waits inside the replay
  decision timer, each training JVM startup, the storage checkpoint span or
  the cold recovery span. The report retains call counts. Check decision
  p50, all three throughput rates, ordinary write p99 in each half and
  cold worker p90 in each half respectively. Every target must signal.
  With 148 restores per half, native restore p99 has only two tail
  observations and can only warn on relative changes. Its absolute budget
  still applies. The [team probe](../../tools/engine-performance/fixtures/teams/README.md)
  adds one measured call duration per operation. All seven operations must
  signal in full comparisons. Each `teams.<operation>.meanOfScenarioMedians`
  averages four medians in milliseconds. Each median averages the middle
  two of 60 timings grouped by scenario in probe order. The
  [recalculated limits](engine-ubuntu-baseline-outcome.md#team-operations)
  apply only to these values. Older `teams.*.p50` reports pooled all 240 samples.
  Worker assertions have only absolute budgets.
- Read `report.md` and schema 2 `result.json` in the printed evidence
  directory. Keep raw build logs, JUnit XML and trial directories private.
  The controller posts nothing. Only reviewed code should be measured.
  Builds and probes retain separate bubblewrap namespaces, private homes,
  synthetic fixtures, selected toolchains and trial mounts. The trusted
  parent manages Git and Compose. Network access remains for downloads
  and loopback tests. Disposable build directories are removed at the end.
- Storage and restore require reviewed fingerprints for both measured
  revisions and the controller. Stage 0's nested fixture can only be
  measured against itself. The #877 and #828 sets can also be compared
  with each other. They differ only in how the mock server starts after
  `MatchTurnFixture` builds the same seed documents. Each sample retains
  its own `sourceFingerprint`, checked against its revision before using
  the base workload identity for comparison. This includes delay controls.
- For [#831](engine-match-configuration-outcome.md), the Teams probe checks
  the exact four-scenario fingerprint for the configured writer. The only
  differences from #878 are the private preparation version and the appended
  exhibition configuration. The raw observations and their digest stay in
  `teams.json`. Configured trials retain that digest in `sourceFingerprint`
  and compare against the original workload and limits.
- For [#828](engine-registration-outcome.md), the runner pins both versions
  of the affected replay and training fixtures and the new `StartupFixture`.
  All other harness files must agree across that change. The preview flags
  `startupTransition` and the report lists the changed paths. Each build
  runs its own server setup. Replay outcomes and training decisions still
  have to match the native baseline.
- For a separate replay driver change such as #863, the controller can
  supply the same launcher, driver and probe to both builds. The trusted
  sources must match one complete side apart from the pinned #828 setup.
  Review changed worker tests and check the candidate retains deadline
  cases present on the base.

## Reading the result

- **PASS (exit 0)** requires an approved plan, all scheduled pairs with matching
  behavior, no paired signal, no blocking limit breach, no budget miss and
  detection of every targeted slowdown in full mode. Replay, teams and training must also
  match their #878 fingerprints. The report identifies the reviewed storage
  and restore harnesses. Worker runs need all required assertions, including
  applicable deadline cases, and have no timing controls. **Review changed
  worker assertions even after PASS.** Every planned workload must pass and
  host, plan, revision and harness checks must succeed. In plan-only mode
  exit 0 means the inspection completed.
- **INCONCLUSIVE (exit 2)** covers gaps in evidence, an unapproved plan or
  fingerprint, and missed controls. Correct those issues before rerunning.
  For a paired signal, a single budget miss or any run outside a blocking
  limit, repeat the workload in a separate session with a fresh base.
  Compare reports by hand. One session cannot establish a repeated regression.
  If only the candidate is outside again, hold and investigate the change.
  If the base is outside, investigate drift first. Warning-only percentiles
  appear in the report but cannot signal or block PASS on their own.
- **FAIL (exit 1)** means the same absolute budget was missed more than
  once on the same side. Any such workload fails the report, even if another
  check also reports an error. Inspect base-only, candidate-only and shared
  misses separately. For shared intermittent latency misses follow
  [ADR 0015](../adr/0015-engine-separation.md#measuring-a-slice), including
  frequency, severity, an issue with rate and owner and maintainer acceptance.
  Wrong outcomes, failed recovery and breaches of the 2,000 ms ceiling always
  hold the change. No automatic waiver is available.

## Native runner verification

```sh
node --test tools/engine-performance/*.test.mjs tools/diagnostics/storage-gate/restore-report.test.mjs tools/test/engine-replay.test.mjs computer-player/test/training-determinism.test.mjs
```

The #881 worker rehearsal resolved all four commits, found Stage 0 storage
and restore on both sides of every pair and selected the trusted replay
driver for #863. All 60 tests in the command above passed on Node 26.13.1.
They cover the host, recorded plan, alternation, ancestry, harness pins,
slowdown decisions and budget attribution. Both `mutp-ci local-review-tools`
and `mutp-ci baseline` passed. The jobs skipped a Windows-only mount test
and an opt-in Chromium viewer-expiry test respectively.

For #863, the worker compiled the trusted `RecordedMatch` and `ReplayProbe`
sources matching `1587e31a3` against the Java 21 build of `dbe384101`.
Plain and delayed captures each completed both integrity passes and one
trial with 932 decisions, 284 draws and a restore at revision 465.
Both matched the pinned corpus. The delayed capture recorded 2,796 calls.

A Java 21 smoke check exercised the checkpoint, restore and training hooks.
All seven team operations ran with matching behavior fingerprints
with and without delay. These checks verify injection on the worker.
**Native desktop calibration, the two remeasurements and approval remain
with #878.** No production code or absolute budget changed.

## Archived WSL2 limits and results

The following limits are historical only. The native runner has no code
path that applies them. See the [original](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/792#issuecomment-7926161979)
and [qualified](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/792#issuecomment-7933937936)
Stage 0 results and [accepted reference](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/822#issuecomment-7939545526).

Replay elapsed was 14.5 s. Phase p50 limits in ms were activation 10.4,
decision 0.7, step 1.5, offer 0.4, record encode 0.3, checkpoint write 1.3,
record decode 0.1 and restore 12.7. Training minima in matches/min for
1/1/1, 1/2/50 and 2/1/50 were 6, 7.6 and 9.7 respectively.

| Storage or restore operation | Historical limit (ms) |
| --- | ---: |
| liveOfferP50 | 11.0 |
| sessionApplicationP50 | 12.0 |
| earlyKeyframeWorkerP90 | 67.1 |
| earlyKeyframeDeliveryP90 | 2.0 |
| lateKeyframeWorkerP90 | 51.8 |
| lateKeyframeDeliveryP90 | 0.9 |
| earlyRestoreLoadWorkerP90 | 48.6 |
| lateHistoryWorkerP90 | 27.9 |
| earlyOrdinaryWriteP99 | 18.1 |
| earlyKeyframeWriteP99 | 14.0 |
| lateOrdinaryWriteP99 | 16.2 |
| lateKeyframeWriteP99 | 18.6 |
| earlyOrdinaryWorkerP99 | 89.4 |
| lateOrdinaryWorkerP99 | 60.9 |
| earlyOrdinaryDeliveryP99 | 4.7 |
| lateOrdinaryDeliveryP99 | 1.5 |
| earlyFullTimeWorkerP99 | 37.5 |
| lateFullTimeWorkerP99 | 44.9 |
| otherMatchWorkerP99 | 10.8 |
| earlyNativeRestoreP99 | 18.7 |
| lateNativeRestoreP99 | 25.8 |
| earlyColdWorkerP90 | 41.3 |
| lateColdWorkerP90 | 39.2 |

### Historical validation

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
The original report test used the following deterministic inputs for each of list, load, edit, validate,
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
