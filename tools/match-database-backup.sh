#!/usr/bin/env bash
# Offline whole-database backup for markers 6 through 14.
set -euo pipefail
umask 077
if [[ $# != 4 || ! $1 =~ ^(backup|restore|verify)$ || ! $3 =~ ^[A-Za-z0-9_]+$ ]]; then
  echo "Usage: $0 backup|restore|verify CONNECTION.cnf DATABASE DUMP.sql" >&2
  exit 2
fi
operation=$1
connection=$2
database=$3
dump=$4
client=(--defaults-file="$connection" --max-allowed-packet=1G)
query() { mariadb "${client[@]}" --batch --skip-column-names "$database" -e "$1"; }
check_marker() {
  local marker tables admission legacy
  marker=$(query 'SELECT version FROM ffb_local_schema')
  tables=$(query "SELECT CONCAT(COUNT(*), '/', COUNT(IF(ENGINE='InnoDB' AND TABLE_TYPE='BASE TABLE', 1, NULL)))
    FROM information_schema.TABLES WHERE TABLE_SCHEMA=DATABASE()
    AND TABLE_NAME IN ('compact_chat','compact_record','compact_receipt','compact_state')")
  admission=$(query "SELECT COUNT(*) FROM information_schema.STATISTICS WHERE TABLE_SCHEMA=DATABASE()
    AND TABLE_NAME='compact_state' AND INDEX_NAME='playable_until' AND COLUMN_NAME='playable_until'")
  if [[ $marker =~ ^(6|7|8|9|10)$ && $tables == 0/0 && $admission == 0 ]]; then
    local features
    features=$(query "SELECT CONCAT(
      EXISTS(SELECT 1 FROM information_schema.TABLES WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='ffb_v2_skill_use_preferences'),
      EXISTS(SELECT 1 FROM information_schema.TABLES WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='ffb_match_recovery_journal'),
      EXISTS(SELECT 1 FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='ffb_match_recovery' AND COLUMN_NAME='checkpoint_generation'),
      EXISTS(SELECT 1 FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='ffb_match_recovery' AND COLUMN_NAME='computer_work_until_epoch_ms'),
      EXISTS(SELECT 1 FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='ffb_v2_match_members' AND COLUMN_NAME='acknowledged_at_epoch_ms'))")
    case "$marker:$features" in
      6:00000|7:00000|8:10000|9:11100|10:11110) return ;;
    esac
  fi
  if [[ "$marker" == 13 || "$marker" == 14 ]]; then
    legacy=$(query "SELECT COUNT(*) FROM information_schema.TABLES WHERE TABLE_SCHEMA=DATABASE()
      AND TABLE_NAME IN ('ffb_match_recovery', 'ffb_match_recovery_journal')")
    if [[ "$marker:$tables:$admission:$legacy" == '13:4/4:1:2' || "$marker:$tables:$admission:$legacy" == '14:4/4:1:0' ]]; then return; fi
  fi
  if [[ "$admission" != 0 || "$marker:$tables" != '11:0/0' && "$marker:$tables" != '12:4/4' ]]; then
    echo "Incomplete or unsupported schema" >&2
    return 1
  fi
}
snapshot() {
  # Stable table/key order permits direct comparison of DDL and binary row values.
  mariadb-dump "${client[@]}" --single-transaction --quick --hex-blob --order-by-primary \
    --skip-comments --skip-add-drop-table --skip-extended-insert --default-character-set=utf8mb4 "$database"
}
case "$operation" in
  backup)
    [[ ! -e "$dump" && ! -L "$dump" ]] || { echo "Backup destination already exists" >&2; exit 1; }
    check_marker
    tmp=$(mktemp -- "$dump.XXXXXXXX")
    trap 'rm -f -- "$tmp"' EXIT
    snapshot > "$tmp"
    ln -T -- "$tmp" "$dump"
    ;;
  restore)
    [[ -f "$dump" && -s "$dump" ]] || { echo "Missing dump" >&2; exit 1; }
    [[ $(query 'SELECT COUNT(*) FROM information_schema.TABLES WHERE TABLE_SCHEMA=DATABASE()') == 0 ]] ||
      { echo "Restore requires an empty destination" >&2; exit 1; }
    mariadb "${client[@]}" "$database" < "$dump"
    check_marker
    snapshot | cmp - "$dump"
    ;;
  verify)
    check_marker
    snapshot | cmp - "$dump"
    ;;
esac
