# Engine composition and application boundaries

[Investigation #790](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/790) · [Map #550](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/550) · [Strategy #792](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/792) · [Verification and outcome](engine-structure-review-outcome.md)

**Keep the native executor and the single mutation owner.** Isolate the decisions
that require the application to know a specific Step, the worker budget that
requires a browser class, and the saved facts that require a browser encoder.
Moving classes by package alone would preserve those dependencies. Separately,
#792 should decide which access checks apply to staged placements.

This is evidence for the [strategy request](game-engine-review-adr.md), with
proposed dependency rules for evaluating alternatives. It changes no ADR,
game behavior, permissions or storage contract. The strategy remains open.

| Question | Evidence |
| --- | --- |
| Which boundaries cause problems? | [Ranked findings](#ranked-findings) and [seven areas and import cycles](#final-area-map) |
| Who can change the game? | [Worker and request lifetime](#worker-and-request-boundary), [team selection](#from-a-saved-team-to-a-playable-match), [setup, movement and turn end](#representative-decisions) |
| When is a change durable and who sees it? | [Commit, retry and recovery](#capture-acceptance-and-recovery) and [live publication](#live-publication) |
| What should #792 decide? | [Inherited components and Java backlog](#inherited-infrastructure) and [trade-offs for #792](#decisions-to-take-to-792) |

## Evidence key

Reviewed [8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9](https://github.com/the-grognard-codes/moles-under-the-pitch/tree/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9)
on 2026-12-16. All source locations below refer to that tree. Paths use these
directory prefixes and one-based lines. Java names without an extension end
in `.java`.

| Prefix | Directory at the reviewed revision |
| --- | --- |
| C | [ffb-common/src/main/java/com/fumbbl/ffb](https://github.com/the-grognard-codes/moles-under-the-pitch/tree/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-common/src/main/java/com/fumbbl/ffb) |
| S | [ffb-server/src/main/java/com/fumbbl/ffb/server](https://github.com/the-grognard-codes/moles-under-the-pitch/tree/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-server/src/main/java/com/fumbbl/ffb/server) |
| M, L, T | `S/match`, `S/local`, `S/team` respectively |
| Test | [ffb-server/src/test/java/com/fumbbl/ffb/server](https://github.com/the-grognard-codes/moles-under-the-pitch/tree/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-server/src/test/java/com/fumbbl/ffb/server) |
| B | [browser-client/src](https://github.com/the-grognard-codes/moles-under-the-pitch/tree/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/browser-client/src) |

## Ranked findings

### Conflict between accepted ADRs

**D1 · Medium · A locally revoked viewer can still receive staged positions.**
[ActiveMatchPublisher:292–311](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-server/src/main/java/com/fumbbl/ffb/server/local/ActiveMatchPublisher.java#L292-L311)
sends to enrolled peers using
[V2MatchAccess:64–78](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-server/src/main/java/com/fumbbl/ffb/server/match/V2MatchAccess.java#L64-L78).
That checks expiry and remaining time only. If a spectator loses local scope
after watch, an unexpired connection can continue to receive positions and
selection before another access read observes the denial. A database outage
at the recipient check would go undetected. This follows from the source
and existing tests. No incident or private offer disclosure was observed.

The implementation follows [ADR 0008, lines 31–43](../adr/0008-staged-placements.md#live-delivery-best-effort),
which explicitly bars database calls for staged fan-out. The
[placement outcome, line 31](staged-placements-outcome.md) records the resulting
revocation window. `Test/local/ActiveMatchPublisherTest:536–558,561–583`
verifies no extra directory call and separately covers expiry.
[ADR 0005, lines 22–29](../adr/0005-bounded-provider-revalidation.md#pushes)
requires local refresh before each state, chat or preparation push.
[ADR 0001, lines 6–14](../adr/0001-active-match-publication.md) requires
recipient rechecks for public-state changes. Neither explicitly names staged
frames. If they count as state pushes, the refresh requirement conflicts with
ADR 0008. The revocation window is real, but the frames carry only transient
public positions and selection. This review found no confirmed hard defect.

**Recommendation for #792.** Clarify whether staged frames count as state
pushes. If prompt local cutoff is required, amend ADR 0008's cost clause before
changing the implementation. Keep enrollment in the publisher. Authorize
staged recipients in one bounded local batch and check each grant and expiry
at enqueue.
Drop an unverified frame, remove definitive denials, and preserve the next
complete stage update or authorized reload as repair. Never retry an older
placement after confirmation. Replace the zero-read expectation with tests
for local suspension, removed scope or membership, failed reads, budget
exhaustion and unaffected peers. Preserve the [publication audit's](engine-worker-publication-authorization-outcome.md)
one-query limit and absence of provider calls. Extend the real database
revocation cases in `Test/match/JdbcPublicationMariaDbTest:119–159`.
See [delivery](#live-publication).

### Design judgments in priority order

| Rank | Evidence and observable consequence | Recommended action and related work |
| --- | --- | --- |
| J1 · High | `M/SetupSession:993–1009,1033–1043,1557–1559,1597–1614` edits native results and stack for concession, forces period end and reads an unfinished touchdown from `StepEndTurn` for the clock. `M/ReactiveDecision:52–55` needs a concrete dodge Step for prompt meaning. Replacing a Step can change a coach's prompt, reserve charge or continuation even if the roll is unchanged. | Have the selected rules adapter expose pending decision facts, commands and settled boundaries including who ended the turn. Keep identity, deadlines and retries in the application. Require [coverage][coverage] and [decision comparison][compare] before any Step split. Reconcile types with [#788][explicit] and policy with [#789][implicit]. |
| J2 · High | `M/FrozenTeam:28–40` builds stored facts via `L/BrowserTeamJson:112–142`. `T/SavedTeamJson:15–19` delegates stored draft decoding to the same browser class. `M/MatchJson:383–391` enforces an exact field set. Adding a catalog response field could make newly frozen documents fail their own read-back at `M/V2PreparationService:334–340`. | Replace the browser dependency with a versioned team-owned representation, map that separately to V2 and storage, and resolve the competition policy once. Keep independent server validation. Require old/new configuration and restore fixtures from [#789][implicit] and [#791][persistence]. |
| J3 · High | `M/SetupApplication:27,317–330` records spans, but `M/V2MatchAccess:76–77` and `S/db/JdbcRequestConnections:187–191` make admission decisions from the same transport-owned thread local. Outside its scope a call can use the full per-call cap. A new caller could lose the aggregate bound by omitting instrumentation. | Extract an explicit worker-owned deadline shared by requests and controls. Inject optional measurement separately. Preserve the reserve, failure semantics and nested-task tests in the [JDBC review](engine-worker-jdbc-bounds-outcome.md). Use [#793][performance] for cost. |
| J4 · Medium | `M/MatchAnnouncementPresentation:163–177` can force a numbered model sync from an observer. `S/net/ServerCommunication:142–148` calls back into the session and appends to the game log. A change to announcement timing can move a recorded phase boundary, including a silent turn start. | Let the native boundary producer emit ordered facts and a capture point. Keep wording and decoration downstream. Compare silent starts, off-turn scores and prompt pauses with the [phase inventory](turn-sequence-phase-inventory.md) and [#787][compare]. |
| J5 · Medium | `M/CompactMatchStore:70–96` calls into the live session to construct a write. `M/SetupSession:431–455` invokes storage and promotes or discards the session. `M/V2PreparationService:178–191` owns SQL directly. Changing storage requires knowledge of live mutation and release order despite the repository interface. | Refactor around a prepared write and explicit commit outcome, with the application owning promotion, discard and reconciliation. Keep one atomic action and separate preparation. Prove failures and exact retries with [#791][persistence]. |
| J6 · Medium | `S/GameState:130,457` exposes the host that owns factories, communication and shared randomness (`S/FantasyFootballServer:54–81`). Three Rules Steps reach its recorder (`S/net/ServerCommunication:120–159`). `S/step/bb2025/start/StepBuyInducements:449,488,512,550` records player removal, `S/step/bb2025/StepEndTurn:415,684` calls `sendSound` and `sendUnzapPlayer`, and `S/step/bb2025/special/StepSpecialEffect:149` calls `sendZapPlayer`. Removing host access would also break the copies used for block previews and transfer validation (`M/BlockPreviewPresentation:117–122`, `M/PlannedBallTransfer:42–44`). | Narrow the runtime context to factories, dice, recording and diagnostics. Give both callers an engine-owned way to simulate on a copy. Check command order, block dice and legal transfer targets before removing host access. Audit discovery with [#788][explicit] before replacing any registry. See [the inherited inventory](#inherited-infrastructure). |

## Final area map

The [ordered map](../../tools/diagnostics/engine-review/areas.json) classifies
declared package plus file stem, first match wins. These are responsibility
groups for the review. The allowed imports below are a **target for #792**.
Current packages do not enforce them. Self-dependencies are implicit.
Inward interfaces belong to their consumer. A runtime callback through such an
interface does not reverse the source dependency.

The table uses `com.fumbbl.ffb` as root. The [reproduction record](engine-structure-review-outcome.md#measurements)
lists sizes, churn and the comparison with [#785](game-engine-review-outcome.md).

| Area | Packages and ownership | Allowed outgoing dependencies | Current violations or limits |
| --- | --- | --- | --- |
| E · Shared engine | Root model, `model.*`, `dialog`, `factory.*`, `mechanics`, `skill.*`, `report.*`, `net` and `net.commands`, `util.*`, JSON/XML, other common packages. Remaining `server` core, `server.net.ReceivedCommand`, generic Steps, generators, mechanics, skill behavior, skill-use policy, utilities and factories. Final catch-all after the exceptions below. | Engine contracts only. | E→R specific skills and state (`C/Constant:8`, `S/GameState:33`). E→X host access (J6). Three shared-engine callers use the host recorder to add players via `sendAddPlayer` (`S/step/phase/inducement/StepRiotousRookies:82`, `S/step/UtilServerSteps:87`, `S/util/UtilServerInjury:282–283`). `S/util/UtilServerGame:70` records model changes via `sendModelSync`. Native commands and model syncs are in-process values even though their package says `net`. |
| R · Rules | All `bb2025` package segments in common and server, including `server.step.generator.bb2025`, `server.step.bb2025.*`, `server.mechanic.bb2025`, `server.skillbehaviour.bb2025` and `server.match.bb2025.DecisionPeriodEnd`, except team and presentation owners below. | E extension contracts and native model. | R→X through the host's native recorder in `StepBuyInducements`, `StepEndTurn` and `StepSpecialEffect` (J6). `S/step/bb2025/shared/StepCatchScatterThrowIn:400,528,665,721,773` and 31 BB2025 generators (e.g. `S/step/generator/bb2025/EndTurn:19`) also use the host's `getDebugLog()`. Behavior hooks depend on concrete Steps within R. |
| A · Match application | Remaining `server.match`, including session, actions, preparation, access, storage interfaces, `CompactRetainedConcession` and per-match `RecoveryDice`. Also `server.skilluse.SkillUsePreferenceService`. | E contracts and T validation/frozen facts. Define ports for persistence and projection here. | A→R and A→V concrete policy and projection (J1, `M/SetupSession:43–44`). A→P JDBC and store (J5). A→X host, timing and browser team JSON (J2, J3, J6). |
| P · Persistence | `server.db`, `Jdbc*` in `server.match`, `server.team` and `server.skilluse`. In `server.match` the remaining `Compact*`, `Format4*`, `RecoveryNativeJson`, storage codec, `MatchJson`, persistence log, row summaries, safety journal, transcript restore and turn index. | A/T storage ports and values, E snapshot contracts, V immutable recorded values. | P→X timing, server and schema imports (`S/db/JdbcRequestConnections:7`, `S/db/DbConnectionManager:3`, `T/JdbcSavedTeamRepository:4,112`). Same-package access reaches the live session (J5). `M/MatchJson:40–53` also dispatches requests. |
| V · Presentation | `server.match` presentation, projection and `Public*` classes, view patch, block JSON, coach change/transcript, native outcome capture, phases, art, placement message and setup reply. Includes `server.match.bb2025.{SkillMarkerProjection,MatchSplashRules}`. | Read-only E facts, A projection contracts and T display facts. Keep edition renderers registered separately. | V→R concrete reports and Step (`M/NativeRollPresentation:19–27`, `M/PublicMatchDecision:31`). V→A reaches nested `Action` (`M/AcceptedActionPresentation:10`). V→E engine construction and V→X host access in `M/BlockPreviewPresentation:92–102,117–122` (J6). It restores a second `GameState` from serialized state, registers skill behaviors and mutates the copy to calculate block dice. `M/MatchAnnouncementPresentation:169` also reaches the host to force a sync (J4). |
| X · Transport and process wiring | `server.local`, `server.match.Firebase*`, `server.FantasyFootballServer` and `server.net.ServerCommunication`. Includes the worker host, V2, provider adapters and publication. | A services, V wire views, T catalog interface. Only composition roots may wire E, R and P implementations. | `L/BrowserV2Adapter:3,11–12,564–568` sees JDBC errors, persistence logging and match codec. `S/net/ServerCommunication:120–148` is also a native recorder. X→T and T→X share the browser codec. Staged delivery bypasses the grant path (D1). |
| T · Teams | `server.team` and `server.team.bb2025` except JDBC implementations. Account-owned team service, storage interface, catalog, drafts, formations and validation. | E skill and catalog contracts. Inject persistence via team-owned interfaces. | T→X browser decoder (J2). T→P in `T/ObsoleteSavedTeamCleanupMain:50`. The operator entry point constructs `JdbcObsoleteSavedTeamStore` with a `DriverManager.getConnection` supplier. Move that wiring to X and keep `T/ObsoleteSavedTeamCleanup:29` as the store contract. `T/bb2025/RosterCatalog:3–10,44–48` also boots a concrete native Game to discover skills. Keep lookup behind the selected definition. |

### Observed imports and cycles

Rows import columns. Counts are explicit internal production imports across
areas. A dash omits self-edges. A zero does not establish isolation.

| From ↓ to → | E | R | A | P | V | X | T |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| E | — | 25 | 0 | 0 | 0 | 4 | 0 |
| R | 7,754 | — | 0 | 0 | 0 | 1 | 0 |
| A | 450 | 11 | — | 5 | 2 | 7 | 12 |
| P | 2 | 0 | 0 | — | 0 | 10 | 6 |
| V | 191 | 8 | 2 | 0 | — | 0 | 1 |
| X | 28 | 0 | 40 | 15 | 4 | — | 13 |
| T | 9 | 0 | 0 | 0 | 0 | 1 | — |

All seven belong to **one strongly connected component**. Direct cycles include
E↔R, E↔X, A↔V, A↔X, P↔X and T↔X. For example E imports host services, X wires
the store, P imports team definitions and T needs the model. The 99-package
graph has 1,131 edges and three cyclic groups, the common model and rules
cluster (29), `net` plus `net.commands` (2) and the server cluster (44,
including `server.match`, `server.local`, Steps, factories and teams).
The diagnostic lists every member under `scopes.production.packages.cycles`.

An import test misses two kinds of dependency here.

- **Calls through a return value.** Only `S/step/bb2025/start/StepBuyInducements:39`
  imports the host in R. Other Steps and generators use `GameState.getServer()`
  and call `getCommunication()` or `getDebugLog()`. That leaves R→X at 1.
  The same chain hides both presentation callers (V→X is 0) and the
  application copy in `M/PlannedBallTransfer:42–44`. An import of `GameState`
  alone cannot distinguish observation from constructing a second `GameState`.
- **References without imports.** The cleanup entry point and its JDBC store
  share `server.team`, so T→P is 0. Other examples include
  `M/CompactMatchStore:70–89` → `SetupSession`, `M/Format4Records:22` →
  `PublicMatchView` and the qualified Step checks in `M/ReactiveDecision:46–55`.

Check source and destination types and the operations used. Record individual
exceptions for process wiring and test discovery and execution separately.

## Worker and request boundary

`B/play-entry.tsx:957` supplies the match ID, operation, fields and current
revision. `B/v2-client.ts:306–307,317–340,357,483–504` assigns the request
ID, retains a pending mutation for that account, encodes V2 JSON and sends
it over the socket. A retry sends the retained request with the same ID.

1. `S/FantasyFootballServer:44–51,77–93` initializes application factories
   and starts the worker before mounting V2 and starting Jetty.
   `L/BrowserV2Runtime:39–76` wires the repositories, principal verifier,
   services, publisher's adapter and `/browser/v2`. Jetty receives text at
   `L/BrowserMatchSocket:56–67`. It submits a closure, rechecking liveness
   when that closure runs. Rejection retires the socket.
2. `L/BrowserMatchTransport:23–31,156–219` limits connections to 16,
   tracked ingress to 128 and advisory ingress to 112. It asks
   `S/net/ServerCommunication:55–59,77–92` to run queued work. Foreground
   and advisory lanes share the one `browser-engine` thread. Lane selection
   can change arrival order. Control work can bypass ingress limits. The
   worker's underlying queue is unbounded (`S/net/ServerCommunication:34`).
3. The task scope `L/BrowserRequestTiming:14–30,45,68–75` starts a monotonic
   2,000 ms budget after queueing. Nested scopes inherit the previous budget.
   Each `new BrowserRequestTiming()` sees the same static thread local.
   Of the eleven importing files in `server.match`, four now belong to A
   (`SetupApplication`, `SetupSession`, `V2MatchAccess`, `LobbyReadBudget`),
   three to P (codec, history, store) and four to X (Firebase).
   `M/LobbyReadBudget:35` reserves time for return. JDBC applies the remaining
   allowance to connection, network and cleanup (`S/db/JdbcRequestConnections:82–89,122–125,187–191,313`).
   Instrumentation spans around apply, checkpoint and projection do not reset
   the deadline or interrupt native execution. Local append logging remains
   the [ADR 0006](../adr/0006-single-engine-worker.md) exception.
4. `L/BrowserV2Adapter:155–190` authenticates the bearer, rejects rebinding,
   replaces prior same-account/same-purpose connections and negotiates
   live transcript, coach changes and keyframes. For setup it checks scope
   and membership, derives the role and adapts the V2 envelope to the internal
   version-1 request (`L/BrowserV2Adapter:503–518,601–615`). `M/V2MatchAccess:81–85,138–145`
   checks expiry, refreshes local identity and scopes, then looks up
   membership. The browser cannot nominate its engine side.
5. `M/SetupApplication:596–637` validates request shape, loads the prepared
   document, checks the role against its frozen members and chooses the
   private receipt actor. The computer route authenticates a service,
   checks membership and the frozen computer and uses a distinct actor
   (`L/BrowserV2Adapter:137,634–675`). Its probe can return `UNCHANGED`.
   The worker owns sessions, generations, decision clocks, native mutation,
   projection, commit order and publication maps through the return.
6. `L/BrowserMatchTransport:58–100,113–131` checks stalled writes off-worker
   and schedules expiry, publication retry and disconnect cleanup on the
   worker. `M/SetupApplication:417–483` handles due probes and maintenance,
   including abandonment and proposal expiry. `M/SetupSession:1527–1543`
   constructs a decline from the current offer and re-enters apply on reaction
   expiry. `L/BrowserV2Adapter:102–113` publishes the resulting changes.
   Timer threads never advance Steps. Queue wait and asynchronous socket
   writes are outside worker execution. A blocked task still delays all matches.

**Failure and shutdown.** The worker also submits immutable match IDs to
the safety journal around each task (`L/BrowserMatchTransport:209–217`,
`M/SetupApplication:141`). A separate writer can coalesce these snapshots.
They support a temporary block on automatic reload after a matching heap
dump. They cannot establish whether an action committed
(`M/MatchSafetyJournal:62–78,81–105,112–134`, `M/SetupApplication:235,617`).
A normal return or runtime exception clears the task marker. An escaping
fatal error leaves it for diagnosis and halts the process without draining.
Orderly shutdown stops Jetty, requests a worker drain and closes JDBC and
the journal only once the worker stops (`S/net/ServerCommunication:45–46,77–115`,
`S/FantasyFootballServer:120–136`). Preserve that order if scheduling
and native recording are separated.

## From a saved team to a playable match

[ADR 0009](../adr/0009-account-owned-match-ready-teams.md) still fits. Keep
one server validation owner and freeze accepted facts independently of the
account's editable document. Separate the roles inside that decision.

| Handoff | Checks, mutation and remaining gap |
| --- | --- |
| Catalog → draft | `L/BrowserV2Adapter:569–577` handles catalog and version-2 validation. `L/BrowserTeamJson:70–100` decodes choices and calls `T/bb2025/TeamValidation:17–31,67–100`. The server recomputes eligibility, points, resources and price. Browser guidance cannot accept a team. |
| Competition → validation | `T/bb2025/RosterCatalog:24–33,44–48,106` supplies BB2025, human/orc eligibility, `exhibition-1150`, 1,150,000 budget, 11–16 players, eight points, two secondary and four copies per elite skill. Primary/secondary cost 1/2 points. Validation also embeds literal player bounds. The roster's league label does not resolve competition policy. There is no independently supplied league configuration on this path. |
| Draft → account | `L/BrowserSavedTeamJson:50–69` passes the authenticated account to create, update and import. `T/SavedTeamService:44–59,73–110,122–134` evaluates again, rejects unavailable/stale versions and invalid choices, and re-evaluates a loaded document. `T/JdbcSavedTeamRepository:28,80,98` scopes reads and writes to the owner and guards replacements and deletion by version. |
| Account → selection | V2 create and join go to `M/V2PreparationService` via `L/BrowserV2Adapter:554–569`. `M/V2PreparationService:173–191,248–275,300–306,355` checks request identity or retry, invitation and seat where applicable, then loads once per new selection. It verifies owner, expected document version, current status and valid priced evaluation. Join checks ruleset, catalog and preset identity/version and compatible naming. Account membership stays separate from the home/away owner in the match. Computer creation freezes both selections and clones the away identity (`M/V2PreparationService:222–243`). |
| Selection → durable preparation | `M/FrozenTeam:28–40,68–106,122–131` copies choices, player names, numbers, resolved stats and parameters, resources, colors and formations. It uses catalog version for preset version and adds a literal validation policy to browser catalog JSON. `M/V2PreparationService:334–340` encodes and checks the document before insert/versioned update. Preparation commits document, membership, invitation change and retry metadata together. Selection uses a separate immutable read of the requested version (`T/JdbcSavedTeamRepository:26–31`). Later edits cannot substitute new players. |
| Preparation → activation | `L/BrowserV2Adapter:564–567` routes activate to `M/SetupApplication:178–204`. It admits storage and reuses an existing unpublished seed or reserves space, builds revision zero, commits it and releases the session. Only then do `M/MatchJson:49` and `M/MatchService:91–108` publish the activated preparation by version check. This is a two-stage handoff. An interrupted seed can be retried before play. `Test/match/CompactMatchStoreTest:212,1293` characterizes the visibility boundary. |
| Frozen facts → native game | `M/SetupSession:142–173` installs per-match dice, BB2025 options, rules, handlers and teams. `M/FrozenTeamEngineConverter:26–56,68–76,95–104,128–131` uses frozen stats and resource definitions, resolves skills through current definitions and factories, checks known parameter values and adds captain skills. The live saved team is never reread here. The executable rules, option defaults and skill mapping are still build inputs. `Test/match/FrozenTeamEngineConverterTest:46–88` covers conversion and independence. |

**Implication for [#789][implicit] and [#791][persistence].** Resolve ruleset,
mode and competition inputs together on the server, reject unsupported
combinations, and bind the validated definitions to the match. Test changing
league eligibility, budget and skill limits between save and resume. An existing
match must keep its offers, limits and positions while a new selection sees
the changes. The current frozen roster alone cannot demonstrate that property.
The choice of storing values or immutable version references remains open.

## Representative decisions

These traces share the worker entry above and the commit and publication
paths below. A browser decision can issue several commands and a Step can
pause across several decisions. Neither count defines a record boundary.

### Setup placement and confirmation

- `M/SetupSession:165–173` starts the selected generator.
  `S/step/generator/bb2025/StartGame:18–28` builds the opening sequence.
  `S/step/generator/Sequence:31–40` asks the session's Step factory to
  materialize each ID, label and parameter set. `S/step/StepFactory:44–67`
  constructs and initializes the registered Step or raises a Step exception
  for a missing registration. After purchases,
  `S/step/bb2025/start/StepBuyInducements:592–612` pushes Kickoff and
  the preceding inducement work. `S/step/generator/bb2025/Kickoff:27–40`
  orders coin and receive choices, initialization and the two setup Steps.
  `M/SetupSession:952–959` validates a prompt ID and translates each choice.
- `M/SetupApplication:274–324` checks lifecycle, fingerprints non-reads,
  checks a prior receipt, reserves capacity, loads the session and performs
  due maintenance. A due reaction can commit first and return a stale revision
  with publication. Even a staged operation can encounter a storage check.
- `M/SetupSession:851–874` checks in-memory deduplication, suspension,
  revision and actor. `M/SetupStaging:60–106,198–213` owns the selection,
  adjustment limit, request identities and message sequence. A placement or
  formation uses `M/StagedPlacements:24–61` to temporarily apply positions to
  the real field under quiet updates, capture the differences and restore in
  `finally`. Live projection also borrows that field. Treat it as worker-only,
  even though projection leaves the base unchanged.
- `M/SetupApplication:320,381–384` returns the staged result. Only a new
  accepted change yields a placement for peers. `L/BrowserV2Adapter:521–524`
  replies to the actor separately, then fans out the frame (D1).
  `B/v2-client.ts:670–678` applies the overlay. No record, receipt or revision
  is appended. Loss of the resident overlay before confirmation loses those
  positions by design.
- Confirm runs staged setup validation (`M/SetupSession:969–973,1102–1106`,
  `M/SetupStaging:133–137`, `S/mechanic/bb2025/SetupMechanic:26–34`).
  Illegal setup returns errors without committing.
  On success `M/SetupSession:988,1014–1028` finishes staging and dispatches
  `ClientCommandEndTurn(SETUP)`. `M/SetupStaging:198–205` installs the
  positions and clears the stage. `S/step/bb2025/kickoff/StepSetup:61–97`
  checks the setup mechanic, switches sides or advances. Only confirmation
  records the resulting positions. See `Test/match/CompactMatchStoreTest:499`.
  Kick-off selection also has staged actions. Do not generalize this to
  Charge movement or assume that a forced-confirm helper schedules itself
  ([ADR 0008 limits](../adr/0008-staged-placements.md#consequences-and-known-gaps)).

### Movement, Tentacles and dodge

1. **Offer and selection.** `M/SetupSession:1275–1288,1374–1397,1494–1508`
   reads the public actor, adds choices only for the acting role and tries
   reactions, kick-off, prompts and ordinary actions in order.
   The public decision reader is a mixed responsibility (J1).
   `M/PublicMatchDecision:44–62` infers the actor from native state and
   dialogs. `M/SetupSession:680–684,867–873,1487` uses this same value for
   inactivity, input checks and stage transition eligibility. A display-only
   change to who appears to choose receive could reject the correct coach.
   Derive that fact once in the selected rules session for both consumers.
   `M/CoreTurnActions:76–94` builds oriented commands. The caller sends a
   revision-bound action ID. `M/SetupSession:919–929,1086–1094` enumerates
   again and checks the role. `M/PlayerActivation:33–58,89–111` can finish
   an old activation before a new declaration. The session retains pending
   activation and route state and may issue follow-up commands
   (`M/SetupSession:1017–1029,1950–1998,2021–2046`).
2. **Native dispatch.** `S/GameState:237–245` forwards `ReceivedCommand`
   to `S/StepExecutor:89–173,193–220`. The executor dispatches to the current Step,
   handles repeats and jumps, pops and starts subsequent Steps and observes
   each start. Optional policy can supply automatic answers with a 128
   iteration guard. Before player commands and due reactions,
   `M/SetupApplication:48–61,422–426` refreshes both sides' preferences via
   `S/skilluse/SkillUsePreferenceService:14–19`. A pending input returns
   control to the session.
   `S/step/StepStack:35–50,75–93` preserves list order on push and propagates
   parameters to queued Steps.
3. **Build the move.** From selection, `S/step/bb2025/shared/StepInitSelecting:144,247–255`
   accepts a declaration or validates a move. `S/step/bb2025/shared/StepEndSelecting:298,380–401`
   selects the Move generator. `S/step/generator/bb2025/Move:17–79` orders
   movement, rush, Tentacles, jump, dodge, Diving Tackle retry, fall and
   cleanup branches. A move already in that sequence is validated at
   `S/step/bb2025/move/StepInitMoving:166–180`.
   `S/step/bb2025/move/StepMove:114–135` moves player and ball, updates
   rushing and publishes square entry. The final position can still change.
4. **Hook and pause.** `S/util/UtilSkillBehaviours:18–41` binds discovered
   behavior to skills. `S/step/bb2025/move/StepTentacles:76–123` supplies
   Step-local state to `S/GameState:513–541`, which dispatches registered
   modifiers. `S/skillbehaviour/bb2025/TentaclesBehaviour:45–79,82–131`
   can open a player-choice dialog. `M/ReactiveDecision:60–68` describes it.
   `M/ReactiveSkillActions:53–84` builds choose/decline commands. A manual
   answer returns through `M/SetupSession:1021` to the waiting Step.
   The behavior rolls through the match roller, reports the result and on a
   hold moves the player and ball back, publishes skip/end-action parameters
   and advances. The handler owns those rule mutations.
5. **Different mechanism on the next branch.** If movement continues and a
   dodge is required, `S/step/bb2025/move/StepMoveDodge:255–256,332–336,434–435,562–577`
   looks up agility and roll mechanics, rolls, reports and can offer a reroll.
   `C/mechanics/bb2025/AgilityMechanic:34–40` computes the target.
   `S/DiceRoller:44–54` uses the installed recovery stream when present.
   `M/ReactiveDecision:52–55` tests the concrete Step for the pre-Diving
   Tackle warning. Replacing only the skill handler would miss this path.
   See `Test/match/ReactiveSkillDecisionTest:73–88` and
   `Test/match/OnTheBallMovementTest:129` for focused fixtures. They do not
   prove all combinations or every catalog's reachability.

### Turn end and observable boundaries

- For an ordinary end turn at selection, `M/CoreTurnActions:76` creates the
  command. Under `S/step/bb2025`, `shared/StepInitSelecting:372–377` and
  `shared/StepEndSelecting:247–252` propagate the end to
  `S/step/generator/bb2025/EndPlayerAction:23–45`. Its feeding cleanup
  ends at `shared/StepEndFeeding:92–118`. Regular play pushes end-of-turn
  inducement sequences and Pick-me-up. `S/step/generator/common/Inducement:37`
  reaches `inducements/StepEndInducement:97–133`, which selects the next
  sequence. `S/step/generator/bb2025/EndTurn:22–33` orders the remaining
  checks and `END_TURN`.
- `S/step/bb2025/StepEndTurn:315–365,375–437,508,564–572,595–601` owns
  score, side, turn counters and the next sequence. On a touchdown it applies
  the score and reports the boundary before it can pause for Star of the Show.
  A resumed Step must not score twice. The application defers some clock and
  drive accounting across that pause (`M/SetupSession:1033–1043,1057–1066`).
- `S/GameState:55–74` has two capability flags and twelve observation hooks.
  `M/SetupSession:176–223` overrides both sets. Step start, weather, kickoff,
  turnover cause, turn/drive/half transitions, playable turn, finish and
  model sync feed phases, announcements and block presentation. The callbacks
  can force capture before a side switch (`M/MatchAnnouncementPresentation:163–177`).
  This crosses the apparent read-only boundary. The normal caller is
  `S/StepExecutor:151`. If synchronization is enabled,
  `S/util/UtilServerGame:49–74` resets the Step result, synchronizes clocks
  and drains changes (`S/GameState:165–168`). `S/util/UtilServerTimer:29–44`
  can set timeout eligibility when configured. No changed match result was
  demonstrated here. Even a silent boundary can emit an empty sync.
  `S/net/ServerCommunication:120,142–148` assigns the command number,
  notifies observers and appends to the in-memory `S/GameLog:31–35`.
  Socket delivery follows commit.
  Preserve the ordering in [ADR 0007](../adr/0007-server-owned-turn-sequence-presentation.md)
  when splitting capture from decoration.

## Capture, acceptance and recovery

1. `M/SetupSession:1056–1076,1619–1648` advances the decision revision
   and prepares a capture. `M/NativeOutcomeCapture:17–42` selects numbered
   model syncs past the cursor, orders them, rejects duplicate numbers and
   adds roll details. The session builds a board with offers disabled,
   decorates public outcomes and finishes phase markers. `M/Format4Records:18–26,62–84`
   projects recorded facts against the previous committed baseline and encodes
   the record and any due keyframe. The next baseline is pending. Even an
   `ACCEPTED` reply built here is still private to the call.
2. `M/SetupApplication:291–332` checks receipts before new execution,
   reserves storage (`M/CompactMatchStore:44–59`), then pairs the result
   with an actor/request/fingerprint receipt. `M/CompactMatchStore:70–96`
   reads the chat watermark and requests a bounded candidate snapshot from
   the session. The write checks generation, prior revision and terminal
   state, changes the snapshot and summary, inserts any record/keyframe and
   receipt, and seals completion where required in one transaction
   (`M/CompactMatchStore:119–178`). A refusal to reserve stops the action before native work.
   The live supplier budgets one maximum in-flight write
   (`M/SetupApplication:144–150`, `M/CompactMatchStore:26,44–59`).
   Physical disk capacity and eventual database success remain separate risks.
3. On durability `M/SetupSession:431–455` discards captured commands and
   promotes the baseline and recent changes. `M/SetupApplication:208–231`
   installs the resident session and next generation. The explicit
   `HandleOutcome` separates response, publish flag and staged frame
   (`M/SetupApplication:71–89,320–332,381–384`). Save/resume uses the same write path but
   changes proposal, suspension or clock status without a gameplay record
   (`M/SetupSession:707–740`). Storage generation can advance at a fixed revision.
4. On failure the session must be discarded. A known failed write returns
   `PERSISTENCE_FAILED`. A conflict or possibly committed write schedules
   reconciliation, the latter returning `MATCH_OUTCOME_UNKNOWN`. A conflict
   can also resolve immediately by receipt. `M/SetupApplication:333–344,395–404,434–465`
   reloads the winning state. `M/CompactMatchStore:341–354` takes the row
   lock with a bounded wait. A probe that times out must defer again.
   A matching retried request returns its stored
   code and accepted revision alongside a current view without another action
   or ordinary broadcast. A different fingerprint is rejected. A later
   successful probe can publish the reconciled state even at full time.
   `Test/match/CompactMatchStoreTest:531–549,552–587` exercises a cold
   retry and a held concession transaction. Commit and rollback both
   require repair. The expected peer revisions differ and a revoked viewer
   gets no board. Never infer rollback from a lost response.
5. Cold load verifies checksum, history boundary and up to 32 newest records
   (`M/CompactMatchStore:355–382,392–396`). `M/SetupApplication:234–256`
   admits and installs a compatible session. `M/SetupSession:232–244,301–327,361`
   restores native state, dice, phases and pending policy through the restore
   path without replaying commands. Incompatible retained matches have a
   separate limited route (`M/SetupApplication:283–288,347–352`). Public
   transcript and replay reads use recorded pages (`L/BrowserV2Adapter:379–408`,
   `M/SetupApplication:835–849`). `M/CompactMatchHistory:34–64` reads a
   keyframe and pages of at most eight records. Deep format and upgrade evidence belongs
   to [#791][persistence].

## Live publication

**Keep [ADR 0001](../adr/0001-active-match-publication.md) ownership.**
Membership, public history access, connection capabilities and live enrollment
are distinct. The publisher can enforce recipient policy consistently because
it knows which socket and enrollment remain current. The scope of that policy
for staged frames remains open (D1).

| Handoff | Evidence and failure behavior |
| --- | --- |
| Enter or leave | An accepted coach request enrolls the original credential (`L/BrowserV2Adapter:513–520`). Accepted computer setup enrolls the service (`L/BrowserV2Adapter:659–675`). Watch requires negotiated changes, refreshed spectator scope and an active match (`L/BrowserV2Adapter:370–377`, `M/V2MatchAccess:89–98`). `L/ActiveMatchPublisher:81–121,124–159` builds the spectator view, enrolls and rechecks before sending. A connection has one current viewer. Disconnection, replacement, observed provider rejection, role denial or return to preparation can remove it (`L/BrowserV2Adapter:171–179,582–585,794–815`). |
| Separate actor and peers | `L/BrowserV2Adapter:526–545` handles correlated load/status, acknowledgement and failure separately, then uses the explicit publication flag. A fresh grant and matching role admit the coach change. If that grant fails after commit, `L/ActiveMatchPublisher:216–233` can send a receipt without the board. `L/ActiveMatchPublisher:499–511` excludes the source, other matches and already served terminal viewers. Preparation notifications remain a separate subscription (`L/BrowserV2Adapter:752–777`). |
| Authorize or defer | `L/PublicationDelivery:55–79,118–128,154–190` filters current enrollments, batches targets and handles recipient failures independently. `M/V2MatchAccess:34–62` and `M/JdbcV2PublicationAuthorization:19–44,61–94` resolve active account and identity, scope, registered match or player role and computer membership in one local query for at most 16. The grant slot and token expiry are rechecked at send. No per-viewer provider call. Failed reads grant nothing. Deferred work reauthorizes, and replacement does not replenish the retry allowance. Staged frames currently skip that query (D1). |
| Project and queue | `L/LiveMatchTranscript:40–90` gets the public change via `M/SetupApplication:853–863`. Spectators get public facts with empty actions and no prompt (`M/PublicMatchView:11–47`). A coach's live role view comes from `M/SetupApplication:672–691`. `L/ActiveMatchPublisher:236–251,347–437` queues an optional record before a mandatory private offer, omitting an oversized patch. Spectators receive shared change frames. Computers can receive a complete authenticated view, including a load fallback. Abandonment can retain separate side views. Chat excludes computers (`L/ActiveMatchPublisher:314–332,499–505`). |
| Write or repair | `L/BrowserMatchSocket:106–128,173–176` and `L/BrowserMatchDelivery:115–139,214–255,280–282` hand bounded writes to asynchronous callbacks. Ordinary capacity is 64 messages / 2 MiB, with separate large-page admission. A stalled consumer can be closed. `L/PublicationDelivery:18–21,118–149` limits pending work and switches to delayed notices after three counted deferrals. Discards can schedule repair (`L/ActiveMatchPublisher:483–496`). `B/v2-client.ts:682–695,745–759,775–785,800–839` handles delays, gaps, a bare receipt and missing offer bases by requesting repair. `M/SetupApplication:873–877` and `L/ActiveMatchPublisher:182–197` use the bounded tail or a snapshot. No delivery failure reverses the commit. |
| End live access | `L/ActiveMatchPublisher:365–410` marks the terminal revision, removes served peer coaches/computers and marks served spectators so broadcasts stop. A spectator needing terminal repair can still use `L/ActiveMatchPublisher:52–80,104–121` with renewed registered-match transcript access. This does not open participant results. `Test/match/CompactMatchStoreTest:863–867,1303` covers terminal repair/revocation and recorded reads. |

`Test/local/PublicationAuthorizationTest:50–87,115–127` and
`Test/local/PublicationDeliveryTest:26–87` distinguish denial, expiry,
read failure and budget deferral. The [coach change evidence](compact-coach-changes-outcome.md)
and [spectator evidence](spectator-match-changes-outcome.md) complement those
tests. A source trace alone cannot establish delivery under a real commit
timeout or a sustained outage.

## Inherited infrastructure

This is a disposition of the inherited mechanisms encountered on these paths
and their replacements. Names and package ancestry alone cannot establish
dead code. The negative checks below cover tracked Java and resource references
in this checkout, with no guarantee about external consumers or reflective use.

| Disposition | Evidence, consequence and exit condition |
| --- | --- |
| Retain | `S/StepExecutor:89–173`, `S/step/StepStack:35–93` and the sequence/skill protocol carry paused decisions and ordered parameters. Keep typed native commands, model changes and the numbered log used by `M/NativeOutcomeCapture:17–42`. Removing `net.*` wholesale would break both dispatch and capture. |
| Refactor | `S/step/bb2025/StepEndTurn:315–437,595–601` and `S/step/bb2025/kickoff/StepApplyKickoffResult:180–232,356–381` mix parameter handling, input and multi-branch progression. Characterize individual transitions and restore points before extracting them. Preserve the distinction between hooks that mutate and observers that record. See [#786][coverage] and [#787][compare]. |
| Refactor | Separate worker scheduling from native recording (`S/net/ServerCommunication:55–92,120–148`). Separate session rules dispatch, offer construction and storage callbacks (J1, J4, J5). Retain server authority, order and failure semantics. |
| Replace | Replace the two uses of the V2 team codec in durable paths (J2) and the transport deadline dependency (J3) with narrow contracts. Keep frozen field meanings and the same absolute budget. Neither replacement calls for a new runtime. |
| Remove after reference check · [#511](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/511) | `S/util/rng/EntropyServer:85–94,155–159` waits while holding a separate monitor and accepts sockets. `S/util/rng/NetworkEntropySource:19–46` resolves and probes endpoints. No construction or registration was found. Only those types reference `C/util/rng/EntropySource:7`. Remove both and the orphaned interface together after checking downstream use. The [concurrency audit, L1](../reviews/2026-11-09-concurrency-audit.md) identifies a dormant hazard. It reports no live stall here. |
| Retain and isolate | `S/util/rng/Fortuna:35–40,101` still allocates `EntropyPool`. `S/FantasyFootballServer:77` constructs Fortuna and `S/DiceRoller:44–54` has a fallback alongside the per-match `M/RecoveryDice:12–22` stream. Keep recovery state separate. Audit mutable ownership and `C/util/ScannerSingleton:7–19` discovery before ever revisiting concurrency. |
| Investigate further | `C/net/GameCoach:7`, `C/net/SocketChangeRequest:5` and `C/net/INetCommandHandler:3` have no other Java references in the search. Verify consumers before deletion. `S/GameLog:110–121` still names `NetCommandFactory` for JSON reads, so runtime inactivity cannot be inferred from the retired socket protocol. |
| Investigate further | `M/MatchService:41–86,127–136` and `M/V2PreparationService:173–191,248–275,300–306` duplicate create/join and freeze checks. V2 selects the latter. `M/MatchJson:40–53` still exposes the former and V2 uses load/activation. Check fixtures and callers before retiring a branch. Share the selection contract while preserving distinct account, invitation and role semantics. |

### Java modernization backlog

Rechecked every item in the [#383](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/383)
[candidate inventory](java-modernization-inventory.md). All seven patterns
remain. None is a prerequisite for separation or authorizes a syntax sweep.

| Candidate today | Judgment and required characterization |
| --- | --- |
| `C/factory/CatchModifierFactory:28–34`, `C/factory/DodgeModifierFactory:103–109` | **Refactor** guarded casts locally with pattern binding. Keep empty results for unrelated modifiers and registration order. `ffb-common/src/test/java/com/fumbbl/ffb/factory/DodgeModifierFactoryTest.java:36` tests adjacent behavior. Add focused Catch cases. |
| `C/Direction:27–43` | **Refactor** the transform to an exhaustive switch expression after testing every mirror pair, unchanged north/south and double transformation. No dedicated Direction test located. |
| `game-service/src/main/java/com/fumbbl/gameservice/InvitationStore.java:47–50,88–94,107–110,127` | **Refactor separately** if touched. The private four-field carrier can be a record. Preserve the nullable claimant and `Long.MAX_VALUE` expiry sentinel. Check claim, reconnect, expiry and reissue with `game-service/src/test/java/com/fumbbl/gameservice/InvitationStoreTest.java:20–40`. This service is outside the reactor graph. |
| `M/JdbcMatchRepository:42–55`, `M/JdbcMatchMembershipRepository:35–45` | **Retain** short and dynamically assembled SQL for now. Text blocks alone do little for dynamic column selection. For longer statements preserve whitespace, binds, locks and MariaDB semantics. Check `Test/match/JdbcMatchRepositoryTest:24,81` and `Test/match/JdbcMatchMembershipRepositoryTest:35–55` plus real database paths. |
| `C/PlayerChoiceMode:49–151,154–255,258–360` | **Refactor later** to direct string mappings after exhaustive enum, count interpolation and empty-default fixtures. `M/ReactiveDecision:64` exposes header text. No dedicated test located. |
| `C/DiceDecoration:44–49`, `C/MoveSquare:54–59`, `C/PushbackSquare:82–87`, `C/TrackNumber:36–41` | **Retain** coordinate-only equality and mutable JSON initialization. Pattern binding is optional on touch. Records would change equality. First test nulls, subclasses, hash agreement, differing non-coordinate fields and JSON round trips. No dedicated equality suite located. |
| `ffb-tools/src/main/java/com/fumbbl/ffb/tools/UtilFile.java:24–41` | **Investigate further**. Default-charset readers and writers remain. Establish supported property encodings before changing behavior. Characterize Unicode, comments, sorting, line endings and failed in-place writes. No dedicated UtilFile test located. |

## Decisions to take to #792

- **Refine [ADR 0013](../adr/0013-application-seams.md#decision) even where
  implemented faithfully.** Its conceptual two-way application/engine arrow
  and single projector assume the existing engine behind the application can
  supply all decision semantics. The [map now requires](game-engine-review-adr.md#match-configuration-ownership)
  independently selectable mode, edition and competition inputs. Format 4
  also makes the shared public projection a pre-commit input while private
  offers remain live (`M/SetupSession:1275–1288,1623–1644`,
  [ADR 0014](../adr/0014-match-state-records-and-live-sync.md#public-view-and-coach-offers)).
  Keeping the broad seam minimizes immediate churn but leaves J1 and J4 and
  cannot enforce registration-only changes. Specify a selected rules session,
  application-owned ports, ordered settlement facts, a recorded projection
  and a separate private offer. This costs adapters and comparison fixtures
  but makes dependency direction and disclosure independently testable.
- **Extend the inputs to [ADR 0009](../adr/0009-account-owned-match-ready-teams.md).**
  Its shared server catalog works for one preset. A versioned roster alone
  no longer identifies all competition constraints once a league can change
  them. Keeping only the catalog version conflates policy and roster evolution
  (`M/FrozenTeam:28–40`). Bind a resolved configuration to the match and
  validate entry against it, accepting the version and restore work in
  [#791][persistence]. Keep ownership and independent selection checks.
- **Reconcile ADR 0008 with ADRs 0001 and 0005.** The zero-read rule assumes
  a live grant plus expiry suffices between durable updates. For ordinary
  state pushes, [ADR 0005](../adr/0005-bounded-provider-revalidation.md#pushes)
  now relies on local checks to enforce suspension and scope removal.
  D1 shows that the worker has no fresh evidence of database-only changes.
  Keeping zero reads would require either accepting stale access explicitly
  or proving that all revocations invalidate enrollment in order before the
  next send. A single batch reuses the existing grant path and catches
  revocations visible at query time. It costs one extra local read per staged
  broadcast with recipients. Revocation after the check cannot recall a
  queued frame. Prefer that narrow amendment, retain the ban on provider calls,
  and check whole-request occupancy under ADR 0006 with [#793][performance].
  Keep placement transience and best-effort repair.
- **Keep publication and execution ownership.** Preserve server phase order,
  V2 versioning and atomic format-4 acceptance. Nothing here justifies
  parallel mutation, a Java replacement or changing pitch rendering.
- **Leave sequencing to #792.** The staged access decision is independent of
  J1–J6. Characterize the traced paths before moving them. Isolate deadline
  and team contracts, rule dispatch, observation and the write boundary one
  at a time. Run the [two proposed
  proofs](game-engine-review-adr.md#two-proofs-for-the-implementation-backlog)
  against the result. Hardening alone detects new edges but leaves existing
  coupling. Selective replacement can remove it incrementally. A rewrite
  would have to re-establish every pause, receipt, publication and recovery
  invariant at once. This review provides no measured reason for that cost.

No performance measurements were taken. The [local soak](../reviews/2026-12-15-integrated-format4-soak.md)
has limited scope. Any cost attributed to a seam here is unmeasured.
Use [#793][performance] before making a performance decision. This review
does not repeat the rules inventories, prove complete reachability or
establish cross-build compatibility.

[coverage]: https://github.com/the-grognard-codes/moles-under-the-pitch/issues/786
[compare]: https://github.com/the-grognard-codes/moles-under-the-pitch/issues/787
[explicit]: https://github.com/the-grognard-codes/moles-under-the-pitch/issues/788
[implicit]: https://github.com/the-grognard-codes/moles-under-the-pitch/issues/789
[persistence]: https://github.com/the-grognard-codes/moles-under-the-pitch/issues/791
[performance]: https://github.com/the-grognard-codes/moles-under-the-pitch/issues/793
