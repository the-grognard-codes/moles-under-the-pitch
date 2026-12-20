# Introduce application seams around the existing rules engine

Status: accepted by the owner on 2026-09-06. Last changed on 2026-12-20. See [Changes](#changes).
Sources: [acceptance](../../.notes/overhaul-analysis/04-technology-and-decisions.md#adr-004-application-seams-not-an-engine-rewrite-prerequisite) · [founding ADR consolidation](../specs/adr-founding-records.md) · [#610](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/610)

Keep the existing step executor and continuation stack. Introduce boundaries where traced dependencies prevent independently selected rulesets and game modes. [ADR 0015](0015-engine-separation.md) sets the conditions and order for implementing these boundaries.

## Decision

The diagram and table define the separation design. Server arrows show allowed source dependencies. The browser connects to transport through the versioned V2 protocol.

```mermaid
flowchart LR
  UI[Browser state, controls and pitch] -->|V2 protocol| TRANSPORT[Transport]
  TRANSPORT --> APP[Match application]
  TRANSPORT --> PRESENT[Presentation data]
  TRANSPORT --> TEAMS[Teams interfaces]
  APP --> ENGINE[Shared engine contracts]
  APP --> TEAMS
  RULES[Ruleset and game mode] --> ENGINE
  TEAMS --> ENGINE
  PRESENT -->|Projection contracts| APP
  PRESENT -->|Read-only facts| ENGINE
  PRESENT -->|Team display data| TEAMS
  PERSIST[Persistence] -->|Storage contracts| APP
  PERSIST -->|Storage contracts| TEAMS
  PERSIST -->|Snapshots and recorded values| ENGINE
```

| Seam | Responsibility |
| --- | --- |
| Match application | Resolves and freezes the [match configuration](0015-engine-separation.md#match-configuration-ownership) at creation. Owns creation, joining, activation, authorization, lifecycle, deadlines and retries. Defines its lookup, storage and projection contracts. |
| Selected rules session | Supplies the decision owner, legal choices, ordered outcomes, phase boundaries and staging rules. Executes an authorized decision through the shared step executor. |
| Teams | Resolves versioned catalogs, validates team legality and eligibility, and produces frozen match teams. See [ADR 0009](0009-account-owned-match-ready-teams.md). |
| Recorded projection | Maps settled facts to the public view for the match record. Runs before the [atomic commit](0014-match-state-records-and-live-sync.md#the-transaction). |
| Private offer projection | Maps the pending decision to its deciding coach's current offer. Keeps the offer out of [records and keyframes](0014-match-state-records-and-live-sync.md#public-view-and-coach-offers). |
| Persistence | Stores checkpoints, receipts and match records and supports recovery through storage contracts. See [ADR 0014](0014-match-state-records-and-live-sync.md). |
| Transport | Owns versioned messages, enrollment, recipient checks and best-effort live delivery. Publishes committed outcomes only after a successful commit. See [ADR 0001](0001-active-match-publication.md). |

The application checks the caller and request before invoking the session. Its source dependencies are engine contracts and Teams interfaces. It uses the selected session to interpret decisions and staging. Keep concrete steps, transient turn modes and edition action IDs out of application decisions. Presentation consumes read-only facts through projection contracts and cannot advance the engine. Ruleset-specific presenters implement Presentation interfaces. A game mode may use its ruleset's declared extension points.

Only startup wiring imports concrete implementations across all areas. It gives the application a read-only definition and session factory lookup, Teams a catalog lookup, and Presentation a presenter lookup. The application binds the rules session from the stored selection at activation or cold restore.

Side effects at match start and end go through lifecycle adapters. One engine worker changes matches one at a time with bounded blocking I/O under [ADR 0006](0006-single-engine-worker.md). Match records use a stable schema for domain facts independent of UI commands.

## Changes

### 2026-09-23 — Publication

- **Changed:** the publication module owns live viewer enrollment, access checks and best-effort delivery.
- **Previously:** no seam owned publication.
- **Why:** it keeps the access and delivery rules in one place.
- **Source:** [ADR 0001](0001-active-match-publication.md)

### 2026-09-25T00:24:19-04:00 — Pitch renderer

- **Changed:** the board is DOM/SVG.
- **Previously:** "Pixi 2D board" in the diagram.
- **Why:** the renderer parity review.
- **Source:** [ADR 0011](0011-browser-stack.md#changes)

### 2026-09-27 and 2026-10-22 — Storage

- **Changed:** ADR 0002 stored the native checkpoint and public transcript in one artifact. ADR 0004 then split it into a base checkpoint, continuations and append-only history, committed in one transaction.
- **Previously:** the existing snapshot and replay format stayed behind a repository interface, with a pinned engine and replay version.
- **Why:** an accepted action and its outcomes had to commit together, and the single artifact then grew too costly to rewrite.
- **Source:** [ADR 0002](0002-bounded-match-transcript.md), [ADR 0004](0004-durable-recovery-journal.md)

### 2026-11-09 — Engine worker

- **Changed:** one worker owns all match changes, with bounds on blocking I/O.
- **Previously:** the single communication queue was kept until load testing showed a need to split it.
- **Why:** blocking calls on the worker held up every match.
- **Source:** [ADR 0006](0006-single-engine-worker.md)

### 2026-11-25T13:12:17-05:00 — Match records

- **Changed:** ADR 0014 replaced ADRs 0002 and 0004 with match records, snapshots and a shared public view. Storage stays behind the repository interface.
- **Previously:** per-audience snapshots and updates. A canonical event log was only a possible future improvement.
- **Why:** the cost of a move, a restore and a replay grew with the match.
- **Source:** [ADR 0014](0014-match-state-records-and-live-sync.md), [maintainer acceptance](../specs/match-state-sync-adr.md#maintainer-acceptance)

### 2026-12-16T03:57:58Z — Layout

- **Changed:** the body now states the current decision, and earlier text moved here. No decision changed.
- **Previously:** [the full earlier text](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/4108cd2d5165759583e5e13045d46d56da7e655a/docs/adr/0013-application-seams.md)
- **Why:** the maintainer asked for ADRs that read as current references, with their history at the bottom.
- **Source:** [PR #783](https://github.com/the-grognard-codes/moles-under-the-pitch/pull/783)

### 2026-12-20T06:57:01Z — Application ports, rules sessions and projections

- **Changed:** The application owns configuration and orchestration and calls the selected rules session through engine contracts. Presentation projects the public record before commit and builds private offers from pending decisions. Startup wires concrete implementations.
- **Previously:** The diagram showed dependencies in both directions between the application and the combined BB2025 engine. One projector covered recipient views. [Earlier ADR](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/a989d3aec887364056124594ab448b8790ac8a6d/docs/adr/0013-application-seams.md)
- **Why:** Explicit ports keep edition-specific step checks out of the application and make the recorded view and private offer independently testable.
- **Source:** [maintainer acceptance](../specs/game-engine-review-adr.md#maintainer-acceptance)
