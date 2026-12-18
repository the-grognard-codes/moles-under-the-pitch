# Engine structure review outcome

[Issue #790](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/790) · [Parent #550](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/550) · [Report](engine-structure-review.md) · [Decision handoff #792](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/792)

**Map entry for resolution.** At [8edb18cf5](https://github.com/the-grognard-codes/moles-under-the-pitch/tree/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9)
all seven areas are mutually reachable. Keep one native worker and server-owned
validation and publication. Ask #792 to decide how staged access checks apply
and to prioritize that decision alongside rules, frozen policy, deadlines,
observation and storage.
The [ranked evidence](engine-structure-review.md#ranked-findings) and
[ADR trade-offs](engine-structure-review.md#decisions-to-take-to-792) are inputs
to the open strategy. This investigation does not accept that strategy or
authorize implementation of its recommendations.

## Acceptance evidence

| Issue requirement | Result |
| --- | --- |
| Rank hard defects separately from judgment and link related audits | [D1 and J1–J6](engine-structure-review.md#ranked-findings) separate a medium conflict between accepted ADRs from six design judgments. No hard defect was confirmed. |
| Finalize packages, allowed dependencies, cycles and violations | [Seven-area table](engine-structure-review.md#final-area-map), [import matrix and its limits](engine-structure-review.md#observed-imports-and-cycles), [map](../../tools/diagnostics/engine-review/areas.json) and rerun below. |
| Trace mutation owners, worker and timing | [Ingress and deadlines](engine-structure-review.md#worker-and-request-boundary), [placement, movement, reaction and cleanup](engine-structure-review.md#representative-decisions), [capture, commit, retry and restore](engine-structure-review.md#capture-acceptance-and-recovery). |
| Test the ownership decisions against current code | [Team validation, competition inputs and freezing](engine-structure-review.md#from-a-saved-team-to-a-playable-match) and [viewer lifetime, grants and delivery](engine-structure-review.md#live-publication). [ADR choices](engine-structure-review.md#decisions-to-take-to-792) include the cost of retaining the staged exception. |
| Reassess inherited code, [#511](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/511) and [#383](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/383) | [Infrastructure dispositions](engine-structure-review.md#inherited-infrastructure) and [seven candidate reviews](engine-structure-review.md#java-modernization-backlog). |
| Stay within the evidence ticket | Changes cover review documents, diagnostic classification, a fixture and its inclusion in the existing CI job. No player-visible change, performance study, engine or browser rewrite, serialization migration, live deployment or ADR change. |

## Measurements

Use the [#785 counting rules](game-engine-review-outcome.md#counting-rules)
and the diagnostic **with the map in this change**. The reviewed Git tree
contains the previous map. The diagnostic reads source blobs and history
from the specified commits and the mapping from the working copy. Both
ranges exclude [8cf0d5f5a](https://github.com/the-grognard-codes/moles-under-the-pitch/commit/8cf0d5f5a5b64b63eca7c3240fd61678908e785a).

```sh
node --test tools/diagnostics/engine-review/report.test.mjs
node tools/diagnostics/engine-review/report.mjs c8aa8a009 8cf0d5f5a --json
node tools/diagnostics/engine-review/report.mjs 8edb18cf5 8cf0d5f5a --json
node tools/diagnostics/engine-review/report.mjs 8edb18cf5 8cf0d5f5a
git diff --stat c8aa8a009 8edb18cf5 -- ffb-common ffb-server ffb-statetest ffb-tools
```

Windows, Git 2.55.0.windows.5, Node 26.8.1. The parsed map's SHA-256 changed
from `2a79975dfc80b0c1764fc763dee3144d944479a5ce6215fdb23e46525017c61c`
to `fd8831b6b939e76ca356c2df790611f688cd4d7e296f141cbbe603a277a5ae4e`.
The old map reproduced [the baseline](game-engine-review-outcome.md) on
`c8aa8a009`. Using the new map on that same range isolates classification.
The four Java trees have no diff between the two ends. With the new map
both runs returned identical `files`, `scopes` and `baseline` sections.

| Production owner | Previous files | Final files | Final physical lines | Distinct commits |
| --- | ---: | ---: | ---: | ---: |
| Shared engine | 802 | 882 | 64,609 | 13 |
| Rules | 588 | 586 | 58,722 | 15 |
| Match application | 81 | 69 | 9,225 | 54 |
| Persistence | 31 | 31 | 4,237 | 26 |
| Presentation | 25 | 34 | 2,691 | 25 |
| Transport and wiring | 112 | 39 | 6,122 | 33 |
| Teams | 16 | 14 | 1,287 | 2 |
| All production | 1,655 | 1,655 | 146,893 | 63 |

- **114 files changed classification.** Of the original transport files,
  83 are native command infrastructure including `ReceivedCommand`. The
  process host and nine Firebase classes go to transport. Three JDBC
  implementations move to persistence from teams and skill use. Match
  interfaces move inward, and coach transcript, capture and BB2025 display
  helpers join presentation. Equal storage file totals hide changed membership.
- Cross-area imports go from 8,962 to 8,601, across 29 then 24 ordered pairs.
  This is entirely a counting change. All seven remain mutually reachable.
  Production still has 13,687 internal imports, zero unresolved, and the
  identical package graph. The historical checks still find 45 shared files
  referencing BB2025, seven Step types in match, 12 match files importing
  local (11 timing) and 12 observation overrides.
- Reapplied the ordered rules to production type names, resolved targets
  against declared types including nested and wildcard imports, rebuilt
  the matrix from the file inventory and checked reachability from every
  area. Verified source ranges against unchanged files at the reviewed
  revision. To check the dormant candidates, search tracked source and
  service resources, including the declaring files.

```sh
git grep -n -E 'EntropyServer|NetworkEntropySource|EntropySource|EntropyPool|GameCoach|SocketChangeRequest|INetCommandHandler' 8edb18cf5 -- '*/src/*'
```

The [review follow-up](https://github.com/the-grognard-codes/moles-under-the-pitch/pull/795)
also checked dependencies that need no explicit import. Run these searches
from the repository root against the same revision.

```sh
git grep -n -F 'getServer()' 8edb18cf5 -- 'ffb-server/src/main/java/com/fumbbl/ffb/server/step/*bb2025/*' 'ffb-server/src/main/java/com/fumbbl/ffb/server/match/*'
git grep -n -F 'new JdbcObsoleteSavedTeamStore' 8edb18cf5 -- 'ffb-server/src/main/java/com/fumbbl/ffb/server/team/*'
```

Three Rules Steps use the native recorder through the host. Another Step
and 31 generators use its debug log. Presentation constructs a block preview
through the host, and the application uses the same pattern for transfer
validation. The Teams cleanup entry point constructs a Persistence store
in the same package. These findings expand the violation list without
changing any file's owner or the import counts.

## Validation

### Browser verification and fixture coverage

On `531bcede9`, [interaction shard 1](https://github.com/the-grognard-codes/moles-under-the-pitch/actions/runs/50177509495/job/154741975248)
failed the Sidestep placement check in `browser-client/test/skill-prompts-ui.mjs`
at line 225. The prompt overlapped its player's marker or artwork when
`assertClear` measured it. The [same shard passed on retry](https://github.com/the-grognard-codes/moles-under-the-pitch/actions/runs/50177509495/job/154787576173)
without a code change. The cause of the intermittent overlap is unknown.
The browser workflow, validation scripts, client, site and assets were
unchanged from `8edb18cf5`.

All 24 shard 1 runners passed locally on both revisions in Playwright's
Chromium headless shell.
On Windows the site build needed the copy fallback described below on
both revisions. Running the hosted suites and interaction shards separately
on the PR head covered 44 hosted cases and 76 interaction runners without
skips. Both coverage gates accepted the five reports. Static delivery passed.

The fixture now checks 28 classifications, including `GameState`, the host
and the only Rules Step that imports `FantasyFootballServer`. When a
temporary map omitted the host from the transport rule, the fixture at
`531bcede9` still passed. The expanded fixture caught the incorrect
assignment to the shared engine. All four tests passed with the published map.
The rerun reproduced all 114 reclassifications and every cell of the
[import matrix](engine-structure-review.md#observed-imports-and-cycles).

### PR #795 follow-up

- All four [diagnostic tests](../../tools/diagnostics/engine-review/report.test.mjs)
  passed locally, both independently and as part of the updated command in
  the [local review job](../../.github/workflows/maven-verify.yml). The fixture
  checks ownership of the cleanup entry point and store, both preview callers
  and the Steps. CI imposes no threshold on production imports or cycles.
  Actionlint 1.7.12 passed on all workflows.
- Repeating the reviewed range produced identical JSON. Both ranges gave the
  same inventory, scopes and baseline. Verified the map hashes, all 114
  reclassifications, every matrix cell, 386 source line ranges and 62 local
  links. The call sites above were also checked against `8edb18cf5`.
- Static delivery passed again with the Windows copy fallback described
  below, including the 32 asset tests, 672 browser unit tests, 13 site
  tests and dev and prod Hosting verification. The report now uses LF
  like the other specs. `git diff --check` passed.
- The site browser command completed the hosted suites and interaction
  shard 1. Stopped its duplicate run of shard 2 because shards 2–4 were
  running separately with isolated Vite caches and Chromium headless shell.
  A playback assertion initially saw an empty dice overlay. It passed in
  isolation on both revisions and on a full rerun of shard 4 without changes.
  The local static and browser coverage gates accepted all five reports,
  covering 44 hosted cases and 76 interaction runners with no skips.
- On Windows the updated diagnostic command passed 88 of 91 tests. Its three
  failures also occurred in the base command (84 of 87 passed). Windows
  denied a symbolic link, a hard link and Git shell startup for a shallow
  clone fixture. On both revisions, 72 of 76 other review tooling tests
  passed and four could not start Bash. The computer player suite passed
  80 of 96 on both revisions. Windows blocked directory metadata lookups
  and child process cleanup. The rerun used Node's `--test-force-exit`
  to exit after all cases reported.
- The 25 build tooling checks, 21 shard tooling checks and three persistence
  tooling tests passed. Both Maven commands below, the focused server build,
  four native shards and the separate game service build all reproduced
  the dependency JAR failure on the base. The native coverage gate rejected
  the failed shards on both revisions. The worker could not start Bash
  for deployment script syntax checks or access Docker for MariaDB.

### Original investigation

- Static delivery passed locally. Asset checks passed 32 tests and checked
  594 assets. The BB2025 source audit, 672 browser unit tests, site check,
  13 site tests, environment verification, dev and prod Hosting assembly and
  artifact verification, and the static gate with the local results passed.
  No artifacts were deployed.
- Windows required Node's preserve-symlinks flags. The unmodified base
  encountered `EPERM` on hard links in the asset fixture and on parent
  directory metadata during recursive site copies. Retried with a temporary
  checkout-local copy fallback for those operations. Assertions and product
  sources were unchanged.
- `npm run test:browser --prefix site` and the fourth interaction shard
  rerun together covered all 44 hosted cases in 13 suites and all 76
  interaction runners with no skips. The static coverage gate accepted
  all five local reports. This includes live play, replay and reconnect
  fixtures. No live service or deployment was involved.
  The cadence runner's default evidence path was outside the checkout.
  Set `CADENCE_EVIDENCE` inside the checkout. Chromium also exited during
  a computer-selection screenshot on one retry. Both cases passed on the
  clean base with local evidence paths. The entire fourth shard passed
  with Playwright's Chromium headless shell.
- `mvn test` and `mvn clean install` both failed during `ffb-common`
  compilation. Reproduced on clean `8edb18cf5` with Maven 3.9.9 and
  Temurin 21.0.11. Windows denied Java's real-path lookup when closing a
  dependency JAR. A supplemental run with a temporary JDK 21 compiler
  adapter and Mockito agent reached the common tests. Seventeen passed
  and both `ScannerTest` cases failed when ClassGraph could not resolve
  the working directory. This also reproduced on the clean base. The
  remaining modules (`ffb-tools`, `ffb-server` and `ffb-statetest`) did
  not run because the reactor stopped at `ffb-common`. The cited MariaDB
  scenarios are source evidence only. They require the server test build
  and a provisioned test database.
- The supplied discussion and local [parent decisions](game-engine-review-adr.md),
  [Java backlog](java-modernization-inventory.md) and [entropy audit](../reviews/2026-11-09-concurrency-audit.md)
  provided issue context. Live discussion and blocker state could not be
  independently refreshed because the worker's GitHub CLI lacked credentials.

The [local map](game-engine-review-adr.md#scope-and-deliverables) links the
report and outcome. The dispatcher owns the PR references to #790 and #550,
the resolution evidence and the closed-decision pointer on the GitHub map.
No issue closure or external write is claimed.
