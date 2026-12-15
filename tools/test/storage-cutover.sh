#!/usr/bin/env bash
# From the repository root, pass the marker-11 and marker-14 server distribution zips.
set -euo pipefail
umask 077
PATH="$PATH:/usr/sbin"
[[ $# == 2 ]] || { echo "Expected marker-11 and marker-14 ffb-server.zip paths" >&2; exit 2; }
dir=$(mktemp -d)
server=''
game=''
cleanup() {
  if [[ -n $game ]]; then kill "$game" 2>/dev/null || true; wait "$game" || true; fi
  if [[ -n $server ]]; then kill "$server" 2>/dev/null || true; wait "$server" || true; fi
  rm -rf -- "$dir"
}
trap cleanup EXIT
stamp() { date -u "+%FT%T.%3NZ $*"; }
for marker in 11 14; do
  mkdir "$dir/$marker"
  unzip -q "$1" -d "$dir/$marker"
  shift
done
game_port=$(python3 -c 'import socket; s=socket.socket(); s.bind(("127.0.0.1",0)); print(s.getsockname()[1])')
user=$(id -un)
mariadb-install-db --no-defaults --user="$user" --datadir="$dir/data" --skip-test-db \
  --auth-root-authentication-method=socket --auth-root-socket-user="$user" >"$dir/install.log"
mariadbd --no-defaults --user="$user" --datadir="$dir/data" --bind-address=127.0.0.1 --port=23318 \
  --socket="$dir/db.sock" --pid-file="$dir/db.pid" --max-allowed-packet=256M --log-error="$dir/server.log" &
server=$!
printf '[client]\nuser=%s\nsocket=%s/db.sock\n' "$user" "$dir" >"$dir/client.cnf"
sql() { mariadb --defaults-file="$dir/client.cnf" --batch --skip-column-names "$@"; }
for ((i=0; i<100; i++)); do
  if sql -e 'SELECT 1' >/dev/null 2>&1; then break; fi
  kill -0 "$server"
  sleep 0.1
done
# Authentication and all administrative SQL are scoped to this instance's private socket.
openssl rand -hex 24 > "$dir/password"
sql <<SQL
CREATE USER ffb_m6_runtime@127.0.0.1 IDENTIFIED BY '$(cat "$dir/password")';
GRANT ALL ON ffb_local.* TO ffb_m6_runtime@127.0.0.1;
CREATE DATABASE ffb_local;
CREATE DATABASE partial;
CREATE DATABASE upgraded;
CREATE DATABASE partial13;
SQL
printf '127.0.0.1 localhost host.docker.internal\n' > "$dir/hosts"
sed -e "s|/run/secrets/db_password|$dir/password|" -e "s|/data/backup|$dir/backup|" \
  -e "s|/tmp/ffb-logs|$dir/logs|" -e "s|/tmp/ffb-server.log|$dir/logs/server.log|" \
  -e "s|22227|$game_port|" -e "s|22235|$game_port|" -e 's/forwarding=true/forwarding=false/' \
  containers/local/server.v2-acceptance.ini > "$dir/server.ini"
mkdir "$dir/logs" "$dir/backup"
# Startup initializes Firebase Admin. Engine health requires no token or provider call.
export GOOGLE_APPLICATION_CREDENTIALS="$dir/synthetic-adc.json"
cat > "$GOOGLE_APPLICATION_CREDENTIALS" <<'JSON'
{"type":"authorized_user","client_id":"rehearsal","client_secret":"unused","refresh_token":"unused"}
JSON
build() {
  exec java -Djdk.net.hosts.file="$dir/hosts" -cp "$dir/$1/FantasyFootballServer.jar:$dir/$1/lib/*" \
    "com.fumbbl.ffb.server.local.$2" "$dir/server.ini"
}
health() {
  build "$1" LocalServerMain >"$dir/service.log" 2>&1 &
  game=$!
  for ((attempt=0; attempt<300; attempt++)); do
    if ! kill -0 "$game" 2>/dev/null; then cat "$dir/service.log" >&2; return 1; fi
    if [[ $(curl -s --max-time 1 -o /dev/null -w '%{http_code}' "http://127.0.0.1:$game_port/health/engine") == 204 ]]; then
      kill "$game"
      wait "$game" || [[ $? == 143 ]]
      game=''
      return
    fi
    sleep 0.2
  done
  cat "$dir/service.log" >&2
  return 1
}
# ffb_local is solely the throwaway service slot. The dump and upgraded copy survive each switch.
fresh_slot() { sql -e 'DROP DATABASE ffb_local; CREATE DATABASE ffb_local'; }
backup() { tools/match-database-backup.sh "$1" "$dir/client.cnf" "$2" "$dir/$3.sql"; }
stamp "Bootstrap and seed marker 11"
(build 11 LocalAcceptanceBootstrap)
sql ffb_local <<'SQL'
INSERT INTO ffb_v2_account VALUES ('coach','ACTIVE');
INSERT INTO ffb_v2_identity VALUES ('issuer','subject','coach','ACTIVE');
INSERT INTO ffb_v2_account_scope VALUES ('coach','PLAYER');
INSERT INTO ffb_v2_match_members VALUES ('expired','coach','home',1700000000000), ('legacy','coach','away',NULL);
INSERT INTO ffb_v2_saved_teams VALUES ('team','coach',1,'catalog','{"name":"Rehearsal"}');
INSERT INTO ffb_saved_teams VALUES ('old-team','home',1,'catalog','{}');
INSERT INTO ffb_v2_skill_use_preferences VALUES ('coach','catch','always-ask');
CREATE TABLE ffb_games_serialized (id INT PRIMARY KEY);
INSERT INTO ffb_games_serialized VALUES (10);
CREATE TABLE ffb_user_settings (id INT PRIMARY KEY, value VARCHAR(20));
INSERT INTO ffb_user_settings VALUES (1,'retained');
INSERT INTO ffb_prepared_matches VALUES ('legacy',1,'{}');
INSERT INTO ffb_match_recovery VALUES ('legacy',1,'{"legacy":true}',1,0);
INSERT INTO ffb_match_recovery_journal VALUES ('legacy',2,'{}',2);
INSERT INTO ffb_v2_preparation_invites VALUES ('legacy',REPEAT('a',64),'coach',100,1,'ACTIVE',NULL);
INSERT INTO ffb_v2_preparation_requests VALUES ('legacy','coach','request','fingerprint');
SQL
health 11
backup backup ffb_local marker11
stamp "Interrupt migration after first committed DDL"
migration=ffb-server/src/main/resources/local-schema/012-compact-match.sql
backup restore partial marker11
sed '/ENGINE=InnoDB/ q' "$migration" | sql partial
[[ $(sql partial -e 'SELECT version FROM ffb_local_schema') == 11 ]]
[[ $(sql partial -e "SHOW TABLES LIKE 'compact_%'") == compact_state ]]
if backup backup partial interrupted; then exit 1; fi
stamp "Restore marker 11 to a fresh copy and retry migration"
backup restore upgraded marker11
sql upgraded < "$migration"
sql upgraded <<'SQL'
INSERT INTO compact_state VALUES ('compact',4,1,0,0x00FF,REPEAT('a',64),REPEAT('b',64),'{}',0,0);
INSERT INTO compact_record VALUES ('compact',0,1,0x00FF,0x0100);
INSERT INTO compact_receipt VALUES ('compact','actor','request',REPEAT('a',64),0,'OK',NULL);
INSERT INTO compact_chat VALUES ('compact',1,100,0,'actor','home','request','hello',NULL);
UPDATE ffb_user_settings SET value='after-backup';
SQL
stamp "Back up and restore mixed inventory at marker 12"
backup backup upgraded marker12
fresh_slot
backup restore ffb_local marker12
[[ $(sql ffb_local -e 'SELECT artifact_json FROM ffb_match_recovery WHERE matchid="legacy"') == '{"legacy":true}' ]]
[[ $(sql ffb_local -e 'SELECT HEX(record_json) FROM compact_record WHERE match_id="compact"') == 00FF ]]
stamp "Clear game data and compare all retained rows"
node tools/clear-matches-for-cutover.mjs "$dir/client.cnf" ffb_local
node tools/clear-matches-for-cutover.mjs "$dir/client.cnf" ffb_local --apply
migration13=ffb-server/src/main/resources/local-schema/013-compact-playable-until.sql
backup restore partial13 marker12
sed '/UPDATE ffb_local_schema/,$d' "$migration13" | sql partial13
[[ $(sql partial13 -e 'SELECT version FROM ffb_local_schema') == 12 ]]
if backup backup partial13 interrupted13; then exit 1; fi
sql ffb_local < "$migration13"
backup backup ffb_local marker13
stamp "Retire legacy recovery and preserve the existing format-4 match"
sql ffb_local <<'SQL'
INSERT INTO compact_state VALUES ('compact',4,1,0,0x00FF,REPEAT('a',64),REPEAT('b',64),'{}',0,0,0);
INSERT INTO compact_record VALUES ('compact',0,1,0x00FF,0x0100);
INSERT INTO compact_receipt VALUES ('compact','actor','request',REPEAT('a',64),0,'OK',NULL);
INSERT INTO compact_chat VALUES ('compact',1,100,0,'actor','home','request','hello',NULL);
SQL
migration14=ffb-server/src/main/resources/local-schema/014-retire-match-recovery.sql
sql ffb_local < "$migration14"
[[ $(sql ffb_local -e 'SELECT version FROM ffb_local_schema') == 14 ]]
[[ -z $(sql ffb_local -e "SHOW TABLES LIKE 'ffb_match_recovery%'") ]]
[[ $(sql ffb_local -e 'SELECT HEX(record_json) FROM compact_record WHERE match_id="compact"') == 00FF ]]
backup backup ffb_local marker14
fresh_slot
backup restore ffb_local marker14
health 14
stamp "Roll back the build and database together"
fresh_slot
backup restore ffb_local marker11
health 11
[[ $(sql ffb_local -e 'SELECT value FROM ffb_user_settings') == retained ]]
[[ $(sql upgraded -e 'SELECT value FROM ffb_user_settings') == after-backup ]]
stamp "Rollback parity and recovery point verified"

# Use the same throwaway instance and real JVMs for the hosted release path.
hosted() {
  node --input-type=module - "$1" "$dir/client.cnf" "$dir/$2" <<'JS'
import { cutover } from './tools/hosted-cutover.mjs';
const [operation, connection, directory] = process.argv.slice(2);
await cutover({ operation, connection, directory, database: 'ffb_local', guard: () => {} });
JS
}
for start in 11 9 6; do
  stamp "Hosted rehearsal from marker $start"
  mkdir "$dir/$start-run"
  if [[ $start == 9 ]]; then
    sql ffb_local <<'SQL'
ALTER TABLE ffb_v2_match_members DROP INDEX ffb_v2_match_members_visible, DROP COLUMN acknowledged_at_epoch_ms;
ALTER TABLE ffb_match_recovery DROP COLUMN computer_work_until_epoch_ms;
UPDATE ffb_local_schema SET version=9;
SQL
  elif [[ $start == 6 ]]; then
    sql ffb_local <<'SQL'
DROP TABLE ffb_v2_skill_use_preferences, ffb_match_recovery_journal;
ALTER TABLE ffb_match_recovery DROP CONSTRAINT recovery_checkpoint_generation, DROP COLUMN checkpoint_generation;
UPDATE ffb_local_schema SET version=6;
SQL
  fi
  hosted inventory "$start-run"
  hosted prepare "$start-run"
  hosted promote "$start-run"
  hosted promote "$start-run" # retry after a committed rename
  health 14
  sql ffb_local -e "UPDATE ffb_user_settings SET value='new-setting'"
  if hosted rollback "$start-run" 2>"$dir/drift.log"; then exit 1; fi
  [[ $(sql ffb_local -e 'SELECT version FROM ffb_local_schema') == 14 ]]
  sql ffb_local -e "UPDATE ffb_user_settings SET value='retained'"
  hosted rollback "$start-run"
  hosted rollback "$start-run"
  [[ $(sql ffb_local -e 'SELECT version FROM ffb_local_schema') == "$start" ]]
  if [[ $start == 11 ]]; then health 11; fi
  sql -e 'DROP DATABASE ffb_local_candidate; DROP DATABASE ffb_local_previous'
done
stamp "Hosted restore, promotion and rollback verified"
