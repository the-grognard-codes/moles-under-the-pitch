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
BB2025 codecs. SavedTeamJson and BrowserTeamJson bind the draft codec
as a `TeamData<TeamDraft>` field. The browser still selects a RosterCatalog
with forRoster and calls catalogFacts through TeamData. The inventory
retains the concrete catalog dependency and tracks the field type.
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
| Read, list, validate, save and reload | [SavedTeamCompatibilityTest](../../ffb-server/src/test/java/com/fumbbl/ffb/server/match/SavedTeamCompatibilityTest.java) compares original bytes and choices. Both local owners and account formats 3 and 4 change rerolls and advance from 7 to 8. Format 3 gains effective colors. An omitted formations field retains stored choices, including an empty defense. After adding display fields to a load response, the browser submits the draft and only the revision changes in the stored bytes. |
| Rejected writes | The same test compares every immutable row and the write count before and after wrong-owner, stale, migration-required and unavailable-catalog updates. Format 2 stays migration-required. [BrowserSavedTeamJsonTest](../../ffb-server/src/test/java/com/fumbbl/ffb/server/local/BrowserSavedTeamJsonTest.java) covers request validation, retries and lost acknowledgements. |
| Sign-in and access | [JdbcV2PrincipalDirectoryTest](../../ffb-server/src/test/java/com/fumbbl/ffb/server/match/JdbcV2PrincipalDirectoryTest.java) signs in and reauthorizes an existing synthetic identity with both scopes using mocked JDBC. It lists all three historical account rows without creating an account. [FirebaseV2PrincipalAuthenticatorTest](../../ffb-server/src/test/java/com/fumbbl/ffb/server/match/FirebaseV2PrincipalAuthenticatorTest.java) exercises token and scope changes. |
| Prepare, freeze and reload | [V2PreparationServiceTest](../../ffb-server/src/test/java/com/fumbbl/ffb/server/match/V2PreparationServiceTest.java) compares the private home member with the original preparation and retries the same create request after response and source edits. The duplicate reloads the stored preparation and returns the original public home team. The codec test also disables browser construction during storage and freezing. [MatchServiceTest](../../ffb-server/src/test/java/com/fumbbl/ffb/server/match/MatchServiceTest.java) covers joining, activation, old catalogs and invalid stored facts. |
| Cold restore and continuation | [CompactMatchSnapshotTest](../../ffb-server/src/test/java/com/fumbbl/ffb/server/match/CompactMatchSnapshotTest.java) restores the original Human–Orc checkpoint with seed 103. Both paths choose heads, draw heads and select receive. Compare coach views, computer projection, dice state, ordered native outcomes and presentation markers. |

Two temporary negative controls checked that the tests detect the reported
failure scenarios. Adding a display-only `warnings` field to the storage
codec failed the saved-row byte comparison after the browser update.
Substituting the edited source team's name in the V2 duplicate response
failed on "The Moles" versus "Moles 4". Both tests passed with the real
implementations.

## Worker evidence

For the revision following `3c9a80ee1`, Java 21 `mvn clean install` passed
1,241 tests and skipped 13 opt-in cases. A focused `mvn test` passed 178
tests with no skips, including Chromium viewer expiry, saved teams, accounts,
preparations, checkpoints, recovery and all four dependency checks.
All seven fixture hashes matched. The game-service build passed 29 tests.
The native shard validator passed 21 checks and validated the 194 suites
grouped by shard from the clean build reports. Browser validation passed
680 unit tests, 13 site tests and 120 tests in 89 headless scripts with
no skips. The support and play scripts passed on the base and in a fresh
hosted run after transient focus and pitch visibility failures. The BB2025
source audit, site check, environment check and Hosting assembly and
verification for dev and prod passed. Asset validation covered 595 assets
and 32 tests.

