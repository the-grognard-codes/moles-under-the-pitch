# Removing unused network entropy code

[#511](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/511)
follows the [inherited infrastructure review](engine-structure-review.md#inherited-infrastructure).
Removing the socket listener eliminates the dormant nested-monitor lockout
identified in [audit finding L1](../reviews/2026-11-09-concurrency-audit.md).
The endpoint probe and listener were the only implementations of the shared
interface. No caller, reflective registration or configuration selected either.

`FantasyFootballServer` constructs `Fortuna` directly. `DiceRoller` still uses
that instance, and the generator retains its entropy pools.

## Verification

- A case-insensitive `git grep` for the three deleted type names found no
  references outside `docs/` and `.notes/`. Historical reviews are unchanged.
- `mutp-ci baseline` and `mutp-ci static-checks` passed. The baseline skipped
  the opt-in Chromium viewer expiry test.
- `mutp-ci target-shards 1` passed clean verification, including all five
  recorded-dice tests. Three database tests require separate MariaDB setup.
- `mutp-ci target-shards 4` passed clean verification, including all three
  recovery-dice tests. Four database tests require isolated databases, and the
  recovery inspection test requires a retained artifact.
- The rebuilt common and server JARs contain none of the deleted classes.
  Both server distributions still include `Fortuna` and `EntropyPool`.
