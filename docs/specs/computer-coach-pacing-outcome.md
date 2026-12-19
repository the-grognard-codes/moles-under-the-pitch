# Computer coach pacing outcome

[Issue #649](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/649) · [Design](computer-coach-pacing.md)

## Delivered

- The daemon opts live workers into pacing. The publisher attaches the publication time, normal presentation duration and speed outside the state. The browser and server share the timing resource. The worker estimates the clock offset at receipt using the server timestamp. Matching weather cards count once. Consecutive numeric dice with the same label form one group, with a separate roll for stat injuries. When no public frame is available, the worker has only the decision gap.
- The worker uses the proposed 1,000, 600 and 150 ms gaps. It keeps walking through intervening rolls, replaces stale decisions, and reschedules an unsent choice when the speed changes. Match controls bypass the wait. Opponent-turn responses are capped at 600 ms and timed reactions reserve three seconds.
- Game Settings offers 0.5×, 0.75×, 1×, 1.5× and 2× to the human coach. The browser restores the preference on authentication. The server accepts only the five shared stops for a running match and clears the in-memory setting at suspension or completion. Policy input, training, stored records and engine decisions are unchanged.
- The overnight latency soak defaults to off and accepts `--pace off|slowest|slow|normal|fast|fastest`. It sets the mode at activation before the dispatcher advertises the match. Only servers with diagnostics enabled accept this override. Off omits worker timing from the first load. The soak records the mode and multiplier and checks the server response. The integrated soak is unchanged.

## Validation on Windows after review

- Browser build and 677 unit tests passed. The game-menu suite passed across four viewports. Playback-burst passed both motion settings with 31 revisions, 15 rolls and three splashes before the deferred choice.
- All seven focused worker tests passed, including the 150 ms gap for `20:event-pick:p1`, skewed clocks, stale choices and import isolation. The full suite needed Node's force-exit option. 87 tests passed and all 16 filesystem and process-control failures reproduced on base `3a175efdd`.
- Three Java presentation tests and two isolated adapter tests passed via Surefire. The browser parity tests use the same beat delays and announcement transitions as the playback hook. Browser and Java budgets agree at 7,575 ms for a dodge, movement, injury and chained turnover and turn-start splashes, and 3,750 ms for three alternating scatter rolls and ball steps. These are scheduled durations. Browser rendering and live backlog need separate measurements. The other 46 adapter tests hit ClassGraph directory access denial on both revisions. The Maven reactor failed closing a dependency archive in ffb-common on both revisions. All 21 native shard tooling checks passed. Shard report validation lacked complete Surefire reports on both revisions.
- Overnight soak syntax and simulated activation and acknowledgement checks passed for off and all five speeds.

### Training and full matches before the walking fix

The [local validation report](https://github.com/the-grognard-codes/moles-under-the-pitch/pull/807#issuecomment-7875420479) includes hashes, per-turn times and recovery details. With seed 42 and one worker, two runs each on `35436db8f` and `d031c440c` produced identical decision hashes for both games (705 and 874 decisions). The PR measured 30.55–31.81 decisions/s within the base range of 24.70–33.05.

On `87e5ac160`, Gobbo and Bogruk each finished a local game at 0.5×, Normal and 2×. The longest of 32 slowest-speed computer turns took 103.02 s of 120 s. Normal backlog peaked at three and four revisions respectively, below the eight-revision threshold. Maximum worker queue wait with four matches was 0.171 ms against 0.310 ms on base. Short soaks confirmed the default unpaced mode and explicit Normal. Android and Linux theme checks remain unverified.

### Walking between squares

The worker waited a full animation after the server published each move. That added server processing to every 200 ms step even with zero decision gap. For adjacent ordinary moves by the same player with a single step of presentation, the worker now starts the interval when it sends the previous move. It still needs the next authoritative state. A late response releases one ready move and the interval starts again from that send. Rolls and announcements retain their full presentation time.

For the focused retest, run a Normal local-dev match against a saved Human team. Record worker sends, server publication and browser movement starts in the live playback hook. Match by revision and count only adjacent computer moves for the same player with a confirmed 200 ms presentation budget on both results. The figures below are short Windows runs in headless Chrome 158 with visible, unthrottled pages. They measure animation starts in the playback hook.

| Normal speed | Pairs | Median send interval | Median browser interval | Maximum browser interval |
|---|---:|---:|---:|---:|
| Bogruk alone, `d031c440c` | 9 | 297 ms | 296 ms | 327 ms |
| Bogruk alone, fixed | 28 | 204.5 ms | 214 ms | 223 ms |
| Bogruk with overlapping matches, fixed | 37 | 207 ms | 252 ms | 394 ms |
| Gobbo with overlapping matches, fixed | 17 | 208 ms | 223 ms | 261 ms |

The isolated retest recovered from one driver timeout. Under load, all ten sampled Bogruk steps where publication and policy work consumed the interval incurred zero additional timer wait. Server and browser delays can still interrupt walking. Peak playback backlog was two revisions across the patched samples. These focused runs did not repeat the six full matches or training.
