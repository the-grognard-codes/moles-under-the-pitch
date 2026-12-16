# Introduce application seams around the existing rules engine

Status: accepted by the owner on 2026-09-06. Last changed on 2026-11-25. See [Changes](#changes).
Sources: [acceptance](../../.notes/overhaul-analysis/04-technology-and-decisions.md#adr-004-application-seams-not-an-engine-rewrite-prerequisite) · [founding ADR consolidation](../specs/adr-founding-records.md) · [#610](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/610)

The product is built around the existing BB2025 rules and step engine, behind a small set of application seams. Rewriting the engine is not a prerequisite.

## Decision

```mermaid
flowchart LR
  UI[React panels and roster builder] --> STORE[Browser view and interaction state]
  BOARD[DOM/SVG pitch] --> STORE
  STORE <-->|versioned JSON / WSS| APP[Java match application and browser adapter]
  APP --> ENGINE[Existing BB2025 rules and step executor]
  APP --> CATALOG[Local roster catalog and validation]
  APP --> DB[(MariaDB match and roster storage)]
  APP --> ASSETS[Curated asset manifest]
  ENGINE --> APP
  APP --> VIEW[Shared match records, private offers and snapshots]
  VIEW --> STORE
```

The names below are conceptual, not existing APIs.

| Seam | Responsibility | Detail |
| --- | --- | --- |
| `MatchApplication` | Authenticates and validates a player's intent | |
| `RulesSession` | Invokes the existing sequence and step engine | |
| `RosterCatalog` | Supplies immutable, versioned position data | |
| `TeamValidation` | Computes legality and cost | |
| `MatchRepository` | Stores match state and history behind one interface | [ADR 0014](0014-match-state-records-and-live-sync.md) |
| `GameViewProjector` | Emits only the fields a recipient may see | [ADR 0014](0014-match-state-records-and-live-sync.md#public-view-and-coach-offers) |
| Publication module | Owns live viewer enrollment, access checks and best-effort delivery | [ADR 0001](0001-active-match-publication.md) |

- Side effects at match start and end go through lifecycle adapters.
- Add a seam where a traced dependency requires it. Do not extract every class first.
- One engine worker changes matches one at a time, with bounded blocking I/O ([ADR 0006](0006-single-engine-worker.md)). One worker per match is a possible later change for scale.
- Match records hold domain facts. Recorded UI commands are not a stable event schema.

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
