# Engine separation proposal review outcome

[Strategy #792](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/792) · [Map #550](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/550) · [Request](game-engine-review-adr.md) · [Proposed ADR](../adr/engine-separation.md) · [PR review](https://github.com/the-grognard-codes/moles-under-the-pitch/pull/815#pullrequestreview-6428442693)

**The decision remains proposed.** This revision addresses the review of
`1c93e6295`. It changes documentation only. The [acceptance and handoff](game-engine-review-adr.md#acceptance-criteria-and-handoff)
still require a linked maintainer decision, numbering, related revisions,
review and checks before merge.

## What the draft now specifies

- The match application freezes one configuration at creation. Teams owns
  eligibility. The engine consumes play settings and a selected session.
  Startup supplies separate lookups for configuration and presentation.
- Only standalone staged frames bypass the local authorization refresh.
  **Revoked viewers can still see transient positions and selections.**
  The request identifies the ADRs and map invariants to revise on acceptance.
- Each ruleset maps decisions to shared phases. The synthetic match checks
  those markers through recovery and replay. The smaller mode remains a
  configuration-only proof. A separate High Kick override follows the
  comparison of the BB2025 default with its existing behavior.
- The [implementation stages](game-engine-review-adr.md#implementation-stages)
  require calibrated regression rules and behavioral tests before production
  changes. The proposal preserves accounts, saved teams and same-build
  recovery. Each incompatible match reset requires separate approval.

## Verification and limits

Compared the ownership diagram with the base request and rendered it in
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
is available. **The original review transcript and direct evidence of the
individual maintainer decisions remain unverified.** Live issue discussion
was unavailable without GitHub authentication. The measurements, match
proofs and reset rehearsals belong to later work.
