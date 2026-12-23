import assert from 'node:assert/strict';
import { mkdtempSync, readFileSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import test from 'node:test';
import { batch, options } from '../validation/fuzz.mjs';
import { check, play } from '../validation/fuzz-match.mjs';
import { choose, Setup, squads } from '../validation/fuzz-policy.mjs';

const action = kind => ({ actor: 'home', id: kind, kind });
const view = {
  actor: 'home', callerRole: 'home', phase: 'PLAY', matchId: 'synthetic', revision: 0,
  homeTurn: 3, awayTurn: 3, half: 1, homeScore: 1, awayScore: 0, players: [],
  actions: ['select', 'endTurn', 'endAction', 'jumpMode'].map(action),
};
const accepted = state => ({ code: 'ACCEPTED', state });

test('the entire menu, including early exits, prompts and reactions, is reachable', () => {
  for (const actions of [view.actions, ['reactionEnd', 'reactionEndPlayer', 'reactionMove'].map(action)]) {
    const draws = Array.from({ length: 100 }, (_, i) => i / 100);
    const state = { ...view, actions };
    assert.deepEqual(new Set(draws.map(draw => choose(state, draw, 29).actionId)), new Set(actions.map(a => a.id)));
    assert.match(choose(state, 0.99, 30).actionId, /^(endTurn|reactionEnd)$/);
    const prompt = { id: 'prompt', options: ['kick', 'receive'] };
    assert.deepEqual(new Set(draws.map(draw => choose({ ...state, prompt }, draw, 0).optionId)), new Set(prompt.options));
  }
  assert.equal(choose({ ...view, actions: [action('move'), action('endAction')] }, 0.8, 30).actionId, 'endAction');
});

test('setup uses saved formations and can redraw eleven players after rejection', () => {
  const setup = new Setup();
  const players = squads(1).home.map((_, id) => ({ id, role: 'home', offPitch: 'reserve', x: null }));
  const state = { ...view, players, savedFormations: [{ index: 0 }, { index: 1 }] };
  assert.deepEqual(setup.decide(state, 0.4), { operation: 'formation', formationIndex: 1 });
  assert.equal(setup.decide(state, 0).operation, 'confirm');
  const selections = new Set();
  for (let i = 1; i <= 20; i++) {
    assert.ok(setup.retry());
    const places = Array.from({ length: 11 }, () => setup.decide(state, i / 21));
    assert.equal(new Set(places.map(p => p.playerId)).size, 11);
    selections.add(places.map(p => p.playerId).sort().join(','));
    assert.equal(setup.decide(state, 0).operation, 'confirm');
  }
  assert.ok(selections.size > 1);
  assert.equal(setup.retry(), false);
});

const player = x => ({ role: 'away', x, y: 1 });
for (const [code, changes] of [
  ['bounds', { players: [player(26)] }], ['overlap', { players: [player(1), player(1)] }],
  ['player_limit', { players: Array.from({ length: 12 }, (_, i) => player(i)) }],
  ['score', { homeScore: 0 }], ['half', { half: 3 }], ['turn', { awayTurn: 2 }], ['turn', { homeTurn: 9 }],
]) test(`projection rejects ${code} ${JSON.stringify(changes).slice(0, 20)}`, () => {
  assert.throws(() => check({ ...view, ...changes }, view), { code });
});
test('turn reset only at half time', () => {
  check({ ...view, half: 2, homeTurn: 0 }, view);
  assert.throws(() => check(view, { ...view, half: 2 }), { code: 'half' });
});

async function simulate(reply, limit = 100, diagnostic = '') {
  let n = 0;
  const engine = { diagnostic, command: body => body.operation === 'create' ? accepted(view) : reply(body, ++n) };
  return play(engine, 0, { ...options([]), maxDecisions: limit }, { offered: new Set(), chosen: new Set() }, Infinity);
}
test('distinguish rejected offers, stalls, empty offers, caps, emergency guard and timeouts', async () => {
  assert.equal((await simulate(() => ({ code: 'INVALID_OPTION' }))).failureCode, 'rejected_offer');
  const stall = await simulate(() => accepted(view));
  assert.equal(stall.failureCode, 'stall');
  assert.equal(stall.decisions.length, 11);
  assert.equal((await simulate(() => accepted({ ...view, actions: [] }))).failureCode, 'no_decision');
  assert.equal((await simulate((_, stageSeq) => accepted({ ...view, stageSeq }), 15)).failureCode, 'decision_cap');
  assert.equal((await simulate(null, 100, 'DECISION_LIMIT matchId=1')).failureCode, 'emergency_guard');
  assert.equal((await simulate(() => { throw Object.assign(Error(), { code: 'timeout' }); })).failureCode, 'timeout');
});

test('exit waits for the remaining fatal diagnostic before recording the failure', async () => {
  const engine = {
    command() {
      this.closed = new Promise(resolve => setImmediate(() => {
        this.fatalTrace = 'Exception in thread "main" java.lang.AssertionError: late\n\tat example.Engine.run(Engine.java:1)';
        resolve();
      }));
      throw Error('Engine exited 1: private diagnostics');
    },
  };
  const result = await play(engine, 0, options([]), {}, Infinity);
  assert.equal(result.failureCode, 'jvm_exit');
  assert.equal(result.message, 'Exception in thread "main" java.lang.AssertionError: late');
  assert.equal(result.stack, engine.fatalTrace);
});

test('duplicate and restore probes detect revision changes', async () => {
  for (const broken of ['duplicate', 'restore']) {
    const result = await simulate(({ operation }, n) => {
      const revision = Math.min(37, n) + Number(n === 38 && broken === 'duplicate' || operation === 'restore');
      return { ...accepted({ ...view, revision }), duplicate: n === 38 };
    });
    assert.equal(result.failureCode, broken);
  }
});

test('the 21st rejected confirmation fails the setup', async () => {
  const state = { ...view, phase: 'SETUP', actions: [] };
  const result = await simulate((body, n) => n === 1 ? accepted(state) : { code: 'ILLEGAL_SETUP', state });
  assert.equal(result.failureCode, 'setup_limit');
  assert.equal(result.decisions.filter(body => body.request.operation === 'confirm').length, 21);
});

test('an exhausted batch budget interrupts work without recording an engine timeout', async () => {
  const lines = [];
  const spawn = () => ({
    diagnostic: '', close() {},
    command() { throw Object.assign(Error('timeout'), { code: 'timeout' }); },
  });
  const status = await batch(options(['--time-budget-seconds', '1']), {}, spawn, line => lines.push(line));
  assert.equal(status, 0);
  const summary = JSON.parse(lines.at(-1));
  assert.equal(summary.interrupted, 1);
  assert.equal(summary.failed, 0);
});

test('injected host failure records the trace, continues, returns nonzero and replays', async t => {
  const out = mkdtempSync(join(tmpdir(), 'fuzz-'));
  t.after(() => rmSync(out, { recursive: true, force: true }));
  const lines = [];
  const spawn = () => ({
    diagnostic: '', close() {},
    command({ operation, match }) {
      if (operation === 'apply' && match === '2')
        return { code: 'HARNESS_FAILURE', error: 'injected', stack: 'Exception\n at example.Engine.apply' };
      return accepted(operation === 'create' ? view : { ...view, phase: 'FULL_TIME' });
    },
  });
  const run = args => batch({ ...options(args), out }, {}, spawn, line => lines.push(line));
  assert.equal(await run(['--seed', '1', '--matches', '3']), 1);
  assert.equal(JSON.parse(lines.at(-1)).completed, 2);
  const read = () => JSON.parse(readFileSync(join(out, '2.json')));
  const first = read();
  assert.equal(first.failureCode, 'harness_failure');
  assert.match(first.stack, /example.Engine.apply/);
  assert.ok(lines.some(line => line.includes(first.replay)));
  assert.equal(await run(first.replay.split(' ').slice(2)), 1);
  assert.deepEqual(read(), first);
});

test('time budget alone fills the window and seed ranges cannot wrap', () => {
  assert.ok(options(['--time-budget-seconds', '1']).matches > 1);
  assert.throws(() => options(['--seed', '4294967295', '--matches', '2']));
  assert.throws(() => options(['--workers', '0']));
});

test('rejected Solid Defence confirmation restores the participant via offered moves', async () => {
  const confirm = action('0:confirm-solid-defence');
  const state = (x, stageSeq) => ({ ...view, stageSeq, players: [{ id: 'p', x, y: 3, role: 'home' }],
    actions: [action('0:solid-place:p:' + (x === 1 ? 2 : 1) + ':3'), confirm] });
  const result = await simulate((body, n) => {
    if (n === 1) return accepted(view);
    if (n === 2) return accepted(state(1, 1));
    if (n === 3) return accepted(state(2, 2));
    if (n === 4) return { code: 'ILLEGAL_SETUP', state: state(2, 2) };
    if (n === 5) return accepted(state(1, 3));
    return accepted({ ...view, phase: 'FULL_TIME' });
  });
  assert.equal(result.failureCode, undefined);
  assert.equal(result.decisions[4].request.actionId, '0:solid-place:p:1:3');
  assert.equal(result.decisions[5].request.actionId, confirm.id);
});
