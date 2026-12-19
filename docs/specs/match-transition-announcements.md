# Feature: Turnover, touchdown, and start-of-turn splash announcements

Tracker: https://github.com/the-grognard-codes/fumbbl-rebuild/issues/408

Branch: `feature/match-transition-announcements`, isolated worktree `.worktrees/match-announcements`.

## Abstract
Add a consistent match splash graphic for TURNOVER, TOUCHDOWN, and "<Team> START OF TURN <turn>" announcements in Browser V2. Reuse the Human/Orc scoreboard helmets, with the blue Human helmet as fallback, and provide optional future colour accents with neutral MUTP production styling.

## Objective
Make major match transitions immediately understandable: why a turn ended unexpectedly, which team scored, and whose numbered turn is starting.

## Context / Existing Behavior
The match log can show only "Turn ends" after a consequential action, leaving the coach to infer the cause. Throw Team-Mate collisions with friendly players and throws that leave the pitch are examples where the turnover reason is difficult to identify.
A touchdown also ends a turn automatically, but should receive its own announcement. Deliberately ending a turn should lead to the next start-of-turn announcement without a TURNOVER splash.

## In Scope
- A new reusable splash graphic/component with three announcement variants.
- Authoritative event classification and ordered presentation for turnovers, touchdowns, and actual team-turn starts.
- A concise turnover reason and affected team; scoring-team identity for touchdowns.
- Existing default helmet icon reuse and an unwired team-colour presentation scaffold.
- Accessible, responsive presentation integrated with the existing match animation queue and event log.

## Out of Scope
- Changing gameplay, turnover rules, scoring, turn counters, or computer-player decisions.
- Wiring team colours to saved-team data, adding colour pickers, or creating team-customisation storage.
- New custom team crests, icon uploads, audio announcements, or replacement player sprites.
- Publishing or remotely deploying the implementation. The later delivery authorization includes starting dev-local for manual validation.

