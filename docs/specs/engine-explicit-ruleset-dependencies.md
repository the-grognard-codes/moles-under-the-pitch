# Explicit ruleset dependencies and registration

[Audit #788](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/788) for the
[engine separation map #550](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/550) ·
[agreed scope](game-engine-review-adr.md) · [measurement baseline #785](game-engine-review-outcome.md)

**The edition is selected in several places.** Adding a scanner registration
alone would still leave activation forcing BB2025 (N7), match code inspecting
seven concrete Step types and the browser rejecting another edition’s metadata
(B2–B5). Moving a skill class can change a saved reroll name (J02). Changing
the result version constant can relabel an existing match on read (T11).

Keep BB2025 as the only playable ruleset. Resolve the edition, mode and
competition settings together on the server before creating a match. Bind
factories, offers and presentation to that immutable configuration. On restore,
use the same definitions even if the league has changed. The storage mechanism
and final boundaries remain open for [#792](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/792).

[45-file ledger](#reconciliation-of-the-45-files) ·
[Dispatch and restore](#from-input-to-dispatch-and-restore) ·
[Java selectors](#java-selectors-and-identifiers-outside-the-package-count) ·
[Browser and schemas](#browser-schemas-and-other-identifiers) ·
[Change detection](#reproduction-and-change-detection) ·
[Candidate PRs](#candidate-prs-and-handoff)

## Evidence and scope

Every source location below refers to
[`c8aa8a009b3c13dba7524ef5514615f5beef2c22`](https://github.com/the-grognard-codes/moles-under-the-pitch/tree/c8aa8a009b3c13dba7524ef5514615f5beef2c22)
(reviewed 2026-12-16). The [checkout at 8edb18cf5](https://github.com/the-grognard-codes/moles-under-the-pitch/compare/c8aa8a009...8edb18cf5)
adds only the #785 documents and diagnostic. Product sources are identical.
Paths use these roots, with one-based lines. Other paths start at the repository root.

| Prefix | Root |
| --- | --- |
| `C/` | `ffb-common/src/main/java/com/fumbbl/ffb/` |
| `S/` | `ffb-server/src/main/java/com/fumbbl/ffb/server/` |
| `B/` | `browser-client/src/` |

Java production owners follow the [final area map](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/ac46443447a2ad95b1e70880a04fda7cf01d6077/tools/diagnostics/engine-review/areas.json)
from [#790](engine-structure-review.md#final-area-map) at `ac4644344`.
“Engine” means shared engine and “Match” means match application. Teams includes
`server.team.bb2025`. The package test separately excludes **any** declared package
with an exact `bb2025` segment. The classification describes the role
of the cited dependency. A row can contain several kinds of work.

| Class | Disposition |
| --- | --- |
| Infrastructure | Keep neutral infrastructure such as lookup, routing and execution shared. |
| Behavior | Move rules behavior or edition-specific interpretation behind the selected implementation. |
| Domain | Extract a shared domain concept or the smallest shared view of it. Keep its mechanics with the rules. |
| Selection | Isolate registration or selection. Resolve supported definitions explicitly and reject unknown combinations. |
| Identifier | Retain the compatibility identifier, field or encoded meaning. Separate its reader from the policy for new matches. |

## Reconciliation of the 45 files

| Production outside `bb2025` | Files | Imports | Qualified uses |
| --- | ---: | ---: | ---: |
| Common | 11 | 16 | 0 |
| Server, direct `server.match` | 18 | 37 | 8 |
| Server, other | 16 | 25 | 0 |
| Total | 45 | 78 | 8 |

The 86 occurrences name 43 distinct written targets. All eight qualified
uses are in J26, J29 and J33. An imports-only check would still report
45 files while missing every one of those dependencies.

The 45 files split into 19 Engine, 12 Match, 5 Presentation, 4 Transport,
4 Teams and 1 Persistence. The 18 files in `server.match` account for all
12 Match files, all five Presentation files and the sole Persistence file (J23).
The seven distinct BB2025 Step types there are `StepBlockRoll`, `StepEndTurn`,
`StepSteadyFooting`, `StepPushback`, `StepTrickster`, `StepPlaceBall` and
`StepMoveDodge`. The last appears only as a qualified type.

The ledger lists import lines in the same order as the target names.
**Q** marks additional fully qualified uses, including both halves of a type
test and cast. Other numbers beside targets or in the explanation locate
consuming code in that file.
The [reproduction steps](#reproduction-and-change-detection) recover the full target names.

### Common

| ID | Source and import lines | Owner | Class | Targets and uses | Consequence and proposed action |
| --- | --- | --- | --- | --- | --- |
| J01 | [`C/Constant.java:8`](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-common/src/main/java/com/fumbbl/ffb/Constant.java#L8) | Engine | Behavior | `BalefulHex` 38–41 | A global list chooses which enhancement expires at turn end. Let the selected rules supply that list. |
| J02 | [`C/ReRolledActions.java:7–10`](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-common/src/main/java/com/fumbbl/ffb/ReRolledActions.java#L7) | Engine | Selection, Identifier | `AnimalSavagery` 32, `UnchannelledFury` 53, `CatchOfTheDay` 65, `BlastinSolvesEverything` 75 | The static reroll inventory binds four skill classes and reflects over fields at 92–95. Register these actions with the rules and preserve existing name lookups. |
| J03 | [`C/dialog/DialogUseApothecariesParameter.java:7`](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-common/src/main/java/com/fumbbl/ffb/dialog/DialogUseApothecariesParameter.java#L7) | Engine | Domain | `InjuryDescription` 19–34, 54, 65 | The apothecary dialog constructs edition objects on read. Share the injury choice data and keep the JSON shape. |
| J04 | [`C/dialog/DialogUseMortuaryAssistantsParameter.java:7`](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-common/src/main/java/com/fumbbl/ffb/dialog/DialogUseMortuaryAssistantsParameter.java#L7) | Engine | Domain | `InjuryDescription` 19–36, 59, 71 | Mortuary choices have the same dependency. Use the shared choice data and preserve the assistant limit. |
| J05 | [`C/inducement/Card.java:13`](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-common/src/main/java/com/fumbbl/ffb/inducement/Card.java#L13) | Engine | Domain | `CasualtyModifier` 110–111 | Even the empty card default exposes an edition type. Return a shared modifier view. |
| J06 | [`C/injury/context/InjuryContext.java:22–23`](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-common/src/main/java/com/fumbbl/ffb/injury/context/InjuryContext.java#L22) | Engine | Domain, Selection | `CasualtyModifier` 53, 323–327, 430 and `CasualtyModifierFactory` 427 | Injury restore casts both the values and their resolver to BB2025 types. Request a modifier resolver by key and retain the stored names. |
| J07 | [`C/model/skill/Skill.java:27`](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-common/src/main/java/com/fumbbl/ffb/model/skill/Skill.java#L27) | Engine | Domain | `CasualtyModifier` 53, 170, 246 | All skills expose one edition’s modifier list. Type registration and access against the shared view. |
| J08 | [`C/modifiers/ModifierAggregator.java:6`](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-common/src/main/java/com/fumbbl/ffb/modifiers/ModifierAggregator.java#L6) | Engine | Domain | `CasualtyModifier` 140–145 | Aggregation joins skill and card sets. Keep the join generic and leave modifier semantics with the edition. |
| J09 | [`C/net/commands/ClientCommandUseApothecaries.java:6`](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-common/src/main/java/com/fumbbl/ffb/net/commands/ClientCommandUseApothecaries.java#L6) | Engine | Domain, Identifier | `InjuryDescription` 18–31, 40, 50 | The apothecary command reads and writes a concrete list. Reuse the dialog data contract and round-trip the payload. |
| J10 | [`C/net/commands/ClientCommandUseIgors.java:6`](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-common/src/main/java/com/fumbbl/ffb/net/commands/ClientCommandUseIgors.java#L6) | Engine | Domain, Identifier | `InjuryDescription` 18–31, 40, 50 | Igor commands embed the same list. Share its codec without changing the command ID or fields. |
| J11 | [`C/util/UtilPlayer.java:27–28`](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-common/src/main/java/com/fumbbl/ffb/util/UtilPlayer.java#L27) | Engine | Behavior | `IllCarryYou` 740, 754 and `WorkingInTandem` 697–703 | Partner checks interpret carrier, carried, pass and block variants. Move these tests to skill behavior. |

### Server engine and transport

| ID | Source and import lines | Owner | Class | Targets and uses | Consequence and proposed action |
| --- | --- | --- | --- | --- | --- |
| J12 | [`S/GameState.java:33`](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/GameState.java#L33) | Engine | Domain, Identifier | `PassState` 96, 119, 145–149, 492 | Construction and restore instantiate the edition’s pass continuation. Request it from the selected rules, preserve saved fields and expose the original bombardier ID to J36 and the two injury callers below. |
| J13 | [`S/injury/modification/OldProModification.java:20`](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/injury/modification/OldProModification.java#L20) | Engine | Behavior | `ReportOldPro` 103 | Injury modification creates the edition’s report. Move emission with the Old Pro effect and keep its report ID. |
| J14 | [`S/local/BrowserSavedTeamJson.java:9`](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/local/BrowserSavedTeamJson.java#L9) | Transport | Selection | `RosterCatalog` 17 | Saved-team transport constructs its own catalog through the codec. Inject the configured codec. |
| J15 | [`S/local/BrowserTeamJson.java:5–8`](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/local/BrowserTeamJson.java#L5) | Transport | Selection, Domain | `RosterCatalog` 24–26, 106–142, `TeamDraft` 59–96, `TeamFormations` 64, `TeamValidation` 25–26, 100–102 | Transport decodes drafts and formations, evaluates choices and publishes limits. Keep the envelope here and delegate to the selected team definitions and validator. |
| J16 | [`S/local/BrowserV2Adapter.java:25`](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/local/BrowserV2Adapter.java#L25) | Transport | Selection | `RosterCatalog` 61, 570–577 | The adapter constructs a separate catalog and defaults the roster to Human. Use the same configured service as preparation. |
| J17 | [`S/local/BrowserV2Runtime.java:19`](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/local/BrowserV2Runtime.java#L19) | Transport | Selection | `RosterCatalog` 45–48, 65–66 | Startup wires one catalog into team and match services. Keep this as a composition point and register the supported provider here. |

### Match, persistence and presentation

| ID | Source and import lines | Owner | Class | Targets and uses | Consequence and proposed action |
| --- | --- | --- | --- | --- | --- |
| J18 | [`S/match/CompactCoachTranscript.java:3`](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/match/CompactCoachTranscript.java#L3) | Presentation | Behavior | `MatchSplashRules` 19, 152 | Transcript formatting looks up stored codes in today’s replay catalog. Supply the matching presentation definitions for the record. |
| J19 | [`S/match/CorePromptActions.java:15,62`](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/match/CorePromptActions.java#L15) | Match | Domain, Behavior | `InjuryDescription` 146–151 and `StepBlockRoll` 82–83, 255–256 | Prompt creation enumerates treatment data and inspects block reroll state. Expose treatment options and the Pro phase through the server offer. |
| J20 | [`S/match/FrozenTeam.java:5–7`](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/match/FrozenTeam.java#L5) | Match | Domain, Selection | `RosterCatalog` 29–35, 96–99, `TeamDraft` 28–32, 96–98, `TeamFormations` 23, 71 | Freezing resolves budget, positions, formation and catalog data in the match model. Let a team factory construct a frozen value containing the resolved facts. |
| J21 | [`S/match/FrozenTeamEngineConverter.java:17`](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/match/FrozenTeamEngineConverter.java#L17) | Match | Behavior | `SkillDefinitions` 108, 129 | Frozen skill IDs still require a specific ID-to-name mapping. Select the matching mapper and fail on unknown skills without repricing the team. |
| J22 | [`S/match/MatchAnnouncementPresentation.java:16–18`](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/match/MatchAnnouncementPresentation.java#L16) | Presentation | Behavior | `MatchSplashRules` 36, `KickoffPresentation` 49, `KickoffSide` 50–53 | Presentation chooses a kickoff side and team attribution from nested edition types. Have the rules supply the interpretation and keep public event projection read-only. |
| J23 | [`S/match/MatchJson.java:7–9`](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/match/MatchJson.java#L7) | Persistence | Identifier, Behavior | `RosterCatalog` 282–285, 396–406, `SkillDefinitions` 399, 407, `TeamFormations` 132–133, 264 | Stored members depend on version-specific skill checks and formation decoding. Keep strict historical readers and dispatch validation by the frozen tuple. |
| J24 | [`S/match/MatchService.java:4–5`](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/match/MatchService.java#L4) | Match | Selection | `RosterCatalog` 18–23 and `TeamValidation` 19–23, 133–136 | Match selection revalidates a saved draft against an injected catalog. Ask the team service for a validated frozen team. |
| J25 | [`S/match/MovementChecks.java:20`](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/match/MovementChecks.java#L20) | Match | Behavior | `StepSteadyFooting` 86 | Movement preview takes a minimum roll from a Step constant. Project the threshold from the same check used for execution. |
| J26 | [`S/match/NativeRollPresentation.java:19–22,27`](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/match/NativeRollPresentation.java#L19) | Presentation | Behavior | `ReportDodgeRoll` 157–158, `ReportPassRoll` 159–166, `ReportTentaclesShadowingRoll` 112–113, `ReportThrowTeamMateRoll` 151–152, `StepBlockRoll` 57–58, **Q** 129,130 `ReportPickupRoll` | Casts and `instanceof` reconstruct modifiers, reactions, the Pro phase and Secure the Ball target. Project the roll facts from the edition once for live use and recording. |
| J27 | [`S/match/NegativeConditionProjection.java:4–5`](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/match/NegativeConditionProjection.java#L4) | Presentation | Behavior | `Prayer` 20 and `KickoffResult` 19 | Conditions match enhancement names for Greasy Cleats and Dodgy Snack. Emit stable condition codes from the rules. |
| J28 | [`S/match/PublicMatchDecision.java:31`](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/match/PublicMatchDecision.java#L31) | Presentation | Behavior | `StepBlockRoll` 62 | Public decision data inspects reroll die indexes on a concrete Step. Expose the public part of the decision through a shared view. |
| J29 | [`S/match/ReactiveDecision.java:15–16`](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/match/ReactiveDecision.java#L15) | Match | Behavior | `StepPushback` 82–86, 170–171, `StepPlaceBall` 137, **Q** 53,54,77,78 `StepMoveDodge` | Two test/cast pairs detect pre-Diving Tackle rerolls. Other checks inspect Side Step and ball-carrier turn ownership. Return reaction phase, actor and choices from the native decision. |
| J30 | [`S/match/ReactiveSkillActions.java:32–34`](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/match/ReactiveSkillActions.java#L32) | Match | Behavior | `StepPushback` 160–162, `StepTrickster` 165, `StepPlaceBall` 166 | Target squares depend on three concrete Steps. Let the reaction expose authoritative destinations for Side Step, Trickster and Safe Pair of Hands. |
| J31 | [`S/match/SavedFormationDeployment.java:13`](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/match/SavedFormationDeployment.java#L13) | Match | Domain, Behavior | `TeamFormations` 25–57 | Saved assignments and the computer’s fallback formation share a concrete type. Separate the assignment value from the mode’s fallback and placement rules. |
| J32 | [`S/match/SetupApplication.java:6`](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/match/SetupApplication.java#L6) | Match | Behavior | `MatchSplashRules` 800 | Result history adds the edition’s replay catalog directly. Share the record-specific provider with J18 and J22. |
| J33 | [`S/match/SetupSession.java:43–44,50,54`](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/match/SetupSession.java#L43) | Match | Behavior, Domain | `DecisionPeriodEnd` 1608, `SkillMarkerProjection` 1297, `StepEndTurn` 980–981, 1558–1559, `TeamFormations` 1115, 1129, 1420, **Q** 1752,1783 `JumpMechanic` | End-of-period execution, markers, touchdown/clock state, saved setup and jump planning depend on edition types. Delegate period handling, query turn facts and jump capability, and consume formation and marker views. |
| J34 | [`S/match/SpecialTurnActions.java:14`](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/match/SpecialTurnActions.java#L14) | Match | Behavior | `GameMechanic` 40–63 | A lookup by generic mechanic key still assumes the BB2025 result type for Gaze, Bomb and Kick Team-Mate. Expose the offered actions through a shared mechanic contract. |
| J35 | [`S/match/V2PreparationService.java:11`](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/match/V2PreparationService.java#L11) | Match | Selection | `RosterCatalog` 36, 43–49, 304–306 | Preparation freezes a selectable team using this concrete catalog. Use the same resolved team service as J24 for both seats. |

### Other server engine and team dependencies

| ID | Source and import lines | Owner | Class | Targets and uses | Consequence and proposed action |
| --- | --- | --- | --- | --- | --- |
| J36 | [`S/mechanic/RollMechanic.java:26`](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/mechanic/RollMechanic.java#L26) | Engine | Domain | `PassState` 78–86 | Pro eligibility reads the original bombardier from the pass continuation. Accept just the needed fact from J12. |
| J37 | [`S/model/SteadyFootingContext.java:14,18`](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/model/SteadyFootingContext.java#L14) | Engine | Selection, Identifier | `DeferredCommandFactory` 96, 108–123 and `DropPlayerCommand` 124–132 | Restore uses IDs for current commands and special construction for a legacy name. Delegate both encodings to the selected command reader and keep unknown-command errors. |
| J38 | [`S/model/change/ChompRemovalObserver.java:10`](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/model/change/ChompRemovalObserver.java#L10) | Engine | Behavior | `ReportChompRemoved` 54–58 | A shared observer updates Chomp and emits the edition report. Move the observer and emission together with its registration. |
| J39 | [`S/step/action/ktm/StepKickTeamMate.java:20`](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/step/action/ktm/StepKickTeamMate.java#L20) | Engine | Behavior | `ReportKickTeamMateRoll` 168 | A `COMMON` Step (51) constructs a BB2025 report. Move that reporting decision to the rules and retain the readable report ID. |
| J40 | [`S/team/ObsoleteSavedTeamCleanup.java:3`](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/team/ObsoleteSavedTeamCleanup.java#L3) | Teams | Selection | `RosterCatalog` 105, 135–138 | One-off obsolete team cleanup selects the current codec. Pin the intended reader for maintenance and retain the record checks. |
| J41 | [`S/team/SavedTeamDocument.java:3`](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/team/SavedTeamDocument.java#L3) | Teams | Domain | `TeamDraft` 9–10 | The saved document exposes a BB2025 draft type. Keep a versioned team value independent of the validator. |
| J42 | [`S/team/SavedTeamJson.java:4–7`](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/team/SavedTeamJson.java#L4) | Teams | Identifier, Domain | `RosterCatalog` 16, 94, `TeamDraft` 19, 47–49, 65–86, `TeamFormations` 87, `TeamValidation` 90–94 | Storage embeds the draft version, formation codec and evaluation budget. Preserve document readers and serialize resolved team facts through a team codec. |
| J43 | [`S/team/SavedTeamService.java:3–5`](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/team/SavedTeamService.java#L3) | Teams | Selection | `RosterCatalog` 18–20, 123, `TeamDraft` 34–82, `TeamValidation` 15–20, 106–108, 149–165 | Saving and selection bind to current validation and version status. Delegate policy to a configured provider while retaining migration and unavailability results. |
| J44 | [`S/util/UtilServerGame.java:27`](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/util/UtilServerGame.java#L27) | Engine | Behavior | `ReportSkillWasted` 149 | Shared game processing emits an edition report for wasted skills. Have the effect supply the report and preserve its ID. |
| J45 | [`S/util/UtilServerReRoll.java:16`](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/util/UtilServerReRoll.java#L16) | Engine | Domain | `PassState` 123–127 | The reroll helper forwards the concrete continuation to the roll mechanic. Narrow this signature with J36 and keep the dispatch generic. |

### Shared callers of the J12 continuation

Two more **Engine · Domain** callers reach `PassState` through
`GameState.getPassState()` without naming its type. Both need the original
bombardier ID that J36 uses for Pro.

- `S/InjuryResult.java:103–116` uses the bombardier’s team alongside the
  active side to decide whether to mark a stunned defender inactive.
- `S/util/UtilServerInjury.java:140–156` uses that team’s turn number for a
  casualty, knockout or reserve removal during a bomb turn. Preserve the
  fallback to the current turn when the continuation or ID is absent.

**Engine and Rules · Identifier.** Keep `passState.originalBomber` readable
across restore. `S/IServerJsonOption.java:157,161` defines the keys.
`S/GameState.java:415,490–492` writes and restores the continuation and
`S/step/bb2025/pass/state/PassState.java:96–97,156,177` exposes, writes and
restores the ID.

## From input to dispatch and restore

The team’s `ruleset`, the native `rulesVersion` option, the registration layer and
the stored `engineVersion` have different jobs. The server currently ties them
together by supporting exactly one edition. The following trace also covers
indirection where a search for the edition string finds nothing.

1. **Transport and Teams · Selection.** `S/local/BrowserV2Runtime.java:45–48,65–66`
   supplies a catalog to services. `S/local/BrowserV2Adapter.java:61,564–579` has a
   separate catalog and routes catalog, validation, save and preparation requests.
   `S/local/BrowserSavedTeamJson.java:53–58` sends decoded drafts to the service.
   Decoding a string does not authorize play. `S/team/SavedTeamService.java:106–111,122–134`
   checks version status and rejects invalid writes. A read can return a document with
   validation errors. Keep read compatibility separate from eligibility.
2. **Match · Selection.** `S/match/V2PreparationService.java:222–229,267,304–306,355`
   freezes teams and checks compatibility for computer and invited opponents.
   `S/match/MatchService.java:76–78,128–136` also checks selections.
   `S/match/FrozenTeam.java:28–40` captures catalog data and the preset version.
   Activation creates a session at `S/match/SetupApplication.java:194`.
   `S/match/SetupSession.java:142–159` writes a fixed edition and other options,
   initializes rules, Steps and skill behaviors, then converts both teams.
   `S/match/FrozenTeamEngineConverter.java:27–29,68–72,108,129` checks the edition,
   uses frozen resources and resolves skills. Resolve one supported configuration
   before initialization so a second edition cannot silently receive BB2025 factories.
3. **Engine · Infrastructure and Selection.** `C/util/ScannerSingleton.java:6–21`
   caches ClassGraph’s scan of `com.fumbbl.ffb`. `C/util/RawScanner.java:17–28,33–43`
   loads nonabstract subclasses or implementors with `Class.forName`. A missing
   class prints an exception and is skipped. Keep discovery separate from match
   selection and verify required registrations after discovery. Do not cache the
   winning implementation globally.
4. **Engine and Transport · Selection.** Two paths use that scan.
   * The Transport host `S/FantasyFootballServer.java:50,140–141` bootstraps
     application factories (command IDs, game option IDs, game status) through
     `C/FactoryType.java:8–17,33–39`, `C/FactoryManager.java:22–45` and
     `C/util/Scanner.java:43–52`. These Engine classes
     filter for a rules annotation, instantiate by public no-arg constructor,
     then check context. The three registrations are COMMON at
     `C/factory/application/NetCommandIdFactory.java:14–16`,
     `C/factory/GameOptionIdFactory.java:14–16` and `C/factory/GameStatusFactory.java:13–15`.
     A map put can overwrite the same key and construction
     failures are logged. Keep this path edition-neutral, validate uniqueness
     and avoid constructing unrelated game factories here.
   * `C/model/Game.java:119–124`, `C/model/GameRules.java:25–30,63–77` and
     `C/FactoryManager.java:48–63` populate and initialize game factories.
     `C/factory/INamedObjectFactory.java:18–21` keys by `@FactoryType` name.
     `C/util/Scanner.java:25–33,93–104,119–165` validates options and **requires**
     annotations, constructs candidates, groups by `IKeyedItem.getKey()` and
     selects the unique highest priority. BB2025 beats COMMON. A tie at the
     highest priority throws, even for two common candidates alone. Validation
     returns all classes. Adding a third layer without filtering could instantiate
     it and select its unique keys for a BB2025 match. Filter to common plus
     the resolved edition before construction and retain the ambiguity error.
5. **Engine · Infrastructure and Selection.** Game factories scan again. Examples
   are mechanics by type (`C/factory/MechanicsFactory.java:20–33`,
   `C/model/Game.java:806–807`), skills with post-construction
   (`C/factory/SkillFactory.java:67–71`), reports by ID and constructor
   (`C/factory/ReportFactory.java:23–46`), and observers
   (`S/factory/ObserverFactory.java:26–27`, `S/GameState.java:176–178`).
   `S/util/UtilSkillBehaviours.java:18–41` binds selected behaviors by skill
   class and warns for missing skills. `S/GameState.java:513–545` and
   `S/step/AbstractStep.java:162–183` dispatch matching modifiers. Keep these
   lookup and invocation mechanisms shared. Scope their contents and verify
   the required bindings for each game.
6. **Engine and Rules · Selection and Behavior.** `S/factory/SequenceGeneratorFactory.java:21–34`
   indexes selected subclasses by name and rejects duplicates.
   `S/GameState.java:122–123` builds `S/step/StepFactory.java:93–118`. It
   constructs candidates with `GameState`, indexes selected constructors by
   `StepId` and collects `@StepHook` IDs. The scan key comes from
   `C/INamedObject.java:9–11`, `S/step/IStep.java:15–17`,
   `S/step/AbstractStep.java:70–71` and `S/step/generator/SequenceGenerator.java:15–19`.
   For example, `S/match/SetupSession.java:167–170` requests `StartGame`.
   `S/step/generator/bb2025/StartGame.java:9–28` schedules `INIT_START_GAME`
   (a COMMON Step at `S/step/game/start/StepInitStartGame.java:28–40`) and
   subsequent Steps. `S/step/generator/Sequence.java:24,40` expands hooks and
   creates Steps via `S/step/StepFactory.java:40–71`, which throws for an
   unhandled non-null ID. `S/step/StepStack.java:35–48` preserves sequence order.
   Leave sequencing policy in the edition and the stack and stable IDs shared.
7. **Match and Engine · Infrastructure.** `S/match/SetupApplication.java:318`
   routes play to `S/match/SetupSession.java:909–934,1016–1024`. A selected
   offer yields a native command. `S/GameState.java:241–245` forwards to
   `S/StepExecutor.java:82–110,117–126,156–158,193–216`, which starts the
   next Step, handles commands and follows results. Keep execution on the
   server. Move the concrete questions in J19, J25–J30 and J33–J34 behind
   the offer and presentation contracts, including the qualified type tests.
8. **Match, Persistence and Engine · Identifier and Selection.**
   `S/match/SetupApplication.java:245–247` restores through
   `S/match/SetupSession.java:226–239,323–331`. In `S/match/MatchJson.java:116–125`,
   `readFrozenMatch` compares the seats’ catalog version, preset ID and preset
   version. Ruleset agreement follows from `readMember` requiring BB2025 for
   each seat (260–285). Only the prepared-match reader directly compares the
   two rulesets (186–193). Native `C/model/Game.java:722,733–742`
   reads options before initializing rules and decoding other state.
   `S/GameState.java:448–476,492`, `S/step/StepFactory.java:77–90` and
   `S/step/StepStack.java:105–111` rebind the current and stacked Steps by
   ID, then the session restores continuation and skill bindings. Keep this
   restore path free of command execution. Cross-check the resolved frozen
   and native configuration before resuming. Independent BB2025 checks work
   today because there is only one supported value.

### What wins at dispatch

- **Engine and Rules · Selection.** `S/step/action/block/StepDropFallingPlayers.java:33–34,50–51`
  and `S/step/bb2025/shared/StepDropFallingPlayers.java:58–59,78–79` supply
  the same `DROP_FALLING_PLAYERS` ID (`S/step/StepId.java:52`). The second
  wins by priority. The selected class is also named in
  `ffb-server/src/test/resources/bb2025-registrations.txt:490`. Test the
  winning class as well as key presence after any change to selection.
- **Engine and Rules · Selection.** `S/model/SkillBehaviour.java:22–28,42–51`
  takes the skill class from its generic superclass and uses the simple name
  as key. `S/model/StepModifier.java:18–20,31–32` reflects the Step type
  and requires exact class equality. For example,
  `S/skillbehaviour/bb2025/SidestepBehaviour.java:28–43` registers a modifier
  for `S/step/bb2025/block/StepPushback.java:60–61,180`. Substituting a
  subclass under the same Step ID can lose the modifier. Verify both command
  and execution hooks and their order when splitting Steps.
- **Engine and Rules · Infrastructure.** Sequence hooks are separate.
  `S/skillbehaviour/StepHook.java:6–13` defines `PASS_INTERCEPT` and
  `S/step/generator/bb2025/Pass.java:42–47` requests it. The production
  search found no `@StepHook` application and no call to the separate
  `S/model/SkillBehaviour.java:62–71` Step map. Do not infer an active
  registration from these extension points.

### Discovery paths that need separate tests

All rows here are Engine **Selection** unless marked otherwise. An option-aware
keyed instance scan does not cover these cases.

| Source | Consequence and proposed action |
| --- | --- |
| `C/util/Scanner.java:66–75`, `C/factory/CardTypeFactory.java:34`, `C/factory/SeriousInjuryFactory.java:31` | Enum scans validate then union constants from all matching enum classes. Apply the edition filter here too and check name collisions. |
| `C/util/Scanner.java:59–60,81–88,110–114,168–183`, `S/factory/InjuryTypeServerFactory.java:48–58,74–79,95–117` | Raw subclass lookup bypasses priority. The injury factory reflects over constants, special-cases two continuations, then matches the generic parent and takes the shortest simple name with a full-name tiebreak. Select eligible implementations explicitly. Keep unconfigured instance helpers off rules paths. |
| `C/factory/ArmorModifierFactory.java:97`, `C/factory/CardFactory.java:46`, `C/factory/InjuryModifierFactory.java:107`, `C/factory/GenerifiedModifierFactory.java:32–36` | Taking the first result after per-key selection cannot prove a single collection across different keys. Require the intended collection cardinality or select by a named key. |
| `C/factory/InducementTypeFactory.java:41`, `C/factory/KickoffResultFactory.java:38`, `S/factory/CardHandlerFactory.java:32`, `S/factory/bb2025/PrayerHandlerFactory.java:32`, `S/factory/bb2025/DeferredCommandFactory.java:51–64` | More option-aware scans supply collections, handlers and continuations. Exercise these consumers under the same filter, including restored commands. The last two factories already belong to Rules. |
| `C/ReRolledActions.java:92–95`, `C/ReRollSources.java:59–62`, `C/factory/ReRolledActionFactory.java:21–34`, `C/factory/ReRollSourceFactory.java:18–25` | Field reflection builds registries. Both factories assign static tables in their constructors. Keep edition-dependent entries scoped to the selected game so another game cannot replace its lookup. |
| **Infrastructure** · `C/factory/SkillPropertiesFactory.java:27–38`, `C/factory/InjuryTypeFactory.java:33–39` | Field scans enumerate named properties and injury constants without a version argument. Keep genuinely shared keys here and verify any edition additions separately. |
| **Identifier** · `C/ReRolledAction.java:20–32`, `C/json/IJsonOption.java:423`, `C/json/JsonEnumWithNameOption.java:23–39`, `C/json/UtilJson.java:108–112`, `C/net/commands/ClientCommandUseReRoll.java:46,54`, `S/step/AbstractStepWithReRoll.java:211,223` | J02 takes `Class.getName()` for skill-backed actions. The command and Step write the name and restore through `forName`. Renaming the class can make lookup return null. Preserve the old name as an alias and test both encodings before a move. |
| **Identifier** · `C/modifiers/TemporaryStatModifier.java:7,19`, `C/json/JsonTemporaryModifiersMapOption.java:25–34,44–49`, `C/factory/TemporaryStatModifierFactory.java:22–29` | A key and canonical class name reconstruct a modifier reflectively with the selected stat mechanic. This path has no literal edition selector. Retain a reader for old names before replacing them with stable IDs. |

## Java selectors and identifiers outside the package count

The diagnostic reports **116** selector tokens in **22** production files.
Of these, 88 tokens occur in 17 shared files and 28 in five edition files.
The table groups repeated field references and message text by purpose.
Annotations are counted separately below. Rows overlapping J01–J45 describe
additional evidence in the same file.

### Native configuration and selection

| ID | Source | Owner and class | Consequence and proposed action |
| --- | --- | --- | --- |
| N1 | `C/option/GameOptionId.java:9`, `C/factory/GameOptionIdFactory.java:18–22` | Engine · Identifier | `RULESVERSION` maps to `rulesVersion`. Option name lookup ignores case. Preserve the key and distinguish it from the value. |
| N2 | `C/factory/GameOptionFactory.java:176–178,372–393`, `C/option/GameOptionString.java:47–49,62–64` | Engine · Selection | A new option defaults to `BB2025`. JSON and XML readers assign supplied values. Keep the supported default explicit and avoid treating an unknown value as absence. |
| N3 | [`C/model/GameOptions.java:48–53`](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-common/src/main/java/com/fumbbl/ffb/model/GameOptions.java#L48-L53), `C/model/GameOptions.java:60–63,88–102,143–147,166–176` | Engine · Selection | Missing option uses N2. Only the exact value `BB2025` passes. Other effective values, including `COMMON`, throw `FantasyFootballException`. JSON validates after reading the array. Adding an option or parsing XML only stores it, with replacement by ID. Preserve validation at resolution and restore, including for callers that set options directly. |
| N4 | `C/RulesCollection.java:6–15` | Engine · Selection | Runtime annotation layers are COMMON (default) and BB2025. Keep registration layers distinct from selectable editions. |
| N5 | [`C/util/Scanner.java:142–165`](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-common/src/main/java/com/fumbbl/ffb/util/Scanner.java#L142-L165), 47 | Engine · Selection | The priority test and ambiguity diagnostic name BB2025 directly. Use the selected registration set, preserving missing-annotation and tied-key failures. |
| N6 | `S/factory/SequenceGeneratorFactory.java:29–34` | Engine · Infrastructure | The duplicate-name error reports the resolved edition. Keep the guard and diagnostic context. It does not choose the edition. |
| N7 | `S/match/SetupSession.java:148–156` | Match · Selection | Activation writes `BB2025` independently of the frozen teams. Derive this input from validated match configuration and keep the preset options distinct. |

### Team, match and result boundaries

| ID | Source | Owner and class | Consequence and proposed action |
| --- | --- | --- | --- |
| T1 | `S/team/bb2025/RosterCatalog.java:21–27,39–49,85` | Teams · Identifier, Selection | Catalog construction creates its own native game with `RULESET = "BB2025"` and fails if a skill mapping is missing. Keep the current and historical catalog IDs below. Bind the native lookup to the registered team definitions. |
| T2 | `S/team/bb2025/SkillDefinitions.java:130`, `S/team/bb2025/TeamValidation.java:19–26` | Teams · Selection | A duplicate skill ID fails definition creation. Validation adds a `RULESET` error for an unsupported edition independently of catalog, roster and preset checks. Keep these rules in the provider and reject invalid selections. |
| T3 | `S/team/bb2025/TeamDraft.java:21,25–40,48–61` | Teams · Domain | Constructors require a non-null ruleset and copies carry it forward. Preserve it through edits and validate it separately. |
| T4 | `S/local/BrowserTeamJson.java:67–70,92–100,142` | Transport · Identifier, Selection | Both draft shapes carry the input ruleset. The response header advertises the server’s supported tuple. Keep field validation and derive the header from that provider. |
| T5 | `S/team/SavedTeamJson.java:35,47–50,65–67,82` | Teams · Identifier | Stored header and draft must agree. Equality alone permits two matching unsupported values. Retain consistency checks, including the separate column check in T14, and the service validation in trace 1. |
| T6 | `S/match/FrozenTeam.java:19,30–32,43–77,91` | Match · Identifier | Constructors and copies carry source ruleset and catalog, using catalog version as preset version on freeze. Keep those facts fixed across copies and recovery. |
| T7 | `S/match/MatchService.java:76–78`, `S/match/V2PreparationService.java:225–227,267,355` | Match · Selection | Seats must match on ruleset, catalog and preset ID/version. Keep compatibility checks for both human and computer preparation, in addition to validating each team. |
| T8 | `S/match/FrozenTeamEngineConverter.java:27` | Match · Selection | Rejects an unsupported frozen edition with `IllegalArgumentException`. Keep that failure before conversion and select the matching converter. |
| T9 | `S/match/MatchJson.java:116–125,186–193,220,273–285,334,383–392,460` | Persistence · Identifier, Selection | Member and embedded catalog require BB2025. The computer check also names the edition. The writer emits the frozen values. Require direct ruleset agreement on restore before widening per-member support (trace 8). Keep historical readers separate from current eligibility. |
| T10 | `S/local/BrowserV2Adapter.java:728` | Transport · Identifier | Browse publishes the home team’s ruleset. Keep it as display metadata from the validated match. |
| T11 | `S/match/CompletedMatch.java:7`, `S/match/SetupApplication.java:777–800`, `S/match/MatchJson.java:241–250` | Match and Persistence · Identifier | Format 4 results combine frozen ruleset, catalog and preset metadata with `ffb-3.4.0-bb2025-m3d.1` supplied at read time. The completion envelope has no engine field. Preserve the old mapping when versioning results so a new constant cannot relabel historical matches. |
| T12 | `S/match/SetupSession.java:76,226–236,472–474`, `S/match/CompactMatchStore.java:380` | Match and Persistence · Identifier | The private snapshot uses version 3 and the same engine string. The predicate excludes retained concessions, rejects a different engine and defaults an absent engine field to the current constant. Preserve the meaning of absence for existing snapshots. Decide its mapping explicitly before changing the constant. |
| T13 | `S/match/bb2025/MatchSplashRules.java:14–15,36,41–45` | Presentation · Behavior | A concrete kickoff type check rejects other results and the catalog maps kickoff and weather labels. Keep this interpretation edition-owned and expose it through J18, J22 and J32. |
| T14 | `S/team/SavedTeamService.java:29–44,126–134,141–143`, `S/team/SavedTeamRepository.java:28–32` | Teams · Identifier | The row stores the draft’s catalog ID in `catalog_version` alongside `document_json`. If the header and draft agree but the column differs, load fails with `PERSISTENCE_FAILED` and account summaries report `UNAVAILABLE`. Keep all three copies in sync on every write and migration. |

The **current** pair is `bb2025-exhibition-2026-09-25.1` with `exhibition-1150`.
The **historical Human** pairs use `human-exhibition-1150` with
`bb2025-human-2026-09-08.1`, `bb2025-human-2026-09-24.1` or
`bb2025-human-2026-09-25.1`. T1 and T9 identify the constants and accepted
combinations. The preset version must equal the catalog version. Historical
readability does not make a team selectable for a new match (J43).

**T14 storage and publication**

- `ffb-server/src/main/resources/local-schema/002-saved-teams.sql:5` and
  `ffb-server/src/main/resources/local-schema/006-v2-saved-teams.sql:5`
  declare the column for local and account teams. Preserve the Transport schema checks
  at `S/local/LocalSchema.java:218` and `S/local/Marker6Schema.java:46`.
- **Persistence · Identifier.** `S/team/JdbcSavedTeamRepository.java:22,28,37,61–63,80–81,136` reads the ID
  and document and writes them together on insert and replace.
  `S/team/JdbcObsoleteSavedTeamStore.java:32,54–57,78–90` reads both on scan
  and again under lock. Deletion requires both to match.
- **Teams · Identifier.** Preserve the equality check and fingerprint in
  `S/team/ObsoleteSavedTeamCleanup.java:135–139,146–149`.
- **Transport · Identifier.** `S/local/BrowserSavedTeamJson.java:41–46`
  publishes the column as `catalogVersion` in both lists. Keep that field
  readable by B3 even when the account summary marks a team unavailable.

### Annotation registrations

The 717 production `@RulesCollection` occurrences split into 178 COMMON
(all in shared packages) and 539 BB2025 (536 inside edition packages and
**three outside**). Both `Rules.X` and `RulesCollection.Rules.X` spellings
occur. The diagnostic gives the complete path, line and annotation for each.
A registration alone does not establish that the implementation runs.

| ID | Source | Owner and class | Consequence and proposed action |
| --- | --- | --- | --- |
| A1 | `C/factory/ReRollPropertyFactory.java:11–17` | Engine · Selection | The BB2025 factory resolves reroll properties by name. Move its registration into the edition, retaining a generic lookup only if the property set is shared. |
| A2 | `S/model/change/CarriedPlayerCoordinateObserver.java:10–14,20–31` | Engine · Selection, Behavior | A BB2025 observer tracks the carrier’s coordinate. Move it into the edition and bind it only to eligible games. |
| A3 | `S/model/change/ChompRemovalObserver.java:18–21,32–58` | Engine · Selection, Behavior | The BB2025 observer removes or updates Chomp state. Move with J38. Preserve observer key uniqueness (`S/model/change/ConditionalModelChangeObserver.java:7–11` uses the simple class name). |
| A4 | `S/step/action/ktm/StepKickTeamMate.java:51,168`, `S/step/bb2025/StepEndTurn.java:111–112` | Engine and Rules · Selection | COMMON can still reference edition code (J39). An edition annotation in edition code is expected. Check annotation placement and outgoing dependencies independently. |
| A5 | `C/factory/bb2025/CasualtyModifierFactory.java:20–22,39–49`, `C/factory/bb2025/JumpModifierFactory.java:31–38,48`, `C/factory/bb2025/PrayerFactory.java:12–19,24–29` | Rules · Selection | These edition factories provide casualty and jump modifier lookups and prayers. Retain the providers, inject through shared keys and remove caller dependence on their concrete types. |
| A6 | `S/factory/bb2025/DeferredCommandFactory.java:20–22,26–42,51–64`, `S/factory/bb2025/DeferredCommandIdFactory.java:10–20`, `S/factory/bb2025/PrayerHandlerFactory.java:15–17,32` | Rules · Selection | Server registrations bind command constructors, IDs and prayer handlers. Resolve each from the selected game and verify saved ID-to-constructor mappings. |

### Java comments for the implicit audit

In nine shared production files the only explicit BB2025 mentions are in
comments. These are leads for [#789](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/789).
Check the adjacent behavior before deciding which rules to move. Comments
contribute no package references, selectors or registrations.

| Source | Owner and class | What to check in #789 |
| --- | --- | --- |
| `C/SkillCategory.java:4`, `C/model/ActingPlayer.java:188` | Engine · Domain | Check which skill categories and pass intent fields are shared and which assume the BB2025 action sequence. |
| `S/injury/injuryType/InjuryTypeBlock.java:55,98`, `S/injury/injuryType/AbstractInjuryTypeBombWithModifier.java:31` | Engine · Behavior | Trace the armour-only team-mate mode that keeps Claws and Mighty Blow, and the effect of placing a bomb victim prone on Chainsaw eligibility. |
| `S/skilluse/OptionalSkillUse.java:31` | Engine · Behavior | Separate optional skill policy from the browser preference mechanism. |
| `S/match/MultipleBlockActions.java:22`, `S/match/SpecialBlockActions.java:14` | Match · Behavior | Check legal defender pairs and target command variants against native offers. |
| `S/match/DriveTrackerPresentation.java:17`, `S/match/PublicNativeReports.java:10` | Presentation · Behavior | Check which drive guidance and public report fields depend on the edition. |

Two further files have both comments and executable dependencies.
`C/util/Scanner.java:64,91,98,117,124,164` describes registration (N5) and
`S/match/SpecialTurnActions.java:31` describes special declarations (J34).

## Browser, schemas and other identifiers

These hits lie outside the Java inventory. V2 reuses feature decoders with a
version-1 message shape. That version, the draft version, catalog revision,
native option and result format are separate contracts.

| ID | Source | Owner and class | Consequence and proposed action |
| --- | --- | --- | --- |
| B1 | `B/v2-projection.ts:37–39,116–120`, `B/v2-client.ts:907,922–926,1010`, `B/BuilderPanel.tsx:65–84` | Browser protocol · Infrastructure | The projection lists required catalog and validation fields. The client invokes prepared, result and saved decoders. The builder decodes catalog and validation. Keep envelope checks and routing shared and test all of these entry points when changing support. |
| B2 | `B/team-protocol.ts:6,9–12,46–54,94` | Browser protocol · Selection, Identifier | Literal types and runtime checks pin BB2025, the current catalog, draft 2 and, for catalog responses, roster and preset. Empty drafts copy the header. Select the supported builder contract in one place and continue to reject unsupported tuples. |
| B3 | `B/saved-team-protocol.ts:6–8,97–102,113–116,123–124`, `B/saved-team-ui-state.ts:17–18` | Browser protocol and builder · Identifier | The reader accepts document versions 1–4, checks both ruleset literals and header/draft agreement. The edit guard checks status and catalog. Keep readers and the eligibility guard distinct so readable history cannot authorize an edit. |
| B4 | `B/prepared-match-protocol.ts:6,18–24` | Browser protocol · Selection | A frozen member requires BB2025 but its catalog and preset fields are checked as strings. Preserve the supported-member check and leave actual team compatibility to T7–T9. |
| B5 | [`B/result-protocol.ts:26`](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/browser-client/src/result-protocol.ts#L26), 6,27–29 | Browser protocol · Identifier, Selection | Type and decoder pin BB2025 and the T11 engine. Format 4 and the current or historical T9 pairs are checked before history decode. Keep a versioned acceptance table with the server and negative tests for mismatched pairs. Changing only the server constant would break result loading. |
| B6 | `B/browse-protocol.ts:3,31,37,53`, `B/Spectate.tsx:27`, `B/HostedResult.tsx:86` | Browser presentation · Identifier | Browse checks text, searches and displays the supplied ruleset. Results display already validated metadata. Keep these generic consumers. A searchable label cannot select an engine. |
| B7 | `B/BuilderPanel.tsx:206`, `B/play-entry.tsx:809`, `browser-client/index.html:2` | Browser presentation · Identifier | Hard-coded recruitment, matchday and development labels would mislabel a different edition. Source visible edition copy from the selected presentation where appropriate. No label change enables play. |
| B8 | `B/injury-presentation.ts:1–10`, `B/skill-use-preferences.ts:1–10` | Browser presentation · Behavior, Identifier | Only comments explicitly name BB2025 here. The neighboring tables map injury labels and account preference keys. Keep display mappings with the presentation definitions, preserve account keys and leave decisions on the server. |
| B9 | `browser-client/team-request.schema.json:4,64–83`, `browser-client/account-team-request.schema.json:91–110,272–291` | Browser contracts · Selection | Request schemas pin edition, preset and current catalog, including both account draft branches. Version these with B2 and T2. Schema declarations alone do not establish runtime enforcement. |
| B10 | `browser-client/saved-team.schema.json:2,15–16`, `browser-client/examples/human-starter-draft.json:2–3` | Browser contracts · Identifier | The v1 schema pins both ruleset fields and the example supplies the current draft tuple. Retain the historical schema and keep examples aligned with their contract. |
| B11 | `assets/game/scripts/sync-browser-assets.mjs:145`, `assets/game/ui/injury-icons-v1.provenance.json:6` | Assets · Identifier | Marker validation names the current set in an error and provenance labels injury art. Keep the catalog check with that asset set and retain provenance. Neither selects gameplay. |
| B12 | `site/src/index.html:6,17`, `site/scripts/render-updates.mjs:52,61,64` | Public site · Identifier | Public copy describes the supported edition. Update only if product support changes. Exclude generated news and historical entries from enforcement. |

### Decoder checks

I exercised B2–B6 directly with Node 26 using the shapes at
`browser-client/test/fixtures/catalog-v1.json:5–10`,
`browser-client/test/saved-team-protocol.test.ts:5–7`,
`browser-client/test/prepared-match-protocol.test.ts:4–5`,
`browser-client/test/result-protocol.test.ts:7` and
`browser-client/test/browse-protocol.test.ts:7–11`.
These were in-memory substitutions on otherwise valid inputs.

- The catalog, saved document and prepared member decoded with BB2025.
  Each rejected `UNSUPPORTED`, `COMMON`, lowercase `bb2025` and an empty
  ruleset. For the saved document I changed both header and draft together.
- All four catalog/preset pairs decoded in format 4. For each pair the
  result decoder rejected the same four ruleset substitutions, a future
  engine, a different preset version and the other preset ID.
- Browse accepted `UNSUPPORTED` as display text. This is consistent with
  the distinction between browsing and admitting a team.

### Non-production scope

| Source | Owner and class | Consequence and proposed action |
| --- | --- | --- |
| `ffb-statetest/src/main/java/com/fumbbl/ffb/test/GameStateBuilder.java:37,47–50,177–181` | Test harness · Selection | The override supplies the option or the builder defaults to BB2025 before initialization. Keep intentional test selection separate from production defaults. |
| `ffb-common/src/test/java/com/fumbbl/ffb/RulesTest.java:14–24`, `ffb-common/src/test/java/com/fumbbl/ffb/ScannerTest.java:13–22,33–43` | Engine tests · Selection | These assert the default, rejection of unsupported, common, empty and wrong-case values, precedence and ambiguity. Preserve these controls and add mixed-registration and enum tests before changing discovery. |
| `ffb-server/src/test/java/com/fumbbl/ffb/server/Bb2025RegistrationTest.java:32–67,72–84` | Server tests · Selection, Identifier | This compares six families by key and selected class against `bb2025-registrations.txt` with explicit report exclusions. It also round-trips a retained report. Review each intentional rename and exercise the old reader. The snapshot alone misses non-keyed scans and new shared callers. |
| `ffb-server/src/test/java/com/fumbbl/ffb/server/local/BrowserSavedTeamJsonTest.java:256–267`, `ffb-server/src/test/java/com/fumbbl/ffb/server/match/MatchServiceTest.java:197–209` | Team and match tests · Selection | Unsupported rulesets fail create, update, import and match selection even when both stored fields agree. Retain the checks for unchanged storage. |
| `ffb-statetest/src/test/java/com/fumbbl/ffb/test/RecoverySessionTest.java:112–121`, `browser-client/test/result-protocol.test.ts:24–28,35–36`, `browser-client/test/team-protocol.test.ts:48–57` | Recovery and browser tests · Identifier, Selection | The fixtures exercise unknown engines, invalid preset pairs and unsupported catalogs and rulesets. Keep these negative cases alongside successful historical reads. |
| `tools/r5-backup-lib.mjs:8–9,65–66`, `tools/r5-backup.mjs:52–53,84`, `tools/r5-restore.mjs:55–56`, `tools/r5-parity.mjs:59,67,72–76` | Operations · Identifier | R5 tools name an adapter (`ffb-3.4.0-bb2025-r4.1`), engine and historical catalog or compare stored markers. Keep these checks tied to their artifact generation. They are separate from format-4 match selection. |
| `tools/validation/bb2025-source.mjs:7–12,17–25,31`, `tools/validation/native-shards.json:6–7,40–42,142,186` | Validation · Infrastructure | The source audit detects obsolete editions and the shard inventory names tests. Preserve these controls and update test paths for moves. Neither detects a new shared BB2025 dependency. |

## Reproduction and change detection

Use Node 26, a full history and the [#785 counting rules](game-engine-review-outcome.md#counting-rules).
The diagnostic reads sources from the requested commit and `areas.json` from
its own directory. The [original run at `8edb18cf5`](https://github.com/the-grognard-codes/moles-under-the-pitch/tree/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/tools/diagnostics/engine-review)
used the provisional map with parsed SHA-256
`2a79975dfc80b0c1764fc763dee3144d944479a5ce6215fdb23e46525017c61c`.
I rechecked all 45 owners on the same sources (`c8aa8a009`) with the
[final map at `ac4644344`](engine-structure-review-outcome.md#measurements),
parsed SHA-256 `fd8831b6b939e76ca356c2df790611f688cd4d7e296f141cbbe603a277a5ae4e`.
Only J09, J10 and J18 changed owners in the ledger.
The first command reads Git objects. Keep its output local.

```sh
node tools/diagnostics/engine-review/report.mjs c8aa8a009 8cf0d5f5a --json > engine-review.json
node --test tools/diagnostics/engine-review/report.test.mjs
git grep -n -F '.bb2025.' c8aa8a009 -- 'ffb-common/src/main/java/*.java' 'ffb-server/src/main/java/*.java' ':!**/bb2025/**'
git grep -InEi 'bb[ ._-]?20[0-9]{2}|rules[_-]?(version|et)|rulescollection|Rules\.COMMON|engineVersion|catalog_?version|presetVersion|exhibition-1150' c8aa8a009 -- ffb-common/src/main ffb-server/src/main ffb-tools/src/main ffb-statetest/src/main game-service/src/main browser-client computer-player assets/game/scripts site/src tools
git grep -nE '(getPassState|getOriginalBombardier|getInjuryDescriptions|getCasualtyModifiers|casualtyModifiers|decodeDraft|draft|savedFormations)[[:space:]]*\(' c8aa8a009 -- 'ffb-common/src/main/java/*.java' 'ffb-server/src/main/java/*.java' ':!**/bb2025/**'
git grep -nE 'ClassGraph|Class\.forName|get(Class(esImplementing)?|Subclasses|InstancesImplementing|SubclassInstances|EnumValues|DeclaredFields|Fields)\(|getGenericSuperclass|registerStep|@FactoryType|@StepHook|getFactoriesForContext|initializeRules|initRulesDependentMembers' c8aa8a009 -- 'ffb-*/src/main/java/*.java'
```

- I checked the 1,655 production Java files in the common and server modules.
  In `files[]` join `metadata.end`, `path`, `area` and each `imports` or
  `qualified` entry’s `line` and `target`. The independent package grep gives
  the same 86 locations. For registrations use `annotations[].line/symbol`,
  and for candidates use `selectors[].line/symbol/literal` in the same JSON.
  The [inventory](../../tools/diagnostics/engine-review/inventory.mjs) masks
  comments and literals for dependency extraction and searches literals
  separately for selectors. Token totals include repeated fields and errors.
  I checked [Java comments](#java-comments-for-the-implicit-audit) separately
  against the unmasked edition search.
- I followed shared accessors returning edition types, including collection
  elements. The injury description, casualty modifier, draft and formation
  calls were within the ledger. The [two additional J12 callers](#shared-callers-of-the-j12-continuation)
  use the returned value without a package reference. This name search is
  limited to the listed methods.
- I checked the other reactor scopes separately. The 248 test/harness files
  include 58 files with 142 package references before filtering package owners.
  The five tooling Java files have none. Exclude these from the 45, along with
  edition internals, fixtures, generated output, archives, binaries, documentation
  and historical updates. No runtime selector surfaced in the standalone
  `game-service/src/main`, `computer-player/src` or the two Java production
  resource trees. I also searched tracked configuration, schema, SQL and script
  files for edition and version strings and traced field consumers in V2.
  Widening `catalogVersion` to `catalog_?version` added 11 matching lines in
  six files, all covered by T14 (two SQL definitions, two schema checks and
  seven JDBC statements). The `CATALOG_VERSION` error at
  `S/team/bb2025/TeamValidation.java:21` and its description in
  `browser-client/protocol.md:53` already matched the previous search.
  Keep this validation code distinct from the stored ID.
- The Java trace is static. It cannot bind arbitrary class names computed at
  runtime, prove that every registered class executes, resolve every implicit or
  wildcard dependency, or catch a new use of an already imported type from the
  import alone. A literal in prose or a comparison of two stored IDs is not
  enough to infer edition selection. Gameplay assumptions without an explicit
  dependency belong to [#789](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/789).

### Equal-count substitution

Use a **multiset** of source path, occurrence kind and fully qualified target.
Keep line numbers as evidence so moving a line leaves the key intact. Run this
one-off check with Node beside the JSON. It changes only a copy of one
inventory entry. No Java edit or CI rule is needed.

```js
const { createHash } = require('node:crypto');
const { files } = require('./engine-review.json');
const keys = [];
for (const f of files) {
  if (f.scope !== 'production' || f.package.split('.').includes('bb2025')) continue;
  for (const kind of ['imports', 'qualified']) {
    for (const { target } of f[kind]) {
      if (target.includes('.bb2025.')) keys.push([f.path, kind, target].join('\t'));
    }
  }
}
const digest = rows => createHash('sha256').update([...rows].sort().join('\n') + '\n').digest('hex');
const changed = [...keys];
const i = changed.findIndex(k => k.includes('/Constant.java\timports\t'));
changed[i] = changed[i].replace('.BalefulHex', '.IllCarryYou');
const count = rows => Map.groupBy(rows, k => k);
const before = count(keys), after = count(changed);
const paths = rows => new Set(rows.map(k => k.split('\t')[0])).size;
console.log(paths(keys), keys.length, before.size, digest(keys));
console.log(paths(changed), changed.length, after.size, digest(changed));
for (const k of new Set([...before.keys(), ...after.keys()])) {
  const delta = (after.get(k)?.length ?? 0) - (before.get(k)?.length ?? 0);
  if (delta) console.log(delta, k);
}
```

Both measurements give **45 files, 86 occurrences and 81 distinct keys**.
The digest of sorted UTF-8 entries with a final LF changes from
`4c265e3eeb8e71e0a0c6ab61f6912f5a7f9568cedc2aa17543f8595ece279ea8`
to `c060dfd32e52a7dc70f9a1f87b059e46475195f1954746d986218758722d45ca`.
J01 loses one `BalefulHex` import and gains one `IllCarryYou` import.
The latter is new **in that source** even though J11 already names it.
Multiplicity matters too. J26 has two occurrences of the same qualified target,
J29 four and J33 two.

For future enforcement, examine every positive difference against the last
reviewed inventory and retire each removed exception. Never offset one key
against another. For references inside methods include the enclosing member
and operation (cast, type test, construction or call) using resolved symbols.
Track annotations by declaring type and layer, selected registrations by family,
domain key and implementation, and literal checks by path, member or schema
field, operation and value. For example, T11 writing `engineVersion` and B5
rejecting a different value need separate decisions. An added comparison in a
new decoder cannot use B5’s exception. Treat renames as removal plus review of
the new location. Keep compatibility fixtures even after removing code exceptions.

## Candidate PRs and handoff

These are candidate groupings for the strategy review. No moves, policy or new
edition are authorized by this audit. First establish behavior coverage and
controlled comparisons with [#786](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/786)
and [#787](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/787).
Coordinate package ownership with [#790](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/790)
and stored identity changes with [#791](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/791).

| Candidate | Evidence | Exit evidence to request |
| --- | --- | --- |
| Match configuration and discovery | N1–N7, A1–A6, J02, J38, discovery trace | Default and invalid option tests, missing and ambiguous registrations, enum and raw scan isolation, identical selected implementations and initial Step sequence. |
| Team definition provider and frozen team codec | J14–J17, J20–J21, J23–J24, J31, J35, J40–J43, T1–T10, T14, B2–B4, B9–B10 | Round-trip each saved format. Change only `catalog_version` and assert both T14 failures. Reject mixed rulesets on preparation and restore even with matching catalog and preset. Reject mismatched catalog/preset pairs. Recover frozen members unchanged after configuration changes. |
| Shared injury, modifier and continuation data | J03–J10, J12 including `InjuryResult` and `UtilServerInjury`, J36–J37, J45 | Round-trip dialogs, commands, pass state, modifier names and deferred commands through current and retained readers. Restore a bomb turn with the other side active. Compare Pro eligibility, whether a stunned defender becomes inactive and which turn the casualty records. |
| Native effects and server offers | J01, J11, J13, J19, J25, J28–J30, J33–J34, J39, J44 | Compare commands, destinations, decision owner, clocks, turn markers and outcomes before and after removing concrete Step checks, including mid-decision restore. |
| Presentation and protocol readers | J18, J22, J26–J27, J32–J33, T11–T13, B1–B8, B11–B12 | Compare live, spectator, reconnect and format-4 replay views. Test historical metadata, missing and wrong engine IDs, malformed tuples and public/private separation. |

**Outcome for [#788](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/788).**
With the final map, two diagnostic runs produced identical JSON and all four
[diagnostic tests](../../tools/diagnostics/engine-review/report.test.mjs) passed.
The [ledger](#reconciliation-of-the-45-files), [dispatch trace](#from-input-to-dispatch-and-restore),
[Java selectors](#java-selectors-and-identifiers-outside-the-package-count),
[browser inventory](#browser-schemas-and-other-identifiers), [decoder checks](#decoder-checks) and
[negative control](#equal-count-substitution) supply the evidence for the
[map](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/550).
Keep explicit rejection, server authority, one-worker execution and same-build
restore, retry and replay as constraints under [ADR 0006](../adr/0006-single-engine-worker.md),
[ADR 0007](../adr/0007-server-owned-turn-sequence-presentation.md),
[ADR 0008](../adr/0008-staged-placements.md),
[ADR 0012](../adr/0012-versioned-browser-protocol.md),
[ADR 0013](../adr/0013-application-seams.md) and
[ADR 0014](../adr/0014-match-state-records-and-live-sync.md).
Use the [two proposed proofs](game-engine-review-adr.md#two-proofs-for-the-implementation-backlog)
to test whether another definition can be added through registration and configuration
alone. A lower import count cannot establish that property.
