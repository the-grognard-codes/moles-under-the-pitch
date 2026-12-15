import assert from 'node:assert/strict';
import test from 'node:test';
import { clearMatchesForCutover } from '../clear-matches-for-cutover.mjs';
import { cutover, requireEmpty } from '../hosted-cutover.mjs';

test('unknown targets fail before even invoking the operator guard', async () => {
  await assert.rejects(cutover({ operation: 'prepare', database: 'ffb_m6_staging',
    guard: () => assert.fail('guard reached') }), /Invalid target/);
});

for (const operation of ['prepare', 'promote', 'rollback']) {
  test(operation + ' refuses a running service before contacting MariaDB', async () => {
    await assert.rejects(cutover({ operation, database: 'ffb_m6_dev',
      guard: () => { throw Error('service active'); } }), /service active/);
  });
}

test('013 is blocked even if only the last game table contains a row', () => {
  assert.throws(() => requireEmpty(['compact_state', 'ffb_games_info'],
    table => table === 'ffb_games_info' ? '1' : '0'), /Game data remains/);
});

const selected = ['compact_chat', 'compact_receipt', 'compact_record', 'compact_state',
  'ffb_match_recovery_journal', 'ffb_match_recovery', 'ffb_v2_preparation_requests',
  'ffb_v2_preparation_invites', 'ffb_prepared_matches', 'ffb_games_serialized', 'ffb_games_info'];
const retained = ['ffb_local_schema', 'ffb_saved_teams', 'ffb_v2_account', 'ffb_v2_identity',
  'ffb_v2_account_scope', 'ffb_v2_saved_teams', 'ffb_v2_match_members', 'ffb_v2_skill_use_preferences', 'ffb_user_settings'];

const inventory = [...selected, ...retained].map(name => name + '\tInnoDB').join('\n');

function fixture(overrides = {}) {
  const state = { marker: '12', references: '0', triggers: '0', sessions: '0', process: true,
    inventory,
    remaining: '0', digests: ['original', 'original'], ...overrides };
  const writes = [], logs = [];
  function query(sql) {
    if (sql.includes('@@hostname')) return 'candidate\t3306\t/candidate/data\trestored';
    if (sql.startsWith('SELECT version')) return state.marker;
    if (sql.startsWith('SELECT TABLE_NAME')) return state.inventory;
    if (sql.includes('KEY_COLUMN_USAGE')) return state.references;
    if (sql.includes('TRIGGERS')) return state.triggers;
    if (sql === 'SHOW ENGINE INNODB STATUS') {
      if (!state.process) throw Error('PROCESS privilege required');
      return '';
    }
    if (sql.includes('PROCESSLIST')) return state.sessions;
    if (sql.startsWith('START TRANSACTION;')) {
      writes.push(sql);
      assert.deepEqual([...sql.matchAll(/DELETE FROM `([^`]+)`;/g)].map(match => match[1]), selected);
      return '';
    }
    assert.match(sql, /^SELECT COUNT\(\*\) FROM `\w+`$/);
    return writes.length ? state.remaining : '5';
  }
  const run = apply => clearMatchesForCutover({ database: 'restored', apply, query,
    log: message => logs.push(message), retainedDigest: tables => {
      assert.deepEqual(tables, retained);
      return state.digests.shift();
    } });
  return { run, writes, logs, state };
}

test('count-only prints the target and counts without dumping or deleting', async () => {
  const f = fixture();
  await f.run();
  assert.match(f.logs[0], /candidate\t3306\t\/candidate\/data\trestored/);
  assert.deepEqual(f.logs.slice(1), selected.map(table => `restored.${table} 5`));
  assert.equal(f.state.digests.length, 2);
  assert.equal(f.writes.length, 0);
});

test('apply verifies the retained digest after clearing every game table', async () => {
  const f = fixture();
  await f.run(true);
  assert.equal(f.writes.length, 1);
  assert.match(f.logs.at(-1), /SHA-256 original$/);
});

for (const [name, override, error, writes] of [
  ['wrong marker', { marker: '13' }, /marker-12/, 0],
  ['unknown table', { inventory: inventory + '\nunexpected\tInnoDB' }, /TABLES_MISMATCH/, 0],
  ['nontransactional native games', { inventory: inventory.replace('ffb_games_info\tInnoDB', 'ffb_games_info\tMyISAM') }, /TABLES_MISMATCH/, 0],
  ['external reference', { references: '1' }, /reference/, 0],
  ['trigger', { triggers: '1' }, /trigger/, 0],
  ['limited session visibility', { process: false }, /PROCESS/, 0],
  ['connected session', { sessions: '1' }, /Another session/, 0],
  ['remaining games', { remaining: '1' }, /still contain rows/, 1],
  ['changed retained data', { digests: ['before', 'after'] }, /dumps differ/, 1],
]) test(`refuses ${name}`, async () => {
  const f = fixture(override);
  await assert.rejects(f.run(true), error);
  assert.equal(f.writes.length, writes);
});
