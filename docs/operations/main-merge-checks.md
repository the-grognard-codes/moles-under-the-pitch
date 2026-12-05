# Merging a PR against current `main`

GitHub decides whether a PR can merge. The dispatcher checks the current PR head
and Claude reviews a specific head. Only the maintainer formally approves and
merges. Keep #728 open until the maintainer records both ruleset exports and
evidence from the stale and pending checks in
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
   before merging**. Remove the `RepositoryRole` admin bypass actor from
   `main-branch-protection`. The maintainer decided on 2026-12-05 that this
   ruleset must have no standing bypass actors.
4. Save and repeat the export to `main-protection-after.json`. Compare the
   exports and attach the second one to #728. Verify that enforcement is active,
   `strict_required_status_checks_policy` is true, and every required context
   and source matches the before export, including MariaDB if required.
   Confirm the after export contains `"bypass_actors": []`, one required approval
   and dismissal of stale reviews. Record the exported `require_last_push_approval`
   value for the refresh procedure. Preserve all other rules and branch targets.

## When a reviewed PR falls behind

1. To request a refresh, the maintainer comments on the PR asking Codex to
   merge current `main` into the topic branch, then sets `turn:codex`. The
   dispatcher pushes as the bot and owns all Git and GitHub writes for that
   turn. Use this path when `require_last_push_approval` is enabled so the
   maintainer can approve the bot's push. When the flag is disabled, the
   maintainer may also select **Update branch** to merge `main`. Record the new
   head SHA and whether the merge required conflict resolution.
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

Create a throwaway issue and set `turn:codex`. Request a harmless change that
triggers a long required check, such as **Java 21 target verification**, and a
bot-authored PR targeting `main` so the maintainer can approve it.
Keep it open while a different reviewed, green PR merges normally. Capture
these observations in #728 with PR and check-run
links, the base and head SHAs, and the merge panel as seen by the maintainer.

1. Before the other PR merges, approve the throwaway PR and record its green,
   mergeable state. After `main` advances, record the **same head** with its
   earlier green checks and GitHub's out-of-date merge block.
2. Use the refresh procedure above on the throwaway branch. Approve the new
   head while a required check is pending so a missing approval cannot explain
   the block. Record the pending check and the maintainer's merge panel showing
   that merging is blocked and no protection override is available.
3. Once the required checks pass, record the same refreshed head as mergeable
   against current `main`. Close the throwaway PR without merging and remove
   its branch. If checks finished before the pending observation, repeat with
   a harmless change that triggers a longer required check.

## Emergency bypass (maintainer)

Before editing the ruleset, start a row in the emergency log below. Record the
UTC start time, affected PR or push and head SHA, outstanding checks, reason
and exact temporary edit. Only the maintainer changes protection. Grant the
exception for the recorded action only. A direct agent push to `main` requires
the maintainer's explicit authorization for that specific push and follows the
same log and restore procedure. If another ruleset such as `main-agent-lock`
also needs an exception, export it before editing so it can be restored too.

Immediately after the action, restore `main-branch-protection` from
`main-protection-after.json` and any other affected ruleset from its own export.
Record the UTC restore time. Compare fresh exports with the baselines, including
strict checks, every required context and source, and the empty bypass list on
`main-branch-protection`. Link the comparison and follow-up check results in
the same row.

## Emergency log

| Edit time (UTC) | PR or push and head SHA | Outstanding checks | Reason | Temporary edit | Restore time (UTC) | Verification link |
| --- | --- | --- | --- | --- | --- | --- |

## Roll back the rollout (maintainer)

Restore the strict-check flag and the admin bypass entry in
`main-branch-protection` to their exact values in `main-protection-before.json`.
Save, export again, and compare with that baseline, accounting for independently
authorized changes since rollout. Record the reason and verification in #728.
