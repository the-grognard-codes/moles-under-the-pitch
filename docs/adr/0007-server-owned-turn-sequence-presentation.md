# Let the server describe turn phases and clients order their presentation

Status: accepted by the maintainer on 2026-11-21 in [PR #551](https://github.com/the-grognard-codes/moles-under-the-pitch/pull/551). Last decision change on 2026-12-20. See [Changes](#changes).
Sources: [#549](https://github.com/the-grognard-codes/fumbbl-rebuild/issues/549) · [request](../specs/turn-sequence-contract-adr.md) · [phase inventory](../specs/turn-sequence-phase-inventory.md) · [policy confirmation](https://github.com/the-grognard-codes/moles-under-the-pitch/pull/551#issuecomment-7068224583) · [marker implementation](../specs/match-phase-markers-outcome.md)

The server records phase and boundary markers with each accepted native outcome. Each client schedules its own splashes and input from that order. This makes cleanup order explicit, and the engine never waits for a coach's animation.

## Decision and boundaries

The live computer coach schedules its own decisions in its worker process using the published presentation time, without waiting for a browser acknowledgement.

### Phase model

A phase describes what caused an outcome. Phase names and boundary markers are shared across rulesets. Each selected rules session maps its settled decisions and outcomes to those phases. The mapping follows the cause of play and is independent of the browser's `phase` field and the engine's transient `TurnMode`. See [ADR 0015](0015-engine-separation.md#ownership-and-allowed-dependencies).

| Shared phase | Entry and exit | BB2025 mapping | BB2025 splash |
| --- | --- | --- | --- |
| `turnPlay` | Playable numbered team turn, with zero or more player activations. Ends after the action or turn-ending outcome settles | Activation traits, movement, block, pass, catch and reroll, injury and Apothecary, foul send-off responses, Blood Lust feeding | None while the outcome is undecided |
| `turnCleanup` | A settled touchdown or turnover, or a voluntary end. Exits after its cleanup choices and effects | Star of the Show, Secret Weapon player selection, Argue the Call, Bribe, Bribery and Corruption reroll | TOUCHDOWN or TURNOVER first. None for a voluntary end |
| `driveEnd` | Closes a drive after a touchdown or half boundary. Exits to the next drive, half end or match end | Final recovery, removals and effect expiry | None |
| `halfEnd` | Transitions after half cleanup, before the next half or match end | Overtime coin and receive choices belong to the next drive | Halftime after any touchdown and cleanup |
| `matchEnd` | Settles match-ending choices and produces the final result | Terminal awards and penalty shoot-out choices | Result after any touchdown and cleanup |
| `driveStart` / `kickoff` | Prepares and starts a drive. Exits when the first numbered turn is playable | Pre-setup inducements, both setups and their validation, Dwarfen Wisdom, Swarming, kick target and scatter, kick skills, Charge, High Kick, Solid Defence, Quick Snap, injury and Apothecary, touchback, ball settlement, after-kick-off inducements | No START OF TURN during free turns or unresolved kick-off choices |
| `turnStart` | Initializes a numbered turn and settles its opening choices. Exits at the first playable selection | Start-of-own-turn inducements, skill choices and native turn initialization | START OF TURN after those decisions, for a numbered regular turn only |

Reactions stay with their cause, and nested decisions inherit the phase that raised them. Ending a player activation can leave the team turn playable. In BB2025, between-turn inducements and end-turn steps that settle a catch, injury or Blood Lust belong to `turnPlay`. Interception, Dump Off, bomb, wizard, reactive movement and target selection inherit their caller's phase. Secret Weapon cleanup stays in `turnCleanup` even if the native mode has reached `SETUP`.

### Markers and ownership

- **Content.** Each match record carries an ordered `presentation` list: phase entry and exit, the touchdown, turnover and turn-start boundaries, and a gate when the final public state offers a decision. A marker's identity comes from its match, accepted revision, ordinal, and native command number where there is one. Its phase names the team, half and numbered turn.
- **Ownership.** The worker records the selected rules session's phase and boundary facts as decisions settle. It saves the phase cursor in the snapshot at the same revision. Recovery resumes from that cursor.
- **Outcome before decision.** The server settles a touchdown or turnover, records the boundary, and only then raises a cleanup decision that depends on it. After the durable commit it sends the recorded event before the offer, or in the same update. The client shows the splash before it reveals the dialog.
- **Gates.** A gate in a record is a public marker reference. The prompt and action identity that binds it goes only to the deciding coach. Markers hold no dialog payload or private engine state.
- **Authority.** Markers describe accepted facts. They authorize no input, and don't let a client run an old queued offer. The server still checks actor, revision and the current choice.
- **Nothing waits for a client.** No splash acknowledgement gates server changes, the computer player, storage or another recipient. No engine thread sleeps for presentation.

### Ordering and timing

1. Resolve every decision that can change an activation's outcome before declaring that outcome.
2. In normal live play, present TOUCHDOWN or TURNOVER before its cleanup dialogs, including when the event and offer arrive in one update. A voluntary end gets no turnover.
3. Splash reading time, fade and gap are independent of live catch-up. Each kind has a fixed live reading time. Replay speed scales timing. Reduced motion changes only the effects. Cleanup choices wait through the final gap.
4. Keep presenting queued moves and dice while a splash plays. A required choice does not discard that backlog. Reveal only the latest offer that is still valid, after the presentation that precedes it.

   Exception: the kick-off event splash and the Changing Weather result splash are presentation barriers. The client starts each after its dice have faded and holds later outcomes until it has exited, then presents them in order. Holding never discards or reorders the backlog and never delays the server, a computer coach or another client.
5. At drive start, settle setup, the kick-off event, free turns and touchback before START OF TURN. A kick-off `TurnMode.BLITZ` is not a player's Blitz action in a regular turn.
6. An off-turn touchdown names the scorer's team, which may not be the previous actor. A last-turn touchdown and its cleanup come before any halftime or full-time presentation. These rules create no choice that the native rules would omit.

### Storage and replay

Markers are part of each [ADR 0014](0014-match-state-records-and-live-sync.md#records-patches-and-keyframes) match record. They are frozen with the accepted revision, committed in its transaction, covered by its digest, and published only after the commit. Use the recorded markers for the turn index and replay seek. An exact retry adds no marker. Restore never reruns actions, dice or choices to recreate one.

### Recovery, spectators and clocks

- Clients remove duplicates by recorded identity, never by display text.
- Spectators receive the same public phase facts, and no input. Their presentation settings affect nobody else.
- **First load, reconnect, hidden-tab recovery and replay seek** start from a baseline: the current phase and any offer that is still valid. Splashes are best effort there, and may differ or be missing. The game log, turn clock and current prompt show the match state. Normal live play keeps the splash-before-cleanup order, and forward replay plays recorded events in order.
- **After a crash during cleanup,** native state and the phase cursor resume from the same accepted revision.
- **Turn clocks** belong to [#588](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/588). Under that policy, committed presentation pauses the applicable clock up to a fixed server budget. A coach's browser can acknowledge the presentation to end the pause early, which affects only that coach's clock.

### Cost

Marker work runs on the engine worker within [ADR 0006](0006-single-engine-worker.md)'s budget. It uses a constant-size phase cursor and work proportional to the new action, and adds no remote call, retry or sleep. Markers count as ordinary record content under ADR 0014's size limits, and are never dropped to fit.

## Alternatives considered

| Alternative | Benefit | Reason not chosen |
| --- | --- | --- |
| The client works out phases from reports and snapshots | No new stored field | Mixed steps, choices in the same update, off-turn scoring and recovery make the cause ambiguous |
| The server holds cleanup until a splash is acknowledged | Could align visibility with decision timing | Coaches, spectators, the computer player and disconnects would become engine dependencies, and a blocking version violates ADR 0006 |
| Add unversioned keys to existing records | A smaller rollout | Exact-shape readers reject them, and it falsely claims compatibility |

## Consequences and known gaps

- The BB2025 implementation records phase transitions today. The browser checks the markers and plays splashes from the recorded `matchAnnouncements`. Binding the mapping to the selected rules session belongs to the [engine separation work](0015-engine-separation.md#delivery-order).
- [#547](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/547) owns the remaining edge-case tests across dialogs, kick-off free modes, off-turn and last-turn scores, and recovery points.
- Presentation work that builds on these markers: the kick-off event splash ([#647](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/647)), splash timing ([#648](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/648)) and turn clocks (#588).

## Revisit conditions

Revisit if the native tests expose a decision that fits no phase, format requirements change, or phase markers push execution past ADR 0006's worker budget.

## Changes

### 2026-11-25T13:12:17-05:00 — Stored format, phase cursor and gates

- **Changed:** markers are part of format 4 match records. The phase cursor is restored from the snapshot. A gate in a record is a public reference, and its prompt and action identity is private to the deciding coach.
- **Previously:** markers were to extend embedded transcript format 3, under ADRs 0002 and 0004, with the old recovery and result limits. The cursor was to be rebuilt during a bounded restore pass. A gate was bound to the public offer. Format 3 was never built.
- **Why:** ADR 0014 replaced the storage this record built on, and made offers private.
- **Source:** [ADR 0014](0014-match-state-records-and-live-sync.md), [maintainer acceptance](../specs/match-state-sync-adr.md#maintainer-acceptance)

### 2026-11-25T17:30:43-05:00 and 2026-11-26T00:24:45-05:00 — Emission order corrected

- **Changed:** the code now records a settled touchdown before Star of the Show, and halftime after first-half cleanup, as the ordering rules require.
- **Previously:** `StepEndTurn` could offer Star of the Show before the touchdown was emitted, and halftime was recorded before cleanup finished. This record listed both as work to do.
- **Why:** the phase inventory found both sites out of order.
- **Source:** [PR #687](https://github.com/the-grognard-codes/moles-under-the-pitch/pull/687) with its [outcome](../specs/touchdown-boundary-before-cleanup-decisions-outcome.md), [PR #692](https://github.com/the-grognard-codes/moles-under-the-pitch/pull/692) with its [outcome](../specs/halftime-after-cleanup-outcome.md)

### 2026-12-05T01:43:27-05:00 — Markers implemented

- **Changed:** the server records the phase markers.
- **Previously:** the marker fields were candidates, and the protocol and emission work was to follow in separate tickets.
- **Why:** [#671](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/671) completed that work.
- **Source:** [implementation outcome](../specs/match-phase-markers-outcome.md)

### 2026-12-16T03:57:58Z — Layout

- **Changed:** the body describes the built behavior, and earlier text moved here. No decision changed.
- **Previously:** [the full earlier text](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/4108cd2d5165759583e5e13045d46d56da7e655a/docs/adr/0007-server-owned-turn-sequence-presentation.md)
- **Why:** the maintainer asked for ADRs that read as current references, with their history at the bottom.
- **Source:** [PR #783](https://github.com/the-grognard-codes/moles-under-the-pitch/pull/783)

### 2026-12-18 — Fixed splash durations

- **Changed:** Each visible splash closes automatically. Input cannot shorten its reading time or gap. Coaches and spectators can still hide a kind, including the one on screen.
- **Previously:** Viewers could close a card early or keep it open indefinitely.
- **Why:** Fixed durations keep local pacing predictable without synchronizing browsers.
- **Source:** [#648](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/648), maintainer decision of 2026-11-24.

### 2026-12-18 — Kick-off event order

- [#647](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/647) amends ordering rule 4 so that coaches see the event before its consequences. Previously, playback could show those outcomes behind the card.

### 2026-12-20T06:57:01Z — Shared phases and ruleset mappings

- **Changed:** Each rules session maps its outcomes to the shared phase and boundary contract. The table identifies the BB2025 mapping. The worker saves the cursor with the accepted revision, and the turn index and replay seek use recorded markers.
- **Previously:** The phase definition described BB2025 outcomes and the worker assigned markers where the native rules resolved. [Earlier ADR](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/a989d3aec887364056124594ab448b8790ac8a6d/docs/adr/0007-server-owned-turn-sequence-presentation.md)
- **Why:** Clients and replay need stable phase facts when rulesets differ in their choices and effects.
- **Source:** [maintainer acceptance](../specs/game-engine-review-adr.md#maintainer-acceptance)
