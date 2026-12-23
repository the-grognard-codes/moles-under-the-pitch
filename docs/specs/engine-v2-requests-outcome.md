# V2 requests and the match application

[Issue #826](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/826)
· [Separation map #550](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/550)
· [Stage 2](game-engine-review-adr.md#implementation-stages)
· [Worker deadline](engine-worker-deadline-outcome.md)

The control is `4325e189f1305fff5974b3ad66278322d60839c7`. The candidate
is the working tree for #826. The dispatcher assigns the PR and revision.

## PR #874 review follow-up

The damaged-row regression in [MatchRequestFlowTest](../../ffb-server/src/test/java/com/fumbbl/ffb/server/match/MatchRequestFlowTest.java)
passed on the control and reproduced `error` / `MALFORMED_MESSAGE` on
load at `d07604f36cd74d3dbd29f4be0bde241bc94d42a0`. It feeds a compressed
row with an incorrect decoded length through the JDBC repository and
storage codec using a mock result set. The revised V2 adapter returns
`preparedMatch` / `INVALID_REQUEST` with the original request ID for
both load and the final activation read. The document, caller role and
recovery ID are null, the duplicate flag is false and the committed
checkpoint is unchanged. A failed activation preflight still returns
`error` / `MALFORMED_MESSAGE`, as on the control.

The production version-1 preparation decoder was removed. Malformed
envelope and lost-acknowledgement tests now use the V2 adapter. The
role-based storage fixtures call the service directly. Account and
member commands have separate sealed types. In temporary compilation
checks, adding an unhandled member command failed in `MatchRequests`
and adding an unhandled account command failed in `V2PreparationService`.
The two existing JDBC exceptions in the dependency inventory follow
the narrower service signature.

All 138 focused tests passed. Both `mvn clean install` and `mvn test`
reported 1,265 tests, 13 conditional skips and no failures. Both ran
in checkout-local copies with identical changed Java inputs. The four
shard inventories matched 195 native suites. The packaged server
includes the account contract and excludes the test fixture.

The ten isolated MariaDB contracts passed all 75 cases across runs,
including the two process recovery cases after preloading Mockito in
child JVMs. The role-based JDBC fixture passed on
loopback with local connection settings. The candidate restored the
control checkpoint and matched the replay totals below. All 20 replay
checks passed. Chromium viewer expiry, 13 hosted and 76 interaction
scripts, 680 client tests and the static delivery checks passed.
The optional computer-player and preview-copy failures described below
reproduced on both revisions. The private recovery artifact and live
DEV credentials remain unavailable.

All 23 synthetic JDBC checks passed across runs. The fresh-connection
worker intermittently returned `PERSISTENCE_FAILED` on both revisions
under concurrent load. Successful load/action p99 samples were
83.17/92.22 ms on the control and 63.61/83.54 ms on the candidate.

The following storage measurements are from the Windows worker. Each
pair shows early and late results in milliseconds. Restores use only
ten observations per interval. **These samples cannot establish desktop
compliance.**

| Run | Write p99 | Worker p99 | Full-time p99 | Restore p90 |
| --- | --- | --- | --- | --- |
| Concurrent candidate | 104.53 / 57.83 | 195.07 / 116.56 | 91.81 / 104.96 | 39.76 / 42.00 |
| Concurrent candidate retry | 54.41 / 74.18 | 90.36 / 120.75 | 74.82 / 112.07 | 37.70 / 47.49 |
| Concurrent control | 37.68 / 33.03 | 79.72 / 93.17 | 46.52 / 59.36 | 25.34 / 22.98 |
| Concurrent candidate repeat | 41.98 / 39.19 | 73.85 / 102.97 | 77.51 / 106.57 | 25.42 / 27.75 |
| Isolated candidate | 24.98 / 23.66 | 47.22 / 44.54 | 25.91 / 45.75 | 16.90 / 14.67 |
| Isolated control | 36.86 / 35.81 | 54.17 / 58.15 | 53.86 / 54.56 | 20.17 / 18.43 |

After the other builds finished, a fresh pair in reverse order did
not reproduce the higher late worker or full-time times. The reference
desktop comparison below remains required before merge.

## Ownership

[BrowserMatchCommands](../../ffb-server/src/main/java/com/fumbbl/ffb/server/local/BrowserMatchCommands.java)
decodes V2 fields and constructs preparation and result envelopes.
`BrowserV2Adapter` keeps sockets, capability negotiation, enrollment,
disconnect observations and publication. The
[application entry points](../../ffb-server/src/main/java/com/fumbbl/ffb/server/match/MatchRequests.java)
take the authenticated principal separately. They authorize the operation,
resolve membership, and report denials to transport so it can remove the
corresponding enrollment. A scope refresh can narrow credentials. It
cannot change the account, replace a provider identity or extend expiry.
The application checks inbound staged actions and retries even for an
enrolled connection. Standalone staged broadcasts retain the existing
publication checks.

The [preparation and history contracts](../../ffb-match-worker/src/main/java/com/fumbbl/ffb/server/match/command)
compile in the existing JDK-only application module. Dispatch still uses
server-owned setup, storage and projection types. Moving those services
into that module now would introduce a reverse dependency. The native
decision retains its version-1 canonical fields and numeric representation
for existing receipt fingerprints. No V2 header, role or account supplied
by a client can select the receipt owner. There is no change to the
worker, continuation stack, ruleset, database schema or recovery format.

The [compiler inventory](../../ffb-server/src/test/resources/engine-dependency-exceptions.tsv)
removes 23 keys. Twelve uses remain under their new owners or signatures
(four frozen field names, two compact store calls, two JDBC exceptions
and four logging references). Eleven dependencies on `MatchJson` disappear
from the browser adapter, setup activation and preparation service. The
application commands have no dependency on concrete browser classes.

## Behavior and compatibility

| Operation | Repeatable control | Expected result |
| --- | --- | --- |
| Create, invite, join, activate and reload | [V2RuntimeIntegrationTest](../../ffb-statetest/src/test/java/com/fumbbl/ffb/test/V2RuntimeIntegrationTest.java), [V2PreparationJdbcTest](../../ffb-server/src/test/java/com/fumbbl/ffb/server/match/V2PreparationJdbcTest.java) | Two coach accounts, duplicate join, preparation notifications, spectator parity, one default formation after recovery |
| Activation, uncertain commit and exact retry | [BrowserPreparedMatchAdapterTest](../../ffb-statetest/src/test/java/com/fumbbl/ffb/test/BrowserPreparedMatchAdapterTest.java) | The stored team decides the role even if the owner label differs. Lost acknowledgement reconciles exactly once |
| Play, pause, retry, reconnect and stage | [MatchRequestFlowTest](../../ffb-server/src/test/java/com/fumbbl/ffb/server/match/MatchRequestFlowTest.java) | Seed 103, private coin choice, one committed receipt for heads, same receive prompt on reload, revision 2 on receive, revoked swaps refused |
| Scope, membership and private reads | [V2MatchAccessTest](../../ffb-server/src/test/java/com/fumbbl/ffb/server/match/V2MatchAccessTest.java), [PublicationAuthorizationTest](../../ffb-server/src/test/java/com/fumbbl/ffb/server/local/PublicationAuthorizationTest.java) | Revocation and mismatched identities denied, refreshed scopes retain original credentials, private decisions stay with the actor |
| Computer actions, transcript, record pages and result queries | [BrowserV2AdapterTest](../../ffb-server/src/test/java/com/fumbbl/ffb/server/local/BrowserV2AdapterTest.java), [MatchResultV2Test](../../ffb-server/src/test/java/com/fumbbl/ffb/server/match/MatchResultV2Test.java) | Authorized reads and probes, explicit history opt-in, retired replay refused without opening storage |
| Terminal retry | V2RuntimeIntegrationTest | After rollback or a lost commit acknowledgement, an exact retry publishes full time once |

The opening control ran on the base before production edits. At revision
0, wrong actor and stale revision return `setupState` with `WRONG_ACTOR`
and `STALE_REVISION`. An unsupported version returns `error` with
`UNSUPPORTED_VERSION`. Expiring the outer worker clock at 2,000 ms while
the nested clock still reads zero returns `setupState` with
`PERSISTENCE_FAILED` and the same request ID. None returns a private
state or changes the committed row. A fresh task accepts the same choice
once. After restart the exact retry reports duplicate at revision 1.
Changing heads to tails with that ID returns `REQUEST_ID_REUSED`.

The [fixed replay](../../tools/validation/engine-replay.mjs) used input
SHA-256 `e925b72230a5d144eda98817eed6c041b4c4a2086e3e96f1f1a1b0a01d5a7453`.
The candidate loaded the base's synthetic checkpoint at event 466,
revision 465, draw 155. The remaining offers, draws and ordered records
matched uninterrupted play. Totals were 932 decisions, 284 draws with
397 faces, four stages, one confirmation, eight reactions, 13 rerolls,
929 records, 2,640 outcomes, 30 keyframes and a 0–1 score. All 20
replay checks passed, including deliberate changes to the recorded inputs.

## Initial worker checks

The Java checks used JDK 21.0.11 and Maven 3.9.9. Both
`mvn clean install` and `mvn test` passed with 1,264 tests reported,
13 conditional skips and no final failures. The clean install used
an isolated copy of the Java build inputs in the checkout and two
Surefire forks. The separate test run retried two DNS tests.
The packaged server includes the application commands and worker classes.
All 195 suites matched the four native shard inventories against the
clean build reports. The fixed request flow is registered in [native shard 4](../../tools/validation/native-shards.json).
The Chromium viewer expiry check passed. Browser unit tests passed
(680 client, 13 site and 32 asset tests), along with 595 asset checks,
the BB2025 source check, site checks and build, Firebase environment
verification and both dev and prod Hosting artifact builds and checks.
The browser install reported **one high and one critical dependency
advisory** on the unchanged lockfile. No deployment ran.

All ten [persistence contracts](../../tools/validation/persistence-contracts.json)
passed on isolated loopback MariaDB 11.8.9 schemas (75 cases). The worker
used the repository's fixtures and Surefire assertions with a local
Windows runner. The base and candidate both passed the three runtime
cases. The 16-socket test verified shared publication checks and no
provider fan-out. Early runs hit Windows socket errors during the storage
workload. A fresh port let all 55 storage cases finish together.
The socket fixture now sends a valid create request without a match ID.
The 23 synthetic JDBC probe, pool, bounds and worker checks passed. The
20 replay checks, 15 comparison, review and storage probe tooling tests,
three persistence gate checks and 21 native shard tooling checks passed.
The Chromium suites passed all 13 hosted and 76 interaction scripts.

The Windows worker denied some parent path lookups, hard links and JVM
attachment. Validation used temporary path normalization for javac, ZIP
and ClassGraph, a preloaded Mockito agent, four JVM processors, localhost
resolution for Surefire and a Node copy fallback. None ships. The DNS
fixture hit an occupied port on both builds and passed on rerun.
**The optional computer-player suite has the same 16 failures on both
builds** (102 of 118 passed). Three cleanup cases hit denied path lookups
and 13 process tests failed during Windows task termination. Both runs
used forced test-runner exit. **The optional preview-copy workload also
failed on both revisions** at `BogrukEngineFixture.recordedDecision`
line 173, selecting the first item in an empty list. No preview timing
is available. The private recovery artifact and DEV Firebase tokens
were unavailable. The synthetic checkpoint and local authorization
checks above do not depend on either.

## Initial local measurements

The isolated storage run on the Windows worker recorded early and late
write p99 of 30.35 and 24.53 ms, worker p99 of 58.25 and 71.47 ms and
full-time p99 of 47.39 and 47.95 ms. Its ten restores per interval gave
p90 of 19.74 and 20.95 ms. These samples cannot establish restore p99.
The clean build measured resident loads at 1.66 ms p99 and five-recipient
in-memory publication at 0.93 ms p99 (200 samples each).

The synthetic fresh-connection worker probe used a bounded provider
double. Its initial action p99 exceeded 100 ms during concurrent
validation. Two more pairs ran sequentially on fresh ports with opposite
run order while the Java suite continued. The difference changed
direction. These local runs do not establish a regression or a budget pass.

| Run | Load p99 (ms) | Action p99 (ms) |
| --- | ---: | ---: |
| Initial candidate | 77.32 | **169.41** |
| First pair, base | 43.23 | 50.89 |
| First pair, candidate | 50.39 | 60.15 |
| Second pair, candidate | 36.49 | 44.01 |
| Second pair, base | 38.35 | 61.22 |

## Desktop measurements

**The reference desktop comparison is outstanding for every row above.**
Use the [host baseline](engine-performance-baseline.md) and
[per-slice procedure](game-engine-review-adr.md#checks-for-each-production-slice).
Measure the candidate and clean merge base under matched conditions
against each other and the calibrated host. Separate ordinary and
keyframe moves in each half. Apply [ADR 0006](../adr/0006-single-engine-worker.md#aggregate-budget)
and [ADR 0014](../adr/0014-match-state-records-and-live-sync.md#budgets)
independently, including at least 100 cold restores in each half, write,
delivery, full-time, snapshot growth and worker occupancy. Repeat breaches
with a fresh control. Noisy or mismatched runs are inconclusive. Hold
reproducible regressions and cumulative drift in either build for correction
or evidence-backed maintainer recalibration. Absolute budgets still apply.
