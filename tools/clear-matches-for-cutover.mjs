// Run offline after restoring and verifying the marker-12 backup.
import { execFileSync } from 'node:child_process';
import { createHash } from 'node:crypto';
import { openSync, closeSync, mkdtempSync, rmSync, createReadStream } from 'node:fs';
import { tmpdir } from 'node:os';
import { join, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import { clearReviewSql, externalReferenceQuery, gameTriggerQuery, parseReviewInventory,
  reviewInventoryQuery, reviewMatchInventory } from './match-review-schema.mjs';

async function dumpDigest(client, database, tables) {
  const dir = mkdtempSync(join(tmpdir(), 'match-cutover-'));
  try {
    const file = join(dir, 'retained.sql');
    const fd = openSync(file, 'w', 0o600);
    try {
      execFileSync('mariadb-dump', [...client, '--skip-comments', '--hex-blob', '--order-by-primary',
        '--single-transaction', database, ...tables], { stdio: ['ignore', fd, 'inherit'] });
    } finally { closeSync(fd); }
    const hash = createHash('sha256');
    for await (const bytes of createReadStream(file)) hash.update(bytes);
    return hash.digest('hex');
  } finally { rmSync(dir, { recursive: true, force: true }); }
}

export async function clearMatchesForCutover({ database, apply, query, retainedDigest, log = console.log }) {
  log(`Target (hostname, port, datadir, database): ${query('SELECT @@hostname, @@port, @@datadir, DATABASE()')}`);
  if (query('SELECT version FROM ffb_local_schema') !== '12') throw Error('Expected a marker-12 database');
  const inventory = parseReviewInventory(query(reviewInventoryQuery));
  const { selected, retained } = reviewMatchInventory('12', inventory);
  if (query(externalReferenceQuery(selected)) !== '0' || query(gameTriggerQuery(selected)) !== '0')
    throw Error('Unexpected game-table reference or trigger');
  const count = table => query(`SELECT COUNT(*) FROM \`${table}\``);
  for (const table of selected) log(`${database}.${table} ${count(table)}`);
  if (!apply) return;

  const before = await retainedDigest(retained);
  // SHOW ENGINE INNODB STATUS requires PROCESS, which also permits seeing other users' sessions.
  query('SHOW ENGINE INNODB STATUS');
  if (query('SELECT COUNT(*) FROM information_schema.PROCESSLIST WHERE DB=DATABASE() AND ID<>CONNECTION_ID()') !== '0')
    throw Error('Another session is using the candidate database');
  query(clearReviewSql(selected));
  if (selected.some(table => count(table) !== '0')) throw Error('Game tables still contain rows');
  if (await retainedDigest(retained) !== before) throw Error('Retained table dumps differ');
  log(`All game tables empty. Retained table dump SHA-256 ${before}`);
}

if (process.argv[1] && resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
  const [connection, database, apply] = process.argv.slice(2);
  if (!connection || !/^[A-Za-z0-9_]+$/.test(database ?? '') ||
      process.argv.length > 5 || (apply !== undefined && apply !== '--apply')) {
    throw Error('Usage: node tools/clear-matches-for-cutover.mjs CONNECTION.cnf DATABASE [--apply]');
  }
  const client = [`--defaults-file=${connection}`, '--max-allowed-packet=1G'];
  const query = sql => execFileSync('mariadb', [...client, '--batch', '--skip-column-names', database],
    { input: sql, encoding: 'utf8' }).trim();
  await clearMatchesForCutover({ database, apply, query, retainedDigest: tables => dumpDigest(client, database, tables) });
}
