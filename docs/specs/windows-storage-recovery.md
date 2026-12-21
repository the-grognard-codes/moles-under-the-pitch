# Windows storage gate investigation

[Investigation #818](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/818) · [Capture and attribution #857](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/857) · [New evidence and outcome](windows-storage-recovery-outcome.md)

## Historical evidence

The [Windows controls and exclusions](live-delivery-latency.md#windows-controls) record two separate attempts. The full-time watch returned `PERSISTENCE_FAILED` with 106.45 ms of local authorization and zero live time. Watch failure frequency was **1/3 instrumented attempts** (the failure, T1 and T2) and **0/7 stock attempts** (W1–W6 and the rerun). One of those seven stock attempts had a deferred reload on early move 6. Keep the series separate.

**The 887-revision rerun remains HOLD.** The [published audit](live-delivery-latency-outcome.md#original-windows-worker-verification) counts it among completed summaries. Neither that account nor the exclusions give its Java exit or slot-level evidence. A zero exit from the [workload](../../ffb-server/src/test/java/com/fumbbl/ffb/server/match/StorageAcceptanceWorkload.java#L206) would support five-recipient continuity after recovery, matching final coach results and pages, and terminal rewatch assertions through revision 887. It would still take the frame counters to establish exact spectator change totals. The Java exit, those checks for this run, the trigger and the recipient are **unverifiable** from the available record. A reported finish alone cannot establish uninterrupted delivery.

## Controls from [PR #856](https://github.com/the-grognard-codes/moles-under-the-pitch/pull/856)

20 December 2026, Windows 11 Home build 26300, native Temurin 21.0.13+9 (16 available processors), Maven 3.9.9, G1 with a 768 MiB maximum heap, MariaDB 11.8.9 on loopback and Chromium 151.0.7922.34. The desktop was shared with Chrome, Discord and Docker Desktop. Gates ran serially without deliberate competing load. Per-request CPU contention was not measured.

The base was `cee783ca10c85d8943d29ea1e7d2c4a5993c35da`. Compared with b39b4a623, the workload, JDBC, authorization and publication code were unchanged. The only server main-source difference was a SetupSession constructor overload that retains the default dice source. These runs used normal Windows access without the earlier restricted worker's path substitutions. All runs kept browser timing and GC logging enabled.

The [W series](live-delivery-latency.md#windows-controls) used a Ryzen 7 5700X (8 cores, 16 threads), 32,693 MiB visible memory, Node 26.12.1, Windows 11 Pro build 26300 and Temurin 21.0.11+10. **The #856 CPU model, visible memory, Node version and physical host identity are unverifiable.** Its Home edition, different JDK update and unrestricted paths confound comparison. Do not pool those results. The five IDs below are stable aliases for the rows at `eb60eb5e`. The original local capture directory names were never published and are unverifiable.

### Results

**One mechanism can produce both symptoms.** In separate runs, a pause during connection cleanup after a publication authorization read caused both outcomes. This establishes sufficiency only. Neither historical run recorded the exception site. Other SQL failures can follow the same paths, and an unrelated delayed publication can increment the same repair count. There is no evidence here of a lost commit or a reason to change the gate.

| Attempt | Five-client revisions | Incidental reloads | Java / Chromium | Unchanged gate |
| --- | ---: | ---: | --- | --- |
| 856-S1 · Stock 1 | 884 | 0 | pass / pass | PASS |
| 856-S2 · Stock 2 | 892 | 0 | pass / pass | PASS |
| 856-W · Terminal watch delay | 891 before repetition failure | incomplete | fail / pass | HOLD |
| 856-R · Move 6 delay | 891 | 1 | pass / pass | HOLD |
| 856-P · Probe without delay | 893 | 0 | pass / pass | PASS |

Neither symptom occurred in two consecutive stock attempts (3,084 timed watches combined). Each forced symptom occurred once in one targeted attempt. Neither symptom recurred in the single unforced diagnostic control. The forced cases establish a mechanism only. Playback passed the deliberate outside-tail repair even in the incomplete watch run because the long-match result was already available.

### Watch

The first terminal rewatch after the long match took 2.34 and 2.04 ms of local authorization in stock runs. Across all stock watches the maximum was 6.19 ms. In the delayed run, envelope-1706 waited 0.08 ms in queue and spent 113.76 ms handling, including 110.89 ms across four local checks and zero live time. The single engine worker paused 105.92 ms inside the [50 ms connection cleanup timer](../../ffb-server/src/main/java/com/fumbbl/ffb/server/db/JdbcRequestConnections.java#L306). About 1,890 ms remained of the two-second request budget. `Bounded.close` threw `SQLTimeoutException` (08000) and `repeatFullTime` received `PERSISTENCE_FAILED`. The watch failed closed after both coaches had read matching results.

### Move 6

The same pause (105.92 ms, 1,809 ms remaining) in the home coach's post-commit grant produced `SQLTimeoutException` in `Bounded.close`. Move 6 used 121.28 ms of local authorization versus 8.23 and 9.22 ms stock. Home got `coachReceipt` and loaded revision 6 via `early-move-6-delivery-repair-1` (35.40 ms handling). Away received the expected coach record. Spectators 1, 2 and 3 each received revision 6 directly. No failed payload attempt or delayed notice was observed. All five reached 7 with home back on `coachOffer`. The workload checked each revision through 891. Each spectator received 891 changes. All three terminal watches verified full time at the final revision. Both coaches read equal results and final transcript pages. The reload was the only failed gate check. This was bounded recovery with a gap in direct delivery.

Both injections coincided with a MariaDB aborted-connection warning within the same wall-clock second. Both stock runs also logged an aborted connection near teardown, so the warning alone cannot diagnose the cause.

## What the two signals mean

A terminal watch first reads the public record, then [authorizes the snapshot](../../ffb-server/src/main/java/com/fumbbl/ffb/server/local/ActiveMatchPublisher.java#L106). An SQLException there reaches [the adapter](../../ffb-server/src/main/java/com/fumbbl/ffb/server/local/BrowserV2Adapter.java#L601) as `PERSISTENCE_FAILED`. A `PublicationDeferred` there produces `RATE_LIMITED`. Even successful watches can have zero live delivery time. Local authorization adds multiple spans, so 106.45 ms alone cannot identify a query, timeout or failed write.

For the acting coach, [`acknowledgeCommit`](../../ffb-server/src/main/java/com/fumbbl/ffb/server/local/ActiveMatchPublisher.java#L247) runs after durability. A failed grant can yield an accepted `coachReceipt` without a board. The workload then loads the authoritative revision. The same repair counter also covers a peer or spectator receiving `publicationDelayed` and reloading. The intentional outside-tail playback repair is a separate check.

## Repeat the capture

Use the [native Windows procedure](live-delivery-latency.md#reproduce-and-audit) and the [single-attempt runner](../../tools/diagnostics/storage-gate/windows.ps1). Work from a clean disposable checkout with the pinned JDK, Maven 3.9.9, Node 26, Playwright Chromium and PowerShell 7.2 or later. Use the official [MariaDB 11.8.9 Windows x64 ZIP and checksum list](https://archive.mariadb.org/mariadb-11.8.9/winx64-packages/). Verify SHA-256 before extracting. The ZIP used here had digest `830c46727d9278eae212ae3eca44eeb9e71b2a68704e95f344a64fba7b1963f5`.

Predeclare two independent budgets. For #857 we chose **at most three serial observe attempts per symptom**, ending each search on its first spontaneous terminal WATCH persistence failure or incidental reload respectively. Finish a run normally, retain partial failures and stop when both searches end. Count each launched workload against each still-open budget. Report terminal reach and completed runs separately. Never substitute a forced attempt or a stock run for an observe attempt. Avoid overlapping builds and capture any competing load or host differences.

```powershell
npm ci --prefix browser-client
npm run assets:sync --prefix browser-client
mvn -B -pl ffb-server -am test-compile
$gate = 'tools/diagnostics/storage-gate'
$options = @{ MariaBin = '.tools/mariadb-11.8.9-winx64/bin'; Revision = (git rev-parse HEAD) }
& "$gate/windows.ps1" @options -Mode stock

$probe = node "$gate/probe/prepare.mjs" $options.Revision
if ($LASTEXITCODE) { throw 'Probe placement failed' }
mvn -B -f "$probe/pom.xml" -pl ffb-server -am test '-Dtest=StorageTraceTest,PublicationAuthorizationTest' '-Dsurefire.failIfNoSpecifiedTests=false' '-DargLine=-Dstorage.trace=observe'
if ($LASTEXITCODE) { throw 'Probe tests failed' }
node --test "$gate/probe/*.test.mjs"
if ($LASTEXITCODE) { throw 'Probe evidence tests failed' }

# Run each control separately. Expect HOLD and check the reason.
& "$gate/windows.ps1" @options -ProbeRoot $probe -Mode receipt-close
& "$gate/windows.ps1" @options -ProbeRoot $probe -Mode watch-close
& "$gate/windows.ps1" @options -ProbeRoot $probe -Mode notice

# One attempt. Inspect the evidence before repeating within the remaining budgets.
& "$gate/windows.ps1" @options -ProbeRoot $probe -Mode observe
# Set $capture to the printed .tools/storage-gate-... directory for each diagnostic run.
node "$gate/probe/audit.mjs" $capture

# For watch-close only, use the adjacent S1 and S2 IDs from that run.
# These example IDs belong to watch-close-d443797b74.
node "$gate/probe/watch-timing.mjs" $capture envelope-1622 envelope-1623
```

The builder records HEAD and Git status in the copy's `source.json`. The runner checks the supplied revision against HEAD and checks the probe's revision and status before database startup. Each capture records `checkout-status` and labels working tree changes. For an export without `.git`, supply the known full source revision in `$options.Revision` to both commands. The runner labels status unavailable. These checks cannot verify an export, detect edits inside the disposable copy or distinguish edits that leave the same Git status. Always prepare a fresh copy from a clean source.

The [WATCH timing check](../../tools/diagnostics/storage-gate/probe/watch-timing.mjs) reads only the selected terminal grants. It locates the arm inside connection cleanup, pairs expiry and disarm by serial across threads, checks that the sleep fits inside the timer and reads the remaining budget at cleanup end. It prints the [comparison rows](windows-storage-recovery-outcome.md#replacement-forced-control) without modifying the gate. Verify the S1 full-time observation, S2 exception and adjacent request IDs against the audit and `run.log` before publishing. If any marks are missing or inconsistent, retain the evidence and withhold the comparison.

The [builder](../../tools/diagnostics/storage-gate/probe/prepare.mjs) copies only the Maven inputs it needs under ignored `.tools/watch-*` and checks each source anchor. Keep the stock JVM free of the overlay. For restricted workers see [path accommodations](live-delivery-latency.md#reproduce-and-audit). The runner accepts extra Maven arguments as `-MavenOptions` and JVM flags as `-JvmOptions`. It creates a fresh random password, schema and private data directory per attempt, binds only to loopback on a free port with a 256 MiB packet limit, selects `OperatingEnvelopeTest#storageAcceptance` with G1, 768 MiB, browser timing and GC/safepoint logs, then shuts down its instance. It runs Chromium when playback input exists and calls the [unchanged report](../../tools/diagnostics/storage-gate/report.mjs) even after a failed workload. A nonzero gate exit can mean HOLD. Inspect `summary.md`, `java.exit` and `browser.exit` separately.

**Keep each directory private**, including incomplete attempts. Restrict the checkout and process visibility to the operator. Retain the matching probe copy, source revision, mode, tool versions, trace, timing, GC logs, exit files, workload and original summary together under the printed ID until triage. Keep secrets, command lines, database files, raw messages, screenshots and playback fixtures off GitHub and out of CI artifacts. Remove disposable database files after shutdown and discard local evidence after the owners finish comparing runs. Publish only sanitized IDs, aggregate checks and selected pseudonymous event timings.

## Probe map

[StorageTrace](../../tools/diagnostics/storage-gate/probe/StorageTrace.java) is local to the copied reactor. Use one Maven invocation and a fresh test JVM per capture. The worker, deadline thread and writer share a static event queue, slot map and one-shot injection state for that JVM's lifetime. The ordinary gate has no probes. In observe mode logging is on, all injections are off. A separate writer drains events during the workload and on assertion failure. Sort `trace.tsv` numerically by the first column before comparing threads. Fields are monotonic ns, thread CPU ns, remaining worker budget ns, thread, synthetic request ID, slot, revision, stage and event. A negative value denotes unavailable data. The sampler records the worker's CPU, Java state and JVM uptime about every 5 ms. It cannot distinguish a runnable but descheduled thread from active CPU work on its own.

- [Adapter](../../ffb-server/src/main/java/com/fumbbl/ffb/server/local/BrowserV2Adapter.java#L601) starts correlation after request selection and records WATCH SQL exceptions before returning the normal failure. [Watch](../../ffb-server/src/main/java/com/fumbbl/ffb/server/local/ActiveMatchPublisher.java#L54) labels initial spectator transcript access, the authorized terminal page, each reauthorization callback, active access/view, watermark and STATE grant separately. A successful callback returns to the page label. [Missing snapshots](../../ffb-server/src/main/java/com/fumbbl/ffb/server/match/V2MatchAccess.java#L41) have a dedicated marker even when SQL state is absent and vendor code is zero. The [post-commit catch](../../ffb-server/src/main/java/com/fumbbl/ffb/server/local/ActiveMatchPublisher.java#L259) records the failure before the receipt. Each cause keeps its class, allowlisted message or redaction, available SQL metadata and first project frame. Stack line numbers refer to the retained copy.
- [JDBC](../../ffb-server/src/main/java/com/fumbbl/ffb/server/db/JdbcRequestConnections.java#L306) brackets checkout, pooled checks including optional idle validation, statement operations, buffered row getters and cleanup. Breaker labels give state and failure count. Pair socket arm, expiry (including stale expiry) and disarm by serial number across worker and [timer](../../ffb-server/src/main/java/com/fumbbl/ffb/server/db/JdbcDeadlineSocketFactory.java#L42). Compare the preceding successful terminal watch using its own request ID in `run.log`. Subtract the median of sampler monotonic ns minus uptime ms × 1,000,000 from event ns to align with `gc.log`. Intersect with pause end minus duration and safepoint end minus total separately. Do not add overlapping intervals. Allow for millisecond uptime rounding, CPU counter granularity and sampling gaps.
- The two close controls consume a one-shot flag inside connection cleanup after arming the timer. They sleep the worker for 105 ms at S2’s first terminal grant (leaving S1 as a control) or the acting coach’s `early-move-6` grant. The timer can expire while the worker sleeps. A JVM-wide stop can stall both. If disarm runs first on resumption it advances the generation, so a late expiry does nothing. A long GC pause alone cannot establish cancellation.
- The harness binds C1/C2 and S1–S3 through synthetic authentication request numbers. The other-match viewer stays separate. [PublicationDelivery](../../ffb-server/src/main/java/com/fumbbl/ffb/server/local/PublicationDelivery.java#L118) retains the originating request and revision across ticks. Check per-slot eligibility, counted failures (count shown before increment), grant, enqueue, actual client observation, accepted load/watch and next revision. The notice control throws a synthetic read error only for S3’s move 6 payload after authorization. The existing retry and notice code decides what happens next. The [audit](../../tools/diagnostics/storage-gate/probe/audit.mjs) checks long-match progress, repairs and frame totals against the workload. The intentional revision 27 to 100 playback gap has a separate marker. A partial run stays incomplete even with successful playback.

## Verification and ownership

- Storage maintainers own the next spontaneous WATCH capture under [#818](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/818) and [#857](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/857). Preserve an adjacent control, exception chain, exact stage, deadline and scheduling evidence before proposing a timeout change.
- Live-sync maintainers own recipient attribution under [#818](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/818) and [#857](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/857). Escalate gaps, conflicting final state or unbounded retries separately. [#519](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/519) covers delayed-publication retries, supersession and client backoff. Direct WATCH failures and correlated receipts bypass that notice path. No historical repair count establishes a #519 defect.
