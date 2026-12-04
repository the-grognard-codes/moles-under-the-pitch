#!/usr/bin/env bash
# Rehearse marker 12 on a private socket-only MariaDB. Run from the repository root.
set -euo pipefail
PATH="$PATH:/usr/sbin"
dir=$(mktemp -d)
server=''
cleanup() {
  if [[ -n $server ]]; then kill "$server" 2>/dev/null || true; wait "$server" || true; fi
  rm -rf -- "$dir"
}
trap cleanup EXIT
user=$(id -un)
mariadb-install-db --no-defaults --user="$user" --datadir="$dir/data" --auth-root-authentication-method=normal >"$dir/install.log"
mariadbd --no-defaults --user="$user" --datadir="$dir/data" --skip-networking \
  --socket="$dir/db.sock" --pid-file="$dir/db.pid" --max-allowed-packet=256M --log-error="$dir/server.log" &
server=$!
printf '[client]\nuser=root\nsocket=%s/db.sock\n' "$dir" >"$dir/client.cnf"
sql() { mariadb --defaults-file="$dir/client.cnf" --batch --skip-column-names "$@"; }
backup() { tools/match-database-backup.sh "$1" "$dir/client.cnf" "$2" "$dir/$3.sql"; }
reject() { if "$@"; then echo "Expected rejection: $1" >&2; exit 1; fi; }
for ((attempt=0; attempt<100; attempt++)); do
  if sql -e 'SELECT 1' >/dev/null 2>&1; then break; fi
  kill -0 "$server"
  sleep 0.1
done
sql -e 'CREATE DATABASE source_db; CREATE DATABASE partial_db; CREATE DATABASE restored_db; CREATE DATABASE rollback_db;'
sql source_db -e 'CREATE TABLE ffb_local_schema (version INT PRIMARY KEY); INSERT INTO ffb_local_schema VALUES (11);'
migration=ffb-server/src/main/resources/local-schema/012-compact-match.sql
backup backup source_db marker11
backup restore partial_db marker11
sed '/ENGINE=InnoDB/ q' "$migration" | sql partial_db
reject backup backup partial_db interrupted
backup restore rollback_db marker11
[[ $(sql rollback_db -e 'SELECT version FROM ffb_local_schema') == 11 ]]
sql source_db < "$migration"
sql source_db <<'SQL'
INSERT INTO compact_state VALUES ('game',4,1,1,REPEAT(UNHEX('DEAD0000'),16777216),REPEAT('a',64),REPEAT('b',64),'{}',0,0);
INSERT INTO compact_record VALUES ('game',1,1,0x00FF,0xFE00);
INSERT INTO compact_chat VALUES ('game',1,100,1,'actor','home','request','hello',NULL);
INSERT INTO compact_receipt VALUES ('game','actor',0x01,REPEAT('a',64),1,'OK',NULL);
SQL
backup backup source_db marker12
reject backup backup source_db marker12
backup restore restored_db marker12
reject backup restore restored_db marker12
[[ $(sql restored_db -e 'SELECT OCTET_LENGTH(snapshot) FROM compact_state') == 67108864 ]]
sql restored_db -e 'UPDATE compact_record SET record_json=0x00FE'
reject backup verify restored_db marker12
echo "Compact match backup rehearsal passed"
