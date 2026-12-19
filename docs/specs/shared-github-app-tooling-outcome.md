# Shared GitHub App tooling outcome

For [issue #769](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/769),
the seven local scripts and shims and the shim's line-ending override were
removed. The [identity guide](../agents/github-app.md),
[Windows setup guide](../agents/github-app-machine-setup.md), and
[delivery workflow spec](agent-delivery-workflow.md) point to the
[shared package README](https://github.com/the-grognard-codes/the-grognards-agent-configs/blob/main/github-app/README.md).
The identity guide retains both bot identities, the explicit authorization
rule for writes as the maintainer, and the rules for approving and merging PRs.
The [local issue mirror](shared-github-app-tooling.md) records the scope and the
upstream merge confirmed by the maintainer.

## Validation

- The legacy-path `git grep` check returned no matches.
- `git diff --check` passed for the issue's changes. The checkout-wide check
  reports trailing whitespace at `TODO.md:46` that was present before this
  work. The base commit contains the same trailing whitespace, and its clean
  diff passes.
- The pinned JDK and Maven bootstrap passed. Both `target-build.ps1 test`
  and `target-build.ps1 install` hit the same Windows compiler-resource
  access error in `ffb-common` on the base commit and with the changes.
- The browser suite passed all 674 tests, and `build` and `build:play`
  passed using `NODE_OPTIONS=--preserve-symlinks --preserve-symlinks-main`.
  The default commands hit the same Windows path-resolution error on the
  base commit and with the changes.
- During publication on Windows, dot-sourcing the shared package's
  `enter.ps1` and running `gh auth status` confirmed the active account
  was `grognard-codex[bot]` using the existing App configuration.
