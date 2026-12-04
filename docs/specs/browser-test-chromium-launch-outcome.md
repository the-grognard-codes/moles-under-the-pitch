# Browser test Chromium launch outcome

[Issue #716](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/716)

All 14 harnesses named in the issue now use `chromiumLaunchOptions()`.
It selects `PLAYWRIGHT_CHROMIUM_EXECUTABLE_PATH` when set and the Chrome
channel otherwise. Each harness passes its existing headless settings alongside
the browser selection.

The validation tooling tests exercise both option branches and inspect every
suite registered in `browser-shards.json` for direct channel options in
`chromium.launch` calls. The inventory test rejected the original launch in
`skill-prompts-ui.mjs` before the migration.

## Worker validation

- The 18 validation tooling tests and 614 browser unit tests passed, along with
  asset checks, site checks and unit tests, the BB2025 source audit, and DEV and
  PROD Hosting artifact checks. The game session build and tests passed.
- All six affected interaction suites passed with Playwright driving Chromium
  152 from the npm registry. The worker had no branded Chrome and the Playwright
  browser download endpoint returned HTTP 403. `skill-prompts-ui.mjs` passed
  on retry. `preparation-lifecycle-ui.mjs` passed with local copies of fonts
  whose Google Fonts request the sandbox blocks.
- `reconnect-ui.mjs` and `pending-recovery-ui.mjs` passed. The camera and hosted
  replay tests exercised live play, recovery and read-only replay.
- The worker lacks `mutp-ci`, so the shard checks used the repository's browser
  runner directly. Shards 2 and 3 passed. Shard 1 timed out twice in the
  camera-angle click in `reroll-choices-ui.mjs`, before reaching the migrated suite.
- Shard 4 passed on retry. Its initial run reached `jump-planning-ui.mjs`, which
  uses the default Playwright browser cache. The retry supplied the local
  Chromium binary in that cache and used local fonts for the preparation suite.
- `npm run test:browser --prefix site` stopped in the hosted workbench tests
  because a jersey number exceeded its marker at 320px for both mouse and
  touch. That suite and the hosted build inputs match the base checkout. The
  remaining hosted suites were exercised separately, including a passing replay
  retry with local fonts.
- The Maven reactor packaged successfully with `mvn clean install -DskipTests`.
  The initial `mvn test` reached the server tests and reported nine errors from
  the worker's MariaDB schema names. The targeted retry with isolated local
  schemas passed with 34 tests and one live Firebase opt-in skip. The
  `ffb-statetest` module passed separately with 294 tests and eight opt-in skips.

PR Actions validation is a dispatcher step. The worker does not provide
PowerShell for the Java CI wrappers, so Maven used the provisioned Java 21 and
Maven 3.9.9 toolchain directly.
