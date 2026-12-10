# Pushed player pose update

[Issue #760](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/760) requires each pushed player’s new square and pose to appear in the same React commit.

`LivePitch` keeps the previous view and its facings together in React state and recalculates facings during render when the view changes. React commits the updated square and pose together. The existing facing rules still handle resets and preserve facing history. Camera controls, movement paths, and artwork use the existing code.

The `push-artwork-ui.mjs` observer records each pushed marker’s coordinates and pose during ordinary and chain pushes for both coaches and the spectator. With the original effect in place at `0b3b2ef77`, the added assertion observed `away:1` at `(12, 6)` with `front` instead of `back45`. With the render fix in place, ten consecutive runs passed with the original artwork assertions intact.

The browser unit suite passed all 642 tests, including the five unchanged `player-facing.test.ts` tests. `projected-pitch-ui.mjs` and `setup-drag-ui.mjs` passed. A headless Chromium comparison at 1440 × 900 and 412 × 915 confirmed turf, Gatehouse, pitch bounds, and the resolved pushed artwork at fit zoom. The auxiliary 0.6× mobile check found the same absence of turf on the base and with the fix.

`mutp-ci browser-interactions 2` passed all nine suites, and `mutp-ci browser-interactions 3` passed all eighteen. `mutp-ci static-checks` passed, including the DEV and PROD Hosting builds and artifact verification. Required GitHub CI covers the hosted journeys, interaction shards 1 and 4, and the full PR gate.
