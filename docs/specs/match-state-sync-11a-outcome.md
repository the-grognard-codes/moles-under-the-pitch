# Storage cutover rehearsal · ticket 11a

On 2026-12-06 the marker-12 candidate and its paired marker-11 rollback both
served HTTP 204 from `/health/engine` against restored data. The rehearsal used
MariaDB 11.8.9 on a private loopback instance, JDK 21.0.11, marker-11 build
`f892fa517` and the issue #679 working tree based on `a23fd97c8`.
[Issue #679](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/679)
· [Runbook](../operations/recovery-journal-schema.md#rehearse-the-storage-cutover-on-a-disposable-copy-679)

| UTC | Operation and observation |
| --- | --- |
| 19:40:05.378 | Bootstrapped and populated marker 11, checked engine health, stopped the server and took the backup. |
| 19:40:13.639 | Restored the backup and interrupted migration after creating `compact_state`. The marker stayed at 11. Backup rejected the partial inventory. |
| 19:40:14.470 | Restored marker 11 into another empty database, verified parity and completed the migration. |
| 19:40:15.029 | Backed up and restored the mixed marker-12 inventory. The candidate passed engine health and both the legacy artifact and binary compact record matched. |
| 19:40:21.398 | Ran the game-only clear. Every selected table was empty. Ordered dumps of every retained table matched byte for byte, including both membership rows, the expiry acknowledgement, account, identity, scope, teams, preference and historical setting. |
| 19:40:22.710 | Restored the marker-11 dump into the empty service database and started the marker-11 distribution. |
| 19:40:30.061 | Confirmed engine health, dump parity and the recovery point. The restored setting was `retained`. The preserved marker-12 copy contained `after-backup`. |

The recovery point for **every** table is the marker-11 backup taken with
writers stopped. A later write needs reconciliation from the retained newer copy
if it must survive rollback.

The MariaDB contracts exercised mixed chat and cold lobby reads through the
application. The new case conceded a match through the JDBC-backed match
service, read its completed result as the other participant, matched the
completion time to the final record and returned `RECOVERY_CORRUPT` after
changing only the digest in its stored preparation. The separate binary backup
test restored a 64 MiB snapshot and detected a changed record. The production
setup constructor now shares one monotonic clock across admission and retention.
Compact writes remain behind the test activation pending ticket 11b.

## Worker checks

All four Java 21 shards, the complete MariaDB persistence inventory and the
native coverage gate passed. The clock and adapter tests passed all 51 cases.
Baseline, local review tools, game-session, static delivery (including browser
unit tests, asset checks and Hosting artifacts), and hosted browser journeys
also passed.

The unsharded Maven test and clean-install runs lost a test JVM to exit 137 on
both the candidate and base. The site browser command and all four interaction
shards encountered Chromium page crashes or timeouts on both revisions.
The disposable-server rehearsal completed on the worker.

On 2026-12-07, the local `mutp-ci --base HEAD^ browser-verification` rerun
passed on PR #744 head `5c5f4c4e5`. All 13 hosted suites and all 76
interaction suites across four shards passed. The coverage gate verified the
reports against that commit. The run took 25 minutes 30 seconds.
