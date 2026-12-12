import { readFileSync } from 'node:fs';

// Migration plan for a copy of a verified source database.
const migrations = [
  [8, '008-skill-use-preferences.sql'],
  [9, '009-recovery-journal.sql'],
  [10, '010-computer-job-availability.sql'],
  [11, '011-expired-match-acknowledgement.sql'],
  [12, '012-compact-match.sql'],
  [13, '013-compact-playable-until.sql'],
  [14, '014-retire-match-recovery.sql']
];

export const reviewSchemaMarker = String(migrations.at(-1)[0]);

const supportedMarkers = ['7', ...migrations.map(([version]) => String(version))];

export function reviewMigrations(sourceMarker) {
  if (!supportedMarkers.includes(sourceMarker))
    throw Error('Unsupported review source schema marker');
  return migrations.filter(([version]) => version > Number(sourceMarker)).map(([, file]) => file);
}

export const compactTables = Object.freeze(['compact_chat', 'compact_receipt', 'compact_record', 'compact_state']);

const gameTables = readFileSync(new URL('../ffb-server/src/main/resources/local-schema/game-tables.txt', import.meta.url),
  'utf8').trim().split(/\r?\n/);
const retiredRecoveryTables = ['ffb_match_recovery_journal', 'ffb_match_recovery'];
const nativeGames = ['ffb_games_serialized', 'ffb_games_info'];
const retainedTables = [
  'ffb_local_schema', 'ffb_saved_teams', 'ffb_v2_account', 'ffb_v2_identity',
  'ffb_v2_account_scope', 'ffb_v2_saved_teams',
];
const optionalTable = 'ffb_match_spectator_consent';
const historicalTables = ['ffb_coaches', 'ffb_player_markers', 'ffb_team_setups', 'ffb_user_settings'];

export function reviewMatchInventory(marker, inventory, { provision = false } = {}) {
  if (!supportedMarkers.includes(marker)) throw Error('REVIEW_SCHEMA_MISMATCH');
  const version = Number(marker);
  const retainedForSchema = [
    ...retainedTables,
    ...(provision ? [] : ['ffb_v2_match_members']),
    ...(version >= 8 ? ['ffb_v2_skill_use_preferences'] : []),
  ];
  const names = inventory.map(([name]) => name);
  const gamesForSchema = gameTables.filter(name => {
    if (compactTables.includes(name)) return version >= 12;
    if (nativeGames.includes(name)) return (provision || version >= 12) && names.includes(name);
    return true;
  });
  // Keep the historical clear order for copies that have not retired recovery storage.
  if (version < 14) gamesForSchema.splice(version >= 12 ? compactTables.length : 0, 0,
    ...(version >= 9 ? retiredRecoveryTables : retiredRecoveryTables.slice(1)));
  if (provision) gamesForSchema.unshift('ffb_v2_match_members');
  if (!provision && version < 12) retainedForSchema.push(...nativeGames.filter(name => names.includes(name)));
  const expected = [...gamesForSchema, ...retainedForSchema];
  if (new Set(names).size !== names.length || names.some(name => !expected.includes(name) && !historicalTables.includes(name))
    || expected.filter(name => name !== optionalTable).some(name => !names.includes(name))
    || inventory.some(([name, engine]) => gamesForSchema.includes(name) && engine !== 'InnoDB'))
    throw Error('REVIEW_TABLES_MISMATCH');
  const selected = gamesForSchema.filter(name => names.includes(name));
  return { selected, retained: [...retainedForSchema, ...historicalTables.filter(name => names.includes(name))] };
}

export const reviewInventoryQuery = 'SELECT TABLE_NAME, ENGINE FROM information_schema.TABLES WHERE TABLE_SCHEMA=DATABASE() ORDER BY TABLE_NAME;';

export function parseReviewInventory(rows) {
  return rows.trim().split(/\r?\n/).map(line => line.split('\t'));
}

// A cascade from a game table could otherwise change a retained table without firing its triggers.
export function externalReferenceQuery(selected) {
  const tables = selected.map(name => `'${name}'`).join(',');
  return `SELECT COUNT(*) FROM information_schema.KEY_COLUMN_USAGE WHERE REFERENCED_TABLE_SCHEMA=DATABASE()
    AND REFERENCED_TABLE_NAME IN (${tables}) AND (TABLE_SCHEMA<>DATABASE() OR TABLE_NAME NOT IN (${tables}));`;
}

export function gameTriggerQuery(selected) {
  const tables = selected.map(name => `'${name}'`).join(',');
  return `SELECT COUNT(*) FROM information_schema.TRIGGERS WHERE TRIGGER_SCHEMA=DATABASE() AND EVENT_OBJECT_TABLE IN (${tables});`;
}

export function clearReviewSql(selected) {
  return `START TRANSACTION;\n${selected.map(table => `DELETE FROM \`${table}\`;`).join('\n')}\nCOMMIT;`;
}
