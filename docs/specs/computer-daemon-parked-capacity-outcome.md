# Parked computer match capacity

[Issue #595](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/595) · [Specification](computer-daemon-parked-capacity.md)

Published changes now move ahead of first loads and parked fallback checks, including when the match is already queued. The dispatcher keeps the last slot free during a burst of probes, but lets a probe proceed if it would be the only one. Each probe can reserve capacity for at most one refresh interval, in case it discovers a playable match and stays active. The four-worker default and server socket limit are unchanged.

A new worker still loads authoritative state. If the server sends a full reply at the parked revision, the worker checks for a decision, including a same-revision resume, before yielding immediately when the human still owes the next action. The existing fast `UNCHANGED` path, first idle lease, abandonment rules and decision policy are unchanged.

A correlated `RECOVERY_UNSUPPORTED`, `RECOVERY_CORRUPT`, `RECOVERY_LIMIT`, `MATCH_COMPLETED` or `NOT_FOUND` reply produces one worker diagnostic. The daemon remembers the match as ended until it disappears from the inventory. Transient session and persistence failures retain their retry backoff. Worker and daemon diagnostics start with ISO-8601 UTC timestamps.

## Slot wait reproduction

The fake inventory in `computer-player/test/daemon.test.mjs` ran the daemon with four slots and 24 parked matches. A 150-second refresh interval let all six batches park and become due together. Two computer turns were published immediately after the refresh started fallback checks. The test measures simulated time from publication to worker start.

| Scheduler | First turn | Second turn |
| --- | ---: | ---: |
| Original | 90,600 ms | 90,600 ms |
| With priority and early yield | 0 ms | 100 ms |

The model allows 100 ms for a full fallback load without a storage generation. The original workers then spent 15 seconds waiting on the human in each of six batches. The updated daemon leaves a slot free during a burst of probes and starts the second turn as soon as the first probe finishes. The transport test separately checks that a real worker releases its slot early on a full reply at the parked revision.

This reproduces a scheduling delay under controlled conditions. It does not establish how often the soak received full replies instead of fast `UNCHANGED` replies, or measure live network and process startup times.

After a simulated restart with 28 matches and four busy slots, publishing a change for the last match originally left the fifth match next in line. The changed match now takes the next free slot. The test also verifies that a change arriving as a worker yields at an older revision takes priority over the remaining first loads. Running workers keep their slots until they exit.

## Validation

- The focused daemon and transport tests passed. They cover priority, the reservation deadline, early release after a full load, UTC log prefixes and one unsupported-recovery diagnostic until the match leaves the inventory. The early-release test caught a pending idle timer that kept the worker alive after logging its yield. The worker now cancels that timer before exiting.
- `mutp-ci local-review-tools` passed, including all 122 computer-player tests. Existing reconnect, resume, unchanged probe, abandonment and transient retry tests passed.
- `mutp-ci static-checks` passed, including all 680 browser unit tests and Hosting artifact checks.
- `mutp-ci baseline` passed the Java 21 build and 28 server tests. It skips the opt-in Chromium viewer expiry test by default.
- With `MUTP_VIEWER_EXPIRY=1 mutp-ci baseline`, all 29 tests passed, but Maven Surefire reported `std/in stream corrupted` and failed the job. The same optional run failed identically on base commit `7061322af1f8`.
