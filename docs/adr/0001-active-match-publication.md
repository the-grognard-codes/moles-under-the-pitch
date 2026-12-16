# Active match publication owns live viewers

Status: accepted on 2026-09-23. Last changed on 2026-11-25. See [Changes](#changes).
Refines [ADR 0013 on application seams](0013-application-seams.md).

The `/browser/v2` publication module owns enrollment and removal of live match viewers. It rechecks each recipient's access and offers updates after match handling identifies a public-state change, including save/resume and full time. This keeps the access and delivery rules at one seam.

## Decision and boundaries

- **What is sent.** Each accepted decision sends a match record, whose public part is the same for every viewer, and a separate offer private to each coach. [ADR 0014](0014-match-state-records-and-live-sync.md#live-delivery-gaps-and-repair) defines both.
- **Delivery.** Each message is best effort. A missed update always leads to a bounded repair.
- **Outside this module.** The acting player's request-correlated reply and pre-activation preparation notices.
- **Outcome.** Match handling returns an explicit publication outcome instead of a consumable completion flag.
- **Unchanged by this decision.** Single-worker mutation order and durable acceptance.

Verify this decision with `/browser/v2` tests for player and spectator views, revoked recipients, ordinary updates, and terminal reconciliation after an uncertain commit with real database behavior. Historical `/browser/v1` process-kill evidence does not apply to the current runtime.

## Changes

### 2026-11-03T14:55:56-05:00 — Remaining V1 caller

- **Changed:** the publication outcome has no V1 caller.
- **Previously:** "the remaining offline `/browser/v1` caller uses that outcome until its separately tracked retirement."
- **Why:** V1 was retired and V2 became the sole browser runtime.
- **Source:** [V1 retirement outcome](../specs/v1-retirement-outcome.md)

### 2026-11-25T13:12:17-05:00 — What is delivered, and repair

- **Changed:** publication sends a match record and a private offer for each coach. A missed update always leads to a bounded repair.
- **Previously:** publication obtained each recipient's complete permitted view and offered it as a best-effort update. A missed update had no repair of its own.
- **Why:** complete views grew with the match and were sent on every move. A change can only be applied to its base, so a lost one has to be repaired.
- **Source:** [ADR 0014](0014-match-state-records-and-live-sync.md), [maintainer acceptance](../specs/match-state-sync-adr.md#maintainer-acceptance)

### 2026-12-16T03:57:58Z — Layout

- **Changed:** the body now states the current decision, and earlier text moved here. No decision changed.
- **Previously:** [the full earlier text](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/4108cd2d5165759583e5e13045d46d56da7e655a/docs/adr/0001-active-match-publication.md)
- **Why:** the maintainer asked for ADRs that read as current references, with their history at the bottom.
- **Source:** [PR #783](https://github.com/the-grognard-codes/moles-under-the-pitch/pull/783)
