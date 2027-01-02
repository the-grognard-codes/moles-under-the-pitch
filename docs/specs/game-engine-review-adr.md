# ADR request for engine separation and overhaul

**Accepted as [ADR 0015](../adr/0015-engine-separation.md) on 2026-12-20.**
See [maintainer acceptance](#maintainer-acceptance) and [remaining handoff work](#acceptance-criteria-and-handoff).

The maintainer agreed the scope on 2026-12-16 in the
[review map](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/550), [initial direction](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/550#issuecomment-7761571477)
and [game mode clarification](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/550#issuecomment-7761689278).
The [maintainer’s design decisions](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/792#issuecomment-7881747414)
guided [PR #815](https://github.com/the-grognard-codes/moles-under-the-pitch/pull/815).
The [measurement baseline](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/785) reviews [c8aa8a009](https://github.com/the-grognard-codes/moles-under-the-pitch/tree/c8aa8a009) on 2026-12-16.

## Objective

Choose how to separate the shared engine, rules, match application, persistence,
presentation and transport. Identify where teams meet those areas. A new edition
or mode should need only registration and configuration changes outside its own
implementation. Decide how to demonstrate and enforce that property without
losing server authority, correct outcomes or recovery.

The review ends when the accepted ADR merges and the ordered
implementation backlog is linked. [Roadmap stage 1](../roadmap.md#1-engine-separation-550)
continues until the implementation slices merge and enforcement passes. Neither
the request nor the measurements authorize production changes.

## Context and evidence

Use the [baseline and reproduction instructions](game-engine-review-outcome.md)
for all investigations. Record the actual revision, path and line for each
finding. For a different revision or area map, identify the change and repeat
the relevant measurements before comparing results.

[ADR 0013](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/docs/adr/0013-application-seams.md#L10-L39) describes conceptual
application seams around the existing rules engine. Today the match application
both adapts rules and reports presentation events. For example,
[SetupSession](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/match/SetupSession.java#L177-L218) overrides the
[GameState observer methods](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/GameState.java#L60-L74), and
[ReactiveDecision](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/match/ReactiveDecision.java#L53-L54) inspects a specific
BB2025 Step. The provisional graph has paths in both directions among all seven
areas. An import cannot tell us whether a dependency is necessary, when it runs
or which tests protect it. Trace those questions before committing to boundaries
that affect saved matches, the browser protocol and future rules work.

### Match configuration ownership

The [accepted ownership model](../adr/0015-engine-separation.md#match-configuration-ownership)
explains how one immutable match configuration governs all four consumers.

A **ruleset** defines the mechanics of an edition. A **game mode** varies play
within a ruleset, including pitch dimensions, player limits and turns per half.
**Competition configuration** supplies league choices such as eligible rosters,
budgets and skill allowances. Together they determine a **match configuration**.

```mermaid
flowchart TD
    E[Shared engine]
    R[Ruleset definitions]
    M[Game mode definitions]
    C[Competition and league configuration]
    V[Validation and configuration resolution]
    F[Immutable match configuration]

    R --> V
    M --> V
    C --> V
    V --> F
    F --> E

    E --> S[Match execution]
    E --> P[Persistence and recovery]
    E --> A[Available actions]
    E --> D[Presentation data]
```

Explain who validates inputs, rejects unsupported combinations and freezes
the configuration, when that happens and how execution, recovery, available
actions and presentation use it. If league settings
change between save and resume, the existing match keeps its geometry, offers
and limits. A new match uses the revised settings. The arrows describe how
settings reach consumers. Explain how recovery avoids relying on a league's
current policy.

## Scope and deliverables

GitHub owns assignment, state and blockers. Codex leads this workstream by
default. The six investigations directly after the baseline can run independently.

| Investigation | Prerequisite | Evidence needed |
| --- | --- | --- |
| [Establish the review specification and baseline](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/785) | None | This request, reproducible measurements and an editable provisional area map |
| [Assess effective BB2025 rules coverage](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/786) | Baseline | [Measured reach, assertions and gaps](engine-rules-coverage.md) and [minimum protection for moves, Step splits and boundary changes](engine-rules-coverage.md#minimum-protection-before-each-change). [Outcome and validation](engine-rules-coverage-outcome.md). |
| [Prove deterministic cross-build comparison](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/787) | Baseline | [Controlled Windows runs and diagnostic request replay](engine-build-comparison.md) matched across the named builds. Modifier ordering limited the original default JVM comparison. [#803 fixed the order for new reports](engine-build-comparison-outcome.md#modifier-order-in-injury-reports). [Mutation and validation](engine-build-comparison-outcome.md). |
| [Audit explicit ruleset dependencies and registration](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/788) | Baseline | Reconcile the 45 files. Trace selectors, discovery, validation and dispatch through Java and browser code. Give each dependency an identity and disposition. |
| [Audit implicit ruleset and game mode assumptions](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/789) | [Explicit audit](engine-explicit-ruleset-dependencies.md) | [Fixed values, regions, orientation, setup, saved formations, decisions and league constraints](engine-implicit-ruleset-assumptions.md), with separate browser and computer player inventories and [two proof cases](engine-implicit-ruleset-assumptions.md#proof-cases). [Verification and outcome](engine-implicit-ruleset-assumptions-outcome.md). |
| [Review engine composition and application boundaries](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/790) | Baseline | Finalize areas and allowed directions, rerun the tool, trace representative decisions and inventory inherited FUMBBL infrastructure and modernization opportunities. See the [review](engine-structure-review.md) and [measurement rerun and outcome](engine-structure-review-outcome.md). |
| [Establish persistence, recovery and upgrade boundaries](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/791) | Baseline | Assess compatibility and version pins, same-build continuation after configuration changes, and the upgrade and rollback policy. Draft the release gate. |
| [Measure performance and choose a regression check](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/793) | Baseline | [Calibrate the coach-offer median on the merge base](engine-performance-baseline.md#reference-and-procedure) alongside the ADR checks. [Sensitivity and limits](engine-performance-baseline.md#sensitivity), [outcome and replay follow-up](engine-performance-baseline-outcome.md), [five-recipient delivery investigation](live-delivery-latency.md). |
| [Replay recorded dice and both coaches](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/811) | Baseline | [Portable corpus and adapter](engine-recorded-replay.md) for format-4 comparisons, with [checkpoint evidence, phase sensitivity and limits](engine-recorded-replay-outcome.md). |
| [Decide the separation and overhaul strategy](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/792) | Coverage, comparison, implicit audit, composition, persistence and performance | Synthesize all eight evidence tickets into an ADR, obtain independent feasibility review and maintainer acceptance, then hand off the backlog. |

Exclude production refactoring, tuning, parallel match execution, new playable
editions or modes, presentation for other pitch sizes, general browser redesign,
historical migration during development, deployments, resets and hosted rollout
housekeeping. This baseline adds no CI gate or violation policy.

## Required decision content

- Specify ownership, allowed imports, registration, discovery and failure handling.
  Keep BB2025 as the only supported production ruleset. Reject unsupported input.
  Keep the server authoritative, shared browser behavior ruleset-independent and
  specific interactions and presentation isolated. Keep Java, Maven, MariaDB and
  the current browser stack unless a separate technology decision changes them.
- Address [publication](../adr/0001-active-match-publication.md),
  [pitch and orientation](../adr/0003-coach-oriented-angled-pitch.md),
  [local authorization](../adr/0005-bounded-provider-revalidation.md#pushes),
  [single-worker execution](../adr/0006-single-engine-worker.md),
  [turn presentation](../adr/0007-server-owned-turn-sequence-presentation.md),
  [staged placements](../adr/0008-staged-placements.md),
  [team validation and ownership](../adr/0009-account-owned-match-ready-teams.md),
  [protocol versioning](../adr/0012-versioned-browser-protocol.md),
  [application seams](../adr/0013-application-seams.md) and
  [match state and live sync](../adr/0014-match-state-records-and-live-sync.md).
  Resolve conflicts explicitly. Define a regression check for each slice against
  the [worker limits](../adr/0006-single-engine-worker.md#aggregate-budget)
  and [storage and delivery budgets](../adr/0014-match-state-records-and-live-sync.md#budgets).
- As required by [#792](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/792),
  preserve #793 and require a consolidated baseline on one clean revision
  of main after #811, #812 and #813 and before any production restructuring.
  Specify the targeted measurements, treatment of unreliable results and
  response to cumulative regressions.
- Choose package tests, module boundaries or a combination. Name each temporary
  exception, reject new dependencies even when another disappears and retire
  exemptions as they are removed. Define repeatable behavioral checks before moves.
- Explain how team drafts and existing saved teams are validated outside
  a match and how competition eligibility is checked at entry. Team creation
  selectors for rulesets, modes and leagues are outside this workstream.
- Distinguish incompatible build-phase upgrades from ordinary retention.
  An explicit upgrade may reset active, saved and finished matches, history
  and replay. Protect accounts, saved teams and unrelated data. Preserve
  same-build save, recovery, retry, reconnect and replay. Reconcile the
  [stored-format invariant](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/docs/agents/architecture-map.md#L83-L88)
  and [format policy](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/docs/adr/0014-match-state-records-and-live-sync.md#L206-L210).
  Define failure handling, backup and paired rollback before any reset.
- Require a separate roadmap gate before public release. End the build-phase
  exemption there. Require durable versioning and compatibility, upgrades,
  rollback, saved-match migration, historical replay and validated backup and recovery.

### Two proofs for the implementation backlog

1. Play a complete match under a synthetic, test-only ruleset on the standard
   26 by 15 pitch. Vary mechanics, player limits and decisions. Verify registration,
   dispatch, offers, execution, save and recovery, presentation and replay.
2. Play a complete server-only match under a test mode on BB2025 with a smaller
   pitch, fewer players and fewer turns. Include save, restore and match records.
   On one worker in one process alternate its decisions with a standard match
   through setup, play and period boundaries. Restore one match and continue
   both. Compare regions, limits, offers and recorded outcomes with isolated
   controls to catch leakage through globals, factories or caches.

Order the changes that remove fixed values from the engine and BB2025 rules
before adding the proofs. Verify that adding either proof then leaves shared
code unchanged outside registration and configuration, and adding the mode
also leaves BB2025 rules unchanged. Sevens is a future example. Its presentation
may need significant changes and stays outside this review.

## Risks and mitigation ownership

| Risk | Consequence | Evidence or control | Owner | Remaining limit |
| --- | --- | --- | --- | --- |
| The package search misses a fixed assumption | A new mode needs shared edits | Explicit and implicit audits plus both proofs | Rules audit and strategy authors | The smaller mode does not test browser layout |
| A refactor preserves imports but changes outcomes | Decisions or replay diverge | Asserted coverage, controlled comparison and negative controls | Coverage and comparison authors | Seeds reach only some paths |
| A moved class or changed league affects restore | Resumed matches fail or change | Version inventory, restore scenario and paired rollback | Persistence author | Release compatibility needs its own gate |
| A change slows the single worker | Other matches wait | Repeatable measurements and a slowdown control | Performance author | Local measurements cannot establish hosted performance |

## Alternatives and accepted direction

Compare in-place refactoring, selective replacement, boundary and test hardening,
and a full rewrite on the same evidence for correctness, maintainability, cost,
performance, regression exposure, recovery and delivery risk. Retain inherited
code on merit. Consider [#790's trade-offs](engine-structure-review.md#decisions-to-take-to-792).

The [design record](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/792#issuecomment-7881747414)
summarizes the choices through the second review. The
[accepted strategy](../adr/0015-engine-separation.md#alternatives-considered)
sets the following direction for implementation.

- [Selective replacement](../adr/0015-engine-separation.md) with explicit
  registration, package tests followed by progressive module extraction
  and permanent structural and behavioral checks.
- Freeze resolved settings and versioned identities at match creation.
  Look up catalogs for new and existing teams independently of matches.
  Keep shared staging safeguards and the narrow revocation exception for
  standalone staged frames. Test a [High Kick override](../adr/0015-engine-separation.md#proofs-of-separation)
  separately from the configuration-only mode.
- Use stable domain IDs, record the writer build and version affected
  contracts independently. Allow a separately approved clean start without
  existing matches or replays. Defer historical compatibility and conversion
  decisions to the pre-release gate.
- Use the [reference machines](../adr/0015-engine-separation.md#reference-machines)
  and calibrated checks below to detect both individual and cumulative drift.

## Maintainer acceptance

On 2026-12-20 the maintainer approved the [final text at `a989d3aec`](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/a989d3aec887364056124594ab448b8790ac8a6d/docs/adr/engine-separation.md)
in conversation with Codex about PR #815. The maintainer wrote “I approve the
final ADR.” This includes the staging clarification after the
[third review](https://github.com/the-grognard-codes/moles-under-the-pitch/pull/815#pullrequestreview-6428751674).
The rules session declares stage kind, completion behavior and legality
checks. The application enforces the limits and restricts staging to
positions and selections. Stage 4 must reject a procedure that stages dice rolls.

This approves the design recorded in [ADR 0015](../adr/0015-engine-separation.md).
PR approval and merge, implementation, deployment and any data reset remain
separate decisions. The [architecture map](../agents/architecture-map.md#invariants-to-check-in-review)
and the following decisions reflect this acceptance.

- ADRs 0001, 0005, 0006 and 0008
  distinguish [staged frames from state pushes](../adr/0015-engine-separation.md#staged-placements-and-revoked-access)
  and explain the local revocation window. ADR 0008 also distinguishes
  BB2025’s stage table from the shared criteria and technical limits.
- ADRs 0003 and 0007 distinguish the standard pitch and BB2025 phase
  mappings from shared geometry and phase contracts.
- ADRs 0009 and 0013 cover catalog lookup for new and existing teams,
  competition eligibility, configuration ownership, the selected rules
  session and separate public and private projections.
- ADR 0012 continues to govern the versioned V2 boundary.
- ADR 0014 limits the [development exception](../adr/0015-engine-separation.md#a-reset-requires-its-own-approval)
  to separately approved match data resets.

## Implementation stages

Use the [delivery order](../adr/0015-engine-separation.md#delivery-order) when
writing the backlog. Stages 0 and 1 may run in parallel. Stage 1 changes
tests only. Start stage 2 and any module extraction only after both exit.
Later stages build on the preceding stage's verified contracts. Extract a
module as soon as its dependencies permit within those limits.

| Stage | Owner and work | Exit evidence |
| --- | --- | --- |
| 0 | Measurement owners and maintainer consolidate #811, #812 and #813. | [One clean baseline](../adr/0015-engine-separation.md#before-any-production-restructuring) with desktop budgets met, separate host results and a calibrated method, trial count and limit formula or decision rule for every operation. |
| 1 | Engine and test maintainers inventory current dependencies and add missing behavioral tests. | Equal-count substitutions fail. Focused fixtures catch changed outcomes and resume every affected pause. |
| 2 | Worker, transport and team owners separate deadlines, transport adapters and team serialization. | One absolute deadline survives nested work. Existing accounts retain access. [Pre-change team fixtures](../adr/0015-engine-separation.md#team-validity-and-competition-eligibility) pass across all four formats. |
| 3 | Engine owners supply the contracts. Startup registers providers and injects catalog lookup into Teams. The application freezes the configuration with policy validated by Teams. | Validate new drafts and all four saved formats without a match. Check missing, retired and mismatched catalogs. Invalid bindings fail. Creation, joining and cold restore agree after a league edit. Keep competition policy out of the engine and application imports out of Teams. |
| 4 | Rules and application owners move decisions, phase mappings and [staging declarations](../adr/0015-engine-separation.md#staged-placements-and-revoked-access) into the selected rules session. | Compare dispatch, actions, actors, clocks, rolls, markers and ordered outcomes. For setup, event selection, Solid Defence, Quick Snap and High Kick, verify limits, stage endings and legality checks at the limit and on forced confirmation. Reject a test declaration that stages a die roll. A trap-door move that can roll dice stays durable. |
| 5 | Presentation, publication and storage owners register edition presenters and separate projection, commit and delivery. | One durable result, no publication after rollback, exact retry after an uncertain commit, private offers and bounded reconnect repair. Only staged frames bypass local refresh. |
| 6 | Engine and BB2025 owners replace fixed geometry and regions, then setup and player limits, then period lengths and thresholds. BB2025 declares the High Kick procedure at the kick-off result extension point with its existing default. | Check coordinates, setup, formations, transitions and record indexes against the same settings in both layers. Verify standard kick-off dispatch, offers, rolls, recovery and outcomes before and after extraction. |
| 7 | Browser and computer coach owners register specialized interactions and supported combinations. | Test live, spectator, reconnect and replay behavior. Reject unsupported computer matches before creation. |
| 8 | Engine, rules, Teams and browser owners add the [two complete matches and separate override](../adr/0015-engine-separation.md#proofs-of-separation). | Both matches finish using the normal team validator. The override resumes at its own choice, drops unconfirmed placements on cold restore and records confirmation once. Each diff changes only the fixture, registration and configuration. Neither mode changes BB2025. |
| 9 | Module owners finish Maven extraction and remove remaining architectural exceptions. | The build and permanent dependency and behavioral checks pass with no temporary exemptions. |

[Stage 2 saved teams and preparation evidence (#827)](engine-team-data-outcome.md)
covers the original documents, owner edits, rejected writes and prior checkpoint.

[Stage 3 startup registration evidence (#828)](engine-registration-outcome.md)
covers the BB2025 inventory, opening sequence, paused choice and mid-match restore.

[Stage 3 team catalog evidence (#829)](engine-team-catalogs-outcome.md)
covers versioned pricing, ownership, editing, entry budgets and saved formats 1–4.

[Stage 3 stored identities and compatibility evidence (#830)](engine-stored-identities-outcome.md)
covers temporary modifiers, continuation keys, writer provenance and independent format checks.

[Stage 3 match configuration evidence (#831)](engine-match-configuration-outcome.md)
covers invitation terms, eligibility, private preparation versions and cold restore.

[Stage 3 recovery evidence (#832)](engine-match-recovery-outcome.md)
covers private retries, result and replay access, verified concession and failed restores.

[Stage 4 decision evidence (#833)](engine-rules-decisions-outcome.md)
covers both coaches and the spectator, ordered block targets, reaction expiry and prior checkpoints.

[Stage 4 staging evidence (#835)](engine-rules-staging-outcome.md)
covers procedure declarations, adjustment limits, forced confirmation and durable Quick Snap trap-door entries.

### Checks for each production slice

1. The author identifies affected operations. Prove equivalent decisions,
   draws, offers and outcomes on fixed inputs using the [minimum regression checks](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/35436db8f5d8df615a3b7186d47a7d0bca97dc9f/docs/specs/engine-rules-coverage.md#L5-L17)
   and the [checkpoint comparison rule](../adr/0015-engine-separation.md#recovery-and-development-upgrades).
   An intentional rules change needs its own expected outcomes.
2. Before merge, measure the candidate and a clean merge base under
   equivalent conditions on the [primary target](../adr/0015-engine-separation.md#reference-machines).
   Compare the candidate with the base and both with that host's baseline.
3. Apply the [calibrated rules and independent budgets](../adr/0015-engine-separation.md#measuring-a-slice).
   Repeat a breach with a fresh base control. If that control meets the
   host’s baseline rule and the candidate repeatedly fails against the base,
   investigate the slice before merge. Noisy controls or mismatched workloads
   are inconclusive. Repeat under comparable conditions before claiming a pass.
4. Independently check for cumulative drift. If the clean base or candidate
   repeatedly fails the host’s baseline rule, the performance owner investigates
   even if the candidate passes against the base. Hold changes affecting that
   operation until correction or evidence-backed maintainer recalibration.
   Unrelated work may proceed. Absolute budgets still apply.

### Reset and rollback checks

For each [separately approved transition](../adr/0015-engine-separation.md#a-reset-requires-its-own-approval),
operations must verify the following before reopening the environment.

- Inventory the environment. Include pending preparations, invitations,
  unpublished seeds, active, suspended, expired, abandoned and finished
  matches, match chat, receipts, history, replays, match memberships and
  expiry acknowledgements. Verify any orphaned rows belong to those matches.
  Stop on unknown dependencies.
- Stop writers. Back up the entire database and matching server, worker,
  browser, configuration and definitions. Restore and verify the backup in
  isolation. Rehearse the scoped change and failures before promotion.
- Clear only the approved match data. Invalidate stale invitations and
  pending match requests so old clients cannot recreate cleared matches.
  Compare protected content and verify sign-in, saved teams and new match
  recovery before reopening.
- On failure preserve the candidate data and restore the verified database
  with its matching software and configuration. A whole-database rollback
  rewinds account and team edits too. If writes intervened, stop and reconcile
  them with the maintainer before rollback. The existing cutover tools cannot
  certify this procedure. See [the inventory and rollback analysis](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/35436db8f5d8df615a3b7186d47a7d0bca97dc9f/docs/specs/engine-persistence-boundaries.md#L374-L454).

## Independent feasibility review

The [original review summary](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/1c93e6295fa8e82018d8557064e5630b690dc0f8/docs/specs/game-engine-review-adr.md#L198-L213)
reports that on 2026-12-19 an independent Codex reviewer checked the draft
against [`35436db8f`](https://github.com/the-grognard-codes/moles-under-the-pitch/tree/35436db8f5d8df615a3b7186d47a7d0bca97dc9f)
and found the approach and both matches feasible on one worker. Two findings
changed the plan.

- New writes alone could mask a broken saved-team reader. Stage 2 now
  requires [pre-change fixtures](../adr/0015-engine-separation.md#team-validity-and-competition-eligibility)
  covering both local owners and all supported account formats.
- The pre-move restore check in #786 conflicted with an intentional format
  break. The [comparison rule](../adr/0015-engine-separation.md#recovery-and-development-upgrades)
  now distinguishes a compatibility claim from a same-build continuation.

The summary reports a recheck of both changes. **There is no link to
the original review transcript.** The [PR review](https://github.com/the-grognard-codes/moles-under-the-pitch/pull/815#pullrequestreview-6428442693)
checked the revised safeguards separately. Neither review establishes
maintainer acceptance, measurements or runtime behavior.

## Acceptance criteria and handoff

The [review outcome](game-engine-review-adr-outcome.md) records
the checks completed so far and the remaining evidence gaps.

- **Decision accepted.** See [maintainer acceptance](#maintainer-acceptance),
  [independent feasibility review](#independent-feasibility-review) and the
  [two proofs and controls](../adr/0015-engine-separation.md#proofs-of-separation).
- **Before merge**, check the numbered revision’s diagram rendering, links,
  review and CI. Recheck the next free number on main immediately before
  merge under the [ADR lifecycle](../agents/adr-template.md#locations-and-lifecycle).
  [Stage 1](../roadmap.md#1-engine-separation-550) and the
  [pre-release gate](../roadmap.md#before-public-release-match-compatibility-and-recovery)
  track implementation and release evidence separately.
- **Map complete** after merge and handoff of linked, ordered, independently
  releasable tickets with dependencies, owners, regression prerequisites,
  compatibility and performance checks, exit evidence and revisit triggers.
  Link each PR to its child and the map. Record evidence on resolution and index
  closed decisions on the map. Implementation and rollout require their own work.
