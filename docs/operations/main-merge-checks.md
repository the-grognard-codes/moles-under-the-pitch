# Merging a PR against current `main`

GitHub decides whether a PR can merge. The dispatcher checks the current PR head
and Claude reviews a specific head. Only the maintainer formally approves and
merges.

## One-time rollout (maintainer)

Rollout pending. After recording both ruleset exports and the stale-PR and
pending-check test results in [issue #728](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/728),
request a Codex follow-up PR that replaces this paragraph with the rollout
completion date and direct links to the evidence comments. Keep #728 open
until that PR merges.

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
2. When requesting the refresh, start polling `gh pr view "$PR" --json headRefOid`
   for the push. As soon as the SHA changes, approve that head while a required
   check is pending, even if the dispatcher is still waiting to set
   `turn:maintainer`. Record the SHA, pending check and maintainer's merge panel
   showing that approval is satisfied, merging is blocked and no override is available.
3. Once the required checks pass, record the same refreshed head as mergeable
   against current `main`. If checks finished before the pending observation,
   request a harmless bot push that triggers a longer required check and watch
   for the new SHA as in step 2. Once both tests are recorded, close the
   throwaway PR without merging and remove its branch.

## Emergency bypass (maintainer)

1. Before editing protection, open a log entry in a comment on the affected PR
   or a tracking issue. Record the PR or push, head SHA, outstanding checks,
   reason and exact temporary edit. Export each ruleset you will edit,
   including `main-branch-protection` and, if affected, `main-agent-lock`.
   Attach those current exports to the comment as the restore baselines.
2. Record the UTC edit time and grant the exception for the recorded action
   only. Only the maintainer changes protection. A direct agent push to `main`
   requires the maintainer's explicit authorization for that specific push.
3. Immediately after the action, use repository settings to restore each
   ruleset from its own pre-emergency export. Record the UTC restore time in
   the comment. Export again and compare all protection settings with those
   baselines. Verify strict checks, every required context and source, and an
   empty bypass list on `main-branch-protection`. Link the comparison and
   follow-up check results in the comment.
4. Open a `turn:codex` issue linking the completed comment and ask Codex to
   add its row to the emergency log below by PR. Review and merge that PR
   under the restored rules, with the comment as the row's verification link.

## Emergency log

| Edit time (UTC) | PR or push and head SHA | Outstanding checks | Reason | Temporary edit | Restore time (UTC) | Verification link |
| --- | --- | --- | --- | --- | --- | --- |

## Applied configuration

Version `61234341` (2026-12-05 13:00:42 -05:00) allowed the admin bypass and had
strict checks disabled. Version `61278856` (2026-12-05 22:44:20 -05:00) removed
all bypass actors and enabled strict checks. All 15 required contexts stayed the
same.
See the [ruleset change recorded in #728](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/728#:~:text=61278856).

## Roll back the rollout (maintainer)

Restore the strict-check flag and the admin bypass entry in
`main-branch-protection` to their exact values in version `61234341`. The
following command saves the ruleset state from that version as the rollback
baseline.

```sh
gh api repos/the-grognard-codes/moles-under-the-pitch/rulesets/27794548/history/61234341 \
  --jq '.state' > main-protection-rollback-baseline.json
```

Save, export again, and compare with that baseline, accounting for independently
authorized changes since rollout. Record the reason and verification in #728.
