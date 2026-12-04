# Triage Labels

The engineering skills use five canonical triage roles. Their issue-tracker labels are:

| Canonical role    | GitHub label       | Meaning                                |
| ----------------- | ------------------ | -------------------------------------- |
| `needs-triage`    | `needs-triage`     | Maintainer needs to evaluate the issue |
| `needs-info`      | `needs-info`       | Waiting for more information           |
| `ready-for-agent` | `ready-for-agent`  | Fully specified and ready for an agent |
| `ready-for-human` | `ready-for-human`  | Requires human implementation          |
| `wontfix`         | `wontfix`          | Will not be actioned                    |

When a skill refers to a triage role, use its corresponding GitHub label.

## Turn and tier labels

The turn labels are `turn:codex`, `turn:claude`, and `turn:maintainer`.
The tier labels are `tier:complex` and `tier:light`.

See the [shared scheme](https://github.com/the-grognard-codes/the-grognards-agent-configs/blob/main/agent-dispatch/README.md#turn-labels) for label meanings, handoff rules, and the tier-to-model table.
The spec skills still use `ready-for-agent` for triage. Adding `turn:codex` starts implementation.
