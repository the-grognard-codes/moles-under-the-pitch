# Implicit ruleset audit outcome

[Issue #789](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/789) ·
[Parent #550](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/550) ·
[Report](engine-implicit-ruleset-assumptions.md) ·
[Local map](game-engine-review-adr.md#scope-and-deliverables) ·
[Reviewed revision](https://github.com/the-grognard-codes/moles-under-the-pitch/tree/72f9dcf2ead2bc178770eb35336e8206050e7309)

**Answer for the map.** Removing named BB2025 dependencies leaves independent
decisions in coordinate transforms, setup and repair, period and event logic,
skill prompts, roster policy and recorded readers. Resolve one immutable
match configuration. Share its geometry and limits across all consumers.
Give the ruleset control of legal choices and exceptions. Bind league terms
when the match is admitted. The strategy choice remains open for
[#792](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/792).

The [game mode clarification](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/789#issuecomment-7761697894)
includes fixed values inside BB2025. The report covers those alongside
shared Java, and separates the two client inventories. It proposes tests
for the implementation backlog. No new production edition, mode, UI,
schema, decision or regression suite was introduced.

## Acceptance evidence

| Requested evidence | Result |
| --- | --- |
| Pitch regions, orientation, reversal, exits and consistent setup limits | [Geometry and exit paths](engine-implicit-ruleset-assumptions.md#pitch-and-coordinates) and [manual, automatic and saved setup](engine-implicit-ruleset-assumptions.md#players-and-setup) identify the inputs, derived regions and a present discrepancy. |
| Search and scenario matrix, proposed ownership, consequences and dispositions | [Reproduction](engine-implicit-ruleset-assumptions.md#search-and-scenario-matrix) ties the [explicit inventory](engine-explicit-ruleset-dependencies.md) to source-level traces. [Bounds callers](engine-implicit-ruleset-assumptions.md#bounds-callers) cover all 184 matching lines in 71 files. |
| Edition, pitch/roster and league walkthroughs, including remaining shared changes and blind spots | [Mechanics and offers](engine-implicit-ruleset-assumptions.md#mechanics-offers-and-presentation), [league and team admission](engine-implicit-ruleset-assumptions.md#league-and-team-admission) and [limits of inspection](engine-implicit-ruleset-assumptions.md#reproduction-and-limits) distinguish policy from common execution and storage. |
| Fixed values and separate client impact | The geometry, setup and league tables plus [periods and kick-off](engine-implicit-ruleset-assumptions.md#periods-and-kick-off) distinguish mode inputs, edition effects and technical limits. [Browser](engine-implicit-ruleset-assumptions.md#browser) and [computer player](engine-implicit-ruleset-assumptions.md#computer-player) changes are informational. |
| Two proposed proofs | [Proof cases](engine-implicit-ruleset-assumptions.md#proof-cases) give distinct mechanics and limits on the standard pitch, a smaller BB2025 mode interleaved with a standard match, a package-test negative control and altered league settings across restore. |

## Focused checks

* Repeated the six Java searches in the report on the pinned Git tree.
  The product paths are unchanged since the explicit audit. Checked
  source paths and line ranges for 400 references in the report across
  232 files. Verified local links and matched the bounds index to the
  exact file and line set in that tree.
* Compared the four diagrams at `T/TeamFormations.java:63–86` with decoded
  `B/team-formations.ts:49–64` starters for jerseys 1–11. Names, squares
  and assignments matched. Projecting each diagram for both teams gave
  eleven distinct own-half squares. Counts on the central line and in
  the two wide zones were (5,2,2), (7,1,1), (3,2,2) and (3,0,0) in source
  order. The rows at `M/SetupSession.java:1153–1157` give (3,1,1).
  With seven jerseys the browser generated two empty groups.
* Exercised the [saved formation counterexample](engine-implicit-ruleset-assumptions.md#do-the-limits-agree)
  with jersey numbers 1–11 in the listed order. Both
  [TeamFormations.Formation](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/72f9dcf2ead2bc178770eb35336e8206050e7309/ffb-server/src/main/java/com/fumbbl/ffb/server/team/bb2025/TeamFormations.java#L18-L36)
  and `B/team-formations.ts:8–26,35–43` accepted it and rejected the
  first seven assignments alone. Applying the
  [line bounds](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/72f9dcf2ead2bc178770eb35336e8206050e7309/ffb-common/src/main/java/com/fumbbl/ffb/FieldCoordinateBounds.java#L32-L36)
  to the projected front row counted one for each side. Rejection at
  [native confirmation](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/72f9dcf2ead2bc178770eb35336e8206050e7309/ffb-server/src/main/java/com/fumbbl/ffb/server/mechanic/bb2025/SetupMechanic.java#L116-L125)
  is inferred from those predicates. A full server session was not run.
* Java assertions checked double reversal of every standard square, 195
  per half, 52 in the home upper wide zone and four corners. At (26,7)
  the transformed value is a box and a second transform does not return
  the input. At (17,10) the BB2025 corner predicate returns false and
  direction roll 1 throws `IllegalStateException`. These probes ran on
  class files emitted before the compiler close error below.
* In Node 26, used the NICE weather actor in frame 1 from
  `browser-client/test/passing-presentation.test.ts:34–40`. With the
  rest unchanged, `B/setup-protocol.ts:133–134,305–316` accepted home
  turns 6 and 8 and rejected turn 9, half 3 and a range grid sliced
  to 18 columns of 11 characters.
* Existing controls for the proposed setup tests include
  `ffb-statetest/src/test/java/com/fumbbl/ffb/test/DefaultSetupSessionTest.java:20–36,40–64,71–112,126–137`
  and `ffb-statetest/src/test/java/com/fumbbl/ffb/test/SavedFormationSessionTest.java:37–52`.
  They cover standard setup, perspective, retries or restoration.
  Both new match proofs remain proposals.

## Worker validation

* Maven 3.9.9 with Temurin 21.0.11 failed on `mvn test` and
  `mvn clean install`. Both failures reproduced on the unchanged base
  above. Windows denied Java's real-path lookup when closing dependency
  JARs during `ffb-common` compilation. A checkout-local Maven repository
  reproduced the denial. The reactor never reached the Java tests or
  downstream modules.
* `npm ci --prefix browser-client`, the BB2025 source audit, 672 browser
  unit tests, site check, 13 site tests, Firebase environment verification,
  dev and prod Hosting assembly and artifact verification passed. The
  asset suite passed 32 tests and checked 594 delivered assets. The local
  Static delivery gate passed. No deployment was made.
* `npm run test:browser --prefix site` passed 44 hosted cases in 13 suites
  and 76 interaction runners across four shards. These covered desktop
  and mobile views, live play, reconnect, recovery and replay. The local
  coverage gate verified all five reports against the reviewed revision
  with no skips.
* On the unchanged base Windows denied Node’s ancestor metadata lookup
  and the read-only asset fixture’s hard links. The retries used Node's
  preserve-symlinks flags, a local temporary directory and a temporary
  checkout-only fallback to copy the fixture files and use Node’s synchronous
  copy on the blocked recursive copies. No assertions or tracked scripts
  were changed.
* The extra engine diagnostic suite passed four tests. The optional
  computer-player run reported retention and daemon failures and hung
  after the last test. A bounded rerun on the unchanged base produced
  80 passes and the same 16 failures from Windows path, process cleanup
  and process query restrictions.

Use the answer and report above as the resolution evidence for #789 and the
decision index on #550. The dispatcher owns PR links, issue updates and Git
operations.
