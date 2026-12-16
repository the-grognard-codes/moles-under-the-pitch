# A bounded transcript shares the authoritative match checkpoint

Status: superseded on 2026-11-25 by [ADR 0014](0014-match-state-records-and-live-sync.md) ([approval](../specs/match-state-sync-adr.md#maintainer-acceptance)). Accepted on 2026-09-27 for [issue #42](https://github.com/the-grognard-codes/fumbbl-rebuild/issues/42). See [Changes](#changes).

**Do not use this record for current work.** ADR 0014 governs match storage, and lists [what happened to each rule](0014-match-state-records-and-live-sync.md#what-happens-to-each-rule-of-adrs-0002-and-0004) of this one. A hosted environment still running a build from before format 4 follows these rules until its upgrade ([#776](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/776), [#777](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/777)).

## Retired decision

New matches keep a bounded, versioned transcript in the same compare-and-swap recovery artifact as the native engine checkpoint. A successful checkpoint is therefore the one durable boundary for an action and its outcomes. Exact retries read that checkpoint and append nothing.

- The format-2 transcript records canonical accepted inputs, ordered native public reports and model changes, authoritative snapshots, server-timed chat, and a terminal digest. A schema marker identifies the format.
- The completed result retains the public transcript and digest within the 16 MiB result limit. Conservative storage admission must reject an action before native execution when it cannot reserve room for the resulting record.
- Active format-1 matches are not upgraded, and format-1 replay artifacts are removed as part of the build-phase migration.
- Native `ServerCommandModelSync` commands from the engine game log are the source for public reports, dice, and confirmed movement transitions. They are stored in canonical home orientation alongside the originating revision. Readable log lines and replay frames derive from these records without running the engine again.
- Account, match-team, player, and side IDs in records are immutable, and display names resolve on read. The clock is server UTC epoch milliseconds. Every accepted revision is indexed.
- The server pages transcript reads and enforces the artifact limits. Live publications may be lost because authorized readers can catch up from the checkpoint. Spectator chat uses the same persisted sequence and access check but never invokes a game command.

Separate event tables would have reduced artifact rewrites and increased practical retention, but needed a new multi-row transaction spanning the engine checkpoint, transcript, chat, and terminal result. The bounded artifact kept the proven checkpoint ownership while the match catalog and retention limits were small.

## Changes

### 2026-10-22T14:54:21-04:00 — Storage layout

- **Changed:** a base checkpoint with bounded continuations and append-only history tails replaced the single stored artifact.
- **Previously:** the transcript and checkpoint were rewritten together as one blob.
- **Why:** full recovery documents repeatedly serialized and compressed a growing history.
- **Source:** [ADR 0004](0004-durable-recovery-journal.md)

### 2026-11-21T22:17:23-05:00 — Embedded format

- **Changed:** ADR 0007 planned format 3 for readers and writers. Format 3 was never built.
- **Previously:** format 2.
- **Why:** stored records needed versioned phase markers.
- **Source:** [ADR 0007](0007-server-owned-turn-sequence-presentation.md)

### 2026-11-25T13:12:17-05:00 — Superseded

- **Changed:** ADR 0014 replaced this record. Dev-local switched to format 4 on 2026-12-10, and the old storage code was removed on 2026-12-11.
- **Previously:** this record governed match storage, as amended by ADRs 0004 and 0007.
- **Why:** compaction, restore, full time and replay all carried the whole match, so the cost of a move grew with its length.
- **Source:** [maintainer acceptance](../specs/match-state-sync-adr.md#maintainer-acceptance), [cutover report](../specs/match-state-sync-11b-outcome.md), [retirement report](../specs/match-state-sync-11c-outcome.md)

### 2026-12-16T03:57:58Z — Layout

- **Changed:** the status says where current rules live, the retired decision is in its own section, and its amendments moved here. No decision changed.
- **Previously:** [the full earlier text](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/4108cd2d5165759583e5e13045d46d56da7e655a/docs/adr/0002-bounded-match-transcript.md)
- **Why:** the maintainer asked for ADRs that read as current references, with their history at the bottom.
- **Source:** [PR #783](https://github.com/the-grognard-codes/moles-under-the-pitch/pull/783)
