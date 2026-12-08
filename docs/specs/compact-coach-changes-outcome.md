# Coach changes in a format-4 match

A coach who negotiates changes can play a test-only compact match through the same load, record, offer and transcript messages as a legacy match. The server publishes the compact record after its snapshot transaction reports a durable commit. It builds the public frame once and derives each offer from the settled board and the recipient’s authorized role view. Staged placements use their existing sequence within a revision. [Issue #709](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/709) · [Live delivery and repair](../adr/0014-match-state-records-and-live-sync.md#live-delivery-gaps-and-repair)

An authorized transcript request opens the published compact history, seeks the nearest keyframe and applies contiguous pages to reconstruct the requested window. Membership is checked again at each read and before returning the page. The reader can repair a completed match with an unreadable private engine snapshot. A transient baseline failure retries with capped backoff even after the last move. The browser retains its own presentation cursor while the applied board recovers. [Compact range reader](match-record-range-outcome.md) · [Coach negotiation and cursors](coach-match-changes-outcome.md)

## Acceptance evidence

Two negotiated coach sockets played 51 committed revisions against MariaDB. The test compares the TypeScript reducer’s public records with independently read history and its role views with server loads. The loads sample the running clock separately. The fixture also exercises two staged swaps, socket replacement and retry of an accepted request, a dropped record, repair beyond the revision-32 keyframe and full time. Additional terminal cases defer the waiting coach, fail the repair authorization read and then either restore access or revoke it. The browser regression retries a failed terminal baseline read at revision 16,384.

The soak compares its applied public board with an independent read through this same authorized transcript endpoint. Its per-move byte count includes the shared record and the private offer received by the observed socket.

## Bytes per move

At revision 50 the compact fixture sent 33,168 application JSON bytes across both coaches, including the two copies of the public record. The published #650 revision-50 pair of full role views used 62,769 bytes. This sample was 47.2% smaller. Both fixtures use seed 43 and Human versus Orc. Their decision sequences differ. The compact fixture’s early concession at revision 51 used about 6.1 kB across both coaches. These samples exclude WebSocket framing. [Baseline measurement](match-state-sync-measurement-outcome.md)

## Worker timing and parity

The two-coach test timed dispatch from the actor’s command through admission of both serialized replies. With the production JDBC pool on loopback MariaDB, p99 was 79.8 ms and 94.9 ms in two runs of 41 moves after ten warm-ups. A fresh JDBC connection per operation measured 124.2 ms. The fixture uses a local authorization double and in-memory sockets.

The three-seed format-4 parity run matched 3,152 revisions, 8,799 native outcomes and 100 keyframes. The soak observer independently checked the public state from both recorded coach journeys through full time and detected an injected mismatch. Running the overnight soak against DEV requires a signed-in test profile.

## Corrupt coach baseline follow-up

A `RECOVERY_CORRUPT` response to the current coach baseline stops automatic repair and opens the existing unavailable match panel. The coach can explicitly reconnect to open a fresh match view. [Issue #745](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/745)

The browser unit tests passed for corrupt and transient responses and late repair replies. Headless Chromium verified the unavailable panel at 1440×1080 and 360×800. The Persistence contracts job passed, including all 53 compact-store tests against MariaDB. The new cases compare eight-record pages starting at revisions 28 and 32 with independent single-record reads, then use a separate fixture to show that the reconstructed coach records exceed 512 KiB together and that the next cursor resumes at the omitted record.
