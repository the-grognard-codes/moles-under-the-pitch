import assert from 'node:assert/strict';
import test from 'node:test';

import { summarizeColdRestores } from './restore-report.mjs';

function fixture(count = 100) {
  const restoreAttempts = Array.from({ length: count }, (_, index) => {
    const match = index % 2 + 1;
    const revision = (index + 1) * 12;
    const half = index < 50 ? 1 : 2;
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

test('qualifies 100 cold loads across both halves and keeps queue wait separate', () => {
  const { workload, timings } = fixture();
  const result = summarizeColdRestores(workload, timings, true);
  assert.equal(result.complete, true);
  assert.equal(result.qualified, 100);
  assert.deepEqual(result.byHalf.map(({ native, worker, queue }) => [native.count, native.p99, worker.p99, queue.p99]),
    [[50, 10, 20, 1], [50, 20, 40, 2]]);
  assert.equal(result.pooled.p99, 20);
});

test('a budget miss remains complete evidence', () => {
  const { workload, timings } = fixture();
  for (const timing of timings.slice(50)) Object.assign(timing, { recoveryRestoreMs: 75, handlingMs: 100 });
  const result = summarizeColdRestores(workload, timings, true);
  assert.equal(result.complete, true);
  assert.equal(result.byHalf[1].restoreBudget, 'miss');
});

test('invalid, duplicate, warm and failed loads cannot fill the sample minimum', () => {
  const { workload, timings } = fixture(109);
  const attempts = workload.restoreAttempts;
  attempts.push({ ...attempts[0] });
  timings.push({ ...timings[1] });
  attempts[2].revision++;
  attempts[3].active = false;
  attempts[4].evicted = false;
  attempts[5].outcome = 'rejected';
  attempts[6].outcome = 'timeout';
  attempts[7].outcome = 'transportFailure';
  attempts[8].reconstructed = false;
  timings[8].recoveryRestoreMs = 0;
  timings[9].operation = 'concede';
  const result = summarizeColdRestores(workload, timings, true);
  assert.equal(result.complete, false);
  assert.equal(result.qualified, 99);
  assert.equal(result.invalid, 7);
  assert.equal(result.warm, 1);
  assert.equal(result.rejected, 1);
  assert.equal(result.timeout, 1);
  assert.equal(result.transportFailure, 1);
});

test('requires both halves, marker 14, and a successful workload exit', () => {
  const { workload, timings } = fixture();
  assert.equal(summarizeColdRestores(workload, timings, false).complete, false);
  assert.equal(summarizeColdRestores({ ...workload, schemaMarker: 13 }, timings, true).complete, false);
  for (const attempt of workload.restoreAttempts) Object.assign(attempt, { half: 1, restoredHalf: 1 });
  assert.equal(summarizeColdRestores(workload, timings, true).complete, false);
});
