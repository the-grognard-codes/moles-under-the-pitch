# Sealed BB2025 startup registrations

[Issue #828](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/828) ·
[Map #550](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/550) ·
[ADR 0015](../adr/0015-engine-separation.md#enforcement-and-registration) ·
[Stage 3](game-engine-review-adr.md#implementation-stages)

## Binding and compatibility

[Startup](../../ffb-server/src/main/java/com/fumbbl/ffb/server/startup/EngineStartup.java)
binds BB2025 version 1 and standard mode version 1. The
[inventory](../../ffb-server/src/main/java/com/fumbbl/ffb/server/startup/Bb2025Inventory.java)
declares the required domain keys separately from the 753 implementations.
The BB2025 hand-over and falling-player Steps are the explicit defaults where
the scanner previously saw two candidates. Standard play permits no mode
overrides. Five empty families are deliberate, including the pickup factory
which supplies its own collection. Injury recovery registers the 39
constructors available to the saved-name and optional player-ID protocol.
Injuries that require action arguments still use their action constructors.

Startup constructs the three common application factories separately and
checks a native session, skill mappings and presentation providers before
publishing the services. Each game constructs its own 66 game factories.
The resolver receives definitions and session factories, Teams receives the
current exhibition catalog and Presentation receives splash, marker and roll
providers. The same rules selection drives live play and recorded views.

The existing frozen ruleset, catalog version, preset and preset version
must agree for both teams. The three earlier Human catalog identities
remain valid for frozen teams only. They use their stored facts. New drafts
still require the current catalog. The four explicit play options keep
their original order. Restore checks them and the native player limits
before resuming the saved Step stack. No checkpoint, team, account or
browser format changes.

The [dependency inventory](../../ffb-server/src/test/resources/engine-dependency-exceptions.tsv)
retires direct presenter construction and catalog-to-game initialization
where those uses disappeared. It tracks the remaining application calls to
presentation contracts. Play settings still depend on native game options,
and game rules use the binding adapter. RulesSession and GameState still
depend on server types. Splitting those packages into Maven modules now
would introduce reverse dependencies.

## Behavior controls

| Operation | Evidence |
| --- | --- |
| Resolve and instantiate | [Bb2025RegistrationTest](../../ffb-server/src/test/java/com/fumbbl/ffb/server/Bb2025RegistrationTest.java) checks the original inventory and the actual application and game factories in both registration orders. |
| Reject invalid registrations and isolate games | [ScannerTest](../../ffb-common/src/test/java/com/fumbbl/ffb/ScannerTest.java) and [StartupRegistryTest](../../ffb-server/src/test/java/com/fumbbl/ffb/server/startup/StartupRegistryTest.java) cover missing and duplicate keys, invalid defaults, override permissions, ambiguous versions, provider mismatches and a test hand-over implementation alongside a standard game. Both orders push init, spectators, weather, petty cash and inducements in that order. |
| Detect omitted rules | [Bb2025RegistrationCoverage](../../ffb-server/src/test/java/com/fumbbl/ffb/server/startup/Bb2025RegistrationCoverage.java) compares concrete `@RulesCollection` types and server injury handlers from the compiler with the startup inventory. It names the two generic Steps and eight injury handlers left out of registration and explains why. |
| Restrict lookups | [EngineDependencyBoundaryTest](../../ffb-server/src/test/java/com/fumbbl/ffb/server/architecture/EngineDependencyBoundaryTest.java) checks startup and lookup ownership, including uses from the same package. Outside startup and the binding implementation, only `FactoryManager`, `Scanner` and `InjuryTypeServerFactory` may access native bindings. |
| Read and update saved teams | [Saved team controls](engine-team-data-outcome.md#fixed-inputs-and-results) cover all four formats, rejected writes, preparation and retry. |
| Preview a block, pass or hand-off | Detached previews inherit the active game's factory manager. [PreviewCopyTest](../../ffb-server/src/test/java/com/fumbbl/ffb/server/match/PreviewCopyTest.java) compares against full-log copies and checks that skill behaviour and the live log survive. [TransferPlanningTest](../../ffb-server/src/test/java/com/fumbbl/ffb/server/match/TransferPlanningTest.java) covers both coaches, spectators, replay and recovery after a dodge. |
| Present a completed game | [BrowserV2AdapterTest](../../ffb-server/src/test/java/com/fumbbl/ffb/server/local/BrowserV2AdapterTest.java) loads the participant result with the registered catalog and presenters and denies spectator and unrelated accounts. [CompactCoachTranscriptTest](../../ffb-server/src/test/java/com/fumbbl/ffb/server/match/CompactCoachTranscriptTest.java) checks coach and replay wording against the same announcements. |
| Resume a paused choice | [CompactMatchSnapshotTest](../../ffb-server/src/test/java/com/fumbbl/ffb/server/match/CompactMatchSnapshotTest.java) loads the prior Human–Orc checkpoint in both orders. Seed 103 offers the coin choice, draws heads and continues with receive. The test compares the offers, dice state, outcomes and presentation with uninterrupted play. |

The [recorded replay](engine-recorded-replay.md#run-from-the-repository-root)
wrote a synthetic checkpoint on base
`0b16e82acd32dc2d1d5107b0f9d91dc54e0acb17` at revision 465, event 466,
draw 155. The candidate loaded it and checked both coaches' offers, draws
and ordered records through full time. Both runs reported 932 decisions,
284 draws, 397 faces, 929 records, 2,640 outcomes, 30 keyframes and a
0–1 score for corpus SHA-256
`e925b72230a5d144eda98817eed6c041b4c4a2086e3e96f1f1a1b0a01d5a7453`.

## Worker verification

Against the revision above, `mutp-ci baseline`, `mutp-ci target-shards`
1 through 4 and `mutp-ci persistence-contracts` passed. The shards covered
55, 49, 55 and 43 suites respectively. The separate MariaDB job ran
75 tests across ten suites, including V2 runtime integration.
All 20 tests in `FFB_REPLAY_INTEGRATION=1 node --test tools/test/engine-replay.test.mjs`
passed, including the first difference checks for requests, draws, offers,
records and keyframes.

Initial runs of shards 1, 2 and 4 exposed fixture assumptions. The base
passed those shards. Hail Mary, pushback and pass-range fixtures now keep
the activated session's options when injecting a synthetic board. The V2
result fixture supplies the registered server services and catalog identity.
The focused regressions and all three candidate shard reruns passed with
the production checks in place.

### Performance fixture compatibility

At `b8271b058` two runner tests rejected the new storage and restore
fingerprints. Both passed on `0b16e82ac`. A comparison of those Git blobs
also rejected replay and training. The mock servers in `MatchTurnFixture`
and `BogrukEngineFixture` now install the production services through
`StartupFixture`. The transcript in `CompactSessionFixture` uses the
registered splash provider. The seeds, rosters, inputs and timer boundaries
are unchanged. Replay still times the setup work in activation.

The [runner](engine-performance-runner-outcome.md#controls-and-evidence)
recognizes those exact changes. Local planning found no harness gaps for
the short and full plans, all six follow-ups or the three historical #878
comparisons. The regression test exercises both directions, incomplete
transitions, changed helpers, unrelated edits and a sample from the wrong
side. With the two sets of source fingerprints, recorded #878 storage
and restore samples passed, their delay controls signalled and simulated
repeated candidate budget breaches failed. These checks provide no new
desktop timings.

`mutp-ci local-review-tools` passed, including all 52 runner tests.
The job skipped the Windows-only Docker Desktop mount test on Linux.
All 75 tests in the [native runner verification](engine-performance-runner-outcome.md#native-runner-verification)
passed.

### Review fixes on PR #892

With base `dac7507e9` merged into `7430623d3`, 39 focused tests passed across
the scanner, registration, startup, dependency and compact snapshot suites.
The rejection tests check the missing and unexpected presenter versions and
both implementation names when a generic Step replaces the BB2025 default.
The dependency tests also check nested rules and method references to
`FactoryManager.bindings()`. The reviewed exception list did not change.

`mutp-ci baseline`, `mutp-ci target-shards 1` (55 suites) and
`mutp-ci local-review-tools` (including all 56 runner tests) passed.

## Desktop evidence required before merge

**Pending on the reference desktop.** Use a clean, independently reviewed
controller containing the #828 fixture checks. The controller at
`0b16e82ac` cannot compare these fixtures. Run the
[short comparison](engine-performance-runner-outcome.md#choose-a-comparison)
for worker, replay, storage, cold restore, teams and training. The runner
change also requires a [full comparison with injected slowdowns](engine-performance-runner-outcome.md#record-the-full-plan-first)
under [ADR 0015](../adr/0015-engine-separation.md#baselines-and-run-conditions).
Compare the candidate with its clean merge base under matched conditions and both with
the [native Ubuntu baseline](engine-ubuntu-baseline-outcome.md). Check
the ADR 0006 and ADR 0014 absolute limits separately in each half and keep
ordinary and keyframe work separate. Repeat signals with fresh controls.
Treat noise or mismatched conditions as inconclusive. Hold reproducible
regressions or cumulative drift in either build for correction or an
evidence-backed recalibration approved by the maintainer.
