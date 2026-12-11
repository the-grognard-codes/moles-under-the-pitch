# Isolated authoritative match review stack

## Daily dev-local command

From the repository root, run one of:

```powershell
node tools/dev-local.mjs --start
node tools/dev-local.mjs --stop
node tools/dev-local.mjs --restart
```

`--start` assembles the latest local-dev Firebase Hosting site, rebuilds and
starts the isolated Docker game server and database, validates or renews the
game server's Google Application Default Credential, starts the local WebSocket
proxy and Hosting emulator, checks both browser routes, and starts the computer
player daemon, waiting for its registration before reporting ready. Open
<http://localhost:5000/play>. `--restart` stops and repeats that sequence;
`--stop` shuts down only these review processes and containers, retaining their
database volumes. The script records the browser and computer processes it owns in the
repository's shared `.git/dev-local-state.json` file so it can stop the exact
instances from any checkout of this repository. It also recognizes the former
`.tools/dev-local-state.json` file when upgrading an already running session.
It refuses to take over an unrelated process on port 5000 or 22232.

Complete either the laptop-copy provisioning below or the fresh-PC empty-database
setup before using the daily command.
Docker Desktop, Node.js 26.x, the Firebase CLI, and the local nginx binary must be
installed. The command reuses the existing mounted secret files; it does not
print or copy their contents into the repository. A Google sign-in opens only
if both the mounted ADC and standard gcloud ADC need renewal. A normal local
Firebase Hosting start does not require a separate Firebase CLI sign-in.

The computer daemon reads `C:\secure\coach-bugman-token.key` by default. Set
`FFB_COMPUTER_SERVICE_TOKEN_FILE` to use another token file matching the game
server's configured hash. The token stays outside the repository.
Token readability and the Node version are checked before stopping an existing
stack, so a missing or empty token or an unsupported Node version cannot take
down a working stack during `--restart`.

Hosting output is saved under `.tools/dev-local-hosting*.log`; computer player
output is in `.tools/dev-local-computer*.log`. If startup fails,
fix the reported condition and rerun `--start`; the next run stops any managed
processes recorded by the interrupted run before starting them again.

On Windows, the startup helpers translate Docker Desktop mount sources such as
`/run/desktop/mnt/host/c/Users/...` to their host paths, `C:\Users\...`, before
checking or reusing them. `REVIEW_MOUNT_UNAVAILABLE` means a required mount is
missing, is not a read-only bind mount, or its translated host file is unavailable.
This check runs before Google or Firebase authentication.

The review stack uses `compose.match-review.yaml`, MariaDB port 23317, game-server
port 22234, and separate Docker volumes. The retained `ffb-current-dev` game
container, its four activated matches, and its database/backup volumes stay
untouched. The browser's local-dev endpoint remains `127.0.0.1:22232` through
the local nginx proxy. To review this build, start that proxy with
`LOCAL_GAME_BACKEND_PORT=22234`; the default 22231 continues to select the
retained runtime.

The Compose file requires the existing local ADC and four secret *file paths*
through `M6_ADC_FILE`, `M6_DB_PASSWORD_FILE`, `M6_DB_ROOT_PASSWORD_FILE`,
`M6_ADMIN_PASSWORD_FILE`, and `M6_COACH_PASSWORD_FILE`. Set them from the
corresponding mount sources of the retained containers. Do not copy their
contents into this worktree. `docker compose -f
containers/local/compose.match-review.yaml config --quiet` validates the
paths before creating anything.

1. Start only the review database with `docker compose -f
   containers/local/compose.match-review.yaml up -d database`. Check its
   health and verify the target volume is `ffb-match-review_database`.
2. Once, run `node tools/match-review-provision.mjs`. It checks the exact source
   and target containers, distinct volumes, empty destination, and schema
   marker 7 through 14. It streams a consistent database snapshot directly into the
   review container and retains accounts, teams and settings. It clears match
   documents, memberships, invitations, consent, recovery, compact storage and
   native game rows from the copy before upgrading it to marker 14.
   If import or cleanup is interrupted, inspect the target and provision
   a fresh empty review volume; the script refuses to overwrite populated data.
3. Build and start the review game container with `docker compose -f
   containers/local/compose.match-review.yaml up -d --build server`. Verify
   health and the loopback 22234 listener before changing the proxy.
4. Stop only the known local nginx instance bound to 22232 using its recorded
   process ID and verified command line. Set
   `LOCAL_GAME_BACKEND_PORT=22234` and run
   `node deployment/game-service/proxy/start-local.mjs`. Assemble local-dev
   Hosting with `npm run assemble --prefix deployment/firebase --
   --environment local-dev` and reload `http://localhost:5000/play`.

Existing open sockets must reconnect after the proxy switch. The previous
runtime and volumes remain available on 22231. This review stack is local and
does not change the hosted DEV or PROD service. Never run the provision script
against a populated target or point the new container at the retained database.

## Clear games after version drift

