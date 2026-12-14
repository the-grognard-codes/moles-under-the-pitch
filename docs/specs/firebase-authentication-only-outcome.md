# Firebase revocation at authentication

[Issue #772](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/772)
is part of [#651](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/651).
The [#682 soak](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/682#issuecomment-7681426637)
attributed 1,546 of 1,550 slow worker tasks to a Firebase call exceeding 100 ms.
[ADR 0005](../adr/0005-bounded-provider-revalidation.md) records the accepted
exposure and [ADR 0006](../adr/0006-single-engine-worker.md) sets the worker budget.

## Authorization

- Every connection and renewed bearer still goes through signature verification,
  revocation checking, the transport deadline and circuit breaker. Provider
  outages deny authentication. Existing sessions retain their original expiry.
- Incoming requests no longer acquire provider leases, open transport scopes
  or call Firebase. The local directory refreshes account status, identity
  ownership and scopes. Match access still enforces membership. Expiry is
  checked before and after local refresh. No bearer or Firebase user is cached.
- The old observer removed subscriptions but left principals usable for
  commands. Affected play and preparation connections now receive
  `AUTHENTICATION_REQUIRED` and close. Disablement and deletion apply to the
  entire verified identity. Only a revoked token prompts a `getUser` read
  within the same authentication deadline. Retire sessions authenticated
  before Firebase's valid-after time. If that read fails, the rejected token
  still establishes revocation through its own authentication time. Later
  sign-ins survive repeated stale attempts.
- Firebase-only revocation can take up to the remaining ID-token lifetime,
  typically at most an hour. Use local account or scope controls for immediate
  cutoff. Push authorization, client renewal (#773), membership, storage and
  the breaker policy are unchanged.
- The timing schema keeps its existing phase order. Gameplay reports zero
  `firebaseLookups` and `firebaseReuseHits`. The authentication lookup span remains.

## Repeatable measurement

Run `bash tools/diagnostics/storage-gate/run.sh --firebase-worker-latency`
with JDK 21, Maven and Docker. The opt-in measurement suite runs
`OperatingEnvelopeTest#firebaseAuthenticationOnlyWorkerLatency` outside required
CI. The script creates a temporary MariaDB instance and writes ignored evidence
under `.tools/storage-gate-*/`. The same selector can use an isolated loopback
`ffb_envelope_test` schema via `ENVELOPE_TEST_URL`, `ENVELOPE_TEST_PASSWORD`
and an absolute `STORAGE_GATE_OUTPUT` file.

Two coaches authenticate over real Browser V2 WebSockets against a Firebase SDK
double with 170 ms latency. After an idle interval and releasing the completed warmup from the 32 resident slots, 32
matches run through full time. Each cold load must restore an evicted match at
the same revision. The harness measures ingress execution separately from queue
wait, assigns decisions to the resulting half, and includes full-time work in
the healthy group. Each group needs at least 500 samples and p99 at most 100 ms.

## Validation on 2026-12-14

- After review, 143 focused tests and the integrated outage scenario passed.
  The repeat with 32 matches made zero gameplay provider calls. First
  and second half p99 were 38.39 and 37.68 ms for healthy requests (2,088 and
  1,945 samples), 42.56 and 43.00 ms for decisions (664 and 627), and 35.64
  and 35.05 ms for cold loads (696 and 627). Repeated stale authentication,
  cutoff lookup failure and fresh sign-in survival are covered separately.
- JDK 21.0.11 and Maven 3.9.9 packaged all modules. The full reactor reported
  1,201 tests, nine skips and three fixture class-loading errors in
  `V2RuntimeIntegrationTest` during overlapping Maven runs. A separate run
  bootstrapped a disposable MariaDB schema at marker 14 and passed all three
  integration cases with no skips, including rollback, uncertain commit,
  recovery and final publication.
- Authenticator tests passed, including 1,000 accepted V2 requests on
  one connected session with zero further SDK interactions, immediate rejection after
  account disablement, identity removal or scope loss, expiry during local refresh, outage and revoked renewal
  across play and preparation. Breaker, timing, transport and publication tests
  passed. One repeat of the loopback TLS test timed out and passed in isolation.
- The integrated envelope passed with three outage calls, one recovery probe,
  duplicate reconnect handling and matching restored public state. All nine
  JDBC bounds tests and both healthy-worker fixtures (SDK double and real DEV)
  passed. Those unpooled 15-peer stress cases measured action p99 of 264.7 and
  212.7 ms across the two runs, above the single-worker target.
- The live DEV JDBC budget case initially failed closed on cold provider timeout.
  With loopback TLS tests first in the same JVM it passed at unchanged limits.
  Authentication took 828 ms, local refresh 20 ms with zero provider lookups,
  and late lock failure 1,855 ms. The cold-start deadline remains sensitive to
  host load.
- Static delivery passed after the normal site build regenerated the jigsaw
  catalog with LF on Windows. Checked 594 assets, the BB2025 source audit,
  647 browser unit tests, 13 site tests, DEV and PROD Hosting artifacts, and
  45 validation and timing-tool tests. No deployment ran.
- Hosted Chromium passed 43 of 44 tests. The mobile restored-chat assertion at
  `site/test/play-browser.test.mjs:991` reproduced alone with frontend and test
  sources identical to main. [#767](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/767)
  tracks this layout defect. All 23 hosted tests after that failure ran separately.
- All 76 interaction suites passed across four shards, including live play,
  replay and recovery. The separate MariaDB authorization test passed for
  disabled accounts, revoked, reassigned and deleted identities, and removed scopes.

## Worker timing results

Temurin 21.0.11 on Linux shared loopback with a dedicated MariaDB 11.8.9
container. The JVM used G1 and a 768 MiB heap. The 32 measured matches produced
two sign-in calls in total and zero additional provider calls.

| Worker group | First half count | First half p99 | Second half count | Second half p99 |
| --- | ---: | ---: | ---: | ---: |
| Healthy | 2,082 | 40.37 ms | 1,975 | 40.41 ms |
| Decision | 662 | 44.66 ms | 637 | 47.61 ms |
| Cold load | 694 | 38.61 ms | 637 | 35.32 ms |

All six p99 values passed. Three measured decisions still took over 100 ms.
The slowest took 779 ms, including 748 ms in checkpointing. This change does
not address storage stalls.

A preliminary two-match Windows run with concurrent suites exceeded budget in
five groups. An eight-match Linux run during other tests measured decision p99
of 114.5 and 112.9 ms. With other suites stopped, eight matches measured
63.7 and 152.8 ms. The second half had only 162 decisions, so its second
slowest decision determined p99. Two checkpoints alone took 120 and 271 ms.
The final workload requires at least 500 samples per group to capture more
than one or two observations in the slowest percent. It retains all outliers
and the 100 ms threshold. An initial attempt at this size hit the 32-session
limit because the warmup remained resident. The harness now releases that
completed match before measurement.

## Remaining acceptance

After #772 and [#773](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/773)
merge, the maintainer runs the six-hour [#765](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/765)
soak on the designated host with DEV authentication and Compose. The SDK
double cannot establish real-provider operating performance or client renewal.
