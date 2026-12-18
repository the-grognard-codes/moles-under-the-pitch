# Engine review measurement baseline

The [baseline investigation](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/785) reproduced all headline measurements
on [c8aa8a009](https://github.com/the-grognard-codes/moles-under-the-pitch/tree/c8aa8a009) on 2026-12-16. The
[ADR request](game-engine-review-adr.md) records the scope, terminology,
configuration diagram and dependencies for all nine children of the
[engine separation review](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/550). The strategy remains open.

## Reproduce the report

Use Git, Node 26 and a full clone containing the measurement history and
[the diagnostic at 0b49146c5](https://github.com/the-grognard-codes/moles-under-the-pitch/tree/0b49146c5ae4145d0bbf00ee7a33b7138563e49e/tools/diagnostics/engine-review).
The reviewed source predates the diagnostic. To reproduce these numbers after
the area map changes, use a checkout of that tool revision. If the commit
is absent after a squash merge, `git fetch origin refs/pull/794/head` brings
in the history of [the baseline PR](https://github.com/the-grognard-codes/moles-under-the-pitch/pull/794).
The original map has SHA-256 `2a79975dfc80b0c1764fc763dee3144d944479a5ce6215fdb23e46525017c61c`.
From the checkout root run the [diagnostic](../../tools/diagnostics/engine-review/report.mjs)
with the **end revision first** and the exclusive churn start second. No build,
npm install, credentials, database or running service is needed.

```sh
node tools/diagnostics/engine-review/report.mjs c8aa8a009 8cf0d5f5a
node tools/diagnostics/engine-review/report.mjs c8aa8a009 8cf0d5f5a --json > engine-review.json
node --test tools/diagnostics/engine-review/report.test.mjs
```

The tool only reads Git objects and its local area map and writes to stdout.
The second command saves that stream by shell redirection. Keep generated reports
out of commits. The Git range is
[8cf0d5f5a..c8aa8a009](https://github.com/the-grognard-codes/moles-under-the-pitch/compare/8cf0d5f5a..c8aa8a009).
The last commit before 2026-11-14 00:00 Eastern (05:00 UTC) is the excluded
ancestor. The range and the date filter returned the same 180 commit IDs.

```sh
git rev-list -1 --before=2026-11-14T00:00:00-05:00 c8aa8a009
git rev-list --since=2026-11-14T00:00:00-05:00 c8aa8a009
git rev-list 8cf0d5f5a..c8aa8a009
```

The JSON contains full SHAs and versions in `metadata`, size, edge and cycle
tables under `scopes.<scope>.areas` and `scopes.<scope>.packages`, the named
checks under `baseline` and the dependency inventory under `files`. Join
`metadata.end` with each file's `path`, `package`, `area`, evidence kind and
one-based `line` to locate the finding. Each import or qualified reference
retains its written target and, when resolvable, target package, area and file.
For example, list the shared production files and their individual BB2025
references from the saved JSON with Node.

```js
// Run with node in the directory containing engine-review.json.
const { files } = require('./engine-review.json');
for (const file of files) {
  if (file.scope !== 'production' || file.package.split('.').includes('bb2025')) continue;
  for (const kind of ['imports', 'qualified']) {
    for (const { line, target } of file[kind]) {
      if (target.includes('.bb2025.')) console.log(file.path, line, kind, target);
    }
  }
}
```

## Counting rules

- Measure tracked Java blobs at the end revision in the four reactor modules.
  Production covers `ffb-common` and `ffb-server` main sources. Tests include
  every `src/test/java` tree and the `ffb-statetest` main harness. Tooling
  covers `ffb-tools` main. Exclude snapshots, build outputs, standalone
  `game-service`, deployment helpers, browser and computer player sources.
  The explicit and implicit audits still cover relevant non-Java behavior.
- Count physical lines including blanks and comments, treating CRLF, CR and LF
  as line breaks and including an unterminated final line. Count distinct Git
  commits touching each end path with `git rev-list --no-renames START..END -- PATH`.
  Use Git's default per-path merge simplification. Union commit IDs for each
  scope, area or package so a single change counts once per group. Deleted
  paths drop out. A rename begins history at the destination, with any previous
  use of that same path still counted.
- The [provisional area map](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/tools/diagnostics/engine-review/areas.json)
  matches declared package plus filename stem, first regular expression wins.
  `server.team` takes precedence over `bb2025`, followed by transport
  (`local` and `net`), persistence (`server.db` and selected match storage
  classes), presentation (selected projections and public views), remaining
  match application and finally shared engine. This splits the mixed
  `server.match` package. [The composition review](engine-structure-review.md#final-area-map)
  revises the [editable map](../../tools/diagnostics/engine-review/areas.json)
  and [reruns the same range](engine-structure-review-outcome.md#measurements)
  to isolate its effect. The map hash covers the parsed JSON serialized with `JSON.stringify`.
- Each directed edge counts explicit internal `com.fumbbl.ffb` imports from
  one area or exact package to another. Exclude self-edges. Group by **source**
  scope, so a test importing production does not change the production graph.
  Resolve nested types and static members by longest enclosing file, and count
  a wildcard once. A wildcard across several areas retains a package edge only.
  Unresolved imports stay in the inventory. Cycles are maximal groups of two or
  more mutually reachable nodes, not counts of all possible closed walks.
- The [scanner](../../tools/diagnostics/engine-review/inventory.mjs) masks
  comments and literals for dependencies. It inventories fully qualified uses
  separately, including casts and `instanceof`. It records `@RulesCollection`
  annotations and candidate selector tokens separately from imports and
  qualified uses. These tokens include BB2025, ruleset, rules version,
  RulesCollection and `Rules.COMMON`, including literal matches. Declarations,
  messages and comparisons can all match. See [StepEndTurn:111](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/step/bb2025/StepEndTurn.java#L111),
  [GameOptions:48–53](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-common/src/main/java/com/fumbbl/ffb/model/GameOptions.java#L48-L53) and
  [Scanner:164–165](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-common/src/main/java/com/fumbbl/ffb/util/Scanner.java#L164-L165).
- This is lexical evidence. It cannot prove dispatch, expand wildcard uses,
  infer same-package type references, bind overloads, interpret reflection,
  resolve computed strings, or detect implicit mechanics. It assumes ordinary
  Java source spelling and one primary type per filename. An import cycle
  can reflect aggregation, even if the individual classes form no cycle.
  Classification and exception identities belong to the
  [explicit audit](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/788) and [implicit audit](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/789).

## Results at the reviewed revision

| Source scope | Files | Lines | Distinct commits | Packages | Internal imports | Qualified uses | Rules annotations | Selector hits |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| Production | 1,655 | 146,893 | 63 | 99 | 13,687 | 131 | 717 | 116 |
| Tests | 248 | 44,960 | 68 | 22 | 1,708 | 143 | 4 | 134 |
| Tooling | 5 | 154 | 0 | 2 | 13 | 0 | 0 | 0 |

| Provisional production area | Files | Lines | Distinct commits |
| --- | ---: | ---: | ---: |
| Shared engine | 802 | 60,066 | 14 |
| Rules | 588 | 58,820 | 16 |
| Match application | 81 | 10,397 | 55 |
| Persistence | 31 | 4,002 | 27 |
| Presentation | 25 | 2,198 | 19 |
| Transport | 112 | 9,867 | 33 |
| Teams | 16 | 1,543 | 5 |

The production graph has **29 directed area edges**. All seven areas are
mutually reachable. Across 99 packages, 1,131 directed edges form three cyclic
groups of 29, 2 and 44 packages. All internal imports resolved to a package
and area. For an example of dependency in both directions, compare
[SetupApplication:5](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/match/SetupApplication.java#L5) importing transport
timing with [ActiveMatchPublisher:6](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/local/ActiveMatchPublisher.java#L6)
importing SetupApplication. Trace the actual handoffs before deciding which
directions to allow. Size and churn alone cannot establish a defect, cost of
replacement or performance bottleneck.

### Reconciliation with the map

Here **shared** means production outside packages containing the exact
`bb2025` segment, regardless of provisional area. **Match** means the direct
`com.fumbbl.ffb.server.match` package. These filters keep the historical
checks comparable when the map changes.

| Check | Measured evidence |
| --- | --- |
| Files referencing BB2025 packages | **45** distinct files across 78 imports and 8 qualified occurrences. **34** in server, including **18** in match, and **11** in common. Examples include [Constant:8](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-common/src/main/java/com/fumbbl/ffb/Constant.java#L8), [GameState:33](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/GameState.java#L33) and [FrozenTeam:5–7](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/match/FrozenTeam.java#L5-L7). |
| Distinct BB2025 Step classes in shared match code | **7**. Imports name [StepBlockRoll](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/match/CorePromptActions.java#L62), [StepEndTurn](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/match/SetupSession.java#L50), [StepSteadyFooting](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/match/MovementChecks.java#L20), [StepPushback, StepTrickster and StepPlaceBall](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/match/ReactiveSkillActions.java#L32-L34). [StepMoveDodge](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/match/ReactiveDecision.java#L53-L54) appears only as a qualified type. |
| Match files importing `server.local` | **12** files, **11** importing BrowserRequestTiming. [FrozenTeam:3](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/match/FrozenTeam.java#L3) imports BrowserTeamJson. Counting declarations instead yields 16 because [CompactMatchHistory:3–5](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/match/CompactMatchHistory.java#L3-L5) and [CompactMatchStore:4–6](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/match/CompactMatchStore.java#L4-L6) also import nested types. |
| Observer overrides | **12** public or protected `void observe…` methods on [GameState:61–74](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/GameState.java#L61-L74) match explicit `@Override` methods by name in [SetupSession:180–218](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/match/SetupSession.java#L180-L218). The two preceding boolean overrides are outside this set. |

All five hotspot pairs agree with the ticket. Each link identifies the
production source counted from its first line through the end of the blob.

| Source | Physical lines | Commits |
| --- | ---: | ---: |
| [SetupSession](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/match/SetupSession.java#L74) | 2,188 | 34 |
| [SetupApplication](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/match/SetupApplication.java#L26) | 1,021 | 34 |
| [BrowserV2Adapter](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/local/BrowserV2Adapter.java#L45) | 862 | 25 |
| [StepEndTurn](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/step/bb2025/StepEndTurn.java#L112) | 1,147 | 5 |
| [StepApplyKickoffResult](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/ffb-server/src/main/java/com/fumbbl/ffb/server/step/bb2025/kickoff/StepApplyKickoffResult.java#L94) | 1,068 | 5 |

## Verification and handoff

- On Windows with Node v26.12.1 and Git 2.56.0.windows.4, each output matched
  byte for byte across two runs. SHA-256 of raw JSON stdout including the final
  newline was `ffcea4bdc1109777a318328ffb456c064d63b54dff25dbdd5ceffb9a95e466ef`.
  Tool versions appear in the output, so the hash is specific to that environment.
- Independent `git rev-list --count` checks agreed on all 1,908 paths.
  `git grep` reproduced the exact 45-file set, 13,687 production imports and
  717 annotations. A clean checkout gave the same JSON hash and stayed clean.
  An independent pass over the import lines matched all source locations and
  targets. Rebuilding the graphs from those imports with the same area map
  and checking reachability on the reversed graphs confirmed every edge weight
  and cyclic group. We also checked the Step types, timing imports, hooks and
  hotspot lengths against the pinned blobs. Example spot checks follow.

```sh
git grep -n -F '.bb2025.' c8aa8a009 -- 'ffb-common/src/main/java/*.java' 'ffb-server/src/main/java/*.java' ':!**/bb2025/**'
git grep -n -F 'import com.fumbbl.ffb.server.local.' c8aa8a009 -- 'ffb-server/src/main/java/*/match/*.java' ':!**/bb2025/**'
git rev-list --count 8cf0d5f5a..c8aa8a009 -- ffb-server/src/main/java/com/fumbbl/ffb/server/match/SetupSession.java
```

- All three [diagnostic tests](../../tools/diagnostics/engine-review/report.test.mjs)
  passed. They cover historical reads with dirty files, comment and literal
  handling, scopes, cycles, ambiguous imports, line endings, path moves and a
  reversed range. The diagram matched the map and rendered with ten nodes and
  nine links in headless Chromium.

### Project checks

The local checks used the product sources at `c8aa8a009` on Windows 11.

| Check | Result |
| --- | --- |
| `./tools/target-build.ps1 verify` with Temurin 21.0.11 and Maven 3.9.9 | All four modules built. 1,199 tests passed, 13 opt-in database, runtime and diagnostic cases skipped. |
| Static delivery | 32 asset tests, the BB2025 source audit, 672 browser units and 13 site tests passed. Both local Hosting artifacts passed verification. The Windows checkout needed LF regeneration of the jigsaw catalog. Its bytes then matched the Git blob. |
| `npm run test:browser --prefix site` | All 44 hosted cases across 13 suites and all 76 interaction runners passed, including skill prompts. |

The [first hosted browser shard](https://github.com/the-grognard-codes/moles-under-the-pitch/actions/runs/49908383997/job/153815136160)
on `0b49146c5` reported overlap between the Sidestep prompt and its player at
[skill-prompts-ui.mjs:225](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/c8aa8a009b3c13dba7524ef5514615f5beef2c22/browser-client/test/skill-prompts-ui.mjs#L220-L225).
The local run did not reproduce it. This review changes neither the browser
nor that assertion. Check the [current PR results](https://github.com/the-grognard-codes/moles-under-the-pitch/pull/794/checks)
for the merge candidate.

### Handoff

The [next investigations](game-engine-review-adr.md#scope-and-deliverables)
use these measurements as starting evidence. No production code, permissions,
CI gates, accepted ADRs or rollout instructions changed. The map stays open.