The Windows worker denies some ancestor path lookups and fixture hard links.
The worker used checkout-local path normalization for Java, preserved Node
symlink paths and copied files for the affected Node fixture and directory
operations. Java compilation, hard links and directory copying encountered
the same restrictions on the base. Test JVMs used a local hosts file and
an explicit Byte Buddy agent. These workarounds are outside the product.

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
Two other database suites, CompactMatchStoreTest and JdbcPublicationMariaDbTest,
reported zero cases. No isolated database or live credentials were supplied,
and Docker access was denied. The account checks use a synthetic verified
identity and mocked JDBC.

### PR #862 verification

[Browser verification, Static delivery and Validate](https://github.com/the-grognard-codes/moles-under-the-pitch/pull/862/checks?sha=3c9a80ee1d4be24980ce3542d24ee43b527fe102)
succeeded at `3c9a80ee1`. This supersedes the
[Chromium installation timeout](https://github.com/the-grognard-codes/moles-under-the-pitch/actions/runs/51004962161/job/157467364847)
at `aca3c308d`, where the MariaDB persistence job passed.

## Reference desktop results

**Hold the merge. Both comparisons failed.** They measured `3c9a80ee1`
against clean base `7ef06d0f6` and the
[accepted desktop baseline](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/822#issuecomment-7939545526)
on the Ryzen 7 5700X. Both matched the recorded replay including 932
decisions, 284 draws, 929 records and continuation at revision 465.
The seven in-memory team operations matched their behavior fingerprints.

- [First comparison, runner fed4f14f6](https://github.com/the-grognard-codes/moles-under-the-pitch/pull/862#issuecomment-7966375091).
  The base repeatedly exceeded the 10.8 ms other-match worker p99 screen,
  including 11.200 ms on the fresh control. The candidate measured 10.457
  and 9.690 ms. Candidate early ordinary delivery exceeded 5 ms at 5.983 ms,
  then cleared at 2.957 ms. Team preparation medians were 0.7270 ms on the
  base and 0.7246 ms on the candidate. The reported team pass used provisional limits.
- [Revised comparison, runner 159bef6f8](https://github.com/the-grognard-codes/moles-under-the-pitch/pull/862#issuecomment-7968785714).
  Neither earlier failure recurred. Both rows below failed the relative
  comparison twice with clean fresh controls. Activation also exceeded the
  desktop screen twice, triggering the separate cumulative drift rule.

| Revised run, ms | Base median | Candidate | Repeat | Relative limit | Desktop screen | Fresh base |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| Replay activation | 10.067 | 10.900 | 10.523 | 10.3 | 10.4 | 9.144 |
| Early ordinary worker p99 | 65.692 | 70.864 | 73.212 | 70.1 | 89.4 | 57.950 |

On the revised runner, `3c9a80ee1` passed the stalled-request assertion (2,000 ms).
Stock and cold-restore worker p99 peaked at 73.21 and 51.98 ms against
100 ms. All candidate write and native restore cohorts met 60 ms and all
delivery cohorts met 5 ms. Each half had 146–150 qualifying restores with
no rejection or timeout. A base delivery breach cleared on repeat.
**Passing these budgets leaves the relative and drift failures open.**

**Team timing is inconclusive.** Both validation holdouts exceeded 0.048 ms
(0.048160 and 0.049071 ms). Both proportional catalog slowdowns escaped
the 0.069 ms screen (0.048320 and 0.051175 ms). The maintainer needs
evidence that the probe accepts clean holdouts and detects the slowdowns
before accepting team limits. Neither run measures team JDBC, network
or live sign-in latency.

## Investigation in the Windows worker

The [replay adapter](../../ffb-server/src/test/java/com/fumbbl/ffb/server/match/RecordedMatch.java)
times one activation per match. That includes both FrozenTeam constructors,
fixture setup and engine initialization. To separate them, a temporary
test harness replayed event zero with the recorded clock, dice and starting
identity checks. The original comparison uses the reviewed frozen writer.
The repeat uses the direct writer and fresh base and candidate processes.
Each build had its own JVM (Temurin 21.0.11+10, 1 GiB,
one active processor). After 100 warmups per JVM, ten paired blocks of
30 activations alternated which build ran first. The constructor column
sums both constructors per activation before taking the median.

| Comparison | Activation median, ms | Constructor pair median, ms |
| --- | ---: | ---: |
| Original control | 18.111 | 0.318 |
| Reviewed writer | 18.424 | 0.322 |
| Fresh control | 20.664 | 0.366 |
| Revised writer | 20.430 | 0.350 |

The extra catalog object and merge in FrozenCatalogJson were avoidable.
A separate single-JVM check rotated all six orders of the base writer,
reviewed writer and direct-write prototype. It checked identical Orc and
Human strings and measured 60 batches of 100 roster pairs per variant
after 30 warmup batches. Median thread allocation per pair was 190,918,
192,440 and 190,742 bytes respectively. The revised writer appends facts
directly to the private header. Browser facts still start in a fresh object.
The original 0.313 ms median activation difference changed sign on repeat,
while the control itself moved by 2.553 ms. **The allocation reduction
does not establish the cause of the desktop slowdown.**

For ordinary actions, SetupSession.compactSnapshot calls frozenIdentity
with the existing teams. It never reconstructs them from drafts. Comparing
`javap -p -c` output for MatchJson on the base and reviewed builds showed
identical instructions for frozenIdentity, envelope, the preparation fields
and member after normalizing constant-pool indexes and the method rename.
The envelope calls preparation directly in place of publicDocument.
Only the public response takes the extra forwarding call.

The same JVM pairs then alternated three complete recorded matches per
build with checkpoint restore. For each match the harness timed the decision
and in-memory commit for 451 committed non-keyframe decisions through the
checkpoint, excluding activation. It timed frozenIdentity inside that
interval. The last column is the maximum identity time across each run's
five slowest decisions, which include the nearest-rank p99 decision.

| Build | Decision and commit p99 by run, ms | Identity p99 by run, ms | Largest identity time in the tail, ms |
| --- | --- | --- | ---: |
| Original control | 125.648 / 73.047 / 72.449 | 0.566 / 0.479 / 0.417 | 0.742 |
| Reviewed writer | 89.839 / 51.970 / 43.581 | 0.587 / 0.312 / 0.258 | 0.756 |
| Fresh control | 86.930 / 49.262 / 73.381 | 0.380 / 0.284 / 0.444 | 0.839 |
| Revised writer | 69.922 / 47.700 / 63.802 | 0.282 / 0.284 / 0.449 | 5.296 |

All twelve matches passed the recorded output and checkpoint checks.
Decision and commit p99 was lower on the candidate in each pair. The
largest revised identity sample accounted for 5.296 ms of a 68.857 ms
decision at revision 299. That same revision took 0.134 and 0.211 ms
to encode in the other two revised runs. This spike did not repeat.

The independent reader verified the [replay corpus](../../tools/fixtures/engine-replay-v1/manifest.json).
The unmodified RecordedMatch runner also passed uninterrupted replay,
restore at revision 465 and three measured trials with the revised writer.
Each trial recorded 932 decisions, 284 draws and 929 records. Its single
activation sample per trial ranged from 14.047 to 20.471 ms on this host.

These profiles isolate the affected code. The shared worker also ran
builds and browser tests. The recorded decisions omit the stock worker
queue, JDBC transaction and five-recipient delivery. The replay midpoint
is a proxy for the early cohort. **These measurements cannot clear either
desktop failure or justify changing a threshold.**

## Before merge

**The maintainer must rerun the revised candidate on the reference desktop.**
Follow the [Stage 0 qualification](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/792#issuecomment-7933937936)
and [per-slice checks](game-engine-review-adr.md#checks-for-each-production-slice).
Compare against the clean merge base and the accepted host baseline under
matched conditions. Include team reads and writes, validation, catalog
and draft processing, creation, joining, freezing, restore and continuation.
Repeat breaches with a fresh control. If activation or early ordinary
worker time still fails, capture constructor times and the slow actions'
snapshot, execution, write and delivery times alongside the stock run.
Hold reproducible regressions or drift in either build until corrected or
recalibrated with evidence and maintainer approval. Noisy results remain
inconclusive. Enforce ADR 0006 and ADR 0014 independently per half,
separating ordinary and keyframe work. No absolute budget can be waived.
