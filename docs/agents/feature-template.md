# Standard work item template

Use this template for every feature, improvement, spec, or ticket unless the project documents its own (for example `docs/spec/README.md`). The sections answer, in order: What is it? → Why do we want it? → How does it work now? → What are we changing? → Exactly how should it behave? → How do we know we're done? → What rules must we obey? → Any hints about how to build it? → How should you prove it works?

## Rules

- In project copies, keep the sections, standard bullets, and dispatch contract unchanged. Fill in only the project-profile placeholders. In each work item, add item-specific bullets after the standard ones.
- Context / Existing Behavior cites code as `path:line` so a reviewer can check it.
- Acceptance Criteria are checkable statements a reviewer can tick off.
- When a project has no documented template, add this one to the project before writing its first spec.
- If the project files issues on GitHub, mirror its copy's work item body as `.github/ISSUE_TEMPLATE/feature.md` with Markdown issue template frontmatter. Keep the `##` section headings the review reads.
- `ready-for-agent` marks a fully specified work item. Implementation starts only when the maintainer adds `turn:codex`. Neither label authorizes merging. See the [turn labels](https://github.com/the-grognard-codes/the-grognards-agent-configs/blob/main/agent-dispatch/README.md#turn-labels).

### Dispatch contract

- Include checkable Functional Requirements and Acceptance Criteria.
- Match the tier line to the issue's tier label. The default tier has no label.
- List only checks a worker container can run under Worker checks.
- Only the maintainer or trusted agent identities may write or edit the issue body. An edit by anyone else makes it untrusted.
- Leave delivery to the dispatcher. It owns Git and all GitHub writes.

## Template

```markdown
# Feature: Summary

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
```

When updating this template, keep the [GitHub issue template](../../.github/ISSUE_TEMPLATE/feature.md) in sync from the tier line onward.
