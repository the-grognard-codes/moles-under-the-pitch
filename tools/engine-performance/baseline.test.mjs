import assert from 'node:assert/strict';
import test from 'node:test';
import baseline from '../../docs/specs/engine-ubuntu-baseline-results.json' with { type: 'json' };
import { fingerprints, limits } from './baseline.mjs';
import { preview } from './cli.mjs';
import { codes, compareWorkload } from './compare.mjs';
import { replayMetrics, trainingMetrics } from './engine.mjs';
import { recordedPlan } from './plan.mjs';
import { allWorkloads, scopeComparison } from './revisions.mjs';
import { followUpCommands, markdown, verdictOf } from './report.mjs';
import { restoreMetrics, storageMetrics, stockFingerprints } from './storage.mjs';
import { teamMetrics } from './teams.mjs';

const settings = { pairs: 10, rule: { percent: 10, requiredPairs: 9 }, falseAlarmRate: .05,
  delaysMs: { replay: 1, training: 5000, storage: 10, restore: 10 } };
const metrics = { worker: {}, replay: replayMetrics, training: trainingMetrics, teams: teamMetrics,
  storage: storageMetrics, restore: restoreMetrics };
const render = (name, result) => markdown({ plan: { workloads: [name] }, results: { [name]: result } });

test('all native limits, units and directions match the reviewed data', () => {
  const actual = {};
  for (const [name, operations] of Object.entries(limits)) {
    assert.deepEqual(Object.keys(operations).sort(), Object.keys(metrics[name]).sort());
    for (const [key, limit] of Object.entries(operations)) {
      const { unit, lower } = metrics[name][key];
      actual[key] = [name, limit, unit, lower ? 'minimum' : 'maximum'];
    }
  }
  assert.deepEqual(actual, Object.fromEntries(Object.entries(baseline.limits)
    .map(([key, m]) => [key, [m.workload, m.limit, m.unit, m.direction]])));
});

test('the early concession warning uses the worst plus range of six PR #909 runs', () => {
  const runs = Object.values(baseline.earlyConcessionCalibration).flat().sort((a, b) => a - b);
  const record = baseline.limits.earlyFullTimeWorkerP99;
  assert.equal(runs.length, 6);
  assert.equal(record.runs, runs.length);
  assert.equal(record.warningOnly, true);
  const median = (runs[2] + runs[3]) / 2;
  assert.equal(record.median, Math.round(median * 1_000_000) / 1_000_000);
  const worst = runs.at(-1);
  assert.equal(record.worst, worst);
  assert.equal(Math.ceil((worst + (worst - runs[0])) * 10) / 10, limits.storage.earlyFullTimeWorkerP99);
});

test('all seven team limits use the worst plus range of the 30 recalculated runs', () => {
  assert.equal(Object.keys(teamMetrics).length, 7);
  for (const key of Object.keys(teamMetrics)) {
    const runs = Object.values(baseline.teamCalibration[key]).flat();
    assert.equal(runs.length, 30);
    const worst = Math.max(...runs);
    assert.equal(worst, baseline.limits[key].worst);
    assert.equal(Math.ceil((worst + (worst - Math.min(...runs))) * 1000) / 1000, limits.teams[key], key);
  }
});

test('a full comparison requires a slowdown signal for every team operation', async () => {
  for (const key of Object.keys(teamMetrics)) {
    const result = await run('teams', (sample, label, control) => {
      if (control === 'delayed') sample.values[key] /= 2;
    });
    assert.deepEqual(result.slowdown.missed, [key]);
    assert.equal(result.verdict, 'INCONCLUSIVE');
  }
});

