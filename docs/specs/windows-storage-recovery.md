# Windows storage gate investigation (#818)

The [original Windows runs](live-delivery-latency.md#separate-diagnostic-runs) were separate attempts. Only the published observations were available here. One instrumented full-time watch failed and one of seven stock runs needed an early move 6 reload. The 887-revision run remains **HOLD**. Neither its recipient nor its reload trigger can be recovered from the published count.

## Environment and controls

20 December 2026, Windows 11 Home build 26300, native Temurin 21.0.13+9 (16 available processors), Maven 3.9.9, G1 with a 768 MiB maximum heap, MariaDB 11.8.9 on loopback and Chromium 151.0.7922.34. The desktop was shared with Chrome, Discord and Docker Desktop. Gates ran serially without deliberate competing load. Per-request CPU contention was not measured.

The base was `cee783ca10c85d8943d29ea1e7d2c4a5993c35da`. Compared with b39b4a623, the workload, JDBC, authorization and publication code were unchanged. The only server main-source difference was a SetupSession constructor overload that retains the default dice source. These runs used normal Windows access without the earlier restricted worker's path substitutions. All runs kept browser timing and GC logging enabled.

## Results

**One mechanism can produce both symptoms.** In separate runs, a pause during connection cleanup after a publication authorization read caused both outcomes. This establishes sufficiency only. Neither historical run recorded the exception site. Other SQL failures can follow the same paths, and an unrelated delayed publication can increment the same repair count. There is no evidence here of a lost commit or a reason to change the gate.

| Attempt | Five-client revisions | Incidental reloads | Java / Chromium | Unchanged gate |
| --- | ---: | ---: | --- | --- |
| Stock 1 | 884 | 0 | pass / pass | PASS |
| Stock 2 | 892 | 0 | pass / pass | PASS |
| Terminal watch delay | 891 before repetition failure | incomplete | fail / pass | HOLD |
| Move 6 delay | 891 | 1 | pass / pass | HOLD |
| Probe without delay | 893 | 0 | pass / pass | PASS |

Neither symptom occurred in two consecutive stock attempts (3,084 timed watches combined). Each forced symptom occurred once in one targeted attempt. Neither symptom recurred in the single unforced diagnostic control. These are mechanism tests, not rate estimates. Playback passed the deliberate outside-tail repair even in the incomplete watch run because the long-match result was already available.

### Watch

The first terminal rewatch after the long match took 2.34 and 2.04 ms of local authorization in stock runs. Across all stock watches the maximum was 6.19 ms. In the delayed run, envelope-1706 waited 0.08 ms in queue and spent 113.76 ms handling, including 110.89 ms across four local checks and zero live time. The single engine worker paused 105.92 ms inside the [50 ms connection cleanup timer](../../ffb-server/src/main/java/com/fumbbl/ffb/server/db/JdbcRequestConnections.java#L305). About 1,890 ms remained of the two-second request budget. `Bounded.close` threw `SQLTimeoutException` (08000) and `repeatFullTime` received `PERSISTENCE_FAILED`. The watch failed closed after both coaches had read matching results.

### Move 6

The same pause (105.92 ms, 1,809 ms remaining) in the home coach's post-commit grant produced `SQLTimeoutException` in `Bounded.close`. Move 6 used 121.28 ms of local authorization versus 8.23 and 9.22 ms stock. Home got `coachReceipt` and loaded revision 6 via `early-move-6-delivery-repair-1` (35.40 ms handling). Away received the expected coach record. Spectators 1, 2 and 3 each received revision 6 directly. No failed payload attempt or delayed notice was observed. All five reached 7 with home back on `coachOffer`. The workload checked each revision through 891. Each spectator received 891 changes. All three terminal watches verified full time at the final revision. Both coaches read equal results and final transcript pages. The reload was the only failed gate check. This was bounded recovery with a gap in direct delivery.

Both injections coincided with a MariaDB aborted-connection warning within the same wall-clock second. Both stock runs also logged an aborted connection near teardown, so the warning alone cannot diagnose the cause.

## What the two signals mean

A terminal watch first reads the public record, then [authorizes the snapshot](../../ffb-server/src/main/java/com/fumbbl/ffb/server/local/ActiveMatchPublisher.java#L105). An SQLException there reaches [the adapter](../../ffb-server/src/main/java/com/fumbbl/ffb/server/local/BrowserV2Adapter.java#L601) as `PERSISTENCE_FAILED`. A `PublicationDeferred` there produces `RATE_LIMITED`. Even successful watches can have zero live delivery time. Local authorization adds multiple spans, so 106.45 ms alone cannot identify a query, timeout or failed write.

For the acting coach, [`acknowledgeCommit`](../../ffb-server/src/main/java/com/fumbbl/ffb/server/local/ActiveMatchPublisher.java#L246) runs after durability. A failed grant can yield an accepted `coachReceipt` without a board. The workload then loads the authoritative revision. The same repair counter also covers a peer or spectator receiving `publicationDelayed` and reloading. The intentional outside-tail playback repair is a separate check.

## Repeating the comparison

1. Use a clean disposable checkout of the base. Run `npm ci` and `npm run assets:sync` under browser-client, then `mvn -B -pl ffb-server -am test-compile` at the root. Follow the [native Windows procedure](live-delivery-latency.md) with the verified 11.8.9 x64 ZIP, a fresh private data directory and random password per attempt. Bind only to 127.0.0.1 on a free port, set max_allowed_packet to 256M and create ffb_envelope_test. Shut down each instance before the next attempt.
2. Mirror [run.sh](../../tools/diagnostics/storage-gate/run.sh) with native paths, `ENVELOPE_TEST_URL`, `ENVELOPE_TEST_PASSWORD` and `STORAGE_GATE_OUTPUT` in the process environment. Select `OperatingEnvelopeTest#storageAcceptance`. Keep separate revision, Java exit, GC, timing and workload files. Run storage-gate-playback.mjs when playback.json exists, record its exit and run report.mjs even after a failure. Keep payloads, credentials and raw logs local.
3. After consecutive stock controls, use a disposable diagnostic copy. Immediately before the STATE grant in `sendWatchSnapshot` for the first viewer with terminalRevision >= 0, arm a one-shot worker `ThreadLocal`. In a separate run arm it only in `acknowledgeCommit` for request early-move-6. In JdbcRequestConnections connection close, immediately after socket.arm and inside its try block, consume the flag and sleep 105 ms once. Leave the actual timer, SQL, authorization, retries and report untouched. Repeat with neither trigger armed. This tests a scheduling pause during cleanup, without simulating a slow query or changing the returned error.
4. Record elapsed cleanup time, cap, remaining request budget, worker, exception class, SQL state and first stack frame. Correlate request IDs with queue and phase timings. Count failed payload attempts in PublicationDelivery.attempt, record actor reply type and each repair, and check the five-client revision barrier, spectator frame counts, terminal watches, both coach results and final pages.

## Verification and ownership

- Storage maintainers should capture the next spontaneous watch failure on the original Windows worker. Correlate request ID and monotonic timestamps with each grant's connection checkout, validation, execute, row consumption and close, including socket arm, expiry and disarm, SQL state, vendor code, exception chain, remaining budget and breaker state. Align worker scheduling and GC pauses with these intervals. Compare with an adjacent successful terminal watch. A timeout on close and a slow SELECT require different follow-up.
- Live-sync maintainers should distinguish a correlated receipt from a delayed peer or spectator notice on the next spontaneous repair. Log pseudonymous recipient slots, revision, grant outcome, enqueue, counted attempts, notice, reload and next observed revision. Verify all five through full time and compare durable results and transcript pages. Escalate a skipped revision, wrong final state or unbounded retry separately.
- [#519](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/519) covers delayed-publication lane behavior, including notice retries and supersession. It does not cover direct watch failure or a correlated coach receipt. A historical delayed notice remains possible. A repair count alone cannot show that any #519 defect occurred.
