# Live keyframe drift reports

Negotiated live coach and spectator changes can carry an authoritative keyframe every 32 committed revisions. The server uses the committed format-4 projection for compact coaches and the committed transcript projection for legacy matches. Both use their existing authorized publication and repair paths. [Issue #676](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/676) · [Ticket 17 and parent specification](match-state-sync-tickets.md) · [ADR 0014](../adr/0014-match-state-records-and-live-sync.md#drift-checks)

The browser compares the patched recorded view with the keyframe, adopts the keyframe, and applies its role's live offer or status separately. Staged and provisional placements, clock and reaction status, and display names resolved outside the format-4 view stay outside the comparison. A keyframe can repair a bad roster or absent section even when the patch cannot apply at its expected base. Missing revisions still trigger the existing authorized repair and playback catch-up.

Each report carries the match ID, revision, browser build commit, and up to 16 allowlisted recorded section names. The browser limits reports to one per minute. The worker admits at most one report per delivered keyframe and connection, one per minute per connection, and 16 per minute across the server. It rechecks access for accepted reports and writes a single local warning under the configured logging level. [ADR 0006](../adr/0006-single-engine-worker.md#local-logging-allowance)

## Validation

The browser tests inject drift into every recorded section and verify the reported path, the corrected board, and the next patch. They also exercise staged and provisional positions, private coach offers, repeated frames, and the report limit. The server tests verify mixed capabilities, the shared settled view, a keyframe at full time, request validation and one-line logging. The compact persistence journey carries a live keyframe through the Java-to-TypeScript parity check and verifies stored replay and recovery separately.

The clean Maven build and all 16 focused Java tests passed. Static delivery passed with 640 browser unit tests, 13 site tests, and the DEV and PROD Hosting artifacts. The MariaDB persistence job passed all 76 contracts with zero skips. Focused Chromium runs passed live transcript catch-up, provisional movement, reconnect on desktop and mobile, pass-square targeting, camera alignment, and six hosted result and replay tests.

The isolated recovery retry passed 23 tests after the broader state-test process was terminated. Its two JDBC cases passed in the persistence job.

The full Maven test command ended with JVM exit 137 in `RoutePlannerTest` on both the change and base `44b476a90`. Java state-test shards 2, 3, and 4 passed, with shard 3 passing on its isolated retry. The aggregate Java target gate reproduced shard 1's Firebase shared request-budget failure on the base. The full browser gate encountered renderer crashes and interaction timing failures on both revisions.

In the instrumented two-coach MariaDB fixture, the revision 32 keyframe move took 88.13 ms. The slowest sampled move took 157.14 ms at ordinary revision 47. This local run measures one keyframe alongside other validation workloads.
