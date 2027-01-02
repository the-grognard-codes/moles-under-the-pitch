# Architecture map for reviewers

A one-page orientation for agents reviewing or planning work. It names where
things live and which invariants a change must keep. Commands, setup and module
purposes live in [Readme.md](../../Readme.md); vocabulary lives in
[CONTEXT.md](../../CONTEXT.md). Update this map when a seam it names moves.

## Foundations

- [ADR 0010](../adr/0010-java-backend.md) retains the Java rules engine. Java 21 is the sole build and runtime baseline.
- [ADR 0011](../adr/0011-browser-stack.md) selects TypeScript, React and Vite, with DOM/SVG for the pitch described in [ADR 0003](../adr/0003-coach-oriented-angled-pitch.md). It also selects three.js for the planned 3D view, which is not in the client yet.
- [ADR 0012](../adr/0012-versioned-browser-protocol.md) defines the versioned JSON/WebSocket boundary. V2 is the sole browser runtime.
- [ADR 0013](../adr/0013-application-seams.md) defines application services, engine contracts, public projections, private offers and adapters.
- [ADR 0015](../adr/0015-engine-separation.md) sets the engine separation strategy. The path below describes the current code. [Roadmap stage 1](../roadmap.md#1-engine-separation-550) tracks the work to enforce the new boundaries.

Each ADR's body states the current decision. Its history is under `Changes` at the bottom.

The [long-term hosting and operating-cost decision](../../.notes/overhaul-analysis/04-technology-and-decisions.md#adr-005-hosting-and-operating-cost) remains deferred. The [deployment guide](../../deployment/README.md) documents current Firebase Hosting and the separate game-server deployment.

## Request path for a live match

```text
browser-client/src/play-entry.tsx            product entry (React, DOM/SVG pitch)
  └ v2-client.ts, *-protocol.ts               V2 message encode/decode per feature
      │  WebSocket /browser/v2
ffb-server/.../server/local/
  BrowserMatchServlet, BrowserMatchSocket     transport, connection lifecycle
  BrowserV2Adapter                            V2 sessions, enrollment and live delivery
  BrowserMatchCommands                        V2 request decoding and reply envelopes
ffb-server/.../server/startup/
  EngineStartup, Bb2025Inventory              validate and seal versioned registrations
ffb-teams/.../server/team/
  TeamCatalogs, TeamEvaluation               resolve the draft's ruleset and version before pricing
  Competition, TeamEntry, MatchTeam         validate entry and freeze independent team facts
  SavedTeamService, SavedTeamJson            owner access, revision checks and saved formats 1–4
ffb-teams-bb2025/.../server/team/bb2025/
  RosterCatalog, TeamValidation              roster facts, costs and legality behind Teams interfaces
  TeamDraftJson, FrozenCatalogJson           draft choices and frozen catalog facts
ffb-server/.../server/team/
  JdbcSavedTeamRepository                    local and account storage
ffb-server/.../server/match/
  MatchRequests, V2MatchAccess                application dispatch, local authorization and membership
  MatchJson, PreparationData                 private preparation envelope and shared document fields
  MatchAdmission, MatchConfiguration         resolve terms once and authorize each team selection
  MatchService, V2PreparationService          durable preparation (no engine)
  MatchRulesResolver, MatchPresentation      bind frozen identities to a session and presenters
  SetupSession                                actor, revision, deadline, staging and commit checks
  *Presentation / *Projection                 read-only views sent to browsers
  CompactMatchWrite, CompactMatchStore        format-4 snapshot, record, receipt and keyframe writes
  MatchCatchupTail, CompactMatchHistory       recent live changes and paged durable history
  Jdbc*Repository                             persistence
ffb-match-worker/.../server/match/            application deadline, timing, preparation commands and history queries
  MatchRecordHistory                         public records, keyframes and turn stops
  worker/MatchPhases, worker/MatchTurnIndex  record settled boundaries, resume the cursor and index turn starts
ffb-server/.../server/
  engine/RulesSession                         bind native factories, decisions and phase rules per match
  engine/DecisionRules                        pending actor, legal options and single-use dispatch
  engine/bb2025/Bb2025Decisions, *Actions     native offers, reactions and ordered continuations
  engine/PhaseRules, engine/bb2025/Bb2025Phases  map settled native observations to ADR 0007 phases
  GameState, StepExecutor                     native engine state and step stack
  step/ (+ step/bb2025/…)                     Step classes: one rules unit each
  step/generator/bb2025/                      SequenceGenerator builders that
                                              push Step sequences for an action
  skillbehaviour/bb2025, mechanic/bb2025      skill and rules mechanics
ffb-common/                                   shared models (FieldModel, enums,
                                              factories) used by server and recovery
```

Other components: `computer-player/` is a browser-protocol opponent;
`game-service/` is a standalone Jetty session service with its own README;
`site/` is the public site and `site/updates.json`; `assets/game/` holds
canonical art synced into the browser by `npm run assets:sync`.

## Invariants to check in review

- **One match configuration.** Under [ADR 0015’s ownership model](../adr/0015-engine-separation.md#match-configuration-ownership),
  the match application freezes settings and versioned identities at creation.
  Joining, activation, execution, offers, presentation and recovery must use
  that selection even after a league edit. Teams validates drafts and saved
  teams against their own catalog and checks competition eligibility at entry
  ([ADR 0009](../adr/0009-account-owned-match-ready-teams.md)).
- **Enforce the [allowed dependencies](../adr/0015-engine-separation.md#ownership-and-allowed-dependencies).**
  Only startup wires concrete implementations across areas. The selected
  rules session supplies decisions, phase mappings and staging declarations.
  Keep the recorded projection separate from private offers. Reject new
  dependencies even when another exemption disappears. The [baseline and
  behavioral tests](../adr/0015-engine-separation.md#delivery-order) must
  precede production restructuring, including module extraction.

- **The server owns turn boundaries.** The server records a settled touchdown
  or turnover before raising dependent cleanup decisions. Live clients present
  the splash before those decisions, independently of engine progression.
  [ADR 0007](../adr/0007-server-owned-turn-sequence-presentation.md) defines
  the markers and the remaining presentation work. They are stored in match
  records, in format 4 ([ADR 0014](../adr/0014-match-state-records-and-live-sync.md)).

- **Server is authoritative.** Browser input selects among server-offered
  decisions. Presentation and projection code observes state and never decides
  or changes native rules (see the `GameState` observer comments).
- **One engine worker, bounded dependencies.** Preserve worker ownership, the
  2,000 ms whole-request ceiling, and the narrow local-logging allowance
  ([ADR 0006](../adr/0006-single-engine-worker.md)). `ServerCommunication`
  enters `WorkerTask` after dequeue. Browser handlers attach diagnostics and
  reuse its deadline through cleanup. [Worker deadline evidence](../specs/engine-worker-deadline-outcome.md)
- **Authorize every inbound decision.** The application refreshes local
  permissions and resolves membership before executing or replaying a
  request, including staged placements. The connection supplies the
  authenticated identity. The player role and private receipt account
  stay separate. [V2 request evidence](../specs/engine-v2-requests-outcome.md)
- **One durable boundary per action.** One transaction commits an action, its
  outcomes and the new match state together, and the action is accepted and
  published only after it. Exact retries return the recorded outcome and append
  nothing; storage admission rejects an action before native execution when it
  cannot reserve room. Staged placements (setup and kick-off-event positioning)
  have no durable boundary; only their confirming action does
  ([ADR 0014](../adr/0014-match-state-records-and-live-sync.md),
  [ADR 0008](../adr/0008-staged-placements.md)).
- **Marker 14 uses format 4 for every match.** The live runtime reads compact
  snapshots, records, receipts and chat. The marker-13 cutover cleared existing
  matches on dev-local. Marker 14 removes the empty legacy recovery tables.
  Rollback pairs the older build with its backup. [Migration runbook](../operations/recovery-journal-schema.md#marker-14-and-legacy-recovery-retirement)
- **Recovery never reruns game commands.** It restores through the native restore
  path and does not rerun commands, dice, clocks or optional-skill decisions. The server rebuilds a match from its compact snapshot after checking its
  newest 32 records
  ([ADR 0014](../adr/0014-match-state-records-and-live-sync.md)).
- **Preserve stored data.** Keep formats versioned and readable across
  builds unless an ADR retires them. Preserve accounts, saved teams and
  their catalogs, unrelated data and same-build recovery, retries, reconnect
  and replay. The [development exception](../adr/0014-match-state-records-and-live-sync.md#formats-and-compatibility)
  permits only a separately approved incompatible match transition with
  tested backup and paired rollback. It ends on entry to the
  [pre-release gate](../roadmap.md#before-public-release-match-compatibility-and-recovery).
  Failed restore never authorizes deletion.
- **BB2025 only in production.** Keep edition rules in `bb2025` packages
  and shared infrastructure in `common`. Reject test definitions and
  unsupported ruleset or mode combinations in production.
- **Identity and scope are server-owned.** Check expiry on every operation.
  Refresh local account, identity, scopes and applicable membership on
  requests and state pushes, including staged requests and reconnects.
  Only standalone [staged placement frames](../adr/0015-engine-separation.md#staged-placements-and-revoked-access)
  use enrollment, expiry and worker budget without a local refresh.
  Locally revoked viewers may receive transient positions and selections
  until removal or expiry. Firebase checks revocation at connection and
  token renewal ([ADR 0005](../adr/0005-bounded-provider-revalidation.md)).
- **Accepted ADRs stand.** Flag a conflict with any file in `docs/adr/` rather
  than letting the change override it silently.

## Hotspots

Large files where changes deserve extra scrutiny:
`server/match/SetupSession.java`, `server/match/MatchJson.java`,
`server/step/bb2025/StepEndTurn.java`,
`server/step/bb2025/kickoff/StepApplyKickoffResult.java`,
`ffb-common/.../model/FieldModel.java`, `browser-client/src/GameView.tsx`.
Files named `generated-*.ts` are build output from `assets/game/scripts`; review
the generator, not the output.

## Where the work is described

- Feature specs, outcomes and retros: `docs/specs/` (`<feature>.md`,
  `<feature>-outcome.md`). The spec is the acceptance source for review.
- Decisions: `docs/adr/`. Issues: GitHub, mirrored locally per
  [issue-tracker.md](issue-tracker.md).
- Tests: `ffb-server/src/test` (JUnit), `ffb-statetest` (native game-state
  regressions), `browser-client/test` (node tests and browser suites).
- CI: `.github/workflows/maven-verify.yml` and `browser-validation.yml`.
