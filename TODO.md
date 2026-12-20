# TODO

The **2026-10-28 backlog review** closed 29 completed and six superseded GitHub
issues at the owner's request. Exactly 25 issues remain open for manual review;
see the [audit and closure outcome](docs/reviews/open-issue-audit-2026-10-28.md).
The older notes below are historical context, not the current open-issue inventory.

- [ ] **Review storage for unfinished game setups.** Review how partially completed setups are stored, recovered, and associated with their coaches, and define how abandoned setups should be handled. Deferred from the current game-list and UI changes.

- [#49 Recovery stress-run investigation](https://github.com/the-grognard-codes/fumbbl-rebuild/issues/49): the local Windows/Java 21 run reported an empty-action state after 4,222 seconds; CI passed. Determine whether the stress helper or native engine caused it. Preserved from the m6 worktree note.

- [#161 Fully fleshed-out weather icons](https://github.com/the-grognard-codes/fumbbl-rebuild/issues/161): create cohesive MUTP artwork for Nice, Blizzard, Rain, Heat and Sunny, with transparent exports, canonical provenance and synced runtime assets. Existing desktop sprites are interim artwork; this is deferred to a future art task.

The popup on pretty much any UI selection.

Player facing and sprites

Future stadium art: replace the current generic crowd marks with per-team crowd palettes and character sprites. Keep structural stands, railings, and walkways as a separate reusable layer; team-specific crowd art should be selected from authoritative match team identity, wrap all four sides and corners at both camera ends, and leave space at the sideline for cheerleaders. Preserve world-space scrolling and top-down visibility.
The approved `stadium-v1.png` source contains painted spectators. Runtime now clips that source to turf and draws structural stands and crowds separately; a future replacement should supply a turf-only source file to simplify maintenance.

Kick button doesn't pop up on screen.

Move the ribbon directly below the pitch, move the dugout below it.

Remove the select word from the kickoff event list of choices.

Considering the current view (see attached screenshot), each team's dugout should have a button to expand it tray style upward overlapping the pitch.  This should display all players either in reserves, knocked out, removed for casualty, or sent off.  A new category in the dugout for sent off should be created.   A second button should hide the dugout entirely

Retrospective
High — repeatable signed-in acceptance: Browser protocol fixtures and native tests covered many roles, but no safe automated local identity flow existed for the real Firebase auth gate. The final three-person review therefore depends on interactive account access. Add a documented local auth-emulator or scoped test-identity path that exercises the same server admission rules without retaining credentials in the repo. Its completion criterion is a two-coach plus spectator run through the real browser endpoint and durable store.
Medium — generated fixture provenance: The 22-player browser fixture is an exact output of SetupSessionTest. Editing its art directly caused the first Java 21 PR check to fail after several minutes. Keep native snapshots generated, and put visual-only variants in the browser test as done in #78. A fast fixture parity check before the full target build would surface this in seconds; the existing CI check remains the final guard.
Medium — representative visual state: The first integrated action capture had only two placeholder players and no history, which made art and layout differences look larger than a crowded match. Keep one labeled native 22-player capture and one action/route capture at the target viewports as review evidence. The new viewport assertion waits for marker transitions to settle before capturing or checking Fit.
Low — local Java verification: The project-local Maven bootstrap was absent in this worktree, while the global Maven cache could not resolve dependencies in the sandbox. A reusable JDK 21 Docker test target with the existing BuildKit Maven cache would make focused native checks faster to invoke. The temporary test container used here passed the four route scenarios; CI completed the full Java target gate.


------------
Old notes, need refirement
Spectator links.

Rework the molesunderthepitch.org site to include new image assets.

Make the grognard a player type section, show stats, etc. like the old site.

Allow people to customize their coach avatar.

The site should feel like a late 90's early 2000's site.  Functional, and before the era of tons of live, moving content.  

Microsoft Auth login through Firebase

-------------


Percentage calculation / success engine.

A Settings menu in the bottom right.

It should include options such as:

Mutual Save Request
Concede option.
Game Log Verbosity
Show key bindings
Add keyboard shortcuts

Additional Settings popup which will be a placeholder for now for changing various aspects of the gameplay and UI.


One side task - we need to allow players to define their player name in the pre-match screen.  This will later be revised to an actual username, but for now a simple manual defined name is fine.


Cleanup all old rosters and existing games.

Need to be able to drag players around the pitch during the setup sequence.

Add stylized graphical popups rather than menu buttons for events such as kickoff heads/tails choice, receive/kick decision, whether to use a skill such as dodge or tackle.  Also need dice "rolled" and appearing on the game area, which are selectable when appropriate for actions like blocks.  Also need a safety check for a player selecting a "Both down" or "Attacker down" result when it may be a misclick (a "better" die could be selected not resulting in a turnover).  This also includes using various rerolls, unique star player abilities, and apothecary.

Setup a most basic AI player, add AI opponent option when creating a game.  It can just take random plays for now, just to move the game along.  Needs to be a separate server, we will train it on replays later.


The following message appears if the game service is down then comes back up while you have authed.  It will show connected, disconnect option for the button, but also show TRANSPORT UNAVAILABLE

Choose to receive or kick
is shown even for the team that lost the flip


Retire in full /browser/v1, moving any tests, proof of recovery validation, etc over to v2.

GitHub Issues is the primary tracker for newly scoped work. Keep this Markdown
file as the local design and handoff mirror, with issue links and matching status
once an entry is published. The detailed backlog below was migrated to GitHub
Issues on 2026-09-26 after review.

- [ ] **M5 authoritative success percentages.** ([GitHub issue](https://github.com/the-grognard-codes/fumbbl-rebuild/issues/37)) Add a reviewed, versioned
  `/browser/v2` contract for any per-step or whole-path success percentage shown
  on the DOM/SVG movement overlay. Define whether each value includes rerolls,
  distinguish it from a dice target such as `3+`, and verify the calculation
  against BB2025 engine cases and actor/spectator projections. Until the server
  supplies this information, omit percentage labels from the live client; do
  not derive odds from the local parity preview's illustrative risk colors.

- [ ] **R4 storage admission policy.** ([GitHub issue](https://github.com/the-grognard-codes/fumbbl-rebuild/issues/38)) Define the configured FUMBBL-owned
  storage roots and enforce the requested 5 GiB per boot-disk admission cap
  before a new durable write. The policy must account for match results,
  recovery checkpoints, future transcript/chat records and database overhead
  without deleting accepted history, backups, database volumes or retained
  synthetic evidence. It must fail closed with a distinct retry-safe response,
  record usage/rejection metrics, and be characterized against an isolated
  MariaDB volume. Shared operating-system, unrelated service, and MariaDB log
  use must not be attributed to FUMBBL without an explicit storage-root mapping.

- [ ] **R4 concurrent-match envelope.** ([GitHub issue](https://github.com/the-grognard-codes/fumbbl-rebuild/issues/39)) Measure the current single-worker
  runtime under a declared mixture of 32 resident active matches, reconnects,
  durable checkpoints, slow recipients and completed-session release. Record
  queue delay, p95/p99 accepted-action/reconnect latency, heap/RSS, CPU,
  MariaDB/container resource use, failures and cleanup. This measurement does
  not authorize parallel per-match mutation or multi-instance ownership.
  Eight interleaved baseline/integrated captures are delivered; see [results](docs/specs/engine-worker-concurrent-match-envelope-outcome.md).
  Full pinned verification remains failed in the cold Firebase spike; see [final review](docs/reviews/2026-11-11-pr521-final-review.md).
  Healthy latency targets failed; independent review and [performance follow-up #520](https://github.com/the-grognard-codes/fumbbl-rebuild/issues/520) remain open.

- [ ] **R4 operational telemetry and procedures.** ([GitHub issue](https://github.com/the-grognard-codes/fumbbl-rebuild/issues/40)) Export the existing
  lifecycle/transport/storage counters through a reviewed local metrics surface,
  define logs, dashboards, alerts, accountable responders, retention and
  runbooks for the future centralized logging/metrics stack. Keep endpoints,
  credentials, alert destinations and deployment integration out of scope until
  production operations are explicitly authorized.

- [ ] **R4.1 mutual save and restore.** ([GitHub issue](https://github.com/the-grognard-codes/fumbbl-rebuild/issues/41)) Complete and accept the deliberate
  two-player save/resume experience after the MVP: consent/reject/cancel controls,
  durable compatible checkpoint, paused/rebased clock, 30-day saved-match window,
  restart/backup recovery and a real browser/MariaDB save-resume journey. Track an
  ordinary disconnected original player separately and allow recovery for only 24
  hours from that disconnect; it must remain a deliberate two-player choice rather
  than a disconnect outcome. Coordinate its retained state and replay coverage
  with `browser-client/replay-transcript-chat.md`.

- [ ] **Versioned complete transcript and match chat.** ([GitHub issue](https://github.com/the-grognard-codes/fumbbl-rebuild/issues/42)) Replace replay format 1
  through a reviewed format/migration boundary that records accepted action
  intent, authoritative dice/report outcomes, revision snapshots and durable
  timestamped player chat. Remove obsolete format-1 replay artifacts/reader as
  part of build-phase migration; provide the same authoritative information to
  players and spectators, let players control live spectator subscriptions only,
  make every completed replay public, preserve exact retries and server-side
  authorization, and do not treat browser-local sample chat as authoritative.
  See `browser-client/replay-transcript-chat.md`.

- [ ] **R3-A account lifecycle and profile capability.** ([GitHub issue](https://github.com/the-grognard-codes/fumbbl-rebuild/issues/43)) Before exposing
  persistent user-owned teams, profile avatars, custom display names, or other
  account data, define and implement the owner-operated lifecycle: audited
  administrator grant/revoke and disable/revoke actions; account deletion,
  anonymization and retention rules for identity links, teams and profile
  assets; credential review/rotation cadence; and a tested operational runbook.
  Keep Firebase identity verification separate from application authorization,
  never self-grant privileged scopes, and preserve membership/recovery records
  according to the approved retention policy. This must be a versioned,
  projection-safe change; it does not authorize a public admin route or alter
  existing accounts now.
- [ ] **R5 non-blocking follow-up: full Slice 2 browser completion test.** ([GitHub issue](https://github.com/the-grognard-codes/fumbbl-rebuild/issues/44)) R5 is
  accepted as complete and this item does not block R6 or other future work. After
  an approved versioned `/browser/v2` completed-result/replay surface exists,
  repeat the separate current-version restore acceptance with two independent
  sessions for the original fixture users. Verify both users' paused-decision
  projections and completed result/replay, direct data parity, authorization
  denials, retained exact-request reconciliation without re-execution, and one
  authoritative post-restore continuation. Keep restore-time equality separate
  from intentional later changes, retain the backup and restored environment,
  and do not substitute mocked browser responses for the live completed-replay
  check.

- [ ] **R5.1 operational failure and rollback boundaries.** ([GitHub issue](https://github.com/the-grognard-codes/fumbbl-rebuild/issues/45)) This is deferred,
  non-blocking follow-up work. Schedule it after the planned review and any
  significant, explicitly versioned game-engine changes, then select and document
  the new current compatibility tuple before creating or choosing its retained
  backup. Do not reuse the r4.1 fixture merely for convenience, convert historical
  checkpoints without a supported requirement, or upgrade active matches in
  place. Using new isolated copies, identify the actual supported migration path;
  same-version restore has no migration, and an unsupported predecessor path must
  be recorded as such. If marker-5-to-6 or another predecessor migration remains
  supported, interrupt it between meaningful durable steps and prove that MariaDB
  DDL commit behavior leaves a state that safely completes or fails closed without
  serving matches. Exercise genuine bounded backup-output and database-storage
  exhaustion without filling the host or retained volumes. Verify controlled
  persistence uncertainty and retry/recovery, then demonstrate rollback by
  restoring a named pre-change backup into another fresh destination. Record the
  exact backup boundary, later writes that rollback loses, the traffic-stop point,
  and when forward recovery is required. Preserve every accepted restore, failed
  exercise environment, backup, volume, and synthetic fixture.

- [ ] **R5.2 final runbook and closure rehearsal.** ([GitHub issue](https://github.com/the-grognard-codes/fumbbl-rebuild/issues/46)) After the engine/runtime
  compatibility re-baseline and R5.1 exercises, consolidate all R5 slices into an
  operator runbook and acceptance matrix. Perform another create-only restore of
  the selected current-version backup into an empty, non-aliasing local destination
  with the compatible immutable runtime. Record restore duration, exact commands,
  tool/runtime/database versions, configuration references, fixture hashes,
  integrity and direct-data comparisons, all six operational exercises (database
  outage, partial migration or an explicit unsupported determination, full disk,
  ambiguous commit, process restart, and rollback), and the precise rollback
  boundary. Reconcile the retained exact request without re-execution and complete
  the deferred two-user paused/completed browser verification only after the
  approved UI surface exists. Scan reviewable evidence for credentials, bearer
  tokens, private recovery material, and private dice. State that support covers
  only the tested tuple; do not claim historical conversion, another M4 gate, or
  public-service readiness from this rehearsal.


- [ ] **Containerized deployment parity across local, DEV, and PROD.** ([GitHub issue](https://github.com/the-grognard-codes/fumbbl-rebuild/issues/47)) Replace
  the native nginx/systemd JVM deployment candidate with a reviewed containerized
  deployment approach. Build versioned Java and nginx images through the same
  pipeline and promote the same immutable artifacts between environments, keeping
  environment-specific configuration and secrets external. Decide whether Java
  and nginx should use separate containers; the current combined image is a local
  test fixture, not a production deployment artifact. Cover persistent MariaDB
  and backup storage, private backend networking, TLS renewal, health checks,
  resource limits, rollback, and active-match drain/compatible-runtime handling.
  Validate local-to-DEV-to-PROD parity without resetting retained data or upgrading
  active matches in place. This is future work only; public deployment and
  infrastructure changes require separate authorization.
