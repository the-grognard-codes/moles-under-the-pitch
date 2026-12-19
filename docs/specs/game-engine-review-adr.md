# ADR request for engine separation and overhaul

**Requested.** The maintainer agreed the scope on 2026-12-16 in the
[review map](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/550), [initial direction](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/550#issuecomment-7761571477)
and [game mode clarification](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/550#issuecomment-7761689278).
The [proposed strategy](../adr/engine-separation.md) records the maintainer's
direction on selective replacement. Final acceptance follows the [ADR lifecycle](../agents/adr-template.md).
The [measurement baseline](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/785) reviews [c8aa8a009](https://github.com/the-grognard-codes/moles-under-the-pitch/tree/c8aa8a009) on 2026-12-16.

## Objective

Choose how to separate the shared engine, rules, match application, persistence,
presentation and transport. Identify where teams meet those areas. A new edition
or mode should need only registration and configuration changes outside its own
implementation. Decide how to demonstrate and enforce that property without
losing server authority, correct outcomes or recovery.

The review ends when the maintainer accepts the ADR, it merges and the ordered
implementation backlog is linked. [Roadmap stage 1](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/docs/roadmap.md#L42-L51)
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

Validate the inputs together, reject unsupported combinations explicitly and
freeze one immutable configuration at match creation. The shared engine uses that
configuration to execute decisions, derive the coach's offers and supply
presentation data. Recovery must preserve the same values. If league settings
change between save and resume, the existing match keeps its geometry, offers
and limits. A new match uses the revised settings. The arrows describe how
settings reach consumers. Store the resolved values and versioned definition
identities so recovery does not depend on a league's current policy.

## Scope and deliverables

GitHub owns assignment, state and blockers. Codex leads this workstream by
default. The six investigations directly after the baseline can run independently.

| Investigation | Prerequisite | Evidence needed |
| --- | --- | --- |
| [Establish the review specification and baseline](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/785) | None | This request, reproducible measurements and an editable provisional area map |
| [Assess effective BB2025 rules coverage](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/786) | Baseline | [Measured reach, assertions and gaps](engine-rules-coverage.md) and [minimum protection for moves, Step splits and boundary changes](engine-rules-coverage.md#minimum-protection-before-each-change). [Outcome and validation](engine-rules-coverage-outcome.md). |
| [Prove deterministic cross-build comparison](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/787) | Baseline | [Controlled Windows runs and diagnostic request replay](engine-build-comparison.md) matched across the named builds. The [open defect in injury, armour and casualty modifier order](engine-build-comparison-outcome.md#modifier-order-in-injury-reports) limits the conclusion on the default JVM. [Mutation and validation](engine-build-comparison-outcome.md). |
| [Audit explicit ruleset dependencies and registration](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/788) | Baseline | Reconcile the 45 files. Trace selectors, discovery, validation and dispatch through Java and browser code. Give each dependency an identity and disposition. |
| [Audit implicit ruleset and game mode assumptions](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/789) | [Explicit audit](engine-explicit-ruleset-dependencies.md) | [Fixed values, regions, orientation, setup, saved formations, decisions and league constraints](engine-implicit-ruleset-assumptions.md), with separate browser and computer player inventories and [two proof cases](engine-implicit-ruleset-assumptions.md#proof-cases). [Verification and outcome](engine-implicit-ruleset-assumptions-outcome.md). |
| [Review engine composition and application boundaries](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/790) | Baseline | Finalize areas and allowed directions, rerun the tool, trace representative decisions and inventory inherited FUMBBL infrastructure and modernization opportunities. See the [review](engine-structure-review.md) and [measurement rerun and outcome](engine-structure-review-outcome.md). |
| [Establish persistence, recovery and upgrade boundaries](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/791) | Baseline | Assess compatibility and version pins, same-build continuation after configuration changes, and the upgrade and rollback policy. Draft the release gate. |
| [Measure performance and choose a regression check](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/793) | Baseline | [Calibrate the coach-offer median on the merge base](engine-performance-baseline.md#reference-and-procedure) alongside the ADR checks. [Sensitivity and limits](engine-performance-baseline.md#sensitivity), [outcome and replay follow-up](engine-performance-baseline-outcome.md). |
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
- Address [pitch and orientation](../adr/0003-coach-oriented-angled-pitch.md),
  [single-worker execution](../adr/0006-single-engine-worker.md),
  [turn presentation](../adr/0007-server-owned-turn-sequence-presentation.md),
  [staged placements](../adr/0008-staged-placements.md),
  [team validation and ownership](../adr/0009-account-owned-match-ready-teams.md),
  [protocol versioning](../adr/0012-versioned-browser-protocol.md),
  [application seams](../adr/0013-application-seams.md) and
  [match state and live sync](../adr/0014-match-state-records-and-live-sync.md).
  Resolve conflicts explicitly. Define a regression check for each slice against
  the [performance budgets](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/docs/adr/0014-match-state-records-and-live-sync.md#L188-L204).
- Require the [consolidated baseline](../adr/engine-separation.md#before-any-production-restructuring)
  on one clean revision of `main` before **any** production restructuring.
  Keep #793 as the historical reference. Resolve
  [#811](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/811),
  [#812](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/812) and
  [#813](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/813)
  and consolidate their targeted measurements. The maintainer will measure
  the same revision on a laptop, desktop and older Intel NUC. Report each
  separately. Repeat the sustained soak only if an investigation warrants it.
  The ADR and backlog can proceed in parallel with the investigations.
- Use the [desktop as the primary performance target](../adr/engine-separation.md#reference-machines)
  for routine checks. Track the desktop and, once available, the actual
  GCP DEV service over time. The laptop and NUC provide baseline examples
  only. Record their budget misses without blocking acceptance.
- Start with package tests and extract Maven modules as dependencies permit.
  Keep structural and behavioral tests after extraction. Name each temporary
  exception, reject new dependencies even when another disappears and retire
  exemptions as they are removed. Define repeatable behavioral checks before moves.
- Allow a clean start with zero existing matches or replays. Do not build
  legacy match readers or converters for this workstream. Replace persisted
  Java class names with stable domain IDs. Record the writer build and
  version affected contracts independently to detect incompatibility.
  Defer the historical match compatibility matrix to the pre-release gate.
  Keep user accounts and saved teams usable across changes. Keep unrelated
  data outside any reset.
  Each incompatible upgrade requires [separate approval](../adr/engine-separation.md#a-reset-requires-its-own-approval).
  Preserve ordinary retention, same-build save, recovery, retry, reconnect
  and replay. Reconcile the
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

Test a kick-off procedure override separately from the configuration-only
mode. [The proposed fixtures](../adr/engine-separation.md#proofs-of-separation)
use nine players on the standard pitch and seven on an 18 × 11 pitch with
six turns per side per half. Use controlled decisions and dice.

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

## Alternatives and agreed direction

Compare in-place refactoring, selective replacement, boundary and test hardening,
and a full rewrite on the same evidence for correctness, maintainability, cost,
performance, regression exposure, recovery and delivery risk. Retain inherited
code on merit. The maintainer chose selective replacement, explicit registration
and [progressive separation](../adr/engine-separation.md#ownership-and-allowed-dependencies).
The proposal revises ADRs 0003, 0009, 0013 and 0014 in place on acceptance and keeps the
[staged placement exception](../adr/engine-separation.md#staged-placements-and-revoked-access).
Use the [delivery order](../adr/engine-separation.md#delivery-order) to plan
independently releasable slices. Apply the [same-build recovery checks](../adr/engine-separation.md#recovery-and-development-upgrades)
and [per-slice measurement plan](../adr/engine-separation.md#measuring-a-slice)
to each affected change.

## Independent feasibility review

On 2026-12-19 an independent Codex reviewer examined the proposed ADR and
the supporting source on `35436db8f`. The reviewer found the staged approach
and both match proofs feasible on one worker. Two findings changed the plan.

- New writes alone could mask a broken saved-team reader. Stage 2 now
  requires [pre-change fixtures](../adr/engine-separation.md#team-validity-and-competition-eligibility)
  covering both local owners and all supported account formats.
- The pre-move restore check in #786 conflicted with an intentional format
  break. The [comparison rule](../adr/engine-separation.md#recovery-and-development-upgrades)
  now distinguishes a compatibility claim from a same-build continuation.

The reviewer rechecked both changes and found no remaining actionable
issues in the local draft. This review covered design feasibility only.
Maintainer acceptance, PR review, measurements and runtime proofs remain open.

## Acceptance criteria and handoff

- **Draft ready for review** when the unnumbered proposed ADR links this request
  and all findings, explains alternatives and open risks, includes the ownership
  diagram and both proofs, and records independent Codex feasibility review.
- **Accepted** when the maintainer explicitly approves the strategy. Record the
  date and approval link and take the next free number in the same unmerged PR.
  Update references, the architecture map, engine and recovery links, roadmap
  stage 1 and the pre-release gate. Check diagram rendering, links, numbering,
  review and CI again before maintainer merge.
- **Map complete** after merge and handoff of linked, ordered, independently
  releasable tickets with dependencies, owners, regression prerequisites,
  compatibility and performance checks, exit evidence and revisit triggers.
  Link each PR to its child and the map. Record evidence on resolution and index
  closed decisions on the map. Implementation and rollout require their own work.
