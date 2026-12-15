import test from 'node:test';
import assert from 'node:assert/strict';
import { appendFileSync, mkdtempSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { checkContainer, histogram, parseTimings, readTimings, withCleanup } from './collect.mjs';
import { markdown, preflight, preflightLoad, summarize } from './report.mjs';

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

function fixture(n = 200) {
  const restoresPerMatchHalf = Math.ceil(n / 4);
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
        liveDeliveryMs: 3, projectionDeliveryMs: 31, coachOfferMs: 15, publicationMs: 29, fullTime: revision === 120, tailRecords: 32, tailBytes: 65536 });
      if (revision === 0 || revision === 120 || (revision - 1) % 60 >= restoresPerMatchHalf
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

test('a live timing read waits for a complete line and final reads reject damaged JSON', t => {
  const dir = mkdtempSync(join(tmpdir(), 'soak-capture-'));
  t.after(() => rmSync(dir, { recursive: true }));
  const log = join(dir, 'server.log');
  writeFileSync(log, 'FFB_BROWSER_TIMING {"n":1}\nFFB_BROWSER_TIMING {"n":');
  assert.deepEqual(readTimings(dir, { live: true }), [{ n: 1 }]);
  assert.throws(() => readTimings(dir));
  appendFileSync(log, '2}\n');
  assert.deepEqual(readTimings(dir), [{ n: 1 }, { n: 2 }]);
});

test('lost server timings fail coverage even when enough cold samples remain', () => {
  const args = fixture(204);
  const [, events, timings] = args;
  for (const matchId of ['private-1', 'private-2'])
    events.push({ event: 'completed', matchId, wall: new Date(500).toISOString() });
  for (const operation of ['action', 'load'])
    timings.splice(timings.findIndex(t => t.operation === operation && t.revision === (operation === 'load' ? 1 : 120)), 1);
  const result = summarize(...args);
  assert.equal(result.restores.qualified, 203);
  assert.deepEqual(result.restores.byHalf.map(h => h.native.count), [101, 102]);
  assert.equal(result.restores.invalid, 0);
  assert.equal(result.missingLoads, 1);
  assert.equal(result.missingRevisions, 1);
  assert.equal(result.missingFinishes, 1);
  assert.equal(result.checks.telemetry, false);
  assert.equal(result.complete, false);
  assert.match(markdown(result, args[0]), /browser 2, server-confirmed 1/);
  assert.doesNotMatch(markdown(result, args[0]), /private-|soak-restore/);
});

test('complete evidence keeps budget misses, insufficient groups and private details separate', () => {
  const args = fixture();
  assert.ok(preflight(args[1], args[2]));
  assert.equal(preflight(args[1].filter(e => e.event !== 'diagnostics'), args[2]), false);
  const result = summarize(...args);
  assert.equal(result.complete, true);
  assert.equal(result.restores.qualified, 200);
  assert.equal(result.clientRecoveries, 0);
  assert.equal(result.metrics[0].status, 'miss');
  assert.equal(result.metrics.at(-1).status, 'insufficient');
  assert.equal(result.cadence, 'pass');
  assert.doesNotMatch(markdown(result, args[0]), /private-|soak-restore/);
});

test('only liveDeliveryMs determines the five-recipient p99 verdict', () => {
  const args = fixture();
  for (const t of args[2].filter(t => t.operation === 'action')) {
    t.liveDeliveryMs = t.half === 1 ? 5 : 6;
    if (t.half === 2) t.projectionDeliveryMs = 1;
  }
  const result = summarize(...args);
  assert.deepEqual(result.metrics.filter(m => m.name === 'Five deliveries').map(m => [m.p99, m.status]),
    [[5, 'pass'], [6, 'miss']]);
  for (const name of ['Coach offer', 'Publication', 'Broad projection and delivery'])
    assert.equal(result.metrics.find(m => m.name === name).status, 'observed');
});

test('a missing live timer invalidates its half even with enough other deliveries', () => {
  const args = fixture();
  delete args[2].find(t => t.operation === 'action' && t.revision === 1).liveDeliveryMs;
  const result = summarize(...args);
  assert.equal(result.missingLiveTimers, 1);
  assert.equal(result.checks.telemetry, false);
  assert.deepEqual(result.metrics.filter(m => m.name === 'Five deliveries').map(m => m.status),
    ['insufficient', 'pass']);
});

test('smoke can finish with insufficient per-half restore evidence', () => {
  const args = fixture(199);
  args[0].mode = 'smoke';
  const result = summarize(...args);
  assert.equal(result.complete, true);
  assert.deepEqual(result.metrics.filter(m => m.name === 'Native restore').map(m => [m.percentile, m.budget, m.status]),
    [['p99', 60, 'pass'], ['p99', 60, 'insufficient']]);
});

test('a competing preview cannot qualify the warm load, but a fresh cold attempt can', () => {
  const [, events, timings] = fixture(1);
  const attempt = events.find(e => e.event === 'restoreAttempt');
  const load = timings.find(t => t.operation === 'load');
  const retry = { ...attempt, requestId: 'retry' };
  const cold = { ...load, requestId: retry.requestId };
  timings.push({ ...load, requestId: 'preview', requestType: 'movementPreview', operation: 'read' });
  Object.assign(load, { nativeRestores: 0, recoveryRestoreMs: 0 });
  assert.equal(preflightLoad(attempt, timings), 'warm');
  assert.equal(preflight(events, timings), false);
  assert.equal(preflightLoad(retry, timings), 'missing');
  for (const patch of [{ half: 2 }, { revision: 99 }, { matchId: 'other' }, { nativeRestores: 0 },
    { recoveryRestoreMs: 0 }, { requestType: 'movementPreview' }, { code: 'REJECTED' }])
    assert.equal(preflightLoad(retry, [{ ...cold, ...patch }]), 'invalid');
  assert.equal(preflightLoad(retry, [cold, cold]), 'invalid');
  assert.equal(preflightLoad({ ...attempt, evicted: false }, timings), 'invalid');
  events.push(retry);
  timings.push(cold);
  assert.equal(preflightLoad(attempt, timings), 'warm');
  assert.equal(preflightLoad(retry, timings), 'cold');
  assert.equal(preflight(events, timings), true);
});

test('99 in one half, duplicate timing, wrong match, warm and missing eviction cannot qualify', () => {
  assert.equal(summarize(...fixture(199)).complete, false);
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
