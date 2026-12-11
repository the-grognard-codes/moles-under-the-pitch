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

The maintainer-host Compose gate passed at `0dd4ef6bb`. With the JVM in WSL2,
first-half ordinary worker p99 was 82.52 ms against the 100 ms budget.
All five recipients received 891 contiguous moves. [Maintainer’s gate report](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/681#issuecomment-7601443435)

On 2026-12-10 at about 23:56 UTC, the maintainer cleared the dev-local
shared stack and restarted build `48047183b` on marker 13. A match against
the computer finished with 855 contiguous records, 27 keyframes and 854
accepted receipts. Replay paging and reconnect succeeded. The legacy recovery
table was empty. Live spectator access was unverified. Hosted DEV and PROD
remain on their previous deployments. [Live cutover report](https://github.com/the-grognard-codes/moles-under-the-pitch/pull/762#issuecomment-7611050729)

The retained database and its matching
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

In the #678 gate, first-half ordinary worker p99 was 57.50 ms and write p99
was 9.13 ms. This run leaves 8.46 ms under the 100 ms worker budget.
The format-4 runtime skips the legacy admission count when seeding a match.
Both runs use the compact commit path for ordinary moves. The measurements
cannot distinguish host load or database I/O variability from a change in that path. [Earlier measurements](match-state-sync-19a-outcome.md)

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

### Review verification

The revised MariaDB contract run passed 79 cases with zero skips. The three
format-2 integration cases ran on marker 12. The marker-13 tests refused both
a legacy seed and an already published legacy match at activation. The
bootstrap refused a marker-12 copy containing native game metadata and
advanced the marker after the game table was emptied.

On a disposable restored copy, the clear refused to apply with another session
connected and with an account lacking PROCESS. After disconnecting that
session, the authorized rehearsal account cleared the game tables. The ordered
retained-table dumps matched, and the paired rollback restored the original
build and data.

### Verification after #761 and #758

On both the merged candidate (`32f59b67f`) and its main parent
(`3ae56decc`), the first repeated full-time sample returned
`VIEW_UNAVAILABLE`. The fixture had rewound the database while the
spectators could still request the terminal record for repair. Each
spectator now reads and verifies that terminal snapshot before the rewind.

The corrected local MariaDB gate delivered 893 contiguous revisions to both
coaches and all three spectators with zero deferred reloads. Both halves
completed 100 full-time samples each. Ordinary worker p99 was 43.60 ms in
the first half and 32.32 ms in the second, within the 100 ms budget.
Chromium verified gap repair and full-time playback at both desktop and
mobile sizes.
