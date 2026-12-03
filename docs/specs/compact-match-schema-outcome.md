# Compact match schema validation

Issue #666, ticket 7c. Tested on December 3, 2026 against the working tree based
on `d502e7580`. Marker 12 adds the state, record and receipt tables used by the
compact-store integration tests. Live games still use the existing recovery
journal and transcript.

## Database rehearsal

- Started a private MariaDB 10.11.19 instance on loopback. The Java acceptance
  bootstrap built the schema from an empty database. The compact store tests
  used the production migration.
- Backed up a populated marker-11 database. Interrupted the migration after
  the state table was created. The marker remained 11, backup and clearing
  rejected the partial inventory, and legacy recovery rows survived. Restored
  marker 11 to a fresh database and compared the full dump.
- Migrated the populated copy and seeded all three compact tables, including
  a 67,108,864-byte snapshot and binary keys and payloads. Restored the marker-12
  backup to an empty database. Changing one byte of a history record broke
  parity. Restoring that byte made the comparison pass.
- Ran the review provisioner against both marker-11 and marker-12 sources using
  a local transport adapter for container inspection and database commands.
  Both destination copies reached marker 12 with empty game tables. Ran the
  clear tool in dry-run and apply modes against the restored data with foreign
  key checks enabled. Ordered dumps confirmed identical account, identity,
  saved-team, membership, acknowledgement, preference and historical settings
  rows before and after clearing.
- The repeatable socket-only rehearsal also checked refusal to overwrite an
  existing backup and refusal to restore into a populated destination.
  [Rehearsal script](../../tools/test/compact-match-backup.sh)
  · [Migration and rollback runbook](../operations/recovery-journal-schema.md#marker-12-and-compact-match-storage)

## Worker checks

- All 24 focused operations tests passed. Local review lifecycle, computer-player
  and offline tool tests passed, including the archived R5 backup and restore
  unit tests and all eight marker-6 provisioner tests.
- The native coverage gate passed all four Java 21 shards, covering 210 suites
  and 1,401 test cases with 16 configured opt-in skips and zero failures or
  errors. The marker-12 tests exercised saved-team writes, preparation, legacy
  journal writes, recovery and exact retries. Startup rejected a narrowed
  history column and accepted its restored definition.
- Two clean-install attempts exposed worker fixture issues. The lobby-read
  integration test found rows left by an earlier shard, then passed on a fresh
  database. A run with optional JDBC URLs unset still had the marker verifier's
  password file configured and correctly rejected the incomplete configuration.
  With fresh fixtures and complete JDBC settings, `mvn -B clean install`
  passed all modules with 1,420 tests reported, 16 skipped and zero failures or errors.
- All 25 compact-store MariaDB tests passed. On the synthetic fixture, early
  and late whole-worker p99 measured 35.76 ms and 38.94 ms in the final full reactor,
  and 73.26 ms and 93.69 ms in the native shard. An earlier run alongside other
  builds measured 117.51 ms late.
- All 612 browser unit tests, 13 site tests and 40 hosted browser tests passed.
  The site and browser builds, generated assets, BB2025 source validation, and
  DEV and PROD Hosting assembly and artifact checks passed. The asset check verified all 594 delivered assets.
- Ran all 76 registered browser interaction suites. 74 passed, including the
  retained-request retry button and away coach’s re-roll indicator cases from
  the previous report. Two failures tracked in #711 reproduced on individual
  retries with the bundled Chromium headless shell. `movement-alignment-ui.mjs`
  sampled too few movement frames. `roundup6-presentation-ui.mjs` found the
  drive tracker visible during the touchdown splash. The browser coverage gate
  remains red. No browser source or fixture changed.
- Individual interaction runs used bundled Chromium for suites requesting
  Chrome. Two preparation suites used fallback fonts because the external
  font stylesheet was unavailable. The complete static delivery gate passed
  with a temporary directory on the checkout filesystem.
- The standalone game service build and its tests passed. PowerShell bootstrap,
  tooling checks, targeted browser-server tests and both browser JSON schema
  checks passed.
- Both Compose files parsed and specified the 256 MiB server packet limit.
  Docker Compose configuration validation and service startup were unavailable because
  this worker has no Docker CLI or daemon. The Windows Docker Desktop mount
  test requires Windows. Live Firebase acceptance requires credentials. The
  archived R5 live browser check attempted localhost:5000 and received a
  connection refusal because the restored R5 stack was absent. The live R5
  restore-continuation and fixture checks also require that stack and did not run.
