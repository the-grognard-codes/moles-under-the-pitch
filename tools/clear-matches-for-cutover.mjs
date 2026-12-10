// Run offline after restoring and verifying the marker-12 backup.
import { execFileSync } from 'node:child_process';
import { createHash } from 'node:crypto';
import { openSync, closeSync, mkdtempSync, rmSync, createReadStream } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { clearReviewSql, externalReferenceQuery, gameTriggerQuery, parseReviewInventory,
  reviewInventoryQuery, reviewMatchInventory } from './match-review-schema.mjs';

const [connection, database, apply] = process.argv.slice(2);
if (!connection || !/^[A-Za-z0-9_]+$/.test(database ?? '') ||
    process.argv.length > 5 || (apply !== undefined && apply !== '--apply')) {
  throw Error('Usage: node tools/clear-matches-for-cutover.mjs CONNECTION.cnf DATABASE [--apply]');
}
const client = [`--defaults-file=${connection}`, '--max-allowed-packet=1G'];
const query = sql => execFileSync('mariadb', [...client, '--batch', '--skip-column-names', database],
  { input: sql, encoding: 'utf8' }).trim();
if (query('SELECT version FROM ffb_local_schema') !== '12') throw Error('Expected a marker-12 database');
const inventory = parseReviewInventory(query(reviewInventoryQuery));
const { selected, retained } = reviewMatchInventory('12', inventory);
// Historical native game tables can also contain match metadata and serialized games.
for (const table of ['ffb_games_serialized', 'ffb_games_info']) {
  if (!retained.includes(table)) continue;
  if (!inventory.some(([name, engine]) => name === table && engine === 'InnoDB')) throw Error('Nontransactional game table');
  retained.splice(retained.indexOf(table), 1);
  selected.push(table);
}
if (query(externalReferenceQuery(selected)) !== '0' || query(gameTriggerQuery(selected)) !== '0')
  throw Error('Unexpected game-table reference or trigger');
const count = table => query(`SELECT COUNT(*) FROM \`${table}\``);
for (const table of selected) console.log(`${database}.${table} ${count(table)}`);
if (apply) {
  const dir = mkdtempSync(join(tmpdir(), 'match-cutover-'));
  async function retainedDigest() {
    const file = join(dir, 'retained.sql');
    const fd = openSync(file, 'w', 0o600);
    try {
      execFileSync('mariadb-dump', [...client, '--skip-comments', '--hex-blob', '--order-by-primary',
        '--single-transaction', database, ...retained], { stdio: ['ignore', fd, 'inherit'] });
    } finally { closeSync(fd); }
    const hash = createHash('sha256');
    for await (const bytes of createReadStream(file)) hash.update(bytes);
    return hash.digest('hex');
  }
  try {
    const before = await retainedDigest();
    query(clearReviewSql(selected));
    if (selected.some(table => count(table) !== '0')) throw Error('Game tables still contain rows');
    if (await retainedDigest() !== before) throw Error('Retained table dumps differ');
    console.log(`All game tables empty. Retained table dump SHA-256 ${before}`);
  } finally { rmSync(dir, { recursive: true, force: true }); }
}
