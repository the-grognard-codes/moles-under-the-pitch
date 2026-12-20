# Format-4 storage and schema upgrades

The dev-local shared stack switched to format 4 at marker 13. Current builds require marker 14.
The private snapshot is limited to 64 MiB, each record and keyframe to
8 MiB, and the resident catch-up tail to 32 records and 64 KiB per match.
The resident cache admits up to 32 matches subject to heap capacity. At a 768 MiB
heap, the budget reserves 192 MiB and admits a single 64 MiB snapshot with its
full tail. It charges each resident for its engine and tail and shares one
scratch allocation across the serial worker. See the
[resident lifecycle and budget](../../containers/local/session-retention.md).
For rollback, restore the pre-clear database with its matching build.
The marker 9–13 instructions below document earlier upgrade steps.
[Live cutover report](../specs/match-state-sync-11b-outcome.md)

For engine separation, preserve the [configuration fixed at match creation](../adr/0015-engine-separation.md#match-configuration-ownership)
through activation and recovery. The marker procedures here cover specific
schema transitions. Any incompatible development reset needs its own
[approval, inventory and rollback rehearsal](../adr/0015-engine-separation.md#a-reset-requires-its-own-approval).
The exception ends at the [pre-release gate](../roadmap.md#before-public-release-match-compatibility-and-recovery).

## Historical marker 9 and 10 upgrades

Schema marker **9** adds compact
recovery records to the marker-8 account preferences schema. Runtime startup
verifies the storage contract without running migrations. The journal stores
recorded native continuation and history tails; public replay formats and native
BB2025 rules do not change.

For an existing marker-8 database, stop the game service and take a restorable
backup before an authorized rollout. Verify exactly one marker row containing 8.
Apply [009-recovery-journal.sql](../../ffb-server/src/main/resources/local-schema/009-recovery-journal.sql)
with the established operator connection. The additive migration records each
existing recovery generation as its base-checkpoint generation and creates the
journal table; it does not delete or rewrite existing match artifacts, teams or
accounts. Verify marker 9 before continuing.

The computer job availability release requires **marker 10**. Roll out the migration and server
together.

1. Stop the game service. Verify that `ffb_local_schema` contains a single marker
   row at version 9 and take a restorable backup.
2. Apply [010-computer-job-availability.sql](../../ffb-server/src/main/resources/local-schema/010-computer-job-availability.sql)
   using the operator connection. Verify the marker is 10 and
   `ffb_match_recovery.computer_work_until_epoch_ms` exists as a nullable
   `BIGINT UNSIGNED`.
3. Start the marker-10 server and verify that its read-only schema check passes.
   Check dispatcher registration for active computer matches and backfill errors.

The server commits the availability column with each full checkpoint or journal
append. `0` excludes suspended and abandoned jobs, a pending resume proposal sets its expiry
in epoch milliseconds, and `Long.MAX_VALUE` marks a job with no scheduling
deadline. A `NULL` value marks an unclassified legacy row. Registration includes
activated legacy jobs and classifies up to four heads per request, guarded by
their recovery generation. If another write wins, the job stays in that
snapshot and the next registration reads the authoritative availability.
A legacy row with a decoded preparation document and inconsistent computer
membership is set to `0`. If classification fails, the server logs the match
ID and keeps the job eligible with `NULL` availability. Registration retries
the same generation after a five-minute cooldown, so an unreadable row alone
does not trigger the one-second inventory continuation. A subsequent successful
checkpoint or journal append sets availability from the new head. Registration
uses stored membership for classified rows. The load path verifies it against
the frozen seat and rejects inconsistencies, such as after a manual data repair.
Schema 10
preserves the saved artifact's recovery format. In-progress matches need
recovery version 7 (r5.4) to resume. Finish or reset in-progress matches with
older checkpoints before the upgrade. Older checkpoints return
`RECOVERY_UNSUPPORTED`.

To roll back, stop the marker-10 server. Use the pre-upgrade marker-9 backup,
or another verified marker-9 database, before starting the older server.
Backup restoration loses writes made after the snapshot, so retain the
marker-10 database for reconciliation and get the maintainer's approval for
the recovery point. Verify the marker and the older server's schema check.

MariaDB DDL commits implicitly. After interruption, inspect the column, journal
table and marker before retrying; never automatically drop partial storage or
downgrade the marker. Restoring a backup is a separate operator action.

For isolated review/acceptance databases, the explicit `schema-bootstrap` service
creates or upgrades verified supported targets. It preserves the existing guard
against populated marker-5/6 migration. The one-time review provisioner accepts
marker 7 through 14 sources. It clears game rows from the destination copy
before upgrading it from marker 12 to 13.
The ordinary server process never migrates a database. The local cleanup tool
recognizes journal rows as game data and preserves account preferences; this
feature does not authorize running cleanup against user games.

Journal append and compaction use transactional generation compare-and-swap.
Successful responses follow durable acceptance. Recovery checks the complete
contiguous chain between base and head, including the missing-all-records case,
and refuses corrupted or incomplete history rather than silently returning an
older state. See [ADR 0004](../adr/0004-durable-recovery-journal.md).

## Marker 11 and expired match acknowledgement

Stop the game service, verify that the single schema marker is 10, and take a restorable database backup. Apply [011-expired-match-acknowledgement.sql](../../ffb-server/src/main/resources/local-schema/011-expired-match-acknowledgement.sql) with the operator connection. Existing memberships start with a null acknowledgement. The new index orders visible matches by account and match ID. Allow time and disk space to build it before restarting.

Verify that the single marker is 11 and that the membership count matches the backup. Start the marker-11 server and check engine health and a signed-in lobby. For rollback, stop the service and retain the marker-11 database for reconciliation. Restore the marker-10 backup with its matching build. Obtain maintainer approval before discarding writes made since the backup.

## Marker 12 and compact match storage

Marker 12 adds four empty InnoDB tables. `compact_state` holds the snapshot,
`compact_record` the revision history, and `compact_receipt` the request
receipts. `compact_chat` holds chat messages. All three child tables reference the
state row. Live matches continue to use the marker-11 recovery and transcript
path until the separate cutover.

### Upgrade and rollback

1. Stop writers and schema maintenance. Use the same MariaDB client version for
   backup and verification. Supply the operator connection in a private MariaDB
   client option file. For a 64 MiB snapshot, allow at least 256 MiB for
   `max_allowed_packet` on the restore server to accommodate the hex encoding.
   Allow space for the full dump. It contains private match and account data.
2. Check that the source has exactly one marker row containing 11. Back it up
   and rehearse restoration to an empty, disposable database before migration.

   ```sh
   tools/match-database-backup.sh backup source.cnf ffb_local marker11.sql
   tools/match-database-backup.sh restore rehearsal.cnf empty_copy marker11.sql
   ```

3. Apply the migration with the service stopped. Check that a single marker
   row contains 12. Start the matching server and check its read-only schema
   verification. [Marker-12 migration](../../ffb-server/src/main/resources/local-schema/012-compact-match.sql)

   ```sh
   mariadb --defaults-file=source.cnf ffb_local < ffb-server/src/main/resources/local-schema/012-compact-match.sql
   ```

4. For a marker-12 backup, repeat the backup and restore commands with a fresh
   dump name and empty destination. Restore checks parity by comparing an ordered
   dump of the destination against the original, including every table, key,
   binary payload and retained row. To repeat this check independently, run
   `tools/match-database-backup.sh verify rehearsal.cnf empty_copy marker12.sql`.
   Use dumps created by this tool from a trusted database.
5. An interruption can leave any prefix of the four tables at marker 11.
   Keep writers stopped and inspect the marker and table inventory. Clearing,
   backup and acceptance bootstrap reject that mixed inventory. Keep the partial
   database for inspection. Restore the verified pre-upgrade dump to a **new,
   empty** database, verify parity, then retry the migration there or start the
   marker-11 server there for rollback.
6. To roll back a successful migration, stop the marker-12 service and retain its
   database for reconciliation. The marker-11 build refuses a marker-12 database.
   Restore the verified marker-11 dump to a new, empty database and check parity
   as in step 2. Obtain maintainer approval for the recovery point before resuming
   writes with the marker-11 build pointed at the restored database.

### Tool inventory

The scope follows the [reader and writer ownership list](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/651#issuecomment-7146170290).

| Tool | Status and contract |
| --- | --- |
| `tools/match-database-backup.sh` | Current. Whole-database backup, empty-target restore and parity for markers 11 through 14 on Linux with GNU coreutils and the MariaDB clients. Stop writers and DDL for each operation. |
| `LocalSchema` and `Marker6Schema` | Current. Server startup checks marker 14 and all four compact table definitions. |
| `LocalAcceptanceBootstrap` | Current. Explicit review and acceptance bootstrap. Marker 12 requires a game-only clear before upgrading. Marker 13 requires empty legacy recovery tables before removal. At markers 8–14 an optional legacy `ffb_match_spectator_consent` table must be empty. |
| `tools/match-review-provision.mjs` and `tools/match-review-schema.mjs` | Current. Copy a supported marker 7–14 source into the verified empty review volume and upgrade the copy. |
| `tools/acceptance-local-server.mjs` | Current. Runs the explicit acceptance bootstrap before starting the server. |
| `tools/dev-local-install-formations.mjs` | Current. Writes review team formations under the schema lock, independently of the marker. |
| `tools/dev-local-clear-games.mjs` | Current. Dry run by default. Apply deletes child records before parent rows in one transaction on the isolated review database. Memberships and expiry acknowledgements, accounts, teams, preferences and historical settings survive. |
| `tools/review-current-matches-index.mjs` | Current. Checks the visibility index at markers 11 through 14. |
| `CompactMatchStore` and `CompactMatchChat` | The runtime reads and writes compact state, history, receipts and chat. |
| `JdbcSavedTeamRepository` | The saved-team writer accepts marker 14. |
| `tools/obsolete-saved-team-cleanup.mjs`, its cloud/host wrappers and `JdbcObsoleteSavedTeamStore` | Archived marker-7 cleanup. |
| `tools/r5-backup.mjs`, `r5-backup-lib.mjs`, `r5-restore.mjs`, `r5-restore-lib.mjs`, `r5-parity.mjs` | Archived R5 contract, pinned to marker 6. |
| `tools/m6-provision-copy.mjs`, `deployment/game-service/proxy/export-empty-marker6.mjs`, `provision-dev-database.py` | Archived marker-6 provisioning. |

Run `bash tools/test/compact-match-backup.sh` from the repository root to repeat
the binary backup, interruption, rollback and parity checks. It starts a private
socket-only MariaDB instance and removes the temporary data after the check.

### Rehearse the storage cutover on a disposable copy (#679)

Use Linux, Bash, the MariaDB server and clients, JDK 21, Python 3, Node,
curl, OpenSSL and unzip. The acceptance profile requires loopback port 23318
to be free. Build two server distributions. For marker 11 use commit
`f892fa5173d4e2a2b06d2ea636d620011bd1dcda` (the parent of the marker-12
change). For marker 14 use the candidate checkout. In each checkout run
`mvn -pl ffb-server -am package -DskipTests`. Keep the resulting
`ffb-server/target/ffb-server.zip` files separately and record both revisions.

Run the following from the candidate root. The first command takes only the two
distribution files. It creates a private data directory, starts its own MariaDB
on loopback, and timestamps the steps in UTC. It uses a synthetic Firebase
credential to initialize the server and probes the loopback engine health route.
The other commands exercise the maximum binary snapshot and the application
readers on dedicated contract schemas.

```sh
bash tools/test/storage-cutover.sh "$MARKER11_ZIP" "$MARKER14_ZIP"
bash tools/test/compact-match-backup.sh
mutp-ci persistence-contracts
```

1. Bootstrap marker 11 with its own build. Seed memberships (including a
   non-null expiry acknowledgement), account identity and scope, teams,
   preferences, historical settings and legacy match data. Start the server,
   require HTTP 204 from engine health, then stop it and take the marker-11
   backup with all writers stopped.
2. Restore to a copy and interrupt the migration after its first committed
   `CREATE TABLE`. Check marker 11 and the backup tool's refusal. Leave the
   partial copy alone. Restore to a fresh database, check dump parity and retry
   the complete migration.
3. Add compact rows and a post-backup settings write. Back up marker 12, restore
   it to the empty service database and compare the entire dump. Verify the binary record and the pre-cutover artifact in the restored dump.
   The persistence contract suite checks bounded lobby and computer reads,
   chat after reconnect, and the result seal against the final record.
4. On the restored marker-12 copy, check the review tool's inventory, external
   references and triggers. Run its game-only delete transaction. Verify every
   selected table is empty and compare ordered dumps of every retained table
   before and after, including both memberships and the acknowledgement value.
   If the clear or comparison fails, restore the verified marker-12 dump into a
   fresh empty database before retrying. Apply migration 013 and back up marker 13.
   Add a format-4 match, apply migration 014 and confirm that the old tables are gone
   and the format-4 record survived. Back up and restore marker 14, then require
   HTTP 204 from the candidate’s engine health endpoint.
5. Stop the candidate. Pair the older distribution with a fresh restore of the
   marker-11 backup. Verify whole-database parity, restart that build and
   require HTTP 204 from engine health. Compare the settings value with the
   retained marker-12 copy.
   The recovery point is the marker-11 backup. **All later writes, including
   account and settings changes, are absent from the rolled-back database.**
   Keep the newer database for reconciliation. Get the maintainer's agreement
   to the recovery point before reopening writes on any eventual cutover.
   If either build verification or dump parity fails, keep writers stopped,
   check the distribution and dump identities, and restore a known matching pair
   into a fresh database. The rehearsal removes its synthetic copies on exit.

[Recorded rehearsal](../specs/match-state-sync-11a-outcome.md)

### Switch the shared stack to format 4 (#680)

1. Record the passing Docker Compose storage-gate report from the maintainer’s
   host, the candidate revision, the running revision and schema marker, and
   the maintainer’s explicit decision to switch and clear. The gate covers
   live delivery to both coaches and three spectators, replay, recovery,
   latency and memory. The first-half ordinary worker p99 must be at most 100 ms. [Candidate gate evidence](../specs/match-state-sync-11b-outcome.md)
2. Stop the service and all database writers. Keep the running distribution.
   Take a whole-database backup and restore it to a separate empty candidate
   database, as in the upgrade procedure above. Restore verifies parity.
   If the source was marker 11, apply migration 012 to the restored copy.
   Keep the source database and backup paired with their original build.
3. With the candidate database at marker 12, review the exact game tables and
   row counts. Compare the reported hostname, port, data directory and database
   with the restored target before applying. Use the same candidate connection
   and database in both commands. The apply account needs the MariaDB PROCESS
   privilege to see sessions owned by other accounts.
   Run the second command only on the maintainer’s word.

   ```sh
   node tools/clear-matches-for-cutover.mjs candidate.cnf ffb_candidate
   node tools/clear-matches-for-cutover.mjs candidate.cnf ffb_candidate --apply
   ```

   The clear refuses to apply while another session has the candidate database selected.
   Keep all writers stopped throughout verification. The clear checks for triggers and foreign keys from retained tables, deletes
   game rows in one transaction, checks every selected table is empty, and
   compares ordered dumps of every retained table. Record its digest.
   Memberships, including expiry acknowledgements, accounts, identities, scopes,
   teams and settings survive. If verification fails, keep writers stopped
   and restore the backup into another empty database.
4. Apply migration 013 on the cleared copy. Point the candidate distribution
   at that database and start it. Startup verifies the schema and indexed
   admission deadline. Check engine health for HTTP 204, sign in to the lobby
   and confirm the coach’s teams and settings. Activate a test match, confirm
   its format-4 revision-zero record and keyframe, play a move and reconnect.
   Confirm that coach and spectator see the move and that replay can read it.

   ```sh
   mariadb --defaults-file=candidate.cnf ffb_candidate < ffb-server/src/main/resources/local-schema/013-compact-playable-until.sql
   ```

5. To roll back, stop writers, retain the newer database, and restore the
   pre-clear backup to an empty database with its matching original build.
   Verify parity and engine health before reopening the stack. The recovery
   point for every table is the pre-clear backup. Reconcile subsequent writes
   from the newer copy and confirm the recovery point with the maintainer.

## Marker 14 and legacy recovery retirement

Apply migration 014 after the marker-13 format-4 cutover. It preserves existing
format-4 matches, memberships, accounts, teams and preferences. It refuses the
upgrade if either legacy recovery table contains rows.

1. Stop the game service and all database writers. Confirm the target is at
   marker 13 and take a verified whole-database backup with the matching build
   retained for rollback. Apply the migration to a restored copy first.
2. Apply the migration with the approved operator connection.

   ```sh
   mariadb --defaults-file=candidate.cnf ffb_candidate < ffb-server/src/main/resources/local-schema/014-retire-match-recovery.sql
   ```

3. Confirm the marker is 14 and that both legacy recovery tables are absent.
   Verify existing compact rows against the backup, check engine health, and
   load a retained match and replay. Keep writers stopped if verification fails.
4. If interrupted before the marker advances, inspect the marker and inventory
   with writers stopped. The migration checks any remaining legacy table and
   can finish after a committed drop. For rollback, restore the verified
   marker-13 backup to an empty database and start its matching build. Retain
   the newer database to reconcile writes since the backup.
