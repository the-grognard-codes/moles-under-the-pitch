import assert from 'node:assert/strict';
import { execFile } from 'node:child_process';
import { copyFile, mkdir, mkdtemp, readFile, rm, writeFile } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { promisify } from 'node:util';
import test from 'node:test';

import { captureRestore, captureStorage, restoreMetrics, stockFingerprints, storageFiles, storageFingerprint, storageMetrics } from './storage.mjs';

const revision = 'c'.repeat(40);
const gate = 'tools/diagnostics/storage-gate';
const repo = fileURLToPath(new URL('../..', import.meta.url));
const invoke = promisify(execFile);
const environment = { databaseVersion: '11.8.9-MariaDB-ubu2404', javaVersion: '21.0.11+10-LTS', maxHeapBytes: 805306368 };

test('the trusted controller and both analyzers still match the pinned workloads', async () => {
  for (const mode of ['storage', 'restore']) {
    const current = await storageFingerprint(repo, mode);
    assert.ok(stockFingerprints.some(pin => pin[mode] === current), 'Unreviewed ' + current);
    const fixture = storageFiles(mode, repo).find(path => /\/(MatchTurnFixture|SetupSessionMovementTest)\.java$/.test(path));
    assert.ok(fixture, 'The match seed fixture must be pinned');
  }
});

async function reporter(mode, directory) {
  const report = mode === 'storage' ? 'report.mjs' : 'restore-report.mjs';
  try {
    return { ...await invoke(process.execPath, [join(repo, gate, report), directory]), exit: 0 };
  } catch (error) {
    if (error.code === 1 && error.stdout && !error.stderr) return { stdout: error.stdout, exit: 1 };
    throw error;
  }
}

async function fixture(t, mode, { data, rows, browser, raw = {} }) {
  const cwd = await mkdtemp(join(tmpdir(), 'engine-storage-'));
  t.after(() => rm(cwd, { recursive: true, force: true }));
  const paths = storageFiles(mode, repo);
  for (const path of paths) {
    await mkdir(dirname(join(cwd, path)), { recursive: true });
    await copyFile(join(repo, path), join(cwd, path));
  }
  // Keep both directories under the same temporary parent so fs.cp can verify
  // their ancestry without needing access outside the test directory.
  const dir = join(cwd, '.tools', 'trial');
  await mkdir(dir, { recursive: true });
  let calls = 0;
  const run = async (command, args, options) => {
    assert.equal(options.cwd, cwd);
    assert.equal(dirname(options.log), dir);
    if (command === 'git') {
      assert.deepEqual(args, ['rev-parse', 'HEAD']);
      return revision + '\n';
    }
    if (command === 'node') return (await reporter(mode, args[1])).stdout;
    assert.equal(command, 'bash');
    assert.deepEqual(args.slice(3), [gate + '/run.sh', ...(mode === 'restore' ? ['--restore-samples'] : [])]);
    assert.equal(++calls, 1);
    const output = join(cwd, '.tools', 'storage-gate-sample12');
    await mkdir(output, { recursive: true });
    const files = {
      'checkout-status': '',
      revision: revision + '\n',
      'java.exit': '0\n',
      'gc.log': '[0.011s][info][gc] Using G1\n[0.1s][info][gc] GC(0) Pause 90M->48M(768M) 4ms\n',
      'workload.json': JSON.stringify({ ...environment, ...data }),
      'run.log': rows.map(row => 'FFB_BROWSER_TIMING ' + JSON.stringify(row)).join('\n') + '\n',
      ...(browser ? {
        'browser.exit': '0\n', 'browser.json': JSON.stringify(browser), 'playback.json': '{}', 'repair.json': '{}',
      } : {}),
      ...raw,
    };
    await Promise.all(Object.entries(files).map(([name, contents]) => writeFile(join(output, name), contents)));
    const report = await reporter(mode, output);
    return 'Storage gate evidence: ' + output + '\n' + report.stdout + '\nStock gate exit: ' + report.exit + '\n';
  };
  return { cwd, dir, run };
}

