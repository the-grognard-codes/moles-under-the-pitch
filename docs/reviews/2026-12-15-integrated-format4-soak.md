# Integrated format-4 soak, December 2026

**Every ADR 0014 budget passed in both halves of the second run.** The first run completed six hours and missed the worker budgets, because Firebase lookups blocked the engine worker. [#772](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/772) and [#773](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/773) removed that wait, and the second run was stopped early by an outside interruption. The maintainer accepted the two runs together and closed [#682](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/682) on 2026-12-15.

This is a sanitized summary. Sources: [first report](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/682#issuecomment-7681426637) · [comparison, with a correction](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/682#issuecomment-7750484869) · [D29 approval](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/682#issuecomment-7750668964) · [method](../operations/integrated-format4-soak.md) · [ADR 0014 budgets](../adr/0014-match-state-records-and-live-sync.md#budgets)

## The runs

| | First run | Second run |
| --- | ---: | ---: |
| Base revision, with local harness and instrumentation changes | `72e53bff4` | `a2a2f5a9c` |
| Measured window, UTC | 13 Dec, 16:05:41–22:05:41 | 15 Dec, 05:13:26–09:18:10 |
| Outcome | 6 hours, complete | 4 h 04 min 44 s, interrupted |
| Matches with five verified recipients | 163 | 119 |
| Completed matches | 163 | 118 |
| Qualifying cold restores, first / second half | 2,290 / 2,285 | 1,661 / 1,671 |
| Revision gaps, transcript drift, disconnects | 0 | 0 |

Both runs used the same Windows desktop, with two coaches and three spectators in separate Chrome contexts, real DEV authentication, a local server on schema marker 14, MariaDB in Docker and a 768 MiB heap. Play used the routine movement policy. No samples were pooled across the runs. The local harness and instrumentation changes were merged later in [PR #779](https://github.com/the-grognard-codes/moles-under-the-pitch/pull/779).

## Results

Milliseconds, first half / second half. Each value is a p99 unless the row says otherwise. Full time is one group.

| Measure | First run | Second run | Budget | Second run |
| --- | ---: | ---: | ---: | --- |
| Healthy worker task | 223.78 / 223.32 | 62.75 / 62.64 | ≤ 100 | Pass |
| Decision worker task | 230.64 / 229.38 | 65.15 / 65.25 | ≤ 100 | Pass |
| Ordinary move | 230.74 / 229.38 | 65.08 / 65.16 | ≤ 100 | Pass |
| Keyframe move | 223.46 / 226.59 | 68.79 / 65.60 | ≤ 100 | Pass |
| Cold load | 215.21 / 215.03 | 49.46 / 49.08 | ≤ 100 | Pass |
| Full time | 57.05 | 54.77 | ≤ 100 | Pass |
| Durable write of one decision | 18.67 / 18.31 | 18.33 / 18.55 | ≤ 60 | Pass |
| Restore of an active match | 24.46 / 24.30 | 24.08 / 24.51 | ≤ 60 | Pass |
| Restore of an active match, p90 | 21.56 / 21.70 | 21.43 / 21.90 | Replaced | |
| Live delivery to five recipients (`liveDeliveryMs`) | 1.52 / 1.56 | 1.68 / 1.68 | ≤ 5 | Pass |
| Decision queue wait | 587.55 / 611.08 | 6.14 / 0.14 | None | Observed |
| Cold-load queue wait | 32.98 / 34.39 | 0.11 / 15.73 | None | Observed |

| Storage check | First run | Second run | Limit |
| --- | ---: | ---: | ---: |
| Largest late / early snapshot ratio | 1.0822 | 1.0818 | 1.25 |
| Catch-up tail, records | 5 | 5 | 32 |
| Catch-up tail, bytes | 65,493 | 65,091 | 65,536 |
| Keyframe every 32 revisions, records checked | 19,276 | 14,053 | No violations |

No failed worker task exceeded 2,000 ms in either run.

## What changed between the runs

- **Firebase.** In the first run, 1,550 of 38,797 healthy worker tasks took more than 100 ms, and in 1,546 of them the Firebase lookup alone did. In the second run, 4 of 28,305 did, with no lookup in any of them. All 837 remaining lookups were on authentication requests.
- **Spectator recovery.** In the first run, two spectators had transcript authentication errors followed by a missed delivery, and the harness reloaded their pages. The second run had no such errors, reloads or missed deliveries.

## Correction to the first report

The first report said that delivery to five recipients took about 30 ms and missed its 5 ms budget. It had used a broader timer that also includes building offers and publication. The budget applies to `liveDeliveryMs`, which passed in both runs.

| p99, ms | First run | Second run |
| --- | ---: | ---: |
| `liveDeliveryMs` | 1.52 / 1.56 | 1.68 / 1.68 |
| `coachOfferMs` | 15.48 / 15.64 | 17.26 / 17.09 |
| `publicationMs` | 29.68 / 29.61 | 31.22 / 30.64 |
| `projectionDeliveryMs`, the broader timer | 30.58 / 30.49 | 32.61 / 32.00 |

These timers overlap, so their values can't be added.

## Restore target (D29)

The maintainer approved p99 ≤ 60 ms for restoring an active match, in each half independently, replacing the provisional p90 ≤ 60 ms.

## Limits of this evidence

- **The second run did not finish.** It stopped during a match, at revision 76, within seconds of a Codex update on the desktop. The exact cause is unconfirmed. It has no final memory census or heap dump, and its figures were rebuilt from retained browser and worker records.
- Play was routine movement, one match at a time. The runs don't establish performance for rare actions, concurrent matches or the hosted environment.
- Restored snapshots ranged from about 96 KB to 109 KB.
- The timers run on the server. They exclude network receipt and browser paint.
- No forced failure of token renewal was exercised.
- Raw logs, identities, credentials and heap data are private and are not committed.
