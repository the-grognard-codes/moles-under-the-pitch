# Turn labels for agent handoffs outcome

[Issue #699](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/699)

The triage and delivery docs link to the shared scheme and explain how to
label implementation, initial review, fixes, completed reviews, and blocked
work. The triage roles retain their existing meanings.

The `turn-labels.yml` workflow handles labeled issues and pull requests,
including fork PRs. It uses the runner's GitHub CLI and the two label-write
permissions, with no checkout step. Cleanup jobs run one at a time per item
and skip events whose added label has already been removed.

## Validation

- Local workflow lint passed for the new file with the kjanat actionlint fork
  1.17.1. Lint also passed across all workflows with that fork's warnings about
  existing Node 20 actions filtered. The hosted actionlint 1.7.12 job was not
  run locally because Docker is unavailable.
- ShellCheck and Bash syntax checks passed. Mocked CLI tests covered all
  ordered pairs of the three turn labels on issues and PRs, non-turn and stale
  events, multiple old turn labels, and an API listing failure.
- The repository search found no obsolete handoff label names.
- After merge, add each turn label in turn to a live test issue and record the
  result on issue #699. This manual GitHub check is pending.
