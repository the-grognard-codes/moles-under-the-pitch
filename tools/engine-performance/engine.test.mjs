import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';
import test from 'node:test';
import { captureReplay, replaySamples, trainingSample } from './engine.mjs';
import { workerEvidence } from './worker.mjs';

test('archived replay must cover the pinned phase counts and restored checkpoint', async () => {
  const archive = JSON.parse(await readFile(new URL('../../docs/specs/engine-recorded-replay-results.json', import.meta.url)));
  const replay = { ...archive.match, ...archive.batches[0] };
  const samples = replaySamples(replay, replay.trials.length);
  assert.equal(samples[0].values.stepP50, 1.8307);
  assert.equal(samples[0].values.elapsed, 17.9687222);
  replay.trials[0].phases.step.samples--;
  assert.throws(() => replaySamples(replay, replay.trials.length), /phase count/);
});

test('a replay capture requests and returns exactly one trial', async () => {
  const archive = JSON.parse(await readFile(new URL('../../docs/specs/engine-recorded-replay-results.json', import.meta.url)));
  const replay = { ...archive.match, ...archive.batches[0] };
  const capture = trials => captureReplay({ dir: 'trial', run: async (file, args) => {
    assert.deepEqual(args.slice(-2), ['0', '1']);
    return JSON.stringify({ ...replay, trials });
  } });
  assert.deepEqual(await capture([replay.trials[0]]), replaySamples(replay, replay.trials.length)[0]);
  await assert.rejects(capture(replay.trials), assert.AssertionError);
});

test('training rates require all three configurations and both exact decision hashes', () => {
  const summaries = [[1, 1, 1], [1, 2, 50], [2, 1, 50]].map(([workers, matchesPerJvm, recycle]) => ({
    config: { workers, matchesPerJvm, recycle, engineCommit: 'build', sourceDirty: false,
      investigation: { trace: false, jvmArguments: [] }, maxDecisions: 4000, timeoutMs: 180000, budgetSeconds: 120,
      heapMiB: 768, trajectories: 'off', recklessness: 'off' },
    durationMs: 15000, completed: 2,
    records: [
      { decisions: 601, rosters: ['Human', 'Orc'], decisionHash: '621e8e8f1d5fe51102952e733b9497d9e843580ddcff6e0cc60356f6e8b23944' },
      { decisions: 710, rosters: ['Orc', 'Human'], decisionHash: '8cfc64f9b505059bb408d7382ce3ee201a3fd2b8db9d2e6dc83acb7b56ad03d5' },
    ].map((job, i) => ({ ...job, id: 'match-' + i, seed: 42, engineCommit: 'build', sourceDirty: false,
      coaches: ['gobbo', 'gobbo'], completed: true, score: [0, 0], result: 'draw', turns: [8, 8],
      casualties: [1, 0], parameterHashes: ['a', 'a'] })),
  }));
  assert.equal(trainingSample(summaries, 'build').values['2/1/50'], 8);
  assert.throws(() => trainingSample(summaries.slice(1), 'build'), /Incomplete/);
  summaries[2].records[1].decisionHash = 'broken';
  assert.throws(() => trainingSample(summaries, 'build'), /Decision sequence/);
});

test('worker evidence rejects missing deadline coverage, skips and invalid resident p99', () => {
  const suites = ['BrowserEngineQueueTest', 'BrowserMatchTransportTest', 'JdbcDeadlineSocketTest',
    'JdbcRequestDeadlineTest', 'CompactResidentAdmissionTest', 'FirebaseOwnedTransportCandidateTest'];
  const xml = name => '<testsuite tests="1" errors="0" skipped="0" failures="0"><testcase name="' + name + '"/></testsuite>';
  const reports = Object.fromEntries(suites.map(suite => [suite, xml('case')]));
  reports.FirebaseOwnedTransportCandidateTest = xml('stalledCredentialRefreshReleasesTheActualWorkerForQueuedRequestExpiryAndDisconnect');
  assert.equal(workerEvidence(reports, false).hasDeadlines, false);
  assert.throws(() => workerEvidence(reports, true), /Missing required/);
  reports.BrowserEngineQueueTest = xml('nestedStalledAcquisitionClosesTheSocketAndReleasesTheWorkerToTheNextMatch');
  reports.JdbcDeadlineSocketTest = xml('expiryAfterNativeApplyDiscardsTheCandidateAndAllowsOneDurableRetry');
  reports.CompactResidentAdmissionTest = xml('healthyResidentLoadsOnOneWorkerStayWithinTheExecutionBudget');
  assert.throws(() => workerEvidence(reports, false), /Missing resident/);
  reports.CompactResidentAdmissionTest = reports.CompactResidentAdmissionTest.replace('</testsuite>',
    '<system-out>RESIDENT_LOAD samples=200 p99Nanos=101000000 maxNanos=300000000</system-out></testsuite>');
  const result = workerEvidence(reports, true);
  assert.equal(result.breaches.length, 1);
  assert.equal(result.investigate.length, 1);
  reports.BrowserEngineQueueTest = reports.BrowserEngineQueueTest.replace('skipped="0"', 'skipped="1"');
  assert.throws(() => workerEvidence(reports, true), /skipped/);
});
