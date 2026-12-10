# Browser catch-up from records

A coach or spectator who misses an update sends the revision of their last public board as `repairBase` on the usual load or watch request. Each request checks current match access. A `matchRepair` reply carries up to eight consecutive public patches. The final page includes the patch from the settled public board to the caller’s current view, together with the chat watermark when available. Joining and reconnecting still establish a snapshot baseline. [Issue #674](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/674) · [Ticket 15](match-state-sync-tickets.md) · [ADR 0014](../adr/0014-match-state-records-and-live-sync.md#live-delivery-gaps-and-repair)

Each resident match can retain 32 public record envelopes and their starting keyframe within 65,536 encoded UTF-8 bytes. Eviction advances the keyframe as it removes the oldest records. A role-specific offer is generated for the repair reply and never retained in this history.

When the requested base has left the tail, the authorized snapshot updates the live board. Forward playback keeps its cursor and requests the intervening records. The public range reader serves resident records, compact rows, completed artifacts or the transcript in a validated legacy checkpoint. A history read can run on a cold worker without installing an engine session.

Spectators on the test-only compact store can negotiate public changes so they can use the same catch-up path as legacy spectators. This combines the spectator delivery protocol from ticket 14 with the compact public projection introduced for coaches in ticket 13b. [Spectator delivery (#673)](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/673) · [Compact coach delivery (#709)](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/709)

## Regression coverage

- The tail tests exercise 33 records, exactly 65,536 bytes and one extra byte. They check the next page and the final role-specific offer.
- The client test overlaps a pushed record with a nine-record repair. It checks that each revision reaches playback once and that the last page supplies current actions and the chat watermark.
- The compact-store integration exercises a two-coach repair, compares resident records with stored pages, and reads finished history on a cold worker after the native snapshot has been made unreadable. The legacy cold-read test withdraws access before delivery and checks that the resident session count stays zero.
- A resident legacy match commits 42 native decisions with no change-capable viewer. Repair fills the newest record on demand, rejects a base just outside the retained window, and rebuilds the final private offer. Authorized pages from the tail match the session transcript for every retained revision.
- A spectator who loses access after receiving a keyframe gets an authorization error on a drift report. A subsequent coach move succeeds and sends the spectator no publication.
- The production Chromium journey exercises a spectator tail hit and snapshot fallback, including the order of recovered Game Log entries.

The MariaDB-backed compact two-coach journey measured 92.61 ms at p99 in the persistence CI job and 62.43 ms in a focused run. Each measured 41 moves after ten warm-ups, including delivery through the live adapter. The ADR 0006 budget is 100 ms.

On legacy storage, the MariaDB healthy-worker benchmark measured 89.52 ms action p99 across 200 actions and 43.68 ms load p99 across 800 loads. Two coach accounts took actions with one snapshot subscriber and a synthetic identity provider (`JdbcHealthyWorkerMariaDbTest`, `JDBC_BOUNDS_PUBLICATION_PEERS=1`). This exercises checkpoint upkeep when no viewer requests changes. Each of the 20 measured matches ran for ten actions after restore, so the result does not measure eviction at the 32-record limit or two change-capable coaches on legacy storage.

### Full-tail legacy benchmark

Two legacy coaches negotiated changes and live keyframes. Each run used MariaDB 11.8.9, one warm-up match and eight measured matches of 72 decisions. Both coaches received the public record and their own offer on every move. The timer covers the production ingress worker task with immediate socket write callbacks. It excludes queue wait and network transit.

| Eviction workload | Verified samples | Worker p50 | Worker p99 | Worker max | Queue p99 |
| --- | ---: | ---: | ---: | ---: | ---: |
| 32-record limit, alternating player selection and end-action | 328 | 47.71 ms | 112.16 ms | 137.36 ms | 0.067 ms |
| 64 KiB limit, mixed actions with 24–25 retained records | 344 | 50.18 ms | 123.72 ms | 410.93 ms | 0.063 ms |

Both workloads exceeded the 100 ms worker p99 target. Eight tasks in each eviction cohort exceeded 100 ms. The samples cover early-match revisions 29–78. These end-to-end measurements do not isolate how much time eviction itself contributed.

To reproduce, use the disposable MariaDB schema and connection settings for `JdbcHealthyWorkerMariaDbTest`. Select `successfulHealthyAndColdProviderPathsMeasureFreshConnectionsAndFullWorkerOccupancy` with `JDBC_BOUNDS_POOL=true` and `JDBC_BOUNDS_LEGACY_TAIL=true`. Add `JDBC_BOUNDS_LEGACY_TAIL_MIXED=true` for the byte-limit workload. Set `JDBC_BOUNDS_MEASUREMENT_OUTPUT` to an absolute path to retain individual samples.

## Worker validation

The implementation passed the Maven test suite, clean install, four Java shards, native coverage gate and fresh-database persistence contracts. For the outcome report correction on PR head `9a496a9`, static delivery passed all 642 browser unit tests and verified both development and production Hosting artifacts. The focused Chromium catch-up journey and local review tools also passed.

## Integration with live keyframes

If a live keyframe arrives across a gap, the browser keeps the latest such frame. When catch-up reaches its revision, playback receives the corrected public state and the browser reports any drift. If a keyframe instead corrects an already presented revision, the live baseline and subsequent moves use the correction. The Game Log and playback page already delivered for that revision keep their original state until reloaded. This avoids presenting the move twice.

An admitted drift report uses the adapter’s usual player or spectator access check. A denial updates the connection’s publication authorization through the same path as a denied match read.
