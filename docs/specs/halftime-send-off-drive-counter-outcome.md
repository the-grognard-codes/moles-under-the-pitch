# Drive counting after a halftime send-off

A half-ending touchdown advances the public drive when the scoring decision settles, or when the coach answers Star of the Show. The end-turn step already records that a touchdown started the half's cleanup. If a later send-off decision completes that cleanup, the server keeps the drive number it published at settlement.

The decision limit can enter the same native cleanup from regular play. Its existing score-change check advances the drive when the limit settles a touchdown. The final send-off is an ordinary accepted decision and uses the same end-turn state to recognize the earlier advance.

The fix uses the existing checkpoint fields and applies only to new decisions. Previously stored records and transcripts retain their drive numbers.

## Acceptance evidence

| Scenario | Verification |
| --- | --- |
| Halftime touchdown with a send-off | Home and away scorers are covered on their own turn and on their opponent's turn, with and without Star of the Show. The drive is one higher during the send-off and stays there through second-half setup. |
| Recovery and exact retry | The legacy recovery tests resume an open send-off, finish the decisions, and verify exact retries. A checkpoint captured before #690 reaches halftime with the drive number it already stored. |
| Compact recovery | Restoring snapshots taken during the send-off and after halftime preserves the public drive and its matching tracker summary. |
| Other boundaries | The tests cover mid-half touchdowns, halftime touchdowns with a Star offer and no send-off, and voluntary or turnover half endings with send-offs. |

The two focused regressions initially reproduced the double count. Both expected drive 2 at second-half setup and got drive 3. After the fix, all nine focused Java tests passed.

The update to `main` at `0d2f44a9c` kept both Unreleased changelog entries. The send-off test helpers now take the acting side and the turn ending, and the home and away own-turn Star cases run independently.

Seven focused Maven tests and `mutp-ci check-workflows` passed on the updated checkout. `mutp-ci target-shards 1` and `mutp-ci target-shards 3` passed, including the compact snapshot and match announcement tests. `mutp-ci browser-interactions 4` passed all 25 suites, including match announcements and playback.

`mutp-ci persistence-contracts` passed all 11 MariaDB suites, including recovery journal, compact storage, and application recovery tests. The R5 continuation test requires a separately restored database fixture.

[Issue #697](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/697)
