# Draft and saved team catalog resolution

[Issue #829](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/829) ·
[Map #550](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/550) ·
[Stage 3](game-engine-review-adr.md#implementation-stages) ·
[ADR 0015](../adr/0015-engine-separation.md#team-validity-and-competition-eligibility)

The original catalog comparison used base
`f7457833e8299de992c2410335724a718f22421e`. The [merge verification](#merge-verification)
below covers the subsequent checkpoint and writer changes from #895.

## Catalog ownership

[Shared Teams](../../ffb-teams/src/main/java/com/fumbbl/ffb/server/team)
depends only on the JDK and minimal-json. It owns the catalog key, draft
evaluation, saved envelope, storage contract and migration checks.
[BB2025](../../ffb-teams-bb2025/src/main/java/com/fumbbl/ffb/server/team/bb2025)
supplies the draft and formation formats, roster defaults, prices, validation
and frozen facts. The server packages both modules. The cleanup command
now wires its structural reader and JDBC store in startup. Its local and
cloud launchers use the new entry point. No cleanup or migration runs
during startup or team lookup.

[Startup](../../ffb-server/src/main/java/com/fumbbl/ffb/server/startup/StartupRegistry.java)
binds the current exhibition catalog and a separate reader for retained
draft formats. Only an exact ruleset and version match can price a draft.
An unavailable version stays visible without a total. An available older
catalog can evaluate choices but requires explicit migration before writes
or entry. Earlier Human catalogs remain available only as frozen match
facts in production. The current creation screen, permissions, schemas
and stored versions are unchanged. There are no new selectors or league settings.

The [dependency test](../../ffb-server/src/test/java/com/fumbbl/ffb/server/architecture/EngineDependencyBoundaryTest.java)
scans both modules and checks synthetic imports of a validator and match
application from shared Teams. The [inventory](../../ffb-server/src/test/resources/engine-dependency-exceptions.tsv)
retires the corresponding edition references from shared Teams and the
browser team adapter, the second validator in MatchService and the cleanup
command's dependency on persistence from Teams. It retains the existing
match freezer's concrete catalog dependency and tracks the moved schema fields.

## Fixed inputs and results

| Operation | Evidence |
| --- | --- |
| New draft, validation, save and reload | [SavedTeamCompatibilityTest](../../ffb-server/src/test/java/com/fumbbl/ffb/server/match/SavedTeamCompatibilityTest.java) selects each of two catalogs in turn. Eleven Human linemen and two rerolls cost 650,000 or 670,000. Switching the selection preserves the original total and makes the older selection read-only. [BrowserTeamJsonTest](../../ffb-server/src/test/java/com/fumbbl/ffb/server/local/BrowserTeamJsonTest.java) checks that the frozen facts and browser catalog identify the same revised prices. |
| Ownership, defaults and edits | The same suite uses the [pre-change corpus](../../ffb-server/src/test/resources/team-827/README.md) for home and away format 1 and account formats 2–4. It compares bytes, players, colors and formations, updates editable revisions from 7 to 8, and rejects stale and foreign writes. Account format 2 still needs migration. |
| Missing or inconsistent versions | Each format rejects header disagreement and a mismatched catalog column. Unsupported pairs have no price. Missing and misbound registrations fail. [BrowserSavedTeamJsonTest](../../ffb-server/src/test/java/com/fumbbl/ffb/server/local/BrowserSavedTeamJsonTest.java) covers retries, unavailable imports, omitted formations and older line-of-scrimmage templates. |
| Saved team display | The [builder workbench tests](../../site/test/builder-workbench-browser.test.mjs) supply a stored and current value of 550,000 GP. The builder shows “Total unavailable” for a retired Human catalog and the server’s 605,000 GP for an Orc team awaiting migration, even after fetching the Orc catalog. Neither view shows current prices, treasury, skill points or a spending breakdown. New drafts restore live estimates. |
| Eligibility | A valid 1,120,000 team fails a 1,000,000 entry budget and remains editable. The exhibition preset still limits saves to 1,150,000. A future competition can check a separate entry budget without changing that preset. |
| Creation and join | [MatchServiceTest](../../ffb-server/src/test/java/com/fumbbl/ffb/server/match/MatchServiceTest.java) and [V2PreparationServiceTest](../../ffb-server/src/test/java/com/fumbbl/ffb/server/match/V2PreparationServiceTest.java) exercise source versions, frozen facts, retries and invalid selections. Each entry reads and validates the saved choices once. |
| Recovery | [CompactMatchSnapshotTest](../../ffb-server/src/test/java/com/fumbbl/ffb/server/match/CompactMatchSnapshotTest.java) checks the frozen Human–Orc teams against the original fixture and rejects its retired checkpoint layout. It restores a compatible checkpoint from a different writer and compares offers, dice, ordered outcomes and presentation with uninterrupted play. |

The [team probe](../../tools/engine-performance/fixtures/teams/README.md)
gave the same behavior SHA-256 on the base and candidate for list, load,
edit, validation, catalog, preparation and join across all four scenarios,
`ddd8276354aaf4a14bab797231154e1997084d668ad5ac0c7a1a8e3d96c25663`.
The [recorded replay](engine-recorded-replay.md#run-from-the-repository-root)
resumed the base checkpoint at revision 465, event 466, draw 155 and matched
both coaches' offers and ordered records through full time. Both runs
reported 932 decisions, 284 draws, 397 faces, 929 records, 2,640 outcomes,
30 keyframes and a 0–1 score.

## Worker verification

All 126 focused Java 21 tests passed across account access, owner edits,
formation defaults, team serialization, catalog registration, preparation,
recovery and the dependency boundary. The four native shards passed 202
suites. The MariaDB contract job exercised 75 tests across ten suites with
no skips, including account access, setup, persistence and publication.
The opt-in Chromium viewer expiry test passed separately with
`MUTP_VIEWER_EXPIRY=1` and `-DforkCount=0` from the server module.
**The default forked viewer run fails on the base and candidate.** Surefire
reports a corrupted standard input stream when Chromium runs in this worker,
even though the viewer assertions pass.

The baseline, workflow validation and local review tools jobs passed.
The cleanup launcher passed ten fixture tests without touching a live service.
The packaged server ZIP contained one copy of the Teams and BB2025
classes in the server JAR and no duplicate Teams libraries. The instrumented
[storage probe](../../tools/diagnostics/storage-gate/probe) passed the trace and
publication checks with `-Dstorage.trace=observe` and all six Node checks.
Without that property the trace assertion fails on both revisions.
Standalone engine review fixtures inherit read-only Git paths on both
revisions. They passed in the isolated local review tools job. The Windows
Docker Desktop mount check needs Windows. The Linux proxy image and nginx
transport checks need Docker and nginx, which this worker lacks.

The 20 recorded replay checks passed with Java integration enabled. All 21
fuzz tests passed, including both team selections over 1,000 seeds. The four
PR fuzz matches for seeds 1–4 completed 897 decisions and 19 probes.
The hosted Chromium job passed all 13 scripts, including the signed-in
[builder journey](../../site/test/builder-browser.test.mjs) and the
[workbench](../../site/test/builder-workbench-browser.test.mjs). The two
saved team pricing cases reproduced the wrong 550,000 GP total on
`7f5c332a5c481d26b4f494cdb9ba2384ea1ea8ea`. After the fix, all 46 hosted
tests passed. Both pricing states fit at 1440×900 and 390×844. Static checks
passed for 595 assets, 32 asset tests, 680 browser unit tests, 13 site tests,
the BB2025 source audit and both Hosting artifacts.

## Merge verification

After [#895](engine-stored-identities-outcome.md#compatibility-decision), the
server fingerprints the POM and production tree of both Teams modules along
with the other server inputs. The [boundary test](../../ffb-server/src/test/java/com/fumbbl/ffb/server/architecture/EngineDependencyBoundaryTest.java)
passed on base `725eb02d7b6837069d0ff311fa09df97a9689c2f`, detected the
four missing inputs on the initial merge and passed after the fix.
An independent calculation over 1,710 files matched the writer ID in the
ordinary and shaded server JARs and in the server ZIP,
`a570be279f4d90a1187f34ac3a22a4ce305a689571844618f2444bb8e0a35342`.

The base exported a layout 4 checkpoint at revision 465, event 466, draw 155.
The merged build resumed it using the [recorded replay](engine-recorded-replay.md#run-from-the-repository-root).
Both reports were identical through full time, with 932 decisions, 284 draws,
397 faces, 929 records, 2,640 outcomes, 30 keyframes and a 0–1 score.
**Layout 3 remains unsupported.** Saved team formats 1–4 are unchanged.

Java shards 1, 2 and 4 passed 147 suites, including the dependency inventory,
catalog compatibility, preparation and match service tests. Of 919 tests,
908 passed and 11 were skipped. The MariaDB job exercised all eight skipped
database cases and passed all 77 tests across ten suites. The other three
skips were opt-in viewer expiry, preview workload and recovery artifact checks.

## Desktop evidence required before merge

**Pending on the reference desktop.** Use a trusted controller with the
new module classpaths. Run the [short comparison and full comparison with
slowdowns](engine-performance-runner-outcome.md#choose-a-comparison) because
the runner classpaths changed. Measure worker, replay, storage, cold restore,
teams and training against the clean merge base under matched conditions
and compare both builds with the [host baseline](engine-ubuntu-baseline-outcome.md).
Apply ADR 0006 and ADR 0014 limits independently in each half, separating
ordinary and keyframe work. Repeat signals with fresh controls. Noise or
mismatched conditions are inconclusive. Hold affected work for reproducible
regressions or cumulative drift until corrected or recalibrated with evidence
and maintainer approval. Worker behavior checks do not establish desktop timing.
