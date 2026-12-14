#!/usr/bin/env bash
# From the checkout root. Raw evidence stays under ignored .tools/.
set -euo pipefail
umask 077
mode=storageAcceptance
if [[ ${1:-} == --restore-samples ]]; then
  mode=coldRestoreSamples
  shift
elif [[ ${1:-} == --firebase-worker-latency ]]; then
  mode=firebaseAuthenticationOnlyWorkerLatency
  shift
fi
mkdir -p .tools
out=$(mktemp -d "$PWD/.tools/storage-gate-XXXXXXXX")
# Git Bash does not convert paths inside Maven's argLine, and Windows Java cannot open /c/... paths.
jvm_out=$out
if command -v cygpath >/dev/null 2>&1; then jvm_out=$(cygpath -m "$out"); fi
if revision=$(git rev-parse HEAD 2>/dev/null); then
  if [[ -n ${GITHUB_SHA:-} && $GITHUB_SHA != "$revision" ]]; then
    echo "GITHUB_SHA differs from checkout $revision" >&2
    exit 2
  fi
  git status --porcelain >"$out/checkout-status"
  if [[ -s "$out/checkout-status" ]]; then revision+=" (working tree changes)"; fi
else
  revision="${GITHUB_SHA:?Missing checkout metadata and GITHUB_SHA} (working tree status unavailable)"
fi
printf '%s\n' "$revision" >"$out/revision"
ENVELOPE_TEST_PASSWORD=$(openssl rand -hex 24)
export ENVELOPE_TEST_PASSWORD
export STORAGE_GATE_OUTPUT="$out/workload.json"
project="ffb-storage-gate-$(openssl rand -hex 8)"
compose=(docker compose -p "$project" -f tools/diagnostics/storage-gate/compose.yaml)
if [[ $# == 1 && ${1:-} == --local-mariadb ]]; then
  export PATH="$PATH:/usr/sbin"
  db=$(mktemp -d)
  trap 'rm -rf -- "$db"' EXIT
  port=$(python3 -c 'import socket; s=socket.socket(); s.bind(("127.0.0.1",0)); print(s.getsockname()[1])')
  user=$(id -un)
  mariadb-install-db --no-defaults --datadir="$db/data" --skip-test-db --user="$user" \
    --auth-root-socket-user="$user" >"$out/db-install.log" 2>&1
  mariadbd --no-defaults --datadir="$db/data" --user="$user" --socket="$db/socket" \
    --pid-file="$db/pid" --bind-address=127.0.0.1 --port="$port" --max-allowed-packet=256M >"$out/db.log" 2>&1 &
  pid=$!
  trap 'kill "$pid" 2>/dev/null || true; wait "$pid" || true; rm -rf -- "$db"' EXIT
  sql=(mariadb --no-defaults --socket="$db/socket" --user="$user")
  for ((i=0; i<100; i++)); do
    if "${sql[@]}" -e 'SELECT 1' >/dev/null 2>&1; then break; fi
    kill -0 "$pid"
    sleep 0.2
  done
  "${sql[@]}" <<SQL
CREATE DATABASE ffb_envelope_test;
CREATE USER IF NOT EXISTS root@127.0.0.1;
ALTER USER root@127.0.0.1 IDENTIFIED BY '$ENVELOPE_TEST_PASSWORD';
ALTER USER root@localhost IDENTIFIED BY '$ENVELOPE_TEST_PASSWORD';
GRANT ALL ON ffb_envelope_test.* TO root@127.0.0.1;
SQL
elif [[ $# == 0 ]]; then
  trap '"${compose[@]}" down --volumes' EXIT
  "${compose[@]}" up -d --wait
  port=$("${compose[@]}" port database 3306)
  port=${port#127.0.0.1:}
else
  echo 'Usage: run.sh [--restore-samples|--firebase-worker-latency] [--local-mariadb]' >&2
  exit 2
fi
export ENVELOPE_TEST_URL="jdbc:mariadb://127.0.0.1:$port/ffb_envelope_test"
echo "Storage gate evidence: $out"
java_status=0
mvn -B -pl ffb-server -am test "-Dtest=OperatingEnvelopeTest#$mode" -Dsurefire.failIfNoSpecifiedTests=false \
  "-DargLine=-Xmx768m -XX:+UseG1GC -Dffb.browser.timing=true -Xlog:gc:file=$jvm_out/gc.log" 2>&1 | tee "$out/run.log" || java_status=$?
printf '%s\n' "$java_status" >"$out/java.exit"
if [[ "$mode" == firebaseAuthenticationOnlyWorkerLatency ]]; then
  if [[ $java_status == 0 && ! -s "$out/workload.json" ]]; then
    echo "Missing Firebase worker latency measurements" >&2
    exit 1
  fi
  exit "$java_status"
fi
if [[ "$mode" == coldRestoreSamples ]]; then
  node tools/diagnostics/storage-gate/restore-report.mjs "$out"
  exit
fi
if [[ -f "$out/playback.json" ]]; then
  browser_status=0
  node browser-client/test/storage-gate-playback.mjs "$out" || browser_status=$?
  printf '%s\n' "$browser_status" >"$out/browser.exit"
fi
node tools/diagnostics/storage-gate/report.mjs "$out"
