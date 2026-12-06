# MUTP CI parity on the repaired dispatch worker

`git rev-parse HEAD` returned `7a2b37bb78602c1d02e36f114286d11cbbb59ac8` before any startup checks. The worker run started on 2026-12-06 UTC.

[MUTP #736](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/736) ·
[Prior parity report for MUTP #720](mutp-ci-parity-08c962182.md) ·
[Agent-configs parity issue #38](https://github.com/the-grognard-codes/the-grognards-agent-configs/issues/38) ·
[Browser caller context fix #87](https://github.com/the-grognard-codes/the-grognards-agent-configs/issues/87) ·
[Runner MariaDB support #83](https://github.com/the-grognard-codes/the-grognards-agent-configs/issues/83)

## Dispatcher and image

- MUTP #736 records agent-configs commit `25408b1` deployed at 00:46 EST on 2026-12-06 and `mutp-dispatch:local` image `sha256:1c2ff92a759c10d1cfa8c4e53a858e79049eca0db97e84f40b8c3d4f6c94deeb`, built `2026-12-06T05:45:27Z`.
- The worker measured the SHA-256 of `/usr/local/bin/mutp-ci` as `4dbe4d27dce8884adc3a3822a4fea25b8d58b7d854f889267d2cb42c205edc44`, matching the issue.
- The worker used Node.js 26.13.1, npm 11.20.0, Temurin Java 21.0.11+10 LTS, Maven 3.9.9 and Playwright 1.62.1 on Linux x86-64 (`6.18.58.1-microsoft-standard-WSL2`). The issue records MariaDB `11.8.9-MariaDB-deb12`. The installed client reported `11.8.9-MariaDB`. The workflows at this SHA declare no MariaDB service job.
- Workflow steps used the checked-out commit as `GITHUB_SHA`. The runner removed Git location overrides from step environments and staged artifacts locally in place of GitHub uploads, as covered in the image README’s “Differences from Actions” section. [Agent-configs repository][agent-configs]

## Sandbox startup

| Check | Exit code | Result |
| --- | ---: | --- |
| `pwsh -NoLogo -NoProfile -Command '$PSVersionTable.PSVersion.ToString()'` | 0 | `7.4.13` |
| Launch and close Chromium with the installed Playwright client | 0 | `/usr/local/lib/mutp-browser/node_modules/playwright` launched Chromium `151.0.7922.34` via `/usr/local/bin/mutp-chromium` and closed it successfully. |
| `sha256sum /usr/local/bin/mutp-ci` | 0 | Matched the expected checksum above. |
| `mutp-ci check-workflows` | 0 | Accepted both workflows and exited without output. |
| `mutp-ci list` | 0 | Printed the 18 rows below. |

Each startup check ran in a separate sandbox command.

## Job list

| Job ID | Display name |
| --- | --- |
| `local-review-tools` | Local review lifecycle and computer player |
| `baseline` | Validate |
| `target-shards 1` | Java 21 state tests (1/4) |
| `target-shards 2` | Java 21 state tests (2/4) |
| `target-shards 3` | Java 21 state tests (3/4) |
| `target-shards 4` | Java 21 state tests (4/4) |
| `static-checks` | Static assets, unit tests and Hosting artifacts |
| `game-session` | Firebase game session service |
| `hosted-browser` | Hosted browser journeys |
| `browser-interactions 1` | Browser interactions (1/4) |
| `browser-interactions 2` | Browser interactions (2/4) |
| `browser-interactions 3` | Browser interactions (3/4) |
| `browser-interactions 4` | Browser interactions (4/4) |
| `target` | Java 21 target verification |
| `static-delivery` | Static delivery |
| `browser` | Complete browser coverage |
| `full-browser` | full-browser |
| `browser-verification` | Browser verification |

## Results

### Standalone `mutp-ci baseline`

Exit code **0**, wall time **14.339 s**, runner total **13.9 s**. The baseline passed 25 tooling checks and 27 targeted Java tests. A cold-cache invocation of the installed script through `python3 -u` also passed before the timed CLI run (exit code 0, wall time 61.175 s, runner total 60.9 s).

| Job | Seconds | Worker result | Actions result |
| --- | ---: | --- | --- |
| `baseline` | 13.9 | PASS | |

### `mutp-ci all`

Exit code **0**, wall time **2589.436 s** (43 min 9 s), runner total **2589.0 s**. All **18 listed rows passed**, and the runner reported two GitHub-only skips outside that list.

| Job | Seconds | Worker result | Actions result |
| --- | ---: | --- | --- |
| `local-review-tools` | 43.7 | PASS | |
| `baseline` | 13.9 | PASS | |
| `target-shards 1` | 300.0 | PASS | |
| `target-shards 2` | 200.2 | PASS | |
| `target-shards 3` | 207.5 | PASS | |
| `target-shards 4` | 189.8 | PASS | |
| `static-checks` | 46.7 | PASS | |
| `game-session` | 58.9 | PASS | |
| `hosted-browser` | 112.7 | PASS | |
| `browser-interactions 1` | 355.4 | PASS | |
| `browser-interactions 2` | 319.5 | PASS | |
| `browser-interactions 3` | 300.6 | PASS | |
| `browser-interactions 4` | 440.1 | PASS | |
| `target` | 0.0 | PASS | |
| `static-delivery` | 0.0 | PASS | |
| `browser` | 0.0 | PASS | |
| `full-browser` | 0.0 | PASS | |
| `browser-verification` | 0.0 | PASS | |

`browser-verification` passed. Step 1, **Confirm browser suite result**, printed `Browser suite result was success.` The local caller and its browser dependencies all passed with the caller context fix from agent-configs #87. [Checks workflow](../../.github/workflows/maven-verify.yml)

## Failure and skip diagnoses

### GitHub-only rows

`mutp-ci all` also reported two GitHub-only skips outside the 18-row list. The runner’s local substitutes and its local artifact staging are described in the image README’s “Differences from Actions” section. [Agent-configs repository][agent-configs]

- `changes` (0.0 s), step 3, **Classify the complete pull request diff**, would run `git fetch --unshallow --no-tags --filter=blob:none origin "$PR_BASE_SHA" "$PR_HEAD_SHA"`, then `node tools/validation/java-pr-changes.mjs` and `node tools/validation/browser-pr-changes.mjs`. Runner excerpt `SKIP changes (0.0s) GitHub-only, using java_required=true and browser_required=true`. [Checks workflow](../../.github/workflows/maven-verify.yml)
- `resolve` (0.0 s), steps 3–4, would run `git fetch --no-tags origin main` and then `node tools/validation/resolve-browser-commit.mjs` in **Accept only workflow source or verified main history**. Runner excerpt `SKIP resolve (0.0s) GitHub-only, using local HEAD`. [Full browser validation workflow](../../.github/workflows/browser-validation.yml)

The browser tests regenerated 12 tracked screenshots. Their original bytes were restored from the tested SHA. Both reports rendered as Markdown, and the tables and relative links were verified.

## Not run in the worker

- The same-SHA Actions comparison requires GitHub Actions access. Dispatch Checks with `full_browser_validation=true` at `7a2b37bb78602c1d02e36f114286d11cbbb59ac8`, using `main` if it still points there or a tag at that SHA. Fill the Actions result column and account for each difference. [Checks workflow](../../.github/workflows/maven-verify.yml)
- The package audit is written to the dispatcher run log on the host. Verify that allowed destinations for this job are limited to `registry.npmjs.org` and `repo.maven.apache.org`.
- The parity sign-off requires access to agent-configs. Once each difference has a documented cause, record parity in its image README and close [agent-configs #38](https://github.com/the-grognard-codes/the-grognards-agent-configs/issues/38).

[agent-configs]: https://github.com/the-grognard-codes/the-grognards-agent-configs
