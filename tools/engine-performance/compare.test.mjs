import assert from 'node:assert/strict';
import test from 'node:test';
import { assess, compareWorkload } from './compare.mjs';
import { replayMetrics, trainingMetrics } from './engine.mjs';
import { validatePlan } from './plan.mjs';
import { markdown } from './report.mjs';
import { restoreMetrics, storageMetrics } from './storage.mjs';
import { teamMetrics } from './teams.mjs';

const settings = { pairs: 2, rule: { percent: 10, requiredPairs: 2 }, falseAlarmRate: .05,
  delaysMs: { training: 5000, restore: 10, storage: 10, replay: 1 } };
const metrics = { step: { unit: 'ms' }, rate: { unit: 'matches/min', lower: true } };
const trial = (step = 10, rate = 100, breaches = []) => ({ values: { step, rate }, fingerprint: 'match-44', breaches });
const render = result => markdown({ plan: { workloads: ['storage'] }, results: { storage: result }, verdict: result.verdict });

test('the recorded count determines the entire alternating order without extra retries', async () => {
  const calls = [];
  const result = await compareWorkload('worker', {}, async (side, label) => {
    calls.push([side, label]);
    return { values: {}, fingerprint: 'worker', breaches: ['ceiling'] };
  }, { ...settings, pairs: 3 });
  assert.deepEqual(calls, [['base', 'base-1'], ['head', 'candidate-1'], ['base', 'base-2'], ['head', 'candidate-2'],
    ['base', 'base-3'], ['head', 'candidate-3']]);
  assert.equal(result.verdict, 'FAIL');
  assert.match(render(result), /base-1[\s\S]*candidate-1[\s\S]*base-3[\s\S]*candidate-3/);
});

test('the paired rule uses strict boundaries, both directions and the recorded repeat count', () => {
  const samples = [trial(), trial(11, 90), trial(20, 200), trial(24, 160)];
  const result = assess(metrics, samples, settings);
  assert.equal(result.verdict, 'INCONCLUSIVE');
  for (const row of result.rows) {
    assert.deepEqual(row.changes, [10, 20]);
    assert.equal(row.signal, false);
    assert.equal(row.hits, 1);
  }
  const boundary = [trial(1, 1), trial(1.1, .9), trial(1, 1), trial(1.1, .9)];
  assert.ok(assess(metrics, boundary, settings).rows.every(row => row.hits === 0));
  for (const rule of [{ percent: 9, requiredPairs: 2 }, { percent: 10, requiredPairs: 1 }]) {
    const outcome = assess(metrics, samples, { ...settings, rule });
    assert.ok(outcome.rows.every(row => row.signal));
    assert.equal(outcome.verdict, 'INCONCLUSIVE');
  }
  for (const invalid of [{ pairs: 0 }, { rule: 'execute' }, { rule: { percent: 1, requiredPairs: 3 } },
    { approved: true }, { falseAlarmRate: -1 }, { delaysMs: {} }]) {
    assert.throws(() => validatePlan({ ...settings, ...invalid }));
  }
});

test('one or two upper tail observations warn without blocking, independent budgets still fail', () => {
  const definitions = { tailP99: { unit: 'ms' } };
  for (const count of [12, 100, 199, 200]) {
    const samples = [1, 2, 1, 2].map(value => ({ fingerprint: 'f', values: { tailP99: value }, counts: { tailP99: count } }));
    const result = assess(definitions, samples, settings);
    assert.equal(result.rows[0].signal, count === 200);
    assert.equal(result.rows[0].warningOnly, count !== 200);
    assert.equal(result.verdict, 'INCONCLUSIVE');
    samples[1].breaches = samples[3].breaches = ['tail budget'];
    assert.equal(assess(definitions, samples, settings).verdict, 'FAIL');
  }
});

test('budget evidence separates the base, candidate and shared misses and retains investigations', () => {
  const base = trial(10, 100, ['write', 'shared']);
  const head = { ...trial(10, 100, ['delivery', 'shared']), investigate: ['worker above 250 ms'] };
  const outcome = assess(metrics, [base, head, base, head], settings);
  assert.equal(outcome.verdict, 'FAIL');
  const report = render(outcome);
  assert.match(report, /Base only.*write.*base 2\/2, candidate 0\/2/);
  assert.match(report, /Base and candidate.*shared/);
  assert.match(report, /Candidate only.*delivery/);
  assert.match(report, /maintainer acceptance/);
  assert.match(report, /candidate worker above 250 ms/);
  assert.equal(assess(metrics, [trial(), head, trial(), trial()], settings).verdict, 'INCONCLUSIVE');
});

