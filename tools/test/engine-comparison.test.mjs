import assert from 'node:assert/strict';
import { test } from 'node:test';

import { checkDraws, compare, observation } from '../validation/engine-comparison.mjs';

const oldBuild = '48047183b1809cee44637cd1d71ec4ec2d2ac4f1';
const newBuild = 'c8aa8a009b3c13dba7524ef5514615f5beef2c22';

function response() {
  return {
    trainingResources: { heapUsedMiB: 42 },
    draws: [{ before: 10, sides: 6, value: 5, after: 12 }],
    state: { clock: { turnElapsedMs: 300 } },
    offers: { home: { gateRef: 'm:3:gate', actions: [{ id: 'a' }, { id: 'b' }] },
      away: { prompt: { id: 'm-3', options: ['heads', 'tails'] } } },
    format4: {
      workerNanos: 42,
      nativeOutcomes: [{ commandNr: 11, reportList: { reports: [
        { injuryModifiers: ['Thick Skull', 'Mighty Blow'] },
      ] } }, { commandNr: 12 }],
      record: '{"revision":3,"decision":{"playerId":"p1"}}',
      keyframe: '{"view":{"matchId":"m"}}',
      expected: { revision: 3 },
      snapshot: { saveResume: { humanDecisionSince: 500 }, dice: { counter: 12 },
        native: { stepStack: { steps: ['block', 'injury'] } }, pendingRoute: { next: 1 } },
    },
  };
}

test('only measurements and the specified empty historical member can disappear', () => {
  const prior = response();
  prior.trainingResources.heapUsedMiB++;
  prior.format4.workerNanos++;
  prior.format4.snapshot.saveResume.history = [];
  const current = observation(response(), newBuild, oldBuild);
  compare(current, observation(prior, oldBuild, newBuild), 'control');
  assert.throws(() => compare(current, observation(prior, oldBuild, oldBuild), 'control'), /history/);
  assert.throws(() => compare(current, observation(prior, newBuild, oldBuild), 'control'), /history/);
  assert.throws(() => compare(current, observation(prior, oldBuild, 'other'), 'control'), /history/);
  prior.format4.snapshot.saveResume.history.push({ key: 'decision' });
  assert.throws(() => compare(current, observation(prior, oldBuild, newBuild), 'control'), /history/);
});

test('the historical allowance cannot hide empty history elsewhere or a mistyped value', () => {
  const current = observation(response(), newBuild, oldBuild);
  const prior = response();
  prior.format4.snapshot.native.history = [];
  assert.throws(() => compare(current, observation(prior, oldBuild, newBuild), 'control'), /native\.history/);
  delete prior.format4.snapshot.native.history;
  for (const value of [null, {}, '']) {
    prior.format4.snapshot.saveResume.history = value;
    assert.throws(() => compare(current, observation(prior, oldBuild, newBuild), 'control'), /saveResume\.history/);
  }
});

test('first difference keeps inputs, references, pending state, clocks, order and unknown fields', () => {
  const expected = observation(response());
  for (const change of [
    row => row.record.decision.playerId = 'p2',
    row => row.keyframe.view.matchId = 'other',
    row => row.offers.home.gateRef = 'm:4:gate',
    row => row.offers.away.prompt.id = 'm-2',
    row => row.offers.home.actions.reverse(),
    row => row.offers.away.prompt.options.reverse(),
    row => row.nativeOutcomes.reverse(),
    row => row.nativeOutcomes[0].reportList.reports[0].injuryModifiers.reverse(),
    row => row.snapshot.native.stepStack.steps.reverse(),
    row => row.snapshot.dice.counter++,
    row => row.snapshot.pendingRoute.next++,
    row => row.reply.state.clock.turnElapsedMs++,
    row => row.snapshot.saveResume.humanDecisionSince++,
    row => row.snapshot.workerNanos = 42,
    row => row.draws[0].sides++,
  ]) {
    const changed = structuredClone(expected);
    change(changed);
    assert.throws(() => compare(expected, changed, 'request 9'), /request 9\./);
  }
  const changed = structuredClone(expected);
  changed.offers.home.actions.reverse();
  changed.snapshot.pendingRoute = null;
  assert.throws(() => compare(expected, changed, 'r3'), /r3\.offers\.home\.actions\[0\]\.id expected "a", got "b"/);
  assert.throws(() => compare({ role: 'away' }, { role: 'home' }, 'input'), /input\.role/);
});

test('a staged reply without a record still compares both offers and any draws', () => {
  const staged = response();
  delete staged.format4;
  const reference = observation(staged);
  const changed = structuredClone(staged);
  changed.offers.away.prompt.options.reverse();
  assert.throws(() => compare(reference, observation(changed), 'staged'), /offers\.away\.prompt\.options/);
  staged.draws = [];
  assert.throws(() => compare(reference, observation(staged), 'staged'), /staged\.draws/);
});

test('bounded draws count rejected bytes and distinguish the opening stream from play', () => {
  const { draws } = response();
  assert.equal(checkDraws(draws, 10, 43), 12);
  assert.throws(() => checkDraws(draws, 9, 43));
  assert.throws(() => checkDraws([{ ...draws[0], after: 11 }], 10, 43));
  assert.throws(() => checkDraws([{ ...draws[0], value: 6 }], 10, 43));
  const opening = [{ before: 0, sides: 3, value: 3, after: 1 }, { before: 1, sides: 3, value: 3, after: 2 }];
  assert.equal(checkDraws(opening, 0, 43, true), 2);
  assert.throws(() => checkDraws(opening, 0, 43));
});
