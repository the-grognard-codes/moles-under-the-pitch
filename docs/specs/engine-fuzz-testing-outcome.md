# Seeded BB2025 engine fuzzing (#860)

## Run

The test host used Temurin 21.0.11+10 and Node 26.12.1 on Windows. The base
was `7ef06d0f6e0bf5c45cb2d65de43e5b735174baa4` with the implementation in
the working tree. The final prepared build hash was
`760c83385c60c9aca3aa522cb8fcaf5cfc6297755f615474220bf31c483ec3fe`.
The worker needed a local Java path-resolution workaround for the sandbox
and loaded the existing Byte Buddy agent at startup. Elapsed times are local
observations only.

```sh
node tools/validation/fuzz.mjs --matches 500 --seed 1 --workers 4 --out .tools/final-fuzz
```

Of 500 starts, 498 reached full time and two failed with `no_decision` at
the same offer check in `play`. The run exited 1 after 549.944 seconds.
It made 117,701 decisions (235.402 per start) and completed 2,044 duplicate
and restore probes. Every offered action kind was chosen at least once.
No match was interrupted. Only the five seeds affected by the Solid Defence
retry change differed in decision hash from the exploratory run.

The first exploratory run of seeds 1–500 used ten workers. It completed 493
games in 419.01 seconds and recorded seven failures in 116,970 decisions.
Five were false positives. Solid Defence allows a coach to move players into
an illegal formation and rejects confirmation until the coach repairs it.
The fuzzer now restores the original positions using offered moves after
a rejection. Seeds 209, 327, 385, 387 and 389 each completed on retry.

The four PR seeds completed in 897 decisions. The required 20-seed run
completed 19 games in 4,530 decisions and exited 1 for seed 10.
The two failing seeds below reproduced individually with identical decision
hashes. They share one observed failure mode.

## Issue draft — A kick-off blitz can leave the coach without a target or exit

**Impact** Both coaches can get stuck before full time after choosing an
offered blitz. The engine accepts the request and enters
`PLAY/SELECT_BLITZ_TARGET`. The deciding coach has no prompt or action to
continue. The fuzzer reports `no_decision`.

**Reproduction** Prepare the test host as described in
[tools/README.md](../../tools/README.md#bb2025-engine-fuzzing), then run
each command separately.

```sh
node tools/validation/fuzz.mjs --matches 1 --seed 10
node tools/validation/fuzz.mjs --matches 1 --seed 102
```

| Seed | Last accepted request | Decision SHA-256 |
| --- | --- | --- |
| 10 | Home confirms the event and declares a blitz with player 3 at revision 92, decision 140 | `ff45407f45a24b64cd9489986736f3eb0ec248da84a355c04202eb6c701c9604` |
| 102 | Away confirms the event, forgoes player 11 and declares a blitz with player 1 at revision 7, decision 58 | `bc7800353b10e76702a359e37a47764d12703de4a852e7e78514f3743bc080e1` |

**Expected** A legal blitz declaration should lead to at least one legal
target or another way to continue. Check how the kick-off declaration
and target offers in `CoreTurnActions` handle unreachable opponents.
Cover both sides and verify that both seeds advance past the empty menu.
