# What protects BB2025 behavior during engine separation?

[Assessment #786](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/786) for the [#550 strategy review](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/550) · [Review map](game-engine-review-adr.md#scope-and-deliverables) · [Reproduction](#reproduce-the-measurement)

**Start with small moves where tests already pin the outcome.** A change to who owns a prompt, when a die is consumed or what survives a restart needs a focused example before the code moves. The clearest warning is passing. All three complete matches passed format-4 parity. Between them they made **zero throws**. A broken interception outcome could survive all three, while [BallAndFoulActionsTest:44–57] distinguishes the interceptor taking possession from the intended receiver catching a declined interception.

Reviewed [`8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9`](https://github.com/the-grognard-codes/moles-under-the-pitch/tree/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9) on 2026-12-16. The [delta from #785's source revision](https://github.com/the-grognard-codes/moles-under-the-pitch/compare/c8aa8a009...8edb18cf5) contains the review documents and diagnostic only. All measurements below use the later revision. This is evidence for [#792](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/792). It leaves the strategy and release policy open.

## Minimum protection before each change

| Proposed change | Minimum evidence on both sides of the change | Stop and add protection when… |
| --- | --- | --- |
| Class or package move, unchanged contract | Compile the reactor. Compare the actual BB2025 key → implementation inventory in [Bb2025RegistrationTest:30–68] and ambiguity rejection in [ScannerTest:11–25]. Account for each intentional name change, instantiate via the real factory and run a fixed-input example from the affected row below. For a stored type, load a pre-move suspended example and compare its next decision and outcome. | A key, factory, serialized identity or fallback changes unexpectedly, or the only evidence is discovery. Updating the expected class name alone would mask a dispatch change. |
| Split a Step or change a sequence | First capture the native command and fixed rolls for success and failure, each optional accept/decline, wrong actor, reroll and turnover that the split can affect. Assert next Step/label, remaining dice, prompt owner, legal choices, resources, pitch, ordered reports and phase markers. Save at each new pause and resume to the same next result. [GameStateExecuteStepTest:192–254] checks forwarding and labels. [SecretWeaponDecisionTest:63–99] illustrates a real pending choice. | A continuation can repeat a roll, refund a declaration, skip a cleanup, publish the wrong result or change an untested branch. Add a specific example for that branch before splitting. |
| Change the engine/application boundary | Keep the native checks. Trace the server offer through accepted and rejected requests, both coaches, spectator, records, keyframe reduction and cold recovery. Assert staged versus confirmed placement, one durable commit, no publication on rollback, retry after uncertain commit with no second outcome, and restoration without re-execution. Check worker ownership, latency and stored-format compatibility. | Only in-memory writes or same-run projections have been compared. Require the isolated database contracts, recovery and performance evidence for the affected seam. [V2RuntimeIntegrationTest:141–149] is an opt-in example. |

These conditions follow [worker ownership](../adr/0006-single-engine-worker.md), [turn ordering](../adr/0007-server-owned-turn-sequence-presentation.md), [staging](../adr/0008-staged-placements.md), [V2](../adr/0012-versioned-browser-protocol.md), [application seams](../adr/0013-application-seams.md) and [format 4](../adr/0014-match-state-records-and-live-sync.md). A move that also changes a pause or boundary inherits the stronger checks. Coordinate persistence with [#791](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/791) and worker budgets with [#793](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/793).

## Execution by area

Each cell is **executable source lines / bytecode branches**, two counts. Total is the denominator for each count. Server and State are separate Surefire runs. Tests is the union including Common. The three numbered columns are separate JVMs outside Surefire. Seeds is their union. **Seeds only** counts hits beyond Tests. **Neither** counts lines and branches that all runs missed. For example, a new edge on an already hit line increases only the second number. JaCoCo merged the probes before counting. Adding columns would double count.

Across this sample, Tests reached **11,183 of 19,019 lines (58.8%)** and **4,782 of 10,882 branches (43.9%)**. The seeds reached 6,488 lines and 2,403 branches, adding just **43 lines and 48 branches**. Together they left 7,793 lines and 6,052 branches untouched. Adding State to Server contributed 1,054 lines and 598 branches. The percentages measure execution only.

| Area | Total | Server | State | Tests | 43 | 44 | 45 | Seeds | Seeds only | Neither |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| Activation | 1547/833 | 937/344 | 841/303 | 958/356 | 802/269 | 813/277 | 808/272 | 826/285 | 8/4 | 581/473 |
| Special | 3809/2130 | 1002/352 | 1019/384 | 1342/499 | 371/87 | 371/87 | 371/87 | 371/87 | 0/2 | 2467/1629 |
| Movement | 1950/1342 | 1436/680 | 1327/549 | 1478/731 | 1180/464 | 1211/486 | 1205/484 | 1213/492 | 13/14 | 459/597 |
| Injury | 2449/1279 | 693/281 | 570/238 | 810/337 | 448/185 | 485/205 | 484/206 | 509/217 | 11/11 | 1628/931 |
| Blocks | 2620/1499 | 1985/759 | 1391/544 | 2091/823 | 1137/407 | 1156/437 | 1085/375 | 1163/443 | 9/10 | 520/666 |
| Passes | 1845/1149 | 1219/566 | 1307/596 | 1443/700 | 223/50 | 339/112 | 315/116 | 353/129 | 0/0 | 402/449 |
| Fouls | 586/340 | 407/166 | 281/101 | 409/167 | 191/73 | 312/124 | 194/75 | 312/124 | 2/3 | 175/170 |
| Kick-off | 1626/889 | 1142/434 | 1243/468 | 1286/528 | 583/188 | 623/190 | 744/259 | 828/293 | 0/3 | 340/358 |
| Inducements | 1308/524 | 396/95 | 423/96 | 426/100 | 382/80 | 382/80 | 382/80 | 386/86 | 0/0 | 882/424 |
| Turn | 220/119 | 219/95 | 214/87 | 219/101 | 143/58 | 143/58 | 143/57 | 143/58 | 0/0 | 1/18 |
| Drive | 504/474 | 390/276 | 370/262 | 418/304 | 172/115 | 172/117 | 172/117 | 172/118 | 0/0 | 86/170 |
| Match | 555/304 | 303/136 | 212/70 | 303/136 | 200/60 | 210/67 | 200/61 | 212/71 | 0/1 | 252/167 |

The [counting script and exact area selectors](../../tools/diagnostics/engine-review/rules_coverage.py) partition selected server sources by first matching prefix. They include the relevant BB2025 and shared Steps, selected sequence generators, injury implementations, inducement handlers and two result/concession helpers. The block group includes both spellings of the multiple-block package. Special includes bombs, punts, team-mate actions and selected extraordinary moves and blocks. Shared catch/scatter/throw-in code counts with passes even when triggered by a loose ball. [StepEndTurn:315–438] routes several outcomes. For this revision the script assigns its terminal choices to Match, scoring, send-offs and half transitions to Drive, and the remaining control and serialization to Turn. This attribution locates code. Several runtime phases can call the same lines.

**Scope limit.** The denominators omit the rest of the application and engine, including shared model calculations, other skills, mechanics and generators, transport, presentation and persistence. Code outside the selectors is unmeasured by area even when called. Only the Surefire forks and the three explicit engine JVMs have JaCoCo data. For example the separate restore process in [RecoveryScenariosTest:304–318] is checked by its parent but has no probes here. A line counts with any instruction hit. Branches cover compiled conditionals and switches, exclude exception edges and say nothing about all combinations, order, frequency or correctness. Construction and serialization alone can count. [Bb2025RegistrationTest:35–48] even constructs Steps to inventory them.

## What the three matches actually did

The [driver at the measured revision][driver] uses Bogruk on both sides. It tries to force one home Pass in seed 43 and can choose `endAction`. The [verifier][verifier] checks record and native ordering, announcements, cursor/gate consistency, reduction against the same run's spectator view, keyframes and full time. The [capture][capture] supplies a successful write callback. The script also checks aggregate section removals, a player leaving the pitch and agreement with the run's own score. There is no fixed correct result or comparison between builds here.

| Seed, home first | Revisions / native outcomes / keyframes | Player actions / dodge / rush / block rolls | Fouls / argue rolls / injury reports | Turnovers / touchdowns | Kick-off results in order |
| --- | ---: | ---: | ---: | ---: | --- |
| 43 Human–Orc | 1120 / 3103 / 35 | 265 / 48 / 32 / 44 | 1 / 0 / 78 | 10 / 2 | Brilliant Coaching ×4 |
| 44 Orc–Human | 939 / 2701 / 30 | 207 / 34 / 36 / 50 | 5 / 3 / 94 | 14 / 1 | Brilliant Coaching, Pitch Invasion, Dodgy Snack |
| 45 Human–Orc | 1103 / 3056 / 35 | 252 / 48 / 23 / 42 | 2 / 0 / 84 | 13 / 2 | Brilliant Coaching, Solid Defence, Cheering Fans, Charge |

Counts use occurrences of native report IDs, including repeated reports for the same injury, and presentation markers for turnovers and touchdowns. All three recorded 32 turn starts, two `startHalf` reports, one MVP report and one winnings report. Revision counts include the initial record at zero. In the notes below **44 r805** means seed 44, record revision 805.

JUnit has its own seeded tests. [Format4ParityTest:19–68] uses seed 43 with a different decision loop, a 256-decision cap, gate privacy, revision increments, repeat rejection and full time. [CompactMatchSnapshotTest:58–66] runs 103 and 107. It [requires actual pass, block and injury reports][snapshot] and checks restored continuation. Those hits belong to Tests. Neither fixture establishes every roll's correct target or consequence.

## Which outcomes would fail a test?

**Asserted** means a checked expectation would detect the described change with the fixture inputs. **Weak** means the cited check can stay green if that detail changes. I traced the named tests, searched the Java test sources for the corresponding effects and compared their execution with the record stream. “No assertion found” is bounded by that review. It does not exclude indirect failures. No mutation score was measured.

| Area | Asserted example | Exercised with weaker protection |
| --- | --- | --- |
| Activation | [BallAndFoulActionsTest:127–147] spends the last team reroll and restores movement on Bone Head success, but leaves the failed Loner confused. [SetupSessionMovementTest:673–701] keeps seven declarations spent after switching and restart. | A nonempty action list after Loner failure does not specify every legal next actor or option. |
| Movement | [CoreTurnActionsTest:55–86] accepts a six-square route once, ignores its retry and ends at (7, 1) after the dodge reroll. | [MovementChecksTest:128–140] pins the failed pickup stop at (9, 7) but looks for the report name only. Its target or modifiers could be wrong. |
| Blocks | [BlockTest:48–103] checks Both Down with and without Block. The skilled attacker stays standing. [BallAndFoulActionsTest:149–160] checks Tackle against Dodge. | Both Down accepts either prone or stunned for the fallen player, so changing between those states can pass that check. |
| Passes and hand-offs | [BallAndFoulActionsTest:230–265] checks receiver, used allowance in both orientations and a declined failed-pass reroll switching teams. [HandOffTurnoverTest:32–114] distinguishes ground, opponent and team-mate catches. | [SetupSessionMovementTest:51–78] checks shared passing guidance, privacy and nonempty ranges. Agreement across views alone permits a common wrong range. |
| Fouls | [FoulBribeFlowTest:62–91] tests use on 6 and 1 and refusal, standing versus banned, actor, balance and exact retry across reloads. [BallAndFoulActionsTest:60–77] pins a banned carrier's bounce to (7, 6). | [BallAndFoulActionsTest:266–276] checks foul consumption and removal of the offer, without checking the opponent's resulting injury. |
| Kick-off | [RecoveryScenariosTest:62–103] checks four Quick Snap selections, one adjacent move, wrong actor, no repeat and restart at the confirmed base. [NativeRuleFlowTest:33–39] expects one Get the Ref bribe per team. | [DriveTrackerMatchTest:110–123] checks report kinds and tracker history. The set of report names alone cannot distinguish duplicate rolls or a wrong affected player. |
| Injury | [ApothecaryStunRecoveryTest:24–43] checks the saved KO misses the next own turn before going prone and becoming active. [BallAndFoulActionsTest:189–201] distinguishes Thick Skull stun from the tested KOs. | [BallAndFoulActionsTest:162–178] checks the away apothecary, available choice and resource spend. Two identical casualty rolls do little to distinguish the final old/new selection. |
| Inducements | [RiotousRookiesTest:53–90] fixes roll order, counts 4/6/7/3, team ownership, 20 IDs and ordered add-player commands. | It directly starts the Step after granting the inducements. The same checks could pass with a wrong pre-game cash award or purchase order. |
| Special actions | [TeammateActivationTest:147–177] checks pending trait restore, dice left and that Always Hungry waits until targeting. | [BallAndFoulActionsTest:278–289] checks picked-up state, forbidden range, allowance and release, without fixing the landing square or final posture. |
| Turn | [NativeRuleFlowTest:93–123] distinguishes an old stun recovering to prone from a new stun persisting after restore. | [Format4ParityTest:46–66] can reach full time with a wrong cause for one turnover if both views derive it identically. |
| Drive and half | [RerollAccountingTest:124–146] keeps six rerolls through an ordinary turn, expires three after scoring and resets to two at half. [CompactMatchSnapshotTest:565–612] pins touchdown before the cleanup gate and a single deferred halftime after restart. | [RecoveryScenariosTest:189–215] requires some exhausted player, setup, retry and terminal snapshot equality. A different exhausted player or count can satisfy those checks. |
| Match end | [SetupSessionConcessionTest:113–133] checks stale rejection, opponent ahead, a terminal record, duplicate acceptance and rejection of a second request. | A relative score and terminal view allow a different winning margin or payout. [DriveTrackerMatchTest:113–117] requires a score and full time without prescribing the exact final totals. |

## How far the seeds can protect a change

[Cross-build comparison #787](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/787) is a separate investigation. **Today the driver only compares within one build.** The middle column describes potential protection **if** #787 first proves repeatable inputs, controlled dice, aligned decisions, useful first divergence and detection of a deliberate change. Compare the indicated outputs explicitly. A new policy choice can change the rest of a match, and an internal branch with no compared effect can change silently. Even exact agreement can preserve a pre-existing error. Diagnostic comparison must stay separate from product replay and recovery.

The first column distinguishes unique execution from a missing expectation on a shared path. **Extra** means at least one new line or branch beyond all tests. **Shared** means zero new lines and branches. A cited record demonstrates a concrete case for which I found no independent test pinning the stated detail. **Neither** names executable code with zero hits in both groups, including opportunity-dependent or optional rules whose availability in the current rosters needs separate verification. **Unmeasured** identifies a further question that these observations cannot settle.

| Area and seed evidence without a corresponding expected outcome | Conditional use of #787 | Neither reached / still unmeasured |
| --- | --- | --- |
| **Activation · extra.** 45 r269–270 failed a Blitz target confusion roll and its reroll. Only 45 reached the failed target path pushing end-movement with end-player-action in [StepSelectBlitzTargetEnd:115–118]. | Compare consumed action, cleared actor, next offer and reroll count after that failure. | Neither serialized populated Blood Lust status/action in [StepBloodLust:108–116]. Unmeasured across all trait and allowance combinations. |
| **Movement · extra.** 43 r899 and 44 r252 reported Break Tackle would not help. 44 and 45 also marked it used. [StepMoveDodge:422–425] and [StepMoveDodge:547–549] had no test hits. | Compare modifier, use flag, path continuation and die sequence for those dodges. | Neither tried Break Tackle plus Diving Tackle before a reroll in [StepMoveDodge:451–461]. Route planner equivalence across other square layouts is unmeasured. |
| **Blocks · extra.** 44 r814 included a throw-in. Only 44 cleared the pushed carrier's ball and supplied the throw-in coordinate in [StepPushback:198–206]. [CrowdPushTest:24–52] checks a different crowd-injury modifier. | Compare player removal, ball origin, direction, landing and next owner. Ordinary follow-up track numbering also gained lines at [StepFollowup:202–203]. | Neither executed the indexed reroll body at [StepBlockRollMultiple:437–446]. Exhaustive assist and chain-push geometries are unmeasured. |
| **Passes · shared.** 43 r44 declared, r45 ended the action and removed `passing`. No seed threw or handed off the ball. No extra throwing behavior was found. 44/45 had 8/6 catch reports. The [fallback][driver] and [StepCatchScatterThrowIn:552–560] explain why this group can be hit. | Check declaration, public guidance removal and loose-ball handling only. No evidence for flight, interception or pass turnover. | Neither set the easy-intercept minimum to two and cleared modifiers in [StepIntercept:202–215]. The full target/weather matrix is unmeasured. |
| **Fouls · extra.** 44 r758/805/860 argued on 5/6/2. Only 44 reached the successful bypass of bribes at [StepBribes:199–221]. | Compare the successful roll, skipped bribe, ejection outcome and turn change. No seeded bribe-spend decision. | Neither rolled a chainsaw foul in [StepFoulChainsaw:118–127]. All referee and inducement combinations remain unmeasured. |
| **Kick-off · extra edges.** 44 r513 reported one Pitch Invasion target. 44 adds both standing/on-field filter alternatives in [StepApplyKickoffResult:968–996]. 45 adds the other in-bounds outcome during Charge at [StepApplyKickoffResult:862–871]. | Compare selected IDs, allowed players, resulting stuns, placements and next actor for the six observed results. No Quick Snap in the seeds. | Neither took the empty Solid Defence advance at [StepApplyKickoffResult:468–474]. Disconnection during staged redeployment is outside these seed observations. |
| **Injury · extra.** Only 44/45 ran [UtilServerInjury:111–114] to interpret serious injury. 45 r790 recorded a fatal failed dodge (state 8, [PlayerState:14–17]). The [label test][label] starts with a dead player. | Compare armour, injury, casualty roll, affected player, removal and reported severity. Do not infer that a decision was taken from entering the apothecary Step. | Neither raised a replacement at [StepApothecary:414–429]. The space of modifier and apothecary orderings is unmeasured. |
| **Inducements · shared.** At r0 all reported 55,000 free petty cash for Human, including away in 44. [StepPettyCash:42–57] computes the side and amount. No additional buying path was found. | Check the initial beneficiary and value if the comparison includes revision zero. No evidence for arbitrary spend, stack or refund behavior. | Neither applied a Weather Mage change in [StepWeatherMage:57–59]. Competition-specific treasury and availability settings are unmeasured. |
| **Special · extra edges only.** All added two branches at the Projectile Vomit eligibility check, [StepProjectileVomit:102–118]. None entered its effect on line 103 or reported a vomit roll. There was no seeded throw/kick team-mate, bomb or punt resolution to compare. | Detect an unintended special action during normal play. Give no positive credit for resolving it. | Neither rolled the Always Hungry escape at [StepAlwaysHungry:157–181]. Special rosters and interacting optional traits are unmeasured as a matrix. |
| **Turn · shared.** 32 starts per match and 10/14/13 turnovers. No independent check pins those exact sequences or their cause-by-cause ordering through [StepEndTurn:346–390]. | Compare actor, number, turnover cause, marker ordering and live options on this schedule. | Neither restored a nonempty failed-bribe set in the turn Step at [StepEndTurn:1132–1135]. Stale mode checks have missed edges in [EndTurnCommandValidator:16–32]. Real clock/network races are unmeasured. |
| **Drive · shared.** 45 r609 recovered one KO on 4 and left one out on 3, with zero modifiers. [StepEndTurn:691–699] applies [StepEndTurn:839–854]. The tracker check does not pin this pair of outcomes. | Compare score, next kicking side, recovery list, setup eligibility and first offer at these drive boundaries. | Neither restored a transformed player in [StepEndTurn:683–688]. Recovery under changed configuration is unmeasured. |
| **Match · extra edge.** 45 reached three of four edges in MVP exclusion after the fatality, [StepMvp:213–221]. Home/away winnings were 40k/40k, 40k/30k, 40k/40k. No payout assertion was found for [StepWinnings:47–79]. | Compare full time, terminal score, awards and payout reports if included. No seeded concession or failed commit. | Neither rolled or scored a penalty shootout in [StepPenaltyShootout:81–110]. Actual terminal database rollback/publication is unmeasured locally. |

## Priorities for the strategy review

1. **Protect irreversible or duplicated outcomes first.** A second score, skipped turnover, re-spent bribe or lost terminal receipt crosses turns and survives reconnect. Before changing a boundary, pair a forced score/cleanup and a failed action with cold restore, retry and database fault cases. The turn sample misses only one line yet misses 18 branches. Include a failed bribe pending at save.
2. **Protect changes of control and resource use before splitting Steps.** Freeze the failed Blitz, Break Tackle decision, crowd throw-in, successful argument, serious injury, interception and kick-off target filters with explicit expected effects. A general match comparison offers no throw and adds only guard coverage for some special actions.
3. **Target the roster and option gaps when touched.** Before moving behavior in the low-coverage groups, establish which variants are supported and reachable, then pin spending, unusual skill continuations and match awards. Check reachability before treating unexecuted code as dead. A package-only move can proceed independently where its narrower prerequisites above hold.

## Inventory reconciliation

I joined the fresh Surefire XML by fully qualified suite name to [the four native lists][manifest]. Server reported 138 suites, 922 cases and 9 skips. State reported 50 suites, 271 cases and 4 skips. Common adds 8 suites and 19 passing cases outside the native manifest. **1,199 passed, 13 skipped, zero failures or errors.** The two zero-case suites are separate from the skipped cases.

| Manifest partition | Suites | Cases including skips | Skips | Empty suites |
| --- | ---: | ---: | ---: | ---: |
| 1 | 50 | 281 | 3 | 2 |
| 2 | 48 | 237 | 3 | 0 |
| 3 | 49 | 333 | 2 | 0 |
| 4 | 41 | 342 | 5 | 0 |

All 188 entries appeared exactly once with no extras. The [allowed reasons][allowed] matched. Ten skipped cases need database fixtures. The others require the opt-in viewer-expiry run, copy workload or retained recovery artifact. `CompactMatchStoreTest` and `JdbcPublicationMariaDbTest` were empty without database settings. The [native validation][validation] checks inventory, results and specific exceptions. The [CI gate][gate] requires the four reports and successful dependencies. I grouped the local module results by manifest, independently of the four CI jobs. Neither the gate nor suite counts establish behavior coverage.

To reconcile, read `TEST-*.xml` under each module's `target/surefire-reports`. For each shard, look up each class in the combined Server/State XML by `testsuite@name`, sum `tests`, `skipped`, `failures` and `errors`, and count zero-test suites. Check skipped case name and first reason line (fall back to `skipped@message`) against `allowedSkips`, and zero-test names against `allowedEmptySuites`. Compare the sorted concatenated shard lists with the sorted XML names including multiplicity.

[manifest]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/tools/validation/native-shards.json#L3-L200
[allowed]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/tools/validation/native-shards.json#L201-L247
[validation]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/tools/validation/native-shard.ps1#L121-L178
[gate]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/.github/workflows/maven-verify.yml#L321-L333
[label]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-server/src/test/java/com/fumbbl/ffb/server/match/ApothecaryPresentationTest.java#L33-L38

## Reproduce the measurement

Use the reviewed sources, the [pinned toolchain](../../tools/target-build-toolchain.json) (Temurin 21.0.11+10, Maven 3.9.9), Node 26 (here 26.8.1), Python 3.10+ standard library and JaCoCo 0.8.14. Keep the linked counting script from this report available when measuring the older tree. Run from a clean root in PowerShell 7. Outputs stay under ignored `.tools` and module `target` directories. Stop on command failures, incomplete matches or JaCoCo class mismatch warnings. Do not reuse execution files from a different build.

### Test selection and inventory

Run the default Surefire inventory in Common, Server and State. Tools has no tests. This includes every focused selector named above and the full state harness. The [server exclusions][exclusions] are the [six measurement suites][measurements]. There is no coverage filter by test name. A focused repeat, for example `./tools/target-build.ps1 test -Module ffb-statetest -Test 'BlockTest,CoreTurnActionsTest,FoulBribeFlowTest,SecretWeaponDecisionTest'`, is useful for tracing but must stay outside the measured union.

```powershell
./tools/bootstrap.ps1 -JavaHome $env:JAVA_HOME
npm ci --prefix browser-client
$d = "$PWD/.tools/coverage"
New-Item -ItemType Directory -Force $d | Out-Null
$repo = 'https://repo.maven.apache.org/maven2/org/jacoco'
Invoke-WebRequest "$repo/org.jacoco.agent/0.8.14/org.jacoco.agent-0.8.14-runtime.jar" -OutFile "$d/agent.jar"
Invoke-WebRequest "$repo/org.jacoco.cli/0.8.14/org.jacoco.cli-0.8.14-nodeps.jar" -OutFile "$d/cli.jar"
$mvn = '.tools/apache-maven-3.9.9/bin/mvn.cmd'
$opts = @('-B','-ntp','-s','.mvn/settings.xml','-gs','.mvn/settings.xml',"-Dmaven.repo.local=$PWD/.tools/repository")
$agent = "-javaagent:$d/agent.jar=includes=com.fumbbl.ffb.*"
& $mvn @opts -pl ffb-common,ffb-tools,ffb-server -am clean install "-DargLine=$agent,destfile=target/coverage.exec"
& $mvn @opts -pl ffb-statetest clean install -DforkCount=3 ('-DargLine=' + $agent + ',destfile=target/state-${surefire.forkNumber}.exec')
```

The arguments mirror [target-build.ps1][build] with a Surefire `argLine` for per-module data. The commands above assume a normal Windows checkout with no spaces in the path. On this restricted Windows worker, parent-directory metadata access failed during JDK archive close and ClassGraph discovery. I used an uncommitted Maven compiler launcher invoking the pinned JDK's compiler API with Java 21 source/target and JARs for directory classpaths, loaded Byte Buddy at startup, and used normalized existing checkout paths when ClassGraph's real-path lookup was denied. Node used `--preserve-symlinks --preserve-symlinks-main`. I retained the first three modules from the reactor install and restarted State from clean with three forks and a localhost-only JDK hosts file to avoid repeated [reachability timeouts][rng]. No source, scenario or assertion was edited for these accommodations. Treat timings and exact hit counts as local observations. Scheduling, unordered choices, timing paths and uncontrolled dice can vary.

### Seed selection and capture

Use the server test classpath from that build. This makes an ignored copy of [the driver][driver] at the same directory depth, redirects its one sibling import, adds one agent per engine and logs verified records. It retains the original seed order, arguments, policies, forced Pass attempt, budgets and assertions.

```powershell
[xml]$suite = Get-Content ffb-server/target/surefire-reports/TEST-com.fumbbl.ffb.server.Bb2025RegistrationTest.xml -Raw
$env:FFB_STATE_SYNC_CLASSPATH_FILE = "$d/classpath.txt"
($suite.testsuite.properties.property | Where-Object name -eq 'java.class.path').value | Set-Content $env:FFB_STATE_SYNC_CLASSPATH_FILE
$src = Get-Content tools/validation/format-4-parity.mjs -Raw
$src = $src.Replace("'./format-4-parity-verifier.mjs'", "'../../tools/validation/format-4-parity-verifier.mjs'")
$src = $src.Replace('jvmArguments: [', 'jvmArguments: ["-javaagent:.tools/coverage/agent.jar=includes=com.fumbbl.ffb.*,append=false,destfile=.tools/coverage/" + seed + ".exec", ')
$src = $src.Replace('verifier.accept(response.format4);', 'verifier.accept(response.format4); appendFileSync(".tools/coverage/"+seed+".ndjson", JSON.stringify(response.format4.record)+"\n");')
"import {appendFileSync} from 'node:fs';" + $src | Set-Content "$d/parity.mjs"
43..45 | ForEach-Object { [IO.File]::WriteAllText("$d/$_.ndjson", '') }
node "$d/parity.mjs"
```

Each line contains a JSON-encoded record string. Parse each line twice. Count `outcomes[].reportList.reports[].reportId` for `playerAction`, `dodgeRoll`, `goForItRoll`, `blockRoll`, `passRoll`, `foul`, `argueTheCall`, `injury` and `kickoffResult`. Inspect the latter's `kickoffResult` field. Count `presentation[].kind` separately and inspect `decision.logPresentation.action.kind` and `patch.removeSections` at a given revision. Missing lists count as empty. For example, run the following from the root to audit the record evidence.

```python
from collections import Counter
import json
from pathlib import Path

for seed in (43, 44, 45):
    lines = Path(f".tools/coverage/{seed}.ndjson").read_text(encoding="utf8").splitlines()
    rows = [json.loads(json.loads(line)) for line in lines]
    assert [row["revision"] for row in rows] == list(range(len(rows)))
    assert rows[-1]["kind"] == "FULL_TIME"
    reports = [(row["revision"], report) for row in rows for outcome in row["outcomes"]
               for report in (outcome.get("reportList") or {}).get("reports", [])]
    print(seed, Counter(r["reportId"] for _, r in reports))
    print(Counter(m["kind"] for row in rows for m in row["presentation"]))
    print([(i, r["kickoffResult"]) for i, r in reports if r["reportId"] == "kickoffResult"])
    if seed == 43:
        for row in rows[44:46]:
            print(row["decision"], row["patch"]["removeSections"])
```

### Comparable counters

Report against the same production bytecode for every input. This run had one Common, one Server, three State and three match sessions. The merged test and seed XMLs had five and three respectively, and the final union had eight. The script uses JaCoCo XML `sourcefile/line` counters, writes the table to stdout and a per-line audit to `lines.tsv` with the branch denominator and a hit flag / covered branch count per run. Inspect cited lines there. `union` combines all probes, so `union − tests` gives the seed increment even where both groups reach different edges of the same condition.

```powershell
function Write-RulesReport([string]$Name, [string[]]$Inputs) {
    java -jar "$d/cli.jar" report @Inputs --classfiles ffb-server/target/classes --classfiles ffb-common/target/classes --xml "$d/$Name.xml"
    if ($LASTEXITCODE) { throw "Failed to generate $Name" }
}
$server = 'ffb-server/target/coverage.exec'
$state = (Get-ChildItem ffb-statetest/target/state-*.exec).FullName
$tests = @('ffb-common/target/coverage.exec', $server) + $state
$seeds = 43..45 | ForEach-Object { "$d/$_.exec" }
Write-RulesReport server $server
Write-RulesReport state $state
Write-RulesReport tests $tests
43..45 | ForEach-Object { Write-RulesReport $_ "$d/$_.exec" }
Write-RulesReport seeds $seeds
Write-RulesReport union ($tests + $seeds)
python tools/diagnostics/engine-review/test_rules_coverage.py
python tools/diagnostics/engine-review/rules_coverage.py $d
```

[driver]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/tools/validation/format-4-parity.mjs#L17-L76
[verifier]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/tools/validation/format-4-parity-verifier.mjs#L15-L72
[capture]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-server/src/test/java/com/fumbbl/ffb/server/match/Format4ParityCapture.java#L9-L21
[snapshot]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-server/src/test/java/com/fumbbl/ffb/server/match/CompactMatchSnapshotTest.java#L121-L148
[exclusions]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-server/pom.xml#L33-L37
[measurements]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/tools/validation/measurement-suites.txt#L1-L6
[build]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/tools/target-build.ps1#L44-L78
[rng]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-server/src/main/java/com/fumbbl/ffb/server/util/rng/Fortuna.java#L61-L70

[BallAndFoulActionsTest:44–57]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-statetest/src/test/java/com/fumbbl/ffb/test/BallAndFoulActionsTest.java#L44-L57
[Bb2025RegistrationTest:30–68]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-server/src/test/java/com/fumbbl/ffb/server/Bb2025RegistrationTest.java#L30-L68
[ScannerTest:11–25]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-common/src/test/java/com/fumbbl/ffb/ScannerTest.java#L11-L25
[GameStateExecuteStepTest:192–254]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-statetest/src/test/java/com/fumbbl/ffb/test/GameStateExecuteStepTest.java#L192-L254
[SecretWeaponDecisionTest:63–99]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-statetest/src/test/java/com/fumbbl/ffb/test/SecretWeaponDecisionTest.java#L63-L99
[V2RuntimeIntegrationTest:141–149]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-statetest/src/test/java/com/fumbbl/ffb/test/V2RuntimeIntegrationTest.java#L141-L149
[StepEndTurn:315–438]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-server/src/main/java/com/fumbbl/ffb/server/step/bb2025/StepEndTurn.java#L315-L438
[RecoveryScenariosTest:304–318]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-statetest/src/test/java/com/fumbbl/ffb/test/RecoveryScenariosTest.java#L304-L318
[Bb2025RegistrationTest:35–48]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-server/src/test/java/com/fumbbl/ffb/server/Bb2025RegistrationTest.java#L35-L48
[Format4ParityTest:19–68]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-server/src/test/java/com/fumbbl/ffb/server/match/Format4ParityTest.java#L19-L68
[CompactMatchSnapshotTest:58–66]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-server/src/test/java/com/fumbbl/ffb/server/match/CompactMatchSnapshotTest.java#L58-L66
[BallAndFoulActionsTest:127–147]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-statetest/src/test/java/com/fumbbl/ffb/test/BallAndFoulActionsTest.java#L127-L147
[SetupSessionMovementTest:673–701]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-server/src/test/java/com/fumbbl/ffb/server/match/SetupSessionMovementTest.java#L673-L701
[CoreTurnActionsTest:55–86]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-statetest/src/test/java/com/fumbbl/ffb/test/CoreTurnActionsTest.java#L55-L86
[MovementChecksTest:128–140]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-statetest/src/test/java/com/fumbbl/ffb/test/MovementChecksTest.java#L128-L140
[BlockTest:48–103]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-statetest/src/test/java/com/fumbbl/ffb/test/BlockTest.java#L48-L103
[BallAndFoulActionsTest:149–160]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-statetest/src/test/java/com/fumbbl/ffb/test/BallAndFoulActionsTest.java#L149-L160
[BallAndFoulActionsTest:230–265]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-statetest/src/test/java/com/fumbbl/ffb/test/BallAndFoulActionsTest.java#L230-L265
[HandOffTurnoverTest:32–114]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-statetest/src/test/java/com/fumbbl/ffb/test/pass/HandOffTurnoverTest.java#L32-L114
[SetupSessionMovementTest:51–78]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-server/src/test/java/com/fumbbl/ffb/server/match/SetupSessionMovementTest.java#L51-L78
[FoulBribeFlowTest:62–91]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-server/src/test/java/com/fumbbl/ffb/server/match/FoulBribeFlowTest.java#L62-L91
[BallAndFoulActionsTest:60–77]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-statetest/src/test/java/com/fumbbl/ffb/test/BallAndFoulActionsTest.java#L60-L77
[BallAndFoulActionsTest:266–276]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-statetest/src/test/java/com/fumbbl/ffb/test/BallAndFoulActionsTest.java#L266-L276
[RecoveryScenariosTest:62–103]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-statetest/src/test/java/com/fumbbl/ffb/test/RecoveryScenariosTest.java#L62-L103
[NativeRuleFlowTest:33–39]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-server/src/test/java/com/fumbbl/ffb/server/match/NativeRuleFlowTest.java#L33-L39
[DriveTrackerMatchTest:110–123]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-server/src/test/java/com/fumbbl/ffb/server/match/DriveTrackerMatchTest.java#L110-L123
[ApothecaryStunRecoveryTest:24–43]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-statetest/src/test/java/com/fumbbl/ffb/test/ApothecaryStunRecoveryTest.java#L24-L43
[BallAndFoulActionsTest:189–201]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-statetest/src/test/java/com/fumbbl/ffb/test/BallAndFoulActionsTest.java#L189-L201
[BallAndFoulActionsTest:162–178]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-statetest/src/test/java/com/fumbbl/ffb/test/BallAndFoulActionsTest.java#L162-L178
[RiotousRookiesTest:53–90]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-statetest/src/test/java/com/fumbbl/ffb/test/RiotousRookiesTest.java#L53-L90
[TeammateActivationTest:147–177]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-statetest/src/test/java/com/fumbbl/ffb/test/TeammateActivationTest.java#L147-L177
[BallAndFoulActionsTest:278–289]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-statetest/src/test/java/com/fumbbl/ffb/test/BallAndFoulActionsTest.java#L278-L289
[NativeRuleFlowTest:93–123]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-server/src/test/java/com/fumbbl/ffb/server/match/NativeRuleFlowTest.java#L93-L123
[Format4ParityTest:46–66]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-server/src/test/java/com/fumbbl/ffb/server/match/Format4ParityTest.java#L46-L66
[RerollAccountingTest:124–146]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-statetest/src/test/java/com/fumbbl/ffb/test/RerollAccountingTest.java#L124-L146
[CompactMatchSnapshotTest:565–612]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-server/src/test/java/com/fumbbl/ffb/server/match/CompactMatchSnapshotTest.java#L565-L612
[RecoveryScenariosTest:189–215]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-statetest/src/test/java/com/fumbbl/ffb/test/RecoveryScenariosTest.java#L189-L215
[SetupSessionConcessionTest:113–133]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-server/src/test/java/com/fumbbl/ffb/server/match/SetupSessionConcessionTest.java#L113-L133
[DriveTrackerMatchTest:113–117]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-server/src/test/java/com/fumbbl/ffb/server/match/DriveTrackerMatchTest.java#L113-L117
[StepSelectBlitzTargetEnd:115–118]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-server/src/main/java/com/fumbbl/ffb/server/step/bb2025/blitz/StepSelectBlitzTargetEnd.java#L115-L118
[StepBloodLust:108–116]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-server/src/main/java/com/fumbbl/ffb/server/step/bb2025/shared/StepBloodLust.java#L108-L116
[StepMoveDodge:422–425]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-server/src/main/java/com/fumbbl/ffb/server/step/bb2025/move/StepMoveDodge.java#L422-L425
[StepMoveDodge:547–549]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-server/src/main/java/com/fumbbl/ffb/server/step/bb2025/move/StepMoveDodge.java#L547-L549
[StepMoveDodge:451–461]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-server/src/main/java/com/fumbbl/ffb/server/step/bb2025/move/StepMoveDodge.java#L451-L461
[StepPushback:198–206]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-server/src/main/java/com/fumbbl/ffb/server/step/bb2025/block/StepPushback.java#L198-L206
[CrowdPushTest:24–52]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-statetest/src/test/java/com/fumbbl/ffb/test/CrowdPushTest.java#L24-L52
[StepFollowup:202–203]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-server/src/main/java/com/fumbbl/ffb/server/step/bb2025/block/StepFollowup.java#L202-L203
[StepBlockRollMultiple:437–446]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-server/src/main/java/com/fumbbl/ffb/server/step/bb2025/mutliblock/StepBlockRollMultiple.java#L437-L446
[StepCatchScatterThrowIn:552–560]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-server/src/main/java/com/fumbbl/ffb/server/step/bb2025/shared/StepCatchScatterThrowIn.java#L552-L560
[StepIntercept:202–215]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-server/src/main/java/com/fumbbl/ffb/server/step/bb2025/pass/StepIntercept.java#L202-L215
[StepBribes:199–221]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-server/src/main/java/com/fumbbl/ffb/server/step/bb2025/foul/StepBribes.java#L199-L221
[StepFoulChainsaw:118–127]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-server/src/main/java/com/fumbbl/ffb/server/step/bb2025/foul/StepFoulChainsaw.java#L118-L127
[StepApplyKickoffResult:968–996]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-server/src/main/java/com/fumbbl/ffb/server/step/bb2025/kickoff/StepApplyKickoffResult.java#L968-L996
[StepApplyKickoffResult:862–871]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-server/src/main/java/com/fumbbl/ffb/server/step/bb2025/kickoff/StepApplyKickoffResult.java#L862-L871
[StepApplyKickoffResult:468–474]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-server/src/main/java/com/fumbbl/ffb/server/step/bb2025/kickoff/StepApplyKickoffResult.java#L468-L474
[UtilServerInjury:111–114]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-server/src/main/java/com/fumbbl/ffb/server/util/UtilServerInjury.java#L111-L114
[PlayerState:14–17]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-common/src/main/java/com/fumbbl/ffb/PlayerState.java#L14-L17
[StepApothecary:414–429]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-server/src/main/java/com/fumbbl/ffb/server/step/bb2025/shared/StepApothecary.java#L414-L429
[StepPettyCash:42–57]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-server/src/main/java/com/fumbbl/ffb/server/step/bb2025/start/StepPettyCash.java#L42-L57
[StepWeatherMage:57–59]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-server/src/main/java/com/fumbbl/ffb/server/step/bb2025/inducements/StepWeatherMage.java#L57-L59
[StepProjectileVomit:102–118]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-server/src/main/java/com/fumbbl/ffb/server/step/bb2025/block/StepProjectileVomit.java#L102-L118
[StepAlwaysHungry:157–181]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-server/src/main/java/com/fumbbl/ffb/server/step/bb2025/ttm/StepAlwaysHungry.java#L157-L181
[StepEndTurn:346–390]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-server/src/main/java/com/fumbbl/ffb/server/step/bb2025/StepEndTurn.java#L346-L390
[StepEndTurn:1132–1135]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-server/src/main/java/com/fumbbl/ffb/server/step/bb2025/StepEndTurn.java#L1132-L1135
[EndTurnCommandValidator:16–32]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-server/src/main/java/com/fumbbl/ffb/server/step/EndTurnCommandValidator.java#L16-L32
[StepEndTurn:691–699]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-server/src/main/java/com/fumbbl/ffb/server/step/bb2025/StepEndTurn.java#L691-L699
[StepEndTurn:839–854]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-server/src/main/java/com/fumbbl/ffb/server/step/bb2025/StepEndTurn.java#L839-L854
[StepEndTurn:683–688]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-server/src/main/java/com/fumbbl/ffb/server/step/bb2025/StepEndTurn.java#L683-L688
[StepMvp:213–221]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-server/src/main/java/com/fumbbl/ffb/server/step/bb2025/end/StepMvp.java#L213-L221
[StepWinnings:47–79]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-server/src/main/java/com/fumbbl/ffb/server/step/bb2025/end/StepWinnings.java#L47-L79
[StepPenaltyShootout:81–110]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-server/src/main/java/com/fumbbl/ffb/server/step/bb2025/end/StepPenaltyShootout.java#L81-L110
