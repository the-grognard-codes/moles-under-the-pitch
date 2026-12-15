# Integrated Browser V2 and format-4 soak

Use this [#765 harness](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/765)
to collect [#682 evidence](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/682).
The maintainer owns the sustained run. [ADR 0014](../adr/0014-match-state-records-and-live-sync.md#budgets) defines the D29 targets.

## Host preparation

Use a clean checkout on a quiet Docker Desktop Windows host with Linux containers,
Compose v2 or newer, Git, Chrome, Node 26 and npm. Reserve several GiB for local
evidence and images. Leave loopback ports 22235 and 23318 free. The ordinary
review stack may stay up. Finish builds and other soaks before measuring.
Keep the host awake and on AC power for the whole window. Windows Modern
Standby disconnects all five sockets even if Docker reports a healthy server.

Use the existing DEV acceptance setup with a refreshed standard gcloud ADC
file and permission to mint test identities through the DEV acceptance signer.
The launcher checks the credential before building. It uses the same
`ACCEPTANCE_SIGNING_SERVICE_ACCOUNT` override as the acceptance stack.
Only synthetic teams and throwaway acceptance accounts belong here.
The launcher contacts Firebase DEV for authentication. All game traffic goes
to the dedicated local server. No hosted game service or existing database is used.

Run from the repository root in PowerShell.

```powershell
npm ci --prefix browser-client
node tools/diagnostics/integrated-soak/run.mjs preflight
node tools/diagnostics/integrated-soak/run.mjs smoke
```

Each command creates a random Compose project, fresh passwords, a new MariaDB
volume and a server built from the checkout. Compose extends the V2 acceptance
profile. Its bootstrap can only reach the database at the dedicated acceptance
port. The server uses the Dockerfile's pinned JDK build stage so the test-only
launcher and jcmd run in the same container. Its heap cap is 768 MiB.
Docker Desktop must allow the project bind mounts. The private run directories
are owned by the invoking user. On native Linux a container running as uid
10001 needs the corresponding bind mount permissions.

The runner assembles local-dev Hosting and uses a loopback proxy scoped to the
test browser. It serves that artifact and forwards the configured game socket
to 22235. A server bind or identity failure stops the run. The browser signs in
five isolated contexts, builds two teams and opens a disposable match.
The test control advances the revision-zero match's retention clock on the
engine worker and runs normal expiry. A coach must receive `MATCH_ABANDONED`.
Preflight then requires live format-4 advances, an authorized transcript
comparison, a confirmed cold restore and the associated worker telemetry.
Before each eviction, both coaches must finish pending movement previews, route
previews and range requests and remain quiet for 150 ms. The wait is capped at
10 seconds. During preflight the launcher checks the correlated server timing
after each load. Only a confirmed warm load permits a fresh eviction and load
at the same revision, up to three attempts total. Missing or inconsistent
telemetry fails preflight. Each attempt has its own request ID. The measured
window never retries a restore at the same revision.
A smoke or sustained run repeats preflight automatically, takes a baseline
heap census and uses fresh identities for the timed window.

## Workload and stopping rule

The smoke window is 15 minutes. For the sustained run select a duration of 15 to 1,440 minutes up
front. This example requests six hours.

```powershell
node tools/diagnostics/integrated-soak/run.mjs sustained 360
```

Before creating a game, both coaches must have an authenticated, open socket
and select their eligible saved team. If either lobby fails to become ready
within 15 seconds, the driver records readiness flags for both coaches in
private `lobby-failure` events and reloads both lobbies once. The retry ends
before game creation. It never repeats creation, joining or starting a game.

The driver includes a separate abandonment probe in the measured window.
If a match ends with 30 seconds or less remaining, all five pages stay
connected through the deadline. The driver starts no further match because
a new match needs time to advance and verify delivery to every recipient.
Two coaches play BB2025 and three spectators watch. Both coaches follow
the same routine movement policy. Every four eligible gameplay revisions
and on entering a half, the driver pauses decisions and requests eviction
through a private file on the test server. It checks the stored generation's
revision and active status, releases resident state on the engine worker and
sends a correlated authorized setup/load through a coach socket. A request
is counted once only when the eviction, active reply, durable revision, half,
match, single native reconstruction and timing agree. A load with no reconstruction and a zero restore timer
is warm. Failed attempts stay in
the event stream with their stage. No control endpoint ships in the server.

Let the window finish. Budget misses remain valid measurements. The report
exits nonzero for incomplete evidence, including a missing terminal probe,
missing heap evidence, unhealthy containers, drift, missing verified recipients,
unattributed throttling or missing cold samples in either half. Sustained
evidence also requires at least 100 qualifying active cold restores in each half,
multiple matches and two finished matches. Evaluate native restore p99 ≤ 60 ms
separately in each half. A smoke can finish with an insufficient verdict for
either half. The pooled p99 is descriptive only. Extend the next run if a group still
lacks the samples needed for its percentile. A complete workload can still
have insufficient full-time or keyframe samples. Review gaps, disconnects,
failures and rate limits before proposing acceptance. Never pool different
builds or infer a p99 target from the smoke.

The independent [focused restore check](operating-envelope-runbook.md#focused-format-4-cold-restores-765)
uses a disposable MariaDB project and the Firebase SDK test double. It can
run without the five-account setup.

```bash
bash tools/diagnostics/storage-gate/run.sh --restore-samples
node --test tools/diagnostics/storage-gate/restore-report.test.mjs tools/diagnostics/integrated-soak/report.test.mjs
```

## Evidence and interpretation

The launcher prints its ignored `.tools/soak-*` directory and removes only its
own Compose project and volumes on exit. After an interruption identify the
project from `run.json` and inspect the project name before removing anything.
Keep the entire directory private. The heap dump, raw server log, driver logs,
control files, credentials and browser events can contain sensitive data.
Share only the generated `summary.md`. Regenerate it from the same checkout.

```powershell
node tools/diagnostics/integrated-soak/report.mjs .tools/soak-EXAMPLE
```

- `run.json` holds revision and dirty state, server image and game bundle
  hashes, runtime versions, schema, configuration and container outcome.
  `browser.jsonl` contains the UTC window, applied and verified revisions,
  request IDs, request types, operations, errors, browser durations and attempts.
  A client recovery means the same page re-authenticated, rejoined its live
  match and applied the previous or a newer revision. The summary counts these
  recoveries and the harness's page reloads separately. It also shows how many
  reloads restored delivery and marks client recoveries as untracked in older
  evidence. Each page paces transcript checks and sends a diagnostic probe at
  match start.
- The server appends stdout and stderr directly to the private `server.log`
  bind mount from startup. Docker log rotation cannot discard the beginning
  of the run. The server user must be able to write that file. Inspect it
  locally for startup failures. The preflight directory holds a snapshot.
  Use the worker interval within the
  window. The `nativeRestores` count identifies the request that reconstructed
  its match, including a preview that raced the intended load. Only the
  correlated setup load can qualify. Compare the private preflight
  `restoreAttempt` and `preflight-load` events by request ID.
  The report separates browser completions from server-confirmed finishes
  and missing load timings from invalid samples. Missing timings for applied
  revisions, accepted restores or browser completions fail the telemetry
  check even when the retained samples meet the minimum counts.
  Queue wait precedes worker handling. Native restore stops at native
  reconstruction. Durable decision time uses the checkpoint span. The
  5 ms p99 budget uses `liveDeliveryMs` for two coaches and three spectators
  outside the commit. Record `coachOfferMs`, `publicationMs` and the broader
  `projectionDeliveryMs` separately. These spans overlap. A missing or nonpositive
  live timer on a confirmed move leaves that half's verdict insufficient and
  fails telemetry coverage. The live timer does not measure
  network receipt or paint. Only revisions applied in all five browser contexts
  qualify. A delivery timeout prompts one reload of the affected page. This
  does not repeat the decision or qualify the timed-out delivery. A revision
  still missing after recovery makes the evidence incomplete.
- Compare the maximum persisted snapshot bytes per half within each match.
  Report the largest late/early ratio. `records.tsv` holds revision and
  keyframe presence from compact_record. Check continuity from zero and a
  keyframe exactly every 32 revisions. Tail maxima use retained record count
  and encoded bytes including envelopes. Both caps must hold.
- Worker failure durations use the ADR 0006 two-second ceiling. Browser
  timeout durations include the network and queue. Median and nearest-rank
  percentiles use the storage gate's statistics. Each p99 requires 100
  observations in that group. The [ADR 0014 comparisons](../adr/0014-match-state-records-and-live-sync.md#budgets)
  came from the #650 prototype and different workloads.
- Baseline and final `census.json` retain the top 50 ranked classes and
  timestamps after at least ten quiet seconds. `heap/end.hprof` is the single
  end dump. The test JVM exits on OOM. Keep both the process outcome and
  browser quarantine replies when investigating interrupted runs.
