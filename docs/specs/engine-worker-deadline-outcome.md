# One worker deadline through nested match work

[Issue #825](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/825)
· [Separation map #550](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/550)
· [Stage 2](game-engine-review-adr.md#implementation-stages)
· [Stage 1 inventory and fixtures](engine-stage-1-outcome.md)

The candidate is the working tree based on `7ef06d0f6e0bf5c45cb2d65de43e5b735174baa4`.
The dispatcher assigns its commit and PR. No rollout or data conversion is involved.

## Execution and ownership

The [worker contracts](../../ffb-match-worker/src/main/java/com/fumbbl/ffb/server/match/worker)
compile with the JDK alone. The server depends on this application module
and packages it in the server JAR. `ServerCommunication` starts the monotonic
deadline after dequeue. It stays in scope through task return and error
logging. Transport handling attaches a timing observer and reuses the
outer deadline even with a different clock. A synchronous adapter invoked
alone can also establish the scope. Closing it restores the previous
observer. Queue wait and asynchronous delivery remain separate.

The [ADR 0006 allocations](../adr/0006-single-engine-worker.md#aggregate-budget)
and the single owner, lanes, admission limits, breakers and shutdown order
are unchanged. A failed safety check now returns the ingress permit.
JDBC floors the allowance at each call, including delayed socket creation,
one stale pool replacement, commit, rollback and close. A sub-millisecond
allowance refuses I/O. Firebase still requires the whole operation to fit.
Its channels retain the worker deadline across threads, including the
request and cleanup reserves. Retries and maintenance probes use the
current task's remaining time. Backoff schedules a later probe without
sleeping on the worker.

The application checks time before starting native work and before
submitting a candidate for persistence. If execution consumes the deadline,
it discards the uncommitted session. An already attempted commit retains
its existing reconciliation rules. Native execution is never interrupted.
CPU work and stalled local logging can still exceed the target.

## Timing imports from the [#790 trace](engine-structure-review-outcome.md)

All 15 timing imports in 11 match-package files and the additional JDBC
import are gone. The [compiler ledger](../../ffb-server/src/test/resources/engine-dependency-exceptions.tsv)
retires 163 keys covering 185 occurrences. It adds no exception. The two
remaining signatures mentioning `BrowserRequestTiming` identify existing
transport calls to startup code. Neither exempts a timing dependency.

| Previous importer | Current responsibility | Behavior check |
| --- | --- | --- |
| `SetupApplication`, `SetupSession` | Apply, recovery, checkpoint, projection and private offers | `CompactResidentAdmissionTest`, `CompactMatchSnapshotTest`, recorded replay |
| `BoundedJsonStorageCodec`, `CompactMatchHistory`, `CompactMatchStore` | Storage, compression, reads and transaction spans | `BoundedJsonStorageCodecTest`, `Format4ParityTest`, `BrowserDiagnosticTraceTest` |
| `JdbcRequestConnections` | Shared deadline for admission, leases and cleanup | `JdbcRequestDeadlineTest`, `JdbcDeadlineSocketTest`, `BrowserEngineQueueTest` |
| `FirebaseDnsResolver`, `FirebaseProviderCredentials`, `FirebaseProviderTransport`, `FirebaseV2PrincipalAuthenticator` | Startup checks, provider budget and local authorization spans | `FirebaseProviderPolicyTest`, `FirebaseOwnedTransportCandidateTest` |
| `LobbyReadBudget`, `V2MatchAccess` | Bounded reads and publication deferral | `LobbyBatchReadTest`, `PublicationAuthorizationTest`, `PublicationDeliveryTest` |

## Behavior and compatibility

- `BrowserEngineQueueTest` advances a wrapping clock past five seconds of
  queue wait and consumes 1,700 ms of execution. The 150 ms work reserve
  leaves 150 ms for a stalled loopback JDBC handshake. The test requires
  peer EOF, no second driver attempt, exhaustion after cleanup, and the
  next queued task starting with 2,000 ms in less than one real second.
  `BrowserMatchTransportTest` checks admission and cleanup on failures.
- `CompactResidentAdmissionTest` expires the clock after native execution,
  checks the unchanged durable row and absent publication, reloads the
  previous revision and retries twice. Only one retry advances the row.
  A separate probe check preserves pending recovery across expiry.
- The [recorded replay](engine-recorded-replay.md) used the same test adapter
  on base and candidate with corpus digest
  `e925b72230a5d144eda98817eed6c041b4c4a2086e3e96f1f1a1b0a01d5a7453`.
  The candidate loaded the base snapshot at event 466, revision 465, draw
  155. Uninterrupted and restored runs matched both offers and the remaining
  sequence through 932 decisions, 284 draws, 929 records, 2,640 outcomes,
  30 keyframes and a final score of 0–1. No checkpoint or protocol format
  changed.

## Worker verification

The full `mvn clean install` passed with the local environment adjustments
below. Of 1,252 tests, 1,239 ran and 13 were conditional. Ten require
MariaDB, one requires a private checkpoint, and the two other opt-ins
ran separately. A concurrent `mvn test` rerun timed out waiting for the
simulated JDBC peer in `JdbcRequestDeadlineTest` line 87. It passed on
the base, in the clean build and in a final run of 46 focused tests with
no failures or skips.

On Windows with Temurin 21.0.11, Maven 3.9.9 and Node 26.12.1,
`CompactResidentAdmissionTest` alternated two resident matches on the
real queue with an in-memory store. After 50 warm-up loads, 200 measured
tasks had a p99 of 0.6701 ms and a maximum of 5.7497 ms in the clean build.
Queue time is excluded. These numbers cover resident loads only.

All 14 loopback Firebase transport tests passed in the clean build. The
1,200 ms default operation returned from a stall in 1,113 ms. The write
and TLS stall controls closed their peers and retained zero channels.
An earlier concurrent run exceeded the cold verification allocation once.
The base rerun passed at 868 and 87 ms for user and service credentials,
and the clean candidate at 400 and 54 ms. Those samples do not establish
a performance comparison.

The compiler guard, 21 native shard checks, storage probe preparation,
engine review and comparison tests passed. The independent replay reader
and 20 integration checks included negative controls for altered decisions,
draws, offers, records and keyframes. The assembled server JAR includes the
worker classes and the distribution ZIP contains no duplicate worker JAR.

Browser validation passed 680 client tests, 13 site tests, 13 hosted
suites and 76 interaction suites, including reconnect, replay and recovery.
The viewer-expiry test also passed with Chromium enabled. Asset validation,
the BB2025 source check, the site check, Firebase environment verification
and both development and production Hosting artifact checks passed locally.

**Environment limits.** The unmodified JDK could not resolve a readable
dependency JAR when closing compiler resources on either revision. Local
validation used a temporary path normalization agent, preloaded Byte Buddy,
four processors and a localhost hosts file. Node used preserved symlinks
and a local copy fallback for denied hard links and parent path checks.
None of those workarounds ships. The optional computer-player suite
reproduced the same 16 Windows failures on both revisions. Three cleanup
tests hit path access errors and 13 process tests failed during task
termination. Forced test-runner exit allowed both reports to finish.
The optional preview-copy workload failed on both revisions at
`BogrukEngineFixture.recordedDecision` line 163, selecting index zero
from an empty array before taking measurements.

## [PR #863](https://github.com/the-grognard-codes/moles-under-the-pitch/pull/863) review follow-up

The revision based on `64c65bb4f3c7802d5c0987a8684a83d50a438324` rechecks
storage admission after reads and before native work that needs a write.
The live admission check uses the existing JDBC reserve. Staged placements
still only need worker time at apply. The post-execution expiry check and
uncertain-commit handling are unchanged.

`CompactResidentAdmissionTest` advances the clock to 1,850 ms at apply.
With the real JDBC admission check and an in-memory store, the command was
refused without publication, a write or a cold reload. A fresh task retried
the same command and advanced the revision once. The same test against
the original PR's `SetupApplication` reached the in-memory write and
returned `ACCEPTED`. All 99 focused tests passed, including the compiler
boundary, worker queue and Chromium viewer expiry.
The revised build also replayed the synthetic checkpoint from `7ef06d0f6`
at the same event, revision and draw with the results above.

The [Linux proxy fixture](../../deployment/game-service/proxy/README.md#integrated-linux-transport-check)
now overlays the worker classes alongside server, test and common classes.
On Windows, a direct Jetty check used the documented class directories and
Maven dependencies without project JARs. Omitting the worker directory
reproduced `NoClassDefFoundError` for `WorkerTiming`. With the directory
present, the fixture reached `PROXY_FIXTURE_READY` and passed nine WebSocket
checks including authentication, browse, membership denial and reconnect.
The base passed the same checks with its original directories. Repeating
all three cases with the base distribution's JAR and libraries produced
the same results. **The Linux image, nginx TLS and reload remain
unverified** because Docker daemon access was denied.

The clean install passed with 1,240 tests run and 13 conditional skips.
All four native shard inventories matched the Surefire reports. The clean
build's 200 resident loads measured p99 of 0.8144 ms and a maximum of
1.5374 ms. This is an in-memory observation on the Windows worker. The
20 replay integration checks, 680 browser-client tests, 13 site tests,
13 hosted suites, 76 interaction suites and static delivery checks passed.
The optional preview and computer-player failures above reproduced on
the base and candidate. Windows also denied MSYS startup and link creation
in seven tooling tests on both revisions.

## Performance gate

**Reference desktop comparisons are outstanding.** The worker also lacks
access to the Docker daemon, a configured synthetic MariaDB instance and
real Firebase acceptance tokens for live measurements. The optional
private recovery artifact was not supplied. Use the
[host baseline and controls](engine-performance-baseline.md) and
[per-slice procedure](game-engine-review-adr.md#checks-for-each-production-slice)
for the operations above. Compare the candidate and clean merge base under
matched conditions and each against the calibrated host baseline. Check
[worker p99 and occupancy](../adr/0006-single-engine-worker.md#aggregate-budget)
and [per-half budgets](../adr/0014-match-state-records-and-live-sync.md#budgets)
independently, separating ordinary and keyframe work. Repeat a breach with
a fresh control. Investigate recurring tasks over about 250 ms and hold
reproducible regressions or cumulative drift for correction or approved
recalibration. Noisy results are inconclusive. Absolute limits still apply.
