# What must survive a restart?

[Investigation #791](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/791) for the
[engine review #550](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/550) ·
[ADR request](game-engine-review-adr.md) · [Measurement baseline](game-engine-review-outcome.md)

**Recommendation for [#792](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/792).**
Keep the last committed decision playable after a restart of the same build.
Freeze the effective match settings at activation. Give the engine's behavior
and the private snapshot separate versions. A package move can break recovery
even when gameplay tests pass. Require a cold restore and the next decision
before treating a move as compatible.

This report proposes policy. It changes no runtime, ADR, retention rule or data.
The [maintainer's direction](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/550#issuecomment-7761571477)
permits planning an explicit, incompatible build-phase upgrade. A failed read
never authorizes a reset.

## Evidence and scope

Source links below pin the reviewed [c8aa8a009 tree](https://github.com/the-grognard-codes/moles-under-the-pitch/tree/c8aa8a009b3c13dba7524ef5514615f5beef2c22).
Local tests ran on [8edb18cf5](https://github.com/the-grognard-codes/moles-under-the-pitch/compare/c8aa8a009...8edb18cf5)
on 2026-12-17. The only intervening changes were the review request, baseline
report and engine-review diagnostic. Product code and existing fixtures were
identical. This PR adds a synthetic test for temporary stat modifiers.
No area classification or measurements changed here.

### Follow a decision through storage

1. **Capture the boundary.** The worker takes native outcomes since the absolute
   `lastCapturedCommand`, freezes their presentation and advances the capture
   cursor. The private snapshot carries both that cursor and `lastCommandNr`.
   Only a durable write discards captured log entries and promotes the next
   patch baseline. A failed or uncertain write releases the candidate.
   [SetupSession:1619–1646], [SetupSession:417–450], [SetupSession:468–483].
2. **Commit once.** Activation starts at revision 0. Each state write increments
   generation. Updating an existing row compares storage version, generation,
   prior revision and nonterminal status. A gameplay decision adds a record.
   A save or resume can advance generation at the same revision. State,
   any record and keyframe, private receipt and terminal seal share the
   transaction. An unknown outcome triggers reconciliation. Retrying as a
   fresh action risks resolving it twice.
   [CompactMatchStore:123–175], [SetupApplication:208–232], [CompactMatchStoreTest:353–373].
3. **Read cold.** Bound the snapshot, check storage version 4, generation,
   checksum, match ID, revision, digest and `recordCount = revision + 1`.
   Check up to 32 newest record **revision and generation pairs** for gaps
   and ordering. Load turn indexes from the summary and any requested receipt.
   This reads history metadata. It neither replays moves nor verifies earlier
   payloads. A missing older record can pass restore and still break replay.
   [CompactMatchStore:341–406], [CompactMatchStoreTest:1211–1225].
4. **Rebuild the engine.** The application checks compatibility before
   installing a session. The snapshot reader reconstructs the activated document
   from frozen inputs. It restores the recorded view, phase cursor and record
   time, checks field sets and counters, reinstalls the dice stream, normalizes
   the native JSON and calls `GameState.initFrom`. That method rebuilds the
   game, factories, current Step, stack and native effects. Its optional log
   reader is **not** the compact recovery path. Compact writes omit `gameLog`
   and reads reject its presence.
   [SetupApplication:240–255], [SetupSession:226–241], [SetupSession:296–325],
   [GameState:448–510], [SetupSession:551–567].
5. **Finish continuation.** Restore the extra acting-player, both turn and
   pending model-change fields, then presentation, reaction, skill behaviors,
   clocks, command generator, queued test rolls, save consent, drive and
   decision limits, optional-skill policy, unfinished movement, route and
   activation. Validate the route against the active player and board, clear
   terminal continuations and require a normalized native round trip. The
   application adds the turn index before publishing the recovered session.
   [GameState:431–446], [SetupSession:320–384], [SetupSession:494–508].
6. **Retry by identity.** Match, authenticated actor and request ID locate
   the receipt. Compare the canonical request fingerprint. Return the original
   code, accepted revision and any setup errors with the current authorized
   view and duplicate flag. Changed content gives `REQUEST_ID_REUSED`.
   The current view may have advanced. Preserve this lookup across eviction,
   conflict and lost acknowledgements.
   [SetupApplication:281–293], [SetupApplication:316–340], [SetupApplication:394–403],
   [CompactMatchStore:323–332].

### What to recover, rebuild or discard

| State | What survives and how to check it |
| --- | --- |
| Private continuation | Keep pending prompt identity, actor, allowed choices, interrupted movement and reaction time. Reattach the reaction to the restored Step. Keep turn start, reserve banks, paused clock semantics, computer memory and confirmed kickoff. Compare both coach views and the next outcome against uninterrupted play. [ReactiveDecision:192–209], [SetupSession:251–295], [RecoverySessionTest:124–191]. |
| Durable public history | Revision zero patches an empty view. Each record contains the decision, actual outcomes, presentation and patch. Store a keyframe every 32 revisions including zero. Chain the canonical bytes into the digest. At full time check the seal against the summary. Seek from the preceding frame, then page consecutive records by `next`, at most eight per page. Fail on a gap. Use the shared reducer without rules, clocks or new dice. [Format4Records:62–85], [format-4.json:2], [CompactRecordDigest:7–16], [SetupApplication:779–800], [CompactMatchHistory:34–73]. |
| Live delivery | Reauthorize after reconnect. Rebuild the caller's private offers and provide a fresh baseline. A warm tail is bounded by 32 records and 64 KiB. Repair an in-session gap by range or snapshot, apply a matching base only once and track last presented separately from last applied. Keep offers out of history. Chat has its own ordered rows, retries and watermark. Check for a missed last message even at an unchanged revision. [SetupApplication:834–849], [MatchCatchupTail:12–13], [MatchCatchupTail:98–109], [CompactMatchChat:27–55], [ADR 0014:116–133]. |
| Transient placements | A stage has a base revision and live sequence. Unconfirmed moves, selections and stage retries disappear on crash. Restore the durable base including default deployment. Reapplying an adjustment is fresh. Confirm once and check one durable result. A move that rolls dice or exposes information cannot be staged. [ADR 0008:10–39], [SetupApplication:317–329], [CompactMatchSnapshotTest:774–797], [RecoveryScenariosTest:158–169]. |

## What a move or rename can break

Use these **proposed** rules independently. Record an immutable artifact ID
(build commit and artifact digest) on every build. Change the **engine version**
when the same saved position and inputs could produce different legal offers,
execution, ordering, random draws, clock decisions or outcomes. Change the
**snapshot version** when the private representation or its interpretation
changes incompatibly, including newly required fields. Change both when both
conditions apply. A new setting value changes only the configuration identity
if every retained reader still accepts the old data and reproduces the old
behavior. This includes preparation and result readers. Require tests for
any claimed backward-compatible default or alias, including the strict round trip.

**Deployment consequence for #792.** Even a one-skill fix that changes
outcomes would require an engine bump under this proposal. On a cold load,
today's exact comparison rejects every active or saved match carrying the
previous engine ID. Normal play cannot resume (`RECOVERY_UNSUPPORTED`).
The [guarded concession](#which-failures-may-change-a-match) depends on
independently readable preparation and history. Before each bump, support
listed prior engines with their original behavior or obtain explicit approval
for that upgrade's loss of playability within the build-phase exception.
An engine bump alone never authorizes a reset.
[SetupSession:226–228], [CompactMatchStore:379–380],
[SetupApplication:283–289], [SetupApplication:347–375].

| Change and evidence | Version decision | Check or outstanding gap |
| --- | --- | --- |
| Move a Step or another rules-registered implementation. ClassGraph scans `com.fumbbl.ffb`. For registered instances, the scanner requires rules annotations and selects one implementation per key, preferring BB2025. Steps require a public `(GameState)` constructor and register IDs and hooks. [ScannerSingleton:9–15], [RawScanner:32–44], [Scanner:127–165], [StepFactory:93–117]. | Neither for an equivalent, discoverable move. A missing constructor or ambiguous binding is a defect to block. Change engine for an intentional behavior or dispatch change. | Compare the full registration and hook inventory before and after, including collision and missing-class cases. Pending recovery exercises only reached classes. Even with a stable ID the prompt code directly tests a concrete type in [ReactiveDecision:52–55]. |
| Change the team catalog, supported rosters, preset or skill definitions. Both the preparation document and private snapshot depend on [frozen team validation](#frozen-team-validation). | Version the catalog and retain readers for previous definitions. If they become unreadable, advance **both** the snapshot and preparation format versions and declare the affected catalogs unsupported. Change engine if play changes. | Load a previous exhibition preparation, resume a pending save and open a completed result and replay. Repeat after adding a skill without changing the catalog ID. These cross-build fixtures are missing. |
| Move or rename an injury implementation. `injuryType` stores a domain name. For most types the selected class depends on the direct superclass's generic argument and Java class names. See [injury dispatch](#injury-and-deferred-command-dispatch). | Neither for an equivalent move preserving selection and construction. Snapshot for an incompatible name or player field. Engine for changed resolution. Block unintended dispatch changes even if the saved bytes round-trip. | [CompactMatchSnapshotTest:342–405] resumes a failed rush. Require exactly one binding per persisted type or an explicit mapping, then compare the next injury with uninterrupted play. |
| Change a deferred command. Steady Footing stores ordered command objects with `deferredCommandId` and payload, or legacy names. The ID uses enum spelling. See [command restore](#injury-and-deferred-command-dispatch). | Neither for a class move preserving the ID, registration, public no-argument constructor and behavior. Snapshot for an incompatible ID, payload or legacy reader removal. Engine for changed execution or ordering. | [CompactMatchSnapshotTest:342–405] exercises a block knockdown and a legacy drop. Check all IDs, missing constructors, unknown commands and order. |
| Change a Step ID, label, result or suspended stack. Stored `stepId` uses `getName()` (e.g. `blockRoll`). The factory looks up that name, constructs the Step and calls `initFrom`. The stack preserves order. Labels, optional choices, next action, reports and Step-specific fields survive. [AbstractStep:242–261], [IServerJsonOption:193–196], [UtilJson:108–112], [StepId:26–27], [StepIdFactory:17–24], [StepFactory:77–90], [StepStack:94–115], [StepResult:100–129]. | Neither for a Java symbol rename preserving all serialized names and semantics. Snapshot for an incompatible ID, label, field or stack split. Engine too if the continuation changes behavior. | Suspend before and inside each moved Step. Resume both branches and compare the next Step, legal offers and records. Examples in [PassPromptRecoveryTest:47–65] and [CompactMatchSnapshotTest:284–342]. Unknown names can resolve to null. Test rejection before play. |
| Rename a parameter or reorder values. The live `StepParameter` carries key, value and consumption state. Individual owners persist selected values. `StepParameterKey.name()` and `valueOf` couple certain keys to Java enum spelling. [StepParameter:7–36], [StepConsumeParameter:69–84], [StepBlockRollMultiple:522–540], [DropPlayerContext:158–198]. | Neither for a name that never reaches storage or dispatch. Snapshot for a changed stored key, type or ordering contract. Engine for changed consumption or ordering semantics. | Only the two Step sets permit sorting `stepParameterKeys`. Preserve DropPlayerContext arrays, hit targets, dice, stack and report order. [RecoveryNativeJson:44–60], [RecoveryNativeJsonTest:11–35]. |
| Rename an enum constant written with `name()` and read by `valueOf`, even in a private enum. See [stored enum fields](#stored-enum-fields). | Snapshot unless a tested alias preserves the old spelling through the round trip. Engine too if the meaning changes. Version other affected formats independently. | Restore a prior save at `StepPileDriver.Phase.SELECT_CHAINSAW` and continue. An unrecognized phase can pass the version check and fail as `RECOVERY_CORRUPT` during native load. [StepPileDriver:130–147], [SetupApplication:240–247]. |
| Move a temporary stat modifier. `RosterPlayer.temporaryModifiersMap` includes strings formed from a `PlayerStatKey` name, a hyphen and the **canonical Java class name**. Restore uses `Class.forName` and the public `(PlayerStatKey, StatsMechanic)` constructor. [RosterPlayer:686], [RosterPlayer:750], [JsonTemporaryModifiersMapOption:21–54], [TemporaryStatModifier:6–20], [TemporaryStatModifierFactory:22–30]. | Snapshot for an unaliased class, package or key rename. Keep classes top-level with this codec. A nested class writes canonical `Outer.Inner`, but lookup needs binary `Outer$Inner`. A bump alone cannot fix same-build restore. Preserve the constructor or adapt the factory. Engine if the limit or effect changes. | The new [modifier test](#synthetic-verification-and-handoff) restores [TemporaryStatIncrementer:5–12] and [TemporaryStatDecrementer:5–12] and rejects an unknown name. Prefer stable, allowlisted domain IDs. Sorting fixture strings alone does not exercise reflection. |
| Change JSON keys, native defaults, decisions or normalization. The compact path normalizes map and set order on both sides, including game options, and supplies absent kickoff scatter distance. Nested activation and reaction versions are 1. [RecoveryNativeJson:13–36], [SetupSession:551–567], [SetupSession:265–283]. | Snapshot for incompatible reader, required keys or defaults. Advance affected subversions. Engine if behavior changes. | Test absent, unknown, permuted and malformed fields. Keep exact sequence order. See [RecoverySessionTest:112–122] and [CompactMatchSnapshotTest:943–981]. |
| Change random stream or command cursor. Dice v1 stores a private 32-byte seed and counter. HMAC-SHA256 rejection sampling can advance more than once per roll. Command numbers are absolute even after pruning. [RecoveryDice:12–45], [SetupSession:341–354], [SetupSession:426–437]. | Engine for algorithm or consumption changes. Snapshot for incompatible seed, counter or cursor encoding and bump the affected dice version. | [RecoveryDiceTest:12–36] pins 16 rolls consuming 17 counters and compares 4,096 subsequent rolls. Assert exact retry consumes none and the next capture contains each outcome once. |
| Change receipts, records, keyframe spacing, digest, result or chat. Their readers rely on separate row, byte, seek and protocol contracts. [CompactMatchWrite:18–32], [CompactHistoryAudit:45–76], [CompactMatchHistory:34–55], [ADR 0012:6–12]. | Advance the affected storage, record, result or wire version for incompatible changes. Neither engine nor snapshot automatically. Change snapshot if its saved baseline, cursors or digest contract changes, engine if play changes. | Test prior fixtures, duplicates, mixed versions, reordered records, terminal seek and private-data rejection. [Format4RecordsTest:33–87], [CompactMatchStoreTest:1546–1571]. |

A version bump identifies the boundary. It does not repair a broken reader.
Before merging a move, prove that a new build can still load **its own** saves
and that retained formats have a supported reader or an approved retirement.
A rewrite has the same tests as an incremental move.

### Frozen team validation

`MatchJson.readMember` accepts the current exhibition catalog and preset for
supported rosters (Human and Orc), plus three older Human catalog versions
with their own preset. The preset version must equal the catalog version.
The current catalog and `HUMAN_SKILLS_VERSION` require the full current
`SkillDefinitions` ID set, names, category codes, selectability and elite
flags. The two older versions use fixed skill sets. Position IDs and some
base skill values are also checked against code.
[RosterCatalog:21–27], [RosterCatalog:106], [MatchJson:273–287],
[MatchJson:395–430].

Replacing the exhibition version without retaining its reader, dropping a
supported roster or adding even an unused skill to the current list can
invalidate frozen teams. Two read paths depend on this validation.

- Preparation decode rejects affected matches with `SNAPSHOT_UNSUPPORTED`.
  Results load the document too. Completed documents reconstruct the activated
  preparation before checking the seal. Preserve the validator and browser
  support for each retained catalog and preset.
  [MatchService:139–144], [MatchJson:172–188], [MatchJson:212–214],
  [MatchJson:225–237], [SetupApplication:776–794], [result-protocol.ts:26].
- The compact version check cannot see this incompatibility. With unchanged
  versions it accepts the header, so the worker has no reason to select
  retained concession. If native restore reaches the invalid frozen inputs,
  the worker reports `RECOVERY_CORRUPT`. A snapshot bump cannot make an
  unreadable preparation usable.
  [MatchJson:103–127], [SetupSession:226–241], [CompactMatchStore:379–380],
  [SetupApplication:240–247], [SetupApplication:283–289].

[MatchServiceTest:131–162] synthesizes older Human preparations, using today's
skills for the newest Human version. [MatchServiceTest:302–317] checks
rejection without rewriting. Keep actual prior-writer fixtures for the
exhibition cases in the table so changes to today's definitions cannot
silently change the test inputs too.

### Injury and deferred command dispatch

`StepFallDown` and `SteadyFootingContext` save an injury name and, when
needed, `injuryTypePlayerId`. The factory resolves the name against injury
constants. It constructs `DROP_DODGE_FOR_SPP` and `DROP_JUMP` directly with
the player ID and rejects a supplied player ID for other types.
[StepFallDown:103–113], [SteadyFootingContext:107–119],
[SteadyFootingContext:137–152], [InjuryTypeServer:31–32],
[InjuryTypeServerFactory:48–64], [InjuryTypeServerFactory:74–99].

For the remaining types, raw subclass discovery bypasses the rules annotation
and per-key selection. The first generic argument of the direct superclass
must match the injury class. The shortest simple class name wins, with ties
broken by the lexically first fully qualified name. The winner needs a public
no-argument constructor. A shorter competitor can change the next injury
without changing the stored name. A non-generic intermediate superclass can
remove a candidate entirely. Both `Bomb` and `ThrowARock` already have
multiple candidates, so check which types can actually be saved before
enforcing uniqueness.
[Scanner:59–61], [RawScanner:17–29], [InjuryTypeServerFactory:101–118],
[InjuryTypeBomb:21], [InjuryTypeBombWithModifier:5],
[InjuryTypeThrowARock:16], [InjuryTypeThrowARockStalling:14].

Deferred commands use registered instances. The factory records a public
no-argument constructor per ID. Restore constructs the command, verifies
the ID and restores its fields in array order. A legacy name array keeps
its old form. Legacy `DROP_PLAYER` reconstructs the player from context.
[IServerJsonOption:60–61], [DeferredCommandId:5–13], [DeferredCommand:17–37],
[DeferredCommandFactory:26–45], [DeferredCommandFactory:49–65],
[Scanner:93–105], [SteadyFootingContext:107–119],
[SteadyFootingContext:123–142].

### Stored enum fields

Audit both the writer and reader before renaming a constant. For instance,
`PlayerAction.BLITZ_MOVE` has the separate `getName()` value `blitzMove`.
Preserving that value alone breaks fields written as `BLITZ_MOVE`.
[PlayerAction:6–12], [PlayerAction:92–94].

| Stored value | Examples of writers and readers tied to Java spelling |
| --- | --- |
| Player action | Pending activation `action` (also a literal `BLOCK` check) and turn `limitedActions` values. [PendingActivation:23–31], [PendingActivation:45–49], [TurnData:512–515], [TurnData:556–561]. |
| Step phase | `stepPhase` in Pile Driver, Place Ball, Catch Scatter Throw In and Buy Inducements. [StepPileDriver:130–147], [StepPlaceBall:232–258], [StepCatchScatterThrowIn:824–849], [StepBuyInducements:745–764]. |
| Step status and choice | `status` holds an action status or Breathe Fire result. Apothecary stores `apothecaryType`. [StepJump:414–440], [StepDauntless:93–115], [StepUnchannelledFury:110–121], [StepTrickster:261–286], [StepBloodLust:112–128], [StepBreatheFire:222–236], [StepApothecary:566–582]. |
| Native state and dialogs | `teamState`, `blockKind`, `targetSelectionStatus`, injury modification, keyword, position and skill choice modes. [Game:714], [Game:769–771], [BlockTarget:40–50], [TargetSelectionState:151–176], [ModifiedInjuryContext:69–81], [DialogSelectKeywordParameter:75–87], [DialogSelectPositionParameter:69–81], [DialogSelectSkillParameter:66–80]. |
| Reports and dice | Block kind, Breathe Fire result, bribery action, skipped injury parts and Weather Mage effect. Check the stored Step result and presentation readers that consume each value. [DiceDecoration:80–90], [ReportBreatheFire:58–68], [ReportBriberyAndCorruptionReRoll:55–62], [ReportInjury:263–309], [ReportWeatherMageResult:68–78]. |

These examples are a starting point. Check factory-backed names too.
For example, `PassResult.getName()` returns `name()` and its factory uses
`valueOf`. Preparation `lifecycle` also uses enum spelling and needs its own
compatibility decision. [PassResult:6–11], [PassResultFactory:12–18],
[MatchJson:188], [MatchJson:444].

## Engine version inventory

The value `ffb-3.4.0-bb2025-m3d.1` dates to
[2026-09-10](https://github.com/the-grognard-codes/moles-under-the-pitch/commit/bf59ea0030e2eafbb30232d597adb29a6c19de03).
It cannot identify the writing build. The database marker (14), match storage
and records (4), private compact snapshot (3) and engine identify different
contracts. See [ADR 0014:9–25] and
[SetupSession:76].

| Pin or consumer | Action on a version change |
| --- | --- |
| [CompletedMatch:7] | Assign the new engine identifier once. Keep a reviewed matrix of readable engine, snapshot, storage, record, rules and configuration versions. Bind the artifact to that matrix. |
| [SetupSession:472] and [SetupSession:226–228] | Write the selected identifier. The reader currently requires snapshot 3 and an exact engine match **but substitutes the current value when the key is absent**. Require explicit identity for the next contract. Admit an older omission only under a separately specified legacy reader. [RecoverySessionTest:112–122] rejects an unknown engine and snapshot version 99. Add the missing-engine case and exercise mismatches through storage with valid checksums. |
| [SetupApplication:791–794] | Results stamp the serving constant. The seal contains no writer version ([CompactMatchStore:193–200], [MatchJson:242–249]). Before mixing builds, persist provenance with the match and result, validate it and return the actual recorded version. Never relabel old results with a new binary's version. |
| [result-protocol.ts:6] and [result-protocol.ts:26] | Update both the literal type and runtime check. Coordinate server and client support, including cached clients. Test allowed old and new tuples and reject unknown combinations. The current decoder also checks format 4, BB2025, catalog and preset. Replay rejects more than 36 turn entries, a half above 2 or a turn number above 8. Coordinate any wider limits with the result contract and test the boundaries. [result-protocol.ts:36–45], [result-protocol.test.ts:30–36]. |
| [r5-backup-lib.mjs:6–12] and [r5-backup-lib.mjs:66] | This is a historical marker-6, recovery-3, replay-1 manifest check. Keep its old tuple for legacy use. Do not change it to certify a compact backup. A successor needs a distinct manifest and matching restore validation. |
| [r5-backup.mjs:52–54], [r5-backup.mjs:84], [r5-restore.mjs:55–57], [r5-parity.mjs:59–67], [r5-backup.test.mjs:6–13] | Preserve the matching legacy query, manifest, restore, parity and fixture together. A new validator must check the actual compact schema and recorded identities. |

**Replay also depends on the serving build.** [SetupApplication:800]
generates the announcement catalogue from the current BB2025 kickoff and
weather enums ([MatchSplashRules:39–47]). The browser checks the
expected code sets and looks up the saved codes when rendering. A changed
description can alter an old replay even when its digest is unchanged.
Removing a code can break decoding or playback. Preserve a versioned
catalogue or freeze the required presentation facts with the match.
Changing only display text need not bump the engine or private snapshot.
[match-announcements.ts:12–13], [result-protocol.ts:53–59],
[replay-range.ts:119–130], [result-protocol.test.ts:54].

**Fixture audit.** Update current examples in [result-protocol.test.ts:7],
[v2-client.test.ts:286], [m5e-result-browser.test.mjs:24]
and [play-browser.test.mjs:792]. Check the intended format before
changing older examples in [cursor-square-harness.tsx:26],
[reactive-replay-harness.tsx:10], [results-mock.mjs:5] and
[skill-markers-harness.tsx:19]. Keep historical inputs intact where
they document an older result. The same applies to
[computer-match.json:104],
[human-match.json:126],
[disconnect.md:76], [backup-restore.md:10], [recovery.md:14],
[recovery.md:57] and [runtime-compatibility.md:55]. Label any obsolete
operational instructions when replacing them.

Reproduce the complete path and line inventory, including archived copies.
The literal search finds 19 lines outside `.notes` and 102 in 44 historical
files under `.notes` (verification captures and a preserved source snapshot).
Leave the archive unchanged. The second search also finds indirect consumers.
[DefaultSetupSessionTest:75], [DefaultSetupSessionTest:122] and
[RecoverySessionTest:137] assert snapshot 3. Update current writers and
assertions together. Keep negative fixtures for retired formats in
[RecoverySessionTest:62–67], [SetupSessionPlacementTest:529–536] and
[CompactMatchStoreTest:336–351].

```sh
git grep -nF 'ffb-3.4.0-bb2025-m3d.1' c8aa8a009
git grep -nE 'ENGINE_VERSION|engineVersion|EXPECTED_ENGINE|COMPACT_SNAPSHOT_VERSION|snapshotVersion' c8aa8a009 -- ffb-server ffb-statetest browser-client site tools
git log -1 --format='%h %as %s' -S'ffb-3.4.0-bb2025-m3d.1' c8aa8a009 -- '*/CompletedMatch.java'
```

## Freeze one configuration per match

**What works today.** Frozen teams carry ruleset, roster, catalog, preset,
validation facts and resolved catalog data. Restore checks the paired inputs
and recomputes acceptance from stored facts, subject to a code-defined set
of supported catalogs and policies. It does not reload the current saved team.
[MatchJson:103–127], [MatchJson:273–287], [MatchJson:350–397].

**What is missing.** Activation sets BB2025 and selected exhibition options.
Native restore reads explicit options before initializing rules. An omitted
option can still come from the factory. Setup consults limits whose defaults
are 11 on field, two per wide zone and three on the line. The pitch is fixed
at 26 × 15, default setup assumes that geometry, and the half check uses eight
turns. Browser replay also caps the index at 36 entries, half at 2 and turn
number at 8. A six-turn mode cannot expose rejection of a ninth turn or
overtime. Test both before supporting longer games. [result-protocol.ts:36–45].
These paths lack a complete stored mode and league configuration.
[SetupSession:146–161], [Game:733–743], [GameOptions:97–107],
[GameOptions:156–176], [GameOptionFactory:148–156],
[BB2025 SetupMechanic:88–119], [FieldCoordinate:16–17],
[SetupSession:1153–1157], [UtilServerSteps:115].

| Recovery design | Benefits | Failure mode and cost |
| --- | --- | --- |
| Store the resolved immutable values | A backup contains what was played. Restore is independent of current league settings. Values can be compared directly. | Larger saves and a versioned reader. Values alone cannot recover a removed rule implementation. Bound size and verify consistency with both teams. |
| Store immutable definition IDs, versions and content hashes | A single published definition can serve many matches. Smaller per-match payloads. | Resolve the entire dependency graph exactly, including defaults. Retain and back up every referenced definition and executable behavior. A missing object, reused ID or hash mismatch must block recovery. A mutable league ID is insufficient. |

**Proposed contract.** Validate the ruleset, game mode and competition inputs
together before activation. Reject unsupported combinations. Store canonical
effective values with a schema version, definition identities and digest in
the frozen match and private snapshot. Include geometry, regions, orientation,
setup and roster limits, turns, clocks, options, eligible rosters, budget and
skills. Bind the same identity to the first record and result. Expose only
the public facts needed for replay and presentation. Version those formats
before adding fields. Verify agreement on restore before selecting factories.
Use one immutable instance per match for rules, validation, offers and
presentation. A changed league resolves only for new matches. Preserve the
behavior implementation for each supported engine. Measure the extra bytes
and restore time against [ADR 0014:188–204].

### Required same-build test after a league edit

This scenario is a **follow-up for the test-only mode** in the
[ADR request](game-engine-review-adr.md#two-proofs-for-the-implementation-backlog).
It is not one of the passing tests below.

1. On one build create match A under BB2025 with league revision 1, the
   standard pitch, 11 players and eight turns. Use teams legal under both
   revisions. Save during a pending choice. Keep an uninterrupted control
   with the same inputs, clock and dice. Record the resolved digest, both
   coaches' legal actions and targets, region boundaries, setup checks and
   private prompt.
2. Change that league to revision 2 selecting a smaller test mode with
   seven players, six turns and different budget and skill allowances.
   Restart the same binary without warm caches. Create B from revision 2.
   Restore A with the original immutable values even if the current league
   no longer offers revision 1.
3. Alternate A and B on the same worker. Compare each to its own isolated
   control. A must still allow a previously legal edge target outside B,
   require the original setup, offer the same decision and reach turn eight.
   B must reject that target and excess players and end the half at six.
   Check eligible teams, spend and skill limits separately at creation.
   Resolve A's prompt, retry, reconnect, finish and replay both. Verify
   the next roll, records and public geometry, with no cross-match leakage.
4. Tamper with one digest and remove a required referenced definition in
   separate cases. Neither may fall back to today's league or mutate the
   match. Repeat with a transient placement and with a saved team edited
   after activation. Confirm the team edit survives independently.

## Which failures may change a match?

**Today.** Unknown storage fails with `RECOVERY_UNSUPPORTED`. A bad checksum
or failed native decode can produce `RECOVERY_CORRUPT`. An incompatible
snapshot inside known storage has a narrower path. Valid frozen identity and
a readable recorded baseline permit concession status, terminal reads,
applicable receipt retries and an explicit concession at the expected
revision before expiry. This can seal a result without loading the unsupported
native state. It does not resume gameplay. The concession marks the snapshot
as retained. See [CompactMatchStore:216–218], [SetupApplication:240–247],
[SetupApplication:283–289], [SetupApplication:347–375],
[CompactRetainedConcession:18–29], [CompactRetainedConcession:50–70]
and [CompactMatchStoreTest:336–351].

**Required boundary.** Check authorization and bound the envelope before
decoding. Reject an unsupported storage, engine, snapshot or configuration
tuple before native construction. Distinguish known malformed data from an
unsupported reader. Keep the original bytes, generation, receipts and history.
Report a safe error and the failing contract to operators without secrets or
private state. Never reroll, reseed, silently upgrade, auto-concede or erase.
Allow only operations with independently supported data and explicit authority,
including the guarded concession above. Reject unsupported replay with
`REPLAY_UNSUPPORTED`. A corrupt or unsupported public baseline must block that
fallback too. Check all entry points, including worker wake-up, timers, join,
result and retry. Existing tests cover only part of this matrix
([CompactMatchStoreTest:181–198], [CompactMatchStoreTest:1656–1661]).

## Incompatible upgrades during the build phase

**Ordinary retention stays in force.** Expiry and abandonment leave the
preparation activated. Dismissal belongs to the account. Finished, expired
and abandoned records have no automatic deletion. The playable-match cap
and resident eviction control admission and memory. Neither frees durable
history. Routine restart, deploy, league edit, storage pressure or failed
restore cannot invoke the exception.
[ADR 0014:135–155],
[session-retention.md:3–15].

**Decision needed in #792.** The [architecture map:83–88]
requires earlier formats to stay readable unless an ADR retires one.
[ADR 0014:206–210] authorizes the
specific format-4 transition. Its [revisit conditions:242–251]
end clearing after build status. Neither grants a standing reset for another
upgrade. Have the accepted strategy ADR explicitly amend that format policy
and the map with a time-limited, match-only exception. Require a recorded
maintainer decision naming each incompatible transition, affected versions,
environment, losses and recovery point. Until adopted, the existing retirement
rule applies. Preserve D21/D23 retention, ADR 0008 staging, ADR 0012 wire
versioning and [ADR 0013:24–35]'s repository boundary.
Keep the actual roadmap and ADR edits with #792.

### Proposed reset inventory

Scope one authorized environment. Cover waiting preparations, unpublished seeds,
active and suspended matches, expired and abandoned matches and completions,
including every result, history and replay. Establish the inventory from the
actual schema before approving any change.

| Ownership | Required disposition |
| --- | --- |
| Match rows | Remove `compact_chat`, `compact_receipt` and `compact_record` (including keyframes) before `compact_state`. Include preparation requests and invites, optional spectator consent, then `ffb_prepared_matches` with frozen copies and result seals. Include native `ffb_games_serialized` and `ffb_games_info` if present. Verify earlier recovery journal and parent tables are absent at marker 14. For older sources inventory and clear them child first under the approved migration. [game-tables.txt:1–10], [012-compact-match.sql:2–50], [006-v2-invitations.sql:1–23], [014-retire-match-recovery.sql:1–22]. |
| Match membership | **Proposed change to the precedent.** Explicitly include `ffb_v2_match_members` and expiry acknowledgements, including verified orphan rows, in a full match reset. They reference match IDs without a match foreign key. Current cutover preserves them, while fresh provisioning selects them. Do not infer permission from either. Resolve ownership and test absence of stale grants before authorizing the new procedure. [006-v2-membership.sql:1–9], [011-expired-match-acknowledgement.sql:1–5], [match-review-schema.mjs:37–62], [recovery-journal-schema.md:251–257]. |
| Protected data | Compare complete ordered content for `ffb_v2_account`, `ffb_v2_identity`, `ffb_v2_account_scope`, `ffb_saved_teams`, `ffb_v2_saved_teams`, formations, preferences, historical coach, marker, setup and settings rows. Preserve schema metadata except separately approved migrations, ID counters, grants, credentials, external identities and every unrelated dataset. Stop on an unknown table or dependency. [match-review-schema.mjs:24–62], [match-review.md:118–130], [hosted-upgrade.md:3–6]. |
| Process and client state | Stop residents, timers, staged boards, subscriptions, computer children and retry queues. Invalidate old match links, invites, draft chat and pending match commands. Fence pre-upgrade requests, including create and join, so retries cannot recreate cleared preparations. Preserve independent team retries and settings in shared browser storage. Test returning stale tabs. [daemon.mjs:202–249], [v2-client.ts:132–148], [v2-client.ts:1047–1083], [play-entry.tsx:667–675]. |
| Separate copies | Secure backups, archived replay files, logs, quarantine state and heap dumps independently. Reconcile suspect match IDs before restart. Keep private evidence and unrelated training artifacts out of the clear. Removing playable matches cannot recall copies already delivered. [match-review.md:127–130], [match-memory-isolation-outcome.md:98–133], [training README:12–41]. |

### Approval, failure and paired rollback

1. **Before the window**, document the incompatible change and why a
   supported reader cannot cover it. Record old and candidate revisions,
   version matrix, schema, target identity, expected table counts, allowed
   changes, outage notice, rollback owner and maintainer approval. Verify
   space, packet limits, transaction support, grants, foreign keys, triggers
   and any other writers. Abort on mismatch.
2. **Quiesce all writers** and prevent restart. Save matching server,
   worker, browser release, configuration and external definitions. Make a
   private whole-database backup with checksums. Restore into a separate
   empty database and compare ordered binary-safe dumps. Prove the old
   build can load the restored data. Keep the original untouched.
   [match-database-backup.sh:1–71], [recovery-journal-schema.md:229–243].
3. **Rehearse on the candidate.** Preview the exact allowlist, compare
   host, port, data directory and database. Clear only approved rows in a
   transaction. Check zero selected rows, no dangling references and exact
   protected content before promotion. Validate migrations separately.
   Stop and roll back an open transaction on failure. For an interrupted or
   uncertain commit, failed parity or partial DDL, isolate the copy and
   rebuild from verified backup. Never blindly repeat the operation.
4. **Switch as a pair.** Keep public writes blocked. Verify schema and
   health, sign-in and permissions, saved teams, formations and preferences.
   Old match reads, invitations, retries, replay and computer jobs must
   stay unavailable. Exercise a new match, a real computer decision,
   recovery, reconnect, spectator catch-up, completion and replay. Reopen
   only after acceptance. [hosted-upgrade.md:58–81], [recovery-journal-schema.md:258–273].
5. **On failure**, stop all writers, preserve the newer copy and restore
   the verified pre-clear database with its original binaries, configuration,
   worker and browser. Verify parity, old-match recovery, accounts, teams
   and health before reopening. Every table rewinds to the backup point.
   If any intervening writes exist, block automatic rollback and reconcile
   them with the maintainer first. The [prior rehearsal:10–22]
   demonstrates the effect on settings. See [hosted-upgrade.md:130–142].

**Tooling gap.** The cutover clear accepts marker 12. Hosted preparation
does not accept an existing marker 14 source. The local review helper is
Docker-specific and compares retained row counts. These procedures cannot
certify a new full reset at marker 14. Require a scoped implementation and
a failure-injection rehearsal before using the exception.
[clear-matches-for-cutover.mjs:26–57], [hosted-cutover.mjs:83–99],
[dev-local-clear-games.mjs:52–115].

## Draft roadmap gate before public release

Add a separate milestone alongside the [engine roadmap](../roadmap.md#engine-lane)
when #792 is accepted. **The build-phase reset exception expires at entry to
this gate. Public release is blocked until the maintainer accepts all evidence.**

| Owner | Exit evidence |
| --- | --- |
| Engine and persistence | Publish the supported reader/writer matrix and retention horizon. Record build provenance, version behavior, immutable settings and all private and public formats. Reject unknown tuples safely. Keep fixtures from each supported writer in CI. |
| Match application | Upgrade representative active, suspended, pending and finished matches. Prove resumable, idempotent migration with interruption, retry and corruption cases. Compare offers, clocks, next draws, receipts, results, access and preserved account and team data. No destructive shortcut. |
| Browser and replay | Seek and play historical matches across versions from stored outcomes. Verify keyframes, digests, score, announcements, authorization and privacy, including after fresh login. Render a prior writer’s kickoff and weather events after changing the current catalogue and compare the historic text and codes. Exercise mixed client versions, reconnect and gap repair. |
| Operations | Rehearse forward upgrade, failed promotion, paired rollback with intervening writes and independent backup restoration on clean infrastructure. Verify all retained versions, configuration and external dependencies. Record measured recovery time and data loss against maintainer-approved targets and publish the runbook and evidence. |

Reopen the gate when a format, rules implementation, compatibility window or
backup dependency changes. Same-build tests remain required on every slice.

## Synthetic verification and handoff

Local run on Windows with Temurin 21.0.11, Maven 3.9.9 and Node 26.12.1.
The baseline selectors passed **73 tests** (59 server, 14 state). **15 more**
passed against an isolated MariaDB 11.8.9 container. No tests in these
selections were skipped. The new [modifier test](../../ffb-server/src/test/java/com/fumbbl/ffb/server/match/CompactMatchSnapshotTest.java)
also passed separately. It restores movement and strength changes, removes
them by source and checks that the cause of a failed restore names the
unknown modifier. The references below identify the baseline tests.

| Check | Evidence and limits |
| --- | --- |
| Restart with a pending decision | [RecoveryScenariosTest:172–187] leaves an uphill block die to the defender. [RecoveryScenariosTest:304–318] and [RecoveryProcessFixture:15–22] check snapshot byte parity in a child JVM. The parent compares views, continues and repeats the request without changing the snapshot. This fixture copies receipts in memory ([CompactSessionFixture:116–126]). The JDBC cases below exercise durable receipts. |
| Continue to full time | Human–Orc seed 103 reached revision 395 with eight reaction boundaries. Orc–Human seed 107 reached 425 with nine. The driver checks next responses, captures and views. It normalizes wall time and omits digest and last record time in one comparison. It can accept rejection at a specific unresolved Hail Mary boundary, so its pass alone cannot prove every continuation. A separate test covers the rolled result. [CompactMatchSnapshotTest:58–65], [CompactMatchSnapshotTest:91–149], [CompactMatchSnapshotTest:1056–1069], [PassPromptRecoveryTest:47–65]. |
| Save, stage, retry and crash | Save and resume advanced generation 1→5 at revision 0. Staging reverted to base after restart. A cold duplicate returned one private receipt. Reusing the ID with changed content failed. Halting the child before and after terminal commit yielded (generation, revision, document version) of (1, 0, 3) without a receipt and (2, 1, 4) with one. [CompactMatchStoreTest:353–373], [CompactMatchStoreTest:499–550], [CompactMatchStoreTest:1016–1041], [RecoverySessionTest:79–110]. |
| Reconnect, repair, completion and replay | The two-coach scenario replaced a connection, retried and repaired a gap. A cold worker then read stored ranges with an unreadable native snapshot. The audit rejected altered, missing and reordered history. A separate full match compared the browser reducer to spectator views. [CompactMatchStoreTest:760–818], [CompactMatchStoreTest:1303–1353], [CompactMatchStoreTest:1546–1571], [Format4ParityTest:20–47], [play-browser.test.mjs:105], [play-browser.test.mjs:716]. |

### Reproduce the evidence

Use the pinned [bootstrap](../../tools/bootstrap.ps1) and
[build wrapper](../../tools/target-build.ps1). Omit `-Offline` for an empty
dependency cache. The first selection runs 73 tests on the baseline and
includes the additional modifier test on this branch.

```powershell
$tests = @(
    'CompactMatchSnapshotTest', 'PassPromptRecoveryTest', 'Format4RecordsTest',
    'Format4ParityTest', 'MatchCatchupTailTest', 'MatchResultV2Test',
    'RecoveryDiceTest', 'RecoveryNativeJsonTest', 'SetupSessionPlacementTest',
    'RecoveryScenariosTest', 'RecoverySessionTest'
)
./tools/target-build.ps1 test -Offline -Test ($tests -join ',')
```

The JDBC suite creates and drops fixture tables. Use a **new, disposable,
empty loopback database** named `ffb_compact_match_test` with the test-only
connection variables `COMPACT_MATCH_TEST_JDBC_URL` and
`COMPACT_MATCH_TEST_JDBC_PASSWORD`. See the fixture guards in [CompactMatchStoreTest:117–159].
Verify the executed count because a missing database can skip this class.
The fixture creates compact tables from migrations 012 and 013 and the
prepared matches table from 003. It normally mocks `MatchService`.
`completedPreparationAgreesWithTheFinalRecordAndRejectsAChangedSeal` uses
a real service backed by `JdbcMatchRepository` to load the completed match
and check the result and seal. [CompactMatchStoreTest:1327–1353].
These tests do not rehearse a marker-14 upgrade.

```powershell
$cases = @(
    'liveWorkerRefusesLegacyAndUnknownStorageOnColdReads',
    'incompatibleNativeSessionConcedesFromItsRecordedView',
    'saveAndResumeAdvanceGenerationAtOneRevision',
    'confirmationCommitsTheStagedSwapAfterRefusedCommands',
    'twoDevicesAndColdRetryUseOnePrivateReceipt',
    'repairsAfterCommit',
    'repairsAfterRollback',
    'twoCoachesApplyCommittedChangesAndRepairFromAStoredKeyframe',
    'processDeathBeforeCommit',
    'processDeathAfterCommit',
    'boundedTailIgnoresOlderHistoryAndRejectsMissingLastOrGap',
    'terminalFixtureSeeksAndPagesOnlyTheRecordedProjection',
    'completedPreparationAgreesWithTheFinalRecordAndRejectsAChangedSeal',
    'auditRebuildsEveryFrameAndRejectsAlteredMissingAndReorderedRecords',
    'independentlyChangedGenerationOrSnapshotFailsChecksumValidation'
)
./tools/target-build.ps1 test -Offline -Module ffb-server -Test ('CompactMatchStoreTest#' + ($cases -join '+'))
```

**Decision for #792.** Keep recovery checks beside each proposed move. Budget
the configuration change and stable identifiers before splitting Steps.
Assign the league-edit proof, missing-version checks, historical readers and
reset rehearsal explicitly. The evidence covers synthetic same-build behavior.
It does not certify cross-build equivalence, production traffic, migration,
rollback or a hosted deployment. No hosted data was read and no upgrade or
reset was performed. Link the merged outcome on #791 and index it on #550
when the maintainer closes the decision.

[SetupSession:1619–1646]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/match/SetupSession.java#L1619-L1646
[SetupSession:417–450]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/match/SetupSession.java#L417-L450
[SetupSession:468–483]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/match/SetupSession.java#L468-L483
[CompactMatchStore:123–175]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/match/CompactMatchStore.java#L123-L175
[SetupApplication:208–232]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/match/SetupApplication.java#L208-L232
[CompactMatchStoreTest:353–373]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/test/java/com/fumbbl/ffb/server/match/CompactMatchStoreTest.java#L353-L373
[CompactMatchStore:341–406]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/match/CompactMatchStore.java#L341-L406
[CompactMatchStoreTest:1211–1225]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/test/java/com/fumbbl/ffb/server/match/CompactMatchStoreTest.java#L1211-L1225
[SetupApplication:240–255]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/match/SetupApplication.java#L240-L255
[SetupSession:226–241]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/match/SetupSession.java#L226-L241
[SetupSession:296–325]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/match/SetupSession.java#L296-L325
[GameState:448–510]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/GameState.java#L448-L510
[SetupSession:551–567]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/match/SetupSession.java#L551-L567
[GameState:431–446]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/GameState.java#L431-L446
[SetupSession:320–384]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/match/SetupSession.java#L320-L384
[SetupSession:494–508]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/match/SetupSession.java#L494-L508
[SetupApplication:281–293]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/match/SetupApplication.java#L281-L293
[SetupApplication:316–340]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/match/SetupApplication.java#L316-L340
[SetupApplication:394–403]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/match/SetupApplication.java#L394-L403
[CompactMatchStore:323–332]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/match/CompactMatchStore.java#L323-L332
[ReactiveDecision:192–209]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/match/ReactiveDecision.java#L192-L209
[SetupSession:251–295]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/match/SetupSession.java#L251-L295
[RecoverySessionTest:124–191]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-statetest/src/test/java/com/fumbbl/ffb/test/RecoverySessionTest.java#L124-L191
[Format4Records:62–85]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/match/Format4Records.java#L62-L85
[format-4.json:2]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/resources/match/format-4.json#L2
[CompactRecordDigest:7–16]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/match/CompactRecordDigest.java#L7-L16
[SetupApplication:779–800]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/match/SetupApplication.java#L779-L800
[CompactMatchHistory:34–73]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/match/CompactMatchHistory.java#L34-L73
[SetupApplication:834–849]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/match/SetupApplication.java#L834-L849
[MatchCatchupTail:12–13]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/match/MatchCatchupTail.java#L12-L13
[MatchCatchupTail:98–109]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/match/MatchCatchupTail.java#L98-L109
[CompactMatchChat:27–55]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/match/CompactMatchChat.java#L27-L55
[ADR 0014:116–133]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/docs/adr/0014-match-state-records-and-live-sync.md#L116-L133
[ADR 0008:10–39]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/docs/adr/0008-staged-placements.md#L10-L39
[SetupApplication:317–329]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/match/SetupApplication.java#L317-L329
[CompactMatchSnapshotTest:774–797]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/test/java/com/fumbbl/ffb/server/match/CompactMatchSnapshotTest.java#L774-L797
[RecoveryScenariosTest:158–169]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-statetest/src/test/java/com/fumbbl/ffb/test/RecoveryScenariosTest.java#L158-L169
[ScannerSingleton:9–15]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-common/src/main/java/com/fumbbl/ffb/util/ScannerSingleton.java#L9-L15
[RawScanner:32–44]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-common/src/main/java/com/fumbbl/ffb/util/RawScanner.java#L32-L44
[Scanner:127–165]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-common/src/main/java/com/fumbbl/ffb/util/Scanner.java#L127-L165
[StepFactory:93–117]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/step/StepFactory.java#L93-L117
[ReactiveDecision:52–55]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/match/ReactiveDecision.java#L52-L55
[AbstractStep:242–261]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/step/AbstractStep.java#L242-L261
[IServerJsonOption:193–196]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/IServerJsonOption.java#L193-L196
[UtilJson:108–112]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-common/src/main/java/com/fumbbl/ffb/json/UtilJson.java#L108-L112
[StepId:26–27]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/step/StepId.java#L26-L27
[StepIdFactory:17–24]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/factory/StepIdFactory.java#L17-L24
[StepFactory:77–90]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/step/StepFactory.java#L77-L90
[StepStack:94–115]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/step/StepStack.java#L94-L115
[StepResult:100–129]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/step/StepResult.java#L100-L129
[PassPromptRecoveryTest:47–65]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/test/java/com/fumbbl/ffb/server/match/PassPromptRecoveryTest.java#L47-L65
[CompactMatchSnapshotTest:284–342]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/test/java/com/fumbbl/ffb/server/match/CompactMatchSnapshotTest.java#L284-L342
[StepParameter:7–36]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/step/StepParameter.java#L7-L36
[StepConsumeParameter:69–84]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/step/bb2025/shared/StepConsumeParameter.java#L69-L84
[StepBlockRollMultiple:522–540]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/step/bb2025/mutliblock/StepBlockRollMultiple.java#L522-L540
[DropPlayerContext:158–198]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/model/DropPlayerContext.java#L158-L198
[RecoveryNativeJson:44–60]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/match/RecoveryNativeJson.java#L44-L60
[RecoveryNativeJsonTest:11–35]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/test/java/com/fumbbl/ffb/server/match/RecoveryNativeJsonTest.java#L11-L35
[RosterPlayer:686]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-common/src/main/java/com/fumbbl/ffb/model/RosterPlayer.java#L686
[RosterPlayer:750]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-common/src/main/java/com/fumbbl/ffb/model/RosterPlayer.java#L750
[JsonTemporaryModifiersMapOption:21–54]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-common/src/main/java/com/fumbbl/ffb/json/JsonTemporaryModifiersMapOption.java#L21-L54
[TemporaryStatModifier:6–20]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-common/src/main/java/com/fumbbl/ffb/modifiers/TemporaryStatModifier.java#L6-L20
[TemporaryStatModifierFactory:22–30]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-common/src/main/java/com/fumbbl/ffb/factory/TemporaryStatModifierFactory.java#L22-L30
[TemporaryStatIncrementer:5–12]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-common/src/main/java/com/fumbbl/ffb/modifiers/TemporaryStatIncrementer.java#L5-L12
[TemporaryStatDecrementer:5–12]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-common/src/main/java/com/fumbbl/ffb/modifiers/TemporaryStatDecrementer.java#L5-L12
[RecoveryNativeJson:13–36]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/match/RecoveryNativeJson.java#L13-L36
[SetupSession:265–283]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/match/SetupSession.java#L265-L283
[RecoverySessionTest:112–122]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-statetest/src/test/java/com/fumbbl/ffb/test/RecoverySessionTest.java#L112-L122
[CompactMatchSnapshotTest:943–981]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/test/java/com/fumbbl/ffb/server/match/CompactMatchSnapshotTest.java#L943-L981
[RecoveryDice:12–45]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/match/RecoveryDice.java#L12-L45
[SetupSession:341–354]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/match/SetupSession.java#L341-L354
[SetupSession:426–437]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/match/SetupSession.java#L426-L437
[RecoveryDiceTest:12–36]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/test/java/com/fumbbl/ffb/server/match/RecoveryDiceTest.java#L12-L36
[CompactMatchWrite:18–32]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/match/CompactMatchWrite.java#L18-L32
[CompactHistoryAudit:45–76]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/match/CompactHistoryAudit.java#L45-L76
[CompactMatchHistory:34–55]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/match/CompactMatchHistory.java#L34-L55
[ADR 0012:6–12]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/docs/adr/0012-versioned-browser-protocol.md#L6-L12
[Format4RecordsTest:33–87]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/test/java/com/fumbbl/ffb/server/match/Format4RecordsTest.java#L33-L87
[CompactMatchStoreTest:1546–1571]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/test/java/com/fumbbl/ffb/server/match/CompactMatchStoreTest.java#L1546-L1571
[ADR 0014:9–25]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/docs/adr/0014-match-state-records-and-live-sync.md#L9-L25
[SetupSession:76]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/match/SetupSession.java#L76
[CompletedMatch:7]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/match/CompletedMatch.java#L7
[SetupSession:472]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/match/SetupSession.java#L472
[SetupSession:226–228]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/match/SetupSession.java#L226-L228
[SetupApplication:791–794]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/match/SetupApplication.java#L791-L794
[CompactMatchStore:193–200]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/match/CompactMatchStore.java#L193-L200
[MatchJson:242–249]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/match/MatchJson.java#L242-L249
[result-protocol.ts:6]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/browser-client/src/result-protocol.ts#L6
[result-protocol.ts:26]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/browser-client/src/result-protocol.ts#L26
[result-protocol.ts:36–45]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/browser-client/src/result-protocol.ts#L36-L45
[result-protocol.test.ts:30–36]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/browser-client/test/result-protocol.test.ts#L30-L36
[r5-backup-lib.mjs:6–12]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/tools/r5-backup-lib.mjs#L6-L12
[r5-backup-lib.mjs:66]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/tools/r5-backup-lib.mjs#L66
[r5-backup.mjs:52–54]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/tools/r5-backup.mjs#L52-L54
[r5-backup.mjs:84]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/tools/r5-backup.mjs#L84
[r5-restore.mjs:55–57]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/tools/r5-restore.mjs#L55-L57
[r5-parity.mjs:59–67]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/tools/r5-parity.mjs#L59-L67
[r5-backup.test.mjs:6–13]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/tools/test/r5-backup.test.mjs#L6-L13
[SetupApplication:800]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/match/SetupApplication.java#L800
[MatchSplashRules:39–47]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/match/bb2025/MatchSplashRules.java#L39-L47
[match-announcements.ts:12–13]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/browser-client/src/match-announcements.ts#L12-L13
[result-protocol.ts:53–59]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/browser-client/src/result-protocol.ts#L53-L59
[replay-range.ts:119–130]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/browser-client/src/replay-range.ts#L119-L130
[result-protocol.test.ts:54]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/browser-client/test/result-protocol.test.ts#L54
[result-protocol.test.ts:7]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/browser-client/test/result-protocol.test.ts#L7
[v2-client.test.ts:286]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/browser-client/test/v2-client.test.ts#L286
[m5e-result-browser.test.mjs:24]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/site/test/m5e-result-browser.test.mjs#L24
[play-browser.test.mjs:792]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/site/test/play-browser.test.mjs#L792
[cursor-square-harness.tsx:26]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/browser-client/test/cursor-square-harness.tsx#L26
[reactive-replay-harness.tsx:10]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/browser-client/test/reactive-replay-harness.tsx#L10
[results-mock.mjs:5]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/browser-client/test/results-mock.mjs#L5
[skill-markers-harness.tsx:19]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/browser-client/test/skill-markers-harness.tsx#L19
[computer-match.json:104]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/docs/specs/references/coach-oriented-match-ui/computer-match.json#L104
[human-match.json:126]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/docs/specs/references/coach-oriented-match-ui/human-match.json#L126
[disconnect.md:76]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/browser-client/disconnect.md#L76
[backup-restore.md:10]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/containers/local/backup-restore.md#L10
[recovery.md:14]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/containers/local/recovery.md#L14
[recovery.md:57]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/containers/local/recovery.md#L57
[runtime-compatibility.md:55]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/containers/local/runtime-compatibility.md#L55
[MatchJson:103–127]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/match/MatchJson.java#L103-L127
[MatchJson:273–287]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/match/MatchJson.java#L273-L287
[MatchJson:350–397]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/match/MatchJson.java#L350-L397
[SetupSession:146–161]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/match/SetupSession.java#L146-L161
[Game:733–743]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-common/src/main/java/com/fumbbl/ffb/model/Game.java#L733-L743
[GameOptions:97–107]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-common/src/main/java/com/fumbbl/ffb/model/GameOptions.java#L97-L107
[GameOptions:156–176]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-common/src/main/java/com/fumbbl/ffb/model/GameOptions.java#L156-L176
[GameOptionFactory:148–156]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-common/src/main/java/com/fumbbl/ffb/factory/GameOptionFactory.java#L148-L156
[BB2025 SetupMechanic:88–119]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/mechanic/bb2025/SetupMechanic.java#L88-L119
[FieldCoordinate:16–17]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-common/src/main/java/com/fumbbl/ffb/FieldCoordinate.java#L16-L17
[SetupSession:1153–1157]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/match/SetupSession.java#L1153-L1157
[UtilServerSteps:115]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/step/UtilServerSteps.java#L115
[ADR 0014:188–204]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/docs/adr/0014-match-state-records-and-live-sync.md#L188-L204
[CompactMatchStore:216–218]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/match/CompactMatchStore.java#L216-L218
[SetupApplication:240–247]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/match/SetupApplication.java#L240-L247
[SetupApplication:283–289]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/match/SetupApplication.java#L283-L289
[SetupApplication:347–375]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/match/SetupApplication.java#L347-L375
[CompactRetainedConcession:18–29]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/match/CompactRetainedConcession.java#L18-L29
[CompactRetainedConcession:50–70]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/match/CompactRetainedConcession.java#L50-L70
[CompactMatchStoreTest:336–351]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/test/java/com/fumbbl/ffb/server/match/CompactMatchStoreTest.java#L336-L351
[CompactMatchStoreTest:181–198]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/test/java/com/fumbbl/ffb/server/match/CompactMatchStoreTest.java#L181-L198
[CompactMatchStoreTest:1656–1661]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/test/java/com/fumbbl/ffb/server/match/CompactMatchStoreTest.java#L1656-L1661
[ADR 0014:135–155]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/docs/adr/0014-match-state-records-and-live-sync.md#L135-L155
[session-retention.md:3–15]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/containers/local/session-retention.md#L3-L15
[architecture map:83–88]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/docs/agents/architecture-map.md#L83-L88
[ADR 0014:206–210]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/docs/adr/0014-match-state-records-and-live-sync.md#L206-L210
[revisit conditions:242–251]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/docs/adr/0014-match-state-records-and-live-sync.md#L242-L251
[ADR 0013:24–35]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/docs/adr/0013-application-seams.md#L24-L35
[game-tables.txt:1–10]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/resources/local-schema/game-tables.txt#L1-L10
[012-compact-match.sql:2–50]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/resources/local-schema/012-compact-match.sql#L2-L50
[006-v2-invitations.sql:1–23]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/resources/local-schema/006-v2-invitations.sql#L1-L23
[014-retire-match-recovery.sql:1–22]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/resources/local-schema/014-retire-match-recovery.sql#L1-L22
[006-v2-membership.sql:1–9]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/resources/local-schema/006-v2-membership.sql#L1-L9
[011-expired-match-acknowledgement.sql:1–5]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/resources/local-schema/011-expired-match-acknowledgement.sql#L1-L5
[match-review-schema.mjs:37–62]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/tools/match-review-schema.mjs#L37-L62
[recovery-journal-schema.md:251–257]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/docs/operations/recovery-journal-schema.md#L251-L257
[match-review-schema.mjs:24–62]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/tools/match-review-schema.mjs#L24-L62
[match-review.md:118–130]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/containers/local/match-review.md#L118-L130
[hosted-upgrade.md:3–6]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/deployment/game-service/hosted-upgrade.md#L3-L6
[daemon.mjs:202–249]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/computer-player/src/daemon.mjs#L202-L249
[v2-client.ts:132–148]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/browser-client/src/v2-client.ts#L132-L148
[v2-client.ts:1047–1083]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/browser-client/src/v2-client.ts#L1047-L1083
[play-entry.tsx:667–675]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/browser-client/src/play-entry.tsx#L667-L675
[match-review.md:127–130]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/containers/local/match-review.md#L127-L130
[match-memory-isolation-outcome.md:98–133]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/docs/specs/match-memory-isolation-outcome.md#L98-L133
[training README:12–41]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/computer-player/training/README.md#L12-L41
[match-database-backup.sh:1–71]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/tools/match-database-backup.sh#L1-L71
[recovery-journal-schema.md:229–243]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/docs/operations/recovery-journal-schema.md#L229-L243
[hosted-upgrade.md:58–81]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/deployment/game-service/hosted-upgrade.md#L58-L81
[recovery-journal-schema.md:258–273]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/docs/operations/recovery-journal-schema.md#L258-L273
[prior rehearsal:10–22]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/docs/specs/match-state-sync-11a-outcome.md#L10-L22
[hosted-upgrade.md:130–142]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/deployment/game-service/hosted-upgrade.md#L130-L142
[clear-matches-for-cutover.mjs:26–57]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/tools/clear-matches-for-cutover.mjs#L26-L57
[hosted-cutover.mjs:83–99]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/tools/hosted-cutover.mjs#L83-L99
[dev-local-clear-games.mjs:52–115]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/tools/dev-local-clear-games.mjs#L52-L115
[RecoveryScenariosTest:172–187]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-statetest/src/test/java/com/fumbbl/ffb/test/RecoveryScenariosTest.java#L172-L187
[RecoveryScenariosTest:304–318]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-statetest/src/test/java/com/fumbbl/ffb/test/RecoveryScenariosTest.java#L304-L318
[RecoveryProcessFixture:15–22]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-statetest/src/test/java/com/fumbbl/ffb/test/RecoveryProcessFixture.java#L15-L22
[CompactSessionFixture:116–126]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/test/java/com/fumbbl/ffb/server/match/CompactSessionFixture.java#L116-L126
[CompactMatchSnapshotTest:58–65]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/test/java/com/fumbbl/ffb/server/match/CompactMatchSnapshotTest.java#L58-L65
[CompactMatchSnapshotTest:91–149]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/test/java/com/fumbbl/ffb/server/match/CompactMatchSnapshotTest.java#L91-L149
[CompactMatchSnapshotTest:1056–1069]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/test/java/com/fumbbl/ffb/server/match/CompactMatchSnapshotTest.java#L1056-L1069
[CompactMatchStoreTest:499–550]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/test/java/com/fumbbl/ffb/server/match/CompactMatchStoreTest.java#L499-L550
[CompactMatchStoreTest:1016–1041]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/test/java/com/fumbbl/ffb/server/match/CompactMatchStoreTest.java#L1016-L1041
[RecoverySessionTest:79–110]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-statetest/src/test/java/com/fumbbl/ffb/test/RecoverySessionTest.java#L79-L110
[CompactMatchStoreTest:760–818]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/test/java/com/fumbbl/ffb/server/match/CompactMatchStoreTest.java#L760-L818
[CompactMatchStoreTest:1303–1353]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/test/java/com/fumbbl/ffb/server/match/CompactMatchStoreTest.java#L1303-L1353
[Format4ParityTest:20–47]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/test/java/com/fumbbl/ffb/server/match/Format4ParityTest.java#L20-L47
[play-browser.test.mjs:105]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/site/test/play-browser.test.mjs#L105
[play-browser.test.mjs:716]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/site/test/play-browser.test.mjs#L716
[CompactMatchStoreTest:117–159]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/test/java/com/fumbbl/ffb/server/match/CompactMatchStoreTest.java#L117-L159
[CompactMatchStore:379–380]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/match/CompactMatchStore.java#L379-L380
[CompactMatchSnapshotTest:342–405]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/test/java/com/fumbbl/ffb/server/match/CompactMatchSnapshotTest.java#L342-L405
[StepPileDriver:130–147]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/step/bb2025/foul/StepPileDriver.java#L130-L147
[RosterCatalog:21–27]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/team/bb2025/RosterCatalog.java#L21-L27
[RosterCatalog:106]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/team/bb2025/RosterCatalog.java#L106
[MatchJson:395–430]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/match/MatchJson.java#L395-L430
[MatchService:139–144]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/match/MatchService.java#L139-L144
[MatchJson:172–188]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/match/MatchJson.java#L172-L188
[MatchJson:212–214]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/match/MatchJson.java#L212-L214
[MatchJson:225–237]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/match/MatchJson.java#L225-L237
[SetupApplication:776–794]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/match/SetupApplication.java#L776-L794
[MatchServiceTest:131–162]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/test/java/com/fumbbl/ffb/server/match/MatchServiceTest.java#L131-L162
[MatchServiceTest:302–317]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/test/java/com/fumbbl/ffb/server/match/MatchServiceTest.java#L302-L317
[StepFallDown:103–113]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/step/bb2025/move/StepFallDown.java#L103-L113
[SteadyFootingContext:107–119]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/model/SteadyFootingContext.java#L107-L119
[SteadyFootingContext:137–152]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/model/SteadyFootingContext.java#L137-L152
[InjuryTypeServer:31–32]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/injury/injuryType/InjuryTypeServer.java#L31-L32
[InjuryTypeServerFactory:48–64]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/factory/InjuryTypeServerFactory.java#L48-L64
[InjuryTypeServerFactory:74–99]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/factory/InjuryTypeServerFactory.java#L74-L99
[Scanner:59–61]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-common/src/main/java/com/fumbbl/ffb/util/Scanner.java#L59-L61
[RawScanner:17–29]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-common/src/main/java/com/fumbbl/ffb/util/RawScanner.java#L17-L29
[InjuryTypeServerFactory:101–118]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/factory/InjuryTypeServerFactory.java#L101-L118
[InjuryTypeBomb:21]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/injury/injuryType/InjuryTypeBomb.java#L21
[InjuryTypeBombWithModifier:5]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/injury/injuryType/InjuryTypeBombWithModifier.java#L5
[InjuryTypeThrowARock:16]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/injury/injuryType/InjuryTypeThrowARock.java#L16
[InjuryTypeThrowARockStalling:14]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/injury/injuryType/InjuryTypeThrowARockStalling.java#L14
[IServerJsonOption:60–61]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/IServerJsonOption.java#L60-L61
[DeferredCommandId:5–13]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/step/DeferredCommandId.java#L5-L13
[DeferredCommand:17–37]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/step/DeferredCommand.java#L17-L37
[DeferredCommandFactory:26–45]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/factory/bb2025/DeferredCommandFactory.java#L26-L45
[DeferredCommandFactory:49–65]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/factory/bb2025/DeferredCommandFactory.java#L49-L65
[Scanner:93–105]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-common/src/main/java/com/fumbbl/ffb/util/Scanner.java#L93-L105
[SteadyFootingContext:123–142]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/model/SteadyFootingContext.java#L123-L142
[PlayerAction:6–12]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-common/src/main/java/com/fumbbl/ffb/PlayerAction.java#L6-L12
[PlayerAction:92–94]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-common/src/main/java/com/fumbbl/ffb/PlayerAction.java#L92-L94
[PendingActivation:23–31]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/match/PendingActivation.java#L23-L31
[PendingActivation:45–49]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/match/PendingActivation.java#L45-L49
[TurnData:512–515]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-common/src/main/java/com/fumbbl/ffb/model/TurnData.java#L512-L515
[TurnData:556–561]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-common/src/main/java/com/fumbbl/ffb/model/TurnData.java#L556-L561
[StepPlaceBall:232–258]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/step/bb2025/shared/StepPlaceBall.java#L232-L258
[StepCatchScatterThrowIn:824–849]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/step/bb2025/shared/StepCatchScatterThrowIn.java#L824-L849
[StepBuyInducements:745–764]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/step/bb2025/start/StepBuyInducements.java#L745-L764
[StepJump:414–440]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/step/bb2025/move/StepJump.java#L414-L440
[StepDauntless:93–115]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/step/action/block/StepDauntless.java#L93-L115
[StepUnchannelledFury:110–121]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/step/bb2025/StepUnchannelledFury.java#L110-L121
[StepTrickster:261–286]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/step/bb2025/block/StepTrickster.java#L261-L286
[StepBloodLust:112–128]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/step/bb2025/shared/StepBloodLust.java#L112-L128
[StepBreatheFire:222–236]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/step/bb2025/block/StepBreatheFire.java#L222-L236
[StepApothecary:566–582]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/step/bb2025/shared/StepApothecary.java#L566-L582
[Game:714]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-common/src/main/java/com/fumbbl/ffb/model/Game.java#L714
[Game:769–771]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-common/src/main/java/com/fumbbl/ffb/model/Game.java#L769-L771
[BlockTarget:40–50]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-common/src/main/java/com/fumbbl/ffb/model/BlockTarget.java#L40-L50
[TargetSelectionState:151–176]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-common/src/main/java/com/fumbbl/ffb/model/TargetSelectionState.java#L151-L176
[ModifiedInjuryContext:69–81]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-common/src/main/java/com/fumbbl/ffb/injury/context/ModifiedInjuryContext.java#L69-L81
[DialogSelectKeywordParameter:75–87]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-common/src/main/java/com/fumbbl/ffb/dialog/DialogSelectKeywordParameter.java#L75-L87
[DialogSelectPositionParameter:69–81]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-common/src/main/java/com/fumbbl/ffb/dialog/DialogSelectPositionParameter.java#L69-L81
[DialogSelectSkillParameter:66–80]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-common/src/main/java/com/fumbbl/ffb/dialog/DialogSelectSkillParameter.java#L66-L80
[DiceDecoration:80–90]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-common/src/main/java/com/fumbbl/ffb/DiceDecoration.java#L80-L90
[ReportBreatheFire:58–68]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-common/src/main/java/com/fumbbl/ffb/report/bb2025/ReportBreatheFire.java#L58-L68
[ReportBriberyAndCorruptionReRoll:55–62]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-common/src/main/java/com/fumbbl/ffb/report/bb2025/ReportBriberyAndCorruptionReRoll.java#L55-L62
[ReportInjury:263–309]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-common/src/main/java/com/fumbbl/ffb/report/bb2025/ReportInjury.java#L263-L309
[ReportWeatherMageResult:68–78]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-common/src/main/java/com/fumbbl/ffb/report/bb2025/ReportWeatherMageResult.java#L68-L78
[PassResult:6–11]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-common/src/main/java/com/fumbbl/ffb/mechanics/PassResult.java#L6-L11
[PassResultFactory:12–18]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-common/src/main/java/com/fumbbl/ffb/factory/PassResultFactory.java#L12-L18
[MatchJson:188]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/match/MatchJson.java#L188
[MatchJson:444]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/match/MatchJson.java#L444
[DefaultSetupSessionTest:75]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-statetest/src/test/java/com/fumbbl/ffb/test/DefaultSetupSessionTest.java#L75
[DefaultSetupSessionTest:122]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-statetest/src/test/java/com/fumbbl/ffb/test/DefaultSetupSessionTest.java#L122
[RecoverySessionTest:137]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-statetest/src/test/java/com/fumbbl/ffb/test/RecoverySessionTest.java#L137
[RecoverySessionTest:62–67]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-statetest/src/test/java/com/fumbbl/ffb/test/RecoverySessionTest.java#L62-L67
[SetupSessionPlacementTest:529–536]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/test/java/com/fumbbl/ffb/server/match/SetupSessionPlacementTest.java#L529-L536
[CompactMatchStoreTest:1327–1353]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/test/java/com/fumbbl/ffb/server/match/CompactMatchStoreTest.java#L1327-L1353
