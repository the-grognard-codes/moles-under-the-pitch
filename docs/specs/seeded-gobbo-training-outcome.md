# Seed 42 diverged during match creation

The training harness maintainers own [#812](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/812)
under [#550](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/550).
This follows [#793](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/793)
and the [#810 review](https://github.com/the-grognard-codes/moles-under-the-pitch/pull/810#discussion_r4989712793).

**Finding.** The simulated fixture seeded play too late. One Human vs Orc
match running alone reproduced both historical decision hashes. Changing
only the second weather die made the engine check for fainting at half-time,
shifted the subsequent play rolls and changed the offers to Gobbo.
The [original WSL summaries](engine-performance-baseline.md#full-matches)
cannot establish which dice those particular games rolled.

## Reproduction

From the root, use Node 26, JDK 21 and Maven. Build once with
`./computer-player/training/prepare.ps1` or
`sh computer-player/training/prepare.sh` with `JAVA_HOME` set.
Use a single build for each comparison. No credentials, live service,
training model or private game data are needed.

The focused checks cover the fixture, comparison, format-4 parity and
training runner. All six Java tests and 27 Node tests passed locally.

```sh
mvn -pl ffb-server -am "-Dtest=TrainingEngineHostTest,EngineComparisonTest,Format4ParityTest" "-Dsurefire.failIfNoSpecifiedTests=false" test
node --test tools/test/engine-comparison.test.mjs computer-player/test/training-determinism.test.mjs computer-player/test/training.test.mjs
```

Run the matrix on the prepared build. Each trial has its own budget.

```sh
node tools/validation/training-determinism.mjs matrix --trace off --repeat 2
node tools/validation/training-determinism.mjs matrix
node tools/validation/training-determinism.mjs controls
node tools/validation/training-determinism.mjs solo
node tools/validation/training-determinism.mjs load
```

The following commands exercise failures. The first restores fresh randomness
at activation and normally exits 1 even when the final hashes agree. Both
weather commands should exit 1 after two completed games. They change only
the seed used to generate the opening rolls. Play and Gobbo still use 42.

```sh
node tools/validation/training-determinism.mjs matrix --opening legacy
node tools/validation/training-determinism.mjs weather
node tools/validation/training-determinism.mjs weather --trace off
```

Use `node tools/validation/training-determinism.mjs compare DIR_A DIR_B`
on two printed directories containing the same jobs. The first mismatch
names the match, previous common revision/stage and digest (or job submission),
event index and field. Jobs are matched by ID with seed, seat order, coaches,
parameter hashes, build and caps checked separately from scheduling.
Different opening overrides (including `legacy`) are input differences.
Only the `weather` suite deliberately compares across opening overrides.
The build check includes the revision, dirty flag and
`config.investigation.buildHash`. This SHA-256 fingerprint covers classpath
entries in order, including compiled engine classes, resources and dependency
JARs, plus training and coach modules and browser protocol TypeScript sources.
Dirty runs from before this field was recorded need recapturing.
Untraced comparisons check the decision hash, length, score, turns,
casualties and result. Incomplete games fail either comparison.

### What the trace compares

Each match has its own checksummed `events-match-N` gzip shards. Read them
in index order with `readEvents` in the validation script. Truncation, dropped
rows, missing decisions and a missing full-time state fail the check.
Each event pairs one create, load or apply command with its reply. Read an
apply against the preceding offer. Events preserve revision and stage
sequence, actor and caller, prompt, ordered action IDs, actual policy draws
with seed, key, action count and setup variant, request, response code,
weather, score and ordered dice requests with values. A draw list can be
empty. The observer never requests another draw.

If the host closes a failed fixture, its reply has no roll buffer. The
event records `rolls: null` and keeps the host code and exception. Successful
traces still require an array on every reply. The result's `engineMs` times
the command round trip. The observer's `traceMs` covers event construction
and shard writes during play and is excluded from that game's timeout.
Elapsed duration and the trial deadline still include tracing. Host-side
probes and contention on a shared worker can still affect latency.

The digest covers the returned projection including movement and reaction
offers, sorting object keys and preserving array order. It is a view digest,
so two identical views can still hide different engine state. Timer owner,
reserves, allowances and expiry are compared separately. Raw reaction times,
turn elapsed time and the optional control clock are retained under `time`
for inspection. Absolute timestamps, process request IDs, heap and elapsed
run times are excluded from equality. This uses the first-field comparison
from [#787](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/787)
and [#801](https://github.com/the-grognard-codes/moles-under-the-pitch/pull/801).

## Evidence from 19 December 2026

The Windows x64 worker had 16 logical processors, 32,692 MiB RAM, Node
26.12.1, Temurin 21.0.11+10 and Maven 3.9.9. The base was
`35436db8f5d8df615a3b7186d47a7d0bca97dc9f`. The runner's host hashes
began `8683bec1288c` on the base and `29318cdc2481` with this patch.
These fingerprint the host and fixture classes only. The checkout was
marked dirty. The historical object `8ea7b847c65aa013c113d9189924d932027f80af`
was absent and the worker denied WSL access. The WSL row below is archival.

The restricted Windows filesystem required local build adaptations for
classpath resolution. The worker compiled for source and target 21 on
JDK 21, started the Mockito agent up front and retained absolute accessible
classpath paths when ClassGraph could not resolve an ancestor. Runs used
fixed compiled inputs. Aborted host setup and a classpath interrupted by a
rebuild were repeated before counting playable trials.

### Verification after review

I exported the engine, coach, protocol and validation sources directly from
PR head `6a40a6dad207fea89731e5f56be6b4e6c3b6ffc2` with `git archive` and
built that export with `prepare.ps1` on the Windows worker. The runner's
dirty flag reflects the enclosing checkout. The exported sources were
unchanged. WSL denied access, so this run cannot verify the reference
Linux environment or the historical weather.

Both the export and the review fixes used the pinned JDK's release 21
compiler, Maven 3.9.9 and Node 26.12.1. A local Java agent used normalized
absolute paths for compiler, ZIP and ClassGraph lookups because Windows
denied ancestor resolution. Mockito and Byte Buddy loaded at startup.
Node preserved symlink paths. No source edits were needed for these
adaptations. The full input fingerprints were
`9549b4b89579dcdbc6c24793f7d238adba67f7c76f83bbea953cec480cb73894`
for the exported head (calculated afterwards using the same algorithm) and
`c2182836d5d59e84adf3e5bba7895c44dda126cb1a4bbcbc204233ec4b8181cb`
for the fixes in this checkout.

On the export, the traced matrix and isolation controls agreed by seat
(0/12 failed games, 601/710 decisions). The two weather games completed
0–0 and the comparison exited 1 at `event[0].rolls[3].value` (3 versus 1),
with 601 and 544 decisions. The decision hashes matched the table below.

With the fixes, two ordinary pairs and one traced pair per configuration
again gave 601/710 (0/18 failed games). All six isolation games agreed by
seat. The scripted load control gave 601 both times (14.2 and 15.9 s).
Both weather comparisons detected the 601/544 split, with tracing on and
off. Using `compare` on the same traced weather directories flagged
`match-0.input.opening` before comparing events. All 30 games finished
0–0 with 8/8 turns. The 16 traced games also matched the exported head's
normalized events for their seat and opening. The observer took 269–357 ms
per traced matrix game on this busy worker. That measures the Node observer
during play, excluding the final flush and the Java probe.

One additional `matrix --opening legacy` run reproduced the original WSL
counts **and hashes** across all three configurations, with fresh opening
randomness (0/6 failed games, all 0–0). In configuration order, the
Human-home openings were `2211` (SWELTERING_HEAT, 544), `1321` (VERY_SUNNY,
601) and `2141` (NICE, 601). The reversed games opened `3342`, `1352` and
`2143` (all NICE, 710). The first differences from 1/1/1 came on fan
rolls 0 and 1 respectively for Human home. All 583 normalized events of
the 544-decision game matched the opening-666 heat control, including the
five extra rolls at event 300. The random openings will vary on rerun.
This reproduces the pattern without establishing the original WSL rolls.

I also passed `-Dffb.training.opening=bad` to the fixed test host for two
solo starts, one traced and one untraced. Both failed at create with
`HARNESS_FAILURE` and the original `NumberFormatException`. The traced
event, diagnostic tail and comparison output retained the exception. Sending
a null request on the first apply in a third run also preserved the host's
`UnsupportedOperationException`, including the failed decision's policy
draws in the trace. These intentional failures are separate from the
playable trials.

### Original samples

All local jobs used the BB2025 catalog, Gobbo on both seats, default
parameters (hash prefix `11323d74610c`), no recklessness or trajectories,
seed 42, 4,000 decisions, 180 s per game, 30 s per command and 120 s per
trial. Each JVM had 768 MiB heap, one active processor and below-normal
priority. Configurations list workers / matches per JVM / recycle interval.
Pair 0 keeps Human home in `match-0` and Orc home in `match-1`.

| Build and sample per configuration | 1/1/1 | 1/2/50 | 2/1/50 | Failed games |
| --- | --- | --- | --- | --- |
| WSL reference, one pair | 544 / 710 | 601 / 710 | 601 / 710 | 0/6 |
| Windows base, two ordinary pairs | 601 / 710 | 601 / 710 | 601 / 710 | 0/12 |
| Patch with legacy activation, one traced pair | 601 / 710 | 601 / 710 | 601 / 710 | 0/6 |
| Patch, two ordinary pairs and one traced pair | 601 / 710 | 601 / 710 | 601 / 710 | 0/18 |

Every local game in the table finished 0–0 with 8/8 turns. Original WSL
scores and per-command data were unavailable. The decision hash prefixes
for 544, 601 and 710 were respectively `85a83b9351a0`, `621e8e8f1d5f`
and `8cfc64f9b505` throughout. A successful game can still fail comparison.

* On the base, a sequential 1/1/50 pair also produced 601/710. Two fresh
  solo runs gave 601 and **623** (`484508fb2371`), both 0–0. The latter had
  no roll trace. In a separate single-JVM probe, create and close the same
  job serially and play the first of each weather through the ordinary
  match loop. Eleven starts gave ten NICE and one SWELTERING_HEAT. Starts
  1 and 11 played to 601 and 544 respectively, both 0–0. Nine duplicate
  openings were discarded. No other match was active.
* With legacy activation traced, the two ordered D3s and two D6s on create
  were `2242 / 2214`, `3143 / 1342` and `1145 / 3236` in table order.
  All six were NICE. All four comparisons to 1/1/1 differed on the very
  first roll, before the first coach input, despite equal final hashes.
* The patch gave `2212` and VERY_SUNNY for both seats. Within each match ID
  all normalized events agreed across configurations, including stage 1
  at revision 5. Human home produced 648 events, 176 rolls and final
  revision 600. Orc home produced 753 events, 170 rolls and revision 709.

### One-die control

The `weather` trial uses independent activation seeds 62 and 666 with the
normal dice generator. Neither dice nor decisions are scripted. These are
the first relevant differences in the two synthetic traces (zero-based).

| Event | Common input | NICE | SWELTERING_HEAT |
| --- | --- | --- | --- |
| 0, create | Identical job and create request. Fans D3=2, D3=2, first weather D6=1 | Second D6=3, view `6810097bdca8` | Second D6=1, view `e36dadba0fab` |
| 299 | Same move `278:move-7-7`, now revision 279. First 74 play rolls equal | Same request | Same request |
| 300, apply | `match-0-280`, home foul with player 9, draw `home:279` = 0.32634932128712535 | No rolls | D3=2, D11=6, D10=7, D11=9, D10=6 |
| 306, apply | First two rolls on the same kick `282:kick-12-1` | D8=4, D6=6 | D8=8, D6=1 |
| 307, load | Revision 283, stage 0. First unequal action lists | 11 touchback offers | 60 ordinary offers |
| 308, apply | First differing request `match-0-284`, draw `home:283` = 0.8809105705004185 | Touchback to player 8 | Select player 7 |
| Full time | 0–0, 8/8 turns | 601 decisions, revision 600 | 544 decisions, revision 543 |

The common prefix ends inside create at `event[0].rolls[3].value`.
The first returned states already differ at revision 0, stage 0, with the
same away coin choice. At the half boundary `StepEndTurn.getFaintingCount`
and the player selections consume five extra draws in heat. The later
timer ownership and offer changes follow the shifted kick. Offered
membership differs. The same draw is applied to different options, with
action counts 1 and 0 both below the policy guard. The sequence excludes
a mere reordering of offers or log output as the explanation for this pair.

One traced and one untraced control pair gave identical counts, scores
and decision hashes per weather (0/4 failed games, both comparisons
correctly failed). Elapsed times were 29.1/23.2 s traced and 28.2/21.2 s
untraced on a busy worker. Tracing adds work and did not suppress the
failure. These timings do not estimate a stable overhead.

### The separate 623-decision observation

Three additional traced solo jobs used the same `match-0` and
`-Dffb.training.opening=N` in the test host JVM arguments. With the first
three rolls fixed at 2, 2, 6, seeds 119, 866 and 294 gave final rolls 4,
5 and 6. NICE and POURING_RAIN both gave the 601 hash. BLIZZARD reproduced
the full 623 hash from the untraced base solo run. At event 124 the same
`113:move-12-3` and D6=2 yielded nine offers in NICE and two in BLIZZARD.
At event 125 the same `home:114` draw selected `114:move-13-3` and
`114:reroll:team` respectively. All three finished 0–0 with 8/8 turns.
An initial additional attempt under build load timed out on create at
30 seconds with zero decisions (one timeout in four starts including
the retry). This provides a sufficient explanation for 623. The base
solo run's actual weather remains unknown.

## Isolation, fix and limits

The original `SetupSession` created fresh `RecoveryDice` and activated
the game before `BogrukEngineFixture.pinDice` installed `Random(seed)`.
The harness therefore violated [FR5](computer-coach-training-harness.md#a-simulation).
The simulated training fixture now supplies an independent seeded
`RecoveryDice` before activation, using the comparison harness opening
key convention. The original per-fixture play stream still starts at its
first draw. The regression in `TrainingEngineHostTest` compares the opening
snapshot across an intervening reversed seed-43 fixture, checks four rolls,
weather and the first play die. It failed on the base at snapshot equality.

The six traced `controls` games all agreed by match ID (0 failures).
A solo run and a sequential 1/1/50 pair isolate the presence of a neighbour.
Reversing the job order without changing seats puts the same fixture
second in a reused JVM. Compare 1/1/50 to 1/1/1 for lifetime and to 1/2/50
for interleaving. The host serializes commands because engine factories
are shared. Two workers run independent JVMs. A solo clock control used
the comparison harness clock starting at 1700000000000 ms and advancing
100 ms per command through 1700000064700. Its normalized trace matched
the ordinary clock. Two further solo trials with and without two extra
CPU-bound Node workers sorting arrays of 10,000 numbers matched too
(20.0 and 22.0 s without and with load). Other build activity overlapped.
Repeat this control with `node tools/validation/training-determinism.mjs load`.
It runs the same solo job twice, waiting for both workers to finish their
first sort before starting the second game. Each summary records
`config.investigation.loadWorkers` (0 or 2).

FR5 held for this corrected matrix. There was no observed cross-match
effect on decisions or dice. This sample cannot exclude shared-state bugs
for other seeds or policies. Resource contention can still affect timeouts.
Pairing before the fix left an uncontrolled input in coach comparisons.
Keep the historical throughput figures descriptive. The maintainers should
repeat on the reference WSL2 host with fresh builds and additional seeds,
requiring equal per-seat event streams and full-time hashes before
comparing throughput. Recovering the original rolls would require original
traces or equivalent opening records.

Live creation retains fresh dice and persisted recovery retains its saved
stream. No replay format, live policy or rules changed. Replaying a historical
training seed alone cannot validate its original activation. For
[#811](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/811),
retain activation inputs and outcomes as well as staged offers, roles,
commands, draws and timer data. This diagnostic covers the simulated
projection only. The [modifier-order finding](engine-build-comparison-outcome.md#modifier-order-in-injury-reports)
fixed in [#803](https://github.com/the-grognard-codes/moles-under-the-pitch/pull/803)
involved report ordering. Neither that finding nor the earlier Solid Defence
selection loop explains this change in dice consumption.
