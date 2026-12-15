#!/usr/bin/env bash
# Run from the root-owned release bundle. Never start or stop a service implicitly.
set -euo pipefail
umask 077
source deployment/game-service/cleanup-obsolete-teams-host.sh
[[ $# == 2 ]] || exit 2
select_environment "$1"
verify_host
name="moles-game-v2-$1"
runtime="/opt/$name"
unit="/etc/systemd/system/$cleanup_unit"
profile="ffb-server/src/main/resources/local-schema/native-$1.properties"
[[ $(property runtime.profile) == "marker6-$1-native" &&
   $(property local.browser.v2.proxy.profile) == "$1" &&
   $(property local.browser.v2.firebase.project) == "$cleanup_project" &&
   $(property db.user) == ffb_m6_runtime &&
   $(property db.password.file) == "/etc/$name/secrets/db_password" &&
   -r "/etc/$name/secrets/db_password" &&
   $(systemctl show "$cleanup_unit" -p FragmentPath --value) == "$unit" &&
   -z $(systemctl show "$cleanup_unit" -p DropInPaths --value) &&
   $(systemctl show "$cleanup_unit" -p WorkingDirectory --value) == "$runtime" ]]
jdbc=$(property db.url)
[[ $jdbc == "jdbc:mariadb://127.0.0.1:3306/$cleanup_database" ||
   $jdbc == "$(grep '^db.url=' "$profile" | cut -d= -f2-)" ]]
[[ $(mariadb --defaults-file=/dev/null -BN "$cleanup_database" -e 'SELECT @@socket,@@port') == $'/run/mysqld/mysqld.sock\t3306' ]]
case "$2" in
  check) exit 0 ;;
  inventory)
    sha256sum "$runtime/FantasyFootballServer.jar"
    property runtime.profile
    exec node tools/hosted-cutover.mjs inventory "$1" .
    ;;
  offline) assert_writers_stopped; exit 0 ;;
  prepare|promote|rollback) assert_writers_stopped ;;
  *) exit 2 ;;
esac
revision=$(cat RELEASE_COMMIT)
[[ $revision =~ ^[a-f0-9]{40}$ && $PWD == "/root/$name-$revision" ]]
exec 9>"/run/$name-upgrade.lock"
flock -n 9
saved="$PWD/rollback"
next="$runtime.$revision"
old="$next.previous"
database_step() { node tools/hosted-cutover.mjs "$2" "$1" "$saved"; }
case "$2" in
  prepare)
    [[ -x $cleanup_java && ! -e $old && ! -e $next && ! -L $runtime && ! -L $cleanup_config ]]
    mkdir "$saved"
    cp -a "$unit" "$cleanup_config" "$saved/"
    cp -a "$runtime" "$saved/runtime"
    mkdir -m 755 "$next"
    cp -a "$runtime/java" "$next/"
    cp -a release/FantasyFootballServer.jar release/lib RELEASE_COMMIT "$next/"
    mkdir -m 755 "$next/htdocs"
    chmod 644 "$next/RELEASE_COMMIT"
    database_step "$@"
    (cd "$saved" && sha256sum original.sql upgraded.sql > SHA256SUMS)
    ;;
  promote|rollback)
    # Either directory rename may already have completed on an interrupted run.
    prior=$old
    staged=$next
    if [[ ! -d $old ]]; then prior=$runtime; fi
    if [[ ! -d $next ]]; then staged=$runtime; fi
    [[ $prior != "$staged" && -x $prior/java/openjdk/bin/java && -x $staged/java/openjdk/bin/java ]]
    cmp "$saved/runtime/FantasyFootballServer.jar" "$prior/FantasyFootballServer.jar"
    cmp RELEASE_COMMIT "$staged/RELEASE_COMMIT"
    cmp release/FantasyFootballServer.jar "$staged/FantasyFootballServer.jar"
    cmp -s "$saved/server.properties" "$cleanup_config" || cmp "$profile" "$cleanup_config"
    cmp "$unit" "$saved/$cleanup_unit"
    (cd "$saved" && sha256sum -c SHA256SUMS)
    database_step "$@"
    assert_writers_stopped
    if [[ $2 == promote ]]; then
      if [[ ! -d $old ]]; then mv -T "$runtime" "$old"; fi
      if [[ ! -d $runtime ]]; then mv -T "$next" "$runtime"; fi
      install -o root -g "$name" -m 640 "$profile" "$cleanup_config.new"
    else
      if [[ ! -d $next ]]; then mv -T "$runtime" "$next"; fi
      if [[ ! -d $runtime ]]; then mv -T "$old" "$runtime"; fi
      cp -a "$saved/server.properties" "$cleanup_config.new"
    fi
    mv -T "$cleanup_config.new" "$cleanup_config"
    ;;
esac
