import assert from 'node:assert/strict';
import { readFileSync, readdirSync } from 'node:fs';
import { test } from 'node:test';
import { LivePacing } from '../src/pacing.mjs';
import { assertV2Projection } from '../../browser-client/src/v2-projection.ts';

const view = { actor: 'away', callerRole: 'away', activePlayerId: 'runner', actions: [] };
const timing = { publishedAt: 10000, presentationMs: 5375, speed: 1 };

test('the published result and gap include decision time and use only the selected stop', t => {
  t.mock.timers.enable({ apis: ['Date', 'setTimeout'], now: 10000 });
  for (const [kind, gap] of Object.entries({ select: 1000, declarePass: 1000, move: 1000, block: 1000, blitz: 1000,
    foul: 1000, pass: 1000, handOff: 1000, kickoff: 1000, confirm: 1000, kickoffChoice: 1000, place: 150,
    kickoffMove: 150, choice: 600, reroll: 600, push: 600, followUp: 600, endTurn: 600, endAction: 600 })) {
    for (const speed of [0.5, 0.75, 1, 1.5, 2]) {
      const pacing = new LivePacing();
      const state = { ...view, actions: [{ id: 'event-confirm', kind }] };
      pacing.observe(state, { ...timing, publishedAt: Date.now(), speed });
      t.mock.timers.tick(300);
      let sent = false;
      pacing.schedule(state, { operation: 'action', actionId: 'event-confirm' }, () => { sent = true; });
      t.mock.timers.tick(timing.presentationMs + Math.ceil(gap / speed) - 301);
      assert.equal(sent, false, kind);
      t.mock.timers.tick(1);
      assert.equal(sent, true, kind);
    }
  }
});

test('revision-prefixed kick-off picks use the placement gap even with host clock skew', t => {
  t.mock.timers.enable({ apis: ['Date', 'setTimeout'], now: 60000 });
  const pacing = new LivePacing();
  const actionId = '20:event-pick:p1';
  const state = { ...view, actions: [{ id: actionId, kind: 'kickoffChoice' }] };
  pacing.observe(state, { ...timing, serverNow: 10100, presentationMs: 200 });
  let sent = false;
  pacing.schedule(state, { operation: 'action', actionId }, () => { sent = true; });
  t.mock.timers.tick(249);
  assert.equal(sent, false);
  t.mock.timers.tick(1);
  assert.equal(sent, true);
});

test('replace stale work, adjust an unsent choice, walk across rolls and answer controls immediately', t => {
  t.mock.timers.enable({ apis: ['Date', 'setTimeout'], now: timing.publishedAt });
  const pacing = new LivePacing();
  const state = { ...view, actions: [{ id: 'north', kind: 'move' }, { id: 'east', kind: 'move' }] };
  const sent = [];
  function choose(actionId, presentationMs) {
    pacing.observe(state, { ...timing, publishedAt: Date.now(), presentationMs });
    pacing.schedule(state, { operation: 'action', actionId }, () => sent.push(actionId));
  }
  choose('north', 3000);
  t.mock.timers.tick(250);
  choose('east', 200);
  t.mock.timers.tick(400);
  pacing.reschedule(2);
  t.mock.timers.tick(300);
  assert.deepEqual(sent, ['east']);
  pacing.observe(view, { ...timing, publishedAt: Date.now(), presentationMs: 1000 });
  pacing.schedule(view, { operation: 'choice' }, () => sent.push('roll'));
  t.mock.timers.tick(1600);
  choose('north', 200);
  t.mock.timers.tick(199);
  assert.deepEqual(sent, ['east', 'roll']);
  t.mock.timers.tick(1);
  choose('east', 200);
  pacing.observe(view, timing);
  pacing.schedule(view, { operation: 'saveReject' }, () => sent.push('save'));
  t.mock.timers.tick(10000);
  assert.deepEqual(sent, ['east', 'roll', 'north', 'save']);
});