function storageData(last = 800) {
  const rows = [];
  function timing(requestId, fields = {}) {
    rows.push({
      requestId, checkpointMs: 10, recoveryRestoreMs: 12, handlingMs: 25, liveDeliveryMs: 1,
      coachOfferMs: 9, sessionApplyMs: 10, computerNotificationMs: 0, queueWaitMs: 0.1, ...fields,
    });
  }
  const snapshots = [];
  for (let prior = 0; prior < last; prior++) {
    const stage = prior < 430 ? 'early' : 'late';
    if (prior % 32 === 0) {
      snapshots.push({ stage, bytes: 80_000 });
      timing(stage + '-restore-' + prior);
    }
    if (prior >= 100 && prior % 32 === 4) {
      for (const kind of ['snapshot', 'baseline', 'repair', 'log']) timing(stage + '-' + kind + '-' + prior);
    }
    timing(stage + '-move-' + (prior + 1), prior === last - 1 ? { coachOfferMs: 200 } : {});
    if (prior % 16 === 0 || prior === last - 1) timing('other-' + (prior + 1));
  }
  timing('early-terminal-0');
  for (const stage of ['early', 'late']) {
    for (let sample = 1; sample < 100; sample++) {
      timing(stage + '-terminal-' + sample, { coachOfferMs: 200 });
      timing('other-' + stage + '-terminal-' + sample);
    }
  }
  return {
    rows,
    browser: { chromium: '151.0.7922.34', revision: last, repaired: true },
    data: {
      completed: true, longCompleted: true, fiveRecipientRevisions: last, repairedDeliveries: 0,
      spectatorChanges: 3, spectatorChangeFrames: [last, last, last], rows: last + 1,
      spectatorProviderReadsDuringPlay: 0, playableSlotReleased: true, bothCoachesRead: true,
      before: { residentSessions: 32, residentLimit: 32, snapshotLimitBytes: 64 * 1024 ** 2 },
      tails: [{ residents: 32, records: 20, bytes: 20_000 }], overflowCode: 'ACTIVATION_LIMIT',
      durableLimitsVerified: true, cadenceErrors: 0, maxRecord: 20_000, maxKeyframe: 10_000, boundedPages: 10,
      retainsOversizedRecord: false, snapshots, retainedHeapBytes: 1048576, availableProcessors: 16,
    },
  };
}

function restoreData(countPerMatchHalf = 50) {
  const rows = [], restoreAttempts = [];
  for (const match of [1, 2]) {
    for (const half of [1, 2]) {
      for (let index = 1; index <= countPerMatchHalf; index++) {
        const expectedRevision = (index + countPerMatchHalf * (half - 1)) * 6;
        const requestId = 'soak-restore-' + match + '-' + expectedRevision;
        restoreAttempts.push({
          requestId, match, half, expectedRevision, revision: expectedRevision, restoredHalf: half,
          evicted: true, active: true, reconstructed: true, outcome: 'accepted',
        });
        rows.push({
          requestId, requestType: 'setup', operation: 'load', recoveryRestoreMs: half * 10, handlingMs: 30, queueWaitMs: .1,
        });
      }
    }
  }
  return { rows, data: {
    schemaMarker: 14, completed: true, restoreAttempts, finishedMatches: [1, 2],
    configuration: {
      plannedMatches: 2, concurrentMatches: 1, restoreIntervalRevisions: 6,
      startedAtUtc: '2026-12-21T00:00:00Z', endedAtUtc: '2026-12-21T00:02:00Z',
    },
  } };
}

test('storage uses nearest ranks on stock cohorts without making game length part of the fingerprint', async t => {
  const short = storageData(801), long = storageData(850);
  const actions = short.rows.filter(row => /^(early|late)-move-/.test(row.requestId)).slice(0, -1);
  for (const row of actions.slice(400)) row.coachOfferMs = 10;
  const shortRun = await fixture(t, 'storage', short);
  const baselineFingerprint = await storageFingerprint(shortRun.cwd, 'storage');
  const a = await captureStorage(shortRun);
  const b = await captureStorage(await fixture(t, 'storage', long));
  assert.equal(a.values.liveOfferP50, 9); // the 400th of 800 nonterminal actions
  assert.deepEqual(Object.keys(a.counts).sort(), Object.keys(storageMetrics).sort());
  assert.equal(a.counts.earlyFullTimeWorkerP99, 100);
  assert.equal(a.counts.earlyKeyframeWriteP99, 13);
  assert.equal(a.fingerprint, baselineFingerprint);
  assert.equal(a.fingerprint, b.fingerprint);
  assert.deepEqual(Object.keys(a.values).sort(), Object.keys(storageMetrics).sort());
  assert.deepEqual(a.breaches, []);
  assert.equal((await readFile(join(a.evidence, 'revision'), 'utf8')).trim(), revision);
});

