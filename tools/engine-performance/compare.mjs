import assert from 'node:assert/strict';

export const codes = { PASS: 0, FAIL: 1, INCONCLUSIVE: 2 };

export function limitOf(values, { lower = false, precision = 10 } = {}) {
  assert.ok(values.length === 3 && values.every(n => Number.isFinite(n) && n > 0), 'Invalid control series');
  const min = Math.min(...values), max = Math.max(...values);
  // Round outwards, removing binary noise at an exact tick.
  const ticks = Number(((lower ? 2 * min - max : 2 * max - min) * precision).toFixed(9));
  const limit = (lower ? Math.floor(ticks) : Math.ceil(ticks)) / precision;
  assert.ok(limit > 0, 'Control spread masks a throughput regression');
  return limit;
}

function checkSamples(samples, metrics) {
  const fingerprint = samples[0]?.fingerprint;
  assert.ok(typeof fingerprint === 'string' && fingerprint.length > 0, 'Missing workload identity');
  for (const sample of samples) {
    assert.equal(sample.fingerprint, fingerprint, 'Workload or behavior mismatch');
    assert.deepEqual(Object.keys(sample.values).sort(), Object.keys(metrics).sort(), 'Metric coverage mismatch');
    for (const [key, value] of Object.entries(sample.values)) {
      assert.ok(Number.isFinite(value) && value > 0, 'Missing or invalid measurement for ' + key);
    }
    assert.ok(Array.isArray(sample.breaches ?? []) && (sample.breaches ?? []).every(Boolean));
  }
}

// New probes have no historical screen. Run them only on the pinned revision to derive a
// run-local reference, then challenge it with independent holdouts and two deliberate delays.
export function needsConfirmation(metrics, { calibration, holdouts }) {
  return Object.entries(metrics).some(([key, metric]) => {
    const limit = limitOf(calibration.map(s => s.values[key]), metric);
    return holdouts.filter(s => s.values[key] > limit).length === 1;
  });
}

// Retain the controls even when the holdouts or injected delays fail qualification.
function referenceRows(metrics, { calibration, holdouts, slowed, confirmation }) {
  return Object.entries(metrics).map(([key, metric]) => {
    const values = samples => samples.map(sample => sample.values[key]);
    const controls = values(calibration);
    const limit = limitOf(controls, metric);
    const median = controls.toSorted((a, b) => a - b)[1];
    return { key, provisional: true, calibration: controls, limit, holdouts: values(holdouts),
      confirmation: confirmation?.values[key], slowed: values(slowed),
      firstIncreaseNs: Math.round((limit - median) * 1e6) + 1 };
  });
}

export function qualify(metrics, { calibration, holdouts, slowed, confirmation }) {
  assert.equal(holdouts.length, 2);
  assert.equal(slowed.length, 2);
  const samples = [...calibration, ...holdouts, ...slowed, ...(confirmation ? [confirmation] : [])];
  checkSamples(samples, metrics);
  assert.ok(samples.every(sample => !sample.breaches?.length), 'Reference budget exceeded');
  return Object.fromEntries(Object.entries(metrics).map(([key, definition]) => {
    assert.equal(definition.baseline, null, 'Cannot replace an existing desktop limit');
    const baseline = limitOf(calibration.map(s => s.values[key]), definition);
    const over = sample => sample.values[key] > baseline;
    const warnings = holdouts.filter(over).length;
    assert.ok(warnings < 2 && (!warnings || confirmation) && (!confirmation || !over(confirmation)) &&
      slowed.every(over), 'Inconclusive reference controls for ' + key);
    return [key, { ...definition, baseline, provisional: true }];
  }));
}

