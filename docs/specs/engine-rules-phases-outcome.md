# Recorded turn boundaries and replay stops

[Issue #834](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/834) ·
[Separation map #550](game-engine-review-adr.md#implementation-stages) ·
[ADR 0007](../adr/0007-server-owned-turn-sequence-presentation.md) ·
[ADR 0015](../adr/0015-engine-separation.md#browser-and-computer-coaches)

The comparison base is `d13128dd57e3110ccbf93718af11c8f2022d4738`.
The PR identifies the candidate. BB2025 remains the only production binding.

## What changed

[EngineStartup](../../ffb-server/src/main/java/com/fumbbl/ffb/server/startup/EngineStartup.java)
binds [Bb2025Phases](../../ffb-server/src/main/java/com/fumbbl/ffb/server/engine/bb2025/Bb2025Phases.java)
through the selected rules session on activation and restore. It identifies
voluntary endings, cancelled turnovers, settled scores and numbered turns.
Nested steps inherit the current phase. The same settled facts feed the
announcement presenter. Changing a message cannot move a boundary.

The [worker recorder](../../ffb-match-worker/src/main/java/com/fumbbl/ffb/server/match/worker/MatchPhases.java)
owns the cursor, marker order, native command numbers and gate identity.
The [turn index](../../ffb-match-worker/src/main/java/com/fumbbl/ffb/server/match/worker/MatchTurnIndex.java)
takes the first recorded `turnStart` for each half, side and number.
A kick-off action or a reaction cannot add a stop by changing the actor.
[HostedResult](../../browser-client/src/HostedResult.tsx) uses the worker's
index. Without it the turn selector offers only match start.

The existing transaction saves the record, optional keyframe, recorded
view with its cursor, receipt and updated turn summary at one revision.
Only a durable write advances the resident index. Restore reads the
cursor from that view and the index from the corresponding summary.
The two pending turn flags retain their checkpoint-4 location. Existing
index rows stay readable, including older turn-zero entries. There is
no historical reindex, migration or change to pacing.

The worker module now depends on the shared engine contract in
`ffb-common`. The native mapper still needs server Steps. The
[dependency inventory](../../ffb-server/src/test/resources/engine-dependency-exceptions.tsv)
drops from 1,800 rows and 1,963 uses to 1,770 rows and 1,928 uses.
No exception was added.

## Fixed inputs and compatibility

Before the move, 76 focused tests covered announcements, records, passing
and reactions. The [recorded match](engine-recorded-replay.md#run-from-the-repository-root)
ran on the base with `FFB_REPLAY_WRITE_CHECKPOINT`. The candidate read
each saved file with `FFB_REPLAY_READ_CHECKPOINT` and compared the
continuation with uninterrupted play. The second fixture uses the
[reaction checkpoint recipe](engine-rules-decisions-outcome.md#fixed-inputs-and-compatibility).

| Base checkpoint | Corpus SHA-256 |
| --- | --- |
| Event 466, draw 155, revision 465 | `e925b72230a5d144eda98817eed6c041b4c4a2086e3e96f1f1a1b0a01d5a7453` |
| Event 196, draw 54, revision 195 | `db72f1f926818963d8e857ea94b5246e49f6c8b21e1bb5a4fd84d93a6df8066c` |

Both runs matched the two coaches' offers, spectator view, 932 decisions,
284 draws, 397 faces, 929 records, 2,640 ordered outcomes, 30 keyframes
and 0–1 result. Four staged picks produced one confirmation. The fixture
includes eight reactions, 13 rerolls and 32 numbered turn starts.

| Revision | Recorded order and replay consequence |
| --- | --- |
| 5 | Home submits the kick. Away turn 1 becomes playable and gets the first stop. |
| 195 → 196 | The away Dodge pause retains turn 3. Resolution enters cleanup, records turnover, then starts home turn 3. Seeking from keyframe 192 reaches that turn at 196. |
| 468 | Cleanup, drive end and half end precede second-half drive start. |
| 661 → 678 | Touchdown precedes drive end. The next stop waits through kick-off and the staged Charge choices until home turn 5. |
| 928 | Turnover, drive end, half end and match end settle without another gate. |

[Cold recovery tests](../../ffb-server/src/test/java/com/fumbbl/ffb/server/match/CompactMatchSnapshotTest.java)
reduce the records from each keyframe in two more full games, seeds
103 and 107. Both have 32 stops. The tests compare every cursor with
the recorded markers and snapshot and compare restored indexes and
next outcomes at supported pauses. The existing unresolved Hail Mary
Pass cases still check rejection. Seed 47 compares the choice after
a last-turn score with Star of the Show paused before halftime.

[Format-4 controls](../../ffb-server/src/test/java/com/fumbbl/ffb/server/match/Format4RecordsTest.java)
remove, duplicate and reorder a turn boundary, then renumber the ordinals.
The decoder rejects all three. The [replay controls](../../tools/test/engine-replay.test.mjs)
also change the expected turnover or turn start at revisions 86 and 5.
Each fails at the changed marker before publishing timings. All 23 checks
passed with `FFB_REPLAY_INTEGRATION=1`.


## Worker checks

Java 21 shards 1 and 3 passed 663 tests in 110 suites. Their five
opt-in database cases passed in the persistence job. Startup, static
delivery and local review tools passed. The review map test passed in
`mutp-ci local-review-tools`. Running that test directly on either build
inherited a read-only Git location for its temporary repository.
The Windows Docker Desktop mount test requires a Windows worker.

The [MariaDB contract](../../ffb-server/src/test/java/com/fumbbl/ffb/server/match/CompactMatchStoreTest.java)
reads back the recorded markers, verifies the saved cursor and retries
the same request on a cold worker. The stored state, index and digest
stay unchanged. It then seeks to each indexed turn with a damaged private
snapshot, using only the public keyframe and record pages. All 88 tests
across ten isolated schemas passed on both builds, including rollback
and recovery after an uncertain commit.

All 13 hosted suites and 25 interaction suites in shard 4 passed. The
[hosted replay journey](../../site/test/play-browser.test.mjs) checks
a turn starting at keyframe 32 at 1440 and 390 pixels. Home submitted
the action, while the selected replay stop belongs to Away. The
[cadence test](../../browser-client/test/cadence-ui.mjs) also covers a
play log without a worker index. All five Chromium viewer expiry scenarios
passed with `MUTP_VIEWER_EXPIRY=1` and `-DforkCount=0` from `ffb-server`.
With forking disabled, invoking Maven from the repository root on either
build resolves the browser script from the wrong directory.

The isolated persistence runs reported the following samples in milliseconds.
They combine ordinary and keyframe work and report restore p90. They do
not establish the reference desktop's per-half budgets.

| Build and sample | Decision write p99 | Restore p90 | Worker p99 | Full-time worker p99 |
| --- | ---: | ---: | ---: | ---: |
| Base early | 6.42 | 11.70 | 26.98 | 30.04 |
| Candidate early | 5.57 | 8.53 | 21.88 | 22.97 |
| Base late | 6.21 | 9.02 | 24.09 | 26.40 |
| Candidate late | 4.99 | 7.24 | 24.82 | 15.11 |

## Desktop evidence required before merge

The [reference desktop](engine-ubuntu-baseline-outcome.md) is unavailable
to the worker. Run the [matched comparison](engine-performance-runner-outcome.md#short-comparisons-and-follow-ups)
for decision and offer construction, ordered capture, storage, recovery,
replay and training. Compare the candidate against its clean merge base
and both against the host baseline. Follow the [per-slice checks](game-engine-review-adr.md#checks-for-each-production-slice).
Apply [ADR 0006](../adr/0006-single-engine-worker.md) and
[ADR 0014](../adr/0014-match-state-records-and-live-sync.md) independently
in each half, separating ordinary and keyframe work. Repeat breaches with a
fresh control. Noisy or mismatched samples are inconclusive. Hold affected
work for reproducible regressions or cumulative drift in either build until
corrected or recalibrated with evidence and maintainer approval. Absolute
budgets still apply.