// Use the recorded timings with representative counts for the same tail classifications.
function run(name, edit = () => {}, plan = settings) {
  return compareWorkload(name, metrics[name], (side, label, control) => {
    const [group, pair] = label.split('-');
    const sample = { values: {}, counts: {}, fingerprint: fingerprints[name] ?? stockFingerprints[0][name] ?? name };
    // The recalculated runs cover both sides of session one. Simulate the probe's
    // extra call duration for controls, keeping the historical p50 series separate.
    if (name === 'teams') {
      for (const [key, series] of Object.entries(baseline.teamCalibration)) {
        const runs = group === 'candidate' ? series.session1Candidate : series.session1Base;
        sample.values[key] = runs[pair - 1] * (control === 'delayed' ? 2 : 1);
      }
    } else {
      for (const [key, series] of Object.entries(baseline.sessions[0].workloads[name] ?? {})) {
        sample.values[key] = series[group][pair - 1];
        sample.counts[key] = baseline.limits[key].warningOnly ? 10 : 300;
      }
    }
    edit(sample, label, control);
    return sample;
  }, plan);
}

test('session one timings and clean worker evidence pass every workload and the report', async () => {
  const plan = { workloads: Object.keys(metrics), settings };
  const results = {};
  for (const name of plan.workloads) {
    const result = results[name] = await run(name);
    assert.equal(result.verdict, 'PASS', name + ' ' + (result.error ?? result.warnings));
    assert.equal(codes[result.verdict], 0);
    assert.ok(result.controlRows?.every(row => !('limit' in row)) ?? name === 'worker');
  }
  const report = { plan, results };
  assert.equal(verdictOf(report), 'PASS');
  assert.equal(codes[verdictOf(report)], 0);
  assert.equal(verdictOf({ ...report, error: 'revision changed' }), 'INCONCLUSIVE');
  for (const { revision, label } of stockFingerprints) {
    assert.ok(label);
    const harnesses = { storage: { reference: revision }, restore: { reference: revision } };
    const text = markdown({ ...report, plan: { workloads: plan.workloads }, harnesses });
    assert.equal(text.split('Reviewed harness ' + label + ' (`' + revision + '`).').length, 3);
    assert.doesNotMatch(text, /No approved native limits/);
  }
});

