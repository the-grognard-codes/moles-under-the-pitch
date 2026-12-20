# Recorded engine replay outcome

[Issue #811](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/811) ·
[Engine separation #550](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/550) ·
[Performance baseline #793](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/793) ·
[Contract and commands](engine-recorded-replay.md) ·
[Sanitized trial data](engine-recorded-replay-results.json)

## Decision

Use this check locally for behavioral comparisons and to locate large
changes in native step or offer costs. Both 3 ms probes separated from
clean controls in the phase they changed. **Total match times overlapped
the range of clean controls for the step experiment.** No new threshold.
Keep the [storage workload and ADR checks](engine-performance-baseline.md)
for live delivery.

## Behavioral evidence

The [corpus](../../tools/fixtures/engine-replay-v1/) has SHA-256
`e925b72230a5d144eda98817eed6c041b4c4a2086e3e96f1f1a1b0a01d5a7453`.
It uses only generated Orc and Human teams. Capture verified all individual
faces and public records against the existing seeded host. The standalone
reader checked offers for both roles and independently reconstructed the
public match using the browser reducer, without a JVM.

* 932 coach requests, 929 records including activation, 2,640 native
  outcomes, 30 keyframes, 284 random requests and 397 raw results.
  Event 76 exercises a two-die block. There were 13 rerolled pools and
  eight responses to pending reactions, including Taunt.
* At revision 664, events 665–668 pick four players for Charge, producing
  stage sequences 1–4. Event 669 confirms the selection, commits one
  revision and returns to stage zero. The staged edits leave no records.
* After revision 465, restore from the newly written private checkpoint
  with event cursor 466 and draw cursor 155 reproduced both offers and
  the spectator state immediately, then matched the remaining 467 events
  and 129 draws through a 0–1 result in half two. Every timed run checked
  the same response stream as uninterrupted replay. Changing only the
  manifest seed to 1234567 also passed.
* [Mutation tests](../../tools/test/engine-replay.test.mjs) reached the
  real adapter. An alternative legal coin choice failed at event 1,
  `output.accepted.optionId`. An altered prompt failed at event 0,
  `output.offers.away.prompt.options[0]`, a changed timestamp at event 1,
  `output.record.at`, and a changed keyframe at event 0. Changing
  fan-factor purpose to another d3 failed before the first face was supplied.
  Changing its value from 2 to 1 failed against the independent result
  witness. Invalid faces, a changed pool size, removal, append and reorder
  failed at draws 0, 2, 2, 3 and 0 respectively. None emitted timings.
  Header versions, ruleset, catalog, stage order and digest corruption
  were rejected independently.

## Sensitivity experiment, 19 December 2026

Windows 11 build 26300, Ryzen 7 5700X, 16 logical processors, 31.93 GiB
visible, Temurin 21.0.11+10-LTS, Maven 3.9.9, Node 26.12.1, Byte Buddy
1.17.7. Base `35436db8f5d8df615a3b7186d47a7d0bca97dc9f` plus this
test-only adapter. The dispatcher assigns the implementation revision.
Used the [documented local path helper](engine-build-comparison.md#windows-worker-setup)
on this restricted worker. No remote services. Maven and headless browser
validation shared the worker, with varying load across batches.

Use the [setup and replay commands](engine-recorded-replay.md#run-from-the-repository-root).
For each batch start a fresh JVM with the runner defaults (1 GiB maximum
heap, one active processor, UTC, en-US). Use zero additional warm-ups
after the two required full correctness passes, then run the requested
number of trials. Run clean (3), step (2), offer (2), clean again (2)
in order. Wall times including JVM startup and correctness passes were
113.0, 114.2, 156.8 and 123.9 s respectively. The independent reader ran
before Java measurement. The [full distributions](engine-recorded-replay-results.json)
include counts, totals, p50, p95, p99 and maxima in nanoseconds.

For the two perturbations compile **separate temporary copies** of the
original class with the following code inserted once. For step, put it
immediately before `stepExecutor.handleCommand(pReceivedCommand)` in
`GameState.handleCommand`. For offer, put it before the
`new SetupStateReply().create` statement inside the five-argument
`SetupSession.reply`. Use neither copy for either clean batch.

```java
long probeStart = System.nanoTime();
while (System.nanoTime() - probeStart < 3_000_000L) Thread.onSpinWait();
```

For example, from the root under PowerShell, after preparing the test
classpath and editing a local copy in `.tools/step/GameState.java` or
`.tools/offer/SetupSession.java`, use the commands below. Set
`$case` to `clean`, `step`, `offer` or `control`. This worker copied
the three compiled output directories into ignored storage before
measurement so a concurrent Maven clean could not change them.

```powershell
$sep = [IO.Path]::PathSeparator
$deps = (Get-Content ffb-server/target/comparison-dependencies.txt -Raw).Trim()
$agent = $deps.Split($sep) | Where-Object { $_ -like '*byte-buddy-agent-*.jar' }
$cp = 'ffb-server/target/test-classes','ffb-server/target/classes','ffb-common/target/classes',$deps -join $sep
if ($case -in 'step','offer') {
    $src = if ($case -eq 'step') { 'GameState.java' } else { 'SetupSession.java' }
    javac -proc:none --release 21 -encoding UTF-8 -cp $cp -d ".tools/$case" ".tools/$case/$src"
    if ($LASTEXITCODE) { throw 'Probe compilation failed' }
    $cp = ".tools/$case" + $sep + $cp
}
$count = if ($case -eq 'clean') { 3 } else { 2 }
node tools/validation/engine-replay.mjs read
if ($LASTEXITCODE) { throw 'Invalid corpus' }
java "-javaagent:$agent" -Xmx1024m '-XX:ActiveProcessorCount=1' '-Duser.timezone=UTC' `
    '-Duser.language=en' '-Duser.country=US' -cp $cp com.fumbbl.ffb.server.match.RecordedMatch `
    replay tools/fixtures/engine-replay-v1 0 $count
```

Each trial covers one match. Columns after matches/s are medians in ms.
The parenthesized numbers give samples per match. Each match also has
one activation, included in elapsed time.

| Run | Engine s | Matches/s | Step (1125) | Offer (2800) | Decision (932) | Encode (929) | Decode (929) | Write (929) | Restore (1) |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| Clean 1 | 17.969 | 0.05565 | 1.831 | 0.475 | 0.636 | 0.247 | 0.096 | 1.334 | 10.080 |
| Clean 2 | 17.516 | 0.05709 | 1.742 | 0.458 | 0.632 | 0.240 | 0.096 | 1.336 | 9.268 |
| Clean 3 | 16.678 | 0.05996 | 1.772 | 0.448 | 0.600 | 0.218 | 0.086 | 1.283 | 6.502 |
| Step 1 | 24.126 | 0.04145 | 5.024 | 0.524 | 0.737 | 0.307 | 0.110 | 1.475 | 7.000 |
| Step 2 | 23.686 | 0.04222 | 5.035 | 0.501 | 0.718 | 0.287 | 0.107 | 1.452 | 13.695 |
| Offer 1 | 40.596 | 0.02463 | 2.799 | 3.844 | 1.112 | 0.407 | 0.165 | 2.141 | 10.744 |
| Offer 2 | 32.197 | 0.03106 | 2.396 | 3.636 | 0.884 | 0.318 | 0.128 | 1.799 | 9.542 |
| Control 1 | 26.900 | 0.03717 | 2.309 | 0.554 | 0.894 | 0.389 | 0.142 | 1.857 | 12.735 |
| Control 2 | 27.741 | 0.03605 | 2.523 | 0.602 | 0.930 | 0.395 | 0.141 | 1.995 | 10.914 |

Across all five clean trials, the largest step median was 2.523 ms and
the smallest slowed step median was 5.024 ms. The corresponding offer
medians were 0.602 and 3.636 ms. However the later clean matches took
longer than either step perturbation. Their 16.678–27.741 s combined
clean range, a single restore per trial and only two trials per change
leave small effects and tail sensitivity unresolved. Offer samples mix
waiting coaches with active choices. Compare these distributions only
within this workload. The 10.8 ms storage screen uses a different population.

## Limits

One synthetic match exercises a specific exhibition profile. A successful
run leaves other rosters, random sites, optional choices and timeout paths
unproven. The reader validates consistency and format. Rule equivalence
requires an engine adapter. The current Java mapping uses named rule
callers and Byte Buddy, so refactoring a caller can require an adapter
update. This experiment has no second engine, policy throughput, persistence,
worker admission, network or hosted capacity evidence. No changes to live
dice, training randomness, recovery formats, UI or performance budgets.

## Validation

* Capture, independent reading and offline replay passed. The schema
  tests also rejected a non-integer checkpoint event, an inconsistent
  draw cursor and a changed decision receipt. The documented block
  example matches the input stream at event 76. The Node run with
  `FFB_REPLAY_INTEGRATION=1` passed all 43 tests across
  `engine-replay.test.mjs`, `engine-comparison.test.mjs` and
  `validation.test.mjs` in `tools/test`.
* `mvn test` and `mvn clean install` each finished with 1,211 tests
  passing and 13 opt-in skips. Both covered the seeded host, live and
  recovery dice, format-4 parity and recorded pool tests. All four
  native shard inventories validated against the test reports. The
  shard validator passed its 21 fixture checks. The BB2025 source
  audit also passed.
* Browser unit tests (675), site checks and tests (13), and the site
  browser run (13 hosted and 76 interaction suites) passed. The separate
  Chromium viewer expiry test passed. Static and browser coverage,
  Firebase configuration and both dev and prod Hosting assembly and
  artifact verification passed.
* The worker denied hard links during asset validation on both the
  base and this change. A local Node preload used copies for denied
  links and synchronous copies when asynchronous copies were denied.
  All 595 assets passed. No change to delivery scripts.
* The separately enabled `PreviewCopyWorkloadTest` failed on both
  revisions. At line 36 the synthetic policy requests the first element
  of an empty action list in `BogrukEngineFixture.recordedDecision`
  (line 152). The recorded match does not depend on that workload.
* MariaDB contract tests had no isolated databases or credentials.
  Private recovery inspection had no retained artifact. Neither ran.
