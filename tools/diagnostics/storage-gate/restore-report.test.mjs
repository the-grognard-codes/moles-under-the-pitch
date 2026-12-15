import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import { mkdtempSync, readFileSync, rmSync, rmdirSync, symlinkSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { fileURLToPath } from 'node:url';
import test from 'node:test';

import { summarizeColdRestores } from './restore-report.mjs';

function fixture(count = 200) {
  const restoreAttempts = Array.from({ length: count }, (_, index) => {
    const match = index % 2 + 1;
    const revision = (index + 1) * 12;
    const half = index < 100 ? 1 : 2;
    return {
      requestId: `soak-restore-${match}-${revision}`, match, half, expectedRevision: revision,
      active: true, evicted: true, reconstructed: true, outcome: 'accepted', revision, restoredHalf: half,
    };
  });
  const timings = restoreAttempts.map(({ requestId, half }) => ({
    requestId, requestType: 'setup', operation: 'load', recoveryRestoreMs: half * 10,
    handlingMs: half * 20, queueWaitMs: half,
  }));
  return { workload: { schemaMarker: 14, completed: true, finishedMatches: [1, 2], restoreAttempts }, timings };
}

test('qualifies 100 cold loads per half and keeps queue wait separate', () => {
  const { workload, timings } = fixture();
  const result = summarizeColdRestores(workload, timings, true);
  assert.equal(result.complete, true);
  assert.equal(result.qualified, 200);
  assert.deepEqual(result.byHalf.map(({ native, worker, queue }) => [native.count, native.p99, native.max, worker.max, queue.max]),
    [[100, 10, 10, 20, 1], [100, 20, 20, 40, 2]]);
  assert.equal(result.pooled.p99, 20);
});

test('each half uses its own p99 even when the p90 and pooled p99 pass', () => {
  const { workload, timings } = fixture();
  for (const timing of timings.slice(0, 100)) Object.assign(timing, { recoveryRestoreMs: 60, handlingMs: 85 });
  for (const timing of timings.slice(-2)) Object.assign(timing, { recoveryRestoreMs: 61, handlingMs: 90 });
  const result = summarizeColdRestores(workload, timings, true);
  assert.equal(result.complete, true);
  assert.equal(result.byHalf[0].restoreBudget, 'pass');
  assert.equal(result.pooled.p99, 60);
  assert.equal(result.byHalf[1].native.p90, 20);
  assert.equal(result.byHalf[1].native.p99, 61);
  assert.equal(result.byHalf[1].restoreBudget, 'miss');
});

test('invalid, duplicate, warm and failed loads cannot fill the sample minimum', () => {
  const { workload, timings } = fixture(209);
  const attempts = workload.restoreAttempts;
  attempts.push({ ...attempts[0] });
  timings.push({ ...timings[1] });
  attempts[2].revision++;
  attempts[3].active = false;
  attempts[4].evicted = false;
  Object.assign(attempts[5], { outcome: 'rejected', code: 'RATE_LIMITED' });
  attempts[6].outcome = 'timeout';
  attempts[7].outcome = 'transportFailure';
  attempts[8].reconstructed = false;
  timings[8].recoveryRestoreMs = 0;
  timings[9].operation = 'concede';
  const result = summarizeColdRestores(workload, timings, true);
  assert.equal(result.complete, false);
  assert.equal(result.qualified, 199);
  assert.equal(result.invalid, 7);
  assert.equal(result.warm, 1);
  assert.equal(result.rejected, 1);
  assert.deepEqual(result.rejectionCodes, { RATE_LIMITED: 1 });
  assert.equal(result.timeout, 1);
  assert.equal(result.transportFailure, 1);
});

test('requires both halves, marker 14, and a successful workload exit', () => {
  const { workload, timings } = fixture();
  assert.equal(summarizeColdRestores(workload, timings, false).complete, false);
  assert.equal(summarizeColdRestores({ ...workload, schemaMarker: 13 }, timings, true).complete, false);
  for (const attempt of workload.restoreAttempts) Object.assign(attempt, { half: 1, restoredHalf: 1 });
  const result = summarizeColdRestores(workload, timings, true);
  assert.equal(result.complete, false);
  assert.equal(result.byHalf[1].restoreBudget, 'insufficient');
});

test('requires enough samples in each half to evaluate its p99', () => {
  const { workload, timings } = fixture();
  for (const attempt of workload.restoreAttempts.slice(0, 101)) Object.assign(attempt, { half: 1, restoredHalf: 1 });
  const sparse = summarizeColdRestores(workload, timings, true);
  assert.equal(sparse.qualified, 200);
  assert.equal(sparse.complete, false);
  assert.equal(sparse.byHalf[1].restoreBudget, 'insufficient');
  Object.assign(workload.restoreAttempts[100], { half: 2, restoredHalf: 2 });
  const sufficient = summarizeColdRestores(workload, timings, true);
  assert.equal(sufficient.complete, true);
  assert.equal(sufficient.byHalf[1].restoreBudget, 'pass');
});

test('accepted loads need a correlated timing with nonzero reconstruction', () => {
  const { workload, timings } = fixture();
  timings.shift();
  timings[0].recoveryRestoreMs = 0;
  const result = summarizeColdRestores(workload, timings, true);
  assert.equal(result.qualified, 198);
  assert.equal(result.invalid, 2);
  assert.equal(result.warm, 0);
});

test('writes incomplete reports for malformed input when invoked through a directory link', t => {
  const directory = mkdtempSync(join(tmpdir(), 'ffb-restore-report-'));
  const link = join(directory, 'cli');
  t.after(() => {
    for (const name of ['cli', 'revision', 'java.exit', 'run.log', 'workload.json', 'summary.md', 'restore-summary.json']) {
      rmSync(join(directory, name), { force: true });
    }
    rmdirSync(directory);
  });
  symlinkSync(fileURLToPath(new URL('.', import.meta.url)), link, 'junction');
  const write = (name, value) => writeFileSync(join(directory, name), value);
  write('revision', 'fixture');
  write('java.exit', '0');
  write('run.log', 'FFB_BROWSER_TIMING {"requestId":');
  write('workload.json', '{"restoreAttempts":');
  const run = () => spawnSync(process.execPath, [join(link, 'restore-report.mjs'), directory], { encoding: 'utf8' });
  const readReport = () => JSON.parse(readFileSync(join(directory, 'restore-summary.json'), 'utf8'));
  let processResult = run();
  assert.equal(processResult.status, 1, processResult.stderr);
  assert.match(processResult.stdout, /Incomplete evidence/);
  let report = readReport();
  assert.match(report.evidenceProblems[0], /workload.json/);
  assert.equal(report.malformedTimingLines, 1);

  const { workload, timings } = fixture();
  write('workload.json', JSON.stringify(workload));
  write('run.log', timings.map(row => 'FFB_BROWSER_TIMING ' + JSON.stringify(row)).join('\n') + '\nFFB_BROWSER_TIMING [');
  processResult = run();
  assert.equal(processResult.status, 1, processResult.stderr);
  report = readReport();
  assert.equal(report.qualified, 200);
  assert.equal(report.malformedTimingLines, 1);
  assert.equal(report.complete, false);
});
