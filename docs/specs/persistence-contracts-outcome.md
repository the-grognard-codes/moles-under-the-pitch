# MariaDB persistence contract verification

The required **Java 21 target verification** check now requires the persistence job and all four native shards when the classifier requests Java validation. A confirmed docs-only change passes the aggregate only when both jobs report a skip. [Issue #578](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/578) · [Test-suite value review](test-suite-value-review.md)

## Worker results

`mutp-ci persistence-contracts` passed on MariaDB 11.8.9 with the pre-provisioned `mutp_ci` login. The run completed in seven minutes with 71 tests and zero skips. Counts below come from freshly written Surefire XML. The two state-test selectors cover every database case in their classes. [Executable inventory](../../tools/validation/persistence-contracts.json)

| Class | Passed |
| --- | ---: |
| SkillUsePreferenceSchemaIntegrationTest | 1 |
| Marker6SchemaTest | 5 |
| BrowserSchemaMariaDbTest | 1 |
| RecoveryJournalMariaDbTest | 2 |
| CompactMatchStoreTest | 48 |
| JdbcAuthorizationMariaDbTest | 1 |
| JdbcPublicationMariaDbTest | 6 |
| JdbcLobbyReadMariaDbTest | 1 |
| V2PreparationJdbcTest | 1 |
| V2RuntimeIntegrationTest | 3 |
| RecoveryApplicationTest | 2 |

An initial concurrent run timed out in the recovery lifecycle test. The cleanup step dropped all eleven schemas. The successful retry used a new run identifier and dropped its eleven schemas. The native shard fixtures rejected an unexplained server skip. The persistence report fixtures rejected a missing report, a missing selected method, and unsuccessful or empty results.

A separate disposable loopback MariaDB 11.8.9 instance exercised the bootstrap-account path. The generated login could provision the contract schemas and received access denied for an application schema. Two invocations produced 22 distinct empty schemas, and a subsequent database query confirmed cleanup. Giving the login global SELECT or SELECT on the application schema caused setup to fail with the schema inventory unchanged. The service password-rotation command also ran against an isolated socket. The generated password was required for root access, and a second probe left the credential unchanged.

The report fixtures, native skip fixtures, coverage-gate tests, `mutp-ci list`, `mutp-ci check-workflows`, `baseline` and `local-review-tools` passed. The final `mutp-ci target` run passed all four native shards, reran the persistence inventory in about five minutes, and passed the required aggregate. The docs-only shell step accepted two skipped jobs and rejected inconsistent job results.

The focused JDBC, pool, recovery-budget, operating-envelope, state-sync and history-scaling checks ran with their synthetic fixtures. The two DEV Firebase cases require live tokens and did not run. The pinned Java 21 reactor passed `clean install` with 1,416 tests passed and 16 skips. The nine measurement classes produced no Surefire reports in that build.

The pinned workflow-lint container did not run because Docker is unavailable and the worker cannot download the upstream binary from GitHub Releases. The available actionlint fork reported the same 38 Node 20 deprecation warnings on the base and the checkout. It passed with that diagnostic excluded.

## GitHub verification

The maintainer can confirm the pinned service-container run, a blocked failing result, and the explicit docs-only skip in the active protection rules. The worker has no Actions or repository-settings access. The aggregate keeps its existing required-check name.
