# Cross-build match comparison outcome

[Issue #787](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/787) ·
[Parent #550](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/550) ·
[Report and reproduction](engine-build-comparison.md) ·
[Strategy handoff #792](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/792)

## Decision for the map

Use the comparison for focused engine refactors alongside native tests.
Both builds matched in the controlled experiment. Default JVM identity
hashing exposed a repeatability defect in injury report ordering. Preserve
that failure until a separate change defines the ordering contract.
Do not treat these three matches as general equivalence or recovery evidence.

## Acceptance evidence

| Question | Result |
| --- | --- |
| Can a later build reproduce a full autonomous match? | [Yes under explicit controls](engine-build-comparison.md#controlled-results). Two fresh B runs per seed matched through full time with 3,152 records, 8,799 native outcomes and 100 keyframes across the corpus. |
| Can the comparison clear a storage refactor? | A matched B for each seed both autonomously and by resubmitting B's captured synthetic requests. The [predicted empty history difference](engine-build-comparison.md#predictions-before-running) was the sole storage allowance. |
| Can it locate an actual change? | [Inverting the coin result](engine-build-comparison.md#local-mutation-and-clean-control) changed the choosing team at revision 1, native command 5. Clean replay matched all 1,120 seed-43 records. |
| Can a normal repeat disagree? | [Yes at revision 548](engine-build-comparison.md#a-repeatability-defect-on-the-default-jvm). The report includes a two-modifier reproduction and identifies refactors that need stronger evidence. |
| What must move with the engine? | [Adapter and control requirements](engine-build-comparison.md#consequences-for-the-separation-decision) cover the package-private writer, reflection, clocks, dice and fixture differences. |

The implementation uses only local test and diagnostic code. No product
source, private match data, CI rollout, visible UI or public update history
changed. The [local map](game-engine-review-adr.md#scope-and-deliverables)
links the evidence. The dispatcher owns the PR links, resolution comment
and indexing the decision on #550 when #787 closes.

## Validation

* The four [diagnostic tests](../../tools/test/engine-comparison.test.mjs)
  and 18 validation tests passed. A null row and a trace ending after
  activation were separately rejected. The comparisons, default hash reproduction
  and mutation are documented in the report.
* The existing automated `Format4ParityTest` passed. The standalone
  `node tools/validation/format-4-parity.mjs` also passed all three games
  with 1,120, 929 and 972 records respectively. That script still seeds
  dice only after activation. Its seed-45 length illustrates why its
  output is insufficient as a cross-build reference.
* Browser unit tests (672), site checks and tests (13), the BB2025 source
  audit, Firebase environment checks and dev and prod Hosting assembly
  and artifact verification passed. The static gate accepted the local
  results and browser inventory. Windows blocked fixture hard links and
  parent metadata reads on the base too. Local-only fallbacks copied
  asset fixtures and used synchronous file copies on denied metadata
  reads. Asset checks passed including the 594 delivered assets.
* `npm run test:browser --prefix site` passed all 89 headless suites
  (13 hosted and 76 interaction), including live play, replay and
  recovery paths. The local browser coverage gate accepted all five
  reports. `git diff --check` passed.

### Checks against the base

* `mvn test` and the first `mvn clean install` hit the cold DNS/TLS
  deadline in `FirebaseOwnedTransportCandidateTest`. That test also timed
  out on the clean base at line 187. All 14 tests in that class passed
  on a focused rerun here. The separate state test run passed (271 tests,
  four skipped).
* The complete `mvn clean install` retry passed with two forks and
  `-Dsurefire.rerunFailingTestsCount=1` (1,212 tests, 13 skipped).
  One transient UDP/TCP bind failure in `FirebaseDnsCandidateTest` passed
  on retry and on the base. The worker used the local build helpers
  [described in the report](engine-build-comparison.md#reproduce-with-synthetic-inputs)
  and a localhost hosts file for loopback tests.
* The opt-in live viewer expiry check passed. The opt-in
  `PreviewCopyWorkloadTest` failed twice on each checkout. At line 36
  it calls `BogrukEngineFixture.recordedDecision`, which takes element
  zero of an empty array at line 152.
* The additional `npm test --prefix computer-player` run needed forced
  shutdown on Windows. Repeating with Node's `--test-force-exit` reported
  the same 80 passes and 16 failures here and on the clean base. Three
  cleanup cases encountered denied path metadata and 13 daemon cases
  encountered Windows process management restrictions.
* Ten database cases were not run because the worker lacks the isolated
  MariaDB test target and credentials. The private recovery artifact
  inspection was not run because no checkpoint was supplied. Real match
  data is outside this experiment.
