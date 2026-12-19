# Computer coach pacing outcome

[Issue #649](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/649) · [Design](computer-coach-pacing.md)

## Delivered

- The daemon opts live workers into pacing. The publisher attaches the publication time, normal presentation duration and speed outside the state. The browser and server share the timing resource. Matching weather cards count once. When no public frame is available, the worker has only the decision gap.
- The worker uses the proposed 1,000, 600 and 150 ms gaps. It keeps walking through intervening rolls, replaces stale decisions, and reschedules an unsent choice when the speed changes. Match controls bypass the wait. Opponent-turn responses are capped at 600 ms and timed reactions reserve three seconds.
- Game Settings offers 0.5×, 0.75×, 1×, 1.5× and 2× to the human coach. The browser restores the preference on authentication. The server keeps it in memory. Policy input, training, stored records and engine decisions are unchanged.
- The overnight latency soak defaults to off and accepts `--pace off|slowest|slow|normal|fast|fastest`. It records the mode and multiplier and checks that the server accepted the setting. The integrated soak is unchanged.

## Validation on Windows

- Browser build and all 675 unit tests passed. The game-menu suite passed at four viewport sizes with keyboard and spectator checks. Playback-burst passed with both motion settings.
- Six focused worker tests passed, including the fake-clock worker transport, deadline changes, movement and import isolation. The full computer-player run needed Node's force-exit option after Windows denied process cleanup. 86 tests passed. The same 16 tests failed on base `3a175efdd` due to retention path access and Windows process controls.
- Both presentation budget tests passed via Maven Surefire. Maven reactor tests failed on both revisions when javac closed a dependency archive in ffb-common. The adapter suite and the base computer adapter case encountered ClassGraph directory access denial.
- Two games with seed 42 and one worker were attempted on each revision. ClassGraph failed during engine creation on both. No decision hashes or throughput comparison was available.
- The overnight script passed syntax checking. A simulated socket verified off and Normal overrides and acknowledgement handling.

## Live evidence still needed

The signed-in dev stack and saved teams were unavailable. Neither short overnight run nor the six full games against Bugman and Bogruk at Normal and both extremes ran. Foreground backlog, continuous walk appearance, slowest turn lengths and four-match worker queue times before and after remain unmeasured. Android and Linux theme checks require those platforms.