test('each relative workload detects a known delay only in separate controls, without historical limits', async () => {
  for (const [name, definitions] of Object.entries({ teams: teamMetrics, storage: storageMetrics,
    restore: restoreMetrics, replay: replayMetrics, training: trainingMetrics })) {
    const calls = [];
    const collect = async (side, label, control) => {
      calls.push(label);
      const delayed = control === 'delayed';
      const values = {}, counts = {};
      for (const [key, metric] of Object.entries(definitions)) {
        assert.ok(!Object.hasOwn(metric, 'baseline'));
        values[key] = delayed ? (metric.lower ? 50 : 200) : 100;
        counts[key] = name === 'restore' ? 148 : 300;
      }
      return { values, counts, fingerprint: 'same', breaches: delayed ? ['artificial'] : [] };
    };
    const outcome = await compareWorkload(name, definitions, collect, settings);
    assert.deepEqual(calls, ['base-1', 'candidate-1', 'base-2', 'candidate-2', 'control-1', 'delayed-1', 'control-2', 'delayed-2']);
    assert.equal(outcome.slowdown.detected, true, name);
    assert.equal(outcome.verdict, 'INCONCLUSIVE');
    assert.deepEqual(outcome.budgetMisses, []);
    assert.ok(outcome.rows.every(row => !row.signal));
    assert.doesNotMatch(render(outcome), /WSL2/);
    const missed = await compareWorkload(name, definitions, () => collect(), settings);
    assert.equal(missed.slowdown.detected, false);
    assert.equal(missed.verdict, 'INCONCLUSIVE');
  }
  const unsupported = await compareWorkload('unsupported', metrics, async () => trial(), settings);
  assert.match(unsupported.warnings.join(), /No injected slowdown/);
  assert.equal(unsupported.verdict, 'INCONCLUSIVE');
});

test('cold restore needs both worker p90 signals even when both native p99s exceed the threshold', async () => {
  const collect = async (side, label, control) => {
    const delayed = control === 'delayed';
    return {
      fingerprint: 'restore',
      counts: Object.fromEntries(Object.keys(restoreMetrics).map(key => [key, 148])),
      values: { earlyNativeRestoreP99: delayed ? 20 : 10, lateNativeRestoreP99: delayed ? 20 : 10,
        earlyColdWorkerP90: delayed ? 40 : 30, lateColdWorkerP90: 30 },
    };
  };
  const result = await compareWorkload('restore', restoreMetrics, collect, settings);
  assert.equal(result.slowdown.detected, false);
  assert.deepEqual(result.slowdown.missed, ['lateColdWorkerP90']);
  assert.match(render(result), /Injected slowdown missed/);
});

test('warning-only targets cannot qualify an injected slowdown even with enough hits', async () => {
  const collect = async (side, label, control) => ({
    fingerprint: 'storage',
    counts: Object.fromEntries(Object.keys(storageMetrics).map(key => [key, 150])),
    values: Object.fromEntries(Object.keys(storageMetrics).map(key => [key, control === 'delayed' ? 20 : 10])),
  });
  const result = await compareWorkload('storage', storageMetrics, collect, settings);
  assert.equal(result.slowdown.detected, false);
  assert.deepEqual(result.slowdown.missed, ['earlyOrdinaryWriteP99', 'lateOrdinaryWriteP99']);
  assert.doesNotMatch(render(result), /Injected slowdown detected/);
});

test('missing observations, changed behavior and interrupted comparisons never pass', async () => {
  for (const bad of [trial(NaN), trial(0), { ...trial(), fingerprint: 'different' }, { ...trial(), values: {} }]) {
    const result = await compareWorkload('unknown', metrics, async side => side === 'head' ? bad : trial(), settings);
    assert.equal(result.verdict, 'INCONCLUSIVE');
    assert.ok(result.error);
  }
  const result = await compareWorkload('unknown', metrics, async side => {
    if (side === 'head') throw Error('interrupted');
    return trial();
  }, settings);
  assert.equal(result.error, 'interrupted');
  assert.equal(result.samples.length, 1);
});
