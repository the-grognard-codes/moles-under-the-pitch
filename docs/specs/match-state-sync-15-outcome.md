# Browser catch-up from records

A coach or spectator who misses an update sends the revision of their last public board as `repairBase` on the usual load or watch request. Each request checks current match access. A `matchRepair` reply carries up to eight consecutive public patches. The final page includes the patch from the settled public board to the callerâ€™s current view, together with the chat watermark when available. Joining and reconnecting still establish a snapshot baseline. [Issue #674](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/674) Â· [Ticket 15](match-state-sync-tickets.md) Â· [ADR 0014](../adr/0014-match-state-records-and-live-sync.md#live-delivery-gaps-and-repair)

Each resident match can retain 32 public record envelopes and their starting keyframe within 65,536 encoded UTF-8 bytes. Eviction advances the keyframe as it removes the oldest records. A role-specific offer is generated for the repair reply and never retained in this history.

When the requested base has left the tail, the authorized snapshot updates the live board. Forward playback keeps its cursor and requests the intervening records. The public range reader serves resident records, compact rows, completed artifacts or the transcript in a validated legacy checkpoint. A history read can run on a cold worker without installing an engine session.

## Regression coverage

- The tail tests exercise 33 records, exactly 65,536 bytes and one extra byte. They check the next page and the final role-specific offer.
- The client test overlaps a pushed record with a nine-record repair. It checks that each revision reaches playback once and that the last page supplies current actions and the chat watermark.
- The compact-store integration exercises a two-coach repair, compares resident records with stored pages, and reads finished history on a cold worker after the native snapshot has been made unreadable. The legacy cold-read test withdraws access before delivery and checks that the resident session count stays zero.
- The production Chromium journey exercises a spectator tail hit and snapshot fallback, including the order of recovered Game Log entries.

The MariaDB-backed two-coach journey measured 92.61 ms at p99 in the persistence CI job and 62.43 ms in a focused run. Each measured 41 moves after ten warm-ups, including delivery through the live adapter. The ADR 0006 budget is 100 ms.

## Worker validation

The Maven test suite, clean install, four Java shards, native coverage gate and fresh-database persistence contracts passed. Static delivery passed all 636 browser unit tests and verified the development and production Hosting artifacts.

## Integration with live keyframes

If a live keyframe arrives across a gap, the browser keeps the latest such frame. When catch-up reaches its revision, playback receives the corrected public state and the browser reports any drift. If a keyframe instead corrects an already presented revision, the live baseline and subsequent moves use the correction. The Game Log and playback page already delivered for that revision keep their original state until reloaded. This avoids presenting the move twice.

An admitted drift report uses the adapter’s usual player or spectator access check. A denial updates the connection’s publication authorization through the same path as a denied match read.
