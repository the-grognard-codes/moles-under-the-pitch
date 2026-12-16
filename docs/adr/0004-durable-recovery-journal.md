# Journal native continuations without reexecuting accepted actions

Status: superseded on 2026-11-25 by [ADR 0014](0014-match-state-records-and-live-sync.md) ([approval](../specs/match-state-sync-adr.md#maintainer-acceptance)). Accepted on 2026-10-22 for [#336](https://github.com/the-grognard-codes/fumbbl-rebuild/issues/336). See [Changes](#changes).

**Do not use this record for current work.** ADR 0014 governs recovery, and lists [what happened to each rule](0014-match-state-records-and-live-sync.md#what-happens-to-each-rule-of-adrs-0002-and-0004) of this one. A hosted environment still running a build from before format 4 follows these rules until its upgrade ([#776](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/776), [#777](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/777)).

## Retired decision

This record superseded the single-blob storage choice in
[ADR 0002](0002-bounded-match-transcript.md), preserving its public transcript and
durable acceptance contract. Full recovery documents repeatedly serialized and
compressed growing history, so it used a base checkpoint plus bounded post-action
continuations and append-only history tails, committed under the existing
single-match generation CAS in one database transaction. Recovery assembles the
exact recorded state and validates it through the existing native restore path;
it does not rerun commands, dice, clocks or optional-skill decisions.

The durable head and base-checkpoint generations are separate so missing journal
records cannot silently roll a match back. Periodic transactional compaction
replaces the base and removes its covered records; legacy full checkpoints remain
readable. Acceptance still waits for durable commit, including at failure and
retry boundaries. This costs a more complex storage layout and bounded recovery
assembly, but avoids acknowledging volatile actions or changing native mechanics
to make input replay deterministic.

Native log commands can retain references to mutable engine values, including
target-selection state. The browser recovery boundary therefore freezes each
new command's JSON once; both full checkpoints and journal tails use those
snapshots. Live command objects and the default desktop serialization remain
unchanged. Resetting or replacing a native log invalidates its recovery cursor
and requires a full checkpoint. This adds one serialized recovery copy per
command, avoiding repeated full-history encoding without assuming engine objects
are immutable.

Schema marker 10 adds `ffb_match_recovery.computer_work_until_epoch_ms` for
dispatcher registration. The column records the availability of the same
committed generation as the full checkpoint or journal append. The recovery
artifact remains authoritative. Existing marker-9 rows start with a null
value and are advertised while awaiting classification. Registration classifies
up to four legacy heads at a time under the generation check. A classification
failure leaves availability unknown and the job eligible for normal recovery.
The server waits five minutes before rechecking the same generation. Schema
migration preserves the match checkpoint's format version. Both the native
restore and the computer's stored-view path require recovery version 7.

## Changes

### 2026-11-20T00:09:44-05:00 — Computer availability

- **Changed:** schema marker 10 stores when a computer match next has work, with the same generation as the match write.
- **Previously:** the stored row did not record it.
- **Why:** the dispatcher kept starting workers for computer matches that were waiting on an absent coach.
- **Source:** [PR #575](https://github.com/the-grognard-codes/moles-under-the-pitch/pull/575), [migration and rollback procedure](../operations/recovery-journal-schema.md)

### 2026-11-25T13:12:17-05:00 — Superseded

- **Changed:** ADR 0014 replaced this record. Dev-local switched to format 4 on 2026-12-10. Schema marker 14 removes the two recovery tables.
- **Previously:** the journal and base checkpoint governed recovery.
- **Why:** restore and compaction still read or rewrote the whole match, so their cost grew with its length.
- **Source:** [maintainer acceptance](../specs/match-state-sync-adr.md#maintainer-acceptance), [cutover report](../specs/match-state-sync-11b-outcome.md), [retirement report](../specs/match-state-sync-11c-outcome.md)

### 2026-12-16T03:57:58Z — Layout

- **Changed:** the status says where current rules live, and the retired decision is in its own section. No decision changed.
- **Previously:** [the full earlier text](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/4108cd2d5165759583e5e13045d46d56da7e655a/docs/adr/0004-durable-recovery-journal.md)
- **Why:** the maintainer asked for ADRs that read as current references, with their history at the bottom.
- **Source:** [PR #783](https://github.com/the-grognard-codes/moles-under-the-pitch/pull/783)
