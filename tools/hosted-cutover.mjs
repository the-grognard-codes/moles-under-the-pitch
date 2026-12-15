// Run from a private release directory through hosted-upgrade.sh.
import { execFileSync } from 'node:child_process';
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import { clearMatchesForCutover } from './clear-matches-for-cutover.mjs';
import { externalReferenceQuery, parseReviewInventory, reviewInventoryQuery,
  reviewMatchInventory, reviewMigrations } from './match-review-schema.mjs';

function requireState(ok, message) {
  if (!ok) throw Error(message);
}

export function requireEmpty(selected, count) {
  requireState(selected.every(table => count(table) === '0'), 'Game data remains before migration');
}

export async function cutover({ operation, database, connection, directory, guard }) {
  requireState(['inventory', 'prepare', 'promote', 'rollback'].includes(operation)
    && /^ffb_(m6_(dev|prod)|local)$/.test(database), 'Invalid target');
  guard();
  const candidate = database + '_candidate';
  const previous = database + '_previous';
  const dump = resolve(directory, 'original.sql');
  const client = ['--defaults-file=' + connection, '--max-allowed-packet=1G', '-BN'];
  const query = (db, input) => execFileSync('mariadb', [...client, db],
    { input, encoding: 'utf8', maxBuffer: 64 * 1024 * 1024 }).trim();
  const marker = db => query(db, 'SELECT version FROM ffb_local_schema');
  const count = (db, table) => query(db, 'SELECT COUNT(*) FROM ' + table);
  function inventory(db) {
    const version = marker(db);
    const rows = parseReviewInventory(query(db, reviewInventoryQuery));
    requireState(rows.every(([, engine]) => engine === 'InnoDB'), 'Unexpected storage engine');
    // 007 changes only the marker. Earlier native game tables become clearable at 12.
    const schema = reviewMatchInventory(version === '6' ? '7' : version, rows);
    const names = rows.map(([name]) => name);
    requireState(query(db, externalReferenceQuery(names)) === '0' &&
      query(db, `SELECT COUNT(*) FROM information_schema.KEY_COLUMN_USAGE
        WHERE TABLE_SCHEMA=DATABASE() AND REFERENCED_TABLE_SCHEMA<>DATABASE()`) === '0',
    'Cross-database reference');
    for (const [catalog, field] of [['TRIGGERS', 'TRIGGER_SCHEMA'], ['ROUTINES', 'ROUTINE_SCHEMA'], ['EVENTS', 'EVENT_SCHEMA']])
      requireState(query(db, 'SELECT COUNT(*) FROM information_schema.' + catalog + ' WHERE ' + field + '=DATABASE()') === '0',
        'Unexpected database object');
    return { ...schema, names, version };
  }
  const source = inventory(database);
  if (operation === 'inventory') {
    console.log('Schema', source.version);
    for (const table of source.names) console.log(table, count(database, table));
    return;
  }
  const offline = () => {
    guard();
    requireState(query(database, `SELECT COUNT(*) FROM information_schema.PROCESSLIST
      WHERE DB IN ('${database}','${candidate}','${previous}') AND ID<>CONNECTION_ID()`) === '0', 'Database in use');
  };
  const backup = (mode, db, path = dump) => {
    offline();
    execFileSync('bash', ['tools/match-database-backup.sh', mode, connection, db, path]);
  };
  const upgraded = resolve(directory, 'upgraded.sql');
  if (operation === 'rollback' || operation === 'promote') {
    const forward = operation === 'promote';
    // A crash after RENAME can leave the runtime switch unfinished.
    if (forward === (source.version === '14')) {
      backup('verify', database, forward ? upgraded : dump);
      if (forward) backup('verify', previous);
      return;
    }
    const from = forward ? candidate : previous;
    const to = forward ? previous : candidate;
    const other = inventory(from);
    const old = forward ? source : other;
    const current = forward ? other : source;
    requireState(Number(old.version) <= 12 && current.version === '14', 'Wrong release pair');
    backup('verify', forward ? database : previous);
    backup('verify', forward ? candidate : database, upgraded);
    requireState(query(database, `SELECT COUNT(*) FROM information_schema.TABLES WHERE TABLE_SCHEMA='${to}'`) === '0',
      'Destination occupied');
    // One atomic MariaDB RENAME retains the original tables, including foreign keys.
    const moves = (tables, a, b) => tables.map(name => a + '.' + name + ' TO ' + b + '.' + name);
    offline();
    query(database, 'RENAME TABLE ' + [...moves(source.names, database, to), ...moves(other.names, from, database)].join(','));
    backup('verify', database, forward ? upgraded : dump);
    return;
  }

  requireState(Number(source.version) <= 12, 'Already past the reset boundary');
  backup('backup', database);
  for (const db of [candidate, previous]) {
    offline();
    query(database, 'CREATE DATABASE ' + db);
  }
  backup('restore', candidate);
  const run = sql => query(candidate, sql);
  const original = source.retained.filter(name => !['ffb_local_schema', 'ffb_games_info', 'ffb_games_serialized'].includes(name));
  // Compare the original columns even across the additive member acknowledgement migration.
  const columns = original.map(table => {
    const fields = run("SELECT COLUMN_NAME FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='"
      + table + "' ORDER BY ORDINAL_POSITION").split('\n');
    requireState(fields.every(field => /^\w+$/.test(field)), 'Unexpected column');
    return [table, fields.map(field => 'HEX(CAST(`' + field + '` AS BINARY))').join(',')];
  });
  function retained() {
    return columns.map(([table, projection]) => [table, count(candidate, table),
      run('SELECT ' + projection + ' FROM ' + table + ' ORDER BY ' + projection)]);
  }
  const before = JSON.stringify(retained());
  const migrate = file => {
    offline();
    const sql = readFileSync('ffb-server/src/main/resources/local-schema/' + file, 'utf8');
    run(sql);
    requireState(marker(candidate) === String(Number(file.slice(0, 3))), 'Migration did not advance marker');
  };
  if (source.version === '6') migrate('007-named-saved-teams.sql');
  for (const file of reviewMigrations(marker(candidate))) {
    if (file.startsWith('013')) {
      offline();
      await clearMatchesForCutover({ database: candidate, apply: true, query: run,
        retainedDigest: () => JSON.stringify(retained()), log: () => {} });
      requireEmpty(inventory(candidate).selected, table => count(candidate, table));
    }
    migrate(file);
  }
  const result = inventory(candidate);
  requireState(result.version === '14' && JSON.stringify(retained()) === before, 'Retained data differs');
  requireEmpty(result.selected, table => count(candidate, table));
  backup('verify', database);
  backup('backup', candidate, upgraded);
  console.log('Restore parity, retained rows and empty game tables verified.');
}

if (resolve(process.argv[1] ?? '') === fileURLToPath(import.meta.url)) {
  const [operation, environment, directory] = process.argv.slice(2);
  requireState(['dev', 'prod'].includes(environment) &&
    (operation === 'inventory' || directory === resolve('rollback') &&
      process.cwd() === '/root/moles-game-v2-' + environment + '-' + readFileSync('RELEASE_COMMIT', 'utf8').trim()),
  'Unknown environment or release directory');
  const guard = () => execFileSync('bash', ['deployment/game-service/hosted-upgrade.sh',
    environment, operation === 'inventory' ? 'check' : 'offline']);
  try {
    await cutover({ operation, database: 'ffb_m6_' + environment, directory,
      connection: '/dev/null', guard });
  } catch (error) {
    console.error(error.status === undefined ? error.message : 'Database or host check failed');
    process.exitCode = 1;
  }
}
