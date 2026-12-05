# Full time on compact storage

A compact match now commits its final snapshot, record, receipt (for a coach decision), and completed preparation in one InnoDB transaction. The preparation advances from version 3 to version 4 and carries the match ID, final revision, score, record count, terminal record time, and sealed digest. The writer checks the prior storage generation and refuses further writes to the terminal row. All records remain available for replay. [Issue #670](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/670) · [Ticket 10](match-state-sync-tickets.md#10-full-time-finishes-a-match-without-building-it) · [ADR 0014](../adr/0014-match-state-records-and-live-sync.md#full-time-concession-expiry-and-abandonment)

After an unknown acknowledgement, the timer acquires the original writer's row lock before deciding which state to publish. A lock timeout leaves the probe pending. A retained concession can use the validated format-4 public view and frozen team identities when the native snapshot version is incompatible. Its terminal marker keeps that native continuation out of subsequent restores.

Compact admission locks the schema marker, samples the playable count against the same nondecreasing process clock used for expiry, and reserves a slot for each unresolved write. An unobserved expiry releases its slot at the indexed deadline. A clock rollback before restart can put the server over capacity. Stored matches remain writable, and admission resumes when the count falls below 1,024. Mixed admission counts legacy matches with a missing generation-matched summary conservatively. Production continues activating matches on the legacy store until cutover.

## Verifying a sealed history

The chain starts with 32 zero bytes. Each step hashes the preceding 32 digest bytes followed immediately by the exact canonical UTF-8 bytes in `compact_record.record_json`, in ascending revision order starting at zero. The preparation stores the final digest as lowercase hexadecimal. Chat and keyframes are outside the chain.

The offline audit reads the sealed preparation and streams the records in a repeatable-read transaction. Starting from an empty view, it applies each patch and compares every expected keyframe, including revision zero, with the regenerated canonical bytes. It also checks the final score, count, time and digest. Unpack the server distribution and run the command from the directory containing the server jar and its dependency libraries, using a read-only database user. Set `MUTP_AUDIT_DB_PASSWORD` in the environment.

```sh
java -cp 'FantasyFootballServer.jar:lib/*' \
  com.fumbbl.ffb.server.match.CompactHistoryAudit "$JDBC_URL" "$DB_USER" "$MATCH_ID"
```

## Reproducing the storage and timing cases

Use a disposable loopback MariaDB database named `mutp_compact_match` or `ffb_compact_match_test`. Set `COMPACT_MATCH_TEST_JDBC_URL` with the explicit port and `COMPACT_MATCH_TEST_JDBC_PASSWORD` for its root account. The suite requires an empty schema, creates the tables and removes them after each case. Use `max_allowed_packet=128M`. CI database provisioning is tracked in [#578](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/578).

```sh
mvn -pl ffb-server -am test -Dtest=CompactMatchStoreTest -Dsurefire.failIfNoSpecifiedTests=false
```

At revision zero the workload concedes. At revision 272 it plays the final decision of a regular match. Each cohort uses 20 warmups and 100 measured finishes on a resident engine. The test resets the database outside each sample. It times browser ingress through reply and publication on the communication worker, with real MariaDB storage, synthetic identities, in-process recipients, and a mocked authorization directory. One run measured p99 of 60.27 ms early and 60.36 ms late against the 100 ms target.

The MariaDB cases exercise pre-commit refusal, conflicting decisions, a writer that holds the row after a lost acknowledgement, child JVM death before and after commit, the reaction timer, and administrative closure. At capacity they cover full time, recorded abandonment, untouched expiry, a pending renewal and clock rollback. The legacy checkpoint suite retains its deferred-completion and size-limit cases.

## Validation in the worker

The full Maven reactor passed `mvn clean install` with the worker-provided databases. All 48 compact MariaDB tests passed. In the database-enabled Maven run on a fresh test schema, the 100-sample worker benchmark measured p99 of 27.77 ms early and 31.67 ms late. All four Java 21 shards passed the native coverage gate. Baseline, local review tools, the game-session build, static delivery (including browser unit tests), and all 44 hosted browser tests across 13 suites passed.

All four browser interaction shards failed on the change and on the base commit. Shards 1 and 2 lost Chromium targets. The affected skill-prompt and reroll-accounting suites passed when rerun individually on both checkouts. Shard 3 initially failed its idle-drag assertion, and the standalone movement-alignment suite lost its target on both checkouts. Shard 4 reproduced the same Playwright error in the preparation-lifecycle suite on both checkouts. The complete browser coverage gate reports the failed interaction dependency.
