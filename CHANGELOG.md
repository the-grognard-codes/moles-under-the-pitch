# Changes

## Unreleased

- Quick Snap now lets a selected player enter an empty trap-door square. The match saves the move and roll immediately. If the player falls through, another eligible player can enter the same square and roll again.

- Coaches can confirm an earlier action or read a verified result even when play cannot resume. Conceding now checks the recorded match history first. A failed recovery leaves the saved match intact.

- Match invitations now keep the original play settings, budget and eligible rosters for both coaches through joining and recovery. Later edits to a saved team leave the match teams unchanged.

- The team builder and saved teams now check the ruleset and catalog version on each draft. Owners can still view teams whose catalog is unavailable, without having their roster repriced under newer rules.

- Suspended matches now save temporary stat changes by stable IDs. Recovery checks the saved rules, mode and settings before resuming. **You can no longer resume or concede matches saved with checkpoint 3.** Earlier development result seals are also incompatible. Accounts and saved teams keep their existing formats.

- The server now checks BB2025 rules, team catalogs and match presenters before accepting games. A missing or conflicting registration stops startup and identifies the problem.

- The [desktop performance runner](docs/specs/engine-performance-runner-outcome.md#controls-and-evidence) can compare matches across the BB2025 startup change and lists the affected test fixtures in its report.

- The [desktop performance runner](docs/specs/engine-performance-runner-outcome.md) now averages team timings across four scenario medians so a single slow Human catalog call has less effect and sustained Orc catalog slowdowns are easier to spot.

- The [desktop performance runner](docs/specs/engine-performance-runner-outcome.md) now offers a three-pair comparison for engine PRs and prints a command to recheck each affected workload on its own.

- Computer opponents now take priority over checks on matches waiting for absent coaches. Unchanged checks release their slot immediately, and the daemon stops retrying unrecoverable matches until they leave the inventory. Daemon and worker logs now include UTC timestamps.

- The [desktop performance runner](docs/specs/engine-performance-runner-outcome.md) now compares open PRs or merged revisions on native Ubuntu using a recorded, alternating schedule. It applies the approved Ubuntu limits and can now return PASS for a clean comparison. Reports identify which side exceeded each limit and when to repeat a session.

- During a regular turn or a kick-off Blitz, either coach can now end the blitzer's action if no opponent is within reach. The Blitz remains spent.

- Match requests now share one two-second worker deadline through nested calls and cleanup. If time runs out during a move, the server discards the uncommitted change so a retry can resume from the last saved state.

- A local [engine replay check](docs/specs/engine-recorded-replay.md) now replays a complete synthetic match with recorded coach requests and dice. It checks both coaches’ offers and format-4 history before reporting phase timings.

- Seeded training games now also seed the opening fan and weather rolls. Use `node tools/validation/training-determinism.mjs matrix` to compare seed 42 across worker configurations and locate the first difference.

- Live computer coaches wait for match announcements and pause between decisions. Consecutive walking steps count server response time toward the animation so players move more smoothly. Human coaches can adjust their speed in Game Menu → Game Settings.

- The training benchmark now runs three full Gobbo pairs, shares a configurable 180-second budget between them and reports incomplete comparisons. The command exits 1 for an incomplete comparison and 2 for malformed arguments or an invalid time budget. Training Gobbo confirms kick-off selections as soon as allowed after one pick and skips optional positioning to avoid repeated toggles.

- During animated replays, the header, Game Menu and match log now follow the action shown on the pitch.

- Kick-off dice now fade before the event announcement. Choices and effects follow the card. Changing Weather shows its new sun, rain and snow emblem before a separate weather roll and condition, even when it stays the same.

- Saved formations now require three players on the central line of scrimmage. Older formations automatically move players into position during setup.

- New injury reports show roll modifiers in a consistent order by name. Replays keep the recorded order.

- Match announcements now close automatically after a fixed time. You can still hide individual kinds in Game Settings or change replay speed.

- The random computer coach can take its opening coin toss and play without Bogruk's private strategy data.

- On phones, chat leaves room for a complete short message at each text size when history controls wrap, including after you restore the window or start typing.

- Coaches and spectators can keep watching live matches when their sign-in token expires. Pending decisions still require explicit retry.

- Gameplay requests no longer wait for Firebase. Firebase checks revocation at sign-in and token renewal. Local account and permission changes still apply on the next request.

- The Development page shows the project roadmap.

- Game Log pages support matches beyond 8,192 decisions for all viewers.

- Advance the drive counter only once when a halftime touchdown pauses for Secret Weapon send-offs.

- New matches use format-4 storage for live play, recovery and replay. The cutover clears previous matches and preserves coach accounts, memberships, teams and settings.

- Live matches send changes to coaches and spectators. Joining and repair can still load a snapshot. Older tabs prompt you to reload.

- Update a pushed player's pose as soon as they reach their new square.

- Correct live boards when a periodic match keyframe detects drift, and leave a bounded local diagnostic for the mismatch.

- Spectators can follow each move from public changes, including decisions and splash cues. Coaches and spectators catch up on short gaps from recent records and continue playback through longer gaps in order.

- Load recent Game Log events and chat when joining a match, and fetch earlier pages as you browse. Replay seeks load the history near the selected event. For older servers without a turn index, the replay turn menu fills in as you browse.

- Show the unavailable match view when a coach reconnects to a corrupt record range.

- Keep match expiry time from moving backward when the server clock is corrected.

- Coaches in test-only compact matches now receive per-move changes and can recover missed moves from stored keyframes.

- Require the MariaDB persistence contracts to pass on pull requests that need Java validation.

- Send coaches the changes from each move and their own available actions.

- In the test-only compact match store, full time seals the score and replay history together. Finishing, abandonment and expiry free a recovery slot while preserving the match records.

- Compact match records now preserve turn phases and decision gates through recovery and replay.

- Resume matches saved while waiting for a passing re-roll or an On the Ball decision.

- Keep the next drive’s tracker hidden until the touchdown splash finishes.

- Open results with the full turn list, then load recorded events as you seek through replay or page the Game Log. Compact replays display the recorded action descriptions and turnover reasons.

- The server now requires schema 12. Local game cleanup preserves memberships and expiry acknowledgements.

- Run hosted browser journeys and all four interaction shards on pull requests that can affect the browser.

- Give the Star of the Show re-roll to the scoring team when it scores during the opponent's turn.

- Keep match decisions private to the coach who can act. Waiting coaches and spectators see the normal waiting message, and the shared pitch and replay retain revealed match facts. Both Multiple Block dice pools appear for both coaches and spectators.

- Show halftime after the first half's cleanup decisions are complete.
- Record and announce touchdowns before offering Star of the Show.

- Keep block, blitz, pass and hand-off previews responsive late in matches by skipping the native game log when copying the engine for a preview.

- Keep players, their shadows, selection squares and the ball aligned with the pitch while moving, panning and zooming in live matches and replays.
- Acknowledge an expired match from its lobby card or direct link to remove it for your account across devices. Each coach controls their own listing. The server now requires schema 11.

- Show the remaining resume time for quiet matches in the lobby and explain when a match has expired on its direct link.
- Review animated sprites on a DOM pitch using the live player placement helpers. Retired the development renderer comparison and removed the PixiJS dependency.

- Reduce pitch panning stalls while players and the ball are moving.

- Skip Java Checks for pull requests confined to allowlisted documentation, notes, and Development history. Pushes, manual runs, and other changes still run full Java verification.

- Fix the Windows app picker that could open when running GitHub CLI through the GitHub App wrapper from a worktree.
- Run each server and state-test class in one Java Checks shard. Register new classes from either module in the native shard manifest.
- Retry rate-limited Maven downloads during bootstrap and use the Apache archive as a fallback. Java checks cache the verified ZIP and reuse dependencies after POM changes.

- Play Old World Classic matches inside the Gatehouse stadium in the 90° camera, with team-coloured stands and painted end zones visible from either coach end.
- Support schema version 10 in the dev-local game cleanup command.

- Accelerate live playback bursts from eight queued revisions until caught up, retaining every move and roll while animated splashes play at full length. Required choices wait for queued announcements, including held splashes. Touchdown scores appear with their splash, while seeking and recovery show the current score immediately.

- Retain frozen replay events and transcript records as compact JSON between reads, reducing resident match memory without changing recovery or replay formats.

- Keep active matches resident during result reads and computer inventory checks. Recovery timers back off under pressure and resume when quarantine expires. If a decision exceeds the recovery limit, end the match at its last recorded score.

- Match-memory recovery pauses now cover coach and observer reconnects after OOM; safety tracking never waits on disk, and server size stops have neutral replay attribution.

- End size-limited matches at their current score with a recorded result, evict cold checkpointed engines according to actual history size while preserving the 32-slot ceiling, and briefly pause automatic reloads only after confirmed heap exhaustion.

- Add an experimental Training lab at `/training`, with read-only hosted results viewing and explicit local evaluation controls. Keep optional learning tools separate from normal game startup and document the deferred opponent-learning roadmap.

- Record GitHub App token expiry in UTC, so gh refreshes tokens on time instead of failing with Bad credentials, and add a setup script for running Codex as the app on another machine.

- Park computer coaches while they wait for a human turn, wake them on match changes, and release their engine after 30 idle minutes. Active computer matches expire after one hour waiting for a human decision. Mutually saved matches keep their 30-day retention and release their computer slot until resume.

- Open match tabs show when the server timer abandons a match and disable play on that match.

- Repair stale or missing GitHub App CLI credentials from the token cache and retry interrupted token refreshes.

- Show opposing threat markings for the inspected Charge player after the server accepts their selection.

- Prepare Firebase deploy authentication for repository renames using immutable GitHub IDs. Add an authentication-only check for production and preserve historical links on the Development page.

- Broadcast setup and kick-off adjustments live and save the final formation at confirmation. Coaches and spectators see participants highlighted as they are selected or deselected for Solid Defence, Quick Snap and Charge. After reconnect, clients ignore delayed adjustments that no longer fit the current stage. Both coaches can still propose a save while adjustments are pending. Setup allows 100 adjustments per stage and kick-off events allow 50. Live recovery now requires checkpoint version 7 (r5.4). Older checkpoints return `RECOVERY_UNSUPPORTED`.

- Animate touchdowns, turnovers, turn starts, all 11 kickoff results, weather, half-time, and the end of a match, including concessions. Touchdown splashes name the scorer. Touchdown, half-time, and final splashes show both teams' scores side by side.

- Keep the pitch dimmed between consecutive splashes. Turnover and touchdown splashes get three seconds before fading, and turn-start splashes get one and a half seconds. Splash timings scale with replay speed. Game Settings lets you choose which splashes to show or keep them visible until dismissed. Reduced motion replaces the larger movements with fades.

- Clear consumed reroll dialogs for native callers and engine harnesses without configured skill preferences, including the stale Bone Head choice reproduced by the seeded harness. Configured browser sessions already received this cleanup.
- Repair computer-coach setup when casualties invalidate a saved formation, in normal play and self-play. Bound simulation mock history and diagnostic storage, mark partial training trajectories, and add preview-first cleanup that preserves results and checkpoints.

- Limit each kick-off selection or placement stage to 50 adjustments for every coach; reject extra edits without ending the event, preserve confirmation after reverting an illegal final formation, and let the computer coach finish Solid Defence and Charge without retained plans. Offer Solid Defence placements and swaps only for selected players, including during interrupted stages. End runaway turns with match-specific diagnostics.

- Reject checkpoint diagnostics with missing fixture files and accept the zero-decision baseline regardless of fixture order.

- Report checkpoint p95 only with at least 20 samples and reject incomplete or duplicate diagnostic cohorts.
- Keep the game log to 100 mounted events with accessible earlier, later and latest history controls, resume new events after reading when returning to the bottom with up to one page of arrivals, preserve explicit history pages until Later or Latest, and render settled log dice without hidden 3D faces.
- Accept expanded IPv6 loopback engine health probes, bound dev-local server restart retries to three, and keep fatal log labels separate from protocol names while preserving canonical match ID context.
- Preserve definitive completion rejection codes without publication, and expose terminal completion releases in lifecycle metrics.

- Show the final score while result saving retries automatically, reconnect computer coaches through one retry schedule, and mark inactive matches abandoned without waiting for a coach to return.

- Log match persistence failures with request and SQL diagnostics. Computer coaches reload and retry transient failures with bounded backoff.

- Restore long matches from durable state after a refused checkpoint write. Cold loads defer recording abandonment to the next request, and recoverable final result writes retry with increasing delays without waiting for coaches to reconnect. Deterministic result failures release resident memory and log a terminal diagnostic while preserving the final state.

- Reduce long-match checkpoint pauses by building the recovery journal cursor without decoding the checkpoint just written.

- Restart the dev game server after a fatal engine worker failure. Local health checks now detect a stalled engine, and JVM heap exhaustion leaves a private dump for diagnosis.

- Bound lobby reads with a shared two-request burst, batched storage reads and page budgets. Busy refreshes preserve existing games and selection and wait before sending further reads. Invalid stored matches retain unavailable lobby entries; queued refreshes preserve their cursor and detail options and honor the shared refill delay while earlier reads complete.

- Retry authorized recovery notices on a later worker budget when delivery or notice admission times out, preserving the board and retrying only undelivered recipients.

- Authorize delayed-publication notices against current local permissions and the original token expiry before revealing match activity.

- Deliver queued updates when the next publication has budget. After three attempts with at least 500 ms available, switch to authorized recovery notices that preserve the board and request a fresh view. Coalesced live history recovers through paged transcript reads.

- Keep delayed publication recovery independent per match and send only the latest queued state, preserving chat order without disconnecting viewers for obsolete snapshots.

- Catch up missed match, chat and preparation pushes after an action exhausts its budget, so turn handoffs and final results do not wait for another action or reconnect.
- Firebase authentication now bounds key retrieval, credential refresh and
  revocation checks within one admitted operation. Provider outages fail closed
  and trip a shared circuit breaker so queued requests can continue; existing
  incoming-request freshness and immediate local permission checks are preserved.

- Passive state, chat and preparation updates refresh local authorization in one
  batch and stop at the original token expiry. Provider-only revocation can leave
  passive viewing available until that expiry; incoming provider checks remain
  unchanged, and observed rejection removes subscriptions. Exhausting the actor's
  request budget skips that best-effort push while preserving valid subscriptions.

- Spectator broadcasts exclude actor-only formation controls and block previews.

- Browser worker tasks share a monotonic two-second request budget independently
  of diagnostics. Operational counters include full ingress, decision expiry and
  disconnect cleanup execution, queue wait and budget overruns.

- JDBC work uses deadline-capped connection and network limits, one-second
  session lock waits and a shared outage breaker. Durable retries reconcile lost
  membership, account-creation and skill-preference acknowledgements; refused
  commits remain distinct from unknown commit outcomes. A small bounded pool
  reuses clean read sessions and discards changed sessions before another request.
  Stale idle sessions reconnect before application work; nested recovery loans
  share one probe, and request-deadline expiry preserves write uncertainty without
  opening the database outage breaker.

- Dev-local Hosting uses the stack's verified credentials in an isolated CLI
  configuration, avoiding startup authentication errors from an expired CLI login.

- Added `dev-local --start|--restart --quick` for manual testing with browser
  validation and server test execution skipped. Default starts and deployments
  keep full validation; quick starts do not count as handoff evidence.

- Riotous Rookies receive local `RiotousRookie #n` names without contacting a
  name service. Removed the unused FUMBBL service URL properties and HTTP helpers,
  along with the legacy remote roster-download tool and unused signing keystore;
  MUTP uses its bundled roster data.

- DEV and dev-local diagnostics can collect optional correlated database,
  compression, response queue/write and browser processing traces. Versioned
  capture exports and offline reports show phase timing, history sizes and
  missing or truncated evidence for performance investigations. Detailed tracing
  preserves independent basic timing, outer-phase observations and server logs;
  reports distinguish pending, ineligible and invalid detail evidence. Basic
  timing takes priority over detail traffic; unobserved errors retain unknown
  trace eligibility, and capped span collection uses a per-phase index.

- Gameplay authorization refreshes local identity, account and scopes in one
  database query. DEV diagnostics refreshes no longer rerender gameplay solely
  to update counters and graphs, and pitch hover hit tests are coalesced across
  response commits. Recovery protocol lookups avoid repeated enum-array
  allocations. Server timing logs distinguish local permission
  checks, provider reuse and checkpoint cursor/fingerprint preparation.

- Pitch panning retains the grid in the camera's ground plane and avoids
  unrelated HUD layout measurements. Player cards now use fixed team sides:
  home on the left and away on the right, including replay.

- Added offline review reports for performance captures, with grouped incidents
  and selected timing evidence for support or chat review. Support now explains
  how to capture DEV performance problems and email the exported JSON for review.

- DEV and dev-local matches now offer opt-in frame pacing, network I/O, response
  timing and presentation diagnostics, with configurable scrolling graphs,
  inspection, bounded private capture exports and optional server timing/probes.
  The Debug menu is hidden in PROD.

- Sign-in now offers Google, Microsoft and email links with clearer loading,
  recovery and email guidance. Support includes Microsoft account sign-in help,
  and `/signin` opens the existing sign-in page. Provider buttons use official
  Google and Microsoft icons; site tabs use the approved MUTP favicon.
  Microsoft sign-in targets personal accounts to match the app registrations.
  Sign-in failures show support error codes and record sanitized browser diagnostics.

- Added separate DEV and PROD Microsoft Entra publisher-domain verification files
  to the Hosting artifacts at `/.well-known/microsoft-identity-association.json`.

- Support now opens with topic links, Google and email sign-in troubleshooting,
  and a direct contact route. Sign-in pages link to the help, while existing
  device guidance and the scaling calculator remain available. Sign-in pages
  use clearer 12px button labels and omit redundant labels above their headings.

- The home page now leads with coaching and a three-step route into a match.
  Development combines the project's educational background and searchable merged
  PR history, replacing Updates in navigation while keeping old links working.

- Team Builder now uses a compact workbench with recruitment and resources beside
  the editable roster, a shared budget/validation/save strip, top-level saved-team
  access, and optional kit customization. Validation can jump to affected fields,
  and starting or loading a team protects unsaved draft changes. Formation pitch
  cells stay square and numbered markers fit within them on narrow screens.

- Saved teams can manage three offensive and three defensive deployment formations
  with numbered chits, starter layouts, and a default for each role. Drive setup
  loads the default and offers formation buttons; unavailable players leave holes.
  Computer coaches choose saved formations and complete legal setups.
  Starters include 5-4-2 and 7-2-2 Offense, corrected Chevron Defense, and Anchor
  Defense. Setup selection aligns with the chat/log panels, with Confirm above it.

- Touchdown scores update when the TOUCHDOWN announcement starts; the next-drive
  tracker waits until it finishes. Mandatory decision prompts keep Game Menu and concession accessible.
- Explicitly confirmed Pass actions now offer a small square-targeting toggle,
  supporting empty or occupied targets after planned or completed movement.
- Failed Loner/Pro tests preserve the original dice. Proposed block dice remain
  above prerequisite rolls and reroll choices until the block resolves or is cancelled.
- Bogruk participates in kickoff events and uses Apothecary, Bribe and Argue the Call.
  Random accepts those resources half the time; both keep the least harmful injury result.
- Removed the stray black outline behind both turn counters.

- Non-block dice now show approved event icons and concise result captions, with
  independent icon/text controls in Game Menu > Interface. Preferences apply to
  live play, replay, and recovery; scatter arrows follow the pitch view, and
  casualty rolls show the extra D6 only when it supplies an injury detail.

- Portrait and helmet kit shading now matches player-sprite base tones, including
  the two-tone contrast when primary and secondary use the same palette color.

- Approved Human and Orc portraits and splash helmets now share the production
  team-color masks across the builder and match views, with updated static fallback
  artwork, rich shading, and fixed skin, metal, leather, and spike colors.

- Saved Human and Orc teams can choose primary and secondary kit colors from the
  approved palette, with immediate builder previews. Match artwork uses the colors
  frozen at create/join across play, recovery and replay; older matches retain their
  original artwork.
  Recolorable details include hair ties, shoulder and shoe trim, helmet rims and
  worn helmet paint; exposed metal and facial features retain their materials.
  Reviewed bust masks preserve faceguards, pauldron rims, rivets and leather
  borders while retaining the surrounding primary and secondary kit regions.

- Retired the development-only V1 browser runtime and diagnostic client. Play,
  replay, and maintained diagnostics use V2; public `/play` URLs and existing
  saved-data compatibility are preserved. Existing diagnostic database volumes
  are retained without migration or deletion.

- The match Reconnect control can restore an unavailable view even when its
  WebSocket remains connected, without automatically repeating gameplay actions.

- Added a development-only shared sprite proof with 16 saturated color choices and 16 shades per ramp, all 256 combinations, lineman/halfling/ogre animations and busts, and Human helmet previews. Projected Pixi playback includes both coach ends, pause/step, reduced motion, static fallback and a 22-player comparison. Recorded the authoring/rendering contract for later production team colors and animation integration.

- Added the approved compact horizontal decision prompts, mole artwork, player focus connectors, and preview/confirm interception selection. Player decisions keep pitch navigation available. BB2025 Secret Weapon send-offs now resolve one selected player at a time, retaining bribes after coach ejection and preserving pending choices across recovery.

- Removed support for older Blood Bowl editions from the engine, bundled fixtures,
  and active tools. MUTP now loads BB2025 only; current gameplay and newly created
  replay/recovery records retain the BB2025 implementations.

- BB2025 kickoff events and touchbacks now use pitch selection followed by confirmation.
  Quick Snap locks its participants before movement; Solid Defence keeps players on
  the pitch and supports swaps between selected players. Touchbacks clear the
  recipient selection before the turn begins.

- Added approved horizontal decision-prompt mockups and a reusable MUTP mole/chibi
  artwork template with source images and generation prompts. Production prompt
  integration and Secret Weapon sequencing remain separate implementation work.

- Confirm planned moves, blocks, blitzes, fouls, teammate passes and handoffs by
  doubleclicking or double tapping the selected final destination or target once
  Confirm is enabled. The target-selection click is separate from confirmation.
  Touch input shows Cancel plan; mouse input retains right-click cancellation
  and waypoint undo.

- Browser V2 announces confirmed turnovers with their cause, touchdowns, and numbered
  team-turn starts using dimmed pitch overlays. Announcements support safe dismissal,
  a saved Game Settings preference, transparent banners with smooth fades and a pause between queued announcements,
  a close box when held, reduced motion, replay, and persistent match-log details.
- Bug fix roundup #5: successful movement rolls no longer pause movement;
  partial rerolls animate only the rerolled dice. Resource and player tooltips
  appear above other match elements without duplicate native tooltips, and chat
  closes after sending. Existing weather-dice timing is retained.
- BB2025 now exposes Jump Up block targeting and Punt direction planning through
  the player action controls. Jump Up targets show normal block assists and proposed
  dice for the block following a successful Jump Up. Declared Punt has a separate targeting pop-out with
  a crosshair icon, keeping targeting available after its declaration is spent.
  Kick placement previews belong only to the kicking
  coach, and prone players may declare Throw or Kick Teammate without an available target.
- BB2025 skips pointless Kick choices when both results are touchbacks, applies
  Eye Gouge after qualifying standing push results, and completes On The Ball
  and Pile Driver decisions without consuming an extra limited-action allowance.
- On the Ball uses circular skill prompts and supports a planned path of up to
  three squares per accepted player. Finishing consumes that player's reaction,
  and computer coaches no longer loop between selecting and finishing it.

- The support page now explains desktop, landscape tablet and phone viewing,
  mouse/keyboard and touch input, recommended CSS viewport sizes, and estimated
  hardware for future animated matches. A display-scaling calculator translates
  viewing targets into physical-pixel content areas at 100–200% scaling.

- Signing out from the account menu reliably returns keyboard focus to Sign in,
  including browsers that clear focus when the Sign out button is disabled.

- All Java modules now require Java 21 or newer and compile for Java 21. Build,
  bootstrap, CI and setup use one Java 21 toolchain; historical documentation and
  stored-match compatibility boundaries remain preserved.

- MUTP supports browser clients only. Browser V2 is the standard server runtime.
  Retired clients and their exclusive
  server services, distribution and operational workflows have been removed.
  Existing browser behavior and game rules are preserved. Historical games and
  replays from retired clients are not supported.
