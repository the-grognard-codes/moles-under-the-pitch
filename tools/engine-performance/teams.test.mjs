import assert from 'node:assert/strict';
import { mkdir, mkdtemp, readFile, rm, writeFile } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { basename, dirname, join } from 'node:path';
import { test } from 'node:test';

import { fingerprints } from './baseline.mjs';
import { captureTeams, checkedTeamSample, prepareTeamProbes, readTeamMeasurement, teamMetrics } from './teams.mjs';

const operations = ['list', 'load', 'edit', 'validate', 'catalog', 'prepare', 'join'];
const observations = [0, 1, 2, 3].map(scenario => ({
  scenario, list: { code: 'OK' }, load: { code: 'OK' }, edit: { code: 'OK' }, savedBytes: '{}',
  validation: { valid: scenario < 2 }, catalog: { rosterId: 'human' },
  preparation: { code: 'ACCEPTED' }, preparationBytes: '{}', join: { code: 'ACCEPTED' }, joinedBytes: '{}',
}));

const measurement = (slowdown = false) => ({
  warmup: 800,
  slowdown,
  observations: structuredClone(observations),
  nanos: Object.fromEntries(operations.map(name => [name, Array.from({ length: 240 }, (_, i) => (slowdown ? 2 : 1) * (240 - i) * 1e3)])),
});

const stdout = result => `JVM diagnostics\r\nTEAM_PROBE ${JSON.stringify(result)}\r\n`;

test('reports the mean of four even-count scenario medians in milliseconds and fingerprints only behavior', () => {
  const base = readTeamMeasurement(stdout(measurement()));
  const perturbed = readTeamMeasurement(stdout(measurement(true)), true);
  assert.deepEqual(Object.keys(base.values), Object.keys(teamMetrics));
  assert.ok(Object.values(base.values).every(value => value === 0.1205));
  assert.ok(Object.values(perturbed.values).every(value => value === 0.241));
  assert.equal(base.fingerprint, perturbed.fingerprint);
});

function catalogTiming(samples) {
  const input = measurement();
  input.nanos.catalog = samples;
  return readTeamMeasurement(stdout(input)).values['teams.catalog.meanOfScenarioMedians'];
}

test('one fast-scenario outlier leaves the catalog stable while slower Orc calls raise it', () => {
  const samples = Array.from({ length: 240 }, (_, i) => i % 2 ? 950000 : 12000);
  assert.equal(catalogTiming(samples), 0.481);
  samples[0] = 2000000;
  assert.equal(catalogTiming(samples), 0.481);
  assert.equal(catalogTiming(samples.map((n, i) => i % 2 ? n * 2 : n)), 0.956);
});

test('scenario order distinguishes identical sets of raw timings', () => {
  // All 60 slow calls in one scenario, then 15 slow calls in each.
  const samples = Array.from({ length: 240 }, (_, i) => i % 4 === 0 ? 900000 : 100000);
  assert.equal(catalogTiming(samples), 0.3);
  assert.equal(catalogTiming(samples.sort((a, b) => a - b)), 0.1);
});

test('team fingerprints ignore object field order at every depth without changing the evidence', () => {
  const base = measurement();
  const head = measurement();
  for (const field of ['preparation', 'join']) {
    base.observations[0][field] = { version: 2, code: 'ACCEPTED', document: { players: [{ id: 'p1', slot: 1 }] } };
    head.observations[0][field] = { code: 'ACCEPTED', document: { players: [{ slot: 1, id: 'p1' }] }, version: 2 };
  }
  const candidate = readTeamMeasurement(stdout(head));
  assert.equal(candidate.fingerprint, readTeamMeasurement(stdout(base)).fingerprint);
  assert.equal(JSON.stringify(candidate.result.observations), JSON.stringify(head.observations));
});

