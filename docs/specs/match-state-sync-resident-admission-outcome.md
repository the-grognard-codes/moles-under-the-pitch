# Format-4 resident admission outcome

[Issue #764](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/764)
follows [ticket 11c](match-state-sync-11c-outcome.md). Ten application tests
exercise the real checkpoint, admission and deadline paths. The fixture supplies
reported sizes and a one-shot unknown write that leaves the committed row intact.
A package-private factory overload supplies a fixed heap budget. The tests infer
residency from accepted loads and the restore counter without accessing private
application fields.

## Acceptance evidence

- An 8 MiB candidate replacing a 5 MiB snapshot exceeds the available 96 MiB
  with two other 5 MiB residents. Two pending reactions, or one reaction and
  one pending clock check, prevent eviction. The concession stays unpublished
  and the next load restores the committed revision. With no pins it commits
  after one eviction.
- A refused write consumes the fixture’s one-shot unknown outcome. The next
  save request for the same match commits successfully.
- Evicting a newer completed engine before an older active engine rules out
  plain least-recently-used eviction. A separate case tests the 30-minute
  idle cutoff. A recovery probe runs before idle cleanup and evicts the idle
  engine ahead of a newer completed engine. This rules out a policy that
  prioritizes only completed engines.
- Twelve save requests and cancellations across three 25 MiB matches advance
  each generation four times. With a 768 MiB heap, the working reserve stays
  at 100 MiB and all three engines remain resident.
- Thirty engines plus two detached probes fill 32 slots. The probes add 2 MiB,
  the next match is refused once and the original matches reconcile in place.
  A separate probe blocked by pins waits through 199 ms and publishes once at
  200 ms after deadline maintenance clears the clock check.
- Single and batch document reads, lobby summaries, record pages, seeking,
  transcripts and chat for a cold match leave all lifecycle metrics unchanged.

## Negative checks

Each temporary change ran separately against the corresponding test using
isolated compiled copies. All twelve produced assertion failures.

| Temporary change | Observed failure |
| --- | --- |
| Ignore pending reactions | Concession accepted |
| Ignore pending clock checks | Concession accepted |
| Protect every eviction candidate | Unpinned concession refused |
| Ignore completion priority | Active engine required another restore |
| Ignore idle priority | Idle cleanup released an engine after the wrong eviction |
| Sum scratch allocations | Only two matches remained resident |
| Omit probes from retained IDs | Retained charge fell by 2 MiB |
| Count only sessions at the slot ceiling | Match 33 loaded |
| Refuse reuse of a probe slot | Probe owner could not load |
| Drop the probe on admission refusal | Repair publication missing |
| Retry after 100 ms | Premature publication at 199 ms |
| Load an engine during document browsing | One extra restore and eviction |

## Validation

Temurin 21.0.11 and Maven 3.9.9 passed all 19 focused tests in
`CompactResidentAdmissionTest` and `MatchMemoryIsolationTest`.
Both classes belong to native shard 3 of 4 under the required
`Java 21 target verification` check. Neither is in the measurement exclusions.

The reported sizes exercise admission arithmetic. No peak heap measurement,
cache policy change, migration, deployment or user-facing change is involved.
