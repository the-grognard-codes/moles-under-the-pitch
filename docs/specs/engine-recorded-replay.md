# Recorded engine replay, version 1

[Issue #811](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/811) ·
[Separation map #550](game-engine-review-adr.md) ·
[Performance baseline #793](engine-performance-baseline.md) ·
[Results and limits](engine-recorded-replay-outcome.md)

Use this local check before comparing the speed of a refactor or a port.
One synthetic BB2025 exhibition match drives both coaches, including four
staged Charge picks at revision 664, their confirmation, ordinary turns,
reactions and full time. It needs no credentials, database or running server.
Keep the public format-4 match intact. Never use these diagnostic files to
recover a live game or put customer data in this corpus.

## Run from the repository root

Use the [pinned JDK and Maven](../../tools/target-build-toolchain.json) on
PATH and Node 26. The server test classpath is the only build product
needed by the runner. After the first command, the remaining commands
work offline. The independent reader works even before Maven setup.

```sh
mvn -B -ntp -pl ffb-server -am test-compile dependency:build-classpath "-DexcludeGroupIds=com.fumbbl.ffb" "-Dmdep.outputFile=target/comparison-dependencies.txt"
node tools/validation/engine-replay.mjs read
node tools/validation/engine-replay.mjs replay
node tools/validation/engine-replay.mjs replay tools/fixtures/engine-replay-v1 0 3
node --test tools/test/engine-replay.test.mjs
```

Run the last command with `FFB_REPLAY_INTEGRATION=1` to also replay a
changed provenance seed and exercise the JVM directly on corrupt copies.
This intentionally gets past the outer checksum. Run `mvn test` for the
pool and comparison unit tests. Rebuild the classpath after a clean build.

For a compatible change, run the default replay once on the base with
`FFB_REPLAY_WRITE_CHECKPOINT` set to a new local file. Use the same test
adapter in each build. Run the candidate with only
`FFB_REPLAY_READ_CHECKPOINT` set to that file. The second pass loads the
prior snapshot at the recorded cursor and checks both offers, subsequent
draws and ordered outputs through full time. Use the synthetic corpus only.
Leave both variables unset for timing runs.

To export a new copy, use `node tools/validation/engine-replay.mjs capture .tools/new-match`
with an existing parent and a new destination. Only capture runs the
[parity game](../../tools/validation/format-4-games.mjs) policy. It records
the actual requests, including away coach memory. It checks the existing
[seeded streams](../../tools/validation/engine-comparison.mjs), then repeats
the decisions in the instrumented exporter to identify each draw. It checks
the raw faces, records and keyframes against the policy run before writing
the manifest and testing recorded playback. A failed export can leave an
incomplete directory. Review changes to the reference separately from
changes to the engine under test.

## Portable contract

The [fixture directory](../../tools/fixtures/engine-replay-v1/) contains
three files. Consumers can use any language with JSON, gzip and SHA-256.

| File | Meaning |
| --- | --- |
| `manifest.json` | One object with integer `schema: 1`, integer `seed` (capture provenance only) and lowercase 64-hex `sha256`. Hash the complete input bytes immediately followed by the **decompressed** expectation bytes, including both final LF bytes. Changing the seed has no effect. |
| `inputs.jsonl` | A header followed by one event per line. Only this stream supplies requests, time and random results. |
| `expected.jsonl.gz` | Gzip-compressed JSON Lines. One response per input event in the same order. Contains public format-4 objects, coach offers, decision receipts, result witnesses and independent spectator states. |

Use UTF-8 without BOM, LF-terminated lines, no empty lines, unique object
keys and at most 64 nested containers. Strings compare exactly after JSON
unescaping, case-sensitive, without trimming or Unicode normalization.
Objects compare by member name including unknown fields. Missing and null
differ. Keep all arrays in order, including reports, modifiers, options,
players, face values and simultaneous outcomes. Never sort to hide drift.
Use JSON booleans, strings, arrays, objects, null and decimal integers
only. All integers must fit ±(2^53−1). Indices, revisions, counters and
stage sequences are zero-based nonnegative signed 32-bit integers except
for the initial revision −1. Times are nonnegative Unix milliseconds in UTC.
Pitch coordinates use the home orientation, x 0–25 and y 0–14, with null
for off-pitch. Require exact version, ruleset, catalog, start profile,
order, complete streams and checksum. Introduce a new version for new
semantics. No compatibility rewrites apply to version 1.

### Start and requests

The header specifies `schema=1`, `format=4`, `ruleset="BB2025"`,
`catalog="bb2025-exhibition-2026-09-25.1"`, a lowercase UUID `matchId`,
`defaultSetup=true`, `saveResume=true`, `teams` and `checkpoint`.
This profile starts at activation with automatic legal setups, exhibition
preset `exhibition-1150`, no purchased inducements, no overtime and no
history. The [first line](../../tools/fixtures/engine-replay-v1/inputs.jsonl)
is the full frozen configuration. `teams.home` is Orc and `teams.away` is
Human. Each supplies the roster, ordered players, position stats, skills,
captain, resources, formations, colors and resolved catalog. Use
`sourceTeamId + ":" + roster.players[i].id` as the player ID. Owner and
role strings are `home` and `away`. The adapter must load those inputs
or check its constructed teams against them. The opening results produce
the first state and revision-zero keyframe independently.

Each event carries integer `event`, `revision` and `stage` **before** the
request, strictly increasing `clockMs`, `actor`, `request` and array
`draws`. Set the clock before any work on that event, including activation.
Read-only policy loads account for gaps in clock values and have no draws.
Event zero has null actor and request. Later actors are the two role strings.
The V2 request has integer `version=2`, string `type="setup"`, unique
opaque string `requestId`, `matchId`, integer `expectedRevision` and
string `operation`. Use `choice` with offered string `promptId` and
`optionId`, `confirm` for setup, or `action` with offered string `actionId`.
Treat IDs as opaque. Away requests include the recorded `computerDecision`
object with `policyVersion`, `reason` and `nextPolicyState`. Preserve this
payload without running inference. Submit requests in file order, including
each pick and the final `event-confirm` action at the same revision.

For example, event 76 requests a home block. Whitespace here is for display.

```json
{
  "clockMs": 1700000008500, "actor": "home",
  "request": {
    "version": 2, "type": "setup", "requestId": "format-4-parity-75",
    "matchId": "00000000-0000-0000-0000-000000000021",
    "expectedRevision": 75, "operation": "action",
    "actionId": "75:block-cb9a3cd0-ac0b-36e7-8934-6ffe503d193b:player4"
  },
  "event": 76, "revision": 75, "stage": 0,
  "draws": [
    {"index": 23, "purpose": "block", "type": "block", "count": 2,
     "sides": 6, "rerollSource": null, "results": [2,4]}
  ]
}
```

### Draw protocol

The parent event and global `index` identify one homogeneous pool. At
each call, check the **next** purpose, type, count, sides, reroll context
and any ordered candidates before returning a single face. Check every
result is an integer in 1..sides, with exactly `count` faces. Both count
and sides are in 1..255. Do not collapse two scalar calls into one pool.
Consume every pool once, finish the event exactly, and reject calls outside
it. Report expected and actual, event, incoming revision, stage and draw
index on the first difference. No randomness or seed expansion is needed.

| Type | Purpose and face semantics |
| --- | --- |
| `coin` | `coin`, 1 heads, 2 tails |
| `block` | `block`, 1–3 d6. Faces 1–6 are skull, both down, push, push, defender stumbles, defender down. |
| `direction` | `scatterDirection`, d8, north then clockwise in 45° increments |
| `player` | `mvp`, one-based index into the exact ordered array of player ID strings `candidates`, length `sides` |
| `number` | `weather`, `kickoff`, `armour`, `injury`, `throwInDistance` use 2d6. `fanFactor`, `charge` use d3. `casualty` makes two calls, d16 then d6. |
| `number` | One d6 for `scatterDistance`, `throwInDirection`, `brilliantCoaching`, `cheeringFans`, `pickUp`, `rush`, `boneHead`, `moveDodge`, `reallyStupid`, `catchScatterThrowIn`, `teamCaptain`, `loner`, `pro`, `knockoutRecovery` or `dedicatedFans`. |

Paired team draws run home then away. Knockout checks follow home then
away roster order among eligible players. `rerollSource` is null or the
active source string `Team ReRoll`, `Pro`, `Dodge` or `Sure Hands`.
Record prerequisite checks (captain, loner, Pro) separately in that
context. The replacement pool is a new draw, even on automatic skill use.

### Expected observations and continuation

Compare outputs after **every** event. `event`, `actor` and `accepted`
identify the accepted request. `reply` is the response envelope without
state, with `code="ACCEPTED"`, plus `version=1`, `type="setupState"`, request ID and
`duplicate=false` after activation. `results` is a nested integer array
witness of returned faces. Never supply a value from this witness.
`revision` and `stage` now describe the resulting boundary.

* `state` is the independent spectator projection. Merge it with each
  `offers.home` and `offers.away` overlay (overlay wins) to obtain the
  [V2 state](../../browser-client/src/setup-protocol.ts). Compare caller,
  actor, decision kind, ordered actions, prompt, clock, gate reference,
  menu, forecast, preview, reaction, stage, setup and kick-off fields
  when present. Private policy projections are excluded. Preserve the
  empty waiting offer. Action arrays follow ascending wire ID.
* A staged edit increments stage, preserves revision, includes the
  `placement` overlay and omits record and keyframe. A commit increments
  revision, resets stage to zero and includes a [format-4 record](../../ffb-server/src/main/resources/match/format-4.json)
  and `keyframe` (null except every 32 revisions including zero). Reduce
  each record and check public state and keyframes with the
  [existing parity verifier](../../tools/validation/format-4-parity-verifier.mjs).
  The terminal `result` contains phase, half, turn, homeScore and awayScore.
* The header's `checkpoint` is `{"event":466,"draw":155,"revision":465}`.
  Save **your own** engine state at that committed revision, with the next
  event and draw cursors. Recreate the session, verify both offers and
  the state immediately, and run the rest against the same expectations.
  The port need not read a Java checkpoint. Both paths must agree through
  `FULL_TIME` before timing data can be used.

The [Node reader](../../tools/validation/engine-replay-reader.mjs) checks
ordering, offer membership and V2 structure, raw pools, result witnesses,
staging, reduction, presentation, keyframes, score, coverage and integrity
without launching Java. It cannot derive legal moves or decide whether a
rule requested the correct dice. That requires an independent engine.

## Java boundary and timings

[RecordedMatch](../../ffb-server/src/test/java/com/fumbbl/ffb/server/match/RecordedMatch.java)
uses the synthetic fixture and native format-4 writer in one JVM.
[ReplayProbe](../../ffb-server/src/test/java/com/fumbbl/ffb/server/match/ReplayProbe.java)
reuses the comparison clock. Byte Buddy observes pool sizes, intercepts
the bounded die before seeded execution and rejects stray recovery draws.
[RecordedDice](../../ffb-server/src/test/java/com/fumbbl/ffb/server/match/RecordedDice.java)
maps Java callers and native rule identifiers to portable purposes.
A new or renamed draw path needs review. The private snapshot, dummy
recovery counter, mock server, instrumentation hooks and JVM warm-up are
Java-specific. All instrumentation is isolated in the tool process.

`replay [DIR [WARMUP TRIALS]]` always runs an uninterrupted match and a
match with restore. Both counts default to zero and accept 0–99. Further
warm-ups and measured trials include one restore each. All trials compare
outputs. The runner prints one JSON report only after the entire batch
passes. Phase stats give sample count, total and nearest-rank p50, p95,
p99 and maximum (p100), in nanoseconds from a monotonic clock.

| Phase | Measured span |
| --- | --- |
| activation | Fixture construction and setup, excluding nested phases |
| step | Native GameState command handling through the step executor |
| decision | Coach application including validation and continuation, less step, reply and record spans |
| offer | Each SetupSession reply, including the submitting coach reply and fresh views for both roles |
| recordEncode | Format-4 capture including diff, record and optional keyframe validation and encoding |
| checkpointWrite | Native compact snapshot write and in-memory commit |
| recordDecode | Parse and validate the generated record and optional keyframe |
| restore | Restore the session from its generated compact snapshot |

`elapsedNs` sums those spans once. `matchesPerSecond` is 10⁹ divided by
that sum for one complete trial. These are instrumented engine costs,
excluding corpus I/O, policy, transport, storage, digest verification,
standalone spectator views and output comparison. Dice checks, timer
overhead and allocation or GC pauses within the spans remain. Compare
like-for-like runs on the same machine. This check introduces no budget or
CI gate and cannot replace the storage or live worker checks.
