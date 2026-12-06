# MUTP CI parity in the dispatch worker

`git rev-parse HEAD` returned `08c962182a1f1b1c092916fc5b6e4b96a897529a` before startup checks. This is the dispatcher-supplied MUTP base commit. The worker run took place on 2026-12-05 UTC.

[MUTP issue #720](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/720) ·
[Prior worker run](mutp-worker-pr-71-wsl.md) ·
[Agent-configs parity issue #38](https://github.com/the-grognard-codes/the-grognards-agent-configs/issues/38) ·
[Runner update #82](https://github.com/the-grognard-codes/the-grognards-agent-configs/issues/82)
· [Rerun after agent-configs #87](mutp-ci-parity-7a2b37bb7.md)

## Dispatcher and image

- Deployed agent-configs commit SHA — pending confirmation from the dispatcher’s deployment record for this run.
- `mutp-dispatch:local` image build date — pending confirmation from the dispatch host for the image used in this run.
- The installed `/usr/local/bin/mutp-ci` has SHA-256 `bd11e8339d016f2a431180611de0c05157f494b581dcb8373adc38f20e69e5ea`. It read `maven-verify.yml` (Checks) and `browser-validation.yml` (Full browser validation), including the `full-browser` caller and `browser-verification` aggregate added in [MUTP #726](https://github.com/the-grognard-codes/moles-under-the-pitch/pull/726).
- The worker ran on Linux x86-64, kernel `6.18.58.1-microsoft-standard-WSL2`, with Node.js 26.13.1, npm 11.20.0, Java Temurin 21.0.11+10 LTS, Maven 3.9.9 and Playwright 1.62.1. The jobs used the checkout SHA as `GITHUB_SHA`. The runner strips Git location overrides and opt-in MariaDB settings from workflow step environments and assigns each row a `TMPDIR` under the checkout’s `.tools/` directory.
- The shared checkout and Maven repository, workspace artifact staging without upload, and strict Maven checksums for `game-session` are documented in the agent-configs image README’s “Differences from Actions” section. [Agent-configs repository][agent-configs]

## Sandbox startup

| Check | Exit code | Result |
| --- | ---: | --- |
| `pwsh -NoProfile -Command '$PSVersionTable.PSVersion'` | 0 | PowerShell 7.4.13 |
| Launch and close Chromium with the installed Playwright client | 0 | `/usr/local/lib/mutp-browser/node_modules/playwright` launched Chromium 151.0.7922.34 via `PLAYWRIGHT_CHROMIUM_EXECUTABLE_PATH=/usr/local/bin/mutp-chromium` and closed it successfully. |
| `mutp-ci list` | 0 | Printed the 18 rows below. |

Each startup check ran in a separate sandbox command.

## Job list

The IDs and display names below are in the order printed by `mutp-ci list`.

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

Exit code **0**, wall time **60.348 s**, runner total **60.1 s**. The baseline passed 25 tooling checks and 27 targeted Java tests.

| Job | Seconds | Worker result | Actions result |
| --- | ---: | --- | --- |
| `baseline` | 60.1 | PASS | |

### `mutp-ci all`

Exit code **1**, wall time **2423.981 s** (40 min 24 s), runner total **2423.6 s**.
Of the 18 listed rows, **17 passed and 1 failed**. The runner also reported two
expected GitHub-only skips outside that list. `browser-verification` ran as
part of `all`.

| Job | Seconds | Worker result | Actions result |
| --- | ---: | --- | --- |
| `local-review-tools` | 44.3 | PASS | |
| `baseline` | 12.5 | PASS | |
| `target-shards 1` | 266.9 | PASS | |
| `target-shards 2` | 193.5 | PASS | |
| `target-shards 3` | 198.4 | PASS | |
| `target-shards 4` | 185.2 | PASS | |
| `static-checks` | 46.8 | PASS | |
| `game-session` | 56.0 | PASS | |
| `hosted-browser` | 108.9 | PASS | |
| `browser-interactions 1` | 325.9 | PASS | |
| `browser-interactions 2` | 291.4 | PASS | |
| `browser-interactions 3` | 280.1 | PASS | |
| `browser-interactions 4` | 413.7 | PASS | |
| `target` | 0.0 | PASS | |
| `static-delivery` | 0.0 | PASS | |
| `browser` | 0.0 | PASS | |
| `full-browser` | 0.0 | PASS | |
| `browser-verification` | 0.0 | FAIL | |

## Failure and skip diagnoses

### `browser-verification` (Environment)

Step 1, **Confirm browser suite result**, ran this Bash command from
`maven-verify.yml` and exited 1.

```bash
if [[ "$ACTUAL" != "$EXPECTED" ]]; then
  echo "::error::Expected browser suite result $EXPECTED, got $ACTUAL."
  exit 1
fi
echo "Browser suite result was $ACTUAL."
```

```text
PASS browser (0.0s)
PASS full-browser (0.0s)
::error::Expected browser suite result skipped, got success.
FAIL browser-verification (0.0s) step 1 (Confirm browser suite result): exit 1
```

The installed runner selects the reusable `full-browser` workflow locally and
aggregates its results, but evaluates the gate with `github.event_name` set to
`push`. That context produces `EXPECTED=skipped` in the workflow, while the
passing `full-browser` row supplies `ACTUAL=success`. On the requested Actions
manual dispatch with `full_browser_validation=true`, the gate computes
`EXPECTED=success`. All browser suites and the coverage gate passed in the
worker. The same-SHA Actions result is pending. [Checks workflow](../../.github/workflows/maven-verify.yml)

### Base-commit rerun

`mutp-ci browser-verification` reran the gate and its browser dependencies on the
same SHA with unchanged settings. It exited **1** after **1479.708 s** (runner
total **1479.3 s**). All seven dependency rows passed and step 1 reproduced the
same `Expected browser suite result skipped, got success` error on the base
commit.

### Expected GitHub-only rows

`mutp-ci all` emitted two `SKIP` rows outside the 18-row list. Both are
**Environment** differences documented as local substitutes in the agent-configs
image README’s “Differences from Actions” section. [Agent-configs repository][agent-configs]

- `changes` (0.0 s). The worker substitutes both requirement flags for the
  PR-only `Classify the complete pull request diff` step, which fetches the two
  PR commits and runs `node tools/validation/java-pr-changes.mjs` and
  `node tools/validation/browser-pr-changes.mjs`. The runner printed
  `SKIP changes (0.0s) GitHub-only, using java_required=true and browser_required=true`.
- `resolve` (0.0 s). The worker substitutes the dispatched HEAD for the hosted
  workflow’s fetch and `Accept only workflow source or verified main history`
  step (`node tools/validation/resolve-browser-commit.mjs`). The runner printed
  `SKIP resolve (0.0s) GitHub-only, using local HEAD`.

The browser checks regenerated 12 tracked screenshots. Their bytes were
restored from the tested commit after each run, leaving this report as the only
deliverable. The Markdown rendered with all four tables and their links.

## Not run in the worker

- The same-SHA Actions comparison requires GitHub Actions access. Dispatch Checks with `full_browser_validation=true` at `08c962182a1f1b1c092916fc5b6e4b96a897529a`, using `main` if it still points there or a tag at the tested SHA. Fill the Actions result column and account for any differences.
- The package audit is written on the dispatch host. Verify that allowed destinations are limited to `registry.npmjs.org` and `repo.maven.apache.org`, and that no Playwright or PowerShell download host appears.
- Deployment provenance requires the dispatch host. Fill in the deployed agent-configs commit SHA and the build date of the `mutp-dispatch:local` image used for the original run at the tested MUTP SHA. The issue’s deployment details contain placeholders, and the runner checksum above identifies the installed script.
- The agent-configs image README update and parity sign-off require access to the other repository. Record the comparison there and close [agent-configs #38](https://github.com/the-grognard-codes/the-grognards-agent-configs/issues/38) once every difference has a documented cause.

[agent-configs]: https://github.com/the-grognard-codes/the-grognards-agent-configs
