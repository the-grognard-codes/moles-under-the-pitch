# Engine separation proposal review outcome

[Strategy #792](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/792) · [Map #550](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/550) · [Request](game-engine-review-adr.md) · [Proposed ADR](../adr/engine-separation.md) · [PR review](https://github.com/the-grognard-codes/moles-under-the-pitch/pull/815#pullrequestreview-6428442693)

**The decision remains proposed.** [Claude’s second review](https://github.com/the-grognard-codes/moles-under-the-pitch/pull/815#pullrequestreview-6428599702)
confirmed the ten earlier findings were addressed on `35a618231`.
The [next review](https://github.com/the-grognard-codes/moles-under-the-pitch/pull/815#pullrequestreview-6428751674)
confirmed all four follow-ups on `2ad2cba59` and identified one remaining
question about the staging declaration. The revised proposal specifies
the stage kind, the outcome of each ending action and the legality check
at the adjustment limit and on forced confirmation.
The [maintainer’s design record](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/792#issuecomment-7881747414)
covers the choices through the second review. The maintainer also agreed
to the staging clarification for this draft. [Final acceptance](game-engine-review-adr.md#acceptance-criteria-and-handoff),
numbering, related revisions, review and checks still precede merge.

## What the draft now specifies

- The match application freezes one configuration at creation. Teams owns
  eligibility. The engine consumes play settings and a selected session.
  Startup supplies separate lookups for configuration, presentation and
  team catalogs. Teams resolves new drafts and existing saved teams by
  ruleset and catalog version. Team creation selectors are deferred.
- Only standalone staged frames bypass the local authorization refresh.
  **Revoked viewers can still see transient positions and selections.**
  The request identifies the ADRs and map invariants to revise on acceptance.
- Each ruleset maps decisions to shared phases. The synthetic match checks
  those markers through recovery and replay. The smaller mode remains a
  configuration-only proof. The rules session declares staging and the
  application restricts staged changes to positions and selections in memory.
  Stage 4 must reject a test procedure that tries to stage a die roll.
  The High Kick proof checks loss of unconfirmed placements on cold recovery
  and one durable confirmation.
- The [implementation stages](game-engine-review-adr.md#implementation-stages)
  require calibrated regression rules and behavioral tests before production
  changes. Reproducible cumulative drift holds work on affected operations
  until correction or an approved recalibration. Absolute budgets still apply.
- The request keeps the issue’s independent requirements separate from
  proposed policy. The proposal preserves accounts, saved teams and same-build
  recovery. Each incompatible match reset requires separate approval.

## Verification and limits

**Second review follow-up.** Rechecked documentation links, source ranges,
the unchanged diagram against #550 and whitespace. All four engine-review
report tests passed. This revision changes documentation only.

**Earlier validation.** Compared the ownership diagram with the base request and rendered it in
Chromium. Checked local links, heading targets, pinned source ranges,
stage dependencies and whitespace. All four engine-review report tests,
678 browser unit tests and 13 site tests passed. The BB2025 source audit,
asset delivery check, site checks, Firebase environment validation and
browser inventory passed.

**The following failures also occurred on base `36216074e`.** The Windows
worker denied Git Bash startup, filesystem links, some path checks and
process cleanup. These affected the tooling tests, asset sync test,
computer coach tests and both Hosting builds. Artifact verification lacked
the builds and static delivery failed its prerequisite. The Python rules
coverage test expected 388 excluded sources and counted 390 on both trees.

The [feasibility summary](game-engine-review-adr.md#independent-feasibility-review)
is available. The original independent review transcript has no public
link. The measurements, match proofs and reset rehearsals belong to later
work.
