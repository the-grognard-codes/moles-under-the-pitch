import test from 'node:test';
import assert from 'node:assert/strict';
import { checkContainer, histogram, parseTimings, withCleanup } from './collect.mjs';
import { markdown, preflight, summarize } from './report.mjs';

test('failed census records its stage without masking the original workload failure', async () => {
  const metadata = {};
  const original = Error('Browser workload failed');
  await assert.rejects(withCleanup(metadata, async () => { throw original; }, {
    census: () => { throw Error('private census detail'); },
  }), error => error === original);
  assert.deepEqual(metadata.cleanupFailures, ['census']);
});

test('teardown and password failures still attempt the other password and reporting', async () => {
  const metadata = {}, attempted = [];
  const teardown = Error('compose down failed');
  await assert.rejects(withCleanup(metadata, async () => {}, {
    teardown: () => { throw teardown; },
    dbPassword: () => { attempted.push('db'); throw Error('file locked'); },
    rootPassword: () => attempted.push('root'),
    report: () => attempted.push('report'),
  }), error => error === teardown);
  assert.deepEqual(attempted, ['db', 'root', 'report']);
  assert.deepEqual(metadata.cleanupFailures, ['teardown', 'dbPassword']);
});

function fixture(n = 100) {
  const meta = { mode: 'sustained', minutes: 15, healthy: true, preflight: true, exited: true,
    schemaMarker: 14, format: 4, restarts: 0, oom: false, dumpBytes: 42 };
  const events = [], timings = [], records = [];
  const event = (event, fields, t = 100) => events.push({ event, wall: new Date(t).toISOString(), ...fields });
  event('browser-build', { clientRecoveryTracking: true }, -1);
  event('window-start', {}, 0);
  event('abandonment', { confirmed: true, purpose: 'measured-abandonment', code: 'MATCH_ABANDONED' });
  for (const match of [1, 2]) {
    const matchId = 'private-' + match;
    for (const recipient of ['home','away','spectator-1','spectator-2','spectator-3']) {
      event('authenticated', { recipient });
      event('diagnostics', { recipient, code: 'ACCEPTED' });
      for (let revision = 1; revision <= 120; revision++)
        event('applied', { recipient, matchId, revision, format4Delivery: true });
      event('verified', { recipient, matchId, revision: 2 });
    }
    for (let revision = 0; revision <= 120; revision++) {
      const keyframe = revision % 32 === 0;
      records.push({ matchId, revision, keyframe: Number(keyframe) });
      const half = revision <= 60 ? 1 : 2;
      const base = { serverStartUtcMs: 10, serverEndUtcMs: 99, half, matchId, revision,
        requestType: 'setup', code: 'ACCEPTED', queueWaitMs: 1, handlingMs: 87 };
      timings.push({ ...base, operation: 'action', durableRevision: revision, keyframe, duplicate: false,
        checkpointMs: 71, snapshotBytes: 100, coachDeliveries: 2, spectatorDeliveries: 3,
        projectionDeliveryMs: 3, fullTime: revision === 120, tailRecords: 32, tailBytes: 65536 });
      if (revision === 0 || revision === 120 || (match === 1 ? revision > 50 : revision <= 60)
        || events.filter(e => e.event === 'restoreAttempt').length >= n) continue;
      const requestId = 'soak-restore-' + match + '-' + revision;
      event('restoreAttempt', { requestId, match, matchId, expectedRevision: revision,
        revision, durableRevision: revision, half, restoredHalf: half, outcome: 'accepted', active: true, evicted: true });
      timings.push({ ...base, requestId, operation: 'load', recoveryRestoreMs: 23, nativeRestores: 1 });
    }
  }
  event('window-end', { completed: true }, 900000);
  return [meta, events, timings, records, { rows: Array(50).fill('class'), started: 911000, lastCompletionOrRestore: 900000 }];
}

test('collector requires healthy dedicated containers, 50 ranked classes and intact timing lines', () => {
  const container = { Config: { Labels: { 'com.docker.compose.project': 'one', 'com.docker.compose.service': 'server' } },
    State: { Health: { Status: 'healthy' } }, Image: 'image' };
  assert.equal(checkContainer(container, 'one', 'server'), 'image');
  assert.throws(() => checkContainer(container, 'other', 'server'));
  const lines = Array.from({ length: 60 }, (_, i) => ' ' + (i+1) + ': 42 500 SomeClass');
  assert.deepEqual(histogram(lines.join('\n')), lines.slice(0,50));
  assert.throws(() => histogram('missing'));
  assert.throws(() => parseTimings('FFB_BROWSER_TIMING {'));
});

