# Match session retention

The V2 worker stores unfinished matches in format 4. The private checkpoint holds
the current engine state, dice and pending decisions. Public records, chat and
request receipts have separate storage. Every accepted decision commits before
acknowledgement. Staged player placements are visible live and enter the record
when the coach confirms the stage.

## Resident cache

The worker admits up to 32 resident engines and detached activation slots, subject
to the heap budget. An authorized operation can release an engine after 30 minutes
of inactivity if it has no pending reactive decision. Memory pressure can also
release eligible engines. A subsequent authorized access can restore the last
committed checkpoint. Eviction does not pause match clocks.

The budget reserves a quarter of the JVM heap. It charges each resident engine
four times its serialized snapshot size with a 1 MiB minimum, plus four times
the 64 KiB catch-up tail cap. Each detached slot costs 1 MiB. The serial worker
also reserves four times the largest resident snapshot for temporary work.
These factors are admission estimates. At a 768 MiB heap, one 64 MiB snapshot
and its full tail fit within the 576 MiB budget. If the worker cannot make room,
it returns `ACTIVATION_LIMIT`.

## Durable data

| Data | Limit and behavior |
| --- | --- |
| Private match checkpoint | One snapshot per match, up to 64 MiB. A generation check keeps concurrent or uncertain writes from overwriting a newer snapshot. |
| Public history | Records and keyframes each have an 8 MiB limit. Replay uses bounded pages. The resident catch-up tail holds at most 32 records and 64 KiB. |
| Request receipts | Indexed by match, actor and request ID. An exact retry returns the recorded outcome without applying the decision again. Reusing an ID with changed content returns `REQUEST_ID_REUSED`. |
| Playable match admission | A new seed is admitted only under the 1,024 playable-match quota. A full quota returns `RETENTION_LIMIT`. Completed and expired matches leave this quota. |
| Completed match | The final record, terminal snapshot, receipt and result seal commit in one transaction. Authorized result, replay and exact retry remain available after restart. |

A lost commit acknowledgement can return `MATCH_OUTCOME_UNKNOWN`. The next
authorized load or exact retry reconciles against the committed generation and
receipt. The worker returns `STORAGE_UNAVAILABLE` if it cannot reserve enough
free disk space for the write. Keep
checkpoints, public records, receipts, chat, memberships and frozen match
preparations together in the same verified backup.

## Save, resume and expiry

Both participants must agree to save or resume. The proposal expires after five
minutes. Disconnects alone do not suspend a match. A successful player action
or save/resume operation renews the match's playable period. The period is 30 days
for human matches and suspended matches, and one hour for a computer match that
is active. Expiry is reconciled on authorized access. The durable abandoned
state prevents further play and does not delete the stored history.

The worker exposes identity-free residency counters through
`SetupApplication.lifecycleMetrics()`. See the
[schema and rollout guide](../../docs/operations/recovery-journal-schema.md)
and [backup and restore commands](../../docs/operations/recovery-journal-schema.md#marker-12-and-compact-match-storage).
