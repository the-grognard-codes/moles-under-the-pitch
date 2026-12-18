# Implicit ruleset and game mode assumptions

[Audit #789](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/789) ·
[Engine separation map #550](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/550) ·
[Scope and ownership](game-engine-review-adr.md#match-configuration-ownership) ·
[Verification and outcome](engine-implicit-ruleset-assumptions-outcome.md)

**Changing the edition selector or the three setup options cannot produce a
consistent match.** The native validator already reads those limits. Reserve
eligibility, automatic placement, saved templates and their repair each make
their own decisions. They even disagree today on whether a wide player on
the front row counts toward the line. A second edition would inherit rules
through English names, command selection and recorded data. Changing a league
allowance can produce a team that fails its own frozen document reader.

For [#792](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/792),
resolve one immutable match configuration before admitting play. Validate
the ruleset, mode and competition **together**, including region capacity,
roster eligibility, exceptional players, available actions and support in the
selected protocol. Fail closed on unsupported combinations. Keep BB2025 the
only production edition. Preserve the resolved inputs across restore, even
when current defaults change. Decide representation and compatibility with
[#791](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/791).

This recommendation fits the [application boundaries](../adr/0013-application-seams.md).
It preserves [coach orientation](../adr/0003-coach-oriented-angled-pitch.md)
and [one engine worker](../adr/0006-single-engine-worker.md). Any additional
configuration needed by a reader must respect the [versioned browser
protocol](../adr/0012-versioned-browser-protocol.md) and [format-4 state,
records and live sync](../adr/0014-match-state-records-and-live-sync.md).

| Proposed owner | Responsibility |
| --- | --- |
| Game mode | Playable geometry, deployment and scoring regions, roster and field limits, period lengths. Supply validated values per match to shared code **and** the rules. |
| Ruleset | Meaning of a square, action, skill, result, exception or period transition in play. Consume mode data, declare supported variations and supply decision and presentation facts. |
| Competition | Eligible teams, prices, budget, purchase and resource allowances, optional competition settings within the supported rules and mode. Bind both opponents to the same terms. |
| Shared engine and application | Execute, order and record decisions. Preserve identity, ownership, revisions, staging, retry and privacy. Reuse geometry operations on supplied regions. Keep legality on the server. |

[Search and scenarios](#search-and-scenario-matrix) · [Geometry](#pitch-and-coordinates) ·
[Setup](#players-and-setup) · [Turns](#periods-and-kick-off) ·
[Edition](#mechanics-offers-and-presentation) · [Competition](#league-and-team-admission) ·
[Browser](#browser) · [Computer player](#computer-player) · [Proofs](#proof-cases) ·
[Bounds callers](#bounds-callers)

## Search and scenario matrix

Every one-based source citation refers to
[`72f9dcf2ead2bc178770eb35336e8206050e7309`](https://github.com/the-grognard-codes/moles-under-the-pitch/tree/72f9dcf2ead2bc178770eb35336e8206050e7309).
The [baseline](game-engine-review-outcome.md#counting-rules) and
[final area map](engine-structure-review.md#final-area-map) define production
and current owners. The proposed owners above describe where decisions should
go. Prefixes below expand literally. Other paths start at repository root.

| Prefix | Root |
| --- | --- |
| `F/` | `ffb-common/src/main/java/com/fumbbl/ffb/` |
| `S/` | `ffb-server/src/main/java/com/fumbbl/ffb/server/` |
| `M/` | `S/match/` |
| `R/` | `S/step/bb2025/` |
| `K/` | `R/kickoff/` |
| `T/` | `S/team/bb2025/` |
| `B/` | `browser-client/src/` |
| `C/` | `computer-player/src/` |

Start with [#788’s Java ledger](engine-explicit-ruleset-dependencies.md#reconciliation-of-the-45-files),
[dispatch](engine-explicit-ruleset-dependencies.md#from-input-to-dispatch-and-restore),
[selectors](engine-explicit-ruleset-dependencies.md#java-selectors-and-identifiers-outside-the-package-count)
and [browser contracts](engine-explicit-ruleset-dependencies.md#browser-schemas-and-other-identifiers).
Those changes remain necessary. Here the question is what would still behave
the same after replacing the named references. The audit also follows the
[nine comment leads](engine-explicit-ruleset-dependencies.md#java-comments-for-the-implicit-audit).
No imports were removed to simulate a running edition.

| Scenario and search | Trace and consequence | Owner and disposition |
| --- | --- | --- |
| A. Different edition, same pitch. Rename Dodge, offer a different reroll after decline and change the block target choice. Search `getName`, `covered`, `rerollCase`, `PlayerChoiceMode`, `TurnMode`, `BlockTarget` and `reportId`. | `S/skilluse/OptionalSkillUse.java:99–105` → `M/ReactiveDecision.java:42–55` → `M/SetupSession.java:1494–1513`. A missing case changes the decision or its clock even with a correctly registered skill. | Ruleset supplies choices, continuations and reports. Follow [the edition edits](#mechanics-offers-and-presentation) through matching, native execution, recovery and both client tables. Also exercise the lower player cap in B on this pitch. |
| B. Fewer players on the current pitch. Search `MAX_PLAYERS`, `MIN_PLAYERS`, `Eleven`, `slot`, `jersey`, `swarm`, `depth` and `setupErrors`. | `F/factory/GameOptionFactory.java:148–156` → `S/util/UtilServerGame.java:121–133` → `M/SavedFormationDeployment.java:85–115`. With seven allowed and eleven available, eleven can still be placed and rejected. | Mode supplies counts independently of board size. Apply [all setup edits](#players-and-setup) and [team admission](#league-and-team-admission) if roster bounds change. |
| C. Smaller BB2025 pitch and shorter match. Search numeric literals, `FieldCoordinateBounds`, `transform`, `isBoxCoordinate`, `rollXCoordinate`, `getTurnNr`, `getHalf` and `TIME_OUT`. | `F/FieldCoordinate.java:123` → `M/KickoffActions.java:53–57` → `F/mechanics/bb2025/ThrowInMechanic.java:16–52`. A new corner can become an interior point. `S/step/UtilServerSteps.java:113–115` would still wait for turn eight. | Mode provides regions and schedule. Replace the [geometry](#pitch-and-coordinates), [bounds callers](#bounds-callers), B and [period](#periods-and-kick-off) assumptions before the server-only proof. Keep event effects in BB2025. |
| D. Human-only league, lower budget, two purchases per player. Search `preset`, `maximumPurchasesPerPlayer`, `skillIds`, `captain`, `budget` and `resolvedCatalog`. | `T/TeamValidation.java:64` → `M/FrozenTeam.java:35–40` → `M/MatchJson.java:382–391`. Raising only the purchase check leaves the old frozen limit or an unreadable policy. | Competition supplies terms. Apply [the league edits](#league-and-team-admission) through save, admission and activation. Pin old terms for existing matches. |

### Reproduction and limits

From the repository root use the pinned tree. The first comparison is empty
for product code. This reconciles the [#788 revision](engine-explicit-ruleset-dependencies.md#evidence-and-scope)
without comparing graph statistics across area maps.

```sh
rev=72f9dcf2ead2bc178770eb35336e8206050e7309
git diff --stat c8aa8a009 "$rev" -- 'ffb-*' browser-client/src computer-player/src
set -- ffb-common/src/main/java ffb-server/src/main/java
git grep -nE 'FieldCoordinateBounds\.[A-Z_]+' "$rev" -- "$@"
git grep -nE 'FIELD_(WIDTH|HEIGHT)|SWEET_SPOT|rollXCoordinate' "$rev" -- "$@"
git grep -nE 'MAX_PLAYERS|MIN_PLAYERS|canJoinTeamIfLessThanEleven|rollSwarmingPlayers|isLegalConcession|riotousRookiesPosition' "$rev" -- "$@"
git grep -nE 'getTurnNr\(|setTurnNr\(|getHalf\(|setHalf\(|checkEndOfHalf' "$rev" -- "$@"
git grep -nE '\.transform\(' "$rev" -- "$@"
git grep -nE '\b(26|25|24|15|14|13|12|11|16|22|27|28|29|390|389|195|10|36|32|8|7|6)\b' "$rev" -- "$@"
git grep -niE 'pitch|square|formation|turn|half|player|skill|budget|kick|reportId' "$rev" -- ffb-server/src/main/resources/match browser-client/src computer-player/src
```

Across 932 common and 723 server Java files the six Java searches above
respectively match **184, 14, 27, 81, 111 and 579 lines** including comments.
These sets overlap. Follow small values such as 1, 2, 3 and 4 through the
named methods, templates, default options and callers. Check whole loops,
offsets, array sizes, labels, native and public coordinates and stored readers.
Exclude coincidental numbers such as action IDs, dice faces, byte budgets,
stat maxima and UUID lengths from the mode limits. Event-specific counts are
called out separately. The [bounds index](#bounds-callers) includes consumers
that need a different region source even where the algorithm can stay.

This is static inspection of the production paths above. An occurrence does
not establish reachability through the current Human and Orc builder. Legacy
command and fallback paths are distinguished below. Searches cannot prove
absence of encoded tables, dynamically constructed names, reflective choices
or unvisited combinations. Client rows cover runtime and selected contracts,
excluding generated art, experiments, training and historical fixtures. No
claim about hosted state, historical migration, other board topologies, actual
Sevens rules or performance follows from these examples.


## Pitch and coordinates

[`CONTEXT.md:25–32`](../../CONTEXT.md#language) describes today’s pitch and
coach views. Use canonical `(x,y)` for a square throughout a match. In the
tables, ranges include both ends, x runs along play, y across it, and home
attacks toward increasing x. `W` and `H` are the supplied extents. The present
region definitions all come from `F/FieldCoordinateBounds.java`. Distinguish
the inputs from the regions derived from them so a mode can put space
*between* the lines.

| Region and definition | Standard behavior and consumers | Mode input and derivation |
| --- | --- | --- |
| Field `F/FieldCoordinateBounds.java:14–15,82–123` | x 0–25, y 0–14. Null and any coordinate outside fail membership. Enumeration is x then y. `F/FieldCoordinate.java:16–17,41–44,76–90,187–215,217–259` permits unbounded deltas, eight directions and Chebyshev distance. | Supply 26 × 15 and the playable shape. For a full zero-based rectangle derive last indices `W−1,H−1`, 390 cells, neighbors and clipping. Keep addition and comparison shared. The rules decide movement and reach. |
| Halves `F/FieldCoordinateBounds.java:17–21` | Home x 0–12, away x 13–25, all y, 195 each. They double as deployment, receiving kick targets and return areas. See `M/SetupPlayerPlacement.java:28–49`, `M/KickoffActions.java:52–58`, `M/RoutePlanner.java:103–106,128–133` and `S/util/UtilServerPlayerMove.java:114–115`. | Derive a midpoint only for a specified equal split. Define each side’s deployment, kick and return regions separately, including any neutral strip, odd middle or excluded end zone. A half test alone need not give legal deployment. |
| End zones `F/FieldCoordinateBounds.java:50–54` | x 0 and 25, full height including corners. `S/step/UtilServerSteps.java:93–110` tests the opponent’s end, ball state, prone/stunned carrier and Blood Lust. `R/shared/StallingExtension.java:51–59` builds path goals. | Supply scoring sides and depth (one each here). Derive cells and opponent goals. Keep qualifying possession, touchdown and stalling tests in the ruleset. |
| Wide zones `F/FieldCoordinateBounds.java:38–48` | In each half y 0–3 and 11–14, including front and end rows. `S/mechanic/bb2025/SetupMechanic.java:71–82,107–124` counts each flank separately. | Supply flank widths or regions and per-flank cap. Derive inner edges 4 and 10 and the complementary central band. Never infer a width of four from H. |
| Line of scrimmage (LoS) `F/FieldCoordinateBounds.java:32–36` | Only x 12 home and 13 away intersected with y 4–10, seven squares each. The other eight front-row squares are wide. | Supply each line and its counted span, plus minimum staffing. Derive the intersection only where that is the mode’s definition. Verify capacity before play. |
| Center field `F/FieldCoordinateBounds.java:26–30` | x 0–11 or 14–25, y 4–10. Includes central end-zone squares and excludes the LoS. `K/StepKickoffScatterRoll.java:172–193` and `K/StepKickoffScatterRollAskAfter.java:195–214` prefer this area for the kicker and fall back to the LoS. | Derive from the central band behind each supplied line for this layout. Specify where a kicker may stand. Leave priority and selection rules with the edition. |
| Sidelines `F/FieldCoordinateBounds.java:56–60` | y 0 and 14, **x 1–24**. Corners belong to end zones. `R/StepPlaceCarriedPlayer.java:153–162`, `R/block/StepBlockDodge.java:128–134` and `R/punt/StepInitPunt.java:143–146` combine both kinds of edge. | Derive boundary and corner cells for a rectangle. Define corner ownership and distinguish physical edge from scoring area if end zones deepen. Use edge classification for crowd and punt decisions. |
| Upper half `F/FieldCoordinateBounds.java:23–24` | All x, y 0–7 including middle. This chooses which side throws a rock, independently of team halves. | Define the middle-row tie and derive the near sideline from H. Keep the launch row separate from the wide zones. |

### Geometry outside the region definitions

| Source | Consequence | Proposed change |
| --- | --- | --- |
| `F/FieldCoordinate.java:19–36,92–125,145–169,263–275` | Native reversal maps x to `25−x` and keeps y. The seven home box columns −1 through −7 pair in order with away 30 through 36, retaining the slot row. The switch precedes reflection. A transient x = −1 therefore maps to 30, and x = 26 maps to −1. Reversing twice is unsafe for arbitrary out-of-bounds values. A wider pitch could collide with the boxes. The fixed sweet spots (6,7) and (19,7) have no other production Java hits. | Supply attack orientation and valid domains. Derive lateral reflection `W−1−x` for **pitch** commands. Distinguish box, flight, direction and square before transforming. Preserve old box codes in their reader. Retire unused spots or derive a mode-specific target with explicit rounding. |
| `F/model/Game.java:632–677`, `F/model/FieldModel.java:869–927`, `F/model/change/ModelChangeProcessor.java:609–683`, `M/CoreTurnActions.java:204`, `M/CorePromptActions.java:234–236,288–290`, `S/util/UtilServerPlayerMove.java:52–62`, `R/block/StepPushback.java:105` | Native mirrors propagate to whole models, changes, markers, movement and pushes. A coordinate alone carries no match size. Updating only setup leaves other away commands targeting the wrong square. | Pass match geometry through model, change and command transformations. Preserve canonical identities and invert once at each native boundary. Coach-view rotation also reverses y, as in the [browser](#browser). |
| `F/util/pathfinding/PathFindData.java:10–27`, `F/util/pathfinding/PathFinder.java:55–57,268–269` and `F/util/pathfinding/PathFinderWithMultiJump.java:56–58,251–252` | Both normal and jumped arrays use fixed width and height, indexed directly. Both return paths specify `HALF_HOME` for Kickoff Return, whereas the match planner checks the active side. | Allocate per search for the match dimensions and check bounds before indexing. Preserve the caller’s coordinate frame or pass the actual allowed region. Test away paths explicitly before claiming a live orientation bug. |
| `F/mechanics/bb2025/PassMechanic.java:139–140`, `F/mechanics/PassMechanic.java:25–31,67` | Pass target validity uses static width and height. The separate 14 × 14 lookup uses absolute **deltas** below 14. Scaling it with H would change range rules. | Ask geometry for playable targets and the ruleset for ranges. Give each its own boundary tests. |
| `F/mechanics/bb2025/ThrowInMechanic.java:11–18,22–52,55–96` | Corners require both x < 1 or > 24 and y < 1 or > 13. The same comparisons select inward edge directions. At (17,10) on an 18 × 11 pitch this method reaches the exception. | Supply the classified exit edge or corner from geometry, including both extrema. Keep direction rolls, their ordering and sum of the two distance dice in BB2025. |
| `S/DiceRoller.java:243–244`, `R/inducements/StepThrowARock.java:115–118`, `R/shared/StallingExtension.java:89–92` | `rollDice(26)−1` and y 0 or 14 launch from a random sideline position. | Draw using W in the existing dice stream and derive the row from the upper-half policy. Preserve draw count and record the result. |
| `S/inducements/bb2025/prayers/AbstractTreacherousTrapdoorHandler.java:16–17` | Trapdoors at (6,1) and (19,13) can disappear off a smaller field. | Mode supplies valid fixtures or an explicit absence policy. The rules decide their effects. |
| `K/StepKickoffScatterRoll.java:117–119`, `K/StepKickoffScatterRollAskAfter.java:144–146`, `S/step/phase/kickoff/StepKickoffAnimation.java:79–90` | Missing kicker coordinates fall back to (0,7) or (25,7). The separate animation fallback is (2,8) or (27,8), the latter outside the field. Only the animation needs that anchor. | Supply end-center origins and an explicit animation anchor policy. Derive middle and last indices. Check both Kick timing variants and missing origins. |
| `M/KickoffActions.java:52–76,100–117,163–185,188–218` | Kicks loop over the opposite 13 × 15 half. Touchback goes to eligible receivers or, if none, all 390 squares. High Kick and Quick Snap scan the whole field. Both current and legacy Solid Defence loops use the actor’s 13 × 15 half. | Enumerate the mode’s respective kick, fallback, playable and redeployment regions. Keep old checkpoint behavior pinned. Have the rules supply eligible players and destinations. |
| `M/BallAndFoulActions.java:81–98,117–129`, `M/ReactiveSkillActions.java:174–181`, `M/SpecialTurnActions.java:91–105,115–129`, `M/PassingProjection.java:40–68` | Independent 26 × 15 loops feed passes, thrown team-mates, Dump-Off, bombs, kicked team-mates and displayed range columns. Punt directions use four offsets and can cross an edge. | Reuse canonical enumeration for legal targets and projections. Keep direction requests distinct from target squares. Changing only native range checks still produces the wrong grid. |
| `S/local/BrowserV2Adapter.java:439–452`, `M/SetupApplication.java:959–982`, `M/PlannedBallTransfer.java:42–44,68`, `M/SetupSession.java:1764,1799,1924–1936` | Both movement request readers cap pass x/y at 25/14. The match also checks targets, restored route origin and steps against static bounds. | Keep structural and size checks at ingress. Apply the match’s square domain during planning, execution and restoration. A smaller illegal coordinate can satisfy the old envelope. |
| `M/BlockHighlightJson.java:37–48,72–86`, `M/Format4Json.java:259–267`, `ffb-server/src/main/resources/match/format-4.json:563` | Assists and block squares repeat maxima 25/14, with at most eight assists per side and one or two blocks. Public columns/rows use 0–25/0–14, kick coordinates −6–31/−6–20, native pairs any two ints. | Keep historical readers. Version bounds with the recorded geometry and kick excursion (six here). Do not clamp a trajectory or validate a box as a playable square. Keep adjacency and block count with the rules. |

The format-4 limits are weaker than the browser’s exact grid check.
Both the full view and section patches cap the range list at 26 and **each**
target matrix dimension at 26. The range entries use the general 200-character
ID limit. See `ffb-server/src/main/resources/match/format-4.json:122–125,202–205`
and `M/Format4Json.java:232–238,253`. Thus an 18 × 11 grid fits these
structural bounds but fails `B/setup-protocol.ts:305–316`. Preserve the
recorded envelope and check the precise shape against the match geometry
in every new reader.

### Which side reverses a coordinate?

* Keep the coordinate index and adjacency operation in
  `F/model/FieldModel.java:88,539–552`. The latter already takes bounds.
  Replace the static region passed in by the [callers](#bounds-callers).
  `F/Direction.java:27–43` swaps east and west, including diagonals,
  and keeps north and south. A native reflection is different from rotating
  the viewing camera through 180 degrees.
* The match mirrors away coordinates for ball actions, reactions, special
  actions and setup at `M/BallAndFoulActions.java:141`,
  `M/ReactiveSkillActions.java:196`, `M/SpecialTurnActions.java:145`
  and `M/SetupPlayerPlacement.java:71–79`. The receiving native code also
  needs the same geometry for setup maps (`S/step/AbstractStep.java:338–349`),
  passes (`R/pass/StepInitPassing.java:132`), team-mates
  (`R/ttm/StepInitThrowTeamMate.java:106`), destination choices
  (`R/shared/StepInitSelecting.java:325,360`, `R/shared/StepPlaceBall.java:87`)
  and kick-off movements (`K/StepApplyKickoffResult.java:258–259,277,716–727`).
  Test a round trip using a noncentral row so reversing y by mistake is visible.
* Check transformed animation, traps and native reports separately from
  canonical V2 records. `F/model/Animation.java:102–105`,
  `F/model/stadium/TrapDoor.java:48–49`, `F/dialog/DialogKickSkillParameter.java:51–52`,
  `F/report/ReportKickoffScatter.java:67–69` and
  `F/report/ReportScatterPlayer.java:106–109` transform coordinates, including
  potential flight endpoints. `F/report/ReportThrowIn.java:49–50` transforms
  direction alone. Keep the latter independent of width. These helpers
  do not establish that V2 replays native transformations.

### When play leaves the pitch

* `K/StepKickoff.java:49–62` accepts a native target and mirrors away x.
  `M/KickoffActions.java:52–57,231` limits the server offer. The scatter
  report retains the actual landing, the displayed ball backs up to a valid
  square and the **original** landing outside the receiving half triggers
  touchback, including a kick back onto the kicking side
  (`K/StepKickoffScatterRoll.java:139–164`,
  `K/StepKickoffScatterRollAskAfter.java:118–130,154–181`). The second path
  can halve the rolled distance, rounding up, before testing the landing.
  `K/StepTouchback.java:64–71,102–125` converts the receiving choice back,
  places the ball and handles a holder or another catch attempt.
* `R/shared/StepCatchScatterThrowIn.java:259–264,755–764,779–806,843`
  distinguishes whole-field scatter from restricted scatter by comparing
  rectangles. The former throws in from the last valid square, possibly again
  after another exit. The latter signals touchback. Persist the reason for
  the boundary and the matching region. A rectangle’s equality should not
  choose the restart rule. Also check saved kick bounds at
  `K/StepApplyKickoffResult.java:207,1046` and the last valid pass square at
  `R/pass/StepMissedPass.java:123–128,196`.
* `S/util/UtilServerPushback.java:68–80,141–175` filters to the pitch,
  prefers free legal squares and clears a blocked set of fewer than three
  candidates for a crowd push. `S/step/action/ttm/UtilThrowTeamMateSequence.java:86–95,125`
  also tests flight against the field. Derive exits from geometry and keep
  the resulting crowd or landing rule in the edition.
* `M/SpecialTurnActions.java:100–113` offers a direction one step off the
  field. `M/PuntDirectionCommand.java:10–12` keeps the canonical target
  alongside the oriented command. `M/PlayerActivation.java:37–46` checks
  the canonical target for a crowd punt and forwards a coordinate only
  for an in-field choice. `R/punt/StepInitPunt.java:92–104,173–186`
  handles those commands separately. Keep this distinction when replacing
  the bounds check.


## Players and setup

### Do the limits agree?

**The built-in diagrams agree for eleven ordinary players.** With jerseys
1–11 on either side, the two offenses place five and seven on the central
line. Both defenses and the legacy automatic layout place three. None
exceeds two on a flank. See the [diagram comparison](engine-implicit-ruleset-assumptions-outcome.md#focused-checks).

**A custom formation can pass both template checks and fail setup.**
Keep the same eleven movable players, all required players included. Place three at
`(depth,column) = (0,0), (0,7), (0,14)`, seven at depth 1 in columns 4–10
and one at (2,7). The template sees three at depth zero and one per flank.
Repair sees three at x 12. The validator sees **one** on the LoS. Reflection
gives the same discrepancy away. The
[formation and bounds probes](engine-implicit-ruleset-assumptions-outcome.md#focused-checks)
check the two counts. Automatic setup can fall back to a fresh plan.
Applying a specific saved formation can leave a stage that fails confirmation.

| Path and evidence | What it enforces | Disposition |
| --- | --- | --- |
| Defaults `F/option/GameOptionId.java:19–20`, `F/factory/GameOptionFactory.java:148–156`, `F/model/GameOptions.java:97–107,156–175`, `M/SetupSession.java:148–155` | 11 on field, 2 per wide zone, 3 minimum on LoS. Activation sets other options. Missing values come from the factory and the option array serializes added options. | Set and pin the three mode values explicitly. Changing factory defaults later must not reinterpret an existing match. |
| Native validation `S/mechanic/bb2025/SetupMechanic.java:42–131`, `K/StepSetup.java:84` | Counts own half, each wide zone and **central** LoS. Requires up to the available non-Keen count for both field and line, a required captain out of reserve, regulars ≤ field cap and total ≤ cap plus allowed swarmers. The count distinguishes LINEMAN by keyword. | Keep the availability and exception rules with BB2025. Ask the mode for all counted regions and limits. Return the same eligibility and deficits to every placer. Counting in-half players alone does not validate every destination. |
| Manual `M/SetupPlayerPlacement.java:28–49,63–79`, `S/util/UtilServerSetup.java:24–59`, `M/SetupSession.java:965–973,1102–1112` | Owner, movable state, half, occupancy and swaps checked before placement. Null means reserve. Native placement mirrors x for away, handles occupied and box squares and sets state. Confirmation runs the mechanic and can return `ILLEGAL_SETUP`. | Use deployment membership at entry. Keep final counts at confirmation so intermediate swaps remain possible. Retain independent rejection of wrong actor, player and square. |
| Staged and forced `M/SetupStaging.java:80–106,115–162`, `M/SavedFormationDeployment.java:25–42` | A selected formation is applied with completion. Default uses first saved or fallback, then repopulates from scratch on native errors. Exhaustion can revert and redeploy. Forced confirmation can also deploy. Solid Defence includes kicking swarmers. | Share the same planner, final validator and mode under manual, timeout and exhaustion paths. Preserve [ADR 0008](../adr/0008-staged-placements.md) so only confirmation records positions. |
| Templates `T/TeamFormations.java:13–36,40–60,63–86,94–108` | Exactly 11 assignments on construction and decode. Column 0–14, depth 0–12, stride 15. ≥3 at depth zero, ≤2 below column 4 and ≤2 above 10. Defaults take 11 sorted distinct numbers or none. Fallback pads to 11. Four 15-column diagrams encode eleven positions. Three templates per role and jersey 1–99 are separate restrictions. | Version templates by mode. Derive depth, stride, slots and legal line/flank predicates. Supply compatible defaults. Keep historical readers and check applicability on selection, including absent vs explicitly empty lists. |
| Deployment `M/SavedFormationDeployment.java:48–83,85–115` | Select movable jerseys, clear only their side into free reserve slots. Home uses `(12−depth,column)`. Away command reverses y with 14, native x reversal gives `(13+depth,14−column)`. Completion targets min(11, available), clears if ≤3, prioritizes captains, counts any x 12 toward min(3, required). Free search starts at 12 or 11, tries 12 depths and y 7,6,8,5,9,4,10. It does not trim an oversized saved plan to a new cap. | Derive local-to-canonical placement and deterministic fill order from both deployment regions. Count a true LoS intersection. Check wide capacity, shrink oversized plans or reject them and handle unavailable players and captain replacement before validation. |
| Alternate automatic paths `M/SetupSession.java:1120–1158` | Staging delegates to the default above. Without staging, saved groups use first or a stable computer choice and completion depends on computer ownership. Without formations, roster-slot order puts up to 11 at x 12 for first 3, 11 thereafter, reflected by 25−x, rows 6,7,8,3,4,5,6,8,9,10,11. | Preserve old ordering for existing matches. Use the mode planner for new matches including empty groups and halftime. Slot order alone cannot guarantee a required captain. |

### Other player thresholds

| Source | Fixed assumption and effect | Proposed disposition |
| --- | --- | --- |
| `F/model/property/NamedProperties.java:87`, `F/skill/bb2025/special/KeenPlayer.java:16`, `S/util/UtilServerGame.java:116–134`, `K/StepInitKickoff.java:65`, `R/StepEndTurn.java:539` | At ≥11 ordinary reserves, Keen players are setup-prevented. With a seven-player cap and seven regulars this still admits them to the choice pool. | Use the resolved field cap in the BB2025 eligibility rule. Preserve any stored property identity. Renaming “Eleven” alone leaves the comparison. |
| `K/StepSwarming.java:106–122,136–170,179–193,215–226`, `S/DiceRoller.java:255–256`, `K/StepApplyKickoffResult.java:167,426` | D3 extra eligible players, checked against the roll, with actual kicking extras carried into redeployment. | Keep the roll in the ruleset. Declare whether the mode supports extra players and validate the maximum population, line and zone capacity accordingly. |
| `F/mechanics/bb2025/GameMechanic.java:130–145`, `S/step/AbstractStep.java:288`, `M/SetupSession.java:1000` | Legal concession requires setup and **fewer than three** settable players. Riotous Rookies infers positions from quantities 12 or 16 and excludes irregulars. | Have BB2025 request an explicit concession threshold or explicitly tie it to the mode’s minimum. Mark rookie-eligible positions independently of roster size. |
| `S/step/phase/inducement/StepRiotousRookies.java:45–59,66–83`, `S/DiceRoller.java:247–248` | Rookies add 2D3+1 per use and allocate new numbers. | Distinguish the bought roster from the maximum number of participants after additions. Check slot, jersey and record capacity for both. |
| `F/modifiers/CatchModifierCollection.java:9–27`, `F/modifiers/InterceptionModifierCollection.java:10–20`, `F/modifiers/PassModifierCollection.java:15–33`, `F/modifiers/bb2025/InterceptionModifierCollection.java:28–35` | The three shared Disturbing Presence tables enumerate through 11. Tackle zones go up to eight for each of these actions. | These tables count simultaneous modifiers. Check legal opponent counts including extras against the first bound. The second follows from adjacent squares under current rules. A smaller field alone requires no change to either table. |
| `M/SetupApplication.java:948–956`, `M/SetupSession.java:285–294`, `M/KickoffActions.java:124–144` | Kick-off selection and restore cap ID arrays at 16. The offer separately checks actor, dialog limits, uniqueness and eligibility. | Keep a bounded transport envelope and derive actual allowed selections from the rules in this mode. Check the envelope before enabling a larger mode. |
| `ffb-server/src/main/resources/match/format-4.json:7,56–61,70,129,209,228–231,248,395–402` | 32-entry bounds recur in name references, assist/context collections, players and patches, participants, player IDs and recovery/heat lists. | Treat these as recorded format capacities. Verify maximum live participants including additions against each affected collection or version its reader. Retain the historical limits. See [team admission](#league-and-team-admission) for roster and slot caps. |

## Periods and kick-off

| Source | What changes in a shorter game | Owner and edit |
| --- | --- | --- |
| `S/step/UtilServerSteps.java:113–115`, `R/shared/StepPickMeUp.java:84–92` | The shared end test requires **both ≥8**. On first run Pick-me-up skips a touchdown or **both exactly 8**. At 6/6 both miss the end. At 9/8 they differ. | Mode supplies turns per team per period. Use a single settled-boundary fact in both consumers and define overrun handling. |
| `R/StepEndTurn.java:354–379,395–409,446–455,508,530–567,589–601` | After kick-off the receiver starts at +1. Regular turns switch and increment unless at half end. A touchdown by the other side advances that scorer’s counter before the end check. Cleanup, drive and half notifications depend on this order. | Keep the sequence with BB2025. Evaluate against the same schedule before publishing the boundary. Test scores by both sides and a turnover on the final team turn. |
| `S/mechanic/bb2025/StateMechanic.java:58–75,87–95,114`, `F/model/Game.java:627`, `R/StepEndTurn.java:395–409,542–551,760` | Both counters start at 0. Side choice uses half parity. First/second-half branches reset resources and allow an extra period on a draw. | Mode supplies the two regulation periods and their lengths, competition selects supported overtime, rules supply resets, alternation and transitions. Retain zero as a meaningful pre-turn state. |
| `F/factory/GameOptionFactory.java:160–162`, `M/SetupSession.java:149–153`, `F/mechanics/bb2025/GameMechanic.java:125–126`, `K/StepKickoffResultRoll.java:79`, `R/start/StepMasterChef.java:47`, `R/end/StepPenaltyShootout.java:32,74–110` | Overtime is off in the exhibition game. Native logic recognizes period 3 for golden goal, below 3 for normal kick/chef behavior and above 2 for a tied game to enter a shootout. The shootout counts five decisive pairs of rolls. | Use explicit regulation/extra-period properties. Keep the shootout count with the tie-breaking rule. Do not infer browser support from native overtime branches. |
| `K/StepApplyKickoffResult.java:513–520`, `F/kickoff/bb2025/KickoffResult.java:14`, `R/shared/StallingExtension.java:66–77` | Time-out changes **both** counters by −1 at kicking turn ≥6, +1 otherwise. Text says 6, 7 or 8. Stalling separately fails above turn 6, otherwise compares a D6 with the turn. | Define Time-out’s switch and description for each supported schedule. A last-three-turns policy needs an explicit decision. The stalling six is a die ceiling. Retain that mechanic unless the rules explicitly vary it. |
| `M/SetupSession.java:1193–1194,1575–1576`, `M/MatchAnnouncementPresentation.java:116–129,147,238–239`, `M/MatchPhases.java:17–18`, `M/MatchTurnIndex.java:20–37,61–77` | Public half clamps to 1–2 while phases can carry the actual higher half. Announcements distinguish first-half end. The replay index accepts halves 1–2, turns 0–8, ≤36 entries (2 sides × 2 × 9), first entry per key. Invalid turns may be skipped on capture or rejected on read. | Derive period labels, valid keys and capacity from pinned schedule. Preserve existing seeks and test repeated numbers after Time-out. A six-turn match fits these numeric ceilings but validation stays too permissive. |
| `M/SetupSession.java:127–128`, `M/ReactiveDecision.java:25`, `M/SetupStaging.java:32–37`, `S/step/KickoffAdjustmentBudget.java:5–22` | 120 s turn, 600 s reserve, 30 s reaction and technical adjustment limits 100 setup / 50 kick-off are separate from period lengths and player counts. | Keep adjustment budgets in the application. Resolve clocks separately if competition timing varies. Do not rescale either with the pitch. |

Format 4 enumerates halves 1 and 2 in views, section patches and
announcements. The phase cursor permits any positive half. These turn
fields accept nonnegative integers, so passing this check alone cannot
guarantee a usable replay index. See
`ffb-server/src/main/resources/match/format-4.json:4,72–76,154–158,322–326`
and `M/Format4Json.java:247,261–263`. Bind cursor, displayed period and
index to the same schedule while retaining the old reader.

The application also counts decisions within a period. It keys them by
half, drive and either a kick-off event or both turn numbers
(`M/DecisionLimit.java:10–22,30–58`). At decision 1,024 it forces cleanup.
Even after extracting the [explicit dependencies](engine-explicit-ruleset-dependencies.md#reconciliation-of-the-45-files),
`M/SetupSession.java:1598–1614,1628` maps Charge to Blitz and everything
else to regular play. `M/bb2025/DecisionPeriodEnd.java:13–31` expects
kick-off cleanup or an end-of-selection continuation. Retain the safeguard
and its persisted counter in the application. Require the rules to identify
the period and a valid exit, including under interruption. A different turn
limit alone need not change the safeguard.

### Participants and movement

`M/KickoffBudgetLookup.java:8–12` finds the allowance on the current Step or
in the interrupted stack. `S/step/KickoffAdjustmentBudget.java:15–22` exposes `completedParticipants()`,
allowance, selection and whether placement is on the pitch. This is a useful
shared fact. `K/StepApplyKickoffResult.java:131–142` counts actual Quick Snap
moves, caps High Kick at one and compares current with initial coordinates
for Solid Defence. The rules own what completion means. Returning D3+3 under a generic method name would still impose the same rule.

* Solid Defence and Charge take min(D3+3, eligible), Quick Snap stores D3+3
  and caps the dialog by eligibility. High Kick allows one. Quick Snap checks
  selected, active, adjacent, empty and in bounds. See
  `K/StepApplyKickoffResult.java:258–285,468–476,495–500,529–547,715–724,793–812,845–853,1023,1052`.
  Dwarfen Wisdom has a separate min(D3, eligible) and setup check
  (`K/StepDwarfenWisdom.java:173,251–262`). Other effects target a random
  player or D3 victims (`K/StepApplyKickoffResult.java:883–897,938–974`).
  Resolve each allowance from the rules and mode’s eligible population.
  Preserve rolled, selected, remaining and completed counts distinctly.
* `M/KickoffActions.java:77–117,124–144,163–185` and
  `M/KickoffPresentation.java:23–50` still recognize particular modes,
  High Kick’s one, Quick Snap’s one-square move, traps and selected-only
  redeployment. Charge is presented from Blitz. Native command handling
  and staged positioning (`M/SetupStaging.java:109–137`) must agree on
  legal targets. Supply structured stage facts from the rules and project
  only the recipients’ offers. Store final positions and outcomes once.


## Mechanics, offers and presentation

For scenario A, trace the skill label and its decline rule through the
first five paths. Changing blocks adds the sixth. The remaining rows
show the same problem for other mechanics and for consumers of their results.
The [explicit audit](engine-explicit-ruleset-dependencies.md#reconciliation-of-the-45-files)
owns concrete Step and registration dependencies.

| Path and evidence | Behavior that survives import removal | Owner and edit |
| --- | --- | --- |
| Skill identity `F/SkillCategory.java:8–12`, `T/RosterCatalog.java:129–138`, `M/FrozenTeamEngineConverter.java:95–103,108–131`, `M/MatchJson.java:395–414` | Categories and aliases, initial-letter encoding, six purchase codes, base-skill names and the supported skill set are closed. A changed name can fail a frozen read or factory lookup. | Ruleset supplies stable identities, parameters, category vocabulary and presentation names. Keep explicit readers for previous spellings and account settings. |
| Use and decline `S/skilluse/OptionalSkillUse.java:39–64,82–115,149–164`, `S/step/AbstractStepWithReRoll.java:58–87` | With preferences enabled, exact names Dodge, Catch, Sure Hands, Sure Feet and Pass plus the action select reroll cases. Block Dodge differs from movement Dodge. Declining a recognized built-in can end the choice instead of asking for another reroll. | Separate the preference to ask or auto-use from legal sources, decline consequences and prompts. Let the edition describe each use case and next choices. Retain the recorded answer and owning player. |
| Reactions `M/ReactiveSkillActions.java:46–56,65–97,101–142,148–193`, `M/CorePromptActions.java:123–138`, `M/ReactiveDecision.java:42–79`, `R/move/StepMoveDodge.java:123,441–477,679,712` | The normalized name list, choice modes and square-specific Sidestep, Trickster, Safe Pair of Hands and Dump-Off handling are selective. Even abstracting the Step at lines 53–54 leaves the literal “Dodge” check and a Diving Tackle warning. A generic yes/no can remain when specialized guidance or movement disappears. | Supply decision kind, timing, legal targets, modifying choices and continuation from the native rule. Check a changed name against both skill-use and reroll dialogs. |
| Actor, clock and expiry `M/PublicMatchDecision.java:36–74,92–125`, `M/ReactiveDecision.java:82–125,144–173`, `M/SetupSession.java:1526–1541,1557–1559` | Actor comes from mode, dialog, team and player. On the Ball can interrupt movement. Opponent decisions can pause the clock. Expiry searches known action IDs, then mandatory choices, and can throw for an unknown continuation. | Rules provide owner, interruption, settled turn and safe default if permitted. The application owns timekeeping, revision and durable submission. Keep private choices out of the public decision. |
| Offer to execution `M/SetupSession.java:851–874,911–938,954–959,1014–1028,1086–1094,1379–1397,1494–1514` | First nonempty set wins in order of reactions, kick-off, prompts then turns. Coin and receive are explicit pairs. The match filters by role, prefixes IDs with revision, checks current offer and actor, and can submit a second command for a reaction. | Rules supply prioritized decisions and their execution. Keep revision, ownership, exact matching and retry in the application. Test absence of stale or displaced offers as well as presence of new ones. |
| Block offers `M/CoreTurnActions.java:63–81,156–177`, `M/MultipleBlockActions.java:38–66`, `M/SpecialBlockActions.java:28–55`, `M/CorePromptActions.java:82–100`, `R/shared/StepInitSelecting.java:383–391`, `S/mechanic/bb2025/RollMechanic.java:650` | The adapter builds ordered distinct adjacent defender pairs with dice decorations, sends two ordinary block targets, encodes Stab, Chainsaw, Projectile Vomit and Breathe Fire as flags, and builds per-die choices. Native selection consumes the command. | Have the rules enumerate and validate exact targets, order, count, variants and dice. Change preview and recorded context together (`M/BlockPreviewPresentation.java:82,117–122`, `M/BlockHighlightJson.java:72–86`). Compare each offered command with the native result. |
| Movement and passing `F/model/ActingPlayer.java:188–208,585–588,619–622`, `M/BallAndFoulActions.java:81–98`, `M/PlayerActivation.java:48–57`, `M/RoutePlanner.java:103–133,364–366,444,463–467`, `M/SetupSession.java:1924–1936` | Hail Mary intent survives PASS_MOVE, is serialized separately and changes the action at release after a range check. Hand-off requires adjacency and tackle zones. Special movement has a three-square allowance. Route ranking uses D6 success and separate dodge/rush buckets. Restored steps expect adjacent moves or distance-two jumps. | Supply action state, costs, forecasts, ranges and valid continuations from the edition. Keep path search, identity and snapshot round-trip shared. Do not confuse the two eight-bin roll tables with team turns. |
| Injury `S/skillbehaviour/bb2025/AnimalSavageryBehaviour.java:229`, `S/injury/injuryType/InjuryTypeBlock.java:47–63,89–115`, `S/injury/injuryType/AbstractInjuryTypeBombWithModifier.java:28–47` | The team-mate armour-only case filters by Claws and Mighty Blow properties and excludes the additional attacker injury modifiers. Bomb victims are placed prone, so the path uses the placed-prone property and bomb modifiers without the falling Chainsaw treatment. | Edition owns the trigger, modifier eligibility and ordering. Test the same defender under block, friendly hit and bomb. Keep dice recording independent of why a roll occurs. |
| Presentation and restore `M/DriveTrackerPresentation.java:25–33,61–89,113–114,141–146`, `M/PublicNativeReports.java:14–43`, `M/NumericDicePresentation.java:19–34`, `M/SetupSession.java:226–237,320–333,497–500` | The tracker recognizes four events, translates Blitz to Charge and matches report names. Unknown public reports drop out. Nested fields and die sides are interpreted explicitly. Restore loads frozen teams, dice, native continuation, announcements and reaction state. | Edition supplies presentation facts. Preserve the explicit public allowlist, historical report mappings, privacy and read-only projection. Restore pinned definitions before decoding dependent state. Never rerun decisions to build a replay. |

`F/model/TurnData.java:36–46,52–67,414–431,513,560` keeps named
action-use flags alongside separate per-player display metadata and an
action window. `M/CoreTurnActions.java:174–198` can include a spent Blitz
in a menu while withholding the executable action. `M/LimitedActionProjection.java:7–19`
maps nine declarations and returns null for others. If the new edition
allows two Blitz actions, a boolean cannot distinguish one left from none.
Let the rules supply remaining allowances and declaration facts separately.
Preserve the window identity across interrupted activations.

Weather is another name-dependent input. `M/PassingProjection.java:64–71`
queries the modifier named “Very Sunny”, falls back to zero and marks
range as limited specifically for Blizzard. A ruleset that renames the
modifier can therefore display a different penalty even with identical
pass mechanics. Obtain both facts from the active pass rule.

`M/SetupSession.java:185–221` classifies specific Step IDs and regular
turns into markers. `M/MatchPhases.java:15–39` records transitions and
retains the prior cursor for half end. Keep that ordering and ask the
edition for settled boundaries if the sequence changes, as required by
[ADR 0007](../adr/0007-server-owned-turn-sequence-presentation.md).

The public baseline itself clears actions and prompt, then copies selected
fields such as team art, resources and counters (`M/PublicMatchView.java:46–64`).
The record filters native changes and announcements
(`M/PublicMatchRecord.java:88–103`). The compact transcript supplies missing
team, turn and half from state and interprets turnover reasons
(`M/CompactCoachTranscript.java:120–128`). For a new edition, check both
the public field vocabulary and these defaults on initial load, catch-up and
seek. Retain the separation of public facts from a coach's offer.

## League and team admission

Scenario D keeps the same geometry and mechanics. Change the exhibition
budget from 1,150,000 to 1,000,000, admit only Humans and allow two purchases
within eight points. It should be possible to reject an Orc team **for that
competition** while still reading its saved document and playing an existing
match. Keep the league’s current admission policy separate from the terms of existing matches.

| Stage and evidence | Current constraint | Required change |
| --- | --- | --- |
| Definitions `T/RosterCatalog.java:21–45,56–78,105–106` | Human maxima in data order are Lineman 16, Halfling 3, Catcher 2, Thrower 2, Blitzer 2, Ogre 1. Orc maxima are Lineman 16, Goblin 4, Thrower 2, Blitzer 2, Big Un 2, Troll 1. Roster 11–16, eight skill points, two secondaries and four copies per elite skill. Rerolls cap at 8, assistants and cheerleaders 6 each, apothecary 1 and fans 3. | Keep player definitions with the rules and catalog. Resolve effective limits from mode and allowed competition restrictions. Filter admission separately from which rosters have definitions. Freeze actual prices and maxima. |
| Request and response `S/local/BrowserTeamJson.java:67–96,100–106,121–137`, `S/team/SavedTeamJson.java:15–19` | Decode caps at 16 players and two purchased IDs per player. Responses expose global budget, minima, maxima and allowances. A saved reader reuses draft decoding. | Preserve structural safety and versioned reads independently of current eligibility. Return the selected preset and allowed rosters to the builder. Two IDs fit this parser already. |
| Validation `T/TeamValidation.java:17–31,39–89,90–115` | Repeats 11–16 and slot 1–16, checks unique IDs, slots and jerseys 1–99, position counts, captain, one purchase, base/Pro duplicates, categories and prerequisite/conflict lists. Costs primary 1, secondary 2, checks resource set, quantities and budget. | Read validated limits and pricing from the same configuration as the response. Keep uniqueness shared. Ask the rules about skill eligibility, including conflicts **between** two new purchases. Generate errors from effective limits. |
| Save and freeze `S/team/SavedTeamService.java:107,134`, `M/MatchService.java:133`, `M/V2PreparationService.java:222–229,267,300–307,334–340,355` | Load re-evaluates the draft. V2 checks ownership, revision, current status and validation. Computer and human admission compare ruleset, catalog and preset/version. The prepared write decodes its own result. | Resolve the intended competition for new applications. Validate both members against the same pinned definition, including mode. Preserve owner and stale revision checks and reject incompatible or unresolvable combinations before activation. |
| Frozen terms `M/FrozenTeam.java:28–40`, `M/MatchJson.java:264,280–316,334–336,351–391,395–414` | The freeze copies browser catalog data, uses catalog version as preset version, writes policy 1 with 1/2 point costs, one purchase, zero gold, free Pro captain and lost unspent budget. The reader checks the exact policy, roster count against frozen limits, slot ≤16, totals, skills and copy counts. Line 315 rejects a second skill directly, independently of the policy check at 359. Both guards and the policy reader must agree. | Version the team-owned policy and validate what was actually frozen. Preserve old preset pairs and independent corruption checks. Remove dependence on current definitions for historical validation. Coordinate the named selectors with [#788](engine-explicit-ruleset-dependencies.md#java-selectors-and-identifiers-outside-the-package-count). |
| Activation `M/FrozenTeamEngineConverter.java:24–55,59–84,90–131`, `M/SetupSession.java:146–159` | Conversion iterates all purchases already. It fixes five resource keys, Big Guy classification, Pro and Team Captain, Loner 4 for Orc or 3 otherwise, Mighty Blow 1, and explicit category mappings. Exhibition also fixes predefined inducements on, underdog prayers off, overtime off and Kick choice after the roll. | Two ordinary compatible purchases need no extra conversion slot. Move parameter validation, resource application and captain effects behind the selected definitions. Resolve supported game options before rule initialization. Preserve historical results when prices or allowances later change. |

`T/TeamDraft.java:52–61` derives missing templates and colors. Color defaults
only cover Humans and Orcs (`S/team/TeamColorPalette.java:14–19`).
`M/MatchTeamArt.java:7–13` publishes the frozen roster, league and colors.
Keep the displayed league name separate from the competition policy key.
A new roster needs valid presentation defaults even when it reuses the
same recruitment policy.

## Browser

This inventory and the [computer player inventory](#computer-player) are
informational. The smaller-mode proof is server-only.

Changing the edition check in [#788](engine-explicit-ruleset-dependencies.md#browser-schemas-and-other-identifiers)
would leave these checks and interactions in place. A shorter game fits the
turn decoder but the scoreboard still draws eight turns. A smaller pitch can
pass individual coordinate checks and then fail on the first passing grid.

### Teams and setup

| Source | What the browser assumes | Effect and likely edit |
| --- | --- | --- |
| `B/team-protocol.ts:36,47–60,65–81`, `B/BuilderPanel.tsx:171–177`, `B/BuilderDraftEditor.tsx:53–56,76–85,110–121` | The editor reads prices, budget, roster and position maxima from the catalog. Only Human and Orc are selectable. The reader caps budget at 2,000,000, skill points at 32 and player, elite and secondary limits at 16. It expects seven category codes and exactly five resource types. | A revised budget within those bounds can display unchanged. A new roster, category or resource can fail before editing. Supply eligible rosters and purchase definitions from the selected competition and retain explicit protocol bounds. |
| `B/team-protocol.ts:14–26`, `B/BuilderDraftEditor.tsx:34–46,131,138–140`, `B/BuilderPanel.tsx:80–89,128–129,182` | Skill choices exclude specific combinations such as captain with Pro or Frenzy with Grab. The draft counts primary skills as one point and others as two. Editing replaces the entire purchased list with zero or one skill. Saving requires a valid server response matching the submitted draft. | A new allowance can hide a legal skill, misprice it or lose a second purchase. Render eligible choices, prices and counts from the competition and ruleset. Keep server validation tied to the exact draft. |
| `B/saved-team-protocol.ts:95–110`, `B/prepared-match-protocol.ts:26–45`, `browser-client/team-request.schema.json:100–101,123–133,155–189`, `browser-client/account-team-request.schema.json:127–128,150–160,182–216,308–309,331–341,363–397` | Both readers cap rosters and slots at 16. Saved drafts allow two skill IDs per player, frozen members eight. The request schemas describe 11–16 players and one purchased skill per player. | These are different structural limits. Passing one reader does not establish eligibility. Version the readers and schemas together, keep old teams readable and recheck eligibility for new matches. |
| `B/play-entry.tsx:751–767`, `B/team-protocol.ts:93–94`, `B/team-colors.ts:11–14`, `B/LiveGatehouse.tsx:9–24`, `B/gatehouse-match.ts:5–11`, `B/match-announcements.ts:88–91` | The lobby selects current saved teams and submits IDs and versions, including both rosters for a computer game. The home league label “Old World Classic” selects top-down scenery. Non-Orc helmets default to Human. Default colors for a new draft throw on a third roster. | Keep team admission on the server. Supply the competition choice separately from art so a new roster or league can use appropriate visuals without changing admission. |
| `B/BuilderPanel.tsx:169`, `B/team-formations.ts:8–26,35–43,49–62`, `B/saved-team-protocol.ts:96–99`, `B/FormationManager.tsx:19–22,78–84,95–107,124–125`, `B/FormationManager.css:21` | Starters use the first eleven distinct sorted jersey numbers. Saved formations allow three per receiving or kicking role, each with exactly eleven unique jerseys and squares. Depth 0–12 and column 0–14 give 195 cells. At least three must be at depth zero, with at most two in each outer four columns. Missing jerseys can remain marked in the editor. | Even reading a smaller formation fails. Bind templates, validation, keyboard strides and layout to the formation’s mode. Preserve jersey references and distinguish readable templates from legal match setups. |
| `B/setup-protocol.ts:77–91,372–379,398–425`, `B/setup-drag.ts:5–25,28–41`, `B/LivePitch.tsx:364–365`, `B/GameView.tsx:753–775,796,1073–1074`, `B/play-entry.tsx:559–560` | Live setup checks empty own-half squares (home x 0–12, away 13–25), allows two pitch players to swap and highlights from 390 squares. Solid Defence also inspects offered IDs. The client sends placements, a formation index or confirmation. Staged updates cap sequence at 100, players at 32 and selection at 16. The server can reject confirmation with setup errors. | A changed line or side can hide legal drops or suggest illegal ones. Use server regions and eligibility for hints. Keep temporary updates separate from confirmation and version any changed staging bounds. |

### Play, observation and replay

| Source | What the browser assumes | Effect and likely edit |
| --- | --- | --- |
| `B/camera-preferences.ts:7–9,35–40`, `B/pitch-projection.ts:15–16,49–60,99–116,120–126,176–180,194–202`, `B/LivePitch.tsx:229–245,379,398,416–423,449–454,478–479`, `B/PitchGrid.tsx:6–18`, `B/PitchScenery.tsx:33–41`, `B/player-art.ts:51–63` | The 26 × 15 camera starts at (13, 7.5). Away viewing reverses both axes for projection, picking and keyboard travel. Cells are built once at module load. End zones are x 0 and 25, midfield at 13 and wide boundaries at 4 and 11. Scenery and player poses also rotate. | Changing one constant leaves mismatched drawing and targets. If another size is displayed later, bind grid construction, marks, camera and art to the same geometry. Keep selected coordinates canonical when the viewer flips ends. |
| `B/setup-protocol.ts:133–134,151–159,222–230,305–334`, `B/passing-presentation.ts:3–22`, `B/GameView.tsx:1207–1219,1242–1258`, `B/SetupPanel.css:2` | Player, ball and normal targets use x 0–25, y 0–14. Punt directions allow one orthogonal step including off-pitch, kick previews a six-square margin. Passing needs 26 strings of length 15 with fixed codes and teammate throws need a matching matrix. Debug inputs and the non-hosted grid repeat bounds. | Smaller coordinates alone do not detect a wrong pitch. Different grids or ranges can reject the whole state. Validate each coordinate type against its own domain and put the range vocabulary and legend with the mechanics. |
| `B/setup-protocol.ts:133–134,336–342`, `B/result-protocol.ts:33–51`, `B/hud-model.ts:19–24`, `B/LiveMatchScoreboard.tsx:44–58,147–152`, `B/coach-match.css:78`, `B/match-clock.ts:3–15` | State allows 32 players, slots 1–16, halves 1–2 and team turns 0–8. Replay history caps names at 32 and turn entries at 36 with the same half and team-turn limits. The HUD helper permits a third period locally and uses eight slots and an eight-turn offset. Clock display assumes two minutes per turn and a ten-minute reserve ceiling. | A ninth team turn fails validation. After six turns per half the next half still starts at slot 9. Read period lengths and clock allowances from the match, keep timer interpolation local and follow server boundaries. |
| `B/setup-protocol.ts:39–41,66–75,121–133,151–172,271,276–287`, `B/GameView.tsx:188–211,797–826,1053–1056`, `B/play-entry.tsx:957` | Action kind is text, but public decisions, five phases, coin and receive pairs, reactive targets and four kickoff events have specific checks. The UI filters by actor and submits an offered ID or reviewed route or movement with the expected revision. | A new public decision can fail even on a standard pitch. Register the applicable decision and target shapes while retaining recipient, revision and private-offer checks. |
| `B/player-action-menu.ts:4–30,51–73`, `B/match-decision.ts:34–67,135–143`, `B/kickoff-choice.ts:10–46`, `B/match-status.ts:23–44`, `B/GameView.tsx:993–1007,1207,1223,1241` | Menus have a fallback for declarations. Prompt grouping, die faces and kickoff selection depend on named kinds, ID fragments and English labels. Quick Snap instructions assume one square. The raw action list sits in debug or non-hosted controls. | A decoded offer can still lack a usable hosted control or give wrong instructions. Supply structured choice roles and faces, with specific renderers for unusual decisions. Check the ordinary hosted path. |
| `B/movement-protocol.ts:31–33,50–67,80–81,110`, `B/route-protocol.ts:36–57,80–101`, `B/GameView.tsx:254,710,724`, `B/setup-protocol.ts:202–208,245–263`, `B/block-context.ts:20–40,48–54` | Movement allows 389 destinations, 20 movement points or waypoints and 16 jump options. A step costs and spans one square, a jump two. Forecasts cap destinations at 8 or 24 by version. Checks have named conditions and d6 targets. Block forecasts require adjacency and dice 1, 2, 3, −2 or −3. Context permits two targets and eight assists per side per block. | Changed jump costs, adjacency or dice can reject a valid server preview. Isolate the ruleset checks, derive spatial bounds from the mode and keep independent message-size limits. |
| `B/action-ribbon.ts:47–91`, `B/threat-presentation.ts:12–37`, `B/setup-protocol.ts:134,289–303,382–395`, `B/limited-action-presentation.ts:2–9`, `B/negative-condition-presentation.ts:5–18`, `B/skill-use-preferences.ts:2–21,30–37` | Click suggestions interpret standing or prone text and eight neighbors. The server supplies threat sources, but the browser expands them to neighboring squares and looks for skill names. Conditions, limited actions, marker IDs and automatic skill preferences use closed lists. | A changed zone can display misleading threats and an unknown marker can reject state. Supply affected squares or the appropriate rule-specific display code. Version identifiers and preserve saved account keys. |
| `B/v2-client.ts:670–677,775–793,818–838,921–936,1012–1016`, `B/recorded-changes.ts:65–78,81–101`, `B/live-keyframe.ts:18–23`, `B/transcript-protocol.ts:45–68,82–85`, `B/replay-range.ts:24–43,75–84`, `B/GameView.tsx:157,1146`, `B/HostedResult.tsx:132–149` | Coach and spectator loads, live patches, repair, keyframes and completed replay converge on the setup decoder. The public baseline has an empty action list and no prompt. Staged positions and private offers are separate. Replay reduces recorded patches and uses the read-only live pitch. | A change limited to first load can still break repair or seek. Bind all readers to the recorded match configuration and preserve the public/private split. |
| `B/match-record-protocol.ts:1,109–117,127–144,294–310`, `B/log-presentation.ts:15,50–51`, `B/result-protocol.ts:53–60`, `B/match-announcements.ts:12–13,29–49`, `B/replay-range.ts:49–60,106–130` | Format 4 admits integer pairs for native squares but bounds display and kick coordinates separately and checks report fields by ID. Log rolls use 2–6. History requires the exact kickoff and weather catalogs. Replay infers raised and Riotous Rookie names from IDs. | New reports or weather can fail validation, while unfamiliar IDs can display as names. Pair the recorded format with compatible readers, event definitions and name resolution. |
| `B/pitch-playback.ts:46–59,69–73,114–126,137–171,196–212`, `B/dice-presentation.ts:59–80,84–105`, `B/match-log.ts:90–94,150–159` | Playback interprets native state bytes and change IDs, treats coordinates outside 26 × 15 as absent, expands d8 scatter and handles Pro and Loner reroll reports. Dice presentation expects d3, d6, d8, d16 or block faces. Logs show bribes at 2+ and derive Argue the Call from 6 minus modifiers. | Even a readable record can animate the wrong state or show a wrong threshold. Use recorded targets, outcomes and ruleset-specific presentation for live play and replay. |

## Computer player

The worker reads the browser projection. Setup proposes coordinates directly.
During play both policies choose among the caller’s offers. A bad setup can
stop the worker. A bad tactical estimate can choose a poor legal action.

| Source | What the worker assumes | Effect and likely edit |
| --- | --- | --- |
| `M/SetupSession.java:536–548`, `M/ComputerPolicyState.java:42,85–104,141` | The server sends attack direction +1 for home and −1 for away. The computer checkpoint bounds forward position to 0–25, reflects progress as 25−x and checks target maxima 25/14. | Bind the policy state and its restored plans to the match geometry. Keep the turn identity and reject an incompatible saved plan. |
| `C/main.mjs:3–6,76–84,110–125,143–151`, `C/computer-policy.mjs:5–11`, `B/setup-protocol.ts:93–97,133–134`, `B/computer-policy-protocol.ts:31–61` | V2 load and reconnect use the shared decoder plus private context. Only the random and Bogruk policy/version pairs are accepted. Bogruk plans have six kinds, targets bounded by (25, 14), and movement up to 20. | Unsupported state can fail before either policy runs. Check mode and policy compatibility when admitting a computer game. Read saved plans under the same definitions on resume. Leave roster and budget validation in preparation. |
| `C/policy.mjs:44–66`, `C/bogruk-policy.mjs:313–342`, `C/main.mjs:98–106,204–215` | Both try confirmation first when saved formations are listed. Otherwise they filter pitch and reserve players, fall back to state text, take up to eleven, then try single replacements using eleven slots. Random puts three at x 12 and the rest at 10, reflecting away with 25 − x. Bogruk ranks players, uses eleven fixed positions, reflects x by attack direction and separately chooses a seeded y mirror (14 − y). | A lower on-pitch limit can still lead to repeated eleven-player proposals. Only an illegal confirmation advances the variant. Illegal placements or exhausting candidates can throw. Generate proposals from eligible players, regions, orientation and limits, and keep server confirmation. |
| `C/bogruk-board.mjs:19–25,32–36,56–66,142,161,176`, `C/bogruk-policy.mjs:50–55,142–154,209–223,296` | Bogruk reads attack direction but scores at x 0 or 25, searches eight neighbors within 26 × 15, values sidelines at y 0 and 14, aims kicks from x 12 or 13 and splits Solid Defence at y 4 and 11. It matches the first step to an offered move or jump. | It can value an unreachable goal or miss an actual scoring move. Use match geometry, scoring regions, kickoff zones and offered steps for planning. |
| `C/bogruk-board.mjs:3–12,38–45,78–115,119–154`, `C/bogruk-policy.mjs:86–94,124–129,243–256` | Active movement, first-step forecasts and immediate block previews can come from the server. Estimates otherwise use d6 odds, standing cost three, two or three rushes, named skills and weather, strength ratios, assists and 2d6 armour. Pass planning looks up to six squares ahead. Direct pass scoring considers only Quick and Short and estimates rerolls. | Changed mechanics can reverse rankings on the same pitch. Keep tactical weights in the policy and select matching estimates or consume server forecasts. |
| `C/policy.mjs:16–37`, `C/bogruk-policy.mjs:35–49,186–205,259–310`, `C/resource-decision.mjs:2–22` | Random filters exit and reaction actions. Bogruk prefers receive, recognizes kickoff suffixes, reads die faces and declines from labels and can fall back to an exit or first offer. Both parse injury and resource IDs and English severity text. | Renaming an option can change behavior without changing legality. Supply stable option meaning and injury facts. Check unfamiliar prompts for progress as well as legal IDs. |
| `C/main.mjs:84,94–114,208–212`, `C/policy.mjs:26–32`, `C/computer-operations.mjs:1–5`, `C/bogruk-policy.mjs:16–24,169–187`, `C/bogruk-parameters.mjs:4` | The worker keys local counts by half, drive, both team turns and actor. Bogruk restores memory by the supplied turn key and checkpoints listed gameplay operations. Random prefers exits after 30 actions, Bogruk normally after 192 gameplay operations. Full time comes from the server. | These are action safeguards. The eight-turn restriction enters through the shared decoder. Preserve server turn identity and revisit checkpoint coverage for new operations or changed period boundaries. |


## Proof cases

These are proposed test fixtures, independent of any future Sevens design.
First remove the fixed assumptions above. Then compare the diff for **adding**
each fixture with the [agreed proof constraint](game-engine-review-adr.md#two-proofs-for-the-implementation-backlog).
Only test implementation, registration and configuration should change. No
additional shared edits for either proof and no BB2025 edits for the mode.
Run a complete match to a recorded result in both cases. Use controlled
decisions and dice for each comparison. Include the following focused forks
where one complete journey cannot exercise both outcomes.

### A test edition on the standard pitch

1. Register only in tests. Keep all 390 squares and eight turns. Set nine
   players on the field, two on the central line and one per flank, with
   eleven available. Confirm manual, saved, automatic and short-handed
   setups for both coaches. Reject a tenth player, a second player on one
   flank and a wide-only front row. Keep the same squares and coordinate
   transformations as the standard control.
2. Replace the Dodge reaction with a distinct ability whose visible name
   can change. Use a 4+ test in a situation where the control needs 3+.
   Roll 3, decline the ability, then accept a still-legal team reroll and
   roll 4. Offer a target choice and a single-target block variant in
   place of the ordered pair.
   Assert exact actor, targets, ordered choices, expiry behavior, new dice
   and resulting position. Check the opponent and observer see no private
   choices. Submit stale, wrong-actor and unoffered IDs and require no new
   decision, draw or record.
3. Save during that reaction, restore and compare the next offer, clock
   owner, continuation, recorded report and outcome with the uninterrupted
   run. Complete both halves, reconnect, seek by turn and inspect the
   ordinary hosted controls, announcements, log and completed replay. Replay
   reads the recorded result without executing a Step. An unsupported
   registration or combination must fail before play in production.
4. **Negative control a package test misses.** Reinstate just the literal
   `"Dodge"` condition in the use-case selection, or cap placement at 11 in
   the shared planner. Neither adds a package edge. Require the behavioral
   comparison to fail at the first changed offer, clock or placement. Also
   change only the display label and require identical legal choices.

### A server-only BB2025 mode

1. Define a rectangular 18 × 11 mode with full-height end zones at x 0
   and 17, flank rows 0–2 and 8–10, central rows 3–7. Give home x 0–7
   and away x 10–17 for deployment with lines at 7 and 10. Leave x 8–9
   playable but unavailable for setup. Specify kick and return halves
   separately at x 0–8 and 9–17. Provide valid trapdoor sites. Use seven
   on field, roster 7–10, minimum two on the central line, one per flank
   and two periods of six turns per side. Define Time-out here to move
   back starting on turn four. These values deliberately exercise
   independent geometry, counters and thresholds.
2. Assert 198 playable squares in total. Each side has 88 deployment
   squares and 99 receiving squares. Check five counted squares per line, the
   two neutral columns, end-zone corners and every adjacent off-field
   coordinate. For each pitch square test identity after two x reversals.
   For template (depth 1, column 3) require home (6,3), away (11,7).
   Test box pairs independently. Require no phantom x 18 or y 11 target
   in either side’s movement, pass, flight or reaction offers.
3. Apply a full roster, an injury-depleted roster, a missing jersey and
   a newly required captain. Compare saved, default, manual, forced and
   halftime placement with the same native validator. Include the wide
   front-row example scaled to two required, overfull flank, Keen reserve
   and supported extra-player cases. Reject impossible line capacity and
   incompatible templates before committing an illegal setup.
4. Exercise both Kick timing paths, touchback across midfield and beyond
   each edge, ordinary throw-ins at all corners including (17,10), repeated
   exits, crowd pushes, random sideline launches and stalling paths. Check
   High Kick, Quick Snap and Solid Defence selection and final positions
   with few eligible players. Abandon a stage and restore the confirmed
   base. Retry a confirmation and require one durable result.
5. Check Time-out at kicking turns 3 and 4, the last nonfinal 6/5 state,
   6/6 with and without touchdown, an opponent score, Pick-me-up
   suppression, half resets and full time. Check actual counter and
   boundary records, their order and the replay turn index. Without
   marker adjustments or early endings expect 24 numbered team turns
   against 32 in the standard control.
6. **Isolation check.** Run this and a standard match separately, then
   alternate their decisions on one worker in one process through setup,
   play and period boundaries. Save one mid-drive, restore it while the
   other remains active and continue both to completion. Repeat with
   opposite creation order. Compare each match with its own isolated
   control after each accepted decision for regions, player limits, legal
   offers, dice stream, outcomes and records. A process-wide field size,
   cached option, path table or misbound factory should cause a detectable
   first divergence. No alternate browser layout is needed.

### Change the competition during a save

Use scenario D with a previously eligible Orc and a Human team costing
between the budgets. Keep the old match’s frozen prices, eligibility,
geometry, clocks, abilities and offers through save, restore, reconnect and
read-only replay. Reject those two entries for a **new** match. Accept a
new eligible Human with two compatible purchases within the points budget.
Reject a conflicting pair, excess secondary or elite count, wrong preset
or mismatched opponent. Check prepared read-back, activation, duplicate
requests and historic results. A new competition must never rewrite a
saved team or select today’s definitions for yesterday’s decision.

## Bounds callers

This index accounts for every production Java line matching the first
search. Use the regions in [Pitch and coordinates](#pitch-and-coordinates)
where a specific half, edge or zone is named. For ordinary `FIELD` uses,
supply the current match’s playable set for enumeration, filtering and
membership. Preserve each caller’s treatment of an exit, reserve or missing
square. Only the region source must change for a consumer that already
applies the right policy.

| Callers | Direct bounds references (71 files, 184 lines) |
| --- | --- |
| BB2025 movement and throwing | `F/mechanics/bb2025/JumpMechanic.java:42`, `F/mechanics/bb2025/TtmMechanic.java:28,99` |
| Shared utilities and pathfinding | `F/util/UtilDisturbingPresence.java:25`, `F/util/UtilPlayer.java:48,122,160,179,200,218,234,252`, `F/util/pathfinding/PathFinder.java:55,57,108,141,227,268,269`, `F/util/pathfinding/PathFinderExtension.java:31` |
| Shared utilities and pathfinding | `F/util/pathfinding/PathFinderWithMultiJump.java:56,58,117,152,228,251,252` |
| Projection and public changes | `M/AcceptedActionPresentation.java:57`, `M/BallPresentation.java:17`, `M/BlockHighlightProjection.java:21`, `M/KickoffPresentation.java:49` |
| Projection and public changes | `M/NativeBlockPresentation.java:140`, `M/NativeRollPresentation.java:180`, `M/PassingProjection.java:40`, `M/StagedPlacementMessage.java:18` |
| Projection and public changes | `M/ThreatPresentation.java:46,57` |
| Turn offers, route and activation | `M/BallAndFoulActions.java:70,135`, `M/CoreTurnActions.java:67,90,162`, `M/PlannedBallTransfer.java:68`, `M/PlayerActivation.java:41` |
| Turn offers, route and activation | `M/ReactiveSkillActions.java:108,120`, `M/RoutePlanner.java:87,105,106,132,133,388`, `M/SpecialTurnActions.java:85,111` |
| Setup, session and kick-off | `M/KickoffActions.java:66,109,173,194,206`, `M/SavedFormationDeployment.java:65`, `M/SetupPlayerPlacement.java:30`, `M/SetupSession.java:541,1146,1302,1341,1680,1764,1799,1924,1936` |
| Setup, session and kick-off | `M/SetupStaging.java:124` |
| BB2025 mechanics and skill behavior | `S/mechanic/bb2025/RollMechanic.java:447`, `S/mechanic/bb2025/SetupMechanic.java:63,64,71,72,75,76,79,80`, `S/skillbehaviour/bb2025/EyeGougeBehaviour.java:27`, `S/skillbehaviour/bb2025/SwoopBehaviour.java:82` |
| Shared server Steps and utilities | `S/step/UtilServerSteps.java:105,107`, `S/step/action/ttm/UtilThrowTeamMateSequence.java:95,125`, `S/util/UtilServerPlayerMove.java:87,91,97,104,114,115`, `S/util/UtilServerPlayerSwoop.java:19,23,29` |
| Shared server Steps and utilities | `S/util/UtilServerPushback.java:80,141` |
| Player actions and wizard | `R/StepDropActingPlayer.java:36`, `R/StepFirstMoveFuriousOutburst.java:139`, `R/StepInitFuriousOutburst.java:149`, `R/StepPlaceCarriedPlayer.java:153,154,155,156,162,186` |
| Player actions and wizard | `R/StepQuickBite.java:165,167`, `R/StepRaidingParty.java:265,271,287,298`, `R/StepSecondMoveFuriousOutburst.java:155,156`, `R/StepSelectBlitzTarget.java:283` |
| Player actions and wizard | `R/StepWizard.java:157` |
| Block Steps | `R/block/StepBlockDodge.java:128,129,130,131,132,134`, `R/block/StepEndBlocking.java:337`, `R/block/StepHitAndRun.java:183`, `R/block/StepPushback.java:173` |
| Block Steps | `R/block/StepTrickster.java:171` |
| Other BB2025 Steps | `R/foul/StepEndFouling.java:89`, `R/inducements/StepThrowARock.java:83,115`, `R/move/StepInitMoving.java:364`, `R/move/StepMoveBallAndChain.java:232` |
| Other BB2025 Steps | `R/pass/StepMissedPass.java:123,128,196`, `R/punt/StepInitPunt.java:143,144,145,146,181,185`, `R/punt/StepPuntDirection.java:146`, `R/punt/StepPuntDistance.java:110,140` |
| Other BB2025 Steps | `R/shared/StallingExtension.java:53,89`, `R/shared/StepCatchScatterThrowIn.java:259,261,264,757,789`, `R/shared/StepInitFeeding.java:203`, `R/shared/StepPlaceBall.java:193` |
| Other BB2025 Steps | `R/special/StepInitBomb.java:197`, `R/special/StepResolveBomb.java:101`, `R/ttm/StepInitScatterPlayer.java:288,295` |
| Kick-off Steps | `K/StepApplyKickoffResult.java:259,280,438,454,720,752,808,836,864,1004`, `K/StepDwarfenWisdom.java:181,235`, `K/StepKickoffScatterRoll.java:146,154,155,157,158,176,177`, `K/StepKickoffScatterRollAskAfter.java:132,158,166,167,169,170,195,196` |
| Kick-off Steps | `K/StepSwarming.java:139` |
