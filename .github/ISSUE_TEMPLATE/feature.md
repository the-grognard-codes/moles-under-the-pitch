---
name: Feature
about: Propose a feature, improvement, or implementation ticket.
title: "Feature: "
labels: needs-triage
---

# Feature: Summary

**Tier: default | light | complex.** Reason for this tier.
<!-- Choose one tier and match the issue's tier:* label. -->

## Abstract

## Objective

## Context / Existing Behavior

<!-- Cite relevant code as path:line. -->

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
- [ ] Checkable outcome 1
- [ ] Checkable outcome 2

## Constraints
- For UI changes, verify themes and layout in headless Chromium at the desktop and mobile viewports the browser suites use.
- MUTP colors, typography, style, and themes shall be preserved. Reuse CSS and other UI/UX scaffolding where appropriate.
- Create a new branch for this work.
- Preserve unrelated working-tree changes.
- Follow existing repository conventions.
- Deliver on a work branch through a PR that references the issue. In a dispatched run the dispatcher creates the branch, commits, pushes and opens the PR. Do not merge the PR or enable auto-merge. The maintainer merges after review.

## Implementation Guidance
- Implementation guidance 1

## Validation

**Worker checks**

- Create new or update existing regression tests as required.
- Before handing this back for visual review, check affected live-play, replay, and recovery paths, and update assertions tied to the changed appearance or timing. State exactly which checks ran.
- List item-specific checks the worker can run by command or CI job name.

**Maintainer checks**

- Include only checks that require access the worker lacks, such as credentials, production access, or a real device. Give the reason for each check.
- When a check requires a specific host or device, name it and explain what headless Chromium cannot verify.

## Completion Notes

- Unit, browser and game-server build tests should be performed after code changes are complete.
- Failures in these tests should prompt one or more debug session rounds until the code is clear, a roadblock is encountered, or user input is needed.
