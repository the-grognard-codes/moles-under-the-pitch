# Setting up another machine for the Codex GitHub App

Use [the shared GitHub App package README](https://github.com/the-grognard-codes/the-grognards-agent-configs/blob/main/github-app/README.md)
for prerequisites, the Windows setup commands, and troubleshooting. Run the
package's scripts from your checkout of `the-grognards-agent-configs`.

For Moles Under the Pitch, use the `grognard-codex` app and confirm that its
installation includes this repository. Generate a separate private key for
each Windows machine so you can revoke one machine's key independently.
Existing installations can reuse their keys and App data directories. If
Codex settings point to the shim or Git credential helper in the Moles Under
the Pitch checkout, update those absolute paths to the shared package before
removing the old scripts. See the shared README for migration instructions.

After setup, restart the Codex desktop app or reload the VS Code window to
pick up the app configuration. For the Codex CLI, follow the shared README
to dot-source `enter.ps1` in a PowerShell 7 session. Run `gh auth status` there
and confirm it shows `grognard-codex[bot]`, then launch Codex from that session.

Follow [the repository's GitHub App identity rules](github-app.md) for agent
writes and reviews.
