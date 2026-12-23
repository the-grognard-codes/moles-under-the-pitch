# Feature: Automate ADR 0015 desktop performance comparisons for pull requests

**Tier: complex.** Reproducible multi-revision measurements gate production engine changes across several workloads.

[Issue #865](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/865) · [Operator instructions and verification](engine-performance-runner-outcome.md)

## Abstract

Give the maintainer one desktop command, `.\tools\engine-performance.ps1 -PR 862`, to compare a pull request with its clean merge base and the accepted desktop baseline. Use #862 (saved teams and preparation) and #863 (worker deadlines) as the first acceptance cases before those changes merge.

## Objective

Catch individual regressions and cumulative drift throughout the #550 implementation backlog, preserve repeatable evidence and make a missing measurement visible before merge.

## Context / Existing Behavior

- `docs/adr/0015-engine-separation.md:75-100` and `docs/specs/game-engine-review-adr.md:251-268` require comparable desktop measurements, fresh controls and independent budgets.
- [#822 acceptance](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/822#issuecomment-7939545526) pins clean `cee783ca1`. Use the [original measurements](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/792#issuecomment-7926161979) and [qualified limits](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/792#issuecomment-7933937936).
- `tools/diagnostics/storage-gate/run.sh:59-90`, `tools/diagnostics/storage-gate/report.mjs:68-127` and `tools/validation/engine-replay.mjs:10-20` provide individual checks. #827 and #825 also require saved-team and worker evidence. Current reports do not automatically compare all three revisions.

## In Scope
- A Windows entry point, WSL2 runner, environment checks, isolated builds, full and targeted profiles, versioned limits and persistent local reports.
- Replay, training, storage, delivery, cold restore, worker deadlines and the saved-team and preparation paths. Add repeatable probes where the desktop baseline lacks separate measurements.

## Out of Scope
- Production behavior changes, CI deployment, cloud runs, routine soak tests, new laptop or NUC requirements and automatic recalibration.
- Automatic posting or merging, changes to #862 or #863, and granting PR code access to GitHub credentials.

## Functional Requirements
- Resolve and record the PR head, target and actual merge base. Use clean, isolated checkouts on Linux storage and preserve the user's checkout. Keep the trusted comparison logic independent of the candidate.
- Verify the qualified host and toolchain, use fixed inputs, check equivalent decisions and outcomes, then compare sequential runs under matched conditions.
- Compare the PR against its base and both against the accepted desktop baseline. Calibrate new operation comparisons separately on the pinned revision. Document coverage, sampling, limits, and missing qualification. Keep historical thresholds unchanged.
- Enforce ADR 0006 and ADR 0014 independently, by half and ordinary/keyframe class where applicable. Repeat a warning with a fresh base and candidate. Distinguish a reproducible candidate regression from existing drift or noisy controls.
- Emit PASS, FAIL or INCONCLUSIVE with distinct exit codes, reasons, revisions, per-operation values and evidence paths. Retain Markdown and machine-readable history without sensitive data. Never pass incomplete, mismatched, stale or unsupported evidence.

## Acceptance Criteria
- [ ] From the reference desktop a PR number selects a complete comparison without manually preparing either revision. Full and targeted profiles identify their coverage.
- [ ] Automated tests cover revision isolation, host mismatch, equivalent inputs, thresholds in both directions, fresh repeats, cumulative drift, absolute breaches and incomplete evidence.
- [ ] #862 exercises saved-team reads, edits, catalogs, preparation, joining, freezing, restore and continuation. #863 exercises the worker deadline, failure ceiling and affected match operations. Each has a reproducible desktop report and either a substantiated verdict or explicit blocking gaps.
- [ ] A clean-control comparison and a known slowdown demonstrate that the runner distinguishes equivalent work from a regression. Preserve the evidence and document the commands and interpretation.

## Constraints
- For UI changes, verify themes and layout in headless Chromium at the desktop and mobile viewports the browser suites use.
- MUTP colors, typography, style, and themes shall be preserved. Reuse CSS and other UI/UX scaffolding where appropriate.
- Preserve unrelated working-tree changes.
- Follow existing repository conventions.
- Deliver on a work branch through a PR that references the originating issue. In a dispatched run, the dispatcher owns Git and all GitHub writes. It creates the branch, commits, pushes, and opens the PR. Do not merge the PR or enable auto-merge. The maintainer merges after review.

## Implementation Guidance
- Reuse the existing diagnostics. Keep PR-specific selection separate from the measurement code. Where no qualified threshold exists, retain provisional measurements and flag limits requiring approval.
- Keep the desktop idle and run serially. Store raw logs outside source control. Link this work to the #792 handoff and use it before clearing the performance requirements on the first two PRs.

## Validation
- Create new or update existing regression tests as required.
- Exercise the runner with deterministic fixtures and isolated local Git revisions. Verify the two live PR resolution plans without running PR code on an unqualified host.

**Worker checks:** Run every check the worker supports. Report which ran and why each unavailable check could not run.

- Run the applicable checks: `mvn test` for Java, `npm test --prefix browser-client` for browser unit tests, `npm run test:browser --prefix site` for headless browser suites, and the Static delivery CI checks for assets and Hosting artifacts.
- Before handing this back for visual review, check affected live-play, replay, and recovery paths, and update assertions tied to the changed appearance or timing.

**Maintainer checks:** List only checks that require access, credentials, a real device, or a host OS unavailable to the worker. Give the reason for each.

- On the calibrated Ryzen 7 5700X desktop under WSL2, run #862 and #863 serially, verify host conditions, inspect fresh controls, failures and drift, and retain the reports. Workers cannot certify that host or approve recalibration.

## Completion Notes
- Run the project's test and build suites after code changes are complete.
- Failures in these tests should prompt one or more debug session rounds until the code is clear, a roadblock is encountered, or user input is needed.
