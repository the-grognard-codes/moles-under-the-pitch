# What protects BB2025 behavior during engine separation?

[Assessment #786](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/786) for the [#550 strategy review](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/550) · [Review map](game-engine-review-adr.md#scope-and-deliverables) · [Reproduction](#reproduce-the-measurement)

**Start with small moves where tests already pin the outcome.** A change to who owns a prompt, when a die is consumed or what survives a restart needs a focused example before the code moves. The clearest warning is passing. All three complete matches passed format-4 parity. Between them they made **zero throws**. A broken interception outcome could survive all three, while [BallAndFoulActionsTest:44–57] distinguishes the interceptor taking possession from the intended receiver catching a declined interception.

Reviewed [`8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9`](https://github.com/the-grognard-codes/moles-under-the-pitch/tree/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9) on 2026-12-16. Remeasured on 2026-12-17 after reconciling the selectors with the Step registry. The [delta from #785's source revision](https://github.com/the-grognard-codes/moles-under-the-pitch/compare/c8aa8a009...8edb18cf5) contains the review documents and diagnostic only. All measurements below use the later revision. This is evidence for [#792](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/792). It leaves the strategy and release policy open.

## Minimum protection before each change

| Proposed change | Minimum evidence on both sides of the change | Stop and add protection when… |
| --- | --- | --- |
| Class or package move, unchanged contract | Compile the reactor. Compare the actual BB2025 key → implementation inventory in [Bb2025RegistrationTest:30–68] and ambiguity rejection in [ScannerTest:11–25]. Account for each intentional name change, instantiate via the real factory and run a fixed-input example from the affected row below. For a stored type, load a pre-move suspended example and compare its next decision and outcome. | A key, factory, serialized identity or fallback changes unexpectedly, or the only evidence is discovery. Updating the expected class name alone would mask a dispatch change. |
| Split a Step or change a sequence | First capture the native command and fixed rolls for success and failure, each optional accept/decline, wrong actor, reroll and turnover that the split can affect. Assert next Step/label, remaining dice, prompt owner, legal choices, resources, pitch, ordered reports and phase markers. Save at each new pause and resume to the same next result. [GameStateExecuteStepTest:192–254] checks forwarding and labels. [SecretWeaponDecisionTest:63–99] illustrates a real pending choice. | A continuation can repeat a roll, refund a declaration, skip a cleanup, publish the wrong result or change an untested branch. Add a specific example for that branch before splitting. |
| Change the engine/application boundary | Keep the native checks. Trace the server offer through accepted and rejected requests, both coaches, spectator, records, keyframe reduction and cold recovery. Assert staged versus confirmed placement, one durable commit, no publication on rollback, retry after uncertain commit with no second outcome, and restoration without re-execution. Check worker ownership, latency and stored-format compatibility. | Only in-memory writes or same-run projections have been compared. Require the isolated database contracts, recovery and performance evidence for the affected seam. [V2RuntimeIntegrationTest:141–149] is an opt-in example. |

These conditions follow [worker ownership](../adr/0006-single-engine-worker.md), [turn ordering](../adr/0007-server-owned-turn-sequence-presentation.md), [staging](../adr/0008-staged-placements.md), [V2](../adr/0012-versioned-browser-protocol.md), [application seams](../adr/0013-application-seams.md) and [format 4](../adr/0014-match-state-records-and-live-sync.md). A move that also changes a pause or boundary inherits the stronger checks. Coordinate persistence with [#791](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/791) and worker budgets with [#793](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/793).

## Execution by area

Each cell is **executable source lines / bytecode branches**, two counts. Total is the denominator for each count. Server and State are separate Surefire runs. Tests is the union including Common. The three numbered columns are separate JVMs outside Surefire. Seeds is their union. **Seeds only** counts hits beyond Tests. **Neither** counts lines and branches that all runs missed. For example, a new edge on an already hit line increases only the second number. JaCoCo merged the probes before counting. Adding columns would double count.

Across this sample, Tests reached **12,204 of 21,154 lines (57.7%)** and **5,273 of 12,171 branches (43.3%)**. The seeds reached 7,014 lines and 2,616 branches, adding **39 lines and 43 branches**. Together they left 8,911 lines and 6,855 branches untouched. Adding State to Server contributed 1,132 lines and 659 branches. These percentages measure execution only. A [repeat measurement](engine-rules-coverage-outcome.md#local-verification) reproduced every seed count by area but added 41 lines and 44 branches because the JUnit coverage changed.

| Area | Total | Server | State | Tests | 43 | 44 | 45 | Seeds | Seeds only | Neither |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| Activation | 2249/1298 | 1185/465 | 1149/467 | 1283/535 | 999/361 | 955/330 | 996/364 | 1029/382 | 11/8 | 955/755 |
| Special | 4361/2375 | 1039/353 | 1056/385 | 1379/500 | 408/88 | 408/88 | 408/88 | 408/88 | 0/2 | 2982/1873 |
| Movement | 2119/1464 | 1578/757 | 1425/591 | 1620/808 | 1271/502 | 1284/505 | 1296/522 | 1307/530 | 13/15 | 486/641 |
| Injury | 2598/1381 | 743/308 | 619/261 | 860/364 | 497/211 | 491/209 | 533/232 | 542/235 | 11/10 | 1727/1007 |
| Blocks | 2793/1639 | 2101/814 | 1505/599 | 2207/878 | 1240/461 | 1288/493 | 1188/429 | 1289/498 | 4/6 | 582/755 |
| Passes | 1941/1219 | 1340/622 | 1364/614 | 1564/756 | 284/71 | 411/147 | 376/137 | 413/149 | 0/0 | 377/463 |
| Fouls | 598/344 | 419/169 | 284/101 | 421/170 | 194/73 | 36/0 | 197/75 | 197/75 | 0/0 | 177/174 |
| Kick-off | 1719/927 | 1198/444 | 1304/479 | 1342/537 | 643/200 | 715/222 | 804/271 | 814/284 | 0/1 | 377/389 |
| Inducements | 1308/524 | 396/95 | 423/96 | 426/100 | 382/80 | 382/80 | 382/80 | 386/86 | 0/0 | 882/424 |
| Turn | 454/260 | 407/196 | 351/160 | 407/205 | 271/119 | 271/119 | 271/118 | 271/119 | 0/0 | 47/55 |
| Drive | 459/436 | 363/255 | 344/244 | 391/283 | 146/97 | 145/97 | 146/99 | 146/99 | 0/0 | 68/153 |
| Match | 555/304 | 303/136 | 212/70 | 304/137 | 200/60 | 211/68 | 200/61 | 212/71 | 0/1 | 251/166 |

The [counting script](../../tools/diagnostics/engine-review/rules_coverage.py) assigns each selected line from 335 server source files to one area. The [registry check](../../tools/diagnostics/engine-review/test_rules_coverage.py) compares the selected Step source files with [all 183 BB2025 registrations][steps]. The reconciliation added 23 Steps under `step/bb2025/` and six shared Steps. The test fails on both omissions and extra implementations. The common `step/action/block/StepDropFallingPlayers.java` and `step/action/pass/StepHandOver.java` are excluded. In the registered BB2025 implementations, JUnit reached 83 of 113 executable lines in [drop-falling][falling] and 34 of 38 in [hand-over][handover].

**How to read shared code.** The first matching prefix wins, except for the file exclusions and the line ranges in `StepEndTurn`. A sequence can cross rows.

- [Block:92–101], [Move:65–67] and [EndTurn:24–27] share parts of the knockdown sequence. Read Blocks for drop-falling and Foul Appearance, Movement for Steady Footing, Injury for drop-context resolution and Passes for ball placement, catch, scatter and throw-in. A loose ball can hit Passes without a throw. Blocks includes both multiple-block package spellings.
- Activation includes Pro, defender selection and six `skillbehaviour/bb2025` implementations. Animal Savagery, Really Stupid and Unchannelled Fury count here along with the actual rolls in [BoneHeadBehaviour:66–83], [TakeRootBehaviour:63–80] and [BloodLustBehaviour:92–108]. Blocks includes `FoulAppearanceBehaviour`. Special covers team-mate actions, bombs, punts and extraordinary actions including Furious Outburst. Kick-off includes game initialization, spectators and weather.
- Turn counts the calls to the stalling rule in [StepStallingPlayer:32–58] and [StepForgoneStalling:55–69]. The [rule itself is unmeasured](#scope-limits). Turn also includes Pick-me-up and the shared Steps for consuming parameters, jumping to a label and advancing the sequence.
- In [StepEndTurn:315–438], Match gets terminal decisions. Drive counts the application of a touchdown, send-offs, recovery and half transitions. The sample excludes the [touchdown and half-end conditions][UtilServerSteps:93–116]. Turn keeps the [routine report and expiry calls][end-report], [participation and secret weapon tracking][participation], [effect and prayer expiry][expiry] and serialization. The same helpers may also run when a drive ends.

[steps]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-server/src/test/resources/bb2025-registrations.txt#L450-L632
[falling]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-server/src/test/resources/bb2025-registrations.txt#L490
[handover]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-server/src/test/resources/bb2025-registrations.txt#L526
[end-report]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-server/src/main/java/com/fumbbl/ffb/server/step/bb2025/StepEndTurn.java#L514-L531
[participation]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-server/src/main/java/com/fumbbl/ffb/server/step/bb2025/StepEndTurn.java#L767-L788
[expiry]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-server/src/main/java/com/fumbbl/ffb/server/step/bb2025/StepEndTurn.java#L962-L994

### Scope limits

**Unmeasured files stay outside the totals and the “Neither” column.** A hit on a call tells us nothing about which branches ran inside an excluded helper.

The diagnostic counts only server code, even when the JaCoCo XML includes `ffb-common`. Run `python tools/diagnostics/engine-review/rules_coverage.py --unmeasured` on the reviewed sources to list server exclusions only (388 of the 723 Java files under `com/fumbbl/ffb/server`). The [selector tests](../../tools/diagnostics/engine-review/test_rules_coverage.py) check the exact set of 85 exclusions under `step/` independently of the registry.

| Area | Rule code outside the sample |
| --- | --- |
| Turn | [StallingExtension:42–105] checks eligibility and an open path to the end zone. Through turn six a D6 at least equal to the turn number triggers the rock. Later turns skip the roll. None of these decisions count towards the 407 Turn lines hit by JUnit. |
| Drive and Turn | [UtilServerSteps:93–116] decides whether a touchdown occurred and whether both sides have completed eight turns. |
| Blocks and Injury | [ServerUtilBlock:124–174] calculates the block dice and [UtilServerPushback:60–145] finds push squares. All seven deferred commands in `step/bb2025/command/` are excluded, including the knockdown dispatched by [DropPlayerCommand:32–35]. |
| Across areas | [DiceInterpreter:86–93] evaluates skill rolls and [delegates the armour break check][armour]. Of 23 files under `server/util/`, only `UtilServerInjury` and `UtilServerInducementUse` count. The 21 exclusions include assist, reroll, movement, catch and setup helpers. |
| Movement, Passes and Injury | All 12 files in `ffb-common/src/main/java/com/fumbbl/ffb/mechanics/bb2025` are unmeasured. [AgilityMechanic:34–66] sets the dodge, pickup, interception, jump and catch targets. [PassMechanic:48–63] computes the minimum pass roll. [StatsMechanic:23–25] decides whether the modified armour roll breaks armour. |

[CompactMatchSnapshotTest:682–725] and [PlayerActivationRecoveryTest:35–112] mark stalling explicitly and force sixes. They check the queued activation across recovery and a Steady Footing decision. Neither fixes the roll threshold or the turn limit. Before changing stalling, test open and blocked paths, rolls just below and at the target, and the absence of a die draw on turn seven.

Beyond Steps and the seven skill implementations above, the selectors include specific generators, injuries, inducement handlers and result/concession helpers. The other 47 files under `skillbehaviour/bb2025` (including Dodge, Pass and Wrestle), unselected generators and mechanics, shared model calculations, transport, presentation and persistence are outside the denominators.

Only the Surefire forks and the three explicit engine JVMs have JaCoCo data. For example the separate restore process in [RecoveryScenariosTest:304–318] is checked by its parent but has no probes here. A line counts with any instruction hit. Branches cover compiled conditionals and switches, exclude exception edges and say nothing about all combinations, order, frequency or correctness. Construction and serialization alone can count. [Bb2025RegistrationTest:35–48] even constructs Steps to inventory them.

[StepStallingPlayer:32–58]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-server/src/main/java/com/fumbbl/ffb/server/step/bb2025/shared/StepStallingPlayer.java#L32-L58
[StepForgoneStalling:55–69]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-server/src/main/java/com/fumbbl/ffb/server/step/bb2025/shared/StepForgoneStalling.java#L55-L69
[StallingExtension:42–105]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-server/src/main/java/com/fumbbl/ffb/server/step/bb2025/shared/StallingExtension.java#L42-L105
[UtilServerSteps:93–116]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-server/src/main/java/com/fumbbl/ffb/server/step/UtilServerSteps.java#L93-L116
[ServerUtilBlock:124–174]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-server/src/main/java/com/fumbbl/ffb/server/util/ServerUtilBlock.java#L124-L174
[UtilServerPushback:60–145]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-server/src/main/java/com/fumbbl/ffb/server/util/UtilServerPushback.java#L60-L145
[DropPlayerCommand:32–35]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-server/src/main/java/com/fumbbl/ffb/server/step/bb2025/command/DropPlayerCommand.java#L32-L35
[DiceInterpreter:86–93]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-server/src/main/java/com/fumbbl/ffb/server/DiceInterpreter.java#L86-L93
[armour]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-server/src/main/java/com/fumbbl/ffb/server/DiceInterpreter.java#L206-L215
[AgilityMechanic:34–66]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-common/src/main/java/com/fumbbl/ffb/mechanics/bb2025/AgilityMechanic.java#L34-L66
[PassMechanic:48–63]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-common/src/main/java/com/fumbbl/ffb/mechanics/bb2025/PassMechanic.java#L48-L63
[StatsMechanic:23–25]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-common/src/main/java/com/fumbbl/ffb/mechanics/bb2025/StatsMechanic.java#L23-L25
[CompactMatchSnapshotTest:682–725]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-server/src/test/java/com/fumbbl/ffb/server/match/CompactMatchSnapshotTest.java#L682-L725
[PlayerActivationRecoveryTest:35–112]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-server/src/test/java/com/fumbbl/ffb/server/match/PlayerActivationRecoveryTest.java#L35-L112

## What the three matches actually did

The [driver at the measured revision][driver] uses Bogruk on both sides. It tries to force one home Pass in seed 43 and can choose `endAction`. The [verifier][verifier] checks record and native ordering, announcements, cursor/gate consistency, reduction against the same run's spectator view, keyframes and full time. The [capture][capture] supplies a successful write callback. The script also checks aggregate section removals, a player leaving the pitch and agreement with the run's own score. There is no fixed correct result or comparison between builds here.

| Seed, home first | Revisions / native outcomes / keyframes | Player actions / dodge / rush / block rolls | Fouls / argue rolls / injury reports | Turnovers / touchdowns | Kick-off results in order |
| --- | ---: | ---: | ---: | ---: | --- |
| 43 Human–Orc | 1120 / 3103 / 35 | 265 / 48 / 32 / 44 | 1 / 0 / 78 | 10 / 2 | Brilliant Coaching ×4 |
| 44 Orc–Human | 929 / 2640 / 30 | 208 / 34 / 27 / 51 | 0 / 0 / 76 | 17 / 1 | Brilliant Coaching, Cheering Fans, Charge |
| 45 Human–Orc | 1103 / 3056 / 35 | 252 / 48 / 23 / 42 | 2 / 0 / 84 | 13 / 2 | Brilliant Coaching, Solid Defence, Cheering Fans, Charge |

Counts use occurrences of native report IDs, including repeated reports for the same injury, and presentation markers for turnovers and touchdowns. All three recorded 32 turn starts, two `startHalf` reports, one MVP report and one winnings report. Revision counts include the initial record at zero. In the notes below **44 r144** means seed 44, record revision 144.

**Repeatability matters for #787.** The [earlier capture](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/e458f9e230cc165fed37c78f9e10a1ce14f33e4a/docs/specs/engine-rules-coverage.md#what-the-three-matches-actually-did) on the same game sources recorded 939 revisions, five fouls and three arguments in 44. This run had 929 revisions and none of those events. Even with the same revision count in 45, winnings changed from 40k/40k to 45k/45k. The tables and seed examples here use only the 3,152 revisions above. A [later rerun](engine-rules-coverage-outcome.md#local-verification) reached Quick Snap and a hand-off in 45 and added fewer lines and branches overall. The variation alone does not identify its cause. Verify repeatability on one build before attributing any divergence to a refactor.

JUnit has its own seeded tests. [Format4ParityTest:19–68] uses seed 43 with a different decision loop, a 256-decision cap, gate privacy, revision increments, repeat rejection and full time. [CompactMatchSnapshotTest:58–66] runs 103 and 107. It [requires actual pass, block and injury reports][snapshot] and checks restored continuation. Those hits belong to Tests. Neither fixture establishes every roll's correct target or consequence.

## Which outcomes would fail a test?

**Asserted** means a checked expectation would detect the described change with the fixture inputs. **Weak** identifies a specific exercised effect for which I found no independent expectation in the measured suites. For each row I checked related tests across Common, Server and State, including reports, result accessors and committed JSON read by those tests. [ProjectionFixtureParity:17–36] compares nested fixture fields, so even a test without a literal expected value can pin it. Matching a projection to the same run or restoring its own snapshot checks consistency. Indirect failures are possible. No mutation score was measured.

| Area | Asserted example | Exercised with weaker protection |
| --- | --- | --- |
| Activation | [BallAndFoulActionsTest:127–147] spends the last team reroll and restores movement on Bone Head success, but leaves the failed Loner confused. [SetupSessionMovementTest:673–701] keeps seven declarations spent after switching and restart. | After the Bone Head 1 and Loner 2, the check accepts any nonempty action list. I found no fixture fixing the complete set of eligible players and actions at that pause. |
| Movement | [CoreTurnActionsTest:55–86] checks route retry and the final square after a dodge reroll. [MovementChecksTest:128–140] stops at (9, 7). [RerollAccountingTest:76–108] compares the [failed pickup fixture][pickup] including minimum 3, target 3 and modifier 0. | [BallAndFoulActionsTest:291–300] jumps two squares on a 6. A wrong minimum or reroll flag in the emitted [jump report][jump-report] could leave the jump and the pre-move forecast intact. |
| Blocks | [CoreTurnActionsTest:99–107] requires both unskilled players to be prone after Both Down and two 2,2 armour rolls. [BlockTest:78–103] keeps the skilled attacker standing. [BallAndFoulActionsTest:149–160] checks Tackle against Dodge. | [Block:37–42] schedules [StepBlockStatistics:77–87]. Crediting the attacker two blocks for one ordinary block could preserve every die, posture and offer. I found no assertion on the player’s block total. |
| Passes and hand-offs | [PassRangeProjectionTest:59–69] fixes Q/S/L/B, blizzard restrictions and out-of-range squares for both sides and [checks the fixture][range-fixture]. [BallAndFoulActionsTest:230–265] checks possession, allowances and turnover. [HandOffTurnoverTest:32–114] distinguishes ground, opponent and team-mate catches. | [BallAndFoulActionsTest:44–57] pins possession after the interception decision. The minimum and modifiers reported for the successful 6 in [StepIntercept:200–219] could differ from the roll calculation. [HailMaryWorkflowTest:76–85] checks absence of that report on a different pass. |
| Fouls | [FoulBribeFlowTest:62–91] tests use on 6 and 1 and refusal, standing versus banned, actor, balance and exact retry across reloads. [BallAndFoulActionsTest:60–77] pins a banned carrier's bounce to (7, 6). | [BallAndFoulActionsTest:266–276] spends the foul on armour 2,3 in each orientation. The prone victim’s exact state after that non-double is unchecked. The [bribe fixture][bribe-input] uses different rolls. |
| Kick-off | [RecoveryScenariosTest:62–103] checks four Quick Snap selections, one adjacent move, wrong actor, no repeat and restart at the confirmed base. [NativeRuleFlowTest:33–39] expects one Get the Ref bribe per team. | The opening [fan rolls][fans] set both fan factors and report the rolls by team. I found no check of the two reported values against the dice. [DriveTrackerMatchTest:110–123] checks different report IDs and tracker history. |
| Injury | [ApothecaryStunRecoveryTest:24–43] checks the saved KO misses the next own turn before going prone and becoming active. [BallAndFoulActionsTest:189–201] distinguishes Thick Skull stun from the tested KOs. | [BallAndFoulActionsTest:162–178] checks the away apothecary, available choice and resource spend. Both casualty rolls are 16 and the final injury after `injury:new` is unchecked. [ApothecaryPresentationTest:76–101] pins command payloads and [ComputerCoachNativeDecisionTest:330–343] pins the requested option. A test with unequal rolls should check the applied result. |
| Inducements | [RiotousRookiesTest:53–90] fixes roll order, counts 4/6/7/3, team ownership, 20 IDs and ordered add-player commands. | The rookies test starts after the grant. Full matches also reach [StepPettyCash:42–57], but I found no fixed expectation for the underdog ID and gold in its free petty cash report. |
| Special actions | [TeammateActivationTest:147–177] checks pending trait restore, dice left and that Always Hungry waits until targeting. | [BallAndFoulActionsTest:278–289] checks picked-up state, forbidden range, allowance and release, without fixing the landing square or final posture after targeting (11, 7). The occupied-square variant in [TeammateActivationTest:35–45] also accepts any released state. |
| Turn | [NativeRuleFlowTest:93–123] distinguishes an old stun recovering to prone from a new stun persisting after restore. | [Format4ParityTest:46–66] can reach full time with a wrong cause for one turnover if both views derive it identically. |
| Drive and half | [RerollAccountingTest:124–146] keeps six rerolls through an ordinary turn, expires three after scoring and resets to two at half. [CompactMatchSnapshotTest:565–612] pins touchdown before the cleanup gate and a single deferred halftime after restart. | [RecoveryScenariosTest:189–215] requires some exhausted player, setup, retry and terminal snapshot equality. [SetupSessionTest:638–661] also rejects placement of an exhausted player. The exact list of players selected by [StepEndTurn:707–721] remains unchecked. |
| Match end | [SetupSessionConcessionTest:113–133] checks stale rejection, opponent ahead, a terminal record, duplicate acceptance and rejection of a second request. | [DriveTrackerMatchTest:113–117] requires a score and full time. I found no expected payout per team for the attendance split and non-stalling bonus in [StepWinnings:47–79]. |

[pickup]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/browser-client/test/fixtures/adr0003-reroll-accounting.json#L1
[jump-report]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-server/src/main/java/com/fumbbl/ffb/server/step/bb2025/move/StepJump.java#L301-L307
[range-fixture]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-statetest/src/test/java/com/fumbbl/ffb/test/PassRangeProjectionTest.java#L89-L94
[bribe-input]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-server/src/test/java/com/fumbbl/ffb/server/match/FoulBribeFlowTest.java#L172-L184
[fans]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-server/src/main/java/com/fumbbl/ffb/server/step/bb2025/start/StepSpectators.java#L56-L70

## How far the seeds can protect a change

[Cross-build comparison #787](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/787) is a separate investigation. **Today the driver only compares within one build.** The middle column describes potential protection **if** #787 first proves repeatable inputs, controlled dice, aligned decisions, useful first divergence and detection of a deliberate change. Compare the indicated outputs explicitly. A new policy choice can change the rest of a match, and an internal branch with no compared effect can change silently. Even exact agreement can preserve a pre-existing error. Diagnostic comparison must stay separate from product replay and recovery.

The first column distinguishes unique execution from a missing expectation on a shared path. **Extra** means at least one new line or branch beyond all tests. **Shared** means zero new lines and branches. The records and probe counts identify cases for which I found no independent test pinning the stated detail. The probes cover entire runs and do not identify the revision that hit a line. **Neither** names executable code with zero hits in both groups, including opportunity-dependent or optional rules whose availability in the current rosters needs separate verification. **Unmeasured** identifies a further question that these observations cannot settle.

| Area and seed evidence without a corresponding expected outcome | Conditional use of #787 | Neither reached / still unmeasured |
| --- | --- | --- |
| **Activation · extra.** 45 r269–270 failed a Blitz target confusion roll and its reroll. Only 45 marked the target selection failed and the Blitz spent in [ReallyStupidBehaviour:107–130], then queued end-movement with end-player-action in [StepSelectBlitzTargetEnd:115–118]. | Compare consumed action, cleared actor, next offer and reroll count after that failure. | Neither serialized populated Blood Lust status/action in [StepBloodLust:108–116]. Unmeasured across all trait and allowance combinations. |
| **Movement · extra.** 43 r899 and 44 r589 reported Break Tackle would not help. 45 r708 succeeded on a 2 with its +1 modifier. [StepMoveDodge:422–425] and [StepMoveDodge:547–549] had no test hits. | Compare modifier, use flag, path continuation and die sequence for those dodges. | Neither tried Break Tackle plus Diving Tackle before a reroll in [StepMoveDodge:451–461]. Route planner equivalence across other square layouts is unmeasured. |
| **Blocks · extra.** In 44 r143–144 a push to (9, 0) and follow-up to (9, 1) preceded a scatter north and a southeast throw-in on 4,1. All seeds reached Blitz follow-up track numbering at [StepFollowup:191–205]. | Compare the push, follow-up, movement track, loose-ball origin and final square. The throw-in after a bounce gives no evidence for a carrier pushed directly into the crowd. | Neither cleared the pushed carrier’s ball in [StepPushback:198–206] nor executed the indexed reroll body at [StepBlockRollMultiple:437–446]. [CrowdPushTest:24–52] checks an injury modifier. Exhaustive assist and chain-push geometries are unmeasured. |
| **Passes · shared.** 43 r44 declared, r45 ended the action and removed `passing`. No seed threw or handed off the ball. No extra throwing behavior was found. 44 and 45 each had six catch reports. The [fallback][driver] and [StepCatchScatterThrowIn:552–560] explain why this group can be hit. | Check declaration, public guidance removal and loose-ball handling only. No evidence for flight, interception or pass turnover. | Neither set the easy-intercept minimum to two and cleared modifiers in [StepIntercept:202–215]. The full target/weather matrix is unmeasured. |
| **Fouls · shared.** 43 r558 reported armour 3,1 with one offensive assist, no break and no ban. 45 r340 and r411 also had no ban. [StepFoul:82–103] sends the defender’s injury to drop-context handling. | Compare defender, assists, armour and referee outcome. No argument or bribe spend in this capture. | Neither took the successful argument’s bribe bypass at [StepBribes:219–222] nor rolled a chainsaw foul in [StepFoulChainsaw:118–127]. All referee and inducement combinations remain unmeasured. |
| **Kick-off · extra edge.** 44 r664 and 45 r968 rolled 1 and allowed four players for Charge. Each exercised both outcomes of the in-bounds check in [StepApplyKickoffResult:845–871]. | Compare the allowed count and the identities and active states of selected and excluded players. The four observed results exclude Quick Snap and Pitch Invasion. | Neither took the empty Solid Defence advance at [StepApplyKickoffResult:468–474]. Disconnection during staged redeployment is outside these seed observations. |
| **Injury · extra.** 45 r802 reported a serious injury on a block, [UtilServerInjury:111–114]. 45 r790 recorded a fatal failed dodge (state 8, [PlayerState:14–17]). The [label test][label] starts with a dead player. | Compare armour, injury, casualty roll, affected player, removal and reported severity. Do not infer that a decision was taken from entering the apothecary Step. | Neither raised a replacement at [StepApothecary:414–429]. The space of modifier and apothecary orderings is unmeasured. |
| **Inducements · shared.** At r0 all reported 55,000 free petty cash for Human, including away in 44. [StepPettyCash:42–57] computes the side and amount. No additional buying path was found. | Check the initial beneficiary and value if the comparison includes revision zero. No evidence for arbitrary spend, stack or refund behavior. | Neither applied a Weather Mage change in [StepWeatherMage:57–59]. Competition-specific treasury and availability settings are unmeasured. |
| **Special · extra edges only.** All added two branches at the Projectile Vomit eligibility check, [StepProjectileVomit:102–118]. None entered its effect on line 103 or reported a vomit roll. There was no seeded throw/kick team-mate, bomb or punt resolution to compare. | Detect an unintended special action during normal play. Give no positive credit for resolving it. | Neither rolled the Always Hungry escape at [StepAlwaysHungry:157–181]. Special rosters and interacting optional traits are unmeasured as a matrix. |
| **Turn · shared.** 32 starts per match and 10/17/13 turnovers. No independent check pins those exact sequences or their cause-by-cause ordering through [StepEndTurn:346–390]. | Compare actor, number, turnover cause, marker ordering and live options on this schedule. Give no credit for stalling eligibility or the roll threshold. | Neither restored a nonempty failed-bribe set at [StepEndTurn:1132–1135] nor removed a prayer at [StepEndTurn:989–994]. Stale mode checks have missed edges in [EndTurnCommandValidator:16–32]. [StallingExtension:42–105] and real clock/network races are unmeasured. |
| **Drive · shared.** 45 r609 recovered one KO on 4 and left one out on 3, with zero modifiers. [StepEndTurn:691–699] applies [StepEndTurn:839–854]. The tracker check does not pin this pair of outcomes. | Compare score, next kicking side, recovery list, setup eligibility and first offer at these drive boundaries. | Neither restored a transformed player in [StepEndTurn:683–688]. Recovery under changed configuration is unmeasured. |
| **Match · extra edge.** 45 reached three of four edges on the MVP exclusion condition at [StepMvp:213–221] after the fatality. 44 r928 reported a +1 away fan modifier in [StepDedicatedFans:68–77]. Home/away winnings were 40k/40k, 20k/30k, 45k/45k. No payout assertion was found for [StepWinnings:47–79]. | Compare full time, terminal score, awards and payout reports if included. No seeded concession or failed commit. | Neither rolled or scored a penalty shootout in [StepPenaltyShootout:81–110]. Actual terminal database rollback/publication is unmeasured locally. |

## Priorities for the strategy review

1. **Protect irreversible or duplicated outcomes first.** A second score, skipped turnover, re-spent bribe or lost terminal receipt crosses turns and survives reconnect. Before changing a boundary, pair a forced score/cleanup and a failed action with cold restore, retry and database fault cases. Both groups missed 47 lines and 55 branches in Turn, including prayer removal. Include a failed bribe pending at save and verify which effects expire on each team’s turn.
2. **Protect changes of control and resource use before splitting Steps.** Freeze the failed Blitz, Break Tackle decision, loose-ball throw-in, successful argument, serious injury, interception and kick-off target filters with explicit expected effects. These matches include neither a pass roll nor an argument with the referee. Reaching a special action’s eligibility check gives little evidence about its resolution.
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

To check a shard in isolation after bootstrap, run `./tools/validation/native-shard.ps1 -Shard 3 -JavaHome $env:JAVA_HOME` from the root. For shard 3, expect 49 suites, 333 cases and two allowed skips without database settings. The [runner][shard-runner] starts a clean Maven verify and writes `.tools/validation/native-3.json` only after the suite checks pass. Run it before collecting coverage or after saving the XML and execution files. Each clean build replaces the previous module outputs. A passing local shard covers only one of the four reports required by the [CI gate][gate].

[manifest]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/tools/validation/native-shards.json#L3-L200
[shard-runner]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/tools/validation/native-shard.ps1#L190-L211
[allowed]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/tools/validation/native-shards.json#L201-L247
[validation]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/tools/validation/native-shard.ps1#L121-L178
[gate]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/.github/workflows/maven-verify.yml#L321-L333
[label]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-server/src/test/java/com/fumbbl/ffb/server/match/ApothecaryPresentationTest.java#L33-L38

## Reproduce the measurement

Use the reviewed sources, the [pinned toolchain](../../tools/target-build-toolchain.json) (Temurin 21.0.11+10, Maven 3.9.9), Node 26 (here 26.8.1), Python 3.10+ standard library and JaCoCo 0.8.14. Keep both Python files from this report in `tools/diagnostics/engine-review` when measuring the older tree. The selector test reads the registry and Step sources from the checkout. Run from a clean root in PowerShell 7. Outputs stay under ignored `.tools` and module `target` directories. Stop on command failures, incomplete matches or JaCoCo class mismatch warnings. Do not reuse execution files from a different build.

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
& $mvn @opts -pl ffb-common,ffb-tools -am clean install "-DargLine=$agent,destfile=target/coverage.exec"
& $mvn @opts -pl ffb-server clean install -DforkCount=3 ('-DargLine=-XX:TieredStopAtLevel=1 ' + $agent + ',destfile=target/server-${surefire.forkNumber}.exec')
& $mvn @opts -pl ffb-statetest clean install -DforkCount=3 ('-DargLine=' + $agent + ',destfile=target/state-${surefire.forkNumber}.exec')
```

These commands follow [target-build.ps1][build] and add per-fork JaCoCo data. They assume a Windows checkout without spaces. On this worker a temporary Java agent substituted normalized absolute paths for denied real-path lookups in the JDK ZIP and compiler file managers and ClassGraph. I loaded Byte Buddy at startup, used a localhost-only JDK hosts file to avoid repeated [reachability timeouts][rng] and set Node's `--preserve-symlinks --preserve-symlinks-main`. The initial single-fork server run exceeded a cold Firebase test deadline, also reproduced on the base. I kept Common and Tools, reran the full server inventory with three forks and first-tier compilation on the same classes, and used only the successful server sessions. No gameplay, test or assertion source changed. Timings, unordered choices and uncontrolled dice can vary.

If using the hosts file workaround, pass `-Djdk.net.hosts.file=...` in Surefire's `argLine`. Setting it in `JAVA_TOOL_OPTIONS` also affects the [DNS probe's child JVM][dns-probe], which needs its own resolver. The probe timed out on both the reviewed sources and the PR with that inherited setting.

[dns-probe]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-server/src/test/java/com/fumbbl/ffb/server/local/FirebaseTransportFeasibilityTest.java#L176-L189

### Seed selection and capture

Use the server test classpath from that build. This makes an ignored copy of [the driver][driver] at the same directory depth, redirects its one sibling import, adds one agent per engine and logs verified records. It retains the original seed order, arguments, policies, forced Pass attempt, budgets and assertions. On the worker the engine JVMs also used the path and hosts accommodations above, with Byte Buddy loaded at startup, `-Xshare:off` and `-Xlog:all=warning:stderr` to keep diagnostics out of the JSON stream.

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

Each line contains a JSON-encoded record string. Parse each line twice. Count `outcomes[].reportList.reports[].reportId` for `playerAction`, `dodgeRoll`, `goForItRoll`, `blockRoll`, `passRoll`, `foul`, `argueTheCall`, `injury` and `kickoffResult`. Inspect the latter's `kickoffResult` field. Count `presentation[].kind` separately and inspect `decision.logPresentation.action.kind`, `patch.removeSections` and `outcomes[].modelChangeList.modelChangeArray` at a given revision. For the individual examples check `fanFactor`, `freePettyCash`, `confusionRoll`, `skillUse`, `throwIn`, `referee`, `blitzRoll`, `turnEnd`, `dedicatedFans` and `winnings` reports. Missing lists count as empty. For example, run the following from the root to audit the record evidence.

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

Report against the same production bytecode for every input. This run had one Common, three Server, three State and three match sessions. The merged test and seed XMLs had seven and three respectively, and the final union had ten. The script uses JaCoCo XML `sourcefile/line` counters, writes the table to stdout and a per-line audit to `lines.tsv` with the branch denominator and a hit flag / covered branch count per run. Inspect cited lines there. `union` combines all probes, so `union − tests` gives the seed increment even where both groups reach different edges of the same condition.

```powershell
function Write-RulesReport([string]$Name, [string[]]$Inputs) {
    java -jar "$d/cli.jar" report @Inputs --classfiles ffb-server/target/classes --classfiles ffb-common/target/classes --xml "$d/$Name.xml"
    if ($LASTEXITCODE) { throw "Failed to generate $Name" }
}
$server = (Get-ChildItem ffb-server/target/server-*.exec).FullName
$state = (Get-ChildItem ffb-statetest/target/state-*.exec).FullName
$tests = @('ffb-common/target/coverage.exec') + $server + $state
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
[BallAndFoulActionsTest:149–160]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-statetest/src/test/java/com/fumbbl/ffb/test/BallAndFoulActionsTest.java#L149-L160
[BallAndFoulActionsTest:230–265]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-statetest/src/test/java/com/fumbbl/ffb/test/BallAndFoulActionsTest.java#L230-L265
[HandOffTurnoverTest:32–114]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-statetest/src/test/java/com/fumbbl/ffb/test/pass/HandOffTurnoverTest.java#L32-L114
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
[StepBlockRollMultiple:437–446]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-server/src/main/java/com/fumbbl/ffb/server/step/bb2025/mutliblock/StepBlockRollMultiple.java#L437-L446
[StepCatchScatterThrowIn:552–560]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-server/src/main/java/com/fumbbl/ffb/server/step/bb2025/shared/StepCatchScatterThrowIn.java#L552-L560
[StepIntercept:202–215]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-server/src/main/java/com/fumbbl/ffb/server/step/bb2025/pass/StepIntercept.java#L202-L215
[StepFoulChainsaw:118–127]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-server/src/main/java/com/fumbbl/ffb/server/step/bb2025/foul/StepFoulChainsaw.java#L118-L127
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
[ApothecaryPresentationTest:76–101]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-server/src/test/java/com/fumbbl/ffb/server/match/ApothecaryPresentationTest.java#L76-L101
[BallAndFoulActionsTest:291–300]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-statetest/src/test/java/com/fumbbl/ffb/test/BallAndFoulActionsTest.java#L291-L300
[Block:37–42]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-server/src/main/java/com/fumbbl/ffb/server/step/generator/bb2025/Block.java#L37-L42
[Block:92–101]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-server/src/main/java/com/fumbbl/ffb/server/step/generator/bb2025/Block.java#L92-L101
[BlockTest:78–103]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-statetest/src/test/java/com/fumbbl/ffb/test/BlockTest.java#L78-L103
[BloodLustBehaviour:92–108]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-server/src/main/java/com/fumbbl/ffb/server/skillbehaviour/bb2025/BloodLustBehaviour.java#L92-L108
[BoneHeadBehaviour:66–83]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-server/src/main/java/com/fumbbl/ffb/server/skillbehaviour/bb2025/BoneHeadBehaviour.java#L66-L83
[ComputerCoachNativeDecisionTest:330–343]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-server/src/test/java/com/fumbbl/ffb/server/match/ComputerCoachNativeDecisionTest.java#L330-L343
[CoreTurnActionsTest:99–107]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-statetest/src/test/java/com/fumbbl/ffb/test/CoreTurnActionsTest.java#L99-L107
[EndTurn:24–27]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-server/src/main/java/com/fumbbl/ffb/server/step/generator/bb2025/EndTurn.java#L24-L27
[HailMaryWorkflowTest:76–85]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-statetest/src/test/java/com/fumbbl/ffb/test/HailMaryWorkflowTest.java#L76-L85
[Move:65–67]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-server/src/main/java/com/fumbbl/ffb/server/step/generator/bb2025/Move.java#L65-L67
[PassRangeProjectionTest:59–69]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-statetest/src/test/java/com/fumbbl/ffb/test/PassRangeProjectionTest.java#L59-L69
[ProjectionFixtureParity:17–36]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-statetest/src/test/java/com/fumbbl/ffb/test/ProjectionFixtureParity.java#L17-L36
[RerollAccountingTest:76–108]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-statetest/src/test/java/com/fumbbl/ffb/test/RerollAccountingTest.java#L76-L108
[SetupSessionTest:638–661]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-statetest/src/test/java/com/fumbbl/ffb/test/SetupSessionTest.java#L638-L661
[StepBlockStatistics:77–87]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-server/src/main/java/com/fumbbl/ffb/server/step/action/block/StepBlockStatistics.java#L77-L87
[StepEndTurn:707–721]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-server/src/main/java/com/fumbbl/ffb/server/step/bb2025/StepEndTurn.java#L707-L721
[StepIntercept:200–219]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-server/src/main/java/com/fumbbl/ffb/server/step/bb2025/pass/StepIntercept.java#L200-L219
[TakeRootBehaviour:63–80]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-server/src/main/java/com/fumbbl/ffb/server/skillbehaviour/bb2025/TakeRootBehaviour.java#L63-L80
[TeammateActivationTest:35–45]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-statetest/src/test/java/com/fumbbl/ffb/test/TeammateActivationTest.java#L35-L45
[StepApplyKickoffResult:845–871]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-server/src/main/java/com/fumbbl/ffb/server/step/bb2025/kickoff/StepApplyKickoffResult.java#L845-L871
[StepBribes:219–222]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-server/src/main/java/com/fumbbl/ffb/server/step/bb2025/foul/StepBribes.java#L219-L222
[StepDedicatedFans:68–77]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-server/src/main/java/com/fumbbl/ffb/server/step/bb2025/end/StepDedicatedFans.java#L68-L77
[StepEndTurn:989–994]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-server/src/main/java/com/fumbbl/ffb/server/step/bb2025/StepEndTurn.java#L989-L994
[StepFollowup:191–205]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-server/src/main/java/com/fumbbl/ffb/server/step/bb2025/block/StepFollowup.java#L191-L205
[StepFoul:82–103]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-server/src/main/java/com/fumbbl/ffb/server/step/bb2025/foul/StepFoul.java#L82-L103
[ReallyStupidBehaviour:107–130]: https://github.com/the-grognard-codes/moles-under-the-pitch/blob/8edb18cf5f7c2dca028015c3f0b9aadf0f0133c9/ffb-server/src/main/java/com/fumbbl/ffb/server/skillbehaviour/bb2025/ReallyStupidBehaviour.java#L107-L130
