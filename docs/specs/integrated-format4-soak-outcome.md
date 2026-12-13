# Integrated format-4 soak outcome

[Issue #765](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/765)
adds the [workload and runbook](../operations/integrated-format4-soak.md) for
[#682](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/682).
See the [sanitized smoke report](../reviews/765-integrated-format4-smoke.md)
for per-half sample counts, distributions, comparisons and verdicts.

## Integrated evidence

The December 12 Windows Docker Desktop run used a dedicated marker-14
database, one 768 MiB JVM, two authenticated coaches and three authenticated
spectators. The source was the working branch on top of d74a6ea8e. The report
records the tested image and game bundle hashes. The measured interval was
900.383 seconds. Five matches finished and a sixth was in play at the cutoff.

- All five recipients advanced. Applied projections matched the authorized
  transcript checks. A spectator lost authorization during a transcript read
  and missed a delivery. Its browser reloaded, rejoined and applied the
  missing revision. The report excludes this decision from five-recipient
  latency. There was no remaining missing revision or detected drift.
- The authorized abandonment load returned MATCH_ABANDONED in the window.
  All 14 throttles were correlated currentMatches reads. The other browser
  failures comprised 146 stale previews or ranges, one range lookup returning
  NOT_FOUND and one transcript read requiring authentication. No failed
  request breached the two-second worker ceiling.
- Of 145 scheduled loads, 130 qualified and 15 were warm. Native restore
  p90 was 42.76 ms and 39.67 ms by half. The pooled p99 was 52.61 ms.
  The independent focused workload from #766 qualified 148 restores across
  two matches, split 72 and 76, with pooled native p99 of 19.67 ms. These
  workloads use different authentication and delivery paths.
- Durable decision writes, snapshot growth, cadence and both tail caps
  passed. Healthy worker and five-recipient delivery p99 missed in both
  halves. Keyframe-only, full-time and per-half restore groups were too
  small for a p99 verdict. The report reproduces from local evidence.
  An interrupted run produced a nonzero status and identified its incomplete
  window and missing recipient evidence.
- Baseline and final censuses retained 50 ranked rows after 12.3 and 22.3
  seconds of quiet respectively. A 56,337,037-byte final heap dump stayed
  local. No restarts, OOMs or quarantines were observed. The runner removed
  its disposable Compose project and left the existing review stack running.

## Scope and checks

Real gameplay exercised touchback and session recovery. Hit and Run was
covered separately in the browser fixture, including both moving and declining
and continuing play after decline. The harness leaves gameplay, rate limits
and performance targets unchanged. There was no deployment or migration of
a shared database.

The local host used Temurin 21.0.13+9 because the configured 21.0.11 directory
lacked the Java executable. The Docker workload used pinned 21.0.11+10.
Maven tests passed (1,191 passed, 12 skipped), followed by packaging with
mvn verify -DskipTests. All four browser interaction groups passed after
rerunning the group that timed out opening Debug in reroll-accounting-ui.
Browser unit tests (646), site unit tests (13), focused harness and restore
tests (15), validation tooling tests (28), asset and BB2025 checks, site
checks and DEV and PROD Hosting assembly and verification passed.
The hosted suite reproduced [#767](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/767)
at the restored chat pane height assertion in play-browser.test.mjs. The
remaining hosted files passed when run separately.

The sustained acceptance run, any restore p99 proposal and follow-up work on
observed budget misses belong to #682.
