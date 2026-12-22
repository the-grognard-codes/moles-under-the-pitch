# Saved teams and preparation data

[Issue #827](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/827) ·
[Map #550](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/550) ·
[ADR 0015](../adr/0015-engine-separation.md#team-validity-and-competition-eligibility) ·
[Stage 2](game-engine-review-adr.md#implementation-stages)

## Compatibility decision

Keep the stored versions and field order. No table, migration, account,
preference, permission or competition rule changes. The catalog supplies
the team data codec. SavedTeamJson owns the envelope, TeamDraftJson owns
the two draft shapes and FrozenCatalogJson owns the catalog snapshot.
The browser adds its header and help text to fresh copies of catalog facts.
The original frozen v1 header, null request ID and help text remain fixed
because they are part of existing preparation and checkpoint identities.
MatchJson builds the private envelope without calling the public response
method. No browser adapter participates in saving, freezing or restoring.

The [dependency inventory](../../ffb-server/src/test/resources/engine-dependency-exceptions.tsv)
retires the two imports of BrowserTeamJson and all uses from SavedTeamJson
and FrozenTeam. Review the moved draft and catalog field names in the two
BB2025 codecs. The typed TeamData binding in SavedTeamJson carries the
existing TeamDraft type formerly used directly by the draft writer.
The remaining two-way dependencies between shared Teams and BB2025 team
types prevent extracting those areas into separate Maven modules.
ObsoleteSavedTeamCleanupMain also constructs the JDBC store in the server.
The [Stage 1 checks](engine-stage-1-outcome.md) still reject changes by
member, target and count.

## Fixed inputs and results

The [corpus and capture hashes](../../ffb-server/src/test/resources/team-827/README.md)
come from the unmodified writers at `7ef06d0f6e0bf5c45cb2d65de43e5b735174baa4`.
The tests never regenerate the historical data.

| Affected operation | Repeatable check |
| --- | --- |
| Read, list, validate, save and reload | [SavedTeamCompatibilityTest](../../ffb-server/src/test/java/com/fumbbl/ffb/server/match/SavedTeamCompatibilityTest.java) compares original bytes and choices. Both local owners and account formats 3 and 4 change rerolls and advance from 7 to 8. Format 3 gains effective colors. An omitted formations field retains stored choices, including an empty defense. |
| Rejected writes | The same test compares every immutable row and the write count before and after wrong-owner, stale, migration-required and unavailable-catalog updates. Format 2 stays migration-required. [BrowserSavedTeamJsonTest](../../ffb-server/src/test/java/com/fumbbl/ffb/server/local/BrowserSavedTeamJsonTest.java) covers request validation, retries and lost acknowledgements. |
| Sign-in and access | [JdbcV2PrincipalDirectoryTest](../../ffb-server/src/test/java/com/fumbbl/ffb/server/match/JdbcV2PrincipalDirectoryTest.java) signs in and reauthorizes an existing synthetic identity with both scopes using mocked JDBC. It lists all three historical account rows without creating an account. [FirebaseV2PrincipalAuthenticatorTest](../../ffb-server/src/test/java/com/fumbbl/ffb/server/match/FirebaseV2PrincipalAuthenticatorTest.java) exercises token and scope changes. |
| Prepare, freeze and reload | [V2PreparationServiceTest](../../ffb-server/src/test/java/com/fumbbl/ffb/server/match/V2PreparationServiceTest.java) compares the private home member with the original preparation and checks it after response and source edits. The codec test also disables browser construction during storage and freezing. [MatchServiceTest](../../ffb-server/src/test/java/com/fumbbl/ffb/server/match/MatchServiceTest.java) covers joining, activation, old catalogs and invalid stored facts. |
| Cold restore and continuation | [CompactMatchSnapshotTest](../../ffb-server/src/test/java/com/fumbbl/ffb/server/match/CompactMatchSnapshotTest.java) restores the original Human–Orc checkpoint with seed 103. Both paths choose heads, draw heads and select receive. Compare coach views, computer projection, dice state, ordered native outcomes and presentation markers. |

## Worker evidence

On Java 21, `mvn clean install` passed 1,242 tests and skipped 12 opt-in
cases. This covered saved teams, accounts, preparations, checkpoints and
all four dependency checks. The game-service build passed 29 tests.
The native shard validator passed 21 checks. Browser validation passed all
680 unit tests, 13 site tests and 89 headless scripts across the hosted
and interaction suites. The BB2025 source audit, site check, environment
check and Hosting assembly and verification for dev and prod passed.
Asset validation covered 595 assets and 32 tests.

The Windows worker denies some ancestor path lookups and fixture hard links.
The worker used checkout-local path normalization for Java, preserved Node
symlink paths and copied files for the affected Node fixture and directory
operations. These workarounds are outside the product. The initial Node
subprocess and DNS failures also reproduced on the base. Preserving Node
paths and limiting the local hosts file to the test JVM fixed those runs.

**Two opt-in checks already fail on the base.** Separate runs against
the candidate and the capture revision gave identical results.

- `PreviewCopyWorkloadTest` with `PREVIEW_COPY_WORKLOAD=true` attempts to
  read the first action from an empty list in BogrukEngineFixture at line
  163. It produces no timing comparison.
- `RecoveryArtifactInspectionTest` with `R2_RECOVERY_INSPECT` pointing to
  the synthetic opening checkpoint and corresponding document reports
  differences at native/continuation and native/gameLog. The inspector
  compares a full GameState serialization with a compact payload. SetupSession
  explicitly adds continuation and rejects an embedded game log. The actual
  compact reader passed the prior-checkpoint comparison above, and all 14
  RecoveryScenariosTest and seven RecoverySessionTest cases passed.

**Ten opt-in MariaDB cases and live provider sign-in were unavailable.**
No isolated database or live credentials were supplied to the worker. The
account checks use a synthetic verified identity and mocked JDBC.

### PR #862 verification

At `aca3c308d`, [Checks](https://github.com/the-grognard-codes/moles-under-the-pitch/actions/runs/51004962161)
passed Java 21 verification, MariaDB persistence contracts, Static delivery
and all four browser interaction shards. The
[hosted job](https://github.com/the-grognard-codes/moles-under-the-pitch/actions/runs/51004962161/job/157467364847)
hit its ten-minute limit during `npx playwright install --with-deps chromium`.
Installation ran for 9 minutes 27 seconds. The runner skipped the site
build, all hosted tests and the report upload. The coverage gate rejected
the cancelled job.

Local builds of `aca3c308d` and its base `7ef06d0f6` each passed all 44
tests in the 13 hosted scripts with no skips. These include sign-in, team
editing, reconnect and replay. Both revisions also rejected the recorded
cancelled job result when passed to the coverage gate.

The local interaction run timed out waiting for `setup-status` in
`roundup6-presentation-ui.mjs`. The script passed on the base and in a
fresh run of the entire first shard on the PR. The repository's report
validator confirmed complete coverage of all 76 interaction scripts and
13 hosted scripts at the PR head, with no skipped tests.
**A successful GitHub run is still required for Browser verification.**

## Before merge

**Reference desktop measurements are outstanding.** Use the
[Stage 0 qualification](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/792#issuecomment-7933937936)
and [per-slice comparison](game-engine-review-adr.md#checks-for-each-production-slice)
for team reads and writes, catalog and draft processing, match creation,
joining, freezing, checkpoint restore and continuation. Measure the candidate
and clean merge base under matched conditions against each other and the
host baseline. Check ADR 0006 and ADR 0014 independently for each half,
separating ordinary and keyframe work. Repeat breaches with a fresh control.
Hold reproducible regressions or cumulative drift pending correction or
evidence-backed recalibration. Noisy or mismatched runs are inconclusive.
