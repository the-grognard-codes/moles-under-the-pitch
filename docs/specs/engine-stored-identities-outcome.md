# Stored engine identities and recovery

[Issue #830](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/830) ·
[Map #550](game-engine-review-adr.md#implementation-stages) ·
[ADR 0015](../adr/0015-engine-separation.md#stored-identities-and-failures) ·
[Registration #828](engine-registration-outcome.md)

## Compatibility decision

**Private checkpoint 3 and private terminal seal 4 are incompatible.**
Checkpoint 4 and seal 5 require the writing build, engine identity, ruleset
and mode versions, and configuration ID. **This build can neither resume nor
concede a match saved with checkpoint 3.** The lobby can still list the match
and offer Concede, but checkpoint 3 lacks the record version and provenance
needed to verify the recorded view. Both `concessionStatus` and `concede`
return `RECOVERY_UNSUPPORTED` without changing the match.

The match stays stored through [expiry](../adr/0014-match-state-records-and-live-sync.md#full-time-concession-expiry-and-abandonment).
Removing it requires a [separately approved reset](../adr/0015-engine-separation.md#a-reset-requires-its-own-approval).
No conversion, deployment, deletion or support window is part of this change.

| Boundary | Decision and control |
| --- | --- |
| Behavior | Keep `ffb-3.4.0-bb2025-m3d.1`. Changing legal offers, execution, clocks, draw consumption, ordering or outcomes requires a separate behavior decision even if every stored field stays the same. |
| Preparation | Keep formats 1 and 3 and their completed envelopes 2 and 4. Check the format and document revision before reading extensions. The private seal has its own version. The [previous team fixtures](engine-team-data-outcome.md#fixed-inputs-and-results) and account store are unchanged. |
| Native checkpoint | [SetupSession](../../ffb-server/src/main/java/com/fumbbl/ffb/server/match/SetupSession.java) checks the layout and explicit engine ID, record baseline version, dice, reaction and activation versions before decoding the continuation. Both setup switches are required. The resolver checks both frozen teams and the registered selection and settings before opening the native session. |
| Storage and records | Storage 4 and schema marker 14 are unchanged. Record, keyframe and status readers check format 4. Stored history and result reads stay independent of the native checkpoint. Retained concession requires a supported recorded baseline, matching frozen teams and verified binding. It preserves the original engine ID and stamps the build that writes the closure. |
| Result and V2 | [CompletedMatch](../../ffb-server/src/main/java/com/fumbbl/ffb/server/match/CompletedMatch.java) preserves the private seal. Authorized results check the seal against the summary, registered selection and supported engine before projecting the recorded engine ID. Public result format 4 and the V2 envelope stay unchanged. The private build and configuration digest stay off the wire. |

[MatchProvenance](../../ffb-server/src/main/java/com/fumbbl/ffb/server/match/MatchProvenance.java)
records the SHA-256 fingerprint from the [Maven build](../../ffb-server/pom.xml).
It covers the parent POM plus each packaged module's POM and `src/main`
tree. The server JAR includes Common, Match Worker, shared Teams, BB2025
Teams and Server.
[EngineDependencyBoundaryTest](../../ffb-server/src/test/java/com/fumbbl/ffb/server/architecture/EngineDependencyBoundaryTest.java)
checks the fingerprint inputs against the reactor and the server's shade
configuration. The fingerprint identifies the source build even in a Git-free
archive. It does not attest the final packaged binary. The configuration ID
covers the catalog, preset and revision, pitch dimensions, player and setup
limits, turns per half and ordered option IDs and values. A different writer
can implement the same contracts. A different configuration under unchanged
selection IDs fails closed. This slice uses the registered selection at
activation. Freezing future league settings at creation remains a separate
[Stage 3 task](game-engine-review-adr.md#implementation-stages).

## Serialization inventory

Repeat the [#791 inventory](engine-persistence-boundaries.md#what-a-move-or-rename-can-break)
from the root, then trace each match writer to its reader.

```sh
git grep -nE 'Class\.forName|getCanonicalName|getSimpleName|getClass\(\)\.getName|getConstructor\(' -- 'ffb-*/src/main/java/*.java'
git grep -nE 'temporaryModifiersMap|TEMPORARY_MODIFIERS_MAP|STEP_PARAMETER_KEYS?|DEFERRED_COMMAND_ID|INJURY_TYPE_SERVER|STEP_ID|NEXT_ACTION' -- 'ffb-*/src/main/java/*.java'
```

- [TemporaryStatModifierCodec](../../ffb-common/src/main/java/com/fumbbl/ffb/modifiers/TemporaryStatModifierCodec.java)
  maps increase and decrease across ma, st, ag, pa and av. Each implementation
  has exactly one writer. Each complete ID has one constructor and stat.
  A source maps to a set, so repeated IDs within a source fail on write and
  read. Different sources can supply the same effect. There is no class-name
  alias. The three remaining production `Class.forName` calls load configured
  JDBC drivers. Canonical class names remain in diagnostics. Simple names
  identify internal collections and handlers, separate from persisted card,
  prayer and kick-off effect names.
- Steps, next actions and deferred commands use unique exact wire names.
  The seven deferred command names are explicit. Steady Footing retains
  the ordered object and legacy name arrays, including contextual drop
  reconstruction. Injury restore checks canonical names before invoking
  the [registered constructors](engine-registration-outcome.md#binding-and-compatibility).
  Reflection in these factories uses startup-selected implementations.
- [StoredStepParameters](../../ffb-server/src/main/java/com/fumbbl/ffb/server/step/StoredStepParameters.java)
  lists the eight multiple-block keys and the kick-off injury result for
  consumption. The two player-state keys are a separate vocabulary. Only
  the two Step sets normalize order. Drop-player arrays keep their sequence.
  Other [enum payloads](engine-persistence-boundaries.md#stored-enum-fields)
  retain their current spelling, including phases, choices, reports and
  limited actions. Changes to those spellings require a compatibility review.
- The [dependency inventory](../../ffb-server/src/test/resources/engine-dependency-exceptions.tsv)
  tracks the changed retained-concession constructor and resolver call.
  Four engine field literals became one schema key. No new dependency
  direction is needed. The codec depends on native stat mechanics and
  sessions still depend on server and storage types, so extracting either
  into a standalone module would introduce a reverse dependency.

## Behavior and failure controls

[CompactMatchSnapshotTest](../../ffb-server/src/test/java/com/fumbbl/ffb/server/match/CompactMatchSnapshotTest.java)
uses Human against Orc, seed 103, in both registration orders. The old
opening fixture supplies the frozen-team comparison and the rejection
case for layout 3. A synthetic earlier implementation writes `increase:ma`
alongside `decrease:st`. Restore checks both coach views, the effects,
heads, the coin draw, receive, dice state and ordered records against
uninterrupted execution. The same suite independently varies behavior,
layout, both together, nested versions, binding IDs and configuration.
[ModifierRecoveryTest](../../ffb-server/src/test/java/com/fumbbl/ffb/server/match/ModifierRecoveryTest.java)
covers Dodgy Snack in either stored order.
[RecoveryNativeJsonTest](../../ffb-server/src/test/java/com/fumbbl/ffb/server/match/RecoveryNativeJsonTest.java)
covers names, aliases, parameter contexts and ordering.

[CompactMatchStoreTest](../../ffb-server/src/test/java/com/fumbbl/ffb/server/match/CompactMatchStoreTest.java)
checks that load, concession status and concession leave a checksum-valid
checkpoint 3 unchanged. It also exercises retained closure when only the
native state is incompatible, exact retries, repair, replay and result access
with an unreadable native snapshot. History reads distinguish unsupported
record and keyframe versions from corrupt or missing data.
[MatchServiceTest](../../ffb-server/src/test/java/com/fumbbl/ffb/server/match/MatchServiceTest.java)
checks membership before exposing incompatibilities and rejects malformed
seals. [BrowserV2AdapterTest](../../ffb-server/src/test/java/com/fumbbl/ffb/server/local/BrowserV2AdapterTest.java)
checks the authorized result envelope and denied access.

### Worker evidence

Base `f7457833e8299de992c2410335724a718f22421e` and the initial candidate
(`c06d5fd36fe9578ad0e995d97c8a941a7e0f9448`) used the
[same replay corpus](engine-recorded-replay.md#run-from-the-repository-root),
SHA-256 `e925b72230a5d144eda98817eed6c041b4c4a2086e3e96f1f1a1b0a01d5a7453`.
On each build the first process exported its own checkpoint and a second
process loaded that checkpoint. All four reports matched the fixed
expectations, including both coaches' offers, 932 decisions, 284 draws,
397 faces, 929 records, 2,640 outcomes, 30 keyframes and a 0–1 final score.
At revision 465, event 466, draw 155, the 466-record history digest was
`6abbbcc5e84c65588dfb77931bac92035092a2a96c85febf46abec4543b9c103`
on both builds. Of the fields shared by both checkpoints, only
`snapshotVersion` differed. The candidate writer ID was
`d97be3f9cedfa69b18d80c30afc81521b26bca3efbe23a69d99288ea6a90aaea`.

To repeat the incompatible-layout comparison, build the replay classpath
on each revision using the linked instructions. Run the following commands
on each build with a distinct new file for `CHECKPOINT`. Compare the two
reports per build and the results across builds. The independent reader
also checks the fixed inputs and expected outputs.

```sh
node tools/validation/engine-replay.mjs read
FFB_REPLAY_WRITE_CHECKPOINT="$CHECKPOINT" node tools/validation/engine-replay.mjs replay
FFB_REPLAY_READ_CHECKPOINT="$CHECKPOINT" node tools/validation/engine-replay.mjs replay
```

`FFB_REPLAY_INTEGRATION=1 node --test tools/test/engine-replay.test.mjs`
passed all 20 controls. The JVM stopped at the first changed request,
draw, offer, record or keyframe and emitted no timing results for a
mismatched replay.

An independent SHA-256 calculation over the 1,706 sorted input paths and
their contents matched the embedded ID in both the ordinary and shaded
server JARs. Each path contributes its file digest followed by the UTF-8
relative path with forward slashes.

The focused Maven run passed 43 tests covering the modifier, checkpoint,
format-4, preparation, result, V2 and dependency checks. The dependency
gate initially identified moved entries. The same gate passed on the base
and after reviewing the inventory changes above. A new assertion initially
expected a named-team envelope on the unnamed-team fixture. The base suite
passed. The tests now pin completed envelopes 2 and 4 independently of
seal 5.

The first MariaDB run exposed a test that paired a terminal row with a
mock still returning the activated document. The base passed all 75
contracts. The candidate now reads the committed seal through JDBC in
both result scenarios, even after the test makes the private snapshot
unreadable. The second `mutp-ci persistence-contracts` run passed all 76
tests across ten suites, including 56 store tests and three V2 runtime
integration tests. No database case was skipped.

`mutp-ci baseline` passed with 28 tests and one opt-in viewer expiry
skip. The four `mutp-ci target-shards` jobs passed 55, 49, 55 and 43
server and state suites respectively. Their reports total 1,247 passes
and 13 skips. Ten skips cover MariaDB tests exercised separately above.
The other three are opt-in viewer expiry, preview workload and recovery
artifact inspection. Each shard also passed 19 Common tests.

### Review revision

The history Javadoc changes the source fingerprint even though the Java
logic is unchanged. Recomputing both fingerprints over the 1,706 inputs
reproduced the initial candidate ID above and matched the revised writer ID
in both the ordinary and shaded server JARs,
`3c2f7600ceed75cd5221d1e9f955f204e56be6af25cbcded290a5528604799c4`.

Four focused `CompactMatchStoreTest` cases passed. The new checkpoint 3
case removes the fields absent from that layout, recomputes the checksum
and checks the stored state after each rejected request. The history test
now also checks that an unknown keyframe version returns
`RECOVERY_UNSUPPORTED` and a missing keyframe returns `RECOVERY_CORRUPT`.
`mutp-ci persistence-contracts` passed all 77 tests across ten suites,
including 57 store tests, with no skips.
`mutp-ci target-shards 1` passed 307 server and state tests and 19 Common
tests. The persistence job covered the three skipped database cases and
the two suites that require a dedicated database.

## Reference desktop before merge

**Pending on the reference desktop.** Run the [short comparison](engine-performance-runner-outcome.md#choose-a-comparison)
for worker requests, storage, cold restore, replay, teams and training.
Use matched conditions for the candidate and clean merge base, comparing
both with the [native Ubuntu baseline](engine-ubuntu-baseline-outcome.md).
Check the [worker limits](../adr/0006-single-engine-worker.md#aggregate-budget)
and [per-half storage limits](../adr/0014-match-state-records-and-live-sync.md#budgets)
independently, separating ordinary and keyframe work. Repeat signals
with a fresh control. Noise or mismatched conditions are inconclusive.
Hold affected changes for reproducible regressions or cumulative drift
in either build until corrected or recalibrated with maintainer approval
and evidence. Absolute limits still apply.
