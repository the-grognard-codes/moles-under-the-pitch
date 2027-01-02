# Recovery when a match cannot resume

[Issue #832](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/832) ·
[Map #550](game-engine-review-adr.md) ·
[ADR 0015](../adr/0015-engine-separation.md#stored-identities-and-failures) ·
[#791 failure cases](engine-persistence-boundaries.md#which-failures-may-change-a-match)

Comparison base `fcd4f497b14e98f03be41b182490786d50fd9046`. The PR identifies
the candidate revision. No upgrade, conversion, reset or retention change is required.

## What each request can use

The V2 adapter checks membership or a permitted spectator grant before reading
match data. Computer play also requires the frozen computer identity. A failed
read grants no new subscription. Recovery warnings use fixed contract names
and error codes and omit payloads and credentials. The storage, checkpoint, engine, record,
result and V2 formats stay unchanged.

| Operation | Required evidence and failure controls |
| --- | --- |
| Prepare or activate | [Preparation tests](../../ffb-server/src/test/java/com/fumbbl/ffb/server/match/V2PreparationServiceTest.java) check a revoked creator before document decoding. [Frozen input tests](../../ffb-server/src/test/java/com/fumbbl/ffb/server/match/MatchServiceTest.java) distinguish an unknown preparation or catalog (`SNAPSHOT_UNSUPPORTED`) from damage inside a known format (`RECOVERY_CORRUPT`). |
| Resume, reconnect or wake a match | [Checkpoint tests](../../ffb-server/src/test/java/com/fumbbl/ffb/server/match/CompactMatchSnapshotTest.java) check the selected definition, engine, settings and frozen teams before continuing. An unavailable binding returns `RECOVERY_UNSUPPORTED`. Checkpoint 3 still lacks the identity required for concession. |
| Retry | [V2 request tests](../../ffb-server/src/test/java/com/fumbbl/ffb/server/match/MatchRequestFlowTest.java) verify current membership and a private receipt after restart. The match, actor and request ID select the receipt. A different fingerprint returns `REQUEST_ID_REUSED`. The stored response and revision must fit the operation. An exact retry can settle without a board or publication. The [computer client](../../computer-player/test/transport.test.mjs) reloads before making another decision. |
| Read a result | The terminal seal and compact summary must agree on match, revision, scores and digest. [Result decoding](../../browser-client/test/result-protocol.test.ts) keeps the recorded engine identity. The native factory is unnecessary. When navigation or presentation fails, an authorized metadata-only API request can still read the score. The browser currently requests history with the result. |
| Replay | Each authorized page or seek checks publication, supported storage and the requested format-4 records or keyframe. Unsupported replay returns `REPLAY_UNSUPPORTED`. An unreadable result seal need not prevent reading independently valid pages. |
| Concede | Both resident and cold requests require supported storage, matching frozen identity, a live match and the expected revision. [History verification](../../ffb-server/src/main/java/com/fumbbl/ffb/server/match/CompactHistoryAudit.java) rebuilds the public view, checks every keyframe, compares the record digest, final time and checkpoint baseline, and respects the worker deadline. Only an explicit command can seal a result. The final write still compares the generation and revision. |

The [MariaDB matrix](../../ffb-server/src/test/java/com/fumbbl/ffb/server/match/CompactMatchStoreTest.java)
compares all columns of the preparation, state (including dice), record,
keyframe and receipt rows before and after refusals. It includes recalculated
snapshot checksums, expiry at the deadline, stale revision, absent binding,
damaged receipt diagnostics and a missing record outside the 32-record restore
window. Chat can commit ahead of full time. A resident concession reads the
committed state without taking the writer's row lock.
The [V2 runtime integration test](../../ffb-statetest/src/test/java/com/fumbbl/ffb/test/V2RuntimeIntegrationTest.java)
verifies that a viewer cannot submit a coach decision or read a private result.
It checks the unchanged checkpoint after denial and one final publication
after an uncertain terminal commit.

The review regressions cover missing, mistyped and invalid preparation owners
and invitations. A verified private receipt still settles an exact retry without
a board, publication or storage change. The [browser tests](../../browser-client/test/v2-client.test.ts)
check that a load after that receipt stops on `RECOVERY_CORRUPT` or
`SNAPSHOT_UNSUPPORTED`. A stale resident generation is released so the next
load sees the other writer's revision. An expired verification deadline
defers the repair of an uncertain concession until the next eligible tick,
which publishes full time once.

The [storage codec tests](../../ffb-server/src/test/java/com/fumbbl/ffb/server/match/BoundedJsonStorageCodecTest.java)
check the envelope version before applying the current field layout. A missing
record version in checkpoint 4 is damage even when the engine is unavailable.
[Checkpoint 3](engine-stored-identities-outcome.md#compatibility-decision)
predates that field and remains unsupported.

[MatchRecovery](../../ffb-server/src/main/java/com/fumbbl/ffb/server/match/MatchRecovery.java)
defines the read contracts. Verification and presentation share one
[record reducer](../../ffb-server/src/main/java/com/fumbbl/ffb/server/match/RecordedViewReducer.java).
The [dependency inventory](../../ffb-server/src/test/resources/engine-dependency-exceptions.tsv)
removes 24 obsolete entries and lowers two counts. Native capture and durable writes still use
server sessions, so extracting a Maven module here would require a reverse dependency.

## Compatibility and measurements

The seed 103 opening control compares the next offer, coin draw, receive
choice and ordered outcomes with uninterrupted play. The
[recorded replay](engine-recorded-replay.md#run-from-the-repository-root)
wrote a base checkpoint at revision 465, event 466, draw 155. The candidate
loaded that file and continued through full time. Both matched corpus
`e925b72230a5d144eda98817eed6c041b4c4a2086e3e96f1f1a1b0a01d5a7453`,
932 decisions, 284 draws, 397 faces, 929 records, 2,640 outcomes, 30
keyframes and a 0–1 score.

### Initial implementation

The worker ran three fixed controls before the change and 106 focused tests
afterwards. Additional focused reruns covered missing versions, keyframes,
the V2 result envelope and viewer expiry. The base passed the persistence
job and Java shards 1 and 4 when the candidate initially failed. The
candidate now reads a resident concession without blocking earlier chat,
rejects a missing version without a null-pointer exception, and tests the
actual terminal and failure flags in the V2 result fixture.

Java shards 1, 2 and 4 passed 916 tests in 147 suites. The isolated
MariaDB job passed 86 tests in ten schemas, including the database cases
omitted by the shards. The remaining opt-in checks ran separately. Startup,
local review tools, static delivery, hosted Chromium and interaction shard 1
passed. Linux excludes the Windows Docker Desktop mount test.

The MariaDB job sampled decision writes, native restores and worker tasks
early and late in one seed 43 game. Times are milliseconds. These samples
mix ordinary and keyframe work and do not measure full-history concession.

| Build and sample | Write p99 | Restore p90 | Worker p99 |
| --- | ---: | ---: | ---: |
| Base, early | 5.12 | 6.90 | 17.30 |
| Candidate, early | 5.12 | 7.36 | 19.06 |
| Base, late | 4.68 | 6.93 | 22.27 |
| Candidate, late | 4.17 | 6.85 | 19.60 |

At record offsets 0, 8,192 and 16,384 the base range-read medians were
2.47, 2.48 and 2.50 ms. The candidate measured 2.54, 2.54 and 2.55 ms.
**The early worker p99 was higher in this single sample.** The late p99
was lower. These unpaired worker runs cannot establish a trend or clear
the desktop budgets.

**Three diagnostic failures reproduced on the base.**

- With `PREVIEW_COPY_WORKLOAD=true`, the preview probe attempts to select
  the first action from an empty list in `BogrukEngineFixture.recordedDecision`
  before it measures any copies.
- With `R2_RECOVERY_INSPECT` set to the synthetic base checkpoint and its
  preparation, the full native serialization comparison reports differences
  at `continuation`, `gameLog` and `ballAndChainRush` on steps 18 and 19.
  The compact reader completed the recorded match on that checkpoint.
- The forked Surefire runner reported a corrupted input stream after the
  Chromium viewer scenarios. Running from the server module with
  `MUTP_VIEWER_EXPIRY=1` and `-DforkCount=0` passed all five scenarios and
  the participant result test.

### Review revision

After the review of `6d8e734a0`, the worker repeated the cross-build replay
from the comparison base above. The reports were byte-identical through
full time. Seven focused Java tests and both browser retry cases passed.
Java shards 1 and 4 passed 667 tests across 98 suites. The separate MariaDB
job passed 88 tests across ten isolated schemas with zero skips, including
the database cases omitted by the Java shards. Static checks, all 13 hosted
Chromium suites, interaction shard 1 and the standalone reconnect suite passed.

### Full-history verification

Explicit concession checks the whole history for both resident and evicted
matches. If play cannot resume, the lobby's `concessionStatus` and subsequent
`concede` each scan it in separate requests. Each terminal `load` after
retained closure, including a reconnect, scans it again. Reconciliation of
an uncertain commit also verifies the history for an incompatible checkpoint.
These operations share the single worker and its 2,000 ms task deadline.
Ordinary native restore still checks only the newest 32 records.

`CompactMatchStoreTest.fullTimeWorkerEarlyAndLate` reused the last playable
position of the seed 43 game with an unavailable engine. In both the focused
run and the isolated MariaDB job, the `COMPACT_RETAINED` lines time one
application call per operation, including database work, with a fresh
worker deadline for each call.

| Operation | Returned revision | Focused run (ms) | Persistence job (ms) |
| --- | ---: | ---: | ---: |
| Retained concession status | 272 | 44.70 | 35.57 |
| Explicit retained concession | 273 | 48.31 | 40.16 |
| Retained terminal load | 273 | 39.06 | 31.85 |

**These single worker samples exclude queueing and browser delivery.** They
cannot establish tail latency, performance on longer histories or desktop
budget compliance.

**Reference desktop comparison pending.** Run the
[short comparison](engine-performance-runner-outcome.md#choose-a-comparison)
for worker, replay, storage, cold restore, teams and training. Include early
and late explicit concessions on resident and evicted matches. Separately
measure late-match retained status, concession, terminal load on reconnect
and uncertain-commit repair. Record history length and check the combined
status and concession sequence as well as each worker task.
Compare candidate and clean merge base under matched conditions
against each other and the [host baseline](engine-ubuntu-baseline-outcome.md).
Enforce [ADR 0006](../adr/0006-single-engine-worker.md) and
[ADR 0014](../adr/0014-match-state-records-and-live-sync.md) independently
per half, separating ordinary and keyframe work. Repeat breaches with fresh
controls. Noise or mismatched conditions are inconclusive. Hold reproducible
regressions or drift on either build for correction or evidence-backed
recalibration approved by the maintainer. Absolute budgets still apply.
