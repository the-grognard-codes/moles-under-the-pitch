# Separate the engine through selective replacement

Status: accepted by the maintainer on 2026-12-20 ([approval](../specs/game-engine-review-adr.md#maintainer-acceptance)). Last changed 2026-12-30. See [Changes](#changes).
Sources: [Strategy #792](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/792) · [Map #550](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/550) · [ADR request](../specs/game-engine-review-adr.md)

Keep the native step executor and continuation stack. They already preserve
pending choices and ordered parameters across pauses. Keep the
[single engine worker](0006-single-engine-worker.md). Replace components where
a traced dependency prevents independent rulesets or game modes. For example,
the application currently inspects a concrete dodge Step to interpret a prompt.
The selected ruleset must describe that decision to the application.

This decision sets the target for [roadmap stage 1](../roadmap.md#1-engine-separation-550).
The [feasibility review](../specs/game-engine-review-adr.md#independent-feasibility-review)
supports the design. Implementation, measurements and proofs remain separate work.

## Before any production restructuring

**No production restructuring starts until all three investigations below
are resolved and their targeted measurements are consolidated on one clean
revision of `main` with a regression rule for each operation.** This includes
the first boundary change and any Maven module extraction. Design, backlog
planning and test-only work can proceed alongside the investigations.
Keep [#793](../specs/engine-performance-baseline.md) as the historical reference.

| Investigation | Evidence required for the new baseline |
| --- | --- |
| [#811 · Engine replay](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/811) | Verify the recorded decisions and outcomes before comparing speed. Establish engine-only timings. Inject a step slowdown and an offer slowdown separately to show which measurements detect each. |
| [#812 · Training determinism](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/812) | Verify [deterministic match creation](../specs/seeded-gobbo-training-outcome.md), compare decision hashes across worker configurations and repeat full-match throughput measurements with equivalent workloads. |
| [#813 · Live delivery](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/813) | Repeat the storage gates during the investigation. If a fix changes performance, recalibrate the affected regression thresholds. Keep the accepted [per-half budgets](0014-match-state-records-and-live-sync.md#budgets) in force. |

Record the commit, environment, workload, measurements and evidence links
in the #792 handoff. Repeat the targeted checks on that revision. Repeat
the sustained soak only if an investigation identifies a reason.

For each measured operation, including offers, step execution, engine-only
replay, full-match throughput, storage and delivery, record the metric,
direction of regression, sampling method, trial count and limit formula
or repeatable decision rule. Calibrate against clean controls and show
which slowdowns each check detects. Use the [#793 procedure](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/35436db8f5d8df615a3b7186d47a7d0bca97dc9f/docs/specs/engine-performance-baseline.md#L7-L17)
for offers. If noise masks a regression or a rule is missing, stage 0
remains open. An absolute budget alone cannot detect drift below its ceiling.

The historical offer check caught both injected offer slowdowns. It did not
establish sensitivity to step cost. The same training fixture took 544 or 601
decisions depending on the run configuration, and one of five clean storage
runs exceeded the live-delivery target. Those results cannot supply a
single reliable performance comparison for the first replacement.

The [#811 replay study](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8b94e45c99d6e273719945893774753a8eda7c23/docs/specs/engine-recorded-replay-outcome.md#decision)
detected each injected slowdown in the affected phase. Total match times
overlapped clean controls for the step experiment. The study established
no new threshold. Calibrate the phase measurements on the common revision.

The [#813 investigation](../specs/live-delivery-latency.md) reproduced the
delivery breach in one of three quiet WSL2 runs. [#817](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/817)
tracks pause timing and [#818](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/818)
tracks Windows watch and recovery failures, with [#857](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/857)
covering [diagnostic captures and recipient attribution](../specs/windows-storage-recovery.md).
Either investigation blocks stage 0 only if
it prevents a reliable baseline. The desktop must meet the accepted budgets
before production restructuring, even if both investigations close.

### Reference machines

The [measurement plan](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/792#issuecomment-7881747414)
uses a laptop, a desktop and an older Intel NUC for the common baseline.
Use the same clean commit, corpus, workload and procedure on all three.
Record each host’s hardware, operating system, runtime, database
mode, warm-up, trial count, spread, decision hashes and results separately.
The historical 10.8 ms offer threshold was specific to one desktop and revision.

| Environment | How to use the measurements |
| --- | --- |
| Desktop | Primary target. Keep a long-term record. Run the comparisons specified under [Baselines and run conditions](#baselines-and-run-conditions) and enforce the accepted absolute budgets here. |
| Hosted GCP DEV (`dev-remote`) | Second long-term target when available. Establish its own baseline on the actual service and track comparable hosted runs at major milestones and final separation verification. Record the deployed revision, resources and workload. |
| Laptop and older Intel NUC | Initial baselines and examples of hardware variation. If either machine misses a budget, record the result without blocking acceptance. Neither machine requires recurring PR or milestone runs. |

Compare each target with its own history. Investigate unexplained regressions
when repeating a measurement on any machine. An existing budget miss on an
example machine does not change the desktop budgets or set a minimum hardware
requirement. Local results cannot establish hosted capacity. The initial
baseline and routine PR checks do not depend on a GCP deployment. Measure
hosted DEV on [committed main](../../deployment/README.md#branch-and-working-tree-behavior)
after a separately authorized deployment.

### Baselines and run conditions

A baseline belongs to one host, operating system and toolchain. Changing
any of them, including a move from WSL2 to native Linux, requires a new
baseline. Keep the old one as history and do not apply its limits to the
new environment.

- **First baseline on native Ubuntu.** The reference commit is `dbe384101`.
  Its production source and build files match the Stage 0 revision
  `cee783ca1`. Keep the maintainer-approved limits until recalibration.
- **Conditions.** Use an otherwise idle machine and record background load.
  Keep database storage on the same drive for every run. Alternate base and
  candidate runs so a temporary slowdown cannot affect only one side.
- **Limits.** Before measuring a candidate, record the number of runs, the
  decision rule and the accepted false-alarm rate for the whole comparison,
  across all its metrics. Compare the base with itself to verify that rate.
  Use full comparisons to verify detection with injected slowdowns.
- **Small samples.** Do not block on a relative limit for a percentile that
  rests on one or two observations in each run. Report it as a warning.

Use the [native Ubuntu limits](../specs/engine-ubuntu-baseline-outcome.md)
and absolute budgets for all three uses of the [desktop runner](../specs/engine-performance-runner-outcome.md).

- For each engine separation PR, run the short comparison on all six
  workloads. A slowdown over 10% in all three pairs signals. Expect a false
  signal in about one comparison in five across the whole set.
- For each signal, blocking limit breach or single budget miss, run just
  that workload again in a separate session with fresh base runs. Compare
  reports manually. A clean follow-up means the finding did not repeat
  for that workload alone. Follow-ups and full comparisons signal above
  10% in at least nine of ten pairs. Only full comparisons inject slowdowns.
- Run the full comparison across all six workloads after about every five
  engine separation merges. Compare current `main` with the `main` measured
  at the previous milestone to detect cumulative regressions. Also require
  it for final verification in #850 and after changes to comparison or
  measurement code, the baseline or the reference desktop.

### Measuring a slice

Apply the [per-slice checks](../specs/game-engine-review-adr.md#checks-for-each-production-slice)
to every affected operation. Independently enforce all [ADR 0006 worker
limits and investigation triggers](0006-single-engine-worker.md#aggregate-budget)
and [ADR 0014 per-half budgets and sampling requirements](0014-match-state-records-and-live-sync.md#budgets).
Check ordinary and keyframe work separately. Repeat a breach with a fresh
base control. Investigate reproducible regressions before merge even inside
the absolute budgets. Small changes can also accumulate across merges.
If the candidate or clean base repeatedly breaches the host’s calibrated
baseline rule, the performance owner investigates. Hold changes affecting
that operation until the drift is corrected or the maintainer approves
recalibration on recorded evidence. Independent work can proceed.
Recalibration cannot waive an accepted budget.

A breach is *repeated* when it recurs in separate measurement sessions under
the decision rule recorded for each session. Two metrics that each warn once are not a repeat.

| Result | Effect on the merge |
| --- | --- |
| Relative slowdown repeats on the candidate with a clean base | Hold and investigate |
| Relative slowdown does not repeat | Record a warning |
| Candidate misses a latency budget more often or by more than the base, under the recorded rule | Hold and investigate |
| Candidate and base both miss a latency budget intermittently | May merge under the conditions below |
| Wrong outcome, failed recovery or a breach of the 2,000 ms failure limit | Hold. No tolerance applies |

**Intermittent budget misses.** A miss of an ADR 0006 or ADR 0014 latency
percentile does not hold a merge when all of these are true:

- The unchanged base misses the same budget under the same conditions.
- The candidate misses no more often and by no more than the base, using the
  run count and rule recorded in advance. Too few runs to tell is inconclusive.
- An open issue tracks the miss, its observed rate and its owner.
- The maintainer accepts it on the PR, with links to the evidence.

The budget keeps its value and the miss stays in the record. A miss that
becomes more frequent or larger is a regression. "Could not reproduce" is not
enough on its own, because an intermittent fault can pass several repeats.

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

The arrows show data flow. The ruleset defines mechanics and the places
where a game mode may vary them. A mode supplies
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

The match application resolves the inputs together and persists one immutable
match configuration with the preparation. It contains the versioned definition
IDs, the resolved play settings and the competition configuration validated
by Teams. The arrow into the engine carries only the play settings (geometry,
regions, limits, periods and selected rule options) and the rules session
bound to those IDs. Only Teams interprets budgets and roster eligibility.

Store the values and IDs, never the live session. On activation or cold
restore, the application binds a session using the stored selection. Execution,
each coach's offer and public presentation data use those same settings.
Recovery requires the corresponding behavior and restores the frozen values.
A missing implementation cannot be replaced with current league defaults.
Storing only version references would save space but require the full set of
historical definitions to remain available. Measure the additional bytes and
cold restore cost of storing the values.

## Ownership and allowed dependencies

[ADR 0013](0013-application-seams.md#decision) separates the application
from concrete Steps and distinguishes the view recorded at commit from
the private choices sent to each coach. Adapters and comparison tests make
both boundaries enforceable. See [the area map](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/35436db8f5d8df615a3b7186d47a7d0bca97dc9f/docs/specs/engine-structure-review.md#L89-L109)
and [the boundary analysis](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/35436db8f5d8df615a3b7186d47a7d0bca97dc9f/docs/specs/engine-structure-review.md#L487-L511).

The table lists allowed source dependencies between areas. The application
and team services define the interfaces they need from adapters. Those
services can call an adapter without importing its concrete class.

| Area | Owns | May depend on |
| --- | --- | --- |
| Shared engine | Execution, sequencing, suspending and resuming play, common game primitives, play settings and rules session contracts | No other area |
| Ruleset and game mode | Mechanics, legal decisions, ordered outcomes and supported mode variations | Engine contracts and model. A mode may use its ruleset’s declared extension points. |
| Shared Teams | Competition configuration and eligibility, catalog lookup contract, saved teams, validation and freezing match teams | Engine contracts for play settings, skills and definitions |
| Ruleset-specific catalogs and validators within Teams | Edition roster data, costs and legality checks | Teams interfaces and engine contracts for skills and definitions |
| Match application | Validation and configuration resolution, immutable match configuration, creation, joining, activation, authorization, lifecycle, deadlines and retries | Engine contracts and Teams validation, policy and frozen values. Defines lookup, storage and projection interfaces. |
| Shared Presentation | Public views, private offers, server presenter interfaces and presenter lookup contract | Read-only engine facts, application projection contracts and team display data |
| Ruleset-specific server presenters within Presentation | Mapping edition reports, skill markers and splash facts to presentation data | Presentation interfaces, read-only engine facts and read-only reports of their own ruleset |
| Persistence | Durable writes, checkpoints, receipts, match records and recovery | Application and Teams storage contracts and values, engine snapshot contracts and immutable recorded values |
| Transport and startup | V2 messages, connections, enrollment, recipient checks and live publication. Startup owns the registry. | Application services, presentation data and team catalog interfaces. Only startup wiring may import concrete implementations across all areas. |

The selected rules session supplies the decision owner, legal choices,
outcomes, phase boundaries and [staging rules](#staged-placements-and-revoked-access).
The application checks the caller and request,
then asks the session to execute. Presentation builds the recorded view
before the [atomic commit](0014-match-state-records-and-live-sync.md#the-transaction).
Publication follows a successful commit. A rollback publishes nothing.
[Private offers](0014-match-state-records-and-live-sync.md#public-view-and-coach-offers)
derive from the pending decision and stay out of records and keyframes.
A presentation callback cannot advance the engine to obtain a missing fact.

Isolate the BB2025 parts of `NativeRollPresentation`, `SkillMarkerProjection`
and `MatchSplashRules` in the ruleset-specific presenter package. Register
them behind Presentation interfaces. Package tests must prevent shared
Presentation from importing concrete edition reports or presenters. Rules
must never import presenters.

### Enforcement and registration

Start with package dependency tests. Inventory each existing exception by
source, enclosing member or schema field, operation, target and occurrence
count. Include literal selectors and registration keys. Reject any new
violation even when another disappears. Retire an exception as its last use
goes away. A rename requires review of the new location. The
[equal-count substitution](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/35436db8f5d8df615a3b7186d47a7d0bca97dc9f/docs/specs/engine-explicit-ruleset-dependencies.md#L543-L561)
demonstrates why a total alone fails.

After [stages 0 and 1](#delivery-order), extract Maven modules progressively
when the module can compile without a reverse dependency. Extracting all
seven at once would require breaking the current cycles in one change.
Keep both structural and behavioral checks after extraction. A compiler
cannot detect a shared comparison against the name of a BB2025 ability.

Startup builds and seals an explicit registry of versioned definitions,
factories, defaults, permitted mode overrides, team catalogs and presenters. Validate
required keys, uniqueness and override permissions at startup. Only startup
accesses the whole registry. Inject a read-only lookup of definitions and
session factories into the application resolver and a presenter lookup
into Presentation, both keyed by the same selection. Inject a read-only
catalog lookup into Teams keyed by ruleset and catalog version. All other
consumers receive bound contracts or values. Teams validates the competition options
against the selected definitions. Reject missing, ambiguous or unsupported
combinations on creation and restore. A declared default is valid only
where the definition permits it. Never cache the selected implementation
globally or let classpath order choose it.
[The current discovery paths](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/35436db8f5d8df615a3b7186d47a7d0bca97dc9f/docs/specs/engine-explicit-ruleset-dependencies.md#L187-L214)
can skip a failed load or overwrite a key. An explicit list costs maintenance
but makes omissions testable. No runtime plugin loader is required.

### Team validity and competition eligibility

Under [ADR 0009](0009-account-owned-match-ready-teams.md), keep one
authoritative server validator for drafts, saved teams and match entry.
A league changing its requirements does not invalidate or
rewrite a saved team. A team costing 1,150,000 remains editable when a
competition lowers its budget to 1,000,000. It cannot enter a new match on
those terms. An invitation issued under the earlier budget keeps that budget.

Teams resolves the catalog for a new draft or an existing saved team
without requiring a match. Use the draft’s ruleset and catalog version.
All four saved formats also carry those fields in the envelope. Reject
inconsistent metadata. Preserve owner access, editing rights and the
[existing migration rules](../team-builder-contract.md#team-data-and-visibility).
Never silently substitute the latest catalog. Keep BB2025 catalogs and
validators behind Teams interfaces. Package tests must reject imports of
edition implementations from shared Teams code.

Keep the current team creation screen. BB2025 and its standard mode are
the only production choices, and leagues have yet to be designed. Defer
ruleset, game mode and league selectors. The server-side lookup applies
to new and existing teams regardless of when those controls are added.

When a coach creates or joins a match, the application verifies ownership,
the selected team revision and the right to enter. It passes Teams the
frozen competition configuration and applicable play settings for both
selections. Teams validates each selection and produces a match team without
importing the application or reading current league settings. The application
persists the selection. Later edits to a saved team cannot alter that copy.
Give team data its own versioned representation so a browser response
change cannot break a saved team or a preparation.
See [admission and stored constraints](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/35436db8f5d8df615a3b7186d47a7d0bca97dc9f/docs/specs/engine-implicit-ruleset-assumptions.md#L377-L394).

Before changing the serializer, capture synthetic documents using the
[existing writer](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/35436db8f5d8df615a3b7186d47a7d0bca97dc9f/ffb-server/src/main/java/com/fumbbl/ffb/server/team/SavedTeamJson.java#L32-L71).
Cover format 1 with both local owners and formats 2–4 with account owners.
Load those documents with the candidate. Compare ruleset, catalog version,
team ID, owner, revision, players, colors and formations, including defaults
where the format omits them. Test an authorized edit and reload for every
editable case. Reject a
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

[ADR 0007's phase model](0007-server-owned-turn-sequence-presentation.md#phase-model)
defines the shared phase names and boundary markers. The listed skills
and decisions describe BB2025's mapping. Each ruleset maps its own decisions
and outcomes to those phases as they settle. The worker records the markers
and saves the phase cursor with the same revision. Recovery resumes from
that cursor. The turn index and replay seek use the recorded markers.

Each computer coach declares the rulesets and modes it supports. Reject an
unsupported pairing before creating a match. Keep matchmaking and execution
independent of individual tactics. For example, a policy that assumes eleven
players and the standard pitch cannot safely propose a smaller mode’s setup.
Use controlled decisions and dice for both separation proofs so neither
depends on extending Bogruk or another [computer coach](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/35436db8f5d8df615a3b7186d47a7d0bca97dc9f/docs/specs/engine-implicit-ruleset-assumptions.md#L437-L452).

## Staged placements and revoked access

For each procedure, including a permitted mode override, the selected
rules session declares the eligible participants, legal adjustments and
base positions. It also supplies three facts the application needs to
manage the stage without inspecting BB2025 Steps, turn modes or action IDs.

| Declaration | How the application uses it |
| --- | --- |
| Stage kind (setup or kick-off event) | Select the application-owned [adjustment limit](0008-staged-placements.md#limits). A mode cannot raise it. |
| Confirm, decline and other actions that end the stage | Apply the declared outcome for each action. Commit final positions, pass the confirmed selection to the engine or discard the pending changes. |
| The confirming action’s legality check | Run it at the adjustment limit and on [forced confirmation](0008-staged-placements.md#disconnect-and-clock-expiry). Apply ADR 0008’s fallback for the stage if the positions are illegal. |

At the limit, stop accepting adjustments and keep the applicable confirm,
decline or end action available. Reaching the limit never ends the stage.
The application enforces authorization, revision checks, deduplication,
publication and [durability](0008-staged-placements.md#durability).

The application applies staged changes only to player positions and
selections on the in-memory overlay. This path cannot draw dice or
offer an opponent a decision or reaction. Under the shared
[staging criteria](0008-staged-placements.md#what-is-staged), confirmation
must validate or supersede every adjustment. Review each procedure for
hidden information that a placement or selection could reveal. An action
that fails any criterion must be durable. ADR 0008’s stage table maps these
criteria to BB2025.

[ADR 0005](0005-bounded-provider-revalidation.md#pushes) requires a fresh
local authorization check for each state push. [ADR 0008](0008-staged-placements.md#live-delivery-best-effort)
forbids database, provider and service calls for standalone staged broadcasts.

**Exclude only standalone `stagedPlacement` frames from ADR 0005 state
pushes.** These frames show unconfirmed public positions and selections.
They carry no offer and do not advance the durable revision. The publisher
checks current enrollment, token expiry and the remaining worker budget
without refreshing local permissions. A locally revoked viewer can keep
receiving these frames until a check detects the denial and removes the
viewer or the token expires. [Finding D1](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/35436db8f5d8df615a3b7186d47a7d0bca97dc9f/docs/specs/engine-structure-review.md#L41-L72)
documents the exposure from code and tests. It reports no incident.

Incoming requests, including staged actions, still require a local refresh.
The same applies to confirmations, state updates, private offers, chat,
preparation notices and reconnect responses even when they include staged
positions. Keep the recipient checks in [ADR 0001](0001-active-match-publication.md)
and the [bounded publication query](0006-single-engine-worker.md#blocking-work-and-fan-out)
for those state pushes.

A bounded local query per staged broadcast would detect revocations sooner
but add blocking work on the shared worker. The [architecture map](../agents/architecture-map.md#invariants-to-check-in-review)
records the exception and [ADR 0008](0008-staged-placements.md#consequences-and-known-gaps)
records the exposure and when to reconsider it.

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

The [stored-format rule](../agents/architecture-map.md#invariants-to-check-in-review)
and [ADR 0014](0014-match-state-records-and-live-sync.md#formats-and-compatibility)
allow a match-only exception during development. This saves the cost of
repeated historical migrations while the design changes. Each use loses
match history and requires a reversible operational procedure.

The maintainer approves each incompatible transition, environment, affected
versions, losses and recovery point separately. Normal retention continues.
A restart, ordinary deploy or failed restore cannot trigger a reset.
**This decision authorizes no deletion.** Require a verified match-only
inventory, a tested backup of the database and matching software, and a
rehearsed [reset and paired rollback](../specs/game-engine-review-adr.md#reset-and-rollback-checks).
Stop if ownership is unclear or intervening writes remain unreconciled.

### Before public release

End the exception on entry to the [pre-release gate](../roadmap.md#before-public-release-match-compatibility-and-recovery).
Use the [recovery evidence checklist](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/35436db8f5d8df615a3b7186d47a7d0bca97dc9f/docs/specs/engine-persistence-boundaries.md#L456-L470).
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
Finish both halves. Compare the restored phase cursor, ordered markers,
turn index and replay seek with uninterrupted play. Changing a display
label must preserve choices. Reintroducing a literal Dodge check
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
replaces the High Kick procedure at the BB2025 kick-off result extension
point declared in [stage 6](../specs/game-engine-review-adr.md#implementation-stages).
Give the override a different legal placement. Verify the offer and the
server’s handling of both the new choice and a now-illegal default choice.
Cold restore at the pending choice before any placement and check that the
same procedure resumes. Stage the placement. It must produce no durable
revision or record. Cold restore again and verify the base positions.
Repeat the placement and confirm. Compare the single new revision, record,
receipt, replay and next offer with uninterrupted execution.
Check that standard BB2025 and the configuration-only mode use the default.

**Competition change.** Change the budget and eligible rosters between
creation and joining, then again during a save. Cold restore must preserve
the earlier terms and private choice. New matches enforce the new terms.
Verify that the original saved teams remain editable and that an altered
saved team cannot change a frozen team. See [the league scenario](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/35436db8f5d8df615a3b7186d47a7d0bca97dc9f/docs/specs/engine-implicit-ruleset-assumptions.md#L540-L550).

The 26 × 15 dimensions in [ADR 0003](0003-coach-oriented-angled-pitch.md#pitch-and-orientation)
describe the standard pitch and supported presentation. Keeping those
dimensions universal would block the server
proof. Retain coach orientation and camera behavior. Other pitch layouts
remain future presentation work.

## Delivery order

Use the [implementation stages and exit checks](../specs/game-engine-review-adr.md#implementation-stages)
to order independently releasable changes. Stage 1 can inventory dependencies
and add tests alongside stage 0 if it changes no production code. Both
must finish before any production restructuring, including module extraction.
Keep Java, Maven, MariaDB and the current browser stack. A technology change
needs a separate decision.

Before adding the proofs, remove fixed assumptions from shared code and
BB2025. In stage 4, move staging and offer decisions out of
[SetupStaging](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/35a6182315475d5e6defbc456bef89c38c5fa07d/ffb-server/src/main/java/com/fumbbl/ffb/server/match/SetupStaging.java#L58-L191)
and [KickoffActions](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/35a6182315475d5e6defbc456bef89c38c5fa07d/ffb-server/src/main/java/com/fumbbl/ffb/server/match/KickoffActions.java#L100-L118)
into the selected rules session. Include a negative control in stage 4.
Have a test procedure declare a move that requires a die roll as staged.
Reject the declaration before drawing dice or changing the overlay. Verify
that the real Quick Snap move onto a trap door still takes the durable path
when it can trigger a roll.

In stage 6, BB2025 must declare High Kick
as an overridable kick-off result and register [its existing behavior](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/35436db8f5d8df615a3b7186d47a7d0bca97dc9f/ffb-server/src/main/java/com/fumbbl/ffb/server/step/bb2025/kickoff/StepApplyKickoffResult.java#L526-L555)
as the default. Prove unchanged standard play and recovery before adding
any override. In stage 8, inspect each proof's diff independently.
If a fixture needs another shared change or a mode needs a BB2025 edit,
return that work to the prerequisite stage.

## Alternatives considered

| Approach | Correctness, regression risk and recovery | Maintenance, cost and delivery | Performance |
| --- | --- | --- | --- |
| In-place refactoring | Small moves preserve existing pause and recovery paths, but can carry hidden rules into new packages. | Lower initial change cost. Untangling shared ownership within existing structures can require repeated edits. | Retains known paths. Moving code alone demonstrates no gain. |
| Selective replacement | Test one replacement against its predecessor, including the next decision after cold restore. Adapters introduce new failure points. | Pay for explicit contracts and comparison fixtures. Retire old dependencies in independently releasable slices. | Measure each replacement and its adapter overhead against the same workload. |
| Boundary and test hardening alone | Catches new dependencies and protects existing behavior. Leaves current assumptions in offers and recovery. | Lowest initial disruption. Adding another edition would still require changes to shared code. | Little runtime change. Existing costs remain. |
| Complete rewrite | Must reproduce pauses, dice, retries, records, recovery and viewer boundaries across the whole engine. The measured tests leave gaps. | Freedom to redesign every dependency at the highest replacement and cutover cost. | No measured speed advantage. Requires comparable workloads before cutover. |

## Consequences and known gaps

The executor keeps its continuation and recovery paths. Explicit contracts
let us check each replacement separately. Adapters can still misroute a
decision or expose a private offer. Import checks miss literal selectors,
and the [measured coverage](#evidence-and-acceptance) leaves untested paths.
The full-match proofs and focused comparisons remain implementation work.

Staged delivery can outlast a local revocation. A whole-database rollback
can rewind account and saved-team edits. The [baseline investigations](#before-any-production-restructuring)
remain prerequisites, and local results cannot establish hosted capacity.

## Revisit conditions

- Reconsider selective replacement if a proof still requires shared edits
  after preparation, recovery cannot be preserved or a measured regression
  cannot be resolved within the accepted budgets.
- Reconsider a bounded local check for staged broadcasts if delivery after
  revocation causes an incident or moderation requires immediate cutoff.
- End the development reset exception at the [pre-release gate](#before-public-release).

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

The [handoff](../specs/game-engine-review-adr.md#acceptance-criteria-and-handoff)
requires an ordered implementation backlog. [Roadmap stage 1](../roadmap.md#1-engine-separation-550)
stays open until the implementation and verification criteria are met.

## Changes

### 2026-12-20T06:57:01Z — Acceptance of selective replacement

The maintainer [approved the final design](../specs/game-engine-review-adr.md#maintainer-acceptance)
for #792 after the [design discussion](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/792#issuecomment-7881747414)
and review of [PR #815](https://github.com/the-grognard-codes/moles-under-the-pitch/pull/815).
The [unnumbered draft](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/a989d3aec887364056124594ab448b8790ac8a6d/docs/adr/engine-separation.md)
became ADR 0015. Selective replacement preserves the native continuation
and recovery paths while making each boundary independently testable.

### 2026-12-23T05:22:08Z — Baselines per environment and intermittent budget misses

- **Changed:** each baseline is tied to one environment. Base and candidate runs alternate, and the false-alarm rate is set and checked in advance. An intermittent budget miss shared with the unchanged base can merge under stated conditions.
- **Previously:** a breach was repeated once with a fresh base control. The record did not define a repeated breach, the number of runs or how to treat a miss that also occurs on unchanged code.
- **Why:** the [#863 rerun](https://github.com/the-grognard-codes/moles-under-the-pitch/pull/863#issuecomment-7969840637) failed on its clean base, whose production code matched the accepted baseline. All three initial base runs missed the delivery budget and the later ones did not. The desktop is also moving from WSL2 to native Ubuntu.
- **Source:** [#863 performance exception](https://github.com/the-grognard-codes/moles-under-the-pitch/pull/863#issuecomment-7980543288), [Stage 0 baseline](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/822#issuecomment-7939545526)

### 2026-12-30T21:28:12Z — Desktop comparisons for engine separation

- **Changed:** Baselines and run conditions now specify short PR comparisons, single-workload follow-ups and full milestone and verification runs. Measuring a slice applies each session’s recorded rule.
- **Previously:** Each production PR ran affected checks. The desktop runner required ten pairs and injected slowdowns for a passing comparison.
- **Why:** Three pairs reduce desktop downtime. Fresh follow-ups address the higher false signal rate, and periodic full comparisons check cumulative drift and delay detection.
- **Source:** [#889 timing estimates and replay of the #878 measurements](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/889)

### 2026-12-30T21:45:05Z — Reference machines

- **Changed:** The Desktop row points to the schedule for short comparisons, follow-ups and full comparisons.
- **Previously:** The table still directed each production PR to run only the affected checks.
- **Why:** Each engine separation PR needs a short comparison across all six workloads.
- **Source:** [#890 review of the Desktop row](https://github.com/the-grognard-codes/moles-under-the-pitch/pull/890#discussion_r5103372067)