export function assess(metrics, base, candidate, repeat, referenceFingerprint) {
  assert.equal(base.length, 3);
  const controls = [...base, ...(repeat ? [repeat.base] : [])];
  const heads = [candidate, ...(repeat ? [repeat.candidate] : [])];
  checkSamples([...controls, ...heads], metrics);
  if (referenceFingerprint !== undefined) {
    assert.equal(candidate.fingerprint, referenceFingerprint, 'Reference behavior mismatch');
  }
  const warnings = [], failures = [], uncertain = [], rows = [];
  const flag = (message, first, second, absolute = false) => {
    if (first || second) warnings.push(message);
    if (!repeat) return;
    if (first && second) failures.push(message);
    else if (second || (first && absolute)) uncertain.push(message);
  };
  for (const [key, metric] of Object.entries(metrics)) {
    const { unit, baseline, lower } = metric;
    assert.ok(Number.isFinite(baseline) && baseline > 0, 'Missing desktop limit for ' + key);
    const series = base.map(sample => sample.values[key]);
    const limit = limitOf(series, metric);
    const worse = (value, bound) => lower ? value < bound : value > bound;
    const row = { key, unit, baseline, provisional: metric.provisional === true, limit, direction: lower ? 'min' : 'max', base: series,
      candidate: heads.map(sample => sample.values[key]), freshBase: repeat?.base.values[key] };
    rows.push(row);
    const baseWarns = series.filter(n => worse(n, baseline)).length;
    flag(key + ' base drift', baseWarns > 0, repeat && (worse(row.freshBase, baseline) || baseWarns > 1));
    flag(key + ' candidate drift', worse(row.candidate[0], baseline), repeat && worse(row.candidate[1], baseline));
    if (repeat && worse(row.freshBase, limit) && row.candidate.some(value => worse(value, limit))) {
      uncertain.push(key + ' fresh control also outside base limit');
    } else {
      flag(key + ' regression vs base', worse(row.candidate[0], limit), repeat && worse(row.candidate[1], limit));
    }
  }
  // Retain the historical screen verdict separately from its ADR 0015 interpretation.
  const advisory = [...failures];
  const budgetMisses = [];
  for (const [name, group] of [['base', controls], ['candidate', heads]]) {
    for (const cohort of new Set(group.flatMap(s => s.investigate ?? []))) {
      const label = name + ' ' + cohort;
      warnings.push(label);
      if (group.filter(s => s.investigate?.includes(cohort)).length > 1) uncertain.push(label);
    }
  }
  for (const budget of new Set([...controls, ...heads].flatMap(sample => sample.breaches ?? []))) {
    const count = group => group.filter(sample => sample.breaches?.includes(budget)).length;
    const misses = { budget, base: count(controls), candidate: count(heads), baseTrials: controls.length, candidateTrials: heads.length };
    budgetMisses.push(misses);
    for (const side of ['base', 'candidate']) {
      flag(side + ' budget: ' + budget, misses[side] > 0, misses[side] > 1, true);
    }
  }
  if (rows.some(row => row.provisional)) uncertain.push('Provisional limits require maintainer approval.');
  const retry = !repeat && warnings.length > 0;
  const verdict = failures.length ? 'FAIL' : retry || uncertain.length ? 'INCONCLUSIVE' : 'PASS';
  return { verdict, rows, warnings, failures, advisory, budgetMisses, uncertain, retry };
}

export async function compareWorkload(metrics, collect, collectBase) {
  const result = { samples: {} };
  const { samples } = result;
  try {
    let fingerprint;
    if (Object.values(metrics).some(m => m.baseline === null)) {
      const reference = { calibration: [], holdouts: [], slowed: [] };
      samples.reference = reference;
      for (const group of Object.keys(reference)) {
        for (let i = 0; i < (group === 'calibration' ? 3 : 2); i++) {
          reference[group].push(await collect('reference', group + '-' + i, group === 'slowed'));
        }
        if (group === 'holdouts' && needsConfirmation(metrics, reference)) {
          reference.confirmation = await collect('reference', 'confirmation');
        }
      }
      result.referenceRows = referenceRows(metrics, reference);
      fingerprint = reference.calibration[0].fingerprint;
    }
    samples.base = [];
    if (collectBase) samples.base = await collectBase();
    else for (let i = 0; i < 3; i++) samples.base.push(await collect('base', 'control-' + i));
    samples.candidate = await collect('head', 'candidate');
    // Preserve the PR and base measurements even if the provisional reference is too noisy.
    if (samples.reference) metrics = qualify(metrics, samples.reference);
    const evaluate = () => assess(metrics, samples.base, samples.candidate, samples.repeat, fingerprint);
    Object.assign(result, evaluate());
    if (result.retry) {
      samples.repeat = { base: await collect('base', 'fresh-control'), candidate: await collect('head', 'repeat') };
      Object.assign(result, evaluate());
    }
    return result;
  } catch (error) {
    return { ...result, verdict: 'INCONCLUSIVE', error: error.message };
  }
}
