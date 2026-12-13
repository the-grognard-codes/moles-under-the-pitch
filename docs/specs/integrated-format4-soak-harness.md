# Feature: Build the integrated format-4 soak harness for #682

Issue: [#765](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/765).

Use the [integrated runbook](../operations/integrated-format4-soak.md) for the
browser workload and the [outcome report](integrated-format4-soak-outcome.md)
for validation and remaining acceptance work.

Supersedes #597 and supplies the measurement tooling for #682 (ticket 19b of #651).
Local mirror: `docs/specs/integrated-format4-soak-harness.md`.

**Tier: default.** Extend the existing browser driver and storage measurement tooling with a repeatable workload and report.

## Abstract

Check in an integrated soak driver, collector and report for the final Browser V2 and format-4 stack. Carry forward the measurement fixes from #597 and gather the evidence #682 needs to evaluate the ADR 0014 budgets and propose an active-restore p99 target.

## Objective

A maintainer can run the documented workload on a dedicated marker-14 Compose stack and reproduce the #682 report from local evidence. The harness proves that it can collect valid samples and report misses. #682 owns the sustained acceptance run, the proposed restore p99 target and follow-up tickets for budget misses.

## Context / Existing Behavior

- The November 20 integrated soak ran two concurrent AI matches. #597 records its gaps in heap sampling, abandonment, Hit and Run and rate-limit attribution. The original integrated driver and collector are in the off-GitHub archive. [November 20 report](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/main/docs/reviews/2026-11-20-integrated-dev-soak.md)
- `browser-client/test/overnight-soak.mjs:125` observes applied Browser V2 revisions and checks them against an authorized transcript read. It drives gameplay but does not schedule cold restores or produce the #682 report.
- `ffb-server/src/test/java/com/fumbbl/ffb/server/match/StorageAcceptanceWorkload.java:77` evicts the resident session before an authorized socket load. `tools/diagnostics/storage-gate/report.mjs:89` reports active-restore p90 by half. The ticket 19a storage gate had 14 samples per half. [Storage gate report](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/main/docs/specs/match-state-sync-19a-outcome.md)
- `ffb-server/src/main/java/com/fumbbl/ffb/server/local/BrowserRequestTiming.java:83` emits queue and request-phase timings. Use those timings to distinguish native reconstruction from whole-worker load and browser-visible latency.
- ADR 0014 and #650 provide the comparison points. Restore currently has a p90 budget of 60 ms through native reconstruction. The proposed p99 requires the larger sample in #682. [ADR 0014 budgets](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/main/docs/adr/0014-match-state-records-and-live-sync.md#budgets)

## In Scope

- Check in the driver, collector, report and a runbook for preflight, a short integrated run and the sustained #682 workload. Use current Browser V2 with format-4 storage on a dedicated marker-14 Compose project.
- Add a repeatable cold-restore workload and the collection and reporting needed for every ADR 0014 budget.
- Carry forward #597's heap diagnostics, in-window abandonment probe, Hit and Run regression coverage and rate-limit attribution.

## Out of Scope

- Changing product behavior, including the Hit and Run dialog, or changing rate limits and performance budgets.
- Applying a migration to the shared dev stack, deploying to hosted environments or conducting #682's final acceptance run as part of this tooling ticket.

## Functional Requirements

- Record the exact source revision, server and browser build identities, schema marker, runtime versions, heap setting, workload configuration, active recipient count and measured window. Preflight must validate the dedicated stack, format-4 gameplay, required telemetry and the abandonment path before gathering acceptance evidence.
- In the sustained configuration, collect **at least 100 successful cold restores of active matches** across first- and second-half positions and multiple matches while the gameplay workload runs. For each counted sample, use an authorized load after confirmed eviction of volatile match state, verify reconstruction at the expected durable revision and correlate the load with its server timing. Record failed or timed-out loads and warm reconnects separately. Report the sample count, p50, p90, p99 and maximum through native reconstruction, whole-worker time and queue wait for each half. Preserve the per-request data needed to recompute them.
- For each applicable half, report durable decision write p99, healthy whole-worker p99, projection and delivery p99 to **two coaches and three spectators** excluding the durable commit, and full-time worker p99. Report the current restore p90 budget and observed restore p99 separately. Verify the early-to-late snapshot size ratio, the 32-revision keyframe cadence and the catch-up tail caps of 32 records and 64 KiB. Report sample counts, the relevant #650 comparison where available, and whether each budget passed, missed or lacked evidence. Keep queue wait separate from worker execution. Record failed request duration and any breach of the ADR 0006 ceiling.
- Keep the browser's applied-state check against the authoritative recorded projection and verify advancing live delivery to both coaches and all three spectators during the measured workload. Record disconnects, gaps, drift, failed requests, restarts, OOMs and quarantines so a partial run is visible in the report.
- Take heap censuses after at least 10 seconds without a completion or restore, or record the in-flight requests alongside each census. Keep the top 50 histogram rows and one end-of-run heap dump locally. Record the abandonment terminal reply inside the measured window. At Hit and Run, select a pitch move or decline without dropping the match.
- Attribute each `RATE_LIMITED` response to request type, operation where applicable and a correlated request ID. Keep diagnostics probes within the per-connection limit. Keep raw evidence, including heap dumps, local. Publish a sanitized summary without credentials, tokens, private account identifiers or private match data.

## Acceptance Criteria

- [ ] The checked-in runbook starts a dedicated Compose project and produces a report from a 15-minute integrated smoke run on the current marker-14 build. The run demonstrates authenticated Browser V2 gameplay, advancing delivery to five recipients, a timed cold restore in each half, and the abandonment terminal reply inside the measured window.
- [ ] A focused workload demonstrates the 100-success threshold with real cold restores. The report shows per-half counts and percentiles, separate queue wait, and the rejected, failed and warm-load counts. A regression check rejects duplicate or invalid samples and refuses to mark the sustained configuration complete below 100 qualifying restores.
- [ ] The report accounts for every ADR 0014 budget, exposes misses and insufficient samples, and can be regenerated from the retained local evidence. A genuine performance miss remains reportable evidence for #682.
- [ ] The smoke captures a top-50 heap histogram with census timing context, a local end-of-run heap dump and request attribution for rate-limited responses. A fixture for Hit and Run completes the dialog without dropping the match. A synthetic rate-limit fixture can verify attribution when the smoke sees no throttling.
- [ ] The driver, collector and report have focused tests for pure helpers and coverage for the sample validity and completeness rules. The committed example report contains only sanitized data.

## Constraints

- For UI changes, verify themes and layout in headless Chromium at the desktop and mobile viewports the browser suites use.
- MUTP colors, typography, style, and themes shall be preserved. Reuse CSS and other UI/UX scaffolding where appropriate.
- Preserve unrelated working-tree changes.
- Follow existing repository conventions.
- Deliver on a work branch through a PR that references the originating issue. In a dispatched run, the dispatcher owns Git and all GitHub writes. It creates the branch, commits, pushes, and opens the PR. Do not merge the PR or enable auto-merge. The maintainer merges after review.
- Use an isolated local stack and identified test accounts. Schedule the measured run without a competing soak or build on the host.
- ADR 0006 and BB2025 apply. The workload must use the current game, storage and delivery paths.

## Implementation Guidance

- Reuse the browser driver's applied-state checks and the storage gate's eviction, socket load, timing and reporting logic where appropriate. Use a harness-owned control for eviction and standard authorized loads for measurement. Count each load once and preserve the stage and outcome for every attempt.
- Keep the 15-minute integration smoke and the restore-count check independently runnable. Document the invocation and stopping criteria for #682, including what makes a run incomplete. Record metric definitions so differences from #650 are visible.

## Validation

- Create new or update existing regression tests as required.

**Worker checks:** Run every check the worker supports. Report which ran and why each unavailable check could not run.

- Run the applicable checks: `mvn test` for Java, `npm test --prefix browser-client` for browser unit tests, `npm run test:browser --prefix site` for headless browser suites, and the Static delivery CI checks for assets and Hosting artifacts.
- Before handing this back for visual review, check affected live-play, replay, and recovery paths, and update assertions tied to the changed appearance or timing.
- Verify the report against both complete and incomplete evidence. Run the short integration and restore-count checks wherever an isolated stack and test identities are available.

**Maintainer checks:** List only checks that require access, credentials, a real device, or a host OS unavailable to the worker. Give the reason for each.

- Run any remaining integrated preflight on the maintainer's Docker Desktop host if the worker lacks Compose, the mounted dev credential or authenticated test accounts.

## Completion Notes

- Run the project's test and build suites after code changes are complete.
- Failures in these tests should prompt one or more debug session rounds until the code is clear, a roadblock is encountered, or user input is needed.
