---
name: Feature
about: Propose a feature, improvement, or implementation ticket.
title: "Feature: "
labels: needs-triage
---

**Tier: default | light | complex.** <one-line reason>

## Abstract

## Objective

## Context / Existing Behavior

## In Scope
- In scope 1
- In scope 2

## Out of Scope
- Out of scope 1
- Out of scope 2

## Functional Requirements
- requirement 1
- requirement 2

## Acceptance Criteria
- [ ] ac 1
- [ ] ac 2

## Constraints
- For UI changes, verify themes and layout in headless Chromium at the desktop and mobile viewports the browser suites use.
- MUTP colors, typography, style, and themes shall be preserved. Reuse CSS and other UI/UX scaffolding where appropriate.
- Preserve unrelated working-tree changes.
- Follow existing repository conventions.
- Deliver on a work branch through a PR that references the originating issue. In a dispatched run, the dispatcher owns Git and all GitHub writes. It creates the branch, commits, pushes, and opens the PR. Do not merge the PR or enable auto-merge. The maintainer merges after review.

## Implementation Guidance
- freeform guidances 1

## Validation
- Create new or update existing regression tests as required.

**Worker checks:** Run every check the worker supports. Report which ran and why each unavailable check could not run.

- Run the applicable checks: `mvn test` for Java, `npm test --prefix browser-client` for browser unit tests, `npm run test:browser --prefix site` for headless browser suites, and the Static delivery CI checks for assets and Hosting artifacts.
- Before handing this back for visual review, check affected live-play, replay, and recovery paths, and update assertions tied to the changed appearance or timing.

**Maintainer checks:** List only checks that require access, credentials, a real device, or a host OS unavailable to the worker. Give the reason for each.

- None.

## Completion Notes
- Run the project's test and build suites after code changes are complete.
- Failures in these tests should prompt one or more debug session rounds until the code is clear, a roadblock is encountered, or user input is needed.