test('complete evidence keeps budget misses, insufficient groups and private details separate', () => {
  const args = fixture();
  assert.ok(preflight(args[1], args[2]));
  assert.equal(preflight(args[1].filter(e => e.event !== 'diagnostics'), args[2]), false);
  const result = summarize(...args);
  assert.equal(result.complete, true);
  assert.equal(result.restores.qualified, 100);
  assert.equal(result.clientRecoveries, 0);
  assert.equal(result.metrics[0].status, 'miss');
  assert.equal(result.metrics.at(-1).status, 'insufficient');
  assert.equal(result.cadence, 'pass');
  assert.doesNotMatch(markdown(result, args[0]), /private-|soak-restore/);
});

test('99, duplicate timing, wrong match, warm and missing eviction cannot qualify', () => {
  assert.equal(summarize(...fixture(99)).complete, false);
  for (const mutate of [
    (a,t,all) => all.push(t), (a,t) => { t.matchId = 'other'; },
    (a,t) => { t.nativeRestores = 0; t.recoveryRestoreMs = 0; },
    a => { a.evicted = false; }, a => { a.durableRevision++; },
  ]) {
    const args = fixture();
    mutate(args[1].find(e => e.event === 'restoreAttempt'), args[2].find(t => t.operation === 'load'), args[2]);
    assert.equal(summarize(...args).complete, false);
  }
});

test('one lost delivery or a truncated record export invalidates the run', () => {
  const args = fixture();
  args[1].splice(args[1].findIndex(e => e.event === 'applied' && e.revision === 99), 1);
  args[3].pop();
  const result = summarize(...args);
  assert.equal(result.complete, false);
  assert.equal(result.missingDelivery, 1);
  assert.equal(result.checks.telemetry, false);
  assert.equal(result.cadence, 'insufficient');
});

test('reports client recovery and harness reloads separately without qualifying delayed delivery', () => {
  const args = fixture();
  const rows = args[1];
  const events = [['client-recovered', 20], ['harness-reload', 21], ['harness-reload-restored', 21], ['harness-reload', 22]];
  for (const [event, revision] of events)
    rows.push({ event, revision, matchId: 'private-1', recipient: 'away', wall: new Date(200).toISOString() });
  rows.push({ event: 'client-recovered', wall: new Date(900001).toISOString() });

  const result = summarize(...args);
  assert.equal(result.clientRecoveries, 1);
  assert.equal(result.reloads, 2);
  assert.equal(result.reloadsRestored, 1);
  assert.equal(result.missingDelivery, 2);
  assert.equal(result.missingApplication, 0);
  assert.match(markdown(result, args[0]), /Client recoveries 1\. Harness reloads 2, restored delivery 1\./);
});

test('historical evidence still reports harness reloads and marks client recovery untracked', () => {
  const args = fixture();
  args[1].shift();
  for (const event of ['delivery-timeout', 'reconnected'])
    args[1].push({ event, revision: 21, matchId: 'private-1', recipient: 'away', wall: new Date(200).toISOString() });

  const result = summarize(...args);
  assert.equal(result.clientRecoveries, null);
  assert.equal(result.missingDelivery, 1);
  assert.match(markdown(result, args[0]), /Client recoveries untracked\. Harness reloads 1, restored delivery 1\./);
});

test('partial runs expose missing delivery, early abandonment, bad cadence, oversized tail and failures', () => {
  const args = fixture();
  args[1] = args[1].filter(e => e.recipient !== 'spectator-3' || e.matchId === 'private-1');
  args[1].find(e => e.event === 'abandonment').wall = new Date(-1).toISOString();
  args[1].push({ event: 'rate-limited', wall: new Date(80).toISOString() });
  args[2][1].tailBytes++;
  args[2].push({ serverStartUtcMs: 10, serverEndUtcMs: 2500, code: 'FAILURE', handlingMs: 2490 });
  args[3][32].keyframe = 0;
  const result = summarize(...args);
  assert.equal(result.complete, false);
  assert.equal(result.checks.abandonment, false);
  assert.equal(result.matches, 1);
  assert.equal(result.unattributed, 1);
  assert.equal(result.cadence, 'miss');
  assert.equal(result.breaches, 1);
  assert.equal(result.limits[2].status, 'miss');
});