test('stock HOLD retains an independent early keyframe p99 breach even when the p90 screen passes', async t => {
  const input = storageData();
  input.rows.find(row => row.requestId === 'early-move-32').handlingMs = 101;
  const result = await captureStorage(await fixture(t, 'storage', input));
  assert.equal(result.values.earlyKeyframeWorkerP90, 25);
  assert.deepEqual(result.breaches, ['early keyframe worker p99 ≤ 100 ms']);
});

test('stock worker investigation retains outlier count and maximum even when p99 passes', async t => {
  const input = storageData();
  for (const [revision, handlingMs] of [[1, 250], [2, 255], [3, 280]]) {
    input.rows.find(row => row.requestId === 'early-move-' + revision).handlingMs = handlingMs;
  }
  const result = await captureStorage(await fixture(t, 'storage', input));
  assert.equal(result.values.earlyOrdinaryWorkerP99, 25);
  assert.deepEqual(result.breaches, []);
  assert.deepEqual(result.investigate, ['early ordinary worker above 250 ms']);
  assert.deepEqual(result.workerOutliers['early ordinary worker'], { count: 2, maxMs: 280 });
  assert.deepEqual(result.workerOutliers['early keyframe worker'], { count: 0, maxMs: null });
});

test('evidence from a different revision or a missing terminal repetition is invalid', async t => {
  const dirty = storageData();
  dirty.raw = { revision: 'd'.repeat(40) + '\n' };
  const wrong = await fixture(t, 'storage', dirty);
  await assert.rejects(captureStorage(wrong), /different revision or dirty checkout/);
  assert.equal((await readFile(join(wrong.dir, 'stock', 'revision'), 'utf8')).trim(), 'd'.repeat(40));

  const missing = storageData();
  missing.rows = missing.rows.filter(row => row.requestId !== 'late-terminal-1');
  await assert.rejects(captureStorage(await fixture(t, 'storage', missing)), /missing or unexpected requests in late-terminal/);
});

test('cold restore checks each half and its native and whole-worker budgets separately', async t => {
  const input = restoreData();
  for (const row of input.rows.filter((_, index) => input.data.restoreAttempts[index].half === 2).slice(0, 2)) {
    row.recoveryRestoreMs = 61;
    row.handlingMs = 101;
  }
  const result = await captureRestore(await fixture(t, 'restore', input));
  assert.deepEqual(Object.keys(result.values).sort(), Object.keys(restoreMetrics).sort());
  assert.deepEqual(Object.keys(result.counts).sort(), Object.keys(restoreMetrics).sort());
  assert.equal(result.counts.earlyNativeRestoreP99, 100);
  assert.equal(result.values.earlyNativeRestoreP99, 10);
  assert.equal(result.values.lateNativeRestoreP99, 61);
  assert.equal(result.values.lateColdWorkerP90, 30);
  assert.deepEqual(result.breaches, ['late native restore p99 ≤ 60 ms', 'late cold restore whole worker p99 ≤ 100 ms']);
});

test('cold restore rejects insufficient halves and unqualified attempts even when enough other attempts qualify', async t => {
  const short = restoreData(49);
  await assert.rejects(captureRestore(await fixture(t, 'restore', short)), /stock run failed/);
  const invalid = restoreData(51);
  invalid.data.restoreAttempts[0].evicted = false;
  await assert.rejects(captureRestore(await fixture(t, 'restore', invalid)), /unqualified attempts/);
});

test('cold restore worker investigation uses the raw requests in each half', async t => {
  const input = restoreData();
  input.rows[0].handlingMs = 250;
  const lateRequest = input.data.restoreAttempts.findIndex(attempt => attempt.half === 2);
  input.rows[lateRequest].handlingMs = 260;
  const result = await captureRestore(await fixture(t, 'restore', input));
  assert.deepEqual(result.breaches, []);
  assert.deepEqual(result.investigate, ['late cold restore whole worker above 250 ms']);
  assert.deepEqual(result.workerOutliers['early cold restore whole worker'], { count: 0, maxMs: null });
  assert.deepEqual(result.workerOutliers['late cold restore whole worker'], { count: 1, maxMs: 260 });
});
