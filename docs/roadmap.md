# MUTP development roadmap

Date: 2026-12-13, updated 2026-12-20. Status: draft for maintainer review. The engine separation strategy and its pre-release gate are [accepted](specs/game-engine-review-adr.md#maintainer-acceptance).

This roadmap orders the major work after the match state overhaul (#611), which is complete. It sets direction and order, not dates. Each stage becomes one or more specs and tickets under [the feature template](agents/feature-template.md) when it starts. BB2025 is the only ruleset throughout.

## Principles

- **Three lanes run in parallel.** Engine, presentation and content, and the computer coach touch different parts of the codebase, so they do not wait on each other. Within a lane, stages run in order.
- **Decide on 3D before drawing perspective art.** The 3D spike comes before the perspective stadium and the team art, because its result decides what that art is.
- **Server authority does not change.** The 3D work is presentation only. The engine, match records and the browser protocol stay as they are.
- **The sprite views stay.** The top-down view and the sprite rendering remain available alongside any 3D view.

## Lanes at a glance

| Lane | Order |
|---|---|
| Engine | 0. Match state overhaul (#611), complete → Hosted rollout (#776, then #777) and 1. Engine separation (#550) → [Match compatibility and recovery before public release](#before-public-release-match-compatibility-and-recovery) |
| Presentation and content | 2. 3D spike and ADR → 3. Old World Classic complete → 4. All teams → 5. Inducements and star players → 6. League teams and match summary → 7. Full 3D view |
| Computer coach | C1. Harness integration → C2. Replay pilot → C3. Imitation baseline → C4. Decision coverage → C5. Reinforcement learning → C6. Tiers and human calibration |

Stages 5 and 6 also need engine work, and they start after stage 1 so the new rules code lands in the separated `bb2025` areas.

## Engine lane

### 0. Match state overhaul (#611): complete

- **Result:** every match uses format-4 storage, and #611, #651 and #682 are closed.
- **Soak:** every budget passed in the second run, after the first run's worker misses were traced to Firebase lookups and fixed (#772, #773). The [soak report](reviews/2026-12-15-integrated-format4-soak.md) covers both runs and their limits.
- **Restore target:** the maintainer approved p99 ≤ 60 ms in each half (decision 29).
- **Full cache:** the [storage gate](specs/match-state-sync-19a-outcome.md) finished a long match with all 32 resident slots occupied.

### Hosted rollout of format 4 (#776, then #777)

- **Goal:** move hosted DEV, and then production, to format-4 storage.
- **Work:**
  - Upgrade DEV with the [hosted upgrade procedure](../deployment/game-service/hosted-upgrade.md), and validate it there (#776).
  - Repeat on production after DEV passes (#777).
- **Note:** the upgrade clears existing matches on that environment. Upgrade the game server before deploying the new browser client.
- **Exit:** #776 and #777 are closed.

### 1. Engine separation (#550)

**Strategy accepted, implementation outstanding.** [ADR 0015](adr/0015-engine-separation.md)
keeps the native executor, continuation stack and single worker. Replace
coupled components selectively across the engine, rulesets and modes,
Teams, match application, presentation, persistence and transport.
BB2025 remains the only production ruleset. The [#792 handoff](specs/game-engine-review-adr.md#acceptance-criteria-and-handoff)
requires an ordered backlog with owners, dependencies and exit checks.

**Before production changes**, preserve #793 and [consolidate the targeted
measurements](adr/0015-engine-separation.md#before-any-production-restructuring)
from #811, #812 and #813 on one clean revision of `main`. Meet desktop
budgets and calibrate a regression rule for every measured operation.
Dependency inventory and test-only work can run in parallel. Both must
finish before the first production change or Maven module extraction.

Follow the [implementation order](specs/game-engine-review-adr.md#implementation-stages).
Start with package tests, shrink named exceptions and extract modules
when their dependencies permit. Freeze [match configuration](adr/0015-engine-separation.md#match-configuration-ownership)
at creation. Check decisions, recovery, presentation and performance on
each slice. Preserve accounts, saved teams and same-build continuity.

Stage 2 evidence for [#825, one worker deadline through nested match work](specs/engine-worker-deadline-outcome.md)
includes the timing dependency inventory and the prior checkpoint comparison.
[The V2 request boundary in #826](specs/engine-v2-requests-outcome.md) records
the authorization, paused choice, retry and recovery checks and the remaining
desktop measurements.

**Exit when all three conditions hold.**

1. The implementation slices have merged. Permanent dependency and behavior
   checks pass with no temporary exemptions. Shared packages reject edition
   imports and tests catch substitutions even when violation counts stay flat.
2. Both [complete matches and the High Kick override](adr/0015-engine-separation.md#proofs-of-separation)
   pass. The synthetic ruleset covers browser play and replay. The smaller
   mode runs interleaved with standard BB2025 on one worker and survives
   restore. Adding the proofs requires only fixtures, registration and
   configuration. Neither mode requires BB2025 edits.
3. The [per-slice checks](specs/game-engine-review-adr.md#checks-for-each-production-slice)
   and final comparisons meet the accepted budgets with no unresolved drift.
   Track deployed GCP DEV separately when available.

### Before public release: match compatibility and recovery

**Entry ends the development reset exception.** This gate is separate
from stage 1 and the hosted format-4 rollout. Block public release until
the maintainer accepts the [compatibility and recovery evidence](adr/0015-engine-separation.md#before-public-release).

- Engine and persistence owners define supported reader and writer versions,
  retention and migration policy. Keep fixtures for each supported writer.
- The match application proves upgrades and interrupted migration for
  pending, active, suspended and finished matches. Verify safe retries and
  preservation of decisions, clocks, outcomes, accounts and saved teams.
- Browser and replay owners demonstrate historical replay, seeking,
  reconnect and access controls across supported versions.
- Operations rehearses a forward upgrade, failed promotion, paired rollback
  and independent backup restoration. Reconcile intervening writes and
  verify recovery time and loss against the agreed targets.

Reopen this gate when a format, rules implementation, compatibility window
or backup dependency changes. See the [evidence checklist](specs/engine-persistence-boundaries.md#draft-roadmap-gate-before-public-release).

## Presentation and content lane

### 2. 3D feasibility spike and ADR

- **Result (2027-01-01):** 3D becomes the default angled view, and the sprite views stay. See the [outcome](specs/pitch-3d-sandbox-outcome.md). [The live 3D spec](specs/pitch-3d-live.md) brings the players, ball and pitch into the match view first, tracked in #899.
- **Why now:**
  - Flat sprites in a panning vanishing-point perspective view stretch, and several attempts have not produced a satisfactory fix.
  - A 3D scene renders perspective correctly from any camera position.
  - Deciding first avoids drawing perspective sprites for about 30 teams and then redrawing them in 3D.
- **Spike scope:**
  - One player from the existing mockups on a basic pitch, rendered in the browser.
  - Panning and zooming at 30°, 40° and 50°.
  - Team colours applied to the model.
  - The top-down sprite view working alongside the 3D view.
- **Questions it answers:**
  - Frame rate and memory on the Android tablet and Windows targets (#330).
  - Which renderer and model format to use.
  - Cost per position for model, rig, animation and team colours, compared with a full sprite set.
  - How assets load and are cached, given the size of the downloads.
- **Exit:** an accepted ADR records the decision. If it chooses 3D, ADRs 0003 and 0011 change in the same PR, because they set DOM/SVG as the renderer.

### 3. Old World Classic complete

- **Goal:** one stadium finished in every view, as the template for later stadiums.
- **Work:**
  - Finish the overhead view.
  - Build the 3D stadium for the 30°, 45° and 60° views.
  - Include the crowd, the rails, and the stands that move with the camera.
- **Exit:** a full match is playable and replayable in every view. The [stadium creation skill](specs/stadium-creation-skill.md) (#619) records the method for the next stadium.

### 4. All teams

- **Goal:** about 30 BB2025 rosters available in the team builder and in matches. Today only Human and Orc are in the exhibition catalog.
- **Work for each roster:**
  - Add the roster to the versioned team catalog.
  - Confirm the engine supports its starting skills, traits and special rules.
  - Create its overhead sprites with the team sprite skill.
  - Create 3D models for its positions.
- **Order:** ship in batches, starting with rosters whose skills the engine already covers.
- **Exit:** every roster can be built, saved, played and replayed. The computer coach plays each one legally.

### 5. Inducements and star players

- **Goal:** coaches buy inducements before a match, including star players.
- **Work:**
  - The pre-match buying screen.
  - The inducement budget. For exhibition matches it comes from the team value difference; league play adds treasury in stage 6. Decide how this budget works without league play before building it.
  - Star players' BB2025 special rules, in `bb2025` packages.
  - Star player art in the format stage 2 chose.
  - Computer coach support for buying inducements.
- **Note:** much of the inducement rules logic came with the inherited engine, so a lot of the work is product flow, star player rules and art.
- **Exit:** every BB2025 inducement and star player available to the supported rosters works in live play, recovery and replay.

### 6. League teams and match summary

- **Goal:** coaches play their league fixtures in MUTP.
- **Work:**
  - A custom team that matches a coach's league roster: SPP, advancements, niggling injuries, missed games, treasury, and team value calculated from them. At first the coach enters it by hand, and MUTP trusts it.
  - A post-match summary: result, MVP, SPP each player earned, casualties and winnings, in a form a coach can copy into their league.
- **Note:** check what the team builder supports today. Progression is outside its current contract.
- **Exit:** a coach can rebuild a developed league team, play a match with it, and record the summary in their league.

### 7. Full 3D view

- **Goal:** the perspective view becomes a fully rendered 3D scene: players, stadium and crowd.
- **Work:**
  - 3D models for every roster and star player.
  - The 3D stadium and an animated crowd.
  - Animations for movement, blocks, injuries and the ball.
  - The sprite views, including top-down, stay selectable.
- **Exit:** a full match and its replay run in 3D within the frame and memory budgets the spike set, on the supported devices.

## Computer coach lane

This lane builds on the #567 harness and [the computer opponent learning roadmap](specs/computer-opponent-learning-roadmap.md), and supersedes that roadmap's note deferring AI work. Its target is four tiers: Bogruk, Improving, Seasoned and Elite. Its method is imitation learning first, then reinforcement learning.

| Stage | Work | Exit |
|---|---|---|
| C1. Harness integration | Bring the self-play harness and `/training` viewer into the main project. They run locally only, with explicit resource budgets. Add pacing and a speed setting (#649). | The harness runs against current `main` and the separated engine. |
| C2. Replay feasibility pilot | Confirm permitted access to FUMBBL replays. For 50–100 BB2025 games, rebuild each decision's state, legal choices and chosen action, and prove they work with the MUTP engine. | Proof that the actions are compatible, or a decision not to use replay data. |
| C3. Imitation baseline | Train on compatible games. Split training and evaluation data by whole games and coaches. Measure held-out agreement and results against Bogruk. | A learned policy that beats Bogruk on independent seed pairs. |
| C4. Decision coverage | Let the learned coach make the decisions still left to Bogruk logic: setup, kick-off events, and later inducements and new rosters. | A fully learned coach for the supported rosters. |
| C5. Reinforcement learning | Self-play against a varied pool: Bogruk, the imitation baseline, earlier versions and newer challengers. Track strength on an Elo ladder. | Measured improvement that is not just exploiting one opponent. |
| C6. Tiers and calibration | Test each candidate tier with players at its intended level. Keep beginner Bogruk available. | Improving and Seasoned tiers released. Elite remains a research target. |

- **Timing:** C1 and C2 can start at any time. Train at scale (C5) only after stage 1 settles the engine, so training is not repeated after the restructuring.
- **New teams and inducements:** they widen what the coach must handle. C4 picks them up as stages 4 and 5 land.

## Throughout

- **Operations readiness:** before league coaches depend on the site, finish:
  - telemetry, storage admission, and failure and rollback boundaries (#38, #40, #45, #46);
  - accounts and profiles (#43).
- **Device validation (#330):** this becomes a hard gate for the 3D stages.
- **Backlog:** work through the `ready-for-agent` backlog between stages.

## Open decisions

1. The memory budget for 3D. Memory has not been measured yet (stage 2, #906).
2. How inducements are budgeted in exhibition matches (stage 5).
3. Whether league teams are entered by hand only, or later imported from a league site (stage 6).
4. Whether replay data from FUMBBL is permitted and usable for imitation learning (C2).
