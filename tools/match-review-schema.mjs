// Migration plan for a copy of a verified source database.
const migrations = [
  [8, '008-skill-use-preferences.sql'],
  [9, '009-recovery-journal.sql'],
  [10, '010-computer-job-availability.sql'],
  [11, '011-expired-match-acknowledgement.sql'],
  [12, '012-compact-match.sql'],
  [13, '013-compact-playable-until.sql']
];

export const reviewSchemaMarker = String(migrations.at(-1)[0]);

const supportedMarkers = ['7', ...migrations.map(([version]) => String(version))];

export function reviewMigrations(sourceMarker) {
  if (!supportedMarkers.includes(sourceMarker))
    throw Error('Unsupported review source schema marker');
  return migrations.filter(([version]) => version > Number(sourceMarker)).map(([, file]) => file);
}

export const compactTables = Object.freeze(['compact_chat', 'compact_receipt', 'compact_record', 'compact_state']);

const gameTables = [
  'ffb_match_recovery', 'ffb_match_spectator_consent', 'ffb_v2_preparation_requests',
  'ffb_v2_preparation_invites', 'ffb_prepared_matches',
];
const retainedTables = [
  'ffb_local_schema', 'ffb_saved_teams', 'ffb_v2_account', 'ffb_v2_identity',
  'ffb_v2_account_scope', 'ffb_v2_saved_teams',
];
const optionalTable = 'ffb_match_spectator_consent';
const historicalTables = ['ffb_coaches', 'ffb_player_markers', 'ffb_team_setups', 'ffb_user_settings', 'ffb_games_info', 'ffb_games_serialized'];

export function reviewMatchInventory(marker, inventory, { provision = false } = {}) {
  if (!supportedMarkers.includes(marker)) throw Error('REVIEW_SCHEMA_MISMATCH');
  const version = Number(marker);
  const retainedForSchema = [
    ...retainedTables,
    ...(provision ? [] : ['ffb_v2_match_members']),
    ...(version >= 8 ? ['ffb_v2_skill_use_preferences'] : []),
  ];
  const gamesForSchema = [
    ...(version >= 12 ? compactTables : []),
    ...(version >= 9 ? ['ffb_match_recovery_journal'] : []),
    ...(provision ? ['ffb_v2_match_members'] : []),
    ...gameTables,
  ];
  const expected = [...gamesForSchema, ...retainedForSchema];
  const names = inventory.map(([name]) => name);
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
