# Match configuration and eligibility at creation

[Issue #831](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/831) ·
[Map #550](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/550) ·
[Stage 3](game-engine-review-adr.md#implementation-stages) ·
[ADR 0015](../adr/0015-engine-separation.md#match-configuration-ownership)

The comparison base is `bed2112cd6b468ebf760a81fd9426e64c110a9d1`.
The dispatcher supplies the candidate revision on the PR.

## What changes for coaches

The invitation fixes the terms for both teams. Both coaches can still edit
their saved teams, including a team that exceeds a later entry budget.
Existing matches keep their own copies of players, skills, prices, resources,
colors and formations. BB2025 standard exhibition remains the only production
choice. Tests supply the changing competition. No league administration,
selector, migration, deployment or reset is included.
The [#789 admission example](engine-implicit-ruleset-assumptions.md#league-and-team-admission)
supplies the budget and roster change. The existing BB2025 purchase rules
still apply. A second purchase per player would need a new supported policy.

[MatchAdmission](../../ffb-server/src/main/java/com/fumbbl/ffb/server/match/MatchAdmission.java)
reads the creation terms after checking for a retry and before selecting
the first team. Account invitations, computer matches and role-based
preparation share this code. The application checks entry rights, ownership
and expected revision. [TeamEntry](../../ffb-teams/src/main/java/com/fumbbl/ffb/server/team/TeamEntry.java)
uses the saved revision's existing evaluation. The
[competition](../../ffb-teams/src/main/java/com/fumbbl/ffb/server/team/Competition.java)
can restrict entry within the catalog's roster, budget and skill limits.
[BB2025 Teams](../../ffb-teams-bb2025/src/main/java/com/fumbbl/ffb/server/team/bb2025/RosterCatalog.java)
checks the supported player count and resolves the immutable match team.
The existing catalog still governs saving and editing.

The [dependency inventory](../../ffb-server/src/test/resources/engine-dependency-exceptions.tsv)
retires the concrete roster and draft references from preparation and
freezing. The existing BB2025 formation type still crosses the application
boundary. Frozen player construction moved into the existing Teams modules.
They have no application imports. Match binding and persistence still depend
on server sessions and match documents, so a separate application module
would introduce a reverse dependency.

## Compatibility

- [Private preparation](../../ffb-server/src/main/java/com/fumbbl/ffb/server/match/MatchJson.java)
  formats 5 and 7 and completed formats 6 and 8 require a version 1
  [configuration](../../ffb-server/src/main/java/com/fumbbl/ffb/server/match/MatchConfiguration.java).
  It carries the versioned rules and mode, pitch and player limits, turns,
  ordered options, catalog, preset, budget, skill allowance and eligible rosters.
  Joining, releasing a seat, retrying, activating and completing preserve it.
  Earlier formats 1–4 remain readable with their original exhibition contract.
  **Older servers cannot read the new private envelopes.** Public preparation,
  V2, account and saved-team formats are unchanged.
- [Binding](../../ffb-server/src/main/java/com/fumbbl/ffb/server/match/MatchRulesResolver.java)
  requires agreement between both teams, the stored definition and the sealed
  registrations. Execution and offers use the resulting session. Presentation
  binds to its selection. No live factory or session is stored. Admission
  limits do not enter the native rules session.
- Checkpoint 4 carries the configuration alongside the frozen teams.
  Its [configuration ID](../../ffb-server/src/main/java/com/fumbbl/ffb/server/match/MatchProvenance.java)
  covers the full selection, including competition terms, and is retained in
  terminal seal 5. The old digest remains valid only for earlier exhibition
  checkpoints. Dropping the new configuration or changing its settings
  fails verification before native continuation. Storage version 4,
  activation timing, records, receipts and keyframes are unchanged.

## Behavior controls

| Operation | Evidence |
| --- | --- |
| Create, join, edit, activate and recover | [MatchServiceTest](../../ffb-server/src/test/java/com/fumbbl/ffb/server/match/MatchServiceTest.java) creates with a 1,150,000 Human team. A new Human-only competition at 1,000,000 rejects that team and the Orc opponent. The invitation accepts the Orc. After another league edit, both matches cold-restore with their own configuration, byte-identical snapshots and unchanged prompts for each coach. The test checks retries, both source edits, rejected ownership and revision, invalid terms and unchanged waiting rows. |
| Frozen catalog | [BrowserTeamJsonTest](../../ffb-server/src/test/java/com/fumbbl/ffb/server/local/BrowserTeamJsonTest.java) freezes a team using revised prices and a 1,000,000 budget. The stored catalog matches the browser's revised prices and the team's competition budget. |
| Unavailable roster | Activation and cold restore return `RECOVERY_UNSUPPORTED` when the saved competition includes a roster outside the registered limits. Activation leaves the preparation unchanged and writes no checkpoint. The restore test uses a matching configuration ID and checks rejection before native decoding. |
| Account preparation | [V2PreparationJdbcTest](../../ffb-server/src/test/java/com/fumbbl/ffb/server/match/V2PreparationJdbcTest.java) changes terms after creation and checks stored configuration, membership, rejection, reissue, join, retry and release in MariaDB. [V2PreparationServiceTest](../../ffb-server/src/test/java/com/fumbbl/ffb/server/match/V2PreparationServiceTest.java) checks computer clones, transaction failures and the historical preparation. |
| Resume and reconnect | [CompactMatchSnapshotTest](../../ffb-server/src/test/java/com/fumbbl/ffb/server/match/CompactMatchSnapshotTest.java) checks seed 103 against uninterrupted play, the configured checkpoint and a synthetic earlier checkpoint. It compares native state, both views, heads, the coin draw, receive, ordered outcomes, presentation and dice state. Corrupt IDs, settings, competition and missing configuration are rejected. [MatchRequestFlowTest](../../ffb-server/src/test/java/com/fumbbl/ffb/server/match/MatchRequestFlowTest.java) covers live authorization, retry and reconnect. |
| Replay | The [recorded corpus](engine-recorded-replay.md#run-from-the-repository-root) wrote a checkpoint on the base at revision 465, event 466, draw 155. The candidate loaded it and continued through full time. Both runs matched SHA-256 `e925b72230a5d144eda98817eed6c041b4c4a2086e3e96f1f1a1b0a01d5a7453`, 932 decisions, 284 draws, 397 faces, 929 records, 2,640 outcomes, 30 keyframes and a 0–1 score. |

## Worker measurements

The [team probe](../../tools/engine-performance/fixtures/teams/README.md)
ran all four scenarios on each revision. Every public response and saved
team matched. Replacing private format 3 with 7 and appending the exact
exhibition configuration reproduced the eight candidate preparation and
join strings byte for byte. The [runner](../../tools/engine-performance/teams.mjs)
keeps the raw digest and recognizes only that exact configured corpus
(`e252f4aa3cc0927eef334774136529f6c99e916a532ad33f7d4fb3f656452002`)
for comparison with the original #878 workload
(`ddd8276354aaf4a14bab797231154e1997084d668ad5ac0c7a1a8e3d96c25663`).
The [runner tests](../../tools/engine-performance/teams.test.mjs) reject a
wrong version on either side. No timing threshold changed.

| UTF-8 payload | Earlier bytes | Configured bytes | Added |
| --- | ---: | ---: | ---: |
| Waiting, scenarios 0 and 2 | 18,161 | 18,695 | 534 |
| Waiting, scenarios 1 and 3 | 16,679 | 17,213 | 534 |
| Joined, scenarios 0 and 2 | 34,659 | 35,193 | 534 |
| Joined, scenarios 1 and 3 | 33,177 | 33,711 | 534 |
| Seed 103 opening checkpoint | 96,617 | 97,151 | 534 |

One in-process trial per build measured preparation at 0.660 and 0.682 ms
and join at 1.503 and 1.538 ms respectively, using the mean of four scenario
medians. A second candidate run with the updated controller reproduced
the configured digest at 0.677 ms for preparation and 1.529 ms for join.
To isolate the added read cost, the candidate alternated fresh
native restores of the two layouts after 32 warm-up pairs. Across 64 pairs
the earlier and configured medians were 4.459 and 4.629 ms, with p95 of
6.259 and 7.122 ms. These are uncompressed payloads and worker observations.
**They do not establish a regression or a desktop budget pass.**

```sh
mvn -B -ntp -pl ffb-server -am test -Dsurefire.failIfNoSpecifiedTests=false \
  -Dtest=CompactMatchSnapshotTest#configuredCheckpointAndEarlierExhibitionResumeTheSameChoiceAndRejectUnavailableBehavior \
  -DmeasureMatchConfiguration=true
```

## Worker verification

Before the change, 37 focused preparation and recovery tests passed.
The first candidate run exposed a historical fixture that combined a
current selection with an old Human catalog, and an outdated dependency
inventory. All 44 tests in the affected suites passed on the base.
The historical fixture now uses its original format. A separate control
rejects inconsistent catalog IDs. The pre-review focused run passed 66 tests,
including registration, the dependency inventory, saved-team compatibility
and reconnect. The Chromium preparation journey passed activation, opening
the active match and reloading it.
All 20 replay checks passed with `FFB_REPLAY_INTEGRATION=1`. The Java adapter
rejected changes to decisions, draws, offers, records and keyframes. The
pre-review candidate replay report matched the base report byte for byte.

The `mutp-ci` baseline and local review tools jobs passed. The Linux worker
could not run the Windows Docker Desktop mount test. All four Java 21
shards passed 202 suites with 1,257 tests passing and 13 opt-in cases skipped.
The MariaDB persistence job covered ten of those cases and passed all 77
tests across ten isolated schemas. Chromium viewer expiry passed separately
with `MUTP_VIEWER_EXPIRY=1` and `-DforkCount=0` from the server module.

**The other two opt-in diagnostics already fail on the base.** Separate
clean reruns on the comparison base reproduced both candidate failures.

- With `PREVIEW_COPY_WORKLOAD=true`, `PreviewCopyWorkloadTest` stops before
  measuring. `BogrukEngineFixture.recordedDecision` reads element zero from
  an empty action list at line 165.
- With `R2_RECOVERY_INSPECT` set to the base replay checkpoint at revision
  465 and its corresponding preparation, `RecoveryArtifactInspectionTest`
  compares a full native serialization with a compact payload. It reports
  the same four differing paths on both builds — `continuation`, `gameLog`
  and `ballAndChainRush` on steps 18 and 19. The compact reader resumed
  that checkpoint through full time. All 14 recovery scenarios and seven
  recovery session tests passed.

### Review fixes for PR #897

All four focused tests passed after the fixes to the reviewed revision
`f3f67e3ac65183862e12073a8ec2594114f568a2`. Java shards 1 and 4 passed
664 tests across 98 suites. The MariaDB job passed all 77 tests, covering
seven of the eight opt-in skips. The remaining skip was the artifact
inspection diagnostic described above.

The paired worker measurement repeated the 534-byte increase. Earlier and
configured checkpoints took 4.544 and 4.454 ms at the median and 5.764
and 5.942 ms at p95. The desktop budgets remain unverified.

## Desktop evidence required before merge

**Pending on the reference desktop, unavailable to the worker.** Use a
clean, independently reviewed [controller](engine-performance-runner-outcome.md#choose-a-comparison)
that recognizes the #831 Teams corpus. Run the short comparison for worker,
replay, storage, cold restore, teams and training. The comparison change
also requires the full comparison with injected slowdowns under
[ADR 0015](../adr/0015-engine-separation.md#baselines-and-run-conditions).
The stock replay and storage fixtures construct earlier exhibition
documents. Include the paired restore command above to measure the new
configuration on that host. Its opening snapshot supplements the ordinary
and keyframe samples from both halves.
Compare the candidate and clean merge base under matched conditions and
both against the [native baseline](engine-ubuntu-baseline-outcome.md).
Enforce ADR 0006 and ADR 0014 budgets independently in each half, keeping
ordinary and keyframe operations separate. Repeat signals with fresh
controls. Treat noise or mismatched conditions as inconclusive. Hold
reproducible regressions or cumulative drift in either build for correction
or evidence-backed recalibration approved by the maintainer.
