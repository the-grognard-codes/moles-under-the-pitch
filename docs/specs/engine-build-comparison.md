# Can a seeded match locate a change between engine builds?

[Issue #787](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/787) ·
[Engine review #550](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/550) ·
[Strategy #792](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/792)

**Yes, under specified controls.** Each build produced identical ordered
observations through all 3,152 revisions in the constant-hash experiment.
An inverted coin toss was caught on the first decision. On the normal
JVM the same build can disagree with itself at an injury report. Use this
as a diagnostic during separation and keep the default-runtime failure
visible. [Validation and handoff](engine-build-comparison-outcome.md)

## Predictions before running

Compare A, [48047183b1809cee44637cd1d71ec4ec2d2ac4f1](https://github.com/the-grognard-codes/moles-under-the-pitch/tree/48047183b1809cee44637cd1d71ec4ec2d2ac4f1),
with B, [c8aa8a009b3c13dba7524ef5514615f5beef2c22](https://github.com/the-grognard-codes/moles-under-the-pitch/tree/c8aa8a009b3c13dba7524ef5514615f5beef2c22).
Below, M means `ffb-server/src/main/java/com/fumbbl/ffb/server/match/`,
T is its `src/test` counterpart. Line numbers refer to B unless marked A.

* Expect the same decisions, dice, scores and legal offers. The diff under
  `ffb-server/src/main/java/com/fumbbl/ffb/server/{step,skillbehaviour,mechanic,injury}`
  is empty. The only common production change, `ffb-common/src/main/java/com/fumbbl/ffb/model/ActingPlayer.java:550–556`,
  stops detached previews from notifying the game. Watch for missing preview
  changes in ordered native commands even if the score is unchanged.
* Expect A's empty `saveResume.history` to disappear (A M/SetupSession.java:786,2669–2680
  vs B M/SetupSession.java:501–505,2146–2151). The fixture never offers to suspend.
  Keep nonempty history and all other continuation fields. Both snapshots
  still say version 3 (A M/SetupSession.java:92, B:76).
* The storage retirement and removal of the size-limit operation
  (A `ffb-server/src/main/resources/match/format-4.json:144–145,225–229,246–249`)
  should have no other visible effect in this in-memory compact run.
  The wider choice of opponent and the fixture wrapper should still select
  Bogruk with explicit compact commits (A T/BogrukEngineFixture.java:85–108,
  B:95–118). Treat other differences as unexplained until traced.

## What is controlled

The initial investigation used this PR against
[72f9dcf2ead2bc178770eb35336e8206050e7309](https://github.com/the-grognard-codes/moles-under-the-pitch/tree/72f9dcf2ead2bc178770eb35336e8206050e7309).
The [fresh Windows run](#controlled-results) used the reviewed head
[9217445a3](https://github.com/the-grognard-codes/moles-under-the-pitch/tree/9217445a3c42bb77c482225461b375c98c775413)
with the fixes in this PR applied locally. Both runs used the same Bogruk policy.
Here S means `ffb-server/src/main/java/com/fumbbl/ffb/server/` and C means
`ffb-common/src/main/java/com/fumbbl/ffb/`.

1. **Separate engines.** [Preparation](../../tools/validation/prepare-engine-comparison.ps1)
   uses read-only `git archive` into two new directories under `.tools`.
   Each gets the exact reactor sources needed for its own clean test compilation.
   No shared project JAR is on the execution path. Only T/TrainingEngineHost.java,
   T/Format4ParityCapture.java and T/EngineComparison.java come from this PR.
   For A only, the host passes `active.session` directly instead of unwrapping
   `active.session.engine()`. A T/BogrukEngineFixture.java:104–108,236–250
   starts compact mode directly. B T/CompactSessionFixture.java:30–37,54–56,134–145
   delegates with auto-commit off. Both leave commit timing to the same probe.
2. **Match and policies.** The ID is `00000000-0000-0000-0000-000000000021`,
   native ID −2, training key `format-4-parity`. B T/BogrukEngineFixture.java:66–68,95–105,291–307
   selects 11 named slots per team, captain player1, two rerolls and no
   bought skills. Both sides use BB2025, `bb2025-exhibition-2026-09-25.1`,
   `exhibition-1150` (S/team/bb2025/RosterCatalog.java:24–27).
   Compare the complete frozen inputs, including the computer clone, resolved
   catalog and team/player references. Both coaches run Bogruk v1 with
   `validateParameters({})` (SHA-256 of either parameter object's JSON
   `11323d74610c51e117b02f00e27f43046bbff16475a585bd4b52513352c19082`).
   The trace header stores both parameter sets. The driver keeps separate
   memories and uses the job seed, no recklessness or trajectories, 4,000
   decisions maximum (B `computer-player/training/match.mjs:39–56,80–106`).
3. **One intervention.** [Shared parity games](../../tools/validation/format-4-games.mjs#L5-L42)
   retains B `tools/validation/format-4-parity.mjs:17–59`. Only for seed 43,
   take the first home declaration when inactive, then the first offered pass
   to a different teammate or end the action. Require a current home offer.
   In this run requests 49 and 50 replaced two player2 selections with
   `43:declarePass-00000000-0000-0000-0000-000000000011:player10` and
   `44:end-action`. This covers a declaration and removal. It does not
   establish that the ball was thrown. The trace keeps both proposed and
   dispatched requests, including the original request IDs.
4. **Opening rolls matter.** B M/SetupSession.java:144–145,166–173
   starts the sequence before T/BogrukEngineFixture.java:115–118,245–259
   replaces private `recoveryDice` by reflection. Two D3 spectator and
   two D6 weather rolls already consumed random input (S/step/bb2025/start/StepSpectators.java:56–69,
   S/step/game/start/StepWeather.java:53–57). The original probe saw a
   zero counter despite those four draws. Just seeding after construction
   cannot reproduce revision zero.
   [Test instrumentation](../../ffb-server/src/test/java/com/fumbbl/ffb/server/match/EngineComparison.java)
   injects a separate deterministic opening key at construction and observes
   every actual `RecoveryDice.roll`. Both keys are 32 zero bytes with the seed
   in the first eight bytes, big endian. Only the opening key sets byte
   index 8 to 1. Preserve the fixture's reset to counter 0 for play.
   [The independent check](../../tools/validation/engine-comparison.mjs#L49-L76)
   recomputes the HMAC-SHA256 stream, rejection sampling, sides, result and
   counters before and after every draw (M/RecoveryDice.java:21–43).
   Every compact boundary must carry the correct play key and counter.
   Replaying uses those same controlled streams, failing on an extra draw,
   changed bound, result or position.
5. **Clocks and ordering.** One fresh Node 26.12.1 and Temurin 21.0.11+10-LTS
   process pair per game on Windows x64, UTC, en-US, UTF-8, 768 MiB heap,
   one active JVM processor, one match. The host runs requests serially
   (B `computer-player/training/engine.mjs:7–13,31–39`). Request zero starts
   at Unix time 1700000000000 ms and every request, including load, advances
   time by 100 ms. The input includes that value. Byte Buddy substitutes
   `currentTimeMillis()` and zero-argument dates only at the explicit
   fixture, session, Step, skill and timer callers in T/EngineComparison.java:31–74.
   Installation resolves each caller without initialization before applying
   the hooks. Only A omits `CompactSessionFixture`. A missing class or roll
   signature stops installation before the first request.
   Record time must match. No sleeps drive game time. Compare
   default JVM hashing separately from the constant-hash experiment below.
6. **Trace identity.** The schema 2 header carries the engine revision
   and the preparation and driver commits with working-tree dirty flags.
   Preparation fingerprints the three copied Java files **before** A's
   adapter edit and checks both historical Byte Buddy JARs against the
   server test dependency pin. The driver fingerprints its own source,
   parity helper and verifier, training engine and match loop, and Bogruk
   policy, board and parameters at execution time. File hashes include
   checkout line endings. The driver checks the agent version, Node version,
   [Java manifest](../../tools/target-build-toolchain.json), hash mode,
   job and source provenance before dispatch. It checks the running JVM
   at revision zero. Use fresh traces when changing tools or worktrees.

## What is compared

B T/Format4ParityTest.java:19–38,41–67 automates **one** game with short,
scripted turns. Its browser reduction checks are useful but neither it nor
the standalone three-game Bogruk script compares builds. B T/Format4ParityCapture.java:9–24
emits the record, optional keyframe, spectator expectation and duration.
The [extended capture](../../ffb-server/src/test/java/com/fumbbl/ffb/server/match/Format4ParityCapture.java#L14-L33)
retains those checks and adds native outcomes and the entire compact write
candidate before commit. [Host hooks](../../ffb-server/src/test/java/com/fumbbl/ffb/server/match/TrainingEngineHost.java#L24-L71)
also sample both private offers, including prompts, gate references, reactions
and the computer projection. All requests, even those without a durable
boundary, include their actual replies. Staged placements do not acquire
synthetic match records.

The snapshot covers current Step, stack, native continuation, command boundary,
skill policy, unfinished movement, activation/route, pending reactions,
decision limit, reserves and computer memory (B M/SetupSession.java:468–510,551–569).
The engine's existing recovery encoding already orders specified maps and
sets (M/RecoveryNativeJson.java:13–65). It is the **encoded** continuation
under test. The parity writer uses a synthetic history boundary with zero chat
and a zero digest. There is no persistence or restore claim.

[The driver](../../tools/validation/engine-comparison.mjs#L90) checks
inputs before dispatch in autonomous mode, then compares the draws, ordered
native outcomes, spectator projection, decoded record and keyframe, reply,
offers and snapshot before allowing another input. A failure reports the
zero-based request, last complete revision, first mismatching path and values.
Within a JSON object the first path describes traversal order, not causality.
The [independent browser reducer](../../tools/validation/format-4-parity-verifier.mjs#L13-L61)
must agree at every durable revision, through full time. Require close,
matching totals and end of file. No prefix can pass as a complete game.

### Normalization allowlist

* Compare JSON objects by member name and value. Decode the record and keyframe
  JSON strings. Ignore only the host's top-level `trainingResources` and
  `format4.workerNanos` measurements. The compared build IDs are provenance.
* Only for A against B, allow A's exact `snapshot.saveResume.history: []`
  to be absent on B. A nonempty history, another path, or a difference
  within one build still fails. See [implementation](../../tools/validation/engine-comparison.mjs#L19-L45)
  and [negative controls](../../tools/test/engine-comparison.test.mjs).
  The local review tools CI job runs these unit tests. Full captures and
  comparisons remain local.
* No array sorting, renumbering, identity replacement or timestamp stripping.
  Keep all command, decision, match, team, player, gate and prompt references,
  dice order and counters. In particular, preserve injury modifier order.

## A repeatability defect on the default JVM

All three B captures reached full time. In the first experiment with default
identity hashing, a fresh autonomous repeat of seed 43 and a B input replay first failed at
request 568, after revision 547. A replay on A hit the same difference.
`547:follow-up:yes` consumed four D6 values 5, 5, 1, 6 at play counters
167 through 170. Revision 548, command 1511, differed at
`nativeOutcomes[3].reportList.reports[0].injuryModifiers[0]`.
The reference put Thick Skull first and the repeats put Mighty Blow first.
This can change displayed text with roll modifiers enabled
(B `browser-client/src/match-log.ts:25–26,174–175`). **Do not normalize it away.**

I repeated the experiment after adding the hash setting to the trace
header. All three fresh B captures and autonomous repeats matched through
full time. Replaying on A matched for 44 and 45. Seed 43 stopped at exactly
the same path with the order reversed this time. A separate inspection of
the two complete B captures found just one differing request row, 568.
Reports 0 and 1 in that command each contained the reversal, both in the
native output and the record. The earlier seed-43 row digest was
`5127de88f1e1849215675d06de21da168979f61d563eac9cd585556e05b1c7c8`.
The later captures had the same row digests as the controlled runs below.
There is no full-game verdict for the stopped A replay.

On 2026-12-18 the fresh B capture of seed 43 with default hashing put
Mighty Blow first. B's autonomous repeat and both A and B request replays
put Thick Skull first. All three stopped at request 568. These are
partial runs. The [open follow-up and executable reproduction](engine-build-comparison-outcome.md#modifier-order-in-injury-reports)
also cover armour and casualty modifiers.

Both builds use a `HashSet` and export its iteration order
(C/injury/context/InjuryContext.java:57–60,133–140,155–156).
The two modifier classes inherit identity hashing
(C/skill/bb2025/MightyBlow.java:43, C/skill/common/ThickSkull.java:26,
C/modifiers/VariableInjuryModifier.java:10–18, C/modifiers/StaticInjuryModifier.java:10–19,
C/modifiers/RegistrationAwareModifier.java:6–22).
C/report/bb2025/ReportInjury.java:75–84,94–100,165–172,254–258 copies
that order to a list and emits it. Armour has the same exposure.
Casualty modifiers go through a second `HashSet` in the report
(C/injury/context/InjuryContext.java:57–60 and
C/report/bb2025/ReportInjury.java:54–60,155–159,248–262).

Minimal reproduction on B's test classpath, using the same modifier types
without a match, dice, computer player or database. Repeat this body 100 times
in one JVM and count which name comes first.

```java
var context = new com.fumbbl.ffb.injury.context.InjuryContext();
context.addInjuryModifier(new com.fumbbl.ffb.modifiers.VariableInjuryModifierAttacker("Mighty Blow", false));
context.addInjuryModifier(new com.fumbbl.ffb.modifiers.StaticInjuryModifier("Thick Skull", 0, false));
var report = new com.fumbbl.ffb.report.bb2025.ReportInjury().init(context, null);
System.out.println(report.getInjuryModifiers()[0].getName());
```

Mighty Blow came first 56/100 times here and 100/100 with HotSpot
`-XX:+UnlockExperimentalVMOptions -XX:hashCode=2`. Counts on the default
JVM can vary. The second configuration deliberately collides identity
hashes. It constrains iteration for this experiment without altering the
serialized arrays. It can also change traversal elsewhere. Neither a pass
there nor a lucky repeat on the default runtime clears the production defect.
The comparison stops on this difference even if both outcomes score alike.

## Reproduce with synthetic inputs

From the PR root in PowerShell 7, with Git, tar, Node 26.12.1 and
`JAVA_HOME` pointing to the pinned Temurin JDK, use fresh output names.
Preparation refuses to reuse an export and capture refuses to overwrite a trace.
On the restricted Windows worker, insert the [local path setup](#windows-worker-setup)
after `target-build.ps1 info` and before preparation. It applies to both builds.

```powershell
./tools/bootstrap.ps1 -JavaHome $env:JAVA_HOME
./tools/target-build.ps1 info
./tools/validation/prepare-engine-comparison.ps1 -Revision c8aa8a009
./tools/validation/prepare-engine-comparison.ps1 -Revision 48047183b
node --test tools/test/engine-comparison.test.mjs
if ($LASTEXITCODE) { throw 'Comparison controls failed' }

$driver = 'tools/validation/engine-comparison.mjs'
$a = '.tools/comparison/48047183b'
$b = '.tools/comparison/c8aa8a009'
foreach ($seed in 43..45) {
    $file = ".tools/controlled-$seed.ndjson"
    node $driver capture $b $seed $file --constant-hash
    if ($LASTEXITCODE) { throw "Capture failed for $seed" }
    node $driver compare $b $seed $file --constant-hash
    if ($LASTEXITCODE) { throw "Repeat failed for $seed" }
    node $driver replay $a $seed $file --constant-hash
    if ($LASTEXITCODE) { throw "Input replay failed for $seed" }
    node $driver compare $a $seed $file --constant-hash
    if ($LASTEXITCODE) { throw "Autonomous comparison failed for $seed" }
}
```

`capture` runs both coaches. `compare` runs them afresh and checks each
choice against the reference before submitting it. `replay` submits only
the captured synthetic requests in order, with the recorded clock inputs
and controlled dice. It never asks a policy for a new move. Use a separate
file without `--constant-hash` on **both** commands to investigate default
hashing. For example, repeat the last command in fresh processes to test
for the order defect. A particular pair may agree.

```powershell
node $driver capture $b 43 .tools/default-43.ndjson
node $driver compare $b 43 .tools/default-43.ndjson
node $driver replay $a 43 .tools/default-43.ndjson
node $driver replay $b 43 .tools/default-43.ndjson
```

### Controlled results

On 2026-12-18 I reran both prepare commands from fresh archives on
Windows 11 x64 with Maven 3.9.9, Node 26.12.1, Temurin 21.0.11+10-LTS and
Byte Buddy 1.17.7. Each export had one clean test compilation and its own
dependency classpath. The three independent seeds ran concurrently, each
following the command order above. This supersedes the development run
that recompiled the probe partway through. The new captures reproduced
all three row hashes. These are Windows worker results. I have no
independent Linux or WSL run.

Both provenance entries recorded `9217445a3c42bb77c482225461b375c98c775413`
and `dirty: true` for the uncommitted PR fixes. The recorded SHA-256 values
identify the exact inputs on this host.

| Source | SHA-256 |
| --- | --- |
| Driver and policy inputs | `af5469c4f3505552c2a987fb58b4c904fffe5acc51c4aa028afd04a5527936d3` |
| EngineComparison.java | `f3cf1c9ee2be09da23b4cc22a4a7449ffbdf395b0f33363abb191a4c6fb8a257` |
| Format4ParityCapture.java | `870ef4ffc7695587a2b30093ec6cb0b7711358cc1b3241d5abfc99937b27bbb5` |
| TrainingEngineHost.java | `ec2f9885bb05159320e0df5c7d240381a56aab10462ed26050fdcfaf59558a1c` |

Each run starts a new process pair. Requests include create, loads, staged
inputs and close. Records include revision 0. The rolls column includes
four opening draws. The final play counter excludes the opening stream
and includes rejected bytes. The last column counts snapshots containing
a pending reaction.

| Seed | Home / away | Score | Requests | Records | Native outcomes | Keyframes | Rolls | Play counter | Reactions |
| --- | --- | --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| 43 | Human / Orc | 1–1 | 1,165 | 1,120 | 3,103 | 35 | 353 | 353 | 4 |
| 44 | Orc / Human | 0–1 | 982 | 929 | 2,640 | 30 | 397 | 402 | 8 |
| 45 | Human / Orc | 1–1 | 1,165 | 1,103 | 3,056 | 35 | 381 | 383 | 11 |

The difference between requests and records includes 44, 48 and 51 loads
respectively, plus one close per match. Seeds 44 and 45 also had 4 and 10
accepted actions without a new revision. Their replies, draws and private
offers matched too.

For each seed, B's autonomous capture and independent autonomous repeat,
A's replay of B's requests, and A's independent autonomous run all reached
full time with identical counts and row hashes below. All 8,799 native
command numbers matched the record outcomes in order. There were 100
keyframes across the three traces. The one
allowed storage difference is explained by the removed empty history.
The detached-preview guard caused no observed delta here. No additional
cross-build differences remain unexplained in the controlled runs.

The driver prints SHA-256 over each emitted comparison row
(`JSON.stringify` plus LF, UTF-8, excluding header and footer). This is
a reproduction aid. The verdict uses structured equality at each request.
Object member reordering alone could change the hash.

| Seed | Controlled row SHA-256 on the Windows worker |
| --- | --- |
| 43 | `afbbc8682b69edb90cbdd60e492c05d21c818c3dc297213f1ca4d35ad2841e23` |
| 44 | `e89a1d4d5c228fe4a1ebec465034dd2dbad607d85fdb671cbe9ecf07fd3a714d` |
| 45 | `8e244d87dcf11335f29de14fb97352225956a24e66f316a2e38d0dad9384ac2b` |

### Local mutation and clean control

In a disposable directory I inverted the actual coin result in
B S/step/phase/kickoff/StepCoinChoice.java:76–86. Only that class preceded
the clean classpath. The comparison stopped on **request 1**, away choosing
tails after revision 0. The D2 still yielded 2 and advanced 0 → 1. The
first difference at revision 1, command 5, was
`nativeOutcomes[0].modelChangeList.modelChangeArray[0].modelChangeValue.choosingTeamId`.
Expected away `cb9a3cd0-ac0b-36e7-8934-6ffe503d193b`, got home
`00000000-0000-0000-0000-000000000011`. Replaying against clean B matched
all 1,120 records and the controlled seed-43 hash. No rule change is in the PR.

```powershell
$mutant = '.tools/comparison/inverted-coin'
New-Item -ItemType Directory "$mutant/classes" -ErrorAction Stop | Out-Null
$source = "$b/ffb-server/src/main/java/com/fumbbl/ffb/server/step/phase/kickoff/StepCoinChoice.java"
$original = Get-Content -Raw $source
$code = $original.Replace('boolean coinThrowHeads = getGameState()', 'boolean coinThrowHeads = !getGameState()')
if ($code -ceq $original) { throw 'Coin mutation was not applied' }
Set-Content "$mutant/StepCoinChoice.java" $code
$cp = (Get-Content -Raw "$b/classpath.txt").Trim()
& "$env:JAVA_HOME/bin/javac" --release 21 -cp $cp -d "$mutant/classes" "$mutant/StepCoinChoice.java"
if ($LASTEXITCODE) { throw 'Mutation did not compile' }
Copy-Item "$b/revision.txt","$b/provenance.json" $mutant
Set-Content "$mutant/classpath.txt" ("$PWD/$mutant/classes" + [IO.Path]::PathSeparator + $cp)
$result = node $driver replay $mutant 43 .tools/controlled-43.ndjson --constant-hash 2>&1 | Out-String
if ($LASTEXITCODE -eq 0) { throw 'Mutant unexpectedly matched' }
if ($result -notmatch 'request 1 after revision 0\.nativeOutcomes\[0\].*\.choosingTeamId expected') {
    throw "Unexpected mutant failure: $result"
}
$result
node $driver replay $b 43 .tools/controlled-43.ndjson --constant-hash
if ($LASTEXITCODE) { throw 'Clean replay failed' }
```

## Consequences for the separation decision

Use the two modes together. An autonomous input difference can come from
policy drift. Replaying the original requests isolates the engine and the
offers it actually returned. An offer, draw or outcome difference before
the next choice is evidence even when the final score matches. Retain the
first failing trace locally and reduce that action to a focused native test
before changing the engine. Do not accept a new reference simply to silence
a comparison.

This supports moving the exercised compact paths with a reproducible
comparison and focused tests. Reordering discovery, replacing modifier
collections or moving report construction is unsafe to clear on this
evidence alone. The default-runtime defect needs an explicit order contract
and a separate fix tested across processes. Also protect preview isolation,
pending reactions, Step stack/parameter order, clock sampling and dice
ownership with focused tests. The controlled hash mode can conceal a
dependence on ordinary identity hashes. Neither mode exercises every Step,
timer expiry, unseeded randomness such as the shuffle in
S/step/bb2025/inducements/StepThrowARock.java:103, or every team pairing.

**Capture dependencies are part of the refactoring PR.** If a PR moves or
changes `SetupSession.state`, `recoveryDice`, `compactCapture()`, the
snapshot writer, fixture wrapper, clock callers or roll signature, update the
test adapter, instrumentation and historical overlay instructions in that PR.
Compile both sides. Verify the reflective targets, seeded opening and play
counters, clock inputs, complete offers and continuation against the old
probe on a common build. Repeat the clean and mutated controls before using
the new comparison. Explain each intentional shape change and add a
negative test for any allowance. If a hook cannot be mapped, report the
first unsupported boundary and leave that refactor unverified.

These files contain private **synthetic** state. Keep them local. There
is no historical product reader, real match input, database, live transport,
CI rollout or change to product replay. Match replay remains a reduction of
stored records and keyframes. Recovery restores a checkpoint without
executing these requests ([ADR 0014](../adr/0014-match-state-records-and-live-sync.md)).

## Windows worker setup

The step below is specific to the 2026-12-18 Windows worker. Skip it on
hosts that can resolve the checkout and JDK paths normally. The worker
could read the files but Windows denied ancestor metadata queries during
Node module resolution, javac ZIP closure and ClassGraph discovery.
WSL was unavailable. This was the complete local helper for the
comparison, in a fresh PowerShell 7 session with the pinned JDK on
`PATH` and `JAVA_HOME` set. Run it from the root **after** bootstrap
and `target-build.ps1 info`, then continue with both preparation commands
in that session. Use a checkout path without spaces as on the worker.

The helper compiles only its own agent through the compiler API. For
existing files under the checkout or selected JDK, the agent substitutes
the absolute normalized path when `toRealPath` throws `AccessDeniedException`.
Use an ordinary directory tree without junctions or symlinks. This
process-local change affects path identity and may affect discovery.
Neither export needs classpath repackaging, a patched ClassGraph JAR or
a second compilation. Both run the same Maven and JVM commands. Close
the session afterwards to discard the environment settings.

```powershell
$maven = "$PWD/.tools/apache-maven-3.9.9/bin/mvn.cmd"
& $maven -ntp -B --settings .mvn/settings.xml --global-settings .mvn/settings.xml `
    "-Dmaven.repo.local=$PWD/.tools/repository" -N dependency:copy `
    '-Dartifact=net.bytebuddy:byte-buddy:1.17.7' '-DoutputDirectory=.tools'
if ($LASTEXITCODE) { throw 'Could not obtain Byte Buddy' }
@'
import java.lang.instrument.Instrumentation;
import java.nio.file.AccessDeniedException;
import java.nio.file.Files;
import java.nio.file.Path;
import net.bytebuddy.ByteBuddy;
import net.bytebuddy.asm.Advice;
import net.bytebuddy.dynamic.loading.ClassReloadingStrategy;
import net.bytebuddy.matcher.ElementMatchers;

public class LocalPaths {
    public static void premain(String root, Instrumentation instrumentation) throws Exception {
        System.setProperty("comparison.root", root);
        new ByteBuddy().redefine(Class.forName("sun.nio.fs.WindowsPath"))
            .visit(Advice.to(LocalPaths.class).on(ElementMatchers.named("toRealPath")
                .and(ElementMatchers.not(ElementMatchers.isBridge()))))
            .make().load(null, ClassReloadingStrategy.of(instrumentation));
    }

    @Advice.OnMethodExit(onThrowable = AccessDeniedException.class)
    public static void existing(@Advice.This Path path, @Advice.Thrown(readOnly = false) Throwable error,
            @Advice.Return(readOnly = false, typing = net.bytebuddy.implementation.bytecode.assign.Assigner.Typing.DYNAMIC) Path result) {
        if (error == null) return;
        Path absolute = path.toAbsolutePath().normalize();
        if ((absolute.startsWith(System.getProperty("comparison.root")) || absolute.startsWith(System.getProperty("java.home"))) && Files.exists(absolute)) {
            result = absolute;
            error = null;
        }
    }
}
'@ | Set-Content .tools/LocalPaths.java
Push-Location .tools
@'
import javax.tools.ToolProvider;
import java.util.List;
class Compile {
    public static void main(String[] args) {
        var compiler = ToolProvider.getSystemJavaCompiler();
        var files = compiler.getStandardFileManager(null, null, null);
        var options = List.of("-source", "21", "-proc:none", "-cp", "byte-buddy-1.17.7.jar");
        if (!compiler.getTask(null, files, null, options, null,
                files.getJavaFileObjects("LocalPaths.java")).call()) throw new IllegalStateException();
    }
}
'@ | Set-Content Compile.java
javac -source 21 Compile.java
java -cp . Compile
"Premain-Class: LocalPaths`nCan-Retransform-Classes: true`nClass-Path: byte-buddy-1.17.7.jar" | Set-Content LocalPaths.mf
jar cfm LocalPaths.jar LocalPaths.mf LocalPaths.class
Pop-Location
$env:NODE_OPTIONS = '--preserve-symlinks --preserve-symlinks-main'
$env:TEMP = "$PWD/.tools/tmp"
$env:TMP = $env:TEMP
New-Item -ItemType Directory -Force $env:TEMP | Out-Null
$env:JAVA_TOOL_OPTIONS = "-XX:+PerfDisableSharedMem -javaagent:$PWD/.tools/LocalPaths.jar=$PWD"
```
