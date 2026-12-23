import assert from 'node:assert/strict';
import test from 'node:test';
import { assess, compareWorkload, limitOf, qualify } from './compare.mjs';
import { teamMetrics } from './teams.mjs';

const metrics = { step: { baseline: 1.5, unit: 'ms' }, rate: { baseline: 6, unit: 'matches/min', lower: true } };
const trial = (step = 1.3, rate = 8, breaches = []) => ({ values: { step, rate }, fingerprint: 'match-44', breaches });
const base = [trial(), trial(1.2, 8.2), trial(1.25, 8.1)];
const repeat = (candidate, control = trial()) => ({ candidate, base: control });

test('nearest outward tenth and boundary equality work in both directions', () => {
  assert.equal(limitOf([10.519, 10.391, 10.040]), 11);
  assert.equal(limitOf([6.209, 6.161, 6.313], { lower: true }), 6);
  assert.equal(limitOf([1.1, 1.2, 1.3]), 1.5);
  assert.equal(assess(metrics, base, trial(1.4, 7.8)).verdict, 'PASS');
  assert.ok(assess(metrics, base, trial()).rows.every(row => row.provisional === false));
  assert.throws(() => limitOf([2, 8, 4], { lower: true }), /spread/);
});

test('a single warning is repeated with a fresh base and candidate', async () => {
  const calls = [];
  const captures = [...base, trial(1.6), trial(), trial()];
  const outcome = await compareWorkload(metrics, async side => { calls.push(side); return captures.shift(); });
  assert.deepEqual(calls, ['base', 'base', 'base', 'head', 'base', 'head']);
  assert.equal(outcome.verdict, 'PASS');
  assert.ok(outcome.warnings.includes('step candidate drift'));
  const failed = await compareWorkload(metrics, async () => trial(1.6));
  assert.equal(failed.verdict, 'FAIL');
  assert.ok(failed.failures.includes('step base drift'));
});

test('reproducible slice regression below desktop limits and cumulative drift both hold', () => {
  const slower = trial(1.45, 7.7);
  const result = assess(metrics, base, slower, repeat(slower));
  assert.equal(result.verdict, 'FAIL');
  assert.deepEqual(result.failures, ['step regression vs base', 'rate regression vs base']);
  const drift = trial(1.6);
  const both = assess(metrics, [drift, drift, drift], drift, repeat(drift, drift));
  assert.ok(both.failures.includes('step base drift'));
  assert.ok(both.failures.includes('step candidate drift'));
  assert.ok(!both.failures.includes('step regression vs base'));
});

test('independent absolute breaches cannot be cleared by a fast relative comparison', () => {
  const held = trial(1.1, 9, ['early keyframe delivery']);
  assert.equal(assess(metrics, base, held).retry, true);
  assert.equal(assess(metrics, base, held, repeat(held)).verdict, 'FAIL');
  assert.equal(assess(metrics, base, held, repeat(trial())).verdict, 'INCONCLUSIVE');
  assert.equal(assess(metrics, base, trial(1.45), repeat(trial(), trial(1.6))).verdict, 'INCONCLUSIVE');
});

test('invalid evidence and failed repeat never pass', async () => {
  for (const bad of [trial(NaN), trial(0), { ...trial(), fingerprint: 'different' }, { ...trial(), values: {} }]) {
    const inputs = [...base, bad];
    const result = await compareWorkload(metrics, async () => inputs.shift());
    assert.equal(result.verdict, 'INCONCLUSIVE');
    assert.ok(result.error);
  }
  const inputs = [...base, trial(1.7)];
  const result = await compareWorkload(metrics, async () => {
    if (!inputs.length) throw Error('capture interrupted');
    return inputs.shift();
  });
  assert.equal(result.verdict, 'INCONCLUSIVE');
  assert.equal(result.error, 'capture interrupted');
});

test('equally slow fresh controls prevent attribution to the slice', () => {
  const slower = trial(1.45);
  for (const head of [slower, trial()]) {
    const result = assess(metrics, base, slower, repeat(head, slower));
    assert.equal(result.verdict, 'INCONCLUSIVE');
    assert.match(result.uncertain.join(), /fresh control/);
  }
  const outlier = { ...trial(), investigate: ['late keyframe worker above 250 ms'] };
  assert.ok(assess(metrics, base, outlier).retry);
  assert.equal(assess(metrics, base, outlier, repeat(outlier)).verdict, 'INCONCLUSIVE');
});

test('new team metrics require repeatable holdouts, detected slowdowns and identical results', async () => {
  const metrics = { teams: teamMetrics['teams.edit.p50'] };
  const sample = value => ({ fingerprint: 'frozen', values: { teams: value } });
  const calibration = [sample(0.02), sample(0.021), sample(0.019)];
  const holdouts = [sample(0.022), sample(0.021)];
  const slowed = [sample(0.04), sample(0.042)];
  const run = { calibration, holdouts, slowed };
  assert.equal(qualify(metrics, run).teams.baseline, 0.023);
  assert.throws(() => qualify(metrics, { ...run, slowed: holdouts }), /controls/);
  assert.throws(() => qualify(metrics, { ...run, holdouts: slowed }), /controls/);
  const noisy = { ...run, holdouts: [sample(.11), sample(.02)] };
  assert.throws(() => qualify(metrics, noisy), /controls/);
  assert.throws(() => qualify(metrics, { ...noisy, confirmation: sample(.12) }), /controls/);
  assert.equal(qualify(metrics, { ...noisy, confirmation: sample(.02) }).teams.baseline, .023);
  assert.throws(() => qualify({ teams: { baseline: 1 } }, run), /replace/);
  const inputs = [...calibration, ...holdouts, ...slowed, ...calibration, { ...sample(.02), fingerprint: 'mismatch' }];
  assert.equal((await compareWorkload(metrics, async () => inputs.shift())).verdict, 'INCONCLUSIVE');
});