test('slow reactions retain a safety margin and unpaced play is synchronous', t => {
  t.mock.timers.enable({ apis: ['Date', 'setTimeout'], now: timing.publishedAt });
  const pacing = new LivePacing();
  const reaction = { ...view, reaction: { serverNow: 5000, expiresAt: 35000 } };
  let count = 0;
  for (const speed of [0, 0.5]) {
    pacing.observe(reaction, { ...timing, speed, presentationMs: 29000 });
    pacing.schedule(reaction, { operation: 'choice' }, () => count++);
  }
  assert.equal(count, 1);
  t.mock.timers.tick(27000);
  assert.equal(count, 2);
});

test('timing is a strict computer-only envelope extension', () => {
  const message = { version: 2, type: 'setupState', requestId: null, code: 'ACCEPTED', duplicate: false, state: {}, pacing: timing };
  assertV2Projection(message, false, true);
  assert.throws(() => assertV2Projection(message));
  assert.throws(() => assertV2Projection({ ...message, pacing: { ...timing, speed: 3 } }, false, true));
  const speed = { version: 2, type: 'computerSpeed', requestId: null, matchId: 'game', speed: 2 };
  assertV2Projection(speed, false, true);
  assert.throws(() => assertV2Projection({ ...speed, speed: 0 }, false, true));
  assert.throws(() => assertV2Projection(speed));
});

test('training, ML and policies never import live pacing', () => {
  for (const directory of ['training', 'ml', 'src']) {
    for (const file of readdirSync(directory, { recursive: true })) {
      if (!/\.(?:[cm]?[jt]s|py)$/.test(file) || directory === 'src' && ['main.mjs', 'pacing.mjs'].includes(file)) continue;
      const path = directory + '/' + file;
      assert.doesNotMatch(readFileSync(path, 'utf8'), /pacing\.mjs|(?:from|import)\s+[.\w]*pacing\b/, path);
    }
  }
});

test('a confirmed walk keeps its cadence across server round trips', t => {
  t.mock.timers.enable({ apis: ['Date', 'setTimeout'], now: 10000 });
  const pacing = new LivePacing();
  const sent = [];
  // A late reply should release one step immediately without speeding up the next.
  for (const [revision, roundTrip] of [0, 75, 75, 260, 75].entries()) {
    t.mock.timers.tick(roundTrip);
    const actionId = revision + ':move';
    const state = { ...view, revision, actions: [{ id: actionId, kind: 'move' }] };
    pacing.observe(state, { publishedAt: Date.now(), presentationMs: revision ? 200 : 0, speed: 1 });
    pacing.schedule(state, { operation: 'action', actionId }, () => sent.push(Date.now()));
    const wait = revision ? 200 - roundTrip : 1000;
    if (wait > 0) {
      t.mock.timers.tick(wait - 1);
      assert.equal(sent.length, revision);
      t.mock.timers.tick(1);
    }
    assert.equal(sent.length, revision + 1);
  }
  assert.deepEqual(sent, [11000, 11200, 11400, 11660, 11860]);
});

test('walking never borrows time from rolls, a new player or a skipped revision', t => {
  t.mock.timers.enable({ apis: ['Date', 'setTimeout'], now: 10000 });
  for (const [revision, activePlayerId, presentationMs, expectedWait] of [
    [2, 'runner', 1200, 1200],
    [2, 'other', 200, 1200],
    [3, 'runner', 200, 200],
  ]) {
    const pacing = new LivePacing();
    const move = { operation: 'action', actionId: 'walk' };
    const runner = { ...view, revision: 1, actions: [{ id: 'walk', kind: 'move' }] };
    pacing.observe(runner, { publishedAt: Date.now(), presentationMs: 0, speed: 1 });
    pacing.schedule(runner, move, () => {});
    t.mock.timers.tick(1000);
    t.mock.timers.tick(75);
    const next = { ...runner, revision, activePlayerId };
    pacing.observe(next, { publishedAt: Date.now(), presentationMs, speed: 1 });
    let sent = false;
    pacing.schedule(next, move, () => { sent = true; });
    t.mock.timers.tick(expectedWait - 1);
    assert.equal(sent, false);
    t.mock.timers.tick(1);
    assert.equal(sent, true);
  }
});
