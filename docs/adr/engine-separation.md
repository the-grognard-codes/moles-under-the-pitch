# Separate the engine through selective replacement

Status: proposed · [Strategy #792](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/792) · [Map #550](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/550) · [ADR request](../specs/game-engine-review-adr.md)

The maintainer chose selective replacement on 2026-12-19. The
[independent feasibility review](../specs/game-engine-review-adr.md#independent-feasibility-review)
covered the proposed strategy. Final maintainer acceptance is pending.

Keep the native step executor and continuation stack. They already preserve
pending choices and ordered parameters across pauses. Keep the
[single engine worker](0006-single-engine-worker.md). Replace components where
a traced dependency prevents independent rulesets or game modes. For example,
the application currently inspects a concrete dodge Step to interpret a prompt.
The selected ruleset should describe that decision to the application.

## Before any production restructuring

**No production restructuring starts until all three investigations below
are resolved and their targeted measurements are consolidated on one clean
revision of `main`.** This includes the first boundary change. The design,
backlog and investigations can proceed. Keep [#793](../specs/engine-performance-baseline.md)
intact as the historical reference.

| Investigation | Evidence required for the new baseline |
| --- | --- |
| [#811 · Engine replay](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/811) | Verify the recorded decisions and outcomes before comparing speed. Establish engine-only timings. Inject a step slowdown and an offer slowdown separately to show which measurements detect each. |
| [#812 · Training determinism](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/812) | Establish determinism, compare decision hashes across worker configurations and repeat full-match throughput measurements with equivalent workloads. |
| [#813 · Live delivery](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/813) | Repeat the storage gates during the investigation. If a fix changes performance, recalibrate the affected regression thresholds. Keep the accepted [per-half budgets](0014-match-state-records-and-live-sync.md#budgets) in force. |

Record the common commit, environment, workload, measurements and links to
the evidence in the implementation handoff. Repeat the targeted checks needed
to put the results on that revision. Repeat the sustained soak only if an
investigation identifies a reason. Track this prerequisite under #792.

The historical offer check caught both injected offer slowdowns. It did not
establish sensitivity to step cost. The same training fixture took 544 or 601
decisions depending on the run configuration, and one of five clean storage
runs exceeded the 5 ms live-delivery target. Those results cannot supply a
single reliable performance comparison for the first replacement.

### Reference machines

The maintainer will run the common baseline on a laptop, a desktop and an
older Intel NUC. Use the same clean commit, corpus, workload and procedure
on all three. Record each host’s hardware, operating system, runtime, database
mode, warm-up, trial count, spread, decision hashes and results separately.
The historical 10.8 ms offer threshold was specific to one desktop and revision.

| Environment | How to use the measurements |
| --- | --- |
| Desktop | Primary target. Keep a long-term record. Run the affected performance checks for each production PR and enforce the accepted absolute budgets here. |
| Hosted GCP DEV (`dev-remote`) | Second long-term target when available. Establish its own baseline on the actual service and track comparable hosted runs at major milestones and final separation verification. Record the deployed revision, resources and workload. |
| Laptop and older Intel NUC | Initial baselines and examples of hardware variation. If either machine misses a budget, record the result without blocking acceptance. Neither machine requires recurring PR or milestone runs. |

Compare each target with its own history. Investigate unexplained regressions
when repeating a measurement on any machine. An existing budget miss on an
example machine does not change the desktop budgets or set a minimum hardware
requirement. Local results cannot establish hosted capacity. The initial
baseline and routine PR checks do not depend on a GCP deployment. Measure
hosted DEV on [committed main](../../deployment/README.md#branch-and-working-tree-behavior)
after a separately authorized deployment.

### Measuring a slice

For each production slice, the author identifies the affected operations
and runs the following checks on the desktop before merge.

1. Prove equivalent decisions, draws, offers and outcomes on the fixed inputs
   before comparing timings. Verify the affected paths with the
   [minimum regression checks](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/35436db8f5d8df615a3b7186d47a7d0bca97dc9f/docs/specs/engine-rules-coverage.md#L5-L17),
   subject to the [checkpoint comparison rule](#recovery-and-development-upgrades).
   An intentional rules change needs its own expected outcomes.
2. Run the affected operations on the candidate and a clean merge base under
   equivalent conditions. Compare both with the corresponding host’s baseline
   to catch cumulative drift. Use the [calibration procedure](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/35436db8f5d8df615a3b7186d47a7d0bca97dc9f/docs/specs/engine-performance-baseline.md#L7-L17)
   for offers. Set other numerical thresholds only after the investigations
   show how well clean controls separate from the injected slowdowns.
3. Check the [worker limits](0006-single-engine-worker.md#aggregate-budget)
   and [storage and delivery budgets](0014-match-state-records-and-live-sync.md#budgets)
   independently. Keep whole-worker p99 at most 100 ms and failure occupancy
   at most 2,000 ms. Check ordinary and keyframe work separately. In each
   half, write and cold restore p99 must each stay within 60 ms, delivery to
   five recipients within 5 ms and full time within 100 ms. Use at least
   100 qualifying cold restores per half for restore claims. Limit late
   snapshot growth to 25% over early size.
4. Repeat a breach with a fresh base control. Investigate reproducible
   regressions before merge even inside the absolute budgets. Report noisy
   controls or mismatched workloads as inconclusive. Recalibration cannot
   waive an accepted budget.

## Match configuration ownership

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

The arrows show how the settings reach each consumer. The ruleset defines
mechanics and the places where a game mode may vary them. A mode supplies
pitch dimensions and regions, player limits and turns per half. It can also
supply a different procedure, such as a kick-off variation, at an extension
point the ruleset declares. Competition configuration may select supported
options and constrain roster eligibility, budgets and skills. The server
rejects unsupported combinations. BB2025 remains the only production ruleset.

**Freeze the match configuration when the match is created.** The first
coach and the invited opponent must qualify under the same terms. If a league
lowers its budget between creation and joining, the original budget applies to
both coaches. A newly created match uses the lower budget. Waiting until
activation, as [#791 initially suggested](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/35436db8f5d8df615a3b7186d47a7d0bca97dc9f/docs/specs/engine-persistence-boundaries.md#L7-L12),
would leave the invitation open to a change of terms after the first selection.

Persist the resolved values and versioned definition identities. Execution,
each coach's offer and public presentation data use those same settings.
Recovery requires the corresponding behavior and restores the frozen values.
A missing implementation cannot be replaced with current league defaults.
Storing only version references would save space but require the full set of
historical definitions to remain available. Measure the additional bytes and
cold restore cost of storing the values.

## Ownership and allowed dependencies

Revise [ADR 0013](0013-application-seams.md#decision) in place when this
proposal is accepted. Its two-way application and engine arrow leaves room
for concrete Step checks. Its single view projector also obscures the
difference between data needed to commit a decision and data sent privately
to a coach. The following contracts cost adapters and comparison tests but
make both boundaries enforceable. See [the area map](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/35436db8f5d8df615a3b7186d47a7d0bca97dc9f/docs/specs/engine-structure-review.md#L89-L109)
and [the proposed changes to ADRs 0013 and 0009](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/35436db8f5d8df615a3b7186d47a7d0bca97dc9f/docs/specs/engine-structure-review.md#L487-L511).

The table lists allowed source dependencies between areas. The application
and team services define the interfaces they need from adapters. Those
services can call an adapter without importing its concrete class.

| Area | Owns | May depend on |
| --- | --- | --- |
| Shared engine | Execution, sequencing, suspending and resuming play, common game primitives and extension contracts | No other area |
| Ruleset and game mode | Mechanics, legal decisions, ordered outcomes and supported mode variations | Engine contracts and model. A mode may use its ruleset’s declared extension points. |
| Teams | Catalogs, saved teams, validation, competition eligibility and freezing match teams | Engine contracts for skills and definitions |
| Match application | Creation, joining, activation, request authorization, lifecycle, deadlines and retries | Engine contracts and team validation and frozen values. Defines interfaces for storage and projection. |
| Presentation | Public views, private offers and presentation data for each audience | Read-only engine facts, application projection contracts and team display data |
| Persistence | Durable writes, checkpoints, receipts, match records and recovery | Application and team storage contracts, engine snapshot contracts and immutable recorded values |
| Transport and startup | V2 messages, connections, enrollment, recipient checks and live publication | Application services, presentation data and team catalog interfaces. Only startup wiring may select concrete implementations across all areas. |

The selected rules session supplies the decision owner, legal choices,
outcomes and phase boundaries. The application checks the caller and request,
then asks the session to execute. Presentation builds the recorded view
before the [atomic commit](0014-match-state-records-and-live-sync.md#the-transaction).
Publication follows a successful commit. A rollback publishes nothing.
[Private offers](0014-match-state-records-and-live-sync.md#public-view-and-coach-offers)
derive from the pending decision and stay out of records and keyframes.
A presentation callback cannot advance the engine to obtain a missing fact.

### Enforcement and registration

Start with package dependency tests. Inventory each existing exception by
source, enclosing member or schema field, operation, target and occurrence
count. Include literal selectors and registration keys. Reject any new
violation even when another disappears. Retire an exception as its last use
goes away. A rename requires review of the new location. The
[equal-count substitution](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/35436db8f5d8df615a3b7186d47a7d0bca97dc9f/docs/specs/engine-explicit-ruleset-dependencies.md#L543-L561)
demonstrates why a total alone fails.

Extract Maven modules progressively when the dependency direction is clean
and the module can compile without a reverse dependency. Extracting all
seven at once would require breaking the current cycles in one change.
Keep both structural and behavioral checks after extraction. A compiler
cannot detect a shared comparison against the name of a BB2025 ability.

Use explicit registrations for shared defaults, rulesets, game modes and
their supported overrides. Validate required keys, uniqueness and allowed
overrides before use. Resolve only the selected implementations for each
match. Reject missing, ambiguous or unsupported combinations on creation
and restore. A declared default is valid only where the definition permits
it. Never cache the selected implementation globally or let classpath order
choose it. [The current discovery paths](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/35436db8f5d8df615a3b7186d47a7d0bca97dc9f/docs/specs/engine-explicit-ruleset-dependencies.md#L187-L214)
can skip a failed load or overwrite a key. An explicit list costs maintenance
but makes omissions testable. No runtime plugin loader is required.

### Team validity and competition eligibility

Extend [ADR 0009](0009-account-owned-match-ready-teams.md) in place on
acceptance. Keep one authoritative server validator for drafts, saved teams
and match entry. A league changing its requirements does not invalidate or
rewrite a saved team. A team costing 1,150,000 remains editable when a
competition lowers its budget to 1,000,000. It cannot enter a new match on
those terms. An invitation issued under the earlier budget keeps that budget.

When a coach creates or joins a match, the application verifies ownership,
the selected team revision and the right to enter. The team service validates
each selection against the same frozen match configuration and produces a
match team. The application persists the selection. Later edits to a saved
team cannot alter that copy. Give the team data its own versioned representation
so a browser response change cannot break a saved team or a preparation.
See [admission and stored constraints](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/35436db8f5d8df615a3b7186d47a7d0bca97dc9f/docs/specs/engine-implicit-ruleset-assumptions.md#L377-L394).

Before changing the serializer, capture synthetic documents using the
[existing writer](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/35436db8f5d8df615a3b7186d47a7d0bca97dc9f/ffb-server/src/main/java/com/fumbbl/ffb/server/team/SavedTeamJson.java#L32-L71).
Cover format 1 with both local owners and formats 2–4 with account owners.
Load those documents with the candidate. Compare team ID, owner, revision,
players, colors and formations, including defaults where the format omits
them. Test an authorized edit and reload for every editable case. Reject a
stale revision and a different account. Preserve existing read-only and
[migration-required states](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/35436db8f5d8df615a3b7186d47a7d0bca97dc9f/ffb-server/src/main/java/com/fumbbl/ffb/server/team/SavedTeamService.java#L120-L136).
Documents written only by the candidate cannot prove preservation.

### Browser and computer coaches

Keep networking, navigation, rendering infrastructure, shared interactions
and replay independent of the ruleset. Register specialized prompts, controls
and presentation with the ruleset. Validate the supported combination at the
[versioned V2 boundary](0012-versioned-browser-protocol.md#decision).
The server supplies legal choices and [phase order](0007-server-owned-turn-sequence-presentation.md#markers-and-ownership).
Clients schedule presentation and replay recorded outcomes. A display label
cannot select a rule. [Current decoders](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/35436db8f5d8df615a3b7186d47a7d0bca97dc9f/docs/specs/engine-explicit-ruleset-dependencies.md#L400-L437)
show why server and browser support must agree.

Each computer coach declares the rulesets and modes it supports. Reject an
unsupported pairing before creating a match. Keep matchmaking and execution
independent of individual tactics. For example, a policy that assumes eleven
players and the standard pitch cannot safely propose a smaller mode’s setup.
Use controlled decisions and dice for both separation proofs so neither
depends on extending Bogruk or another [computer coach](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/35436db8f5d8df615a3b7186d47a7d0bca97dc9f/docs/specs/engine-implicit-ruleset-assumptions.md#L437-L452).

## Staged placements and revoked access

Keep [ADR 0008's existing delivery rule](0008-staged-placements.md#live-delivery-best-effort)
for unconfirmed placements and selections. Keep expiry checks and make no
additional database or provider calls for these broadcasts. A viewer whose
local access was revoked can receive transient public positions or selections
until another check detects the revocation or the grant expires. The maintainer
accepts this limited window for now. Existing checks for durable state, private
offers, chat and preparation remain in force under [ADR 0001](0001-active-match-publication.md)
and [ADR 0005](0005-bounded-provider-revalidation.md#pushes).

The review proposed one bounded local authorization query per staged
broadcast. That would catch revocations visible when the query runs at a cost
on the shared worker. Defer the change. Revisit stricter removal if continued
delivery after revocation becomes a problem. The review identified the
window from code and tests and reported no incident.

## Recovery and development upgrades

**Start with zero existing matches and replays.** This workstream needs no
legacy match reader, conversion of existing saves or replay migration. Keep
user accounts and saved teams usable across upgrades, including identities,
ownership, permissions, preferences, formations and the catalog data needed
to read and edit a team. Unrelated data stays outside the reset.

Every build must still save and recover its own matches, handle retries and
reconnects and replay completed matches. Keep the synthetic comparison
fixtures as test evidence. When a move claims compatibility, load a synthetic
pre-move checkpoint and continue from its pending decision. When a change
intentionally breaks compatibility, run identical inputs on both builds and
cold restore each build’s own checkpoint. In both cases compare the next
offer, draw and ordered records with uninterrupted play. This qualifies the
pre-move load check in #786. It does not relax saved-team compatibility or
authorize a reset.

### Stored identities and failures

Replace persisted Java class names with stable domain IDs resolved through
explicit registrations. A temporary stat modifier currently stores its
canonical class name and reconstructs it by reflection. A package move can
therefore change the saved representation without changing a single roll.
See [the version inventory](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/35436db8f5d8df615a3b7186d47a7d0bca97dc9f/docs/specs/engine-persistence-boundaries.md#L87-L125).

Record the build that wrote the match and the selected ruleset, mode and
configuration. Version each contract independently where needed to detect
incompatibility. Change the engine version when behavior changes, including
legal offers, ordering, clocks, draws or outcomes. A checkpoint layout change
can require a checkpoint version change while leaving play unchanged.
Check the applicable preparation, checkpoint, record, result and V2 versions
before use. Reject unsupported combinations and unknown or ambiguous IDs.
Defer historical match readers, converters and a compatibility matrix to
the [pre-release decision](#before-public-release). A version change grants
no permission to clear data.

Authorize the request first. Distinguish unsupported versions from damaged
data. Preserve the original checkpoint, history and receipts on failure.
Never substitute a default, roll again, auto-concede or resume from a guessed
state. When native play is unavailable, allow only operations whose own
inputs and authorization can still be verified. An exact retry can return
its receipt. A readable result or replay can be viewed. An explicit concession
requires supported storage, valid frozen identity, a verified recorded
baseline, an authorized coach, the expected revision and an unexpired match.
A damaged public baseline blocks that path. See [the failure cases](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/35436db8f5d8df615a3b7186d47a7d0bca97dc9f/docs/specs/engine-persistence-boundaries.md#L347-L372).

### A reset requires its own approval

The [stored-format rule](../agents/architecture-map.md) currently requires
an ADR to retire a format. [ADR 0014](0014-match-state-records-and-live-sync.md#formats-and-compatibility)
covers the format-4 transition specifically. On acceptance, amend both to
allow a match-only exception during development. This saves the cost of
repeated historical migrations while the design changes. Each use loses
match history and requires a reversible operational procedure.

- The maintainer approves each incompatible transition, environment,
  affected versions, losses and recovery point separately. Normal retention
  continues. A restart, ordinary deploy or failed restore cannot trigger a
  reset. This proposal authorizes no deletion.
- Inventory the environment. Include pending preparations, invitations,
  unpublished seeds, active, suspended, expired, abandoned and finished
  matches, match chat, receipts, history, replays, match memberships and
  expiry acknowledgements. Verify any orphaned rows belong to those matches.
  Stop on unknown dependencies. Invalidate stale invitations and pending
  requests so old clients cannot recreate cleared matches.
- Stop writers. Back up the entire database and matching server, worker,
  browser, configuration and definitions. Restore and verify the backup in
  isolation. Rehearse the scoped change and failures before promotion.
  Compare protected content and verify sign-in, saved teams and new match
  recovery before reopening.
- On failure preserve the candidate data and restore the verified database
  with its matching software and configuration. A whole-database rollback
  rewinds account and team edits too. If writes intervened, stop and reconcile
  them with the maintainer before rollback. The existing cutover tools cannot
  certify this procedure. See [the inventory and rollback analysis](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/35436db8f5d8df615a3b7186d47a7d0bca97dc9f/docs/specs/engine-persistence-boundaries.md#L374-L454).

### Before public release

End the exception on entry to a separate [roadmap gate](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/35436db8f5d8df615a3b7186d47a7d0bca97dc9f/docs/specs/engine-persistence-boundaries.md#L456-L470).
Engine and persistence owners must define supported versions and retention.
The match application must demonstrate an upgrade and interrupted migration
with active, pending and finished matches. Browser owners must show that
historical replay still works. Operations must demonstrate a forward upgrade,
paired rollback and restoration from backup. The maintainer accepts that
evidence before public release. Leave the choice of converters, retained
readers and the supported history window to that decision.

## Proofs of separation

Use test registrations, controlled choices and dice. Production rejects the
test definitions. Once the preparatory changes land, review the diff that
adds each proof. Outside the fixture’s own implementation, only registration
and configuration may change. Neither mode test may edit BB2025. A failed
proof sends the missing work back to the responsible area.

| Complete match | Synthetic ruleset | BB2025 test mode |
| --- | --- | --- |
| Pitch | Standard 26 × 15 | 18 × 11 with two neutral deployment columns |
| Players on field | 9 | 7 |
| Minimum on central line / maximum per wide zone | 2 / 1 | 2 / 1 |
| Turns per side per half | 8 | 6 |
| Difference exercised | A replacement for Dodge, a changed roll target and a different target choice | Configured regions, setup limits and period thresholds only |
| Evidence | Browser play, reconnect, presentation and completed replay | Server execution, recovery, match records and turn index |

**Synthetic ruleset.** Verify registration and dispatch, both coaches’ setup,
legal offers, prompt ownership and spectator privacy. A roll of 3 fails a
4+ test where BB2025 would succeed. Save at the reaction, restore, decline
the new ability, take the team reroll and roll 4. Compare the clock, next
decision and ordered records with uninterrupted play. Reject stale, wrong
actor and unoffered requests without drawing dice or recording a decision.
Finish both halves and seek through replay using recorded outcomes. Changing
a display label must preserve choices. Reintroducing a literal Dodge check
in a negative control must produce a detectable difference.
[Detailed fixture](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/35436db8f5d8df615a3b7186d47a7d0bca97dc9f/docs/specs/engine-implicit-ruleset-assumptions.md#L454-L492)

**Configuration-only mode.** Derive playable, scoring, deployment and kick
regions separately. Check corners, neutral columns, touchbacks, throw-ins,
short-handed setup, the Time-out threshold at turns three and four, half
boundaries and full time. Run isolated controls for standard BB2025 and
the smaller mode. Interleave their decisions across setup, play and period
boundaries on a single worker in one process. Save one mid-drive, restore it
while the other remains active and finish both. Repeat in reverse creation
order. At every decision compare regions, limits, offers, dice and records
against each control. Shared mutable settings, factories or caches must not
affect the other match. No parallel execution or new browser layout is needed.
[Detailed fixture](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/35436db8f5d8df615a3b7186d47a7d0bca97dc9f/docs/specs/engine-implicit-ruleset-assumptions.md#L494-L538)

**Executable override.** In a separate focused test, register a mode that
replaces one kick-off procedure at a declared BB2025 extension point. Assert
its distinct offer, execution, mid-choice recovery and recorded outcome.
Check standard BB2025 retains its original behavior. Keep this override out
of the configuration-only match.

**Competition change.** Change the budget and eligible rosters between
creation and joining, then again during a save. Cold restore must preserve
the earlier terms and private choice. New matches enforce the new terms.
Verify that the original saved teams remain editable and that an altered
saved team cannot change a frozen team. See [the league scenario](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/35436db8f5d8df615a3b7186d47a7d0bca97dc9f/docs/specs/engine-implicit-ruleset-assumptions.md#L540-L550).

On acceptance, clarify [ADR 0003](0003-coach-oriented-angled-pitch.md#pitch-and-orientation)
in place. Its 26 × 15 dimensions describe the standard pitch and supported
presentation. Keeping those dimensions universal would block the server
proof. Retain coach orientation and camera behavior. Other pitch layouts
remain future presentation work.

## Delivery order

Each stage can contain several independently releasable PRs. Start with the
preceding stage’s verified contracts. Extract modules earlier wherever the
dependency direction already permits it. Each change carries the applicable
regression, recovery and performance checks above.

| Stage | Owner and work | Exit evidence |
| --- | --- | --- |
| 0 | Measurement owners and maintainer consolidate #811–813. | [One clean revision](#before-any-production-restructuring), desktop checks and separate [baseline examples](#reference-machines) for the laptop and NUC. |
| 1 | Engine and test maintainers inventory current dependencies and add missing behavioral tests. | Equal-count substitutions fail. Focused fixtures catch changed outcomes and resume every affected pause. |
| 2 | Worker, transport and team owners separate deadlines, transport adapters and team serialization. | One absolute deadline survives nested work. Existing accounts retain access. [Pre-change team fixtures](#team-validity-and-competition-eligibility) pass across all four formats. |
| 3 | Engine and team owners introduce explicit registration and immutable match configuration. | Invalid bindings fail. Creation, joining and cold restore agree after a league edit. |
| 4 | Rules and application owners move decision semantics into the selected rules session. | Compare actual dispatch, actions, actors, clocks, rolls and ordered outcomes before and after each move. |
| 5 | Presentation, publication and storage owners separate projection, commit and delivery. | One durable result, no publication after rollback, exact retry after an uncertain commit, private offers and bounded reconnect repair. |
| 6 | Engine and BB2025 owners replace fixed geometry and regions, then setup and player limits, then period lengths and related thresholds. | Both layers consume the same settings. Check coordinates, setup, saved formations, transitions and record indexes. |
| 7 | Browser and computer coach owners register specialized interactions and supported combinations. | Test live, spectator, reconnect and replay behavior. Reject unsupported computer matches before creation. |
| 8 | Engine, rules and browser owners add the [proofs](#proofs-of-separation). | Complete both matches, isolate the mode override and verify which files changed when each fixture was added. |
| 9 | Module owners finish Maven extraction and remove remaining architectural exceptions. | The build and permanent dependency and behavioral checks pass with no temporary exemptions. |

The [review map](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/550) ends after
the accepted ADR merges and the ordered backlog is linked. Roadmap stage 1
ends after the implementation slices merge and enforcement passes. Keep Java,
Maven, MariaDB and the current browser stack. A technology change needs a
separate decision. Revisit the strategy if a proof still needs a shared edit,
a replacement cannot preserve recovery or a measured regression cannot be
resolved within the accepted budgets.

## Alternatives considered

| Approach | Correctness, regression risk and recovery | Maintenance, cost and delivery | Performance |
| --- | --- | --- | --- |
| In-place refactoring | Small moves preserve existing pause and recovery paths, but can carry hidden rules into new packages. | Lower initial change cost. Untangling shared ownership within existing structures can require repeated edits. | Retains known paths. Moving code alone demonstrates no gain. |
| Selective replacement | Test one replacement against its predecessor, including the next decision after cold restore. Adapters introduce new failure points. | Pay for explicit contracts and comparison fixtures. Retire old dependencies in independently releasable slices. | Measure each replacement and its adapter overhead against the same workload. |
| Boundary and test hardening alone | Catches new dependencies and protects existing behavior. Leaves current assumptions in offers and recovery. | Lowest initial disruption. Adding another edition would still require changes to shared code. | Little runtime change. Existing costs remain. |
| Complete rewrite | Must reproduce pauses, dice, retries, records, recovery and viewer boundaries across the whole engine. The measured tests leave gaps. | Freedom to redesign every dependency at the highest replacement and cutover cost. | No measured speed advantage. Requires comparable workloads before cutover. |

## Evidence and acceptance

The links pin report lines on [`35436db8f`](https://github.com/the-grognard-codes/moles-under-the-pitch/tree/35436db8f5d8df615a3b7186d47a7d0bca97dc9f).
Each report identifies the source revisions it inspected. The measurements
span several revisions and have different scopes.

| Finding | Evidence |
| --- | --- |
| The initial inventory found 45 shared Java files referencing BB2025 packages. All seven areas were mutually reachable in the revised analysis. | [#785](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/35436db8f5d8df615a3b7186d47a7d0bca97dc9f/docs/specs/game-engine-review-outcome.md#L140-L151) · [#790](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/35436db8f5d8df615a3b7186d47a7d0bca97dc9f/docs/specs/engine-structure-review.md#L111-L130) |
| JUnit reached 43.3% of selected branches. Three controlled comparisons demonstrate only the exercised paths. | [#786](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/35436db8f5d8df615a3b7186d47a7d0bca97dc9f/docs/specs/engine-rules-coverage-outcome.md#L15-L30) · [#787](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/35436db8f5d8df615a3b7186d47a7d0bca97dc9f/docs/specs/engine-build-comparison-outcome.md#L8-L25) |
| Equal totals can hide a new dependency. A literal ability name or player cap can bypass an import check. | [#788](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/35436db8f5d8df615a3b7186d47a7d0bca97dc9f/docs/specs/engine-explicit-ruleset-dependencies.md#L543-L561) · [#789](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/35436db8f5d8df615a3b7186d47a7d0bca97dc9f/docs/specs/engine-implicit-ruleset-assumptions.md#L488-L492) |
| The executor preserves pending decisions. Concrete Step inspection and staged delivery have separate risks. | [#790 executor](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/35436db8f5d8df615a3b7186d47a7d0bca97dc9f/docs/specs/engine-structure-review.md#L453-L465) · [decision and delivery](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/35436db8f5d8df615a3b7186d47a7d0bca97dc9f/docs/specs/engine-structure-review.md#L41-L85) |
| Team selection precedes activation. A frozen team alone cannot preserve mode and league settings. | [#790 preparation](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/35436db8f5d8df615a3b7186d47a7d0bca97dc9f/docs/specs/engine-structure-review.md#L216-L238) · [#789 ownership](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/35436db8f5d8df615a3b7186d47a7d0bca97dc9f/docs/specs/engine-implicit-ruleset-assumptions.md#L32-L37) · [#791 restore options](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/35436db8f5d8df615a3b7186d47a7d0bca97dc9f/docs/specs/engine-persistence-boundaries.md#L278-L315) |
| The offer, live-delivery and training results each have distinct limits. | [#793 sensitivity](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/35436db8f5d8df615a3b7186d47a7d0bca97dc9f/docs/specs/engine-performance-baseline.md#L58-L93) · [delivery](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/35436db8f5d8df615a3b7186d47a7d0bca97dc9f/docs/specs/engine-performance-baseline.md#L95-L112) · [training](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/35436db8f5d8df615a3b7186d47a7d0bca97dc9f/docs/specs/engine-performance-baseline.md#L151-L169) |

The [request](../specs/game-engine-review-adr.md#acceptance-criteria-and-handoff)
defines the remaining acceptance and handoff work. Agreement on the design
allows the unnumbered proposal to go to review. Only explicit acceptance
of the final ADR triggers numbering and revisions to the related decisions,
architecture map and roadmap.
