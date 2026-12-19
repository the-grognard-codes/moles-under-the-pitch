# Hosted format-4 upgrade

Tracks [DEV rehearsal #776](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/776)
and [production #777](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/777).
Use this procedure for an existing native V2 service. Leave nginx, grants,
secrets, DNS and access policies unchanged. Never run the legacy installer.

## Choose the release

- DEV uses the exact checked remote main SHA. Run the full browser validation
  against that revision before the maintenance window.
- Production is maintainer-operated after signed-in DEV acceptance. Review
  [#682](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/682)
  (accepted), select an existing approved `moles-v*` tag on main, record
  authorization and the window, then notify players before the window.
  Suggested notice — “During maintenance on [date and time with zone], we
  will clear all active, saved and completed matches and their replays.
  Accounts, teams and settings will remain. Please finish your games before
  maintenance starts.” Record notice time and channel privately.
- Keep a private record of environment, operator, UTC times, approved SHA,
  tag, prior Hosting release, actual JAR digest, unit and profile, schema
  markers, table counts, backup SHA-256, rehearsal, health and acceptance.
  Publish only sanitized outcomes. Never copy database materials into Git.

## Rehearse and stage

Run `bash tools/test/storage-cutover.sh OLD.zip NEW.zip` on a disposable
Linux instance with MariaDB 11.8, Java 21, Node 26, Python 3, curl, unzip and
OpenSSL. Use the marker-11 distribution identified in the
[storage runbook](../../docs/operations/recovery-journal-schema.md) and
the approved marker-14 distribution. The test initializes its own socket
and exercises populated markers 11, 9 and 6, interrupted migrations, promotion,
retry, rollback and HTTP 204 on both compatible JVMs.

Build the application from the chosen SHA using the server Maven package
or the tested runtime in `containers/local/Dockerfile`. Create a private
bundle with the following layout, Linux line endings and root ownership.

```text
RELEASE_COMMIT                    full application SHA, one line
release/FantasyFootballServer.jar
release/lib/                      matching runtime dependencies
deployment/game-service/{hosted-upgrade,cleanup-obsolete-teams-host}.sh
tools/match-database-backup.sh
tools/{hosted-cutover,clear-matches-for-cutover,match-review-schema}.mjs
ffb-server/src/main/resources/local-schema/    from application SHA
```

Use a trusted Node 26 installation or include its Linux executable as
`node` in the private bundle. Validate the archive digest after copying it
into the root-only directory. Check that the runtime account can read the
new JAR and libraries. Use the existing Java 21 installation. Retain the
current unit, profile, runtime, database and Hosting release as one rollback
point. Use IAP to the selected project's VM and verify the mapping in
[host inventory](../../docs/verification/mutp-obsolete-team-cleanup.md).
Check available disk for a runtime copy, both dumps and the restored database.

## Offline switch

The separately installed computer player must also match the server SHA.
Run `npm test --prefix computer-player` and use `git archive` at the approved
revision to stage these tracked paths in a fresh directory alongside the
installed worker. Verify the archive checksum before extraction.

```text
computer-player/src
computer-player/package.json
browser-client/src
browser-client/package.json
ffb-server/src/main/resources/match/format-4.json
ffb-server/src/main/resources/match/presentation-timing.json
```

Copy the existing Node 26 runtime into the staged directory, write the SHA
to `RELEASE_COMMIT`, and check the service account can read the files.
Verify the unit and working directory for `moles-computer-v2-$environment`.
Stop that worker before stopping the game server. Preserve its unit, token
path and original directory. Once the new server returns 204, switch the
worker directory, start the worker and check registration and an actual
computer decision. Registration alone can succeed with an incompatible
protocol. During rollback stop the worker first and restore its original
directory before starting it against the restored server.

In a root shell on the selected VM set `environment` to `dev` or `prod` and
`revision` to the approved SHA. Run each step separately and stop on error.

```bash
set -euo pipefail
umask 077
unit="moles-game-v2-$environment.service"
cd "/root/moles-game-v2-$environment-$revision"
export PATH="$PWD:/usr/sbin:/usr/bin:/sbin:/bin"
upgrade() { bash deployment/game-service/hosted-upgrade.sh "$environment" "$1"; }
upgrade inventory
systemctl stop "$unit"
upgrade prepare
cat rollback/SHA256SUMS
upgrade promote
systemctl start "$unit"
systemctl is-active "$unit"
upgrade inventory
curl -sS -o /dev/null -w '%{http_code}\n' http://127.0.0.1:22231/health/engine
```

Keep other writers and automated restarts stopped throughout. The target
must have a single marker 6–12 and the reviewed InnoDB inventory. Investigate
other markers separately. Preparation creates fresh sibling schemas with
`_candidate` and `_previous` suffixes. It restores the whole database with
byte parity before applying the numbered migrations on the copy. Migration
007 changes the marker only. At 12 the game-only clear includes native games,
recovery, invitations and replays. Every game count must reach zero before
013. Migration 014 retires both recovery tables. Original retained columns
are compared in deterministic order, including memberships across the new
nullable acknowledgement column. Keep counts and all SQL diagnostics private.

Promotion verifies both dumps and switches all tables with one atomic
MariaDB rename. It installs the paired JAR, libraries and exact native profile.
Wait for 204, marker 14, correct JAR and retained counts before publishing.
The legacy profile name does not indicate the actual database marker.

## Hosting and acceptance

Run the [deployment CLI](../README.md) for `dev-remote` or for `prod` with
the approved tag. Confirm the workflow succeeded at the server SHA and
compare served assets against the same environment's validated build.
Stop if main moved. With real sign-in check teams, settings, a move,
reconnect, spectating and completed replay. Record pass or failure per step.
Keep the rollback pair through acceptance.

## Recovery

If preparation fails the original runtime and database are still in place.
Inspect the failed copy privately. Never rerun DDL on a partial copy or
recycle a previous backup. If promotion was interrupted, keep the service
stopped and retry the same operation or run `upgrade rollback`. Each retry
checks the database snapshot and runtime paths before finishing the switch.
For failed acceptance, stop the unit, run `upgrade rollback`, restart it,
verify the original marker and health, then restore the saved Firebase
Hosting release if changed. A pre-health-endpoint build needs its recorded
baseline plus a real client connection. Never report a 404 as a 204.
A changed database blocks automatic rollback. Preserve intervening writes
and reconcile them with the maintainer before switching. Leave private
copies in place until the maintainer approves disposal.
