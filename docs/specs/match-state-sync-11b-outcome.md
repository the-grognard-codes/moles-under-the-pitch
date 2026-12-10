# Format-4 cutover candidate

The marker-13 server selects format 4 at activation. It commits revision zero
and its keyframe before publishing the preparation. Cold loads, chat, history
and results refuse published matches in older storage with
`RECOVERY_UNSUPPORTED`. The migration provisions the indexed
`playable_until` deadline used by admission. Server startup verifies the
schema. The operator runs the clear separately.
[Issue #680](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/680)
· [Ticket 11b](match-state-sync-tickets.md#11b-switch-to-the-new-storage-and-clear-old-matches)
· [Shared-stack procedure](../operations/recovery-journal-schema.md#switch-the-shared-stack-to-format-4-680)

The earlier isolated gate delivered 884 contiguous revisions to two coaches and
three spectators. All decision 29 budgets passed. The rehearsal for #679 proved
the stopped-writer backup and paired rollback. Ticket #671 supplied the phase
markers before the clear. [Gate report](match-state-sync-19a-outcome.md)
· [Prior rehearsal](match-state-sync-11a-outcome.md)
· [Marker implementation](https://github.com/the-grognard-codes/moles-under-the-pitch/pull/723)

The shared-stack cutover awaits the maintainer-host Compose gate report and
the maintainer’s explicit decision. The retained database and its matching
pre-cutover distribution are the rollback pair. Later writes to any table need
reconciliation if that pair is restored.

## Worker evidence, 2026-12-10

The candidate based on `a1b7af807` passed
`tools/diagnostics/storage-gate/run.sh --local-mariadb` using the production
storage constructor and migration 013. All 891 revisions reached both coaches
and three spectators without a deferred reload. Both coaches read the result.
Chromium 151 repaired the gap and played through full time with the Game Log
at 1280 × 660 and 390 × 844.

| Measurement | First half | Second half | Budget |
| --- | ---: | ---: | ---: |
| Ordinary worker p99 | 91.54 ms | 43.88 ms | 100 ms |
| Keyframe worker p99 | 40.77 ms | 37.14 ms | 100 ms |
| Ordinary write p99 | 22.31 ms | 9.99 ms | 60 ms |
| Ordinary projection and delivery p99 | 3.58 ms | 3.09 ms | 5 ms |
| Full-time worker p99, 100 samples per half | 18.49 ms | 23.02 ms | 100 ms |

Peak heap was 174 MiB within 768 MiB. The largest retained tail was 65,353
bytes with its anchor. All record, keyframe, page, admission and snapshot
checks passed.

The disposable clear removed the legacy recovery row, journal, preparation,
requests and invitation, historical serialized game, and all four format-4
rows. Ordered dumps of all retained tables matched, including memberships and
an expiry acknowledgement. The marker-13 candidate served HTTP 204 from
engine health. Restoring the marker-11 backup with its original distribution
also served HTTP 204 and recovered the pre-backup setting.

The MariaDB contract inventory passed all 77 cases with zero skips, including
54 compact-store cases. The focused activation, refusal, computer inventory
and schema-boundary tests passed. The 64 MiB binary backup and restore check
passed. The cutover rehearsal also rejected the interrupted marker-13 migration.
Worker CI passed `baseline`, `local-review-tools`, `persistence-contracts` and
`target-shards` 1, 2 and 4. Required GitHub CI covers the remaining Java shard,
static delivery and browser workflows.
