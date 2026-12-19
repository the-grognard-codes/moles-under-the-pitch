# Use the shared GitHub App tooling

[Issue #769](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/769) · Tier light

[Upstream PR #104](https://github.com/the-grognard-codes/the-grognards-agent-configs/pull/104)
merged the move for [upstream issue #98](https://github.com/the-grognard-codes/the-grognards-agent-configs/issues/98).
The maintainer confirmed that the dispatcher already uses the shared package for
Codex and Claude.

Remove the repository's copy of the GitHub App scripts and the shim's line-ending
override. Point the identity guide, Windows machine setup guide, and delivery
workflow spec to the [shared package README](https://github.com/the-grognard-codes/the-grognards-agent-configs/blob/main/github-app/README.md).
Agents use their own GitHub Apps and need an explicit request to make a write
under the maintainer's identity. Script behavior, App permissions, machine
installations, and the read-only Codex tool and its rules are outside this work.

Acceptance requires the old script paths to be absent from active files and the
guides to cover Codex and terminal setup through the shared package. See the
[implementation and validation report](shared-github-app-tooling-outcome.md).
