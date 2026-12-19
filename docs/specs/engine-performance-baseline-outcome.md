# Engine performance baseline outcome

[Issue #793](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/793) · [PR #810](https://github.com/the-grognard-codes/moles-under-the-pitch/pull/810) · [Parent #550](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/550) · [Investigation map](game-engine-review-adr.md#scope-and-deliverables)

Use the [merge-base calibration procedure](engine-performance-baseline.md#reference-and-procedure)
for local checks of coach-offer construction. Keep ADR 0014 checks independent.
For #792, require separate evidence before drawing conclusions about step execution
or a port. This investigation adds no accepted budget, CI gate or runtime tuning.

## Evidence for the decision

| Question | Result |
| --- | --- |
| Can the check distinguish a slowdown from normal variation? | [Five clean gates and two offer perturbations](engine-performance-baseline.md#sensitivity) on `cbd1dcc4`. The first three medians gave a 10.8 ms limit. Both held-out controls passed and both slowed builds exceeded 15 ms. The stock gate passed both slowed builds. |
| What did the accepted checks show? | [Latency, memory and other-match reads](engine-performance-baseline.md#accepted-budgets-and-local-observations) include one early live delivery miss under investigation in [#813](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/813). [Two cold restore runs](engine-performance-baseline.md#cold-restore) passed in both halves. [Sustained evidence](engine-performance-baseline.md#sustained-evidence-and-limits) predates #797. No hosted capacity claim. |
| Which measurements remain descriptive? | [Creation and serialization](engine-performance-baseline.md#creation-and-serialization) use fixtures. [Full matches](engine-performance-baseline.md#full-matches) needed the training fix at `8ea7b847`. [Issue #812](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/812) tracks the different decision hashes for the 544 and 601 decision runs. |
| What should cover step refactors? | [Whole-worker medians](engine-performance-baseline.md#command-application-and-worker-time) also separated these runs but include storage. [Issue #811](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/811) tracks [portable format-4 replay](engine-performance-baseline.md#follow-up-for-550). Compare decisions, offers and records before timings and test an independent step slowdown. |

## Changes during review

The [training benchmark](../../computer-player/training/README.md#resource-controls)
shares a default 180 seconds between three pairs and reports skipped configurations,
budget exhaustion and harness failures. All six games must finish. Training Gobbo
confirms after one pick when allowed and skips optional positioning. This limits
training and evaluation coverage. Bogruk keeps selecting available participants.
The policies share the kick-off lookup, which is included in the comparison
driver's source digest. No live Gobbo or Java engine change.

## Review validation

The original [measurement report](engine-performance-baseline.md) records the
WSL2 evidence. The review rerun used Windows, Node 26, Chromium 151, Temurin 21
and Maven 3.9.9. The following checks apply to the review changes.

- All 25 focused training, kick-off and comparison tests passed. The missing
  classpath check returned 1 with three unavailable results. The documented
  command passed 13 synthetic cases including invalid captures and the exact
  threshold. Recalculation from the table gave 10.8 ms and 36.0 ms.
- Browser units (675), site units (13), site and BB2025 source checks, browser
  inventory and Firebase environment checks passed. Both Hosting assemblies
  and artifact checks passed with a temporary synchronous copy fallback for
  a Windows directory permission error.
- All 13 hosted suites and 76 interaction suites passed across the site
  command, shards and individual reruns. On the Ball passed on both revisions
  after a timeout. Cadence passed with its evidence directory inside the
  checkout. Coverage included live play, replay and recovery.
- The following failures also occurred on `cbd1dcc4`. Maven failed while
  closing JARs. With the emitted classes, ClassGraph could not resolve the
  working directory. All six training starts failed and the revised benchmark
  correctly exited 1. The computer-player suite passed 85/101 with the same
  16 cleanup and Windows process failures as on the base. The two tooling
  groups passed 72/76 and 93/96 with identical link and Git Bash failures.
  The local Static delivery check failed because the asset fixture could
  not create hard links. The sync check independently verified all 595 assets.
- During the Windows rerun, the A–G logs and original match traces were unavailable for retrospective
  session timings and first-divergence analysis. The worker had no local
  MariaDB tools or access to Docker or WSL for new storage and restore runs.

### WSL evidence recovered during follow-up

The revised screen passed on the five original clean captures and failed on
both offer slowdowns. The [session medians](engine-performance-baseline.md#command-application-and-worker-time)
also separate those runs. Step sensitivity remains untested. The original
[training summaries](engine-performance-baseline.md#full-matches) confirm
different decision hashes but cannot identify the first divergent action.

### Browser verification after review

[Interaction shard 4](https://github.com/the-grognard-codes/moles-under-the-pitch/actions/runs/50526900431/job/155904773226)
exited 1 on Ubuntu at `b33eca93`. The same shard passed in isolation on Windows, but
`npm run test:browser --prefix site` caught an intermittent failure in
`browser-client/test/dice-stream-checks.mjs:145`. Repeating the playback
check on `cbd1dcc4` reproduced it on the ninth run. The Ubuntu failure
could not be attributed to this assertion from the public evidence.

The Multiple Block check advanced 1,200 ms in one call. React could commit
the second roll at the end of that jump. The frame then contained POW,
SKULL and BOTH DOWN while the overlay still showed only the exiting POW.
The test now waits for that commit at 1,000 ms before advancing the 200 ms
exit timer. It checks the exact faces for both coaches and the spectator
at the same simulated time. Production timing is unchanged.

The corrected dice check passed 30 consecutive runs in Chromium 151 and
the full playback suite also passed in Chrome Headless Shell. After a
site rebuild, all 13 hosted suites and all 76 interaction suites across
four shards passed. The browser coverage gate confirmed zero skips.

### Benchmark failure reporting

The benchmark comparison used the classes emitted before the JDK failed
to close its JARs. On both revisions Mockito's dynamic attachment hit a
Windows pipe permission error and the run stalled past its budget. Loading
Mockito at JVM startup exposed the ClassGraph failure. With two failed
starts per configuration, the base exited 0 and the revised benchmark
exited 1 with three `failed` results. This verifies failure reporting only.
