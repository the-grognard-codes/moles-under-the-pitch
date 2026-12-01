# Test-only format-4 match storage

Ticket 7a connects the compact engine snapshot to MariaDB through a package-private test activation path. The unpublished seed establishes format 4, generation 1, revision 0 and the first keyframe. Production activation still uses the existing recovery repository. [Issue #664](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/664) · [ADR 0014](../adr/0014-match-state-records-and-live-sync.md)

## Durability and recovery

The worker reserves capacity before running a decision. One InnoDB transaction replaces the snapshot, checksum, row summary, computer availability and terminal flag. A generation compare-and-swap guards that replacement. Gameplay adds the next record, its optional keyframe and a private receipt. A timed reaction adds a record without a receipt. A refused setup outside staging writes a receipt with its errors at the current revision. Save and resume advance the generation at the current gameplay revision. Staged placements survive ordinary refusals in the resident session. Confirmation commits the staged squares. A save proposal and its acceptance therefore have distinct status generations even when the board is identical.

The digest starts with 32 zero bytes. Each new digest is SHA-256 of the previous 32 digest bytes followed by the canonical UTF-8 record. Same-revision writes carry the digest forward. A separate checksum binds the match ID, generation, revision, digest and snapshot.

A cold retry looks up the receipt by match, private actor identity and request ID. Human requests use the authenticated account ID. Computer requests use a separate computer identity. The fingerprint distinguishes an exact retry from reuse with different content. The reply carries the stored outcome and accepted revision alongside current state. A cold restore checks the checksum and the indexed tail of up to 32 record revisions in one transaction. The engine reconstructs from the private snapshot.

After a lost acknowledgement the timer on the communication worker takes the match row lock, reads the committed state, and sends a repair through the existing publication path. A one-second lock timeout moves the pending probe behind the other matches with backoff. A corrupt snapshot retires its probe. The worker continues checking deadlines for the other resident matches. The losing candidate is discarded. The MariaDB tests also stop a child JVM immediately before commit and immediately after commit.

## Capacity

| Payload | Maximum per write |
| --- | ---: |
| Canonical record | 8 MiB |
| Canonical keyframe | 8 MiB |
| Private snapshot | 64 MiB |
| Private receipt, including identity and fingerprint | 64 KiB |

The shared reservation covers 83,951,616 bytes even at a keyframe revision. The receipt includes a 64-character SHA-256 fingerprint, a request ID of at most 100 ASCII characters and bounded setup errors. The existing recovery format admits up to 16 setup errors of 500 characters each. Even six-byte JSON escapes for all 8,000 characters fit the receipt budget. Save and resume retain their 256-request limit.

Format 4 caps a record at 4,096 native outcomes. The maintainer accepted this practical limit because a legal sequence of throw-ins can repeat indefinitely. A candidate that exceeds an encoder limit is discarded before acceptance. [Maintainer decision](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/664#issuecomment-7302154082)

## Running the database cases

Use JDK 21 and an empty, disposable InnoDB database on loopback named `ffb_compact_match_test` or `mutp_compact_match`. Configure the MariaDB server with `max_allowed_packet=128M` so a 64 MiB snapshot and its statement overhead fit. Use the same setting for ticket 7c deployment. Set `COMPACT_MATCH_TEST_JDBC_URL` to its MariaDB JDBC URL with an explicit port, and `COMPACT_MATCH_TEST_JDBC_PASSWORD` to the password for its test `root` user. The suite creates its test tables and removes them after each case.

```sh
mvn -pl ffb-server -am test -Dtest=CompactMatchStoreTest -Dsurefire.failIfNoSpecifiedTests=false
```

All 21 cases in the format-4 suite passed against MariaDB. The native shard manifest registers the opt-in suite. Database provisioning in CI belongs to [#578](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/578). Deployment migrations and operations tools belong to ticket 7c.

## Measurements

The seeded database workload measures 100 writes per window at revisions 51–150 and 221–320. Write timing starts before snapshot serialization and ends after durable commit. Ten samples in each window include the locked read, tail validation, checksum and native reconstruction. Worker samples include receipt lookup, a native decision, commit and local serialization of both coach views and a shared spectator view. Network and socket queue time are outside this measurement.

| Local measurement | Early | Late | ADR target |
| --- | ---: | ---: | ---: |
| Durable write p99 | 14.03 ms | 11.23 ms | ≤ 60 ms |
| Restore through native reconstruction p90 | 16.26 ms | 19.32 ms | ≤ 60 ms |
| Worker with local projection and serialization p99 | 37.75 ms | 44.65 ms | ≤ 100 ms |

Across the 320-decision workload, the largest stored record was 24,981 bytes and the largest keyframe was 13,706 bytes. The largest sampled snapshot was 105,923 bytes. These are observed BB2025 payloads. The reserved limits come from the encoders, independently of those samples.

The retained-move test injects an InnoDB failure when the legal move's record is inserted. It checks the original revision and missing receipt, retries through a fresh worker, and repeats the request once more. The cold retry took 48 ms. The revision advanced exactly once.

## Other validation

The seeded snapshot tests exercise the known rejection at pending Hail Mary Pass boundaries and compare restored continuations at the other revisions. Production pass-prompt recovery belongs to [#691](pass-prompt-recovery.md). The Java-to-browser parity harness matched all 3,152 revisions, 8,799 native outcomes and 100 keyframes across three further matches.

The full Java reactor passed with 1,391 tests passing and 21 opt-in cases skipped. The browser schema bootstrap also passed in a separate opt-in run. All 610 browser unit tests, 13 site tests, 98 computer-player tests and 32 asset-tooling tests passed. Browser and site builds, 594 synchronized assets, CI tooling, standalone game-service verification and both DEV and PROD Hosting artifact checks passed. The legacy SQL fixtures now use the acting coach's authorized action list. The browser bootstrap test checks the current schema marker, 11, and the same production table inventory.

Chromium was unavailable and its download failed DNS resolution, so Playwright interaction, hosted journeys and live browser checks could not run. PowerShell tooling and Windows Docker Desktop checks require their respective executables or platform. Live Firebase checks require DEV tokens. The workflow-security shell and container checks require `jq` and Docker, respectively.
