import assert from 'node:assert/strict';
import { approvedPlan, fingerprints, isShort, limits } from './baseline.mjs';
import { targets } from './delay.mjs';
import { runOrder, validatePlan } from './plan.mjs';

export const codes = { PASS: 0, FAIL: 1, INCONCLUSIVE: 2 };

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

function rowsFor(metrics, samples, { percent, requiredPairs }) {
  return Object.entries(metrics).map(([key, metric]) => {
    const base = [], candidate = [], changes = [], tailCounts = [];
    const percentile = /p(\d+)$/i.exec(key)?.[1];
    for (const [i, sample] of samples.entries()) {
      const value = sample.values[key];
      if (percentile) {
        const n = metric.count ?? sample.counts?.[key];
        assert.ok(Number.isSafeInteger(n) && n > 0, 'Missing sample count for ' + key);
        // Number of observations at or beyond the nearest-rank percentile.
        tailCounts.push(n - Math.ceil(n * Number(percentile) / 100) + 1);
      }
      if (i % 2 === 0) base.push(value);
      else {
        candidate.push(value);
        const control = base.at(-1);
        changes.push((metric.lower ? control - value : value - control) * 100 / control);
      }
    }
    // Decimal timings such as 1.0 to 1.1 can land a few binary ticks above 10%.
    const tolerance = 4 * Number.EPSILON * Math.max(100, percent);
    const hits = changes.filter(change => change - percent > tolerance).length;
    const warningOnly = tailCounts.some(n => n <= 2);
    return { key, unit: metric.unit, lower: !!metric.lower, base, candidate, changes, hits, tailCounts, warningOnly,
      signal: hits >= requiredPairs && !warningOnly };
  });
}

export function assess(metrics, samples, settings, name) {
  validatePlan(settings);
  assert.equal(samples.length, 2 * settings.pairs, 'Incomplete comparison');
  checkSamples(samples, metrics);
  const rows = rowsFor(metrics, samples, settings.rule);
  const warnings = [], failures = [], budgetMisses = [];
  const matches = !Object.hasOwn(fingerprints, name) || fingerprints[name] === samples[0].fingerprint;
  if (!matches) warnings.push('Workload fingerprint differs from #878. Native limits do not apply');
  const approved = approvedPlan(settings);
  if (!approved) warnings.push('The recorded plan is unapproved and cannot pass');
  let outside = false;
  for (const row of rows) {
    if (matches && Object.hasOwn(limits[name] ?? {}, row.key)) {
      row.limit = limits[name][row.key];
      const misses = value => row.lower ? value < row.limit : value > row.limit;
      row.outside = { base: row.base.filter(misses).length, candidate: row.candidate.filter(misses).length };
      if (row.outside.base || row.outside.candidate) {
        if (!row.warningOnly) outside = true;
        if (row.outside.base) warnings.push(row.key + ': investigate base drift before blaming the change');
      }
    }
    if (row.warningOnly) warnings.push(row.key + ' has only one or two tail observations. Warning only');
    else if (row.hits) warnings.push(row.key + ' exceeded the paired threshold in ' + row.hits + ' pairs');
  }
  const groups = { base: samples.filter((_, i) => i % 2 === 0), candidate: samples.filter((_, i) => i % 2 !== 0) };
  for (const [name, group] of Object.entries(groups)) {
    for (const cohort of new Set(group.flatMap(s => s.investigate ?? []))) warnings.push(name + ' ' + cohort);
  }
  for (const budget of new Set(samples.flatMap(sample => sample.breaches ?? []))) {
    const count = group => group.filter(sample => sample.breaches?.includes(budget)).length;
    const misses = { budget, base: count(groups.base), candidate: count(groups.candidate),
      baseTrials: groups.base.length, candidateTrials: groups.candidate.length };
    budgetMisses.push(misses);
    for (const side of ['base', 'candidate']) {
      if (misses[side]) warnings.push(side + ' budget: ' + budget);
      if (misses[side] > 1) failures.push(side + ' budget: ' + budget);
    }
  }
  const repeat = outside || rows.some(row => row.signal) || budgetMisses.length > 0;
  if (repeat && !failures.length) warnings.push('Repeat in a separate session with a fresh base');
  const covered = name === 'worker' ? !rows.length :
    rows.length === Object.keys(limits[name] ?? {}).length && rows.every(row => row.limit !== undefined);
  const eligible = approved && matches && covered && !repeat;
  return { verdict: failures.length ? 'FAIL' : 'INCONCLUSIVE', eligible, repeat, rows, warnings, failures, budgetMisses };
}

export async function compareWorkload(name, metrics, collect, settings, followUp) {
  const result = { verdict: 'INCONCLUSIVE', samples: [], controls: [] };
  try {
    validatePlan(settings);
    for (const label of runOrder(settings)) {
      const sample = await collect(label.startsWith('base') ? 'base' : 'head', label);
      result.samples.push({ ...sample, label });
    }
    // Keep the verdict inconclusive until all required controls have finished.
    const { eligible, ...assessment } = assess(metrics, result.samples, settings, name);
    Object.assign(result, assessment);
    if (name === 'worker' || isShort(settings) || followUp === name) {
      if (eligible) result.verdict = 'PASS';
      return result;
    }
    if (!Object.hasOwn(targets, name)) {
      result.warnings.push('No injected slowdown available for ' + name);
      return result;
    }
    // Separate positive controls on the unchanged base. Their artificial
    // latency must never count as a real budget miss or a candidate sample.
    for (const label of runOrder(settings, true)) {
      const sample = await collect('base', label, label.startsWith('delayed') ? 'delayed' : 'control');
      result.controls.push({ ...sample, label });
    }
    checkSamples([...result.samples, ...result.controls], metrics);
    result.controlRows = rowsFor(metrics, result.controls, settings.rule);
    const missed = targets[name].filter(key => !result.controlRows.some(row => row.key === key && row.signal));
    result.slowdown = { detected: !missed.length, missed, delayMs: settings.delaysMs[name] ?? 'one call duration' };
    if (missed.length) result.warnings.push('Injected slowdown missed for ' + missed.join(', '));
    else if (eligible) result.verdict = 'PASS';
  } catch (error) {
    result.error = result.rows ? 'Injected slowdown unavailable: ' + error.message : error.message;
  }
  return result;
}
