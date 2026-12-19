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

### Training evidence still needed

On both `3a175efdd` and the revised code, two games with seed 42 and one worker failed before the first decision. Packaging the compiled classes as jars and preloading the Byte Buddy agent allowed the harness to reach engine creation. ClassGraph could not resolve the working directory on this Windows worker. The latest retry completed 0 of 2 games on each revision. Neither run produced usable hashes or throughput. On a runner with directory access, prepare the training host in each revision and run `node computer-player/training/run.mjs --games 2 --seed 42 --workers 1 --priority normal`. Compare the two decision hashes by match and repeat to measure throughput variation.

## Live evidence still needed

The local dev server refused connections on port 5000 and Docker denied access to its daemon. The signed-in dev stack and saved teams were unavailable. Neither short overnight run nor the six full games against Bugman and Bogruk at Normal and both extremes ran. Foreground backlog, continuous walk appearance, slowest turn lengths and four-match worker queue times before and after remain unmeasured. Android and Linux theme checks require those platforms.
