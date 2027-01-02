# Stage eligible placements and selections in memory

Status: accepted on 2026-11-15 ([approval](../specs/staged-placements-adr.md#maintainer-acceptance)). Last changed on 2027-01-02. See [Changes](#changes).
Sources: [#555](https://github.com/the-grognard-codes/fumbbl-rebuild/issues/555) · [request](../specs/staged-placements-adr.md) · [implementation outcome](../specs/staged-placements-outcome.md)

An eligible placement or selection during setup or a kick-off event changes the in-memory overlay and is visible live to enrolled viewers. Confirmation records the final positions. A Quick Snap trap-door entry also commits pending placements while the event stays open.

## Decision and boundaries

### What is staged

A **staged action** changes only player positions or selections on the in-memory overlay. It rolls no dice, reveals no hidden information and offers the opponent no decision or reaction. An explicit confirming action validates or wholly supersedes each adjustment. Any action that fails a criterion takes the durable path. Reject a staged classification that cannot cite its confirming action.

The table maps those shared criteria to BB2025.

| Stage | Staged actions | Confirming durable action |
| --- | --- | --- |
| Setup | Placements, swaps, moves to reserves, and applying a saved formation | Confirm setup, after `checkSetup` |
| Kick-off event selection (Solid Defence, Quick Snap, Charge) | Selecting and deselecting players | Confirm or decline the event |
| Solid Defence | Placements | Confirm, after `checkSetup` |
| Quick Snap | One-square moves except onto a trap door | End the event, or enter a trap door to commit pending moves without ending the event |
| High Kick | The placement | End the event |

Charge movement, kicking and touchback take the durable path. Browser V2 offers no Swarming actions. If it adds them, their placements are staged under the shared criteria.

**Base positions.** A default deployment is part of the durable action that started the stage. It forms the stage's base positions.

**Stage declaration.** Stage 4 of the engine separation must move staging rules into the selected rules session. For each procedure, including a permitted mode override, the session must declare eligible participants, legal adjustments, base positions and the stage kind (setup or kick-off event). It must declare the available actions that end the stage, including confirm or decline where applicable, and the outcome of each. The application must commit final positions, pass a confirmed selection to the engine or discard pending changes according to that outcome. The session must supply the confirming action's legality check for use at the adjustment limit and on forced confirmation. The application owns authorization, revision checks, deduplication, publication, durability, limits and fallback. [ADR 0015](0015-engine-separation.md#staged-placements-and-revoked-access)

### Live delivery: best effort

- **Message.** A staged action sends a small `stagedPlacement` message to enrolled coaches and observers who pass the delivery checks below. The message contains the following fields.
  - `matchId`
  - `baseRevision`, the durable revision the stage belongs to
  - `stageSeq`, a counter that rises within that base revision
  - The players touched during the stage, each as a player ID and square (or reserve)
  - `selectedPlayerIds`, the full current set of staged participants. During kick-off selection an empty list clears the highlight.
- **Revision.** It never advances `revision`. Stale checks, playback and the announcement queue use `revision` only.
- **Ordering.** Clients apply a message only if its `baseRevision` equals their current revision and its `stageSeq` is higher than the last one applied. A well-formed message that no longer fits the local stage is ignored in full.
- **No catch-up.** There are no acknowledgements, retries or gap detection. A missed message is corrected by a later one, by the confirm, or by a reconnect.
- **Reconnect.** A reconnecting or new viewer receives the durable state plus the current staged positions and selection in its normal state response.
- **Delivery checks.** Before each standalone `stagedPlacement` frame, check current enrollment, token expiry and the remaining worker budget. The frame carries no private offer. Its publication makes no database, provider or service calls. All incoming requests and other deliveries, including reconnect responses that carry staged positions, require a fresh local check. [ADR 0005](0005-bounded-provider-revalidation.md#pushes) · [ADR 0006](0006-single-engine-worker.md#blocking-work-and-fan-out)

### Durability

- **Confirm.** Except for Quick Snap trap-door entries, placements stay in memory until confirmation. Confirmation records the final positions in one revision with one match record, one write of the current state and one receipt ([ADR 0014](0014-match-state-records-and-live-sync.md#identity-and-order)).
- **Quick Snap trap-door entry.** Validate the move against the visible board. Roll one D6 immediately and commit the preceding staged moves, the entry and the roll together in one revision. This includes any move that vacated the trap door. Resolve any resulting decisions before offering another move. Quick Snap stays open until End, even after the last player moves.
- **Ending a stage.** Confirming a selection passes its participants to the native command. Declining it clears the selection. Concession ends the match from the confirmed board.
- **While adjustments are pending,** the acting coach's unrelated gameplay commands are rejected. The other coach's commands use normal role and action checks. Either coach can use save and resume without clearing the stage.
- **Recovery.** The latest committed positions form the base for further placements. A crash, release or reload loses only the pending edits.
- **Retries.** Staged request IDs are deduplicated in memory and cleared at the end of the stage, on trap-door entry or on restore. A retried staged request applies to the restored board. Confirmation and each trap-door entry have separate durable receipts. Retrying an entry returns its recorded outcome without another roll or revision.
- **Replay** shows committed states. A formation appears at confirmation. Each trap-door entry appears with its roll and the placements it committed.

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

**Adjustment limits** are an application-owned technical guard against runaway loops. They apply to human and computer coaches alike. The application selects the limit from the stage kind. A mode cannot raise it.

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

- Confirming a stage costs one durable write regardless of the number of staged placements. Each Quick Snap trap-door entry costs one additional write, including all preceding staged moves.
- A crash or release during a stage loses unconfirmed placements. This is accepted.
- The forced-confirmation routine is built and tested, but nothing triggers it. Clock enforcement needs a worker deadline for staged stages, and a way to show a coach a forced confirmation or revert.
- A locally revoked viewer can keep receiving standalone staged frames until a fresh check detects the denial and removes the viewer or the token expires.

## Revisit conditions

- A rules feature makes a placement-like action reveal information or offer the opponent a decision, or a dispute needs interim placements in a replay.
- Best-effort delivery proves visibly unreliable for spectators on real networks.
- Reconsider a bounded local check for staged broadcasts if delivery after revocation causes an incident or moderation requires immediate cutoff.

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

### 2026-12-20T06:57:01Z — Stage declarations, limits and live delivery

- **Changed:** the BB2025 mapping illustrates shared eligibility rules. The selected rules session must declare each stage and its ending outcomes and legality check. The application owns the limits and fallback. Standalone staged frames check enrollment, expiry and worker budget without a local refresh.
- **Previously:** the ADR listed BB2025 stages and their confirmations without a rules-session declaration. It set technical limits and prohibited provider, service and database calls for staged publication without spelling out the recipient checks or the delayed local cutoff. [Prior text](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/a989d3aec887364056124594ab448b8790ac8a6d/docs/adr/0008-staged-placements.md).
- **Why:** shared code needs enough information to run permitted mode variations without inspecting concrete BB2025 Steps, turn modes or action IDs. Skipping local refresh keeps interim updates bounded and makes the revocation window explicit.
- **Source:** [maintainer acceptance](../specs/game-engine-review-adr.md#maintainer-acceptance)

### 2027-01-02T15:40:06Z — Quick Snap durability and write cost

- **Changed:** Each trap-door entry commits the pending Quick Snap moves and its roll together. The event stays open for an explicit End.
- **Previously:** “The confirming action is the only durable step in a stage.” The write estimate allowed one write per stage.
- **Why:** A staged move can free the square for entry. Recovery must preserve both that move and the die result even if the match restarts before End.
- **Source:** [Maintainer decision on #792](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/792#issuecomment-7939958824) · [Quick Snap requirements on #835](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/835#issuecomment-7940590351)
