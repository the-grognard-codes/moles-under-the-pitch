import assert from 'node:assert/strict';
import { test } from 'node:test';

import { readTeamMeasurement, teamMetrics } from './teams.mjs';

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

test('reports the nearest-rank median in milliseconds and fingerprints only behavior', () => {
  const base = readTeamMeasurement(stdout(measurement()));
  const perturbed = readTeamMeasurement(stdout(measurement(true)), true);
  assert.deepEqual(Object.keys(base.values), Object.keys(teamMetrics));
  assert.ok(Object.values(base.values).every(value => value === 0.12));
  assert.ok(Object.values(perturbed.values).every(value => value === 0.24));
  assert.equal(base.fingerprint, perturbed.fingerprint);
  const changed = measurement();
  changed.observations[0].joinedBytes = '{"changed":true}';
  assert.notEqual(readTeamMeasurement(stdout(changed)).fingerprint, base.fingerprint);
});

test('rejects absent output, incomplete samples and a mismatched slowdown', () => {
  assert.throws(() => readTeamMeasurement('JVM diagnostics\n'), /one team probe result/u);
  const missing = measurement();
  missing.nanos.edit.pop();
  assert.throws(() => readTeamMeasurement(stdout(missing)), /Invalid samples for team edit/u);
  const missingBehavior = measurement();
  delete missingBehavior.observations[2].preparationBytes;
  assert.throws(() => readTeamMeasurement(stdout(missingBehavior)), /Missing preparationBytes/u);
  assert.throws(() => readTeamMeasurement(stdout(measurement()), true), /Unexpected team probe delay/u);
});