## Functional Requirements
1. Show TURNOVER when an authoritative rules-triggered turnover ends a team's turn. Include the affected team and a short readable cause, such as "<player> knocked down performing a block." or "Team-mate <player> knocked down by a thrown player" or "<player> failed to pick up the ball.  Reference the player whose action instigated the TURNOVER when appropriate.  Use a generic reason if the authoritative cause is unavailable; never infer it from a failed die roll alone.
2. Do not classify every automatic turn end as a turnover. A deliberate End Turn produces no TURNOVER splash; a touchdown produces TOUCHDOWN instead. Half/full-time boundaries, setup, disconnection, and recovery must not produce spurious turnovers.
3. Show TOUCHDOWN for each confirmed score, with the scoring team's name and helmet icon. Do not also show TURNOVER for the same scoring transition, including a touchdown during the opposing team's turn.
4. Show "<Team> START OF TURN <turn>" once when a normal playable team turn begins. Resolve the team name and turn number from authoritative match state. Respect half/extra-time numbering and skipped or adjusted turns; do not increment a client-side counter. Setup and kickoff bonus actions must not masquerade as ordinary numbered turns.
5. Sequence presentation after the causative action and its dice, movement, injury, and ball resolution. Present TURNOVER before the next team's start splash. Present TOUCHDOWN before subsequent drive/setup presentation; wait for an actual playable turn to show its start splash.
6. Create a new cohesive MUTP splash graphic with distinct turnover, touchdown, and turn-start treatments. Provide clear headline, team identity/icon, and optional reason areas. Keep text as accessible live text rather than baking names, numbers, or reasons into artwork.
7. Reuse the Human/Orc scoreboard helmet graphics, with the blue Human helmet as fallback. Include an explicit replaceable icon slot.
8. Add optional team-colour inputs/tokens and an independently tintable accent region (for example, a ribbon, border, or backdrop). Leave production team-colour lookup unwired. Use neutral MUTP defaults and demonstrate sample colours only in previews/tests.
9. Dim the pitch and block pitch actions. Show turnovers and touchdowns for 3 seconds and turn starts for 1.5 seconds, then fade automatically. Preserve focus and prevent click-through. Choices wait locally as described in [Revised ordering decisions](#revised-ordering-decisions-2026-11-14).
10. Support both coaches and spectators. Deduplicate by stable event identity across delivery retries and reconnect/catch-up; do not replay old splashes on initial load or reconnect. Replays should show announcements when advancing through their events, with seeking avoiding a burst of historical announcements.
11. Preserve a readable announcement and turnover reason in the match log so transient information remains available. Support reduced motion and assistive-technology announcements without relying solely on colour.

## Acceptance Criteria
- A friendly-player Throw Team-Mate collision and a thrown player leaving the pitch each show exactly one TURNOVER with the correct team and cause.
- A failed roll that is successfully rerolled, or a non-turnover failed landing without the ball, does not show TURNOVER.
- Deliberate End Turn shows only the next playable team's start announcement.
- A confirmed score shows exactly one TOUCHDOWN for the scoring team, without a redundant TURNOVER.
- Each real team-turn start displays the correct team name and authoritative turn number, including first turns, half transitions, and adjusted/skipped-turn cases.
- Announcements respect action resolution and drive/setup ordering; rapid computer turns do not overlap, reorder, or drop them.
- Duplicate delivery, reconnect, and initial catch-up do not generate duplicate or stale splashes; replay advancement and seeking behave as specified.
- All three variants use the existing helmet, and preview examples demonstrate the colour scaffold without any production team-colour data integration.
- Long team names, reasons, and narrow viewports remain readable without clipping. Reduced-motion mode, keyboard focus, screen-reader text, and click-through prevention work.
- The game log retains enough detail to understand the announced event after the splash disappears.

## Constraints
- Support browser use on Android, Windows, and Linux.
- Preserve MUTP colours, typography, style, and themes; reuse existing CSS and UI scaffolding.
- Browser V2 is the product runtime. Canonical raster assets, if needed, belong in assets/game and must follow existing packaging conventions.
- Use authoritative match events/state; do not parse human-readable log strings to determine game semantics.
- Backward compatibility with older transcript/protocol formats is not required. Current-version recovery remains required. Do not change rules to manufacture presentation events.
- Create a new implementation branch, preserve unrelated working-tree changes, and follow repository conventions.
- Record the implemented user-visible change under Unreleased in CHANGELOG.md. Update site/updates.json only after merge.
- Do not commit, push, publish, or deploy without explicit authorization.

## Implementation Guidance
- Start by tracing native end-turn/score reports and the Browser V2 presentation queue. Inspect browser-client/src/pitch-playback.ts, use-pitch-playback.ts, presentation-timing.ts, and match-log.ts.
- Represent announcement kind, stable event identity, team identity, turn number, and optional reason as structured presentation data. Carry a structured reason from the server only where existing events cannot reliably express it.
- Separate reusable visual framing from event selection and scheduling. Use a replaceable icon slot and optional colour tokens; confirm the existing team-identity helmet asset before implementation.
- Prepare a reviewable visual preview of all three splashes at desktop and mobile sizes, including neutral defaults and sample future colour accents.
- Explicitly handle score precedence and team-turn boundaries rather than treating any change of active side as a turnover.

## Validation
- Add focused native/protocol tests only where event or reason projection changes, using synthetic matches rather than private production logs.
- Add browser regression tests for classification, ordering, deduplication, start-turn identity/numbering, deliberate end-turn exclusion, touchdown precedence, and replay/reconnect behaviour.
- Exercise rapid computer turns, a pending choice after resolution, reduced motion, keyboard interaction, long team names, and narrow layouts.
- Run the relevant unit/browser suites and required game-server/build checks using the repository's pinned toolchain. Capture visual evidence and record any unverified platform coverage.

## Completion Notes
- Implemented on `feature/match-transition-announcements`; the approved work merged through PR #412 after CI passed. The local and remote feature branches were removed and dev-local was stopped.
- Native transition events, playback scheduling, accessible splash UI, durable log details, and regression/visual coverage are implemented.
- See [the outcome report](match-transition-announcements-outcome.md) for acceptance evidence, validation results, and the dev-local handoff.
## Approved review decisions
- Prominent pitch overlay; slightly dim the whole pitch and block pitch actions. The log need not remain visible.
- Live reading times are fixed. Replay speed scales them. No key, click or tap shortens a splash or gap. Escape still closes an open dialog or Game Menu.
- Reduced motion keeps the same timing. Announce the text once to screen readers.
- Game Menu > Game Settings saves visibility by kind. Hiding a kind closes its active card.
- Initial load/reconnect/hidden-tab recovery establish a baseline and discard historical splashes. Replay advancement presents events; seeking suppresses skipped events.
- Preserve all details in the log. Ordinary rapid computer turns retain ordered splashes.
- Reasons prioritize the confirmed cause and directly affected player, mentioning the initiator when useful. Fuller details remain in the log.
- Reuse Human/Orc scoreboard helmets; blue Human helmet is fallback. Optional colour accents remain unwired to production team data.
- No backward compatibility with older transcript/protocol formats is required; current-version recovery, replay, and deduplication are required.

## Delivery slice
One integrated, independently verifiable slice covers authoritative transition/reason projection, browser scheduling/log/UI, regression and visual evidence, and a running dev-local stack. These changes share one event contract and acceptance boundary.

## Authorization
Create issue and new working branch; implement, self-review, validate, and start dev-local. The owner subsequently approved the result and requested rebasing onto remote main and preparation for merge. The owner subsequently authorized staging/committing, publishing a PR, waiting for CI, merging into main, removing the local/remote working branches, adding the completed-feature tracker entry, and stopping dev-local. Remote deployment remains outside scope.

## Approved banner refinement
- Replace the solid announcement card with a transparent banner over a softly dimmed pitch. Fade the dimming and banner in/out using the dice presentation cadence (200 ms), with a 350 ms clear pause, shortened to 125 ms between consecutive cards. Replay speed scales both timings.
- Reduced motion uses opacity fades. Recovery cancels both fade and pause immediately.

## Revised ordering decisions (2026-11-14)

The maintainer decided these rules. Turn-start, turnover and touchdown announcements are planned to become fully animated splash events (tracked separately), so their timing is now a hard constraint.

### Turn boundaries
1. **Activation.** Decisions that determine *whether* a touchdown or turnover happens are resolved inside the coach's activation, under the normal choice rules, before any splash. Examples: a catch re-roll on a fumbled pass, Apothecary on an injury caused by the action, Argue the Call on a foul send-off, Blood Lust feeding.
2. **End of activation.** The activation ends when the ball carrier ends in the end zone able to score legally, a turnover occurs, or the coach ends the turn. This starts end-of-turn cleanup (server: `StepEndTurn`).
3. **Cleanup: splash first.** The TOUCHDOWN or TURNOVER splash is presented first and plays for its full duration. A touchdown is celebratory and is shown as soon as it occurs.
4. **Cleanup: then decisions.** Decisions raised by cleanup come after the splash. Examples: Star of the Show; a Secret Weapon send-off with Argue the Call, a Bribe or a Bribery and Corruption re-roll. A required choice never interrupts or shortens a splash.
5. **Start of drive (#647).** After setup, kick and deviation, show the kick-off dice, then the event splash, then its choices and effects. Changing Weather has its own subsequent roll and condition splash, even for unchanged weather, before any Nice scatter. Show START OF TURN after the ball lands and any touchback is resolved.

**Both cleanup and kick-off announcements precede their decisions. START OF TURN follows all of them.**

### Timing
- Playback catch-up never shortens an announcement. Its duration is independent of the catch-up rate, and a banner that starts during catch-up keeps its normal length after catch-up ends.
- With the animated splashes from #569, the 3 s and 1.5 s reading times are followed by the 200 ms exit. Reduced motion uses an opacity fade. The clear gap is 350 ms, or 125 ms with the shade held between consecutive cards.
- Catch-up and background processing continue while a splash plays. Kick-off and Changing Weather result splashes hold later moves and dice until exit. Present every queued outcome in order.
- [#648](fixed-splash-durations.md) fixes the live duration for coaches and spectators. Replay speed and seeking remain available.

### Edge cases
- **Off-turn touchdowns** (a ball carrier pushed into the end zone, or a catch from a bounce during the opponent's turn) follow the same order: TOUCHDOWN splash, then cleanup decisions.
- **Touchdown on the last turn of a half** shows the TOUCHDOWN splash and cleanup decisions before any half-time or full-time presentation.
- **Free turns from kick-off events** (server turn modes `BLITZ`, `KICKOFF_RETURN`, `SWARMING`) get no START OF TURN splash.
- **One update carrying both a splash event and a dialog.** For example, the touchdown and the Star of the Show offer arrive together. The client presents the splash before opening the dialog.

### Acceptance additions
- A required choice raised during end-of-turn cleanup appears only after the TOUCHDOWN or TURNOVER splash has finished, including when both arrive in one update.
- A choice resolved inside the activation (for example a catch re-roll) appears before any splash, and the splash then reflects the settled outcome.
- During catch-up, a 3 s TURNOVER or TOUCHDOWN banner lasts 3 s, and no queued move or dice result is skipped to reach a choice.
- Off-turn touchdowns, last-turn touchdowns and kick-off free turns behave as listed above.
