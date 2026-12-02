# Format-4 chat rows

Format-4 chat uses one InnoDB row per message. Each row stores its index, the committed gameplay revision, the author and request ID, and the display data. The primary key supports page ranges and the tail lookup. The author and request ID form an independent unique key. Format 4 is still activated in tests. Production continues to use the format-2 recovery and transcript path pending the cutover. [Issue #667](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/667) · [Ticket 8](match-state-sync-tickets.md#8-chat-is-stored-as-rows) · [ADR 0014](../adr/0014-match-state-records-and-live-sync.md#identity-and-order)

A sender locks the same current-state row as gameplay and concession. Chat reads the revision and terminal flag under that lock. The chat tail supplies the next index and the 512-message limit. An exact retry returns the original message even after sealing or reaching the limit. Changed text for that author and request ID is refused, as is a new request after sealing. The one-second author rate limit and existing text limits apply. The first message sent as a spectator assigns a number that is reused after reconnect.

Pages read directly from the requested index and carry the total from the same committed read. Read and send check publication of the preparation through its scalar version. They need neither the prepared document nor the engine snapshot. The write leaves generation, revision, snapshot and history digest intact. A gameplay write can carry a conservative chat count from before its compare-and-swap. Coach and spectator joins and repairs read the current count from the chat rows. Publication reuses the watermark across authorized recipients. Browser decoding accepts the watermark, with cache and catch-up changes scheduled for ticket 16.

## Running the MariaDB cases

Use the [disposable MariaDB setup for format-4 storage](compact-match-storage-outcome.md#running-the-database-cases) and run the same opt-in test class until [#578](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/578) provisions MariaDB in CI.

```sh
mvn -pl ffb-server -am test -Dtest=CompactMatchStoreTest -Dsurefire.failIfNoSpecifiedTests=false
```

The cases put two real connections in competition in both commit orders against gameplay and against the terminal write for a concession. They also cover retry after sealing and after an unknown acknowledgement, page reads while a send is uncommitted, coach and spectator sends, the rate and length limits, spectator reconnect, reading message 512 after eviction, and the watermarks carried by a join and by a repair.

MariaDB 10.11 used the primary index for both parts of a page starting at index 500 in a 512-message match. The range read consumed 12 rows and the tail lookup consumed one row.

A local worker run on MariaDB 10.11 measured 200 coach sends and 200 spectator sends after 40 warmup sends. The p99 was 40.47 ms for coaches and 43.54 ms for spectators. Each send included incoming database authorization, the chat transaction, reply serialization and a single local publication authorization batch for 15 recipients. The run used synthetic identities and in-process connections.

## Validation

All 28 compact-store cases passed on MariaDB 10.11. The Java reactor and the focused Maven rerun after updating the legacy fixture covered all 210 registered native suites, with 1,404 passing cases and 15 opt-in skips. The browser unit suite passed all 612 tests, and the hosted Playwright suites passed all 40 tests. The separate chat and chat-speaker Playwright journeys passed. Browser asset verification, browser and site builds, DEV and PROD Hosting artifact verification, and all 29 standalone game-service tests passed.

The legacy V2 integration fixture now runs against schema 11. It verifies that chat survives a restart and that the durable terminal checkpoint publishes full time when the result write loses its acknowledgement. An exact retry preserves the checkpoint and produces no extra completion write or terminal frame.

Chromium from the package proxy was used for Playwright because the pinned browser download was unavailable. The broader interaction run passed 72 of 76 harnesses after retrying two with an offline font fallback. Reroll choices, reroll accounting, Roundup 6 presentation, and movement alignment also failed on the supplied base with the fallback browser.

PowerShell bootstrap and shard tooling could not run because PowerShell was unavailable. The Docker-pinned workflow lint and the Windows Docker Desktop test require platforms absent from the worker. Local workflow lint ran with the available actionlint version. Live Firebase checks require DEV credentials and network access.
