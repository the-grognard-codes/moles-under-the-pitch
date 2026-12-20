# Active match publication owns live viewers

Status: accepted on 2026-09-23. Last changed on 2026-12-20. See [Changes](#changes).
Refines [ADR 0013 on application seams](0013-application-seams.md).

The `/browser/v2` publication module owns enrollment, removal and delivery for live match viewers. Match handling identifies public-state changes, including confirmed positions, save/resume and full time. Publication refreshes each recipient's access for those updates under [ADR 0005](0005-bounded-provider-revalidation.md#pushes).

## Decision and boundaries

- **What is sent.** Each durable decision sends a match record, whose public part is the same for every viewer, and a separate offer private to each coach. [ADR 0014](0014-match-state-records-and-live-sync.md#live-delivery-gaps-and-repair) defines both.
- **Staged placements.** A standalone `stagedPlacement` frame carries unconfirmed public positions and selections. It carries no private offer and leaves the durable revision unchanged. Before sending it, check current enrollment, token expiry and the remaining worker budget. Only this frame skips the local refresh. Other updates require the refresh even when they include staged positions. [ADR 0008](0008-staged-placements.md#live-delivery-best-effort) · [ADR 0015](0015-engine-separation.md#staged-placements-and-revoked-access)
- **Delivery.** Each message is best effort. A missed recorded update leads to bounded repair. A missed staged frame can be corrected by a later frame, confirmation or reconnect.
- **Outside this module.** The acting player's request-correlated reply and pre-activation preparation notices.
- **Outcome.** Match handling returns an explicit publication outcome instead of a consumable completion flag.
- **Order.** Publish accepted decisions after durable commit. The single engine worker owns mutation order.

Verify this decision with `/browser/v2` tests for player and spectator views, ordinary updates, and terminal reconciliation after an uncertain commit with real database behavior. Cover immediate denial on a fresh local check and the staged frame cutoff at enrollment removal or token expiry. Historical `/browser/v1` process-kill evidence does not apply to the current runtime.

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

### 2026-12-20T06:57:01Z — Public-state changes and staged delivery

- **Changed:** recipient authorization now distinguishes public-state pushes from standalone staged frames. Staged frames check enrollment, expiry and worker budget and use best-effort delivery without gap repair.
- **Previously:** the publication rule required a fresh local access check for each recipient of a public-state change and bounded repair after every missed update. [Prior text](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/a989d3aec887364056124594ab448b8790ac8a6d/docs/adr/0001-active-match-publication.md).
- **Why:** a database check on every staged frame would add blocking work to the shared worker. Confirmation and reconnect cover missed interim positions.
- **Source:** [maintainer acceptance](../specs/game-engine-review-adr.md#maintainer-acceptance)
