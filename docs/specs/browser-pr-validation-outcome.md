# Browser validation on pull requests

## Summary

The check to require after merge is **Browser verification**. Checks classifies the complete merge-base-to-head diff, including both paths of a rename. The reusable workflow receives the PR merge commit with read-only permissions and verifies the commit before running the suites. [Issue #700](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/700) · [Validation design](parallel-validation.md)

| Checks event | Expected browser result |
| --- | --- |
| Browser-relevant PR, unknown path, or classifier error | Hosted journeys and all four interaction shards pass complete coverage |
| PR confined to allowlisted documentation | Suite skipped, aggregate passes |
| Manual dispatch with full browser validation selected | Same complete coverage as a browser-relevant PR |
| Push to main or manual dispatch without full browser validation | Suite skipped |

## Evidence

Recovered the unpublished implementation onto main after #711 merged. All 28 classifier and coverage tests and all 618 browser-client unit tests passed in the recovered checkout. The static site production build passed. The pull request records the hosted and interaction results for this revision.

[PR #726](https://github.com/the-grognard-codes/moles-under-the-pitch/pull/726) records the full browser path, including the hosted job, four interaction shards, Complete browser coverage, and Browser verification.

## Verify the docs-only path on GitHub

Use a PR whose complete merge-base-to-head diff contains only qualifying documentation. Check both paths of any rename. Ordinary Markdown under `docs/` qualifies for both skips. Asset READMEs and `site/updates.json` require browser validation. Record the live evidence in [issue #729](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/729) or its PR after CI completes. [Java classifier outcome](checks-skip-java-docs-only-outcome.md) · [MariaDB gate outcome](persistence-contracts-outcome.md)

1. Record the PR and Actions run links, the PR head and base SHAs, and the changed paths. Record the `refs/pull/<number>/merge` SHA tested by Actions from the checkout log in **Static assets, unit tests and Hosting artifacts**. Use that run's checkout SHA because the merge ref can move after the run.
2. Confirm classification passed and `full-browser`, **Validate**, all four **Java 21 state tests** shards, **Firebase game session service**, and **MariaDB persistence contracts** were skipped. Confirm **Browser verification** passed with `Browser suite result was skipped.` and **Java 21 target verification** passed with the message confirming that the Java shards and persistence contracts were intentionally skipped.
3. Record the results of **Static delivery**, the static job including DEV and PROD Hosting artifact assembly and verification, **Local review lifecycle and computer player**, and **Workflow and secret checks**. Include the code quality and code scanning results required by the active rules. Confirm the dispatcher hands the checked head to Claude after required checks resolve and link the handoff.
4. Record the effective `main-branch-protection` ruleset version and confirm strict status checks are enabled. After maintainer approval, confirm GitHub considers the checked head current with `main` and mergeable without bypassing required checks. If `main` advances before verification, refresh the PR and record the new head, merge SHA, and Actions result. [Current-main merge checks](../operations/main-merge-checks.md)

## Merge danger

The workflow change is reversible. Its impact is PR check duration and merge eligibility once the maintainer requires the aggregate.
