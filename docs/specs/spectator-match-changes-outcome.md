# Spectator match changes

A browser with live transcript support can request `spectatorChanges` when it watches a match. The watch snapshot confirms the capability for sessions with a format-2 transcript. A server that rejects the field receives an ordinary watch request on retry. Compact matches and sessions without a paged transcript continue to use snapshots. [Issue #673](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/673) · [Ticket 14](match-state-sync-tickets.md) · [ADR 0014](../adr/0014-match-state-records-and-live-sync.md#live-delivery-gaps-and-repair)

Each `spectatorChange` carries the committed public record patch, its decision and native presentation cues, and a patch from the recorded board to the public live view. The publisher encodes the frame once for all watching sockets after obtaining a local batch grant. It checks each grant at queue admission and obtains a fresh batch on retry. Saved formation controls, prompt IDs and available actions stay with the acting coach.

The browser tracks its recorded base separately from live status and staged placements. A missed base, oversized frame or deferred publication triggers a correlated watch snapshot. Transient failures on the initial capable watch and on repairs retry with backoff. Playback fills intervening revisions from bounded public transcript pages. Full time sends a shared terminal snapshot. A spectator whose terminal publication was deferred can repair from the authorized final public record after live watching ends. An invalid terminal record releases the viewer and reports that the view is unavailable.

## Validation

The Java-to-TypeScript parity check reconstructs public history and spectator views from the manual skill-reroll fixtures. Server tests cover shared frame identity, mixed capabilities, saved formation privacy, revoked grants, rejoining, repair when a change cannot be published, and rejection of invalid terminal records. The client test covers retrying a rate-limited initial watch. The Chromium catch-up test exercises the production watch route with a gap and checks that playback presents all missing revisions.

Publishing a skill-reroll fixture to two coaches and three spectators took 2.225 ms at p99 against the 5 ms target. The focused run used 100 warm-ups and 200 timed calls to the production publisher. It measured projection, encoding, grant checks and delivery to in-memory connections, with test doubles for record reads and local authorization. Database and network latency fall outside this measurement.

The clean Maven install passed all reactor modules. All four Java 21 state-test shards and the native coverage gate passed. The browser client passed 630 unit tests. The hosted Chromium suite, all four interaction shards and the complete browser inventory check passed, including replay and recovery journeys. Static delivery verified the assets and both DEV and PROD Hosting artifacts.

After merging the compact coach changes, all 65 focused Java tests passed, including the browser schema bootstrap. The MariaDB persistence inventory passed 76 tests with zero skips. The compact-match contract also checks that spectators continue to receive snapshots while coaches receive changes.

## PR #747 conflict resolution and review fixes

The refresh preserved the bounded Game Log and chat caches from #675, including reuse of the pushed transcript tail. The catch-up journey still covers coach and spectator repairs. The review fixes preserve the watch capability through rate limiting, release viewers after invalid terminal repairs, and verify that an oversized or missing change sends one repair notice per capable spectator while legacy viewers receive a snapshot.

The browser type check and 635 unit tests passed. Chromium passed the live transcript catch-up, reconnect, and chat journeys. The 68 focused Java tests passed, including coach and spectator frame parity. Five-recipient publication measured 0.943 ms at p99 against the 5 ms target. The PR's required GitHub checks cover the full Java shards and the MariaDB persistence inventory.
