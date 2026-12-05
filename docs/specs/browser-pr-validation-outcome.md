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

Check the hosted job, all four interaction shards, Complete browser coverage, and Browser verification on the pull request. A subsequent documentation-only pull request can confirm the skip path on GitHub.

## Merge danger

The workflow change is reversible. Its impact is PR check duration and merge eligibility once the maintainer requires the aggregate.
