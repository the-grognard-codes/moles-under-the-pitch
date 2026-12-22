#!/usr/bin/env bash
# Only the controller manages Git and Docker. The measured build sees its own
# checkout, private home, current trial, selected toolchain and synthetic inputs.
set -euo pipefail
work=$1
trial=$2
runner=$(cd "$(dirname "$0")" && pwd)
shift 2

sandbox() {
  local -a mounts=(--ro-bind /usr /usr --ro-bind /etc /etc --ro-bind /sys /sys
    --symlink usr/bin /bin --symlink usr/sbin /sbin --symlink usr/lib /lib --symlink usr/lib64 /lib64
    --proc /proc --dev /dev --tmpfs /tmp --tmpfs /dev/shm
    --bind "$work" "$work" --ro-bind "$work/.git" "$work/.git" --bind "$HOME" "$HOME"
    --bind "$trial" "$trial" --ro-bind "$runner/fixtures" "$runner/fixtures")
  local path
  for path in "$(readlink -f /etc/resolv.conf)" "$PLAYWRIGHT_BROWSERS_PATH" "${JAVA_HOME:-}" \
      "$(dirname "$(dirname "$(readlink -f "$(type -P mvn)")")")" \
      "$(dirname "$(dirname "$(readlink -f "$(type -P node)")")")"; do
    if [[ -e "$path" && "$path" != /usr* && "$path" != /etc/* ]]; then
      # A nonstandard PATH must never broaden the mounts to a whole home or drive.
      if [[ -d "$path" && ( "$path" == / || "$path" == /mnt* || "$HOME" == "$path/"* ) ]]; then
        echo 'Unsafe toolchain mount' >&2
        return 2
      fi
      mounts+=(--ro-bind "$path" "$path")
    fi
  done
  bwrap --die-with-parent --new-session --unshare-all --share-net "${mounts[@]}" \
    --chdir "$PWD" --setenv GIT_OPTIONAL_LOCKS 0 -- "$@"
}

if [[ $1 == bash && ${4:-} == storage-gate ]]; then
  # Run the trusted stock controller. Only this parent can contact Docker.
  # Its Maven workload and both Node processes run with the same restricted mounts.
  mvn() { sandbox mvn "$@"; }
  node() { sandbox node "$@"; }
  docker() {
    local -a options=("$@")
    [[ ${options[0]} == compose && ${options[3]} == -f ]] || return 2
    options[4]="$runner/../diagnostics/storage-gate/compose.yaml"
    command docker "${options[@]}"
  }
  export work trial runner
  export -f sandbox mvn node docker
  bash "$runner/../diagnostics/storage-gate/run.sh" "${@:6}" && status=0 || status=$?
  printf '\nStock gate exit: %s\n' "$status"
else
  sandbox "$@"
fi
