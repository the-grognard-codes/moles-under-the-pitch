# Keep one engine worker and bound its blocking dependencies

Status: accepted on 2026-11-09 ([approval](../specs/single-engine-worker-adr.md#maintainer-acceptance)). Last decision change on 2026-12-20. See [Changes](#changes).
Sources: [#509](https://github.com/the-grognard-codes/fumbbl-rebuild/issues/509) · [request](../specs/single-engine-worker-adr.md) · [request review](../specs/engine-worker-requests-review.md) · [maintainer decisions](../specs/single-engine-worker-adr-0006-review.md#maintainer-decisions-2026-11-09-in-chat-with-the-reviewer)

Each game-server process has one `browser-engine` worker. It owns native game state and runs browser operations for all matches, one at a time. Every blocking dependency on it has an explicit time bound, and publication makes no external provider or service call per recipient.

This keeps state ownership and durable action order simple, and contains dependency stalls. It does not isolate matches from one another.

## Decision and boundaries

### One owner across matches

[`ServerCommunication`](../../ffb-server/src/main/java/com/fumbbl/ffb/server/net/ServerCommunication.java) is the worker, and [`BrowserMatchTransport`](../../ffb-server/src/main/java/com/fumbbl/ffb/server/local/BrowserMatchTransport.java) queues browser work onto it. The worker owns native mutation and dice, match sessions, adapter and publisher maps, state-dependent projections, durable write order, decision expiry and normal disconnect cleanup.

- **Order.** Work runs serially in the order the transport selects. Foreground and advisory lanes are scheduling choices on the one worker, and cannot interrupt a running task. Messages are not always handled in arrival order across lanes.
- **Admission.** At most 16 connections and 128 tracked requests, of which at most 112 are advisory. Trusted control work bypasses that admission, and the underlying queue is unbounded, so these limits are not a global queue or latency guarantee.
- **Other threads.** Jetty, delivery callbacks and the watchdog run elsewhere. Adapter methods, transport bookkeeping and delivery state use locks.
- **No parallel access to live engine objects.** An offloaded operation needs isolated inputs or an explicitly safe snapshot, bounded resource use, and a completion returned to the owner with ordering and stale-result checks. A new executor or a concurrent collection does not establish these properties.

### Blocking work and fan-out

**No blocking I/O on the engine worker without an explicit time bound, and no per-recipient remote calls.**

- **Blocking I/O** covers network, database, filesystem, diagnostics, initialization, and error and cleanup paths, including I/O hidden inside native Steps or dependency SDKs. Waiting on a future counts as blocking, and timing out that wait does not cancel the underlying operation. The only exception is [local logging](#local-logging-allowance).
- **Remote calls** are calls to external identity providers or other external services. `ActiveMatchPublisher.publish`, `publishChat` and `BrowserV2Adapter.preparationChanged` make none per recipient, even with a timeout.
- **Socket delivery** is asynchronous, with bounded queues and write-stall handling. The worker never waits for a recipient's write to complete.
- **Local authorization may use the database.** Fresh local checks on requests and publications detect local revocation. The publication query is blocking I/O within the dependency and fan-out budgets. Use one batched query for at most 16 recipients when a publication requires a fresh local check.
- **Standalone staged broadcasts** check current enrollment, token expiry and the remaining worker budget. They make no database, provider or service calls. Other publications use the batched check even when they carry staged positions. [ADR 0015](0015-engine-separation.md#staged-placements-and-revoked-access)
- **Firebase** is called only when a connection authenticates or renews its token. Incoming requests and outgoing messages follow the authorization and expiry rules in [ADR 0005](0005-bounded-provider-revalidation.md).

### Local-logging allowance

The worker may append to local logs at the configured logging level, including the synchronous `DebugLog` path and diagnostic or error output to stderr. This allows local append logging only. It does not allow other filesystem work, log archival or compression, or synchronous remote logging or export.

A stalled local disk or stderr can still block the worker and exceed the targets below. This is an accepted residual risk. Include ordinary logging cost in measured execution, and do not claim a hard bound under a stalled local sink. Asynchronous logging is deferred until a move to parallel execution, when its ordering and ownership must be reconsidered.

### Aggregate budget

| Measure | Requirement |
| --- | --- |
| Healthy worker execution | p99 per task ≤ 100 ms. Investigate tasks regularly above about 250 ms as regressions |
| Failure occupancy | At most 2,000 ms for one request's complete worker execution, including every dependency call, retry, backoff and cleanup |

- **What counts.** Execution starts when an admitted task begins running and ends when its worker-side work returns, including nested work, native processing, publication and cleanup. Scheduled control tasks use the same targets. Splitting a request across helpers does not reset its budget.
- **What is measured separately.** Queue wait and asynchronous socket writes.
- **One shared deadline.** All calls in a request draw on the same remaining time. For each JDBC call, `effectiveTimeout = min(perCallCap, remainingRequestTime - requiredReserve)`. If no usable time remains, the I/O does not start. Never pass a zero timeout that means unlimited waiting.
- **Native and CPU work cannot be interrupted.** It counts toward the limit, and an overrun is a failure to comply. No deadline permits interrupting a native mutation or misreporting an uncertain commit.
- **Configuration.** Startup rejects missing, zero, negative or otherwise invalid bounds.

Current allocations, all inside the 2,000 ms request limit:

| Dependency | Bounds |
| --- | --- |
| Firebase | 1,200 ms for the whole operation, with 200 ms DNS and 250 ms connect. At most 8 HTTP calls and 256 KiB bodies. No SDK retries |
| JDBC | 500 ms connect, 1,500 ms socket and a 1-second InnoDB lock wait, set in `db.url`, with 150 ms held in reserve |
| JDBC pool | At most two physical sessions. It refuses at once when both are in use. Only clean, read-only autocommit sessions are reused |

A change to a dependency's bounds records the worst sequential calls, retries, backoff, cleanup and loop counts, the measured healthy latency, and evidence that the underlying call returns and releases the worker. A timeout signal without worker release does not comply. The maintainer reviews that record before the control counts as compliant, and can revise these limits with a recorded decision.

### Fail fast during sustained outages

Firebase and JDBC each have a circuit breaker shared by every request that uses them. Three consecutive availability failures open it. While open, calls are rejected at once for 5 seconds, and then one recovery probe is admitted. Without it, 128 queued requests could each time out and hold the worker for 256 seconds.

- **Provider availability failures** include DNS, refusal and transport failures, 5xx and throttling, as well as timeouts. Invalid tokens and user revocation are not availability failures.
- **Database availability failures** are bounded connection and transport failures. Ordinary lock-wait errors are not.
- An open breaker never grants access. Provider rejections fail closed under ADR 0005.

### Failures preserve security and durable acceptance

- Provider timeouts fail closed and never extend a token's lifetime.
- Definite database failures may return `PERSISTENCE_FAILED`. Uncertain outcomes return `MATCH_OUTCOME_UNKNOWN`, `SAVE_OUTCOME_UNKNOWN` or `DELETE_OUTCOME_UNKNOWN`.
- A commit timeout may mean committed or not. Reconcile from the stored state, without appending a duplicate action or assuming a rollback.
- Acceptance waits for the durable commit. Recovery never reruns accepted commands, dice, clocks or optional-skill decisions. [ADR 0014](0014-match-state-records-and-live-sync.md#the-transaction) defines both.
- A timeout during native mutation must not cause blind reexecution of partial work.

### Watchdogs and shutdown are not operation deadlines

- **Transport watchdog.** One daemon thread checks delivery every 100 ms against a 2,000 ms write-stall limit, and queues decision and publication checks every second. It may inspect bounded delivery state and enqueue work, and never changes native match state. It cannot unblock Firebase, JDBC or logging.
- **Worker health.** The worker reports unhealthy after 10 seconds without progress. A fatal engine error halts the process.
- **A stalled worker** delays expiry and queued disconnect cleanup, and holds connection permits until cleanup runs.
- **Shutdown.** An off-worker caller waits up to 20 seconds for the worker to drain, then gets an `IllegalStateException` while the stuck worker keeps running. This is not a total shutdown bound, a cancellation or a recovery mechanism.

## Blocking I/O inventory

Repeat this source sweep when dependencies, runtime wiring, native Steps or I/O call sites change.

| Source | On the worker | Rule |
| --- | --- | --- |
| [`FirebaseV2PrincipalAuthenticator`](../../ffb-server/src/main/java/com/fumbbl/ffb/server/match/FirebaseV2PrincipalAuthenticator.java) | Token verification, and the cutoff lookup after a revoked token, share one authentication deadline | Firebase allocation and breaker |
| [`BrowserV2Runtime`](../../ffb-server/src/main/java/com/fumbbl/ffb/server/local/BrowserV2Runtime.java) repositories | Match, membership, principal, saved-team, preparation and skill-preference operations | JDBC allocation, pool and breaker |
| Lobby and current-match reads | Database reads in the advisory lane | Two requests at once, then one every 2,000 ms ([#508](../specs/engine-worker-lobby-read-bounds.md)) |
| [`DebugLog`](../../ffb-server/src/main/java/com/fumbbl/ffb/server/DebugLog.java) | Synchronous file append | Local-logging allowance |
| [`BrowserMatchSocket`](../../ffb-server/src/main/java/com/fumbbl/ffb/server/local/BrowserMatchSocket.java) and [`BrowserMatchDelivery`](../../ffb-server/src/main/java/com/fumbbl/ffb/server/local/BrowserMatchDelivery.java) | Callback-based sends, at most 64 messages and 2 MiB per connection | Asynchronous delivery |
| Startup and resource loading | Configuration, schema checks, random-number setup and the classpath scan run at startup | Preload or budget any lazy load on the worker |
| JSON, compression and hashing | In memory | CPU, heap and input-size budgets |

Rookie names are generated locally, so native Steps make no network call.

## Alternatives considered

- **Offload dependency I/O.** It may reduce worker occupancy, but needs snapshot, completion-order, cancellation and stale-result rules. Deferred until those are designed.
- **Per-match lanes or isolated processes.** They may improve throughput or fault isolation, but change ownership of shared state and recovery. Deferred until the prerequisites under [Revisit conditions](#revisit-conditions) are met, with a separately accepted design.
- **No per-recipient network calls at all, including JDBC.** Stricter, but it needs a separate authorization and batching design. Deferred.

## Consequences and known gaps

Reviewers have one owner and one rule for evaluating new blocking work.

- Bounded operations can still delay every other match. Queueing, CPU saturation and process failure are shared risks.
- A local disk or stderr stall is the accepted residual risk named above.
- The [latest soak](../reviews/2026-12-15-integrated-format4-soak.md) met the 100 ms target in every worker group, with one match at a time on a local machine. There is no measured supported number of concurrent matches.

## Revisit conditions

Use measured limits or repeated cross-match stalls to motivate a new proposal, not to authorize parallel mutation. Before any per-match lanes or multiple owners, at minimum resolve:

- [`Fortuna`](../../ffb-server/src/main/java/com/fumbbl/ffb/server/util/rng/Fortuna.java): ownership of mutable random-number, cipher and pool state. Synchronized `rekeyGenerator` and `addEntropy` do not make unsynchronized `getDieRoll`, `getByte` and `generateRandomData` safe for concurrent use.
- [`Constant`](../../ffb-common/src/main/java/com/fumbbl/ffb/Constant.java): writable static integers `REPLAY_NAME_MAX_LENGTH` and `MINIMUM_MOVE_TO_STAND_UP`, and the mutable sets `CHECK_AFTER_PLAYER_REMOVAL` and `GRANT_ABLE_SKILLS`, including the latter's mutable array elements. [`UtilPassing.RULER_WIDTH`](../../ffb-common/src/main/java/com/fumbbl/ffb/util/UtilPassing.java) is a separate writable static double. Prove immutability or safe access.
- `SetupApplication`, `BrowserV2Adapter` and publisher maps: match-local and cross-match ownership, reconnect, expiry, publication and shutdown.
- Durable generation checks, exact retry and record order, plus restoration and failure tests under concurrent requests. In-process lanes do not establish safe multi-process match ownership.

These are minimum prerequisites, not a complete shared-state audit.

## Changes

### 2026-11-09 to 2026-11-22 — Controls implemented

- **Changed:** the body states the controls as built, with their values.
- **Previously:** it listed each control as a gap with an owning ticket, suggested starting values such as about 1,000 ms per Firebase operation and a 5–10 second cooldown, and gave the [order of work](#implementation-order).
- **Why:** the tickets were completed. Pooling ([#506](https://github.com/the-grognard-codes/fumbbl-rebuild/issues/506)) came forward because unpooled connections took healthy actions to a p99 of 207 ms, against 80 ms with the pool.
- **Source:** outcomes for [rookie names](../specs/engine-worker-rookie-local-names-outcome.md), [JDBC](../specs/engine-worker-jdbc-bounds-outcome.md), [concurrent-match envelope](../specs/engine-worker-concurrent-match-envelope-outcome.md), [Firebase](../specs/engine-worker-firebase-bounds-outcome.md), [publication](../specs/engine-worker-publication-authorization-outcome.md), [lobby reads](../specs/engine-worker-lobby-read-bounds-outcome.md)

### 2026-11-13T02:03:05-05:00 and 2026-11-14T01:51:58-05:00 — Recovery within the budget

- **Changed:** recovery read preferences first, closed its SQL snapshot before decoding, and could defer checkpoint maintenance. A refused terminal write after the final checkpoint left the decision accepted and published, with completion retried on a later worker tick.
- **Previously:** the first of these edits returned `COMPLETION_PENDING` for the refused write, and left the next load to reconcile it.
- **Why:** durable matches had to restore within the JDBC rules, and the opponent had to see the end of the match without another request. ADR 0014's storage has since replaced these steps.
- **Source:** commits [`58d28e128`](https://github.com/the-grognard-codes/moles-under-the-pitch/commit/58d28e128) and [`8e6020f10`](https://github.com/the-grognard-codes/moles-under-the-pitch/commit/8e6020f10)

### 2026-12-14T05:31:13Z — Provider policy, worker budget and dependency table

- Requests previously reused provider success for five seconds. Only passive
  pushes used local checks, and the text listed #507 implementation as pending.
  [#772](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/772) applies local checks and expiry to both paths
  because the [#682 soak](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/682#issuecomment-7681426637)
  showed that request lookups blocked the worker. Earlier detection moves
  from an incoming request to authentication. No background refresh is needed.
- The budget example now charges verification and revocation to authentication
  instead of a join with a cache miss. Failure handling now forbids extending
  token lifetime instead of caching a failed check or extending its window.
  The synchronous Firebase row previously listed unbounded verification and
  cache-miss user reads. It now identifies bounded authentication as the only
  provider path. The worker budget and local authorization duties are unchanged.

### 2026-12-14T06:00:35Z — Scope of explicit rejection

The initial #772 edit disconnected every session for a verified identity.
As the [review](https://github.com/the-grognard-codes/moles-under-the-pitch/pull/774#discussion_r4908820059)
showed, replaying a stale token could then disconnect a valid later sign-in.
Revocation now uses the Firebase cutoff or, if unavailable, the rejected
authentication time as the last known revoked time. Disablement and deletion
still apply to the whole identity. This entry follows the
[maintainer's revision instructions](https://github.com/the-grognard-codes/moles-under-the-pitch/pull/774#issuecomment-7689126651).
The Firebase dependency row includes the extra user read only after a revoked
token, within the original authentication deadline.

### 2026-12-16T03:57:58Z — Layout

- **Changed:** the body describes the built controls, names ADR 0014 for storage, and shows the latest soak. No decision changed.
- **Previously:** [the full earlier text](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/4108cd2d5165759583e5e13045d46d56da7e655a/docs/adr/0006-single-engine-worker.md), which cites ADRs 0002 and 0004.
- **Why:** the maintainer asked for ADRs that read as current references, with their history at the bottom.
- **Source:** [PR #783](https://github.com/the-grognard-codes/moles-under-the-pitch/pull/783)

### Implementation order

The order planned on 2026-11-09. All of this work is complete.

| Order | Work | Prerequisites |
| --- | --- | --- |
| Any time | [#514: local rookie names](https://github.com/the-grognard-codes/fumbbl-rebuild/issues/514), then [#513: remove FUMBBL endpoint code](https://github.com/the-grognard-codes/fumbbl-rebuild/issues/513) | None |
| Any time | [#39](https://github.com/the-grognard-codes/fumbbl-rebuild/issues/39) baseline and harness | None |
| First | #505 A: request budget and control-task timing | None |
| Before the #504 fix | #504 pinned-SDK spike | None |
| Next | #504 Firebase bounds and #505 B JDBC bounds | #505 A, and the spike for #504 |
| If unpooled overhead missed the targets | #506 pooling | #505 A and bounded connection and session controls |
| Then | #508 lobby reads | #505 B |
| Then | #507 publication | #504 and #505 B |
| Last | #39 integrated measurement | All of the above |

### 2026-12-20T06:57:01Z — Worker bounds for staged broadcasts

- **Changed:** fresh checks use the bounded publication query. Standalone staged frames skip that query and check current enrollment, expiry and remaining worker budget.
- **Previously:** the policy described local revocation as immediate for publication and allowed one bounded batched query per publication with recipients. [Prior text](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/a989d3aec887364056124594ab448b8790ac8a6d/docs/adr/0006-single-engine-worker.md).
- **Why:** staged broadcasts are transient public updates. Their exception avoids a blocking call per broadcast while retaining the shared worker limits.
- **Source:** [maintainer acceptance](../specs/game-engine-review-adr.md#maintainer-acceptance)

### 2026-12-31 — Scanner prerequisite retired

[#828](../specs/engine-registration-outcome.md) replaced `ScannerSingleton` and its
shared mutable scan result with sealed startup registrations. The single-worker
decision still applies.
