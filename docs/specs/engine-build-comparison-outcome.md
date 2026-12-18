# Cross-build match comparison outcome

[Issue #787](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/787) ·
[Parent #550](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/550) ·
[Report and reproduction](engine-build-comparison.md) ·
[Strategy handoff #792](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/792)

## Decision for the map

Use the comparison for focused engine refactors alongside native tests.
Both builds matched on the Windows worker in the controlled experiment.
Default JVM identity hashing exposed a [repeatability defect in injury
report ordering](#modifier-order-in-injury-reports).
Preserve that failure until a separate change defines the ordering contract.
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
source, private match data, visible UI or public update history changed.
Only the diagnostic unit tests run in CI. The [local map](game-engine-review-adr.md#scope-and-deliverables)
links the evidence. The dispatcher owns the PR links, resolution comment
and indexing the decision on #550 when #787 closes.

## Modifier order in injury reports

**Open defect for [#550](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/550)
and the [#792](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/792) handoff.**
The dispatcher should open a separate issue for the BB2025 rules and
match-record maintainers and link it here and on the map. No issue number
has been assigned in this checkout.

With identical inputs, the [default-runtime comparison](engine-build-comparison.md#a-repeatability-defect-on-the-default-jvm)
can reverse Mighty Blow and Thick Skull at command 1511. The affected
arrays are visible to match-log consumers. Armour and casualty modifiers
share the ordering hazard, including a second set in `ReportInjury` for
casualties. Only the injury reversal was observed in the three matches.

Run the opt-in [reproduction](../../ffb-server/src/test/java/com/fumbbl/ffb/server/match/ReportModifierOrderMeasurementTest.java)
with `./tools/target-build.ps1 test -Module ffb-server -Test ReportModifierOrderMeasurementTest`.
It serializes 100 identical inputs, checks membership and prints order
counts. On the Windows worker both orders appeared in every array.
The first supplied modifier appeared first 59 times for injury, 59 for
armour and 57 for casualty in the focused run. Exact counts can vary.

The follow-up should define an order for each array and enforce it when
creating new reports. Preserve historical records and verify replay and
recovery compatibility. Turn the measurement into order assertions and
rerun seed 43 in separate stock JVMs through revision 548 and full time.
Keep the comparison sensitive to order changes.

## Validation on 2026-12-18

* The [fresh exports](engine-build-comparison.md#controlled-results)
  reproduced all three published hashes in 12 full runs. The coin
  mutation failed at the expected field and clean replay matched.
* The five [diagnostic tests](../../tools/test/engine-comparison.test.mjs)
  passed without an npm install. They also passed with all 18 validation
  tests. Separate negative checks rejected a null row, a trace ending
  after activation and changes to the overlay hash, driver hash,
  Java version and identity hash mode.
* Running A without its revision exception stopped at the missing
  `CompactSessionFixture` caller. The B host returned `HARNESS_FAILURE`
  with both original IDs and the missing field name for requests
  without `clockMs` or a creation seed. `EngineComparisonTest` passed.
* The existing automated `Format4ParityTest` passed. The standalone
  `node tools/validation/format-4-parity.mjs` also passed all three games
  on B with 1,120, 929 and 1,103 records respectively. That script still
  seeds dice only after activation. The earlier investigation saw just
  972 records for seed 45.
* All 25 tooling checks, 21 native shard fixture checks, three persistence
  gate unit tests and 29 game-service tests passed.
* `mvn clean install` and the full `mvn test` rerun each passed with
  1,201 passing tests and 13 skips across the reactor. Both used two
  forks. The clean install also set `-Dsurefire.rerunFailingTestsCount=1`.
  No tests needed that retry during the clean install.
* All four native Maven verification shards passed in project-local
  exports. The coverage validator accepted 189 suites, 1,195 tests
  and 13 allowed skips. Shard 1 was rerun after a transient DNS bind
  failure. Shard 3 was rerun with the omitted `browser-client/examples`
  directory restored to the test export. Both reruns produced clean
  Surefire counts.
* Browser unit tests (672), site checks and tests (13), the BB2025 source
  audit, Firebase environment checks and dev and prod Hosting assembly
  and artifact verification passed. The static gate accepted the local
  results and browser inventory. Windows blocked fixture hard links and
  parent metadata reads on the base too. Local-only fallbacks copied
  asset fixtures and used synchronous file copies on denied metadata
  reads. Asset checks passed including the 594 delivered assets.
* All 89 headless suites passed across `npm run test:browser --prefix site`
  and a rerun of interaction shard 4. The 13 hosted and 76 interaction
  suites covered live play, replay and recovery. The local browser and
  static coverage gates accepted all five reports. `git diff --check`
  passed. The account-menu scroll assertion passed on retry and on the
  base. The cadence test initially tried to write outside the checkout.
  I reran the last shard from the root with its evidence path set locally.

  ```powershell
  $env:CADENCE_EVIDENCE = "$PWD/.tools/cadence-evidence"
  node tools/validation/browser-suites.mjs --family interaction --shard 4
  ```

### Checks against the base

The base was [120fe64ee](https://github.com/the-grognard-codes/moles-under-the-pitch/tree/120fe64ee356ace81082bc419e62c85a6b3cce55),
the main parent of the reviewed merge.

* On both revisions the first `mvn test` hit the cold request budget and child
  DNS timeout in `FirebaseTransportFeasibilityTest`. The worker had
  applied a loopback hosts file to all JVMs, including the child that
  tests its own resolver. On the base a cold DNS/TLS request in
  `FirebaseOwnedTransportCandidateTest` also exceeded its deadline.
  With the hosts file scoped to Surefire forks, all 29 tests across
  these two classes and `FirebaseDnsCandidateTest` passed on both
  revisions. One separate native shard run failed to reserve a shared
  UDP/TCP endpoint. That test passed on retry.
* Both builds needed the [Windows path helper](engine-build-comparison.md#windows-worker-setup)
  for javac. The worker supplied the Byte Buddy agent at JVM startup
  to avoid a stalled Mockito attachment.
* The opt-in live viewer expiry check passed. The opt-in
  `PreviewCopyWorkloadTest` failed on each checkout. At line 36
  it calls `BogrukEngineFixture.recordedDecision`, which takes element
  zero of an empty array at line 152.
* The computer-player suite with Node's `--test-force-exit` reported
  the same 80 passes and 16 failures here and on the clean base. Three
  cleanup cases encountered denied path metadata and 13 daemon cases
  encountered Windows process management restrictions.
* The two local review CI commands passed 72 of 76 and 93 of 96 tests.
  All seven failures reproduced on the base. Four game-service shell
  tests and one shallow Git test needed a functioning Bash environment.
  Two CLI tests could not create the required symbolic and hard links.

### Unavailable checks

* The ten database cases, additional persistence contracts and the
  combined native gate need an isolated MariaDB target and credentials.
  This worker had neither, and its Docker service was inaccessible.
* The private recovery artifact inspection needs a retained checkpoint.
  None was supplied. Real match data is outside this experiment.
* The game-service shell syntax checks and Firebase workload identity
  tests could not start Bash on either revision. Windows denied WSL
  and Git Bash startup. Workflow lint needs Docker or actionlint, and
  the secret scan needs the GitHub action or Gitleaks. Those tools
  were unavailable here.