Tracked in [issue #271](https://github.com/the-grognard-codes/fumbbl-rebuild/issues/271).
See [maintenance and Node 26 verification](../../docs/verification/dev-local-maintenance-node26.md)
for decisions and acceptance evidence.

To discard all games in dev-local without opening an incompatible match or
conceding through the browser, run from the repository root:

```powershell
node tools/dev-local-clear-games.mjs --dry-run
node tools/dev-local-clear-games.mjs --apply
```

The default (no argument) is also a dry run. It prints table counts without
changing data. `--apply` permanently deletes every prepared, active and completed
match, including results/replays stored in match documents, checkpoints, consent,
invitations, request records, compact snapshots, history and receipts. It preserves
memberships, including each coach’s expiry acknowledgements.
It requires the existing review database to be running at schema marker 7 through 14.
At markers 12 through 14 the clear also removes rows in `ffb_games_info` and
`ffb_games_serialized` when those tables exist.
No build, Firebase login or matching game/client version is required.

The script verifies the local Docker endpoint, exact review containers, Compose
labels, loopback database port and isolated database volume before making changes.
It stops a running game server to drain pending writes and clear its cached matches,
deletes the game records in one transaction, checks that the tables are empty and
account/team/membership/settings counts are unchanged, then starts the same server container
if it was running. A stopped server stays stopped. On failure after stopping,
it leaves the server stopped for inspection. Close old match tabs and reload Play
afterward; the existing proxy, Hosting and computer daemon can remain running.

Accounts, identities, scopes, saved teams, settings, credentials, schema and ID
counters are preserved. The separate backup volume and its archived legacy replay
files are retained. This only clears games in the `ffb-match-review` database;
retained local stacks and hosted DEV/PROD are outside its scope.

## Fresh PC with an empty database

Generate local secrets with `powershell.exe -NoProfile -ExecutionPolicy Bypass
-File containers/local/setup.ps1`. Configure ADC with `gcloud auth
application-default login` and `gcloud auth application-default
set-quota-project dev-moles-under-the-pitch-org`.

In PowerShell at the repository root:

```powershell
$env:M6_ADC_FILE = "$env:APPDATA\gcloud\application_default_credentials.json"
$env:M6_DB_PASSWORD_FILE = "$PWD\containers\local\.secrets\db_password"
$env:M6_DB_ROOT_PASSWORD_FILE = "$PWD\containers\local\.secrets\db_root_password"
docker compose -f containers/local/compose.match-review.yaml config --quiet
docker compose -f containers/local/compose.match-review.yaml build server
docker compose -f containers/local/compose.match-review.yaml up -d --wait database
docker compose -f containers/local/compose.match-review.yaml run --rm schema-bootstrap
docker compose -f containers/local/compose.match-review.yaml up -d --wait server
node tools/match-review-adc-check.mjs
node tools/dev-local.mjs --start
```

The explicit bootstrap creates schema marker 14 and imports no accounts,
teams or matches. It upgrades verified databases at markers 7 through 13.
All game tables must be empty before migration 013. For an existing review
database at marker 12, back it up and use the review game clear above before
running the bootstrap. At marker 13, the bootstrap requires empty legacy
recovery tables and preserves format-4 matches. Marker-5/6 schemas must be empty.
The computer-player token file must match the SHA-256 configured
in `server.match-review.ini`; daily startup also requires Firebase CLI and nginx.

For an existing review database, stop the service and back it up before upgrading. Follow the [rollout and rollback procedure for its schema marker](../../docs/operations/recovery-journal-schema.md).

## Authentication preflight

`tools/dev-local.mjs` invokes `tools/match-review-start.mjs` as part of the full
startup. That helper starts the existing isolated database and game containers,
checks the exact ADC mount, and reuses it while valid. If it has expired, it
checks the standard gcloud ADC file, opens `gcloud auth application-default login`
only when both credentials need renewal, installs the validated credential into
the review mount with the DEV quota project, restarts only the review server,
and verifies Firebase Auth access before reporting ready. It never touches the
retained `ffb-current-dev` runtime. Run it on its own only when checking the
review containers without building or serving the browser site.

Before a signed-in review, run `node tools/match-review-adc-check.mjs` from the
repository root. It checks the **exact ADC file mounted by the review server**,
including refresh-token validity and Firebase Auth access for the dev project.
It prints only a status code; it does not print credentials or bearer tokens.
`Review Firebase ADC: OK` is the passing result. `REAUTHENTICATION_REQUIRED`
means the mounted user credential must be renewed before coaches can connect.
`SESSION_EXPIRED` identifies Google's `invalid_rapt` session-control subtype.
The HTTP container healthcheck does not exercise this credential.

The mounted file can differ from gcloud's standard ADC file. A successful
`gcloud auth print-access-token` checks the separate Cloud CLI credential and
does not establish that the game server can authenticate users. After renewing
the mounted ADC, restart only `ffb-match-review-server-1`, rerun the preflight,
and reconnect an already signed-in browser. See [ADC reauthentication](adc-reauthentication.md)
for renewal behavior and recovery considerations.
