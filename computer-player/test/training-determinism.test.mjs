import assert from 'node:assert/strict';
import { mkdtemp, readFile, rm, writeFile } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { test } from 'node:test';
import { play } from '../training/match.mjs';
import { Shards } from '../training/records.mjs';
import { trainingBuildHash, trainingEvent } from '../training/seed-trace.mjs';
import { compareGames, readEvents } from '../../tools/validation/training-determinism.mjs';

function game() {
  const record = { id: 'match-0', seed: 42, rosters: ['Human', 'Orc'], decisions: 1,
    completed: true, score: [0, 0], decisionHash: 'same' };
  const command = { match: record.id, operation: 'create' };
  const state = { actor: 'away', callerRole: 'away', revision: 5, stageSeq: 1, phase: 'PLAY',
    clock: { activeRole: 'away', turnElapsedMs: 100 }, actions: [{ id: 'select' }, { id: 'confirm' }] };
  const reply = { code: 'ACCEPTED', trainingRolls: [{ sides: 6, value: 1 }], state };
  const events = [
    trainingEvent(command, reply),
    trainingEvent({ match: record.id, operation: 'apply', role: 'away', request: { actionId: 'confirm' } },
      { ...reply, state: { ...state, stageSeq: 2, phase: 'FULL_TIME' } },
      { seed: 42, drawKey: 'away:5', draws: [0.5] }),
  ];
  return { record, events };
}

test('tracing preserves the host error in the result, event and diagnostic tail without inventing rolls', async () => {
  const failure = { code: 'HARNESS_FAILURE', error: 'java.lang.NumberFormatException: bad opening' };
  const engine = { command: async () => failure };
  const job = { ...game().record, parameters: [{}, {}] };
  const events = [], diagnostics = [];
  const record = await play(engine, job, { timeoutMs: 1000 }, null, {
    observe: (...args) => events.push(trainingEvent(...args)),
    diagnostic: row => diagnostics.push(row),
  });
  assert.equal(record.failureCode, 'harness_failure');
  assert.equal(record.error, `HARNESS_FAILURE: ${failure.error}`);
  assert.equal(events[0].command.operation, 'create');
  assert.equal(events[0].rolls, null);
  for (const event of [events[0], diagnostics[0].events.at(-1)]) {
    assert.equal(event.code, failure.code);
    assert.equal(event.error, failure.error);
  }
  assert.throws(() => trainingEvent({}, { code: 'ACCEPTED' }), /Missing training rolls/);
});

test('time spent recording a trace does not consume the next command budget or count as engine time', async t => {
  const state = JSON.parse(await readFile(new URL('./fixtures/casualty-setup.json', import.meta.url), 'utf8'));
  let now = 0;
  t.mock.method(performance, 'now', () => now);
  const engine = { command: async request => {
    now += 5;
    if (request.operation === 'create') return { code: 'ACCEPTED', state };
    return { code: 'HARNESS_FAILURE', error: 'engine failed after create' };
  } };
  const job = { ...game().record, coaches: ['gobbo', 'gobbo'], parameters: [{}, {}] };
  const record = await play(engine, job, { timeoutMs: 100, maxDecisions: 1 }, null, {
    observe: () => { now += 200; },
  });
  assert.equal(record.error, 'HARNESS_FAILURE: engine failed after create');
  assert.equal(record.engineMs, 10);
  assert.equal(record.traceMs, 400);
});

test('compares actual openings, staged offers and inputs even with two identical full-time results', () => {
  const expected = game();
  const actual = game();
  actual.events[0].time.turnElapsedMs++;
  compareGames(expected, actual);
  actual.events[0].rolls[0].value++;
  actual.events[1].actions.reverse();
  assert.throws(() => compareGames(expected, actual), /event\[0\]\.rolls\[0\]\.value/);
  actual.events[0].rolls[0].value--;
  assert.throws(() => compareGames(expected, actual), /revision 5\/1 .*event\[1\]\.actions\[0\]/);
  for (const change of [
    event => event.stageSeq++, event => event.policy.draws.pop(), event => event.command.request.actionId = 'select',
    event => event.timer.activeRole = null, event => event.code = 'REJECTED', event => event.stateHash = 'changed',
  ]) {
    const changed = game();
    change(changed.events[1]);
    assert.throws(() => compareGames(expected, changed), /event\[1\]/);
  }
});

test('untraced comparison checks seat order, completion and the 544 versus 601 symptom', () => {
  const { record } = game();
  const baseline = { record: { ...record, decisions: 544, decisionHash: '85a83b9351a0' } };
  assert.throws(() => compareGames(baseline, { record: { ...record, decisions: 601, decisionHash: '621e8e8f1d5f' } }),
    /result.decisionHash/);
  assert.throws(() => compareGames(baseline, { record: { ...record, rosters: ['Orc', 'Human'] } }), /input.rosters/);
  assert.throws(() => compareGames(baseline, { record: { ...record, completed: false } }), /incomplete/);
});

test('opening controls are inputs except in the deliberate weather trial', () => {
  const baseline = game(), changed = game();
  changed.events[0].rolls[0].value++;
  for (const opening of ['legacy', '62', '666']) {
    changed.config = { investigation: { jvmArguments: ['-Dffb.training.trace=true', `-Dffb.training.opening=${opening}`] } };
    assert.throws(() => compareGames(baseline, changed), /input.opening/);
    assert.throws(() => compareGames(baseline, changed, { varyOpening: true }), /event\[0\]\.rolls/);
  }
});

test('dirty builds need matching fingerprints including compiled engine classes', async t => {
  const directory = await mkdtemp(join(tmpdir(), 'training-build-'));
  t.after(() => rm(directory, { recursive: true, force: true }));
  const baseline = game(), changed = game();
  baseline.record.sourceDirty = false;
  changed.record.sourceDirty = true;
  assert.throws(() => compareGames(baseline, changed), /input.sourceDirty/);
  baseline.record.sourceDirty = true;
  assert.throws(() => compareGames(baseline, changed), /dirty build lacks a fingerprint/);
  const file = join(directory, 'SetupSession.class');
  await writeFile(file, 'original');
  baseline.config = { investigation: { buildHash: trainingBuildHash(directory) } };
  changed.config = { investigation: { buildHash: trainingBuildHash(directory) } };
  compareGames(baseline, changed);
  await writeFile(file, 'edited');
  changed.config.investigation.buildHash = trainingBuildHash(directory);
  assert.throws(() => compareGames(baseline, changed), /input.buildHash/);
});

test('trace shards must cover every decision through full time without dropped events', async t => {
  const directory = await mkdtemp(join(tmpdir(), 'training-events-'));
  t.after(() => rm(directory, { recursive: true, force: true }));
  const { record, events } = game();
  const shards = new Shards(directory, 'events-match-0');
  await shards.add(events[0]);
  await shards.flush();
  await assert.rejects(readEvents(directory, record), /FULL_TIME/);
  await shards.add(events[1]);
  await shards.flush();
  assert.deepEqual(await readEvents(directory, record), JSON.parse(JSON.stringify(events)));
  await assert.rejects(readEvents(directory, { ...record, decisions: 2 }));
  shards.cap = 0;
  await shards.add(events[1]);
  await shards.flush();
  await assert.rejects(readEvents(directory, record), /Incomplete training trace/);
});
