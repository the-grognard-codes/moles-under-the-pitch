# Opt-in MariaDB tests

The missing `endTurn` offers came from fixture drift. Commit `3558ead07` restricted private offers to the acting coach. The journal fixtures still read the home view when away could act. The healthy-worker fixture started from the home view and reused each response after the turn changed hands. All three failures reproduced at `3558ead07` and at `9b05f5c50`. The supplied base, `0a03d24bc`, already reads the acting coach's view in all three classes. The tests now require `endTurn` in a regular team turn and report the actor, caller role, phase, turn mode, decision kind, and offered action kinds if the offer is missing. [Issue #702](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/702) · [Coach offer change #689](https://github.com/the-grognard-codes/moles-under-the-pitch/pull/689) · [Base fix #704](https://github.com/the-grognard-codes/moles-under-the-pitch/pull/704)

The browser bootstrap test compares the database marker with the largest numbered SQL migration in the local schema resources. Migration 011 added an acknowledgement column and visibility index to `ffb_v2_match_members`. The test checks the exact 13-table browser inventory after startup verification. A temporary migration 012 in an isolated copy changed the expectation to 12 and failed against a bootstrap that still returned 11. [Migration #644](https://github.com/the-grognard-codes/moles-under-the-pitch/pull/644)

## Database verification

The run used MariaDB 10.11.19 with three empty schemas and a disposable password. Use JDBC URLs of the form `jdbc:mariadb://127.0.0.1:<port>/<schema>`.

| URL variable | Schema | Credential variable |
| --- | --- | --- |
| `BROWSER_ONLY_TEST_JDBC_URL` | `ffb_browser_only_test` | `BROWSER_ONLY_TEST_PASSWORD_FILE` points to the password file |
| `JDBC_BOUNDS_TEST_URL` | `ffb_jdbc_bounds_test` | `JDBC_BOUNDS_TEST_PASSWORD` |
| `RECOVERY_JOURNAL_TEST_JDBC_URL` | `ffb_recovery_journal_test` | `RECOVERY_JOURNAL_TEST_PASSWORD` |

```sh
mvn -B -s .mvn/settings.xml -pl ffb-server -am -Dsurefire.failIfNoSpecifiedTests=false \
  -Dtest=BrowserSchemaMariaDbTest,JdbcHealthyWorkerMariaDbTest,JdbcRecoveryBudgetMariaDbTest,RecoveryJournalMariaDbTest test
```

| Class | Result |
| --- | --- |
| `BrowserSchemaMariaDbTest` | 1 passed |
| `JdbcHealthyWorkerMariaDbTest` | 1 passed with the synthetic provider, 1 skipped because live DEV Firebase tokens were unavailable |
| `JdbcRecoveryBudgetMariaDbTest` | 1 passed, exercising both commit outcomes |
| `RecoveryJournalMariaDbTest` | 2 passed |

The passing run used the default 15 publication peers. The test schemas and credentials were local to the run. The results can support the follow-up validation and MariaDB CI work after merge. [#700](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/700) · [#578](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/578)

## Default and build verification

- The Java 21 reactor passed `mvn clean install` with database opt-ins removed and the test JVM capped at 1,792 MiB for the worker. It reported 1,335 passes and 28 opt-in skips. All four MariaDB classes stayed gated. Surefire reports zero cases for `JdbcRecoveryBudgetMariaDbTest` because its assumption runs in `@BeforeAll`. The native coverage gate accepted the local Surefire results and their skip reasons.
- The stand-alone game service passed `mvn -B -f game-service/pom.xml clean verify` with 29 tests. Its deployment scripts passed Bash syntax checks.
- Browser and site unit tests passed (610 and 13), along with asset checks, the BB2025 source check, DEV and PROD Hosting builds and artifact checks, and the static delivery gate. Chromium 152 with Liberation fonts passed all 13 hosted Playwright suites.
- Local review tooling, 98 computer-player tests, the DEV and PROD Firebase trust-migration tests, and the local Gitleaks scan passed. Local workflow lint passed with the alternate actionlint binary's Node 20 deprecation warnings excluded.

The Playwright download host was unavailable for the pinned Chromium 151 interaction run. Supplemental Chromium 152 runs hit a retained-request timeout and a reroll resource-count assertion for the away coach, plus the movement-alignment frame-sampling assertion, in the base browser harnesses. PowerShell was unavailable for the bootstrap and native-shard scripts and their tooling tests. The pinned actionlint container and the Windows Docker Desktop case require Docker and Windows, respectively.