test('team fingerprints detect changed values, array order and exact stored document strings', () => {
  const base = measurement();
  base.observations[0].join.document = { players: ['p1', 'p2'] };
  const fingerprint = readTeamMeasurement(stdout(base)).fingerprint;
  const changed = structuredClone(base);
  changed.observations[0].join.code = 'REJECTED';
  assert.notEqual(readTeamMeasurement(stdout(changed)).fingerprint, fingerprint);
  const reordered = structuredClone(base);
  reordered.observations[0].join.document.players.reverse();
  assert.notEqual(readTeamMeasurement(stdout(reordered)).fingerprint, fingerprint);
  for (const field of ['savedBytes', 'preparationBytes', 'joinedBytes']) {
    const rewritten = structuredClone(base);
    rewritten.observations[0][field] = '{ }';
    assert.notEqual(readTeamMeasurement(stdout(rewritten)).fingerprint, fingerprint, field);
  }
});

test('only the exact configured preparation corpus can compare with the original exhibition workload', () => {
  const configured = { fingerprint: 'e252f4aa3cc0927eef334774136529f6c99e916a532ad33f7d4fb3f656452002', values: {} };
  const original = { fingerprint: fingerprints.teams, values: {} };
  assert.deepEqual(checkedTeamSample(true, configured), { ...original, sourceFingerprint: configured.fingerprint });
  assert.deepEqual(checkedTeamSample(false, original), original);
  assert.throws(() => checkedTeamSample(true, original), /Unexpected match configuration/u);
  assert.throws(() => checkedTeamSample(false, configured), /Unexpected match configuration/u);
  assert.throws(() => checkedTeamSample(true, { fingerprint: 'changed' }), /Unexpected match configuration/u);
});

test('rejects absent output, incomplete samples and a mismatched slowdown', () => {
  assert.throws(() => readTeamMeasurement('JVM diagnostics\n'), /one team probe result/u);
  const missing = measurement();
  missing.nanos.edit.pop();
  assert.throws(() => readTeamMeasurement(stdout(missing)), /Invalid samples for team edit/u);
  const extra = measurement();
  extra.nanos.edit.push(1);
  assert.throws(() => readTeamMeasurement(stdout(extra)), /Invalid samples for team edit/u);
  const missingBehavior = measurement();
  delete missingBehavior.observations[2].preparationBytes;
  assert.throws(() => readTeamMeasurement(stdout(missingBehavior)), /Missing preparationBytes/u);
  assert.throws(() => readTeamMeasurement(stdout(measurement()), true), /Unexpected team probe delay/u);
});

test('team probes compile for every revision before any timed trial and reuse the matching classes', async t => {
  const root = await mkdtemp(join(tmpdir(), 'team-build-'));
  t.after(() => rm(root, { recursive: true, force: true }));
  const calls = [], checkouts = {};
  for (const side of ['reference', 'base', 'head']) {
    const cwd = join(root, side);
    const dir = join(cwd, 'build');
    await mkdir(join(cwd, 'ffb-server/target'), { recursive: true });
    await mkdir(dir);
    await writeFile(join(cwd, 'ffb-server/target/comparison-dependencies.txt'), 'dependencies');
    const run = async (command, args, { log }) => {
      calls.push([side, basename(command, '.exe')]);
      assert.ok(args[args.indexOf('-cp') + 1].includes(join(dirname(log), 'team-classes')));
      return stdout(measurement());
    };
    checkouts[side] = { cwd, dir, run };
  }
  await prepareTeamProbes(checkouts);
  const dir = join(root, 'trial');
  const buildDir = checkouts.head.dir;
  await writeFile(join(buildDir, 'team-classes', 'probe.class'), 'head');
  await mkdir(dir);
  await captureTeams({ ...checkouts.head, dir, buildDir });
  assert.equal(await readFile(join(dir, 'team-classes', 'probe.class'), 'utf8'), 'head');
  assert.deepEqual(calls, [['reference', 'javac'], ['base', 'javac'], ['head', 'javac'], ['head', 'java']]);

  const standalone = join(root, 'standalone');
  await mkdir(standalone);
  await captureTeams({ ...checkouts.base, dir: standalone });
  assert.deepEqual(calls.slice(4), [['base', 'javac'], ['base', 'java']]);
});
