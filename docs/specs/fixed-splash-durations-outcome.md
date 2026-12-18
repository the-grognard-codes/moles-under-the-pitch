# Fixed splash durations — 2026-12-18

[Issue #648](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/648) · [Specification](fixed-splash-durations.md) · [ADR 0007](../adr/0007-server-owned-turn-sequence-presentation.md)

## Result

All seven splash kinds use their existing reading times. The close button, gap shortcut and hold setting are gone. The browser ignores the old value and removes it when storage is available. Escape stays available to dialogs and the Game Menu. Hiding a kind still closes its active card.

The change preserves the 200 ms exit, the 125 ms chained gap and the 350 ms final gap. It leaves replay speed, seeking, Skip animations, art, ordering, log text and live-region rendering unchanged. No server, protocol, synchronization or turn-clock changes were made.

## Validation

- The production browser build and 672 unit tests passed on Windows. Node used `--preserve-symlinks --preserve-symlinks-main` to avoid an inaccessible ancestor directory.
- Chrome passed the announcement, Game Menu, playback, playback motion, playback burst, reconnect and DOM-growth suites. Tests exercised all seven durations, keyboard, mouse and touch input, saved settings, hidden tabs, missing animation events, dialog focus, queued choices and recovery. The settled DOM count stayed constant for 50 additional touchdowns.
- The live and replay harness ran at 1440×900 and 390×844 with normal and reduced motion. The splash review produced 488 frames under `.tools/animated-splashes/round-1/`. Representative cards fit at both sizes and at 1024×768 and 844×390.
- The pinned JDK 21 and Maven clean install failed in `ffb-common` when the compiler closed `minimal-json-0.9.5.jar` with an access-denied error. A clean build of the base sources failed identically. Server tests could not start.
- Manual live match and replay sessions were not run. Browser checks used fixtures and viewport emulation. Physical Android and Linux were unavailable.
