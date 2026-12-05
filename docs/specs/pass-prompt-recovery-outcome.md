# Pass prompt recovery outcome

[Issue #691](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/691) | [Spec](pass-prompt-recovery.md) | [ADR 0004](../adr/0004-durable-recovery-journal.md)

The Hail Mary step now preserves a saved null result while it waits on the pass sequence's stack. The decoder reads the legacy `passFumble` flag only when there is no result and the flag is present. Production checkpoints already saved at these prompts can be loaded directly using the existing formats.

## Acceptance evidence

- Human and Orc passers each resume from a team re-roll after a forced fumble. At On the Ball, the defending coach can move a player or decline and let the pass proceed.
- Each continuation compares the dice state, native gameplay reports, legal choices, and both coach views with the uninterrupted session.
- A Hail Mary throw resumes at its own re-roll with the saved fumble. The legacy true and false flags still decode as `FUMBLE` and `INACCURATE`, respectively.
- Both ordinary pass re-roll tests and both On the Ball tests reproduced `RECOVERY_CORRUPT` on the base commit.

## Validation

The focused Java run passed 150 recovery and pass tests, including the MariaDB recovery journal and JDBC recovery budget tests, the Hail Mary state tests, and the pass workflow. Three opt-in tests required a retained recovery artifact or an isolated R4 database.

The existing compact snapshot suite passed all 16 tests, restoring three pending pass boundaries across its two seeded matches.

All four Java verification shards, baseline validation, static delivery, local review tooling, and the game-session build passed.

Hosted browser journeys, interaction shard 2, and the pass, square-target, Hail Mary, and On the Ball journeys passed. The aggregate browser command reached its timeout. The remaining interaction suites ran separately, and the coverage gate reported failing interaction dependencies. The touchdown splash, animation frame sampling, double-click confirmation, and style-loading failures reproduced on the base commit.
