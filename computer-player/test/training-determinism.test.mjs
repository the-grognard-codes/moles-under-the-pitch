import assert from 'node:assert/strict';
import { mkdtemp, rm } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { test } from 'node:test';
import { Shards } from '../training/records.mjs';
import { trainingEvent } from '../training/seed-trace.mjs';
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
