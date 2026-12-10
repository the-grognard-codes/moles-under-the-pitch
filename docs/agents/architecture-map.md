# Architecture map for reviewers

A one-page orientation for agents reviewing or planning work. It names where
things live and which invariants a change must keep. Commands, setup and module
purposes live in [Readme.md](../../Readme.md); vocabulary lives in
[CONTEXT.md](../../CONTEXT.md). Update this map when a seam it names moves.

## Foundations

- [ADR 0010](../adr/0010-java-backend.md) retains the Java rules engine. Java 21 is the sole build and runtime baseline.
- [ADR 0011](../adr/0011-browser-stack.md) selects TypeScript, React and Vite. Its amendments select DOM/SVG for the pitch used in [ADR 0003](../adr/0003-coach-oriented-angled-pitch.md), and that selection has been final since 2026-11-23.
- [ADR 0012](../adr/0012-versioned-browser-protocol.md) defines the versioned JSON/WebSocket boundary. V2 is the sole browser runtime.
- [ADR 0013](../adr/0013-application-seams.md) keeps application services around the BB2025 engine. Its dated follow-ups link the publication, persistence and worker decisions.

The [long-term hosting and operating-cost decision](../../.notes/overhaul-analysis/04-technology-and-decisions.md#adr-005-hosting-and-operating-cost) remains deferred. The [deployment guide](../../deployment/README.md) documents current Firebase Hosting and the separate game-server deployment.

## Request path for a live match

```text
browser-client/src/play-entry.tsx            product entry (React, DOM/SVG pitch)
  └ v2-client.ts, *-protocol.ts               V2 message encode/decode per feature
      │  WebSocket /browser/v2
ffb-server/.../server/local/
  BrowserMatchServlet, BrowserMatchSocket     transport, connection lifecycle
  BrowserV2Adapter                            the one authenticated V2 protocol:
                                              preparation, play, observation
ffb-server/.../server/match/
  MatchService, V2PreparationService          durable preparation (no engine)
  SetupSession                                setup and engine hand-off
  *Actions (CoreTurnActions, KickoffActions…) browser decisions → native commands
  *Presentation / *Projection                 read-only views sent to browsers
  CompactMatchWrite, CompactMatchStore        format-4 snapshot, record, receipt and keyframe writes
  MatchCatchupTail, CompactMatchHistory       recent live changes and paged durable history
  Jdbc*Repository                             persistence
ffb-server/.../server/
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

- **The server owns turn boundaries.** The server records a settled touchdown
  or turnover before raising dependent cleanup decisions. Live clients present
  the splash before those decisions, independently of engine progression.
  [ADR 0007](../adr/0007-server-owned-turn-sequence-presentation.md) defines
  the markers and the remaining implementation work. They are stored in match
  records, in format 4 ([ADR 0014](../adr/0014-match-state-records-and-live-sync.md)).

- **Server is authoritative.** Browser input selects among server-offered
  decisions. Presentation and projection code observes state and never decides
  or changes native rules (see the `GameState` observer comments).
- **One engine worker, bounded dependencies.** Preserve worker ownership, the
  2,000 ms whole-request ceiling, and the narrow local-logging allowance
  ([ADR 0006](../adr/0006-single-engine-worker.md)); implementation gaps remain tracked there.
- **One durable boundary per action.** One transaction commits an action, its
  outcomes and the new match state together, and the action is accepted and
  published only after it. Exact retries return the recorded outcome and append
  nothing; storage admission rejects an action before native execution when it
  cannot reserve room. Staged placements (setup and kick-off-event positioning)
  have no durable boundary; only their confirming action does
  ([ADR 0014](../adr/0014-match-state-records-and-live-sync.md),
  [ADR 0008](../adr/0008-staged-placements.md)).
- **Marker 13 selects format 4 at activation.** The live runtime reads compact
  snapshots, records, receipts and chat. The cutover clears existing matches
  on the maintainer’s word. Older builds and their matching backups are needed
  for rollback. [Cutover runbook](../operations/recovery-journal-schema.md#switch-the-shared-stack-to-format-4-680)
- **Recovery never reruns game commands.** It restores through the native restore
  path and does not rerun commands, dice, clocks or optional-skill decisions. In
  the new storage, a match is rebuilt from its compact snapshot alone, after a
  check of its newest 32 records
  ([ADR 0014](../adr/0014-match-state-records-and-live-sync.md)). The old storage
  assembles a base checkpoint plus bounded continuations (`RecoveryJournal`).
- **Stored formats stay compatible.** Transcript, recovery, saved-team and
  catalog formats are versioned; V2 replay and recovery must read what earlier
  builds wrote unless an ADR retires a format ([ADR 0008](../adr/0008-staged-placements.md)
  retires the per-placement recovery format, and
  [ADR 0014](../adr/0014-match-state-records-and-live-sync.md) retires the old
  recovery and transcript formats at its cutover, which clears existing matches).
- **BB2025 only.** Rules code sits in `bb2025` packages, shared infrastructure
  in `common`; unsupported ruleset input is rejected explicitly.
- **Identity and scope are server-owned.** Every operation checks token expiry
  and refreshes local account, identity and scopes. Incoming requests reuse
  successful Firebase provider checks for at most five seconds; passive pushes
  use local checks and existing token expiry under the accepted option A amendment
  ([ADR 0005](../adr/0005-bounded-provider-revalidation.md)).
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
