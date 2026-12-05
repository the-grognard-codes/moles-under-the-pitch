# Merging a PR against current `main`

GitHub decides whether a PR can merge. The dispatcher checks the current PR head
and Claude reviews a specific head. Only the maintainer formally approves and
merges. Record the rollout decision, ruleset exports and test evidence in
[issue #728](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/728).

## Apply the ruleset change (maintainer)

1. In repository settings, confirm that this personal repository has no merge
   queue. Open the existing [main-branch-protection ruleset](https://github.com/the-grognard-codes/moles-under-the-pitch/rules/27794548).
   The separate `main-agent-lock` restricts who can update `main`. Its maintainer
   exception applies only to that lock. See [Requiring approval](../agents/github-app.md#requiring-approval).
2. Using the maintainer account, export the complete ruleset and attach the
   JSON to #728 before editing. Keep this export for rollback.

   ```sh
   gh api repos/the-grognard-codes/moles-under-the-pitch/rulesets/27794548 > main-protection-before.json
   ```

3. Under required status checks, enable **Require branches to be up to date
   before merging**. Choose and record the bypass policy and reason in #728.
   The recommended choice is to remove the standing repository-admin bypass,
   so a maintainer cannot merge while checks run. The alternative is to retain
   the admin bypass for explicit emergencies as described below.
4. Save and repeat the export to `main-protection-after.json`. Compare the
   exports and attach the second one to #728. Verify that enforcement is active,
   `strict_required_status_checks_policy` is true, and every required context
   and source matches the before export, including MariaDB if required.
   Verify the chosen bypass setting, one required approval and dismissal of
   stale reviews. Preserve all other rules and branch targets.

## When a reviewed PR falls behind

1. The maintainer can select **Update branch** to merge current `main` into
   the topic branch, or request a refresh with `turn:codex` on the PR. In a
   dispatched turn the dispatcher owns Git and GitHub writes. Record the new
   head and whether the merge required conflict resolution.
2. Required checks rerun for the refreshed candidate. The dispatcher's CI gate
   waits for required checks on the new head SHA. A clean merge of `main`
   alone after Claude's review goes to `turn:maintainer` for fresh approval.
   If resolving conflicts or changing code was necessary, return the refreshed
   head to `turn:claude`. Claude posts a comment review and hands findings to
   `turn:codex` or a cleared PR to `turn:maintainer`. Follow the
   [PR review and merge handoff](../agents/feature-workflow.md#pr-review-and-merge).
3. The maintainer checks the live PR head, required checks and merge state,
   supplies a fresh formal approval, and merges only while that head is current
   and green. If `main` moves again, repeat the refresh.

   ```sh
   gh pr view "$PR" --json headRefOid,baseRefName,reviewDecision,mergeStateStatus
   gh pr checks "$PR" --required
   ```

## Verify enforcement (maintainer)

Open a bot-authored, harmless throwaway PR targeting `main` so the maintainer
can formally approve it. Keep it open while a different reviewed, green PR
merges normally. Capture these observations in #728 with PR and check-run
links, the base and head SHAs, and the merge panel as seen by the maintainer.

1. Before the other PR merges, approve the throwaway PR and record its green,
   mergeable state. After `main` advances, record the **same head** with its
   earlier green checks and GitHub's out-of-date merge block.
2. Refresh the throwaway branch. Approve the new head while a required check is
   pending so a missing approval cannot explain the block. Record the pending
   check and GitHub's disabled normal merge action. With the admin bypass
   removed, verify there is no protection override. If retained, verify the
   maintainer must explicitly elect to bypass and leave that option unused.
3. Once the required checks pass, record the same refreshed head as mergeable
   against current `main`. Close the throwaway PR without merging and remove
   its branch. If checks finished before the pending observation, repeat with
   a harmless change that triggers a longer required check.

## Emergency bypass and rollback (maintainer)

Record the affected PR, head SHA, outstanding checks and reason in #728 before
using an emergency bypass. If the standing bypass was removed, temporarily add
the maintainer's admin bypass to `main-branch-protection`, perform the approved
emergency action, then immediately remove the exception. If the bypass was
retained, explicitly select it for the recorded emergency only. Agents never
invoke bypass. Export and verify the protection settings afterward and record
the result and follow-up check outcomes on the issue.

To roll back the rollout, open the same ruleset and restore the strict-check
flag and admin bypass entry to their exact values in the before export. Save,
export again, and compare with that baseline, accounting for any independently
authorized changes since rollout. Record the reason and verification in #728.
