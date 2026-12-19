# GitHub App identity for agents

Each agent uses its own GitHub App. Codex acts as `grognard-codex[bot]` and
Claude acts as `grognard-claude[bot]`. GitHub attributes pushes, PRs, and
comments to the app that performed them. The maintainer can formally approve
PRs opened by either bot.

If app authentication fails, diagnose and retry with the app. Using the
maintainer's GitHub identity for a write, including through the connected
GitHub account, requires an explicit request for that action. A publishing
handoff authorizes the work under the configured app identity.

## Set up Codex and Claude

Use the [shared GitHub App package README](https://github.com/the-grognard-codes/the-grognards-agent-configs/blob/main/github-app/README.md)
to register and install the apps, configure Codex for the desktop app or VS Code,
and start a PowerShell session as either bot. Install each app on
`the-grognard-codes/moles-under-the-pitch` so it can work on this repository.

For a second Windows machine or a terminal session, see the
[machine setup guide](github-app-machine-setup.md). When Codex and Claude run on
the same machine, give each app its own private-key directory and data directory.
Use the shared README's separate-app setup to launch Claude under its own
identity while keeping Codex's configuration for the Codex app.

## Requiring approval

Two active rulesets govern `main`.

- `main-branch-protection` requires a PR, one formal approving review, and
  the required status, code quality, and code scanning checks. GitHub dismisses
  stale approvals on push. For the rollout of strict status checks and removal
  of the standing admin bypass from this ruleset, see the
  [merge checks runbook](../operations/main-merge-checks.md).
- `main-agent-lock` restricts updates to configured bypass actors. The
  maintainer handles updates to `main` through the administrative bypass.
  The agent apps use topic branches and PRs.

Claude posts a comment review. The maintainer provides formal approval and
handles the merge under the [delivery workflow](feature-workflow.md#pr-review-and-merge).
