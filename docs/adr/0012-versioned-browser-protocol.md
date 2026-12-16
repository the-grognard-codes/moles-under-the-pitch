# Use versioned JSON over browser-native WebSockets

Status: accepted by the owner on 2026-09-06. Last changed on 2026-11-25. See [Changes](#changes).
Sources: [acceptance](../../.notes/overhaul-analysis/04-technology-and-decisions.md#adr-003-versioned-json-over-browser-native-websockets) · [founding ADR consolidation](../specs/adr-founding-records.md) · [#610](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/610)

The browser and server exchange versioned JSON over a WebSocket. V2 is the only browser protocol.

## Decision

- **A versioned adapter.** The server exposes a documented protocol, not its mutable Java object model. The protocol covers its version, request correlation, ordered state revisions, the caller's role, accepted and rejected actions, recovery, and what each audience may see.
- **Validation.** Client types are generated from, or checked against, shared protocol fixtures. TypeScript types alone do not validate incoming JSON.
- **Recovery.** A viewer starts from a snapshot and applies revisioned changes. A viewer who falls behind or misses a change gets a bounded snapshot repair. [ADR 0014](0014-match-state-records-and-live-sync.md#live-delivery-gaps-and-repair) defines this.
- **Slow clients.** Browser WebSockets provide no automatic backpressure, so outbound queues are bounded.
- **Security.** Public connections use TLS and an explicitly validated origin and authentication policy.

The [V2 protocol](../../browser-client/public-api-v2.md) describes the messages.

## Alternatives considered

- **Protobuf.** It could reduce size and make schema changes more explicit, but adds schema, compiler and client work. Reconsider it if profiling shows a meaningful benefit. A binary format does not solve authorization, ordering or replay compatibility.

## Changes

### 2026-11-03T14:55:56-05:00 — Protocol versions

- **Changed:** V2 is the sole browser runtime. Shared formats that V2 replay and recovery need were kept.
- **Previously:** the first step proved that a browser could encode legacy commands and decode their responses, before adding a product protocol.
- **Why:** V1 was retired.
- **Source:** [V1 retirement outcome](../specs/v1-retirement-outcome.md)

### 2026-11-25T13:12:17-05:00 — Recovery and slow clients

- **Changed:** a snapshot plus revisioned changes, with a bounded snapshot repair.
- **Previously:** full-snapshot recovery, and a full resync for slow clients.
- **Why:** full views grew with the match and were sent on every move.
- **Source:** [ADR 0014](0014-match-state-records-and-live-sync.md), [maintainer acceptance](../specs/match-state-sync-adr.md#maintainer-acceptance)

### 2026-12-16T03:57:58Z — Layout

- **Changed:** the body now states the current decision, and earlier text moved here. No decision changed.
- **Previously:** [the full earlier text](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/4108cd2d5165759583e5e13045d46d56da7e655a/docs/adr/0012-versioned-browser-protocol.md)
- **Why:** the maintainer asked for ADRs that read as current references, with their history at the bottom.
- **Source:** [PR #783](https://github.com/the-grognard-codes/moles-under-the-pitch/pull/783)
