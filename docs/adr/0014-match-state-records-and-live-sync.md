# Store a match as its current state and append-only records, and send live changes from the same records

Status: accepted by the maintainer on 2026-11-25 ([approval](../specs/match-state-sync-adr.md#maintainer-acceptance)). Last decision change on 2026-12-23. See [Changes](#changes).
Supersedes: [ADR 0002](0002-bounded-match-transcript.md) and [ADR 0004](0004-durable-recovery-journal.md)
Sources: [#611](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/611) · [request](../specs/match-state-sync-adr.md) · [plan and tickets](../specs/match-state-sync-tickets.md) · [#650 measurements](../specs/match-state-sync-measurement-outcome.md)

Each match is stored as a compact current state and one append-only record per accepted decision, written in one transaction. Browsers receive the same record. **The cost of a move therefore doesn't grow with match length.**

**D1–D30** mark maintainer decisions recorded in #611.

**Where it runs.** Every match uses this storage, called format 4, from schema marker 14. Hosted DEV and PROD still run an earlier build until [#776](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/776) and [#777](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/777).

## Decision and boundaries

### What is stored

For each match, under one match ID:

| Part | Content | Grows with the match |
| --- | --- | --- |
| Current-state row | Restore snapshot, storage generation, row summary, terminal state, sealed digest | No |
| Records | One per gameplay revision, in format 4, append-only (D2). The revision-zero record is a patch from an empty view, so the records alone rebuild every state | Rows only |
| Keyframes | The complete recorded view at chosen revisions, stored with their record, with one at revision zero (D2) | Rows only |
| Receipts | One small private entry per accepted gameplay request (D15) | Rows only |
| Chat | One row per message (D8), with a 512-message limit (D20) | Rows only, up to the limit |

The native engine log is never persisted. Only commands that haven't been captured yet stay in memory.

### Identity and order

Three counters stay separate:
- The **storage generation** is the compare-and-swap value for the current-state row. Every durable write to the match state advances it.
- The **gameplay revision** identifies a record. One accepted decision makes one revision and one record.
- The **chat index** orders chat messages within the match. The chat rows own it: the next index and the 512 limit come from the last stored row, under the match row's lock. A count in the snapshot or the summary is only a watermark. Each message also names the gameplay revision it was sent at, which places it among the records.

The table below is D24 and D26. A staged placement's sequence stays transient ([ADR 0008](0008-staged-placements.md)). Live changes at one gameplay revision carry the storage generation, so that a browser orders them and doesn't discard a valid save update.

| Operation | Record | Generation | Other |
| --- | --- | --- | --- |
| Activation | Revision 0, with a keyframe | First | The storage version is stored with the unpublished seed |
| Accepted decision, confirmed stage, declined or timed-out reaction, concession, full time | Yes | Advances | Receipt, except for a timed reaction |
| Refused setup outside staging | No | Advances | Receipt with the errors |
| Save and resume steps, proposal expiry, abandonment, decision-clock maintenance | No | Advances | Save/resume keeps its own hard limit of 256 requests |
| Chat message | No | No | A chat row. The transaction locks the match row that gameplay and full time write, so a message commits wholly before or after a decision |
| Staged placement, staged refusal, load, exact retry | No | No | In-memory deduplication of staged requests, as in ADR 0008 |

### Restore snapshot

The snapshot holds everything needed to continue, and no history:
- the native engine state without its log: the game, the step stack, the current step, and pass, blitz-turn, prayer and effect state;
- the absolute command number and the last captured command number;
- dice and random-number state, clocks, pending decisions and reactions, pending routes and activations;
- save/resume state with its bounded request window, and computer memory;
- decision-limit and drive-tracker counters, the unfinished movement narrative, and the phase, announcement and block cursors;
- counters for records and chat, and the running history digest;
- the exact recorded view at the snapshot revision and the last record time, so that restore has the same patch baseline as uninterrupted play.

Restore rebuilds the match from the snapshot alone, through the native restore path. It uses no event, record, receipt, chat or log to do so, and never reruns commands, dice, clocks or optional decisions. Before that, the repository admits the snapshot with the bounded tail check under [History integrity](#history-integrity).

A command leaves memory only after the write that captured it is known to be durable. Captured outcomes are frozen as JSON at capture, because native commands can hold references to mutable engine values. A failed or unknown write releases the session.

### Records, patches and keyframes

A format-4 record holds domain facts only:
- its revision, kind, actor, server time and stable match-team, player and side IDs. The actor is a match team and side. The internal account ID stays in the private receipt;
- the accepted decision, reduced to an allowlist;
- the ordered native outcomes (dice, movement, resolved effects), reduced to an allowlist and in canonical home orientation;
- [ADR 0007](0007-server-owned-turn-sequence-presentation.md)'s ordered `presentation` markers;
- a public patch.

It never holds browser commands, rendered views, private data or BB2025-specific types in the shared record shape.

A **public patch** carries each changed player and each changed top-level public section whole (D28). Players are keyed by ID, can be added and removed, and keep a stable order. A section that ends is removed explicitly, which is different from unchanged and from `null`. A **keyframe** is the complete recorded view at its record's revision.

The public projection is built once per revision, on the engine worker, after native resolution and capture and before the transaction. It computes no actions, forecasts or previews. The patch is the difference from the previous committed projection, and a keyframe revision reuses the same projection.

Decoding is strict and versioned, and refuses unknown versions.

### Public view and coach offers

There is one public view (D14), in two parts:
- The **recorded view** is everything that records can reproduce. Every viewer gets it: both coaches, spectators and replay. Replay, the audit, keyframes and drift checks use only this part.
- The **current status** is the save status, and the anchors for clocks and reaction deadlines. Only live viewers get it. It can change without a revision, so it travels beside the recorded view with its storage generation, and never enters a record or keyframe. Applying a keyframe or an old page keeps the latest authorized status.

The [field allowlist](../specs/match-public-view-allowlist.md) lists every public field (D27).

A **coach's offer** is private to that coach: legal actions, prompt identity and options, movement forecast, player action menu, block preview, threats and saved formations. The computer player's data stays on its authenticated channel. Offers never enter a record, keyframe or public message.

Who must decide, and what kind of decision it is, come from the pending native decision. They are never inferred from the available actions.

Clocks and reaction deadlines are sent as anchors. Staged and provisional moves are overlays on the committed state.

### The transaction

One database transaction per accepted decision (D3):
1. checks and advances the storage generation;
2. replaces the snapshot, the row summary and the computer's availability;
3. appends the record, any keyframe and the receipt, as the next contiguous revision;
4. advances the running digest.

- **Acceptance** waits for the durable commit. An action is accepted and published only after it (D4).
- **Admission.** An action is refused before native execution when the store can't reserve room for its record, keyframe, snapshot and receipt at their [largest](#size-limits). These limits are separate from the live frame limit: an update too large to send is still committed, and repaired.
- **Unknown commit.** The session is released, and the losing candidate is never published. A bounded reconciliation on the engine worker reads the stored generation, revision and receipt without waiting for another request, and repairs the connected, still authorized viewers from what is stored. That read takes the match row's lock, so it runs only after the original writer has committed or rolled back. A missing receipt proves a rollback only under that lock. After a lock timeout or a read conflict the outcome is still unknown, and it tries again with backoff.
- **Crash before commit.** Nothing happened. **Crash after commit and before publication.** Viewers repair themselves, as below.
- **No worker thread.** Replay needs no background worker (D3), and the SQL writes run on the engine worker.

### Retries

A receipt holds the match, actor and request ID, the canonical fingerprint, the accepted revision, the code and any setup errors. It is found by an indexed lookup, at any age (D15).
- The receipt is checked before a request is refused as stale or because the match has ended.
- The same ID and content returns the recorded outcome, separately from the current state, and appends nothing.
- The same ID with different content is refused with `REQUEST_ID_REUSED`.
- An unknown ID with an old expected revision is refused as stale, so a request can't run twice even without its receipt.
- Chat has its own uniqueness by author and request ID. After the match ends, a retry of a stored message returns it, changed content is refused, and a new message is refused.

### Live delivery, gaps and repair

- Publication follows the commit, rechecks each recipient's access when an update is queued and again after it was deferred, and makes no remote call per recipient ([ADR 0001](0001-active-match-publication.md), [ADR 0006](0006-single-engine-worker.md)).
- A browser that negotiates it receives the record and its own offer. The public part is serialized once per revision.
- Every request keeps its own correlated reply, even when the record is over the live frame limit or can't be queued.
- The browser checks the match and the base revision, ignores duplicates and detects gaps. A snapshot or a page states the revision it starts from, so nothing is applied twice.
- **A missed update always leads to a repair.** A replaced, dropped or oversized update makes the recipient due a bounded, authorized snapshot, including when no further move follows and when a repair read fails.
- The browser keeps two cursors: the state it has applied, and the last record it has presented. A repair moves the first and not the second. A connected viewer in ordinary forward playback gets the records in between from authorized, bounded stored ranges, so no move is skipped, and overlapping replies, pushes and pages are deduplicated. Reconnect, hidden-tab recovery and seek keep ADR 0007's rule of starting from a baseline.
- A snapshot or repair carries the chat watermark, so that a lost last message is found although no revision or generation moved.
- Joining and reloading get a snapshot and the latest page. Short gaps can be filled from the catch-up tail or from stored records. The oldest records leave the tail at either of its limits, and a browser whose base has left it gets an authorized snapshot. Offers never enter the tail. Neither source restores the match.
- Staged placements are delivered as in ADR 0008.
- The computer player receives full snapshots, and a parked one is told when nothing changed (D18).

### Match log, chat and replay

The records are the durable log (D8). Pages are read by range, start from a keyframe, and fail on a gap. The browser caches and pages what it has received, and rebuilds each state with one shared reducer. Neither the log nor chat is in the restore snapshot or in a live state message.

Log lines and replay derive from recorded outcomes without running the engine. Names resolve on read. The result and the replay of a finished match are for its participants. Its public history stays readable by an authorized spectator of a registered match, rechecked on each read, although live watching ends. That reader also serves a connected spectator who missed the last moves, and carries only the recorded view: no offers, and no participant-only result data.

### Full time, concession, expiry and abandonment

Full time and concession store the final state, seal the digest and record the result, without rebuilding the match. The result, the prepared match's lifecycle and the terminal state change together, or every intermediate state is recoverable to the same result after a restart, with no second record or concession.

**Expiry and abandonment aren't full time.** The match stays activated, the lobby derives its status from deadlines, and dismissal stays per account (#639, #643, #644).

All matches keep all their records, whether finished (D21), abandoned or expired (D23), with no automatic deletion. At most 1,024 matches that can still be played may exist (D22). Expiry is recorded only when a request or timer touches the match, so the count can't depend on that record.

Each state write stores one indexed value, `playable_until`, derived from the lobby's rule:
- none, for a match that is finished, abandoned or failed;
- open-ended, for a match with no retention deadline, and for a computer match whose proposal or unsuspended reaction times out strictly before its retention deadline, because that must be applied first;
- otherwise the retention deadline. A match expires at that moment, not after it.

Activation counts rows above one sampled time, stops at 1,024, and is serialized. For a stored state, the rule gives the same answer at every later time, and requests and timers apply expiry before anything that could extend it. A match that has left the count therefore doesn't return to it. The limit then holds under three conditions:
- one engine worker in one server process is the only writer of matches (ADR 0006);
- a match whose last commit is still unknown counts as playable until it is reconciled, because an unconfirmed renewal may still land;
- within a process, expiry and the count use one time that never goes backwards, even if the server's clock does.

If the clock has been set back when the server restarts, or two servers overlap, the count can exceed 1,024. Matches already stored stay writable, and new activations wait until the count falls. An open-ended match that nobody touches again still counts.

The out-of-memory quarantine journal, its cooldown and the admission guard are separate from this limit.

### History integrity

- **On restore:** the snapshot's checksum is verified. One consistent read checks the storage generation and the newest 32 records, or all of them if there are fewer, against the snapshot's gameplay revision and for gaps. The generation can be ahead of the records, because some writes make none. All records missing, the last one missing, or a mismatch is `RECOVERY_CORRUPT`. Missing records never silently roll a match back.
- **On a page read:** a gap fails.
- **On audit:** a separate check verifies every record against the running digest (D17). It detects a deleted, changed or reordered record.

The digest is an ordered commitment that starts at revision zero, advances with each record, and is sealed with its count at full time. It covers record bytes in their stored canonical form, and nothing else (D25). Keyframes aren't covered. The audit rebuilds each one, including revision zero's, by reducing the records from an empty view, and never starts from a stored keyframe. Chat isn't covered. It is archival integrity, not a live-state digest, which stays ruled out (D12).

### Row summary, lobby and computer coach

Each durable write stores a small summary (D28) with the storage generation: gameplay revision, actor, prompt actor, phase, half, turn, score, save/resume status, absolute expiry times and maintenance inputs. The lobby reads it, and it answers an unchanged computer probe. The snapshot stays authoritative.

"Nothing changed" needs more than the same revision, because a save proposal, a suspension or due maintenance can change what a computer owes without one. The reply names the revision (D18), and is given only when the computer's last seen storage generation also matches and nothing is due now. Otherwise every condition is evaluated again: match and role, failed and terminal state, abandonment, suspension, a proposal, inactivity, the human decision clock, a pending reaction, and the actor and prompt owner, with due maintenance. When that can't be certified, the full current reply is sent.

### Drift checks

Tests and the soak check the browser's applied state against the server's at every revision (D19). Keyframes are also sent live. The browser compares its committed state with each one, reports a difference in bounded field paths with no private values, and adopts the keyframe. Reports are rate-limited and logged as one local line, under [ADR 0006's logging allowance](0006-single-engine-worker.md#local-logging-allowance).

### Size limits

No history stays resident beyond the tail. `MatchMemoryBudget` admits resident matches by their snapshot and tail, up to 32 at once.

| Item | Limit |
| --- | --- |
| Restore snapshot | 64 MiB |
| One record, one keyframe | 8 MiB each |
| One receipt | 64 KiB |
| History page | 8 records or 512 KiB. One larger record travels alone |
| Catch-up tail, per match | 32 records or 64 KiB of encoded public data, whichever comes first. The bytes include the keyframe and the record envelopes |
| Keyframe cadence | Every 32 revisions |

### Budgets

These are the D29 targets. **Each must hold separately in each half (D6)**, on the real implementation. ADR 0006 sets the worker limits: p99 ≤ 100 ms per healthy task, and 2,000 ms per failed request.

| Measure | Target | [Latest soak](../reviews/2026-12-15-integrated-format4-soak.md), first / second half |
| --- | --- | --- |
| Durable write of one decision | p99 ≤ 60 ms | 18.33 / 18.55 ms |
| Whole worker task, ordinary move | p99 ≤ 100 ms (ADR 0006) | 65.08 / 65.16 ms |
| Whole worker task, keyframe move | p99 ≤ 100 ms (ADR 0006) | 68.79 / 65.60 ms |
| Restore of an active match, through native reconstruction (`recoveryRestoreMs`) | p99 ≤ 60 ms | 24.08 / 24.51 ms |
| Live delivery to five recipients (`liveDeliveryMs`), excluding the commit | p99 ≤ 5 ms | 1.68 / 1.68 ms |
| Full time | p99 ≤ 100 ms | 54.77 ms |
| Snapshot size | Late no more than 25% larger than early | 8.2% larger at most |

- **Active restore** needs at least 100 qualifying cold restores in each half. A pooled percentile cannot establish a pass. Finished matches are excluded. ADR 0006's 100 ms still applies to the whole healthy load task.
- **Live delivery** is judged on `liveDeliveryMs` alone. The integrated soak requires both coaches and all three spectators to apply the revision without a harness reload. Browser receipt and paint are outside the timer. Report `coachOfferMs`, `publicationMs` and the broader `projectionDeliveryMs` separately. These spans overlap.
- **The acting coach's view** has no target of its own. It counts toward the whole worker task.
- **Deciding a pass.** Calculate each percentile within one run, half and move type. Don't pool runs to turn a miss into a pass. Set the number of runs and the decision rule before measuring, and report every run. A miss in any run is recorded, even when the set passes.
- **Intermittent misses.** The targets don't change. [ADR 0015](0015-engine-separation.md#measuring-a-slice) says when an engine separation PR can merge despite a latency miss that unchanged code also shows. Snapshot size has no such allowance.

### Formats and compatibility

- Each match has one storage version (D28), chosen at activation and stored with its unpublished seed. Nothing is written in two formats.
- A published match in older storage is refused with `RECOVERY_UNSUPPORTED`.
- Moving an environment to format 4 clears all its existing matches: active, saved and completed (D5). The [schema procedure](../operations/recovery-journal-schema.md) covers the backup, the clear and the paired rollback.

Under [ADR 0015](0015-engine-separation.md#match-configuration-ownership),
the application must freeze the resolved configuration and versioned
definition identities at creation. Keep the selection through activation
and native restore. Choosing the storage version at activation leaves those
terms intact. Record writer provenance and version the affected contracts
independently. Preserve the original data on failure and [distinguish
unsupported versions from corruption](0015-engine-separation.md#stored-identities-and-failures).
Every build must support its own saves, recovery, retries, reconnect and replay.

**Development exception.** Before entry to the [pre-release gate](../roadmap.md#before-public-release-match-compatibility-and-recovery),
an incompatible transition may start with no earlier matches or replays.
The maintainer must [approve each reset separately](0015-engine-separation.md#a-reset-requires-its-own-approval),
including its environment, versions, loss and recovery point. Preserve
accounts, saved teams, required catalogs and unrelated data. Verify the
match-only inventory, backup and [paired rollback](../specs/game-engine-review-adr.md#reset-and-rollback-checks)
before proceeding. Ordinary retention continues. A deployment, restart,
unknown version or failed restore never triggers a reset.

## Alternatives considered

| Alternative | Reason not chosen |
| --- | --- |
| Keep the base and journal, and tune the limits (#596) | Cost still grows with the match |
| A background worker that assembles replay | Deferred (D3). It adds ordering and recovery work that the transaction avoids |
| Publish before commit | Rejected (D4). It acknowledges volatile actions |
| Rebuild by re-executing recorded inputs | Rejected. Recovery never reruns commands, and deterministic replay would change native mechanics |
| Write both formats during the change | Doubles the cost of each move and needs two authorities to agree |
| One long integration branch | Larger merges and late test failures. One writer per match keeps each slice green |
| A receipt window of one request per role | Safe, but a second device gets "stale" instead of the recorded outcome |
| A digest of the live public state in each record | Ruled out for now (D12). Drift is checked by comparison |
| Hash the whole history at full time | Grows with the match |
| Verify the whole history at restore | Restore would read history again |
| Field-level patches | Smaller, with more ways to be wrong. Revisit with measured sizes |
| Binary encoding or compression on the wire | Deferred ([ADR 0012](0012-versioned-browser-protocol.md)). #650's sizes support JSON for the first implementation. Revisit if reconnect gaps, snapshot fallbacks or traffic exceed the production budget |
| Store offers with records | They are private, large and never replayed |

## Consequences and known gaps

**Benefits.** A move, a restore and full time don't pay for the match's history. Live updates are changes instead of full states. Replay seeks without loading a whole match. One record serves live play, catch-up and replay, so they can't disagree about what happened.

**Costs.** There are more rows, and finished matches keep their records. Browsers must rebuild state correctly, and the server must repair them when they can't.

**Known gaps.**
- The budgets have been met on local machines only. They haven't been measured on the GCP hosting.
- The latest soak used routine movement and one match at a time. It doesn't establish performance for rare actions or production concurrency.
- Old history is checked when it is read or audited, not at restore.
- Records of finished, abandoned and expired matches accumulate (D21, D23), so storage grows with the number of matches activated.

## Revisit conditions

- The measured cost of a write, restore, publication or full time grows with match length again.
- The GCP hosting is significantly slower than #650's measurements, which would reopen having no worker thread for the SQL writes (D3).
- Storage per match or the number of rows becomes a problem, which would reopen keeping every record (D21, D23).
- Measured patch sizes justify field-level patches or a binary encoding.
- Drift reports show browsers disagreeing with the server, which would reopen the state digest (D12).
- Interior damage to history has to be found at restore rather than on read or audit.
- Matches run in parallel, which is ADR 0006's own condition.
- The project enters the pre-release gate. The development reset exception ends then.

## Changes

### 2026-11-25T13:12:17-05:00 — Accepted, replacing ADRs 0002 and 0004

- **Changed:** this record took over match storage, recovery and history. It also changed what ADR 0001 publishes, ADR 0007's record format, ADR 0008's confirm and ADR 0012's recovery. Each of those records lists its own change.
- **Previously:** a match's whole history was part of its recovery document. Every browser received the full state on every move. The [table below](#what-happens-to-each-rule-of-adrs-0002-and-0004) covers each earlier rule.
- **Why:** compaction, restore, full time and replay all read or wrote the whole history, so a move that triggered compaction got slower as the match went on.
- **Source:** [maintainer acceptance](../specs/match-state-sync-adr.md#maintainer-acceptance), [PR #655](https://github.com/the-grognard-codes/moles-under-the-pitch/pull/655)

### 2026-11-25T20:14:54Z — Public view fields

- **Changed:** the maintainer approved the exact field list (D27).
- **Previously:** this record gave an outline, and left the list to ticket 20.
- **Why:** D27 required approval of the exact list.
- **Source:** [approval](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/660#issuecomment-7173391453), [allowlist](../specs/match-public-view-allowlist.md)

### 2026-11-28T23:53:38-05:00 — Snapshot contents and actor identity

- **Changed:** the snapshot also holds the exact recorded view at its revision and the last record time. A shared record names its actor by match team and side, and the account ID stays in the private receipt.
- **Previously:** the snapshot had no recorded view. The shared record carried the stable account ID.
- **Why:** the drive tracker can project a pending native outcome during capture and retain an earlier drive event after the write, so a rebuilt view could differ from uninterrupted play. An account ID is private.
- **Source:** [snapshot approval](https://github.com/the-grognard-codes/moles-under-the-pitch/pull/695#discussion_r4704502529), [actor identity decision](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/663#issuecomment-7183944143)

### 2026-12-10 and 2026-12-11 — Cutover and removal of the old storage

- **Changed:** the dev-local stack was cleared and switched to format 4 (marker 13). The old writer, reader and tables were then removed (marker 14).
- **Previously:** ADRs 0002 and 0004 governed running matches until the cutover.
- **Why:** the storage gate passed on the maintainer's host, after the phase markers and a rollback rehearsal, as D16 and D30 required.
- **Source:** [gate report](../specs/match-state-sync-19a-outcome.md), [cutover report](../specs/match-state-sync-11b-outcome.md), [retirement report](../specs/match-state-sync-11c-outcome.md)

### 2026-12-15T21:37:57Z — Active restore target (D29)

- **Changed:** native restore of an active match must meet p99 ≤ 60 ms in each half independently, with at least 100 qualifying cold restores per half.
- **Previously:** p90 ≤ 60 ms. The earlier explanation is below.
- **Why:** nine samples could not support a p99 in #650. The #682 soaks gave more than 1,600 per half, with p99 between 24.08 and 24.51 ms.
- **Source:** [maintainer approval](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/682#issuecomment-7750668964), [PR #779](https://github.com/the-grognard-codes/moles-under-the-pitch/pull/779), [soak report](../reviews/2026-12-15-integrated-format4-soak.md)

> **Restore has a p90 target, not a p99,** because nine samples can't support a p99. D6 asks for p99, so the final proof (ticket 19b) takes at least 100 samples and sets it. ADR 0006's 100 ms still applies to the whole load task. A finished match's restore had a p90 of 73.9 ms, and the target covers active matches only.

### 2026-12-15T17:08:59-05:00 — Live delivery measure

- **Changed:** the 5 ms target names its timer, `liveDeliveryMs`, and the recipients that must apply the revision. The target is the same.
- **Previously:** "Projection and delivery to five recipients, without the commit."
- **Why:** the soak harness compared a broader timer, which includes offer generation, with the 5 ms target and reported a miss of about 30 ms. The storage gate already used `liveDeliveryMs`.
- **Source:** [corrected analysis](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/682#issuecomment-7750484869), [PR #779](https://github.com/the-grognard-codes/moles-under-the-pitch/pull/779)

### 2026-12-16T03:57:58Z — Layout

- **Changed:** the body describes the built system. The implementation plan, prototype measurements, glossary copy and settled questions were removed, and the budget table shows the latest soak. No decision changed.
- **Previously:** [the full earlier text](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/4108cd2d5165759583e5e13045d46d56da7e655a/docs/adr/0014-match-state-records-and-live-sync.md). The prototype measurements remain in the [#650 report](../specs/match-state-sync-measurement-outcome.md).
- **Why:** the maintainer asked for ADRs that read as current references, with their history at the bottom.
- **Source:** [PR #783](https://github.com/the-grognard-codes/moles-under-the-pitch/pull/783)

### What happens to each rule of ADRs 0002 and 0004

This table records the outcome as accepted on 2026-11-25.

| Rule | Outcome |
| --- | --- |
| **0002** A successful checkpoint is the one durable boundary for an action and its outcomes | Keep: the transaction |
| Transcript and native checkpoint share one compare-and-swap artifact | Replace: separate rows in one transaction, guarded by the storage generation |
| Records hold accepted inputs, native reports and model changes, snapshots and chat | Replace: allowlisted decisions and outcomes, markers, patches and keyframes; chat rows |
| A terminal digest | Keep, and build it: the running digest, because none exists today |
| A schema marker identifies format 2 | Replace: a storage version per match, and format 4 |
| Exact retries read the checkpoint and append nothing | Keep: indexed receipts |
| Admission rejects before native execution | Keep |
| The completed result keeps the transcript and digest within 16 MiB | Replace: records stay where they are, and there is no single-result size limit |
| Format-1 matches and replays are removed | Retire: done |
| Native model syncs are the source for reports, dice and movement | Keep |
| Canonical home orientation, with the originating revision | Keep |
| Log lines and replay derive from records without running the engine | Keep |
| Immutable match-team, player and side IDs for the shared record. Internal account IDs stay in private receipts. Names resolve on read. | Keep with the [actor identity decision](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/663#issuecomment-7183944143) in #663 |
| Server UTC epoch-millisecond clock | Keep |
| Every accepted revision is indexed | Keep |
| The server pages reads and enforces artifact limits | Keep paging. Replace the limits with limits per record, page and tail |
| Live publications may be lost because readers can catch up | Keep, with a mandatory repair |
| Spectator chat uses the same sequence and access check, and never invokes a game command | Keep the access check and the rule. Replace the shared sequence with the chat index |
| Separate tables would need a multi-row transaction; the layout can change later without changing format 2 | Replace: this is that change, and the format changes too |
| **0004** Base checkpoint, bounded continuations and append-only tails | Replace: current state and records |
| One generation compare-and-swap in one transaction | Keep |
| Recovery assembles the recorded state and validates it through the native restore path | Keep the validation. Nothing is assembled |
| Recovery never reruns commands, dice, clocks or optional-skill decisions | Keep |
| Separate head and base generations, so that missing records can't roll a match back | Keep the guarantee, by the restore check above |
| Periodic compaction | Retire |
| Legacy full checkpoints stay readable | Retire (D5) |
| Acceptance waits for the durable commit | Keep |
| Each native log command's JSON is frozen once for recovery | Retire for storage. Keep freezing outcomes at capture, for the same reason |
| Live command objects and their default serialization don't change | Keep |
| Resetting or replacing a native log invalidates its recovery cursor | Retire with the positional cursor. Absolute command numbers stay. The old rule stays while the old storage exists |
| Computer availability is committed with the same generation (marker 10) | Keep: it moves to the current-state row |
| The recovery artifact is authoritative | Keep: the snapshot is, and the summary is derived |
| Legacy heads are classified for availability | Retire |
| Migration preserves the checkpoint's format version | Replace: cleared at the cutover |
| Native restore and the computer's stored-view path require recovery version 7 | Replace: a new version. The stored per-role view is rebuilt, or answered as unchanged (D18) |
| **0008** (its amendments to both) Staged placements create no record, and recovery returns to the stage's base positions | Keep |

### 2026-12-20T06:57:01Z — Frozen configuration and development compatibility

- **Changed** the formats and compatibility rules to carry the frozen
  selection through restore and allow separately approved match-only
  transitions until entry to the pre-release gate.
- **Previously** the [format policy](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/a989d3aec887364056124594ab448b8790ac8a6d/docs/adr/0014-match-state-records-and-live-sync.md#L206-L210)
  described the format-4 cutover and storage version at activation.
  The revisit condition referred to leaving build status.
- **Reason** — Engine separation needs stable terms from creation and
  a bounded way to change incompatible match formats during development
  while protecting accounts, teams and same-build continuity.
- [Maintainer acceptance](../specs/game-engine-review-adr.md#maintainer-acceptance) · [ADR 0015](0015-engine-separation.md#recovery-and-development-upgrades)

### 2026-12-23T05:22:08Z — Deciding a pass across runs

- **Changed:** the number of runs and the decision rule are set before measuring, and every miss is reported. ADR 0015 can allow a merge when unchanged code shows the same intermittent latency miss. All targets are the same.
- **Previously:** the record set the targets but did not say how many runs decide a pass.
- **Why:** live delivery sometimes misses 5 ms on unchanged code. [One of three clean runs](../specs/g1-remark-overlap.md#untouched-controls) missed it in #817, as did [three consecutive base runs](https://github.com/the-grognard-codes/moles-under-the-pitch/pull/863#issuecomment-7969840637) in #863.
- **Source:** [#817](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/817), [ADR 0015 change](0015-engine-separation.md#changes)