test('changes to the full plan cannot pass and preview flags alternatives', async () => {
  const plan = { workloads: ['teams'], settings };
  const read = async () => new Map();
  assert.deepEqual((await preview(plan, read)).gaps, []);
  for (const change of [{ pairs: 9 }, { rule: { percent: 11, requiredPairs: 9 } },
    { rule: { percent: 10, requiredPairs: 8 } }, { falseAlarmRate: .06 },
    { delaysMs: { ...settings.delaysMs, training: 5001 } }]) {
    const other = { ...settings, ...change };
    assert.equal((await run('worker', undefined, other)).verdict, 'INCONCLUSIVE');
    assert.equal(verdictOf({ plan: { ...plan, settings: other }, results: { teams: { verdict: 'PASS' } } }), 'INCONCLUSIVE');
    assert.match((await preview({ ...plan, settings: other }, read)).gaps.join(), /#878/);
  }
});

test('maximum and minimum include equality and identify the sides just outside', async () => {
  for (const [name, key, boundary, beyond] of [['replay', 'elapsed', 11.8, 11.800001], ['training', '1/1/1', 7.3, 7.299999]]) {
    for (const [labels, expected] of [[[], '—'], [['base-10'], 'Base only'], [['candidate-10'], 'Candidate only'],
      [['base-10', 'candidate-10'], 'Base and candidate']]) {
      const result = await run(name, (sample, label, control) => {
        if (!control) sample.values[key] = labels.includes(label) ? beyond : boundary;
      });
      assert.equal(result.verdict, labels.length ? 'INCONCLUSIVE' : 'PASS');
      const text = render(name, result);
      assert.ok(text.includes((name === 'training' ? '≥ ' : '≤ ') + boundary + ' | ' + expected));
      assert.equal(text.includes('investigate base drift'), labels.includes('base-10'));
      if (labels.length) assert.match(text, /separate session with a fresh base/);
    }
  }
});

test('warning-only misses are visible and even extreme control values cannot block PASS', async () => {
  const result = await run('replay', (sample, label, control) => {
    if (control) sample.values.elapsed = 100;
    if (label === 'candidate-1') sample.values.activationP50 = 13;
  });
  assert.equal(result.verdict, 'PASS');
  assert.match(render('replay', result), /activationP50.*12.3.*Candidate only.*warning only/);
});

test('paired signals, missed or interrupted controls and unfinished pairs cannot pass', async () => {
  const signal = await run('replay', (sample, label) => {
    if (label.startsWith('base-') && label !== 'base-10') sample.values.elapsed = 9;
  });
  assert.equal(signal.verdict, 'INCONCLUSIVE');
  assert.match(render('replay', signal), /separate session with a fresh base/);
  const missed = await run('replay', (sample, label, control) => {
    if (control) sample.values.decisionP50 = 1;
  });
  assert.equal(missed.verdict, 'INCONCLUSIVE');
  assert.deepEqual(missed.slowdown.missed, ['decisionP50']);
  for (const last of ['candidate-10', 'delayed-10']) {
    const interrupted = await run('replay', (sample, label) => {
      if (label === last) throw Error('interrupted');
    });
    assert.equal(interrupted.verdict, 'INCONCLUSIVE');
    assert.match(interrupted.error, /interrupted/);
  }
});

test('matching behavior on a different workload cannot use the pinned limits', async () => {
  for (const name of ['teams', 'training', 'replay']) {
    const result = await run(name, sample => { sample.fingerprint = 'different'; });
    assert.equal(result.verdict, 'INCONCLUSIVE');
    assert.match(render(name, result), /fingerprint differs/);
    assert.ok(result.rows.every(row => !('limit' in row)));
  }
});

test('a single worker budget miss requires a repeat and a repeated miss fails', async () => {
  for (const count of [1, 2]) {
    const result = await run('worker', (sample, label) => {
      if (['candidate-1', 'candidate-2'].slice(0, count).includes(label)) sample.breaches = ['deadline'];
    });
    assert.equal(result.verdict, count === 1 ? 'INCONCLUSIVE' : 'FAIL');
    if (count === 1) assert.match(render('worker', result), /separate session with a fresh base/);
  }
});

async function session(options, edit = () => {}) {
  const { check, ...record } = await recordedPlan(undefined, undefined, options);
  const plan = scopeComparison({ pr: 123, profile: 'full', workloads: allWorkloads }, record);
  const results = {};
  for (const name of plan.workloads) {
    results[name] = await compareWorkload(name, metrics[name], (side, label, control) => {
      assert.equal(control, undefined);
      const sample = { fingerprint: fingerprints[name] ?? name, values: {}, counts: {} };
      for (const [key, limit] of Object.entries(limits[name] ?? {})) {
        sample.values[key] = limit;
        sample.counts[key] = 300;
      }
      edit(name, sample, label);
      return sample;
    }, plan.settings, plan.followUp);
  }
  await check();
  return { plan, results, verdict: verdictOf({ plan, results }) };
}

test('short PASS needs all six workloads, three pairs each and no controls', async () => {
  const report = await session({ short: true });
  assert.equal(report.verdict, 'PASS');
  assert.equal(codes[report.verdict], 0);
  assert.deepEqual(Object.keys(report.results), ['worker', 'replay', 'storage', 'restore', 'teams', 'training']);
  for (const result of Object.values(report.results)) {
    assert.equal(result.samples.length, 6);
    assert.deepEqual(result.controls, []);
  }
  const { plan } = report;
  assert.deepEqual(plan.controlOrder, []);
  assert.equal(plan.settings.falseAlarmRate, .2);
  assert.match(markdown(report), /Short comparison.*1 in 5.*Injected slowdowns were not run/);
  assert.match((await preview(plan, async () => new Map())).comparison, /Short comparison.*will not run/);
  assert.equal(verdictOf({ ...report, plan: { ...plan, workloads: ['teams'] } }), 'INCONCLUSIVE');
  const other = { ...plan.settings, rule: { percent: 10, requiredPairs: 2 } };
  assert.equal(verdictOf({ ...report, plan: { ...plan, settings: other } }), 'INCONCLUSIVE');
  assert.equal((await run('worker', undefined, other)).verdict, 'INCONCLUSIVE');
});

test('short findings each print their own runnable command and two slow pairs do not signal', async () => {
  const slow = hits => (name, sample, label) => {
    if (name === 'replay' && label.startsWith('base-') && Number(label.slice(5)) <= hits) sample.values.elapsed = 10;
  };
  assert.equal((await session({ short: true }, slow(2))).verdict, 'PASS');
  const report = await session({ short: true }, (name, sample, label) => {
    slow(3)(name, sample, label);
    if (name === 'teams' && label === 'base-2') sample.values['teams.list.meanOfScenarioMedians'] = 1;
    if (name === 'worker' && label === 'candidate-3') sample.breaches = ['deadline'];
  });
  assert.equal(report.verdict, 'INCONCLUSIVE');
  const affected = ['worker', 'replay', 'teams'];
  const commands = affected.map(name => 'bash tools/engine-performance/launch.sh --pr 123 --follow-up ' + name);
  assert.deepEqual(followUpCommands(report), commands);
  for (const name of affected) assert.equal(report.results[name].verdict, 'INCONCLUSIVE');
  assert.ok(markdown(report).includes(commands.join('\n')));
  const named = { ...report.plan, pr: undefined, base: 'a'.repeat(40), head: 'b'.repeat(40), deadlineCasesRequired: true };
  assert.deepEqual(followUpCommands({ ...report, plan: named }), affected.map(name =>
    `bash tools/engine-performance/launch.sh --base ${named.base} --candidate ${named.head} --follow-up ${name}` +
    (name === 'worker' ? ' --deadlines' : '')));
});

test('short checks retain fingerprints, completion and repeated budget failures', async () => {
  for (const edit of [
    (name, sample) => { if (name === 'teams') sample.fingerprint = 'unreviewed'; },
    (name, sample, label) => { if (name === 'teams' && label === 'candidate-3') throw Error('interrupted'); },
  ]) assert.equal((await session({ short: true }, edit)).verdict, 'INCONCLUSIVE');
  const failed = await session({ short: true }, (name, sample) => {
    if (name === 'worker') sample.breaches = ['deadline'];
  });
  assert.equal(failed.verdict, 'FAIL');
});

test('follow-up uses ten fresh pairs for only the named workload and signals at nine hits', async () => {
  for (const followUp of allWorkloads) {
    const report = await session({ followUp });
    assert.deepEqual(Object.keys(report.results), [followUp]);
    assert.equal(report.verdict, 'PASS');
    assert.equal(report.results[followUp].samples.length, 20);
    assert.deepEqual(report.plan.controlOrder, []);
    const scope = 'Follow-up covers ' + followUp + ' only and cannot clear other workloads.';
    assert.ok(markdown(report).includes(scope));
    assert.match(markdown(report), /Injected slowdowns were not run.*\s+The finding did not repeat/);
    assert.ok((await preview(report.plan, async () => new Map())).comparison.includes(scope));
  }
  for (const hits of [8, 9]) {
    const report = await session({ followUp: 'replay' }, (name, sample, label) => {
      if (label.startsWith('base-') && Number(label.slice(5)) <= hits) sample.values.elapsed = 10;
    });
    assert.equal(report.verdict, hits === 9 ? 'INCONCLUSIVE' : 'PASS');
  }
  await assert.rejects(session({ followUp: 'full' }), /Unknown follow-up/);
  await assert.rejects(session({ short: true, followUp: 'worker' }), /Choose one/);
});
