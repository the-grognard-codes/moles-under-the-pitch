#!/usr/bin/env bash
# From the trusted native Linux checkout.
set -eu
umask 077
cd "$(dirname "$0")/../.."
for arg in "$@"; do
  if [[ "$arg" == --plan-only ]]; then
    exec node tools/engine-performance/cli.mjs "$@"
  fi
done
history="$HOME/.local/state/mutp/engine-performance"
mkdir -p "$history"
exec 9>"$history/desktop.lock"
if ! flock -n 9; then
  echo 'INCONCLUSIVE - another desktop performance run is active' >&2
  exit 2
fi
exec node tools/engine-performance/cli.mjs "$@"
