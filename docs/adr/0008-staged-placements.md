# Stage placement-style actions in memory and make only their confirmation durable

Status: accepted on 2026-11-15 ([approval](../specs/staged-placements-adr.md#maintainer-acceptance)). Last changed on 2026-11-25. See [Changes](#changes).
Sources: [#555](https://github.com/the-grognard-codes/fumbbl-rebuild/issues/555) · [request](../specs/staged-placements-adr.md) · [implementation outcome](../specs/staged-placements-outcome.md)

During setup and kick-off events, moving a player has no rules consequence until the coach confirms. Each placement therefore updates the in-memory board and is shown live to every viewer, and only the confirming action is durable.

## Decision and boundaries

### What is staged

A **staged action** changes player positions, or selects players, within a stage that ends in an explicit confirming action, and:
- rolls no dice and reveals no hidden information;
- offers the opponent no decision or reaction;
- is either validated, or wholly superseded, by the confirming action.

Any action that fails one of these tests is durable. A reviewer must reject a staged classification that cannot cite its confirming action.

| Stage | Staged actions | Confirming durable action |
| --- | --- | --- |
| Setup | Placements, swaps, moves to reserves, and applying a saved formation | Confirm setup, after `checkSetup` |
| Kick-off event selection (Solid Defence, Quick Snap, Charge) | Selecting and deselecting players | Confirm or decline the event |
| Solid Defence | Placements | Confirm, after `checkSetup` |
| Quick Snap | One-square moves, except onto a trap door, which can roll dice | End the event |
| High Kick | The placement | End the event |

**Not staged:** Charge movement, because its moves are real actions, and kicking, touchback and every other action. Browser V2 offers no Swarming actions. If it adds them, their placements are staged under this rule.

**Base positions.** A default deployment is part of the durable action that started the stage. It forms the stage's base positions.

### Live delivery: best effort

- **Message.** A staged action sends a small `stagedPlacement` message to both coaches and all observers. It carries:
  - `matchId`;
  - `baseRevision`, the durable revision the stage belongs to;
  - `stageSeq`, a counter that rises within that base revision;
  - the players touched during the stage, each as a player ID and square (or reserve);
  - `selectedPlayerIds`, the full current set of staged participants. During kick-off selection an empty list clears the highlight.
- **Revision.** It never advances `revision`. Stale checks, playback and the announcement queue use `revision` only.
- **Ordering.** Clients apply a message only if its `baseRevision` equals their current revision and its `stageSeq` is higher than the last one applied. A well-formed message that no longer fits the local stage is ignored in full.
- **No catch-up.** There are no acknowledgements, retries or gap detection. A missed message is corrected by a later one, by the confirm, or by a reconnect.
- **Reconnect.** A reconnecting or new viewer receives the durable state plus the current staged positions and selection in its normal state response.
- **Cost.** Publication runs on the engine worker under [ADR 0006](0006-single-engine-worker.md). It makes no provider, service or database calls.

### Durability

- **Confirm.** The confirming action is the only durable step in a stage. It makes one revision with one match record, one write of the current state and one receipt, all holding the final positions ([ADR 0014](0014-match-state-records-and-live-sync.md#identity-and-order)).
- **Ending a stage.** Confirming a selection passes its participants to the native command. Declining it clears the selection. Concession ends the match from the confirmed board.
- **While adjustments are pending,** the acting coach's unrelated gameplay commands are rejected. The other coach's commands use normal role and action checks. Either coach can use save and resume without clearing the stage.
- **Crash, release or reload before confirm.** Recovery restores the stage's base positions, as if no staged action had happened.
- **Retries.** Staged request IDs are deduplicated in memory. The set is cleared at confirm and lost on restore, where a retried staged request applies to the restored board. The confirming request has a durable receipt.
- **Replay** shows only confirmed states. A formation appears at confirm.

### Disconnect and clock expiry

**Disconnect** never makes a durable decision. While the session stays resident, a reconnecting coach resumes where they were. If it is released, the stage restarts from its base positions.

**Clock expiry** during a stage forces a confirmation once clock enforcement exists and is on. The clock is display-only today. Enforcement is planned as a match option that is off by default. The order is:
1. **Latest staged positions,** if they pass the confirming action's legality check.
2. **Setup only: the coach's first stored formation** for the role (offense when receiving, defense when kicking).
3. **Setup only: the built-in template,** Chevron Defense or 5-4-2 Offense. Missing jersey numbers, or fewer than 11 available players, are filled in, for human and computer coaches alike.
4. **Setup only: the Line of Scrimmage.** Move players until three are on it. With three or fewer players available, place all of them in the Centre Field, directly adjacent to the Line of Scrimmage, as the BB2025 rule requires. This step always produces a legal setup, so no forced concession is needed.

In a Solid Defence, Quick Snap or High Kick stage with illegal positions, the board reverts to the stage's base positions and the event ends.

### Limits

**Rules limits** apply to every staged action. A placement that breaks one is rejected with `INVALID_OPTION` and broadcasts nothing.

**Adjustment limits** are a technical guard against runaway loops, not a BB2025 rule. They apply to human and computer coaches alike, and are set high enough that a coach rearranging by hand never reaches them in normal play.

| Stage | Accepted adjustments |
| --- | ---: |
| Setup | 100 |
| Each kick-off event stage | 50 |

- Each accepted placement, swap, move to reserves or selection toggle counts.
- At the limit, no more adjustments are offered, and one sent anyway is rejected with `INVALID_OPTION`. Confirm, decline or end stays available. Reaching the limit never ends the stage by itself.
- If the positions are illegal at the limit, the board reverts to the base positions, and confirm is offered. With manual setup the base can be an empty half. The worker then deploys a legal fallback so that the coach can confirm.
- The separate guard of 1,024 decisions counts durable decisions only.

## Alternatives considered

- **Keep placements durable and drop per-event full snapshots (#548 alone).** Every placement would still cost a write, a record and a revision.
- **Combine placements into periodic checkpoints.** The maintainer does not need interim placements recovered.
- **Keep placements on the client with no relay.** Opponents and spectators must see placements live, and the server must validate each one.
- **Record a compact placement list at confirm for replay.** Replays need only the confirmed state.
- **Revert to the base positions on clock expiry.** Legal work in progress should be kept. A revert applies only when it is illegal.

## Consequences and known gaps

- A setup or kick-off event costs one durable write per stage, whatever the number of placements.
- A crash or release during a stage loses unconfirmed placements. This is accepted.
- The forced-confirmation routine is built and tested, but nothing triggers it. Clock enforcement needs a worker deadline for staged stages, and a way to show a coach a forced confirmation or revert.

## Revisit conditions

- A rules feature makes a placement-like action reveal information or offer the opponent a decision, or a dispute needs interim placements in a replay.
- Best-effort delivery proves visibly unreliable for spectators on real networks.

## Changes

### 2026-11-15T14:30:05-05:00 — Accepted

- **Changed:** only a stage's confirming action is durable.
- **Previously:** every placement made a revision, a full-state event, a transcript record and a recovery checkpoint under ADRs 0002 and 0004.
- **Why:** one looping coach turned 1,000 placements into a 46.8 MB match that exhausted the heap.
- **Source:** [maintainer acceptance](../specs/staged-placements-adr.md#maintainer-acceptance)

### 2026-11-15T15:03:56-05:00 — Kick-off limit

- **Changed:** each kick-off event stage allows 50 adjustments, and an illegal board reverts to its base positions at the limit.
- **Previously:** [the first accepted text](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/5f445791f/docs/adr/0008-staged-placements.md).
- **Why:** a technical guard against runaway loops ([#553](https://github.com/the-grognard-codes/fumbbl-rebuild/issues/553)).
- **Source:** [maintainer decision](../specs/staged-placements-adr.md#amendment-2026-11-15-adjustment-limit)

### 2026-11-17T23:04:30-05:00 — Decision guard

- **Changed:** the 1,024-decision guard counts durable decisions only.
- **Previously:** it was to count staged actions too.
- **Why:** each stage has its own adjustment limit.
- **Source:** [maintainer decision](https://github.com/the-grognard-codes/fumbbl-rebuild/pull/574#issuecomment-6967747125)

### 2026-11-18T00:05:32-05:00 and 2026-11-18T11:20:59-05:00 — Selections and pending stages

- **Changed:** messages carry every player touched during the stage and the full selection. The acting coach's unrelated commands are rejected while adjustments are pending. A message that no longer fits the local stage is ignored in full.
- **Previously:** messages carried only the changed players. The second of these edits narrowed the rejection, which had first covered every gameplay command.
- **Why:** viewers needed to see kick-off selections, and the other coach needed normal action checks.
- **Source:** [PR #574](https://github.com/the-grognard-codes/fumbbl-rebuild/pull/574), [implementation outcome](../specs/staged-placements-outcome.md), which also sets the setup limit of 100

### 2026-11-25T13:12:17-05:00 — What a confirm stores

- **Changed:** a confirm makes one match record, one write of the current state and one receipt.
- **Previously:** one state snapshot, one transcript record, one checkpoint and a request-history entry.
- **Why:** ADR 0014 replaced the storage of ADRs 0002 and 0004.
- **Source:** [ADR 0014](0014-match-state-records-and-live-sync.md), [maintainer acceptance](../specs/match-state-sync-adr.md#maintainer-acceptance)

### 2026-12-16T03:57:58Z — Layout

- **Changed:** the body describes the built behavior. The glossary and architecture-map copies, code references and closed gaps were removed. No decision changed.
- **Previously:** [the full earlier text](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/4108cd2d5165759583e5e13045d46d56da7e655a/docs/adr/0008-staged-placements.md)
- **Why:** the maintainer asked for ADRs that read as current references, with their history at the bottom.
- **Source:** [PR #783](https://github.com/the-grognard-codes/moles-under-the-pitch/pull/783)
