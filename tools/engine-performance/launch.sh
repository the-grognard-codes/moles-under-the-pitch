#!/usr/bin/env bash
# Called by engine-performance.ps1 from the trusted checkout.
set -eu
umask 077
for node in "$HOME/.local/opt/node-v26.7.0-linux-x64/bin" "$HOME/.nvm/versions/node/v26.7.0/bin"; do
  if [[ -x "$node/node" ]]; then export PATH="$node:$PATH"; break; fi
done
if [[ -x "$HOME/.local/opt/temurin-21.0.11+10/bin/java" ]]; then
  export JAVA_HOME="$HOME/.local/opt/temurin-21.0.11+10"
  export PATH="$JAVA_HOME/bin:$PATH"
fi
for maven in "$HOME/.local/opt/apache-maven-3.9.9/bin" "$HOME/adr-0015-stage-0-cee783ca1/.tools/stage0/toolchain/apache-maven-3.9.9/bin"; do
  if [[ -x "$maven/mvn" ]]; then export PATH="$maven:$PATH"; break; fi
done
if ! command -v node >/dev/null || [[ "$(node -p 'process.versions.node')" != 26.7.0 ]]; then
  echo 'INCONCLUSIVE - configure Linux Node 26.7.0 in the WSL login shell' >&2
  exit 2
fi
mkdir -p "$HOME/.local/state/mutp/engine-performance"
exec 9>"$HOME/.local/state/mutp/engine-performance/desktop.lock"
if ! flock -n 9; then
  echo 'INCONCLUSIVE - another desktop performance run is active' >&2
  exit 2
fi
exec node tools/engine-performance/cli.mjs "$@"
