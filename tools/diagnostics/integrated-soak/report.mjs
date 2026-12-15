import { readFileSync, statSync, writeFileSync } from 'node:fs';
import { join } from 'node:path';
import { measurementStatistics as stats } from '../history-analysis.mjs';
import { restoreBudgetMs, summarizeColdRestores } from '../storage-gate/restore-report.mjs';
import { readTimings, readEvents } from './collect.mjs';

const roles = ['home', 'away', 'spectator-1', 'spectator-2', 'spectator-3'];
const positive = value => Number.isFinite(value) && value > 0;
const count = (rows, event) => rows.filter(row => row.event === event).length;
const delivered = row => row.coachDeliveries === 2 && row.spectatorDeliveries === 3;
const decision = row => row.code === 'ACCEPTED' && row.duplicate === false && row.durableRevision === row.revision && row.revision > 0
  && positive(row.checkpointMs) && row.operation !== 'load';
const abandoned = row => row.event === 'abandonment' && row.confirmed === true && row.code === 'MATCH_ABANDONED';

function coverage(events) {
  const matches = new Map();
  for (const row of events) {
    if (!row.matchId || !Number.isInteger(row.revision) || !roles.includes(row.recipient)) continue;
    if (!matches.has(row.matchId)) matches.set(row.matchId, new Map());
    const match = matches.get(row.matchId);
    if (!match.has(row.recipient)) match.set(row.recipient, { revisions: new Set(), verified: new Set() });
    const role = match.get(row.recipient);
    if (row.event === 'applied' && row.format4Delivery) role.revisions.add(row.revision);
    if (row.event === 'verified') role.verified.add(row.revision);
  }
  return new Map([...matches].map(([id, match]) => [id, [...match.values()].filter(role =>
    role.revisions.size >= 2 && [...role.verified].some(rev => role.revisions.has(rev))).length]));
}

export function preflightLoad(attempt, timings) {
  const { requestId, matchId, expectedRevision, half } = attempt;
  if (!requestId || !attempt.evicted || !attempt.active || attempt.outcome !== 'accepted'
    || attempt.durableRevision !== expectedRevision || attempt.revision !== expectedRevision
    || attempt.restoredHalf !== half || ![1, 2].includes(half)) return 'invalid';
  const loads = timings.filter(t => t.requestId === requestId);
  if (!loads.length) return 'missing';
  const [load] = loads;
  if (loads.length !== 1 || load.matchId !== matchId || load.revision !== expectedRevision || load.half !== half
    || load.requestType !== 'setup' || load.operation !== 'load' || load.code !== 'ACCEPTED') return 'invalid';
  if (load.nativeRestores === 0 && load.recoveryRestoreMs === 0) return 'warm';
  return load.nativeRestores === 1 && positive(load.recoveryRestoreMs) ? 'cold' : 'invalid';
}

export function preflight(events, timings) {
  const verified = coverage(events);
  const ready = roles.every(recipient => events.some(e => e.event === 'authenticated' && e.recipient === recipient)
    && events.some(e => e.event === 'diagnostics' && e.recipient === recipient && e.code === 'ACCEPTED'));
  return ready && events.some(abandoned) && !count(events, 'drift')
    && events.some(e => e.event === 'restoreAttempt' && preflightLoad(e, timings) === 'cold'
      && verified.get(e.matchId) === 5
      && timings.some(row => row.matchId === e.matchId && decision(row) && delivered(row) && positive(row.liveDeliveryMs) && positive(row.snapshotBytes)
        && row.tailRecords >= 0 && row.tailBytes >= 0));
}

function verdict(n, pass, minimum = 1) {
  return n < minimum ? 'insufficient' : pass ? 'pass' : 'miss';
}

export function summarize(meta, events, timings, records, census) {
  const start = Date.parse(events.find(e => e.event === 'window-start')?.wall);
  const closing = events.findLast(e => e.event === 'window-end');
  const end = Date.parse(closing?.wall);
  const within = t => t >= start && t <= (Number.isFinite(end) ? end : Infinity);
  const rows = events.filter(e => within(Date.parse(e.wall)));
  const observed = timings.filter(t => within(t.serverStartUtcMs) && within(t.serverEndUtcMs));
  const recipients = coverage(rows);
  const matches = new Set([...recipients].filter(([, n]) => n === 5).map(([id]) => id));
  const active = observed.filter(t => matches.has(t.matchId));
  const decisions = active.filter(decision);
  const revisionKey = t => t.matchId + ':' + t.revision;
  const timedRevisions = new Set(decisions.map(revisionKey));
  const missingRevisions = new Set(rows.filter(e => e.event === 'applied' && e.revision > 0
    && matches.has(e.matchId) && !timedRevisions.has(revisionKey(e))).map(revisionKey));
  const deliveries = new Map();
  for (const event of rows) {
    if (event.event !== 'applied' || !event.format4Delivery || !roles.includes(event.recipient)) continue;
    const key = revisionKey(event);
    if (!deliveries.has(key)) deliveries.set(key, new Set());
    deliveries.get(key).add(event.recipient);
  }
  const reloads = rows.filter(e => e.event === 'harness-reload' || e.event === 'delivery-timeout');
  const reloadsRestored = rows.filter(e => e.event === 'harness-reload-restored' || e.event === 'reconnected').length;
  const clientRecoveryTracking = events.find(e => e.event === 'browser-build')?.clientRecoveryTracking === true;
  const clientRecoveries = clientRecoveryTracking ? count(rows, 'client-recovered') : null;
  const timeouts = new Set(reloads.map(revisionKey));
  const applied = t => deliveries.get(revisionKey(t))?.size === roles.length;
  const confirmed = t => delivered(t) && applied(t) && !timeouts.has(revisionKey(t));
  const missingDelivery = decisions.filter(t => !t.fullTime && !confirmed(t)).length;
  const missingApplication = decisions.filter(t => !t.fullTime && !applied(t)).length;
  const attempts = rows.filter(e => e.event === 'restoreAttempt');
  const byRequest = new Map(observed.map(t => [t.requestId, t]));
  const positions = new Map(), identities = new Map();
  for (const a of attempts) {
    const position = a.matchId + ':' + a.expectedRevision;
    positions.set(position, (positions.get(position) ?? 0) + 1);
    if (!identities.has(a.matchId)) identities.set(a.matchId, new Set());
    identities.get(a.matchId).add(a.match);
  }
  const warmReconnects = observed.filter(t => t.operation === 'load' && t.code === 'ACCEPTED'
    && t.nativeRestores === 0 && t.recoveryRestoreMs === 0 && !t.requestId.startsWith('soak-')).length;
  const finishedMatches = [...new Set(decisions.filter(t => t.fullTime).map(t => t.matchId))];
  const browserFinished = new Set(rows.filter(e => e.event === 'completed').map(e => e.matchId));
  const missingFinishes = [...browserFinished].filter(id => !finishedMatches.includes(id)).length;
  const missingLoad = a => a.outcome === 'accepted' && !!a.requestId && !byRequest.has(a.requestId);
  const missingLoads = attempts.filter(missingLoad).length;
  const restores = summarizeColdRestores({ schemaMarker: meta.schemaMarker, completed: meta.exited,
    finishedMatches, restoreAttempts: attempts.filter(a => !missingLoad(a)).map(a => {
      const timing = byRequest.get(a.requestId);
      if (a.outcome !== 'accepted') return a;
      if (positions.get(a.matchId + ':' + a.expectedRevision) !== 1 || identities.get(a.matchId).size !== 1
        || !matches.has(a.matchId) || timing?.matchId !== a.matchId || timing.code !== 'ACCEPTED'
        || timing.revision !== a.expectedRevision || timing.half !== a.half || a.durableRevision !== a.expectedRevision
        || ![0, 1].includes(timing.nativeRestores)) return { ...a, outcome: 'invalid' };
      return { ...a, reconstructed: timing.nativeRestores === 1 };
    }) }, observed, meta.exited);
  const metrics = [];
  let missingLiveTimers = 0;
  function metric(half, name, samples, field, budget, complete = true) {
    const data = stats(samples.map(t => t[field]).filter(v => Number.isFinite(v) && v >= 0));
    metrics.push({ half, name, ...data, budget, percentile: 'p99', status: budget == null ? 'observed'
      : complete ? verdict(data.count, data.p99 <= budget, 100) : 'insufficient' });
  }
  for (const half of [1, 2]) {
    const moves = decisions.filter(t => t.half === half && !t.fullTime);
    metric(half, 'Durable decision', moves, 'checkpointMs', 60);
    metric(half, 'Healthy worker', active.filter(t => t.half === half && t.code === 'ACCEPTED'), 'handlingMs', 100);
    metric(half, 'Decision worker', moves, 'handlingMs', 100);
    metric(half, 'Decision queue', moves, 'queueWaitMs');
    const confirmedMoves = moves.filter(confirmed);
    const timed = confirmedMoves.filter(t => positive(t.liveDeliveryMs));
    missingLiveTimers += confirmedMoves.length - timed.length;
    metric(half, 'Five deliveries', timed, 'liveDeliveryMs', 5, timed.length === confirmedMoves.length);
    metric(half, 'Coach offer', confirmedMoves, 'coachOfferMs');
    metric(half, 'Publication', confirmedMoves, 'publicationMs');
    metric(half, 'Broad projection and delivery', confirmedMoves, 'projectionDeliveryMs');
    for (const key of [true, false]) metric(half, key ? 'Keyframe worker' : 'Ordinary worker',
      moves.filter(t => t.keyframe === key), 'handlingMs', 100);
    const group = restores.byHalf[half - 1];
    for (const [name, field, budget, percentile, status] of [
      ['Native restore', 'native', restoreBudgetMs, 'p99', group.restoreBudget],
      ['Load worker', 'worker', 100, 'p99', verdict(group.worker.count, group.worker.p99 <= 100, 100)],
      ['Load queue', 'queue', null, null, 'observed']])
      metrics.push({ half, name, ...group[field], budget, percentile, status });
  }
  for (const half of [1, 2]) {
    const finished = decisions.filter(t => t.half === half && t.fullTime);
    if (half === 2 || finished.length) metric(half, 'Full time', finished, 'handlingMs', 100);
  }
  const ratios = [];
  for (const id of matches) {
    const [early, late] = [1, 2].map(h => Math.max(0, ...decisions.filter(t => t.matchId === id
      && t.half === h && !t.fullTime && positive(t.snapshotBytes)).map(t => t.snapshotBytes)));
    if (early && late) ratios.push(late / early);
  }
  const selected = records.filter(r => matches.has(r.matchId));
  const seen = new Map();
  const violations = selected.filter(r => {
    const last = seen.get(r.matchId);
    seen.set(r.matchId, r.revision);
    return !Number.isSafeInteger(r.revision) || r.revision !== (last ?? -1) + 1 ||
      r.keyframe !== Number(r.revision % 32 === 0);
  }).length;
  const limits = [];
  function limit(name, samples, cap) {
    const max = samples.length ? Math.max(...samples) : null;
    limits.push({ name, count: samples.length, max, cap, status: verdict(samples.length, max <= cap) });
  }
  limit('Late / early snapshot', ratios, 1.25);
  for (const [field, cap] of [['tailRecords', 32], ['tailBytes', 65536]])
    limit(field, decisions.map(t => t[field]).filter(v => Number.isSafeInteger(v) && v >= 0), cap);
  const missingRecords = decisions.filter(t => (seen.get(t.matchId) ?? -1) < t.revision).length;
  const cadence = violations ? 'miss' : missingRecords ? 'insufficient' : verdict(selected.filter(r => r.revision >= 32).length, true);
  const probes = new Set(rows.filter(abandoned).map(e => e.matchId));
  const expected = e => probes.has(e.matchId) && e.code === 'MATCH_ABANDONED';
  const failures = rows.filter(e => ['failure', 'rate-limited'].includes(e.event) && !expected(e));
  const rates = failures.filter(e => e.event === 'rate-limited');
  const unattributed = rates.filter(e => !e.requestId || !e.requestType ||
    (['diagnostics', 'setup'].includes(e.requestType) && !e.operation)).length;
  const failed = observed.filter(t => t.code && !['ACCEPTED', 'OK'].includes(t.code) && !expected(t)
    && !(t.requestType === 'computer' && ['READY', 'UNAVAILABLE'].includes(t.code)));
  limit('Failed worker ms', failed.map(t => t.handlingMs).filter(positive), 2000);
  const breaches = failed.filter(t => t.handlingMs > 2000).length;
  const counts = Object.fromEntries(['gap', 'disconnect', 'drift', 'rate-limited', 'failure', 'hit-and-run', 'page-crash', 'driver-error'].map(k => [k, count(rows, k)]));
  counts.failure = failures.length - rates.length;
  const throttles = {};
  for (const e of rates) {
    // Render only known protocol names. Request IDs and arbitrary labels stay local.
    const type = ['currentMatches', 'setup', 'watch', 'matchTranscript', 'matchRecordPage', 'diagnostics',
      'routePreview', 'movementPreview', 'movementRange', 'browse', 'catalog', 'preparedMatch'].includes(e.requestType)
      ? e.requestType : 'other';
    const op = ['load', 'action', 'place', 'confirm', 'choice', 'movement', 'route', 'probe',
      'configure', 'activate', 'create', 'join'].includes(e.operation) ? '/' + e.operation : '';
    throttles[type + op] = (throttles[type + op] ?? 0) + 1;
  }
  const stalePreviews = failures.filter(e => e.code === 'STALE_REVISION'
    && ['movementPreview', 'movementRange', 'routePreview'].includes(e.requestType)).length;
  const quarantines = failures.filter(e => e.code === 'MATCH_QUARANTINED').length;
  const checks = {
    telemetry: decisions.length > 0 && !missingRecords && !missingLoads && !missingRevisions.size && !missingFinishes
      && !missingLiveTimers
      && decisions.every(t => positive(t.snapshotBytes)
      && Number.isInteger(t.tailRecords) && t.tailRecords >= 0 && Number.isInteger(t.tailBytes) && t.tailBytes >= 0),
    stack: meta.preflight === true && meta.schemaMarker === 14 && meta.format === 4 && meta.healthy === true
      && meta.restarts === 0 && meta.oom === false && !quarantines,
    window: meta.exited === true && closing?.completed === true && meta.minutes >= 15
      && count(events, 'window-start') === 1 && count(events, 'window-end') === 1 && end - start >= meta.minutes * 60000,
    recipients: matches.size > 0 && decisions.some(confirmed) && !missingApplication && !counts.drift && !counts['page-crash']
      && rows.filter(e => e.event === 'started' && e.purpose === 'gameplay').every(e => matches.has(e.matchId)),
    abandonment: rows.some(e => abandoned(e) && e.purpose === 'measured-abandonment'), attribution: !unattributed,
    heap: census?.rows?.length === 50 && census.started >= end && census.started - census.lastCompletionOrRestore >= 10000 && positive(meta.dumpBytes),
    restores: meta.mode === 'sustained' ? restores.complete : meta.mode === 'smoke' && restores.byHalf.every(h => h.native.count > 0),
  };
  return { complete: Object.values(checks).every(Boolean), checks, start, end, metrics, limits, restores,
    browserFinished: browserFinished.size, missingFinishes, missingLoads, missingLiveTimers, missingRevisions: missingRevisions.size,
    firstTiming: observed.at(0)?.serverStartUtcMs, lastTiming: observed.at(-1)?.serverEndUtcMs,
    recipients: Math.max(0, ...recipients.values()), counts, matches: matches.size, finished: finishedMatches.length,
    throttles, missingDelivery, missingApplication, stalePreviews, quarantines, unattributed, breaches, warmReconnects, failures: stats(failures.map(e => e.durationMs).filter(positive)),
    reloads: reloads.length, reloadsRestored, clientRecoveries, cadence, violations, records: selected.length };
}

const number = x => Number.isFinite(x) ? Number(x.toFixed(4)) : '—';
const date = t => Number.isFinite(t) ? new Date(t).toISOString() : 'missing';
export function markdown(result, meta) {
  const r = result.restores;
  return [
    '# Browser V2 integrated soak', '',
    (result.complete ? 'Complete' : 'Incomplete') + ' ' + (meta.mode === 'sustained' ? 'sustained' : 'smoke') + ' evidence. Budget verdicts are independent.',
    '', '## Run', '',
    '- Source ' + (/^[a-f0-9]{40}$/.test(meta.revision) ? meta.revision : 'unknown') + (meta.dirty ? ' (working changes)' : '') + '.',
    '- Server ' + (/^sha256:[a-f0-9]{64}$/.test(meta.serverBuild) ? meta.serverBuild : 'unknown') + '.',
    '- Browser bundle SHA-256 ' + (/^[a-f0-9]{64}$/.test(meta.browserBuild) ? meta.browserBuild : 'unknown') + '.',
    '- Node / Chrome / JVM / MariaDB versions — ' + [meta.node, meta.browserVersion, meta.runtime?.javaVersion, meta.database]
      .map(v => /^v?[0-9]+(?:[.][0-9]+)+(?:[+][0-9]+)?(?:-LTS|-MariaDB(?:-ubu[0-9.]+)?)?$/.test(v) ? v : 'unknown').join(' / ') + '.',
    '- Marker ' + number(meta.schemaMarker) + ', format ' + number(meta.format) + ', heap ' + number(meta.heapMiB) + ' MiB, planned minutes ' + number(meta.minutes) + '.',
    '- Two coaches and three spectators. Restore interval ' + number(meta.restoreEvery) + ' revisions.',
    '- Missing checks — ' + (Object.keys(result.checks).filter(k => !result.checks[k]).join(', ') || 'none'),
    '- Window ' + date(result.start) + ' to ' + date(result.end) + '.',
    '- Verified recipients ' + result.recipients + '/5. Matches with five recipients ' + result.matches + '.',
    '- Completed matches — browser ' + result.browserFinished + ', server-confirmed ' + result.finished
      + ', browser completions without server confirmation ' + result.missingFinishes + '.',
    '- Server timings in window — ' + date(result.firstTiming) + ' to ' + date(result.lastTiming) + '.',
    '- Missing server timings — applied revisions ' + result.missingRevisions + ', accepted restore attempts ' + result.missingLoads
      + ', confirmed moves without a valid liveDeliveryMs ' + result.missingLiveTimers + '.',
    ...(!result.checks.telemetry ? ['- Incomplete telemetry. Budget verdicts cover only the retained samples.'] : []),
    '- Measured abandonment ' + (result.checks.abandonment ? 'confirmed' : 'missing') + '. Heap census and dump ' + (result.checks.heap ? 'captured' : 'incomplete') + '.',
    '- Cold restores ' + r.qualified + ' across ' + r.matches + ' matches. Pooled native p99 ' + number(r.pooled.p99) + ' ms.',
    '- Other warm setup loads ' + result.warmReconnects + '.',
    '- Client recoveries ' + (result.clientRecoveries ?? 'untracked') + '. Harness reloads ' + result.reloads
      + ', restored delivery ' + result.reloadsRestored + '.',
    '- Rejected ' + r.rejected + ', timeout ' + r.timeout + ', transport failure ' + r.transportFailure + ', warm ' + r.warm + ', invalid ' + r.invalid + '.', '',
    '## Measurements', '',
    '| Half | Metric | n | p50 ms | p90 ms | p99 ms | Max ms | Target ms | Verdict |',
    '|---|---|---:|---:|---:|---:|---:|---|---|',
    ...result.metrics.map(m => '| ' + [m.half, m.name, m.count, ...[m.p50,m.p90,m.p99,m.max].map(number),
      m.budget ? m.percentile + ' ≤ ' + m.budget : '—', m.status].join(' | ') + ' |'), '',
    ...result.limits.map(m => '- ' + m.name + ' ≤ ' + m.cap + ' — ' + m.status + ' (n=' + m.count + ', max ' + number(m.max) + ')'),
    '- Keyframe every 32 revisions — ' + result.cadence + ' (' + result.records + ' records, ' + result.violations + ' violations)',
    '- Failed worker ceiling breaches ' + result.breaches + '. Browser failures with duration ' + result.failures.count + ', max ' + number(result.failures.max) + ' ms.',
    '- ' + Object.entries(result.counts).map(([k,v]) => k + ' ' + v).join(', ') + '. Unattributed throttles ' + result.unattributed + '.',
    '- Decisions without confirmed five-recipient delivery ' + result.missingDelivery + ', including ' + result.missingApplication + ' still missing an applied revision.',
    '- Stale preview or range responses among browser failures ' + result.stalePreviews + '.',
    '- Throttled requests by type — ' + (Object.entries(result.throttles).map(([k,v]) => k + ' ' + v).join(', ') || 'none'),
    '- Restarts ' + number(meta.restarts) + ', OOM ' + (typeof meta.oom === 'boolean' ? Number(meta.oom) : 'unknown') + ', quarantine replies ' + result.quarantines + '.', '',
    'D29 requires native restore p99 ≤ ' + restoreBudgetMs + ' ms in each half. Each p99 needs 100 samples in its group. The pooled p99 is descriptive only.',
    'Five deliveries uses liveDeliveryMs. Coach offer, publication and broad projection and delivery (projectionDeliveryMs) are separate, overlapping observations.', '',
    '## Comparison with #650', '',
    'The #650 keyframe worker p99 ranged from 31.0–45.5 ms early and 31.3–81.3 ms late. Keyframe delivery measured 1.88 and 1.54 ms. Late keyframe writes ranged from 30.2–80.4 ms.', '',
    'ADR 0014 / #650 reference (early then late, ms) — ordinary write p99 30.7–56.9 and 31.7–98.5, worker 33.5–57.5 and 32.0–99.2, five deliveries 3.06 and 0.65. Late restore p90 50.1 (n=9). Quiet ordinary full time p99 30.5–96.0. Snapshots 91,336 and 86,294 bytes.', ''
  ].join('\n');
}

export function report(dir) {
  const read = file => readFileSync(join(dir, file), 'utf8');
  let broken = false;
  function readOr(fn, fallback) {
    try { return fn(); } catch { broken = true; return fallback; }
  }
  const meta = readOr(() => JSON.parse(read('run.json')), {}) ?? {};
  const events = readOr(() => readEvents(dir), []);
  const timings = readOr(() => readTimings(dir), []);
  const build = events.find(e => e.event === 'browser-build');
  if (build) {
    meta.browserVersion = build.browserVersion;
    meta.restoreEvery = build.restoreEvery;
  }
  const records = readOr(() => read('records.tsv').trim().split(/\r?\n/).filter(Boolean).map(line => {
    const [matchId, revision, keyframe] = line.split('\t');
    return { matchId, revision: Number(revision), keyframe: Number(keyframe) };
  }), []);
  const census = readOr(() => JSON.parse(read('census.json')), {});
  if (readOr(() => statSync(join(dir, 'heap/end.hprof')).size, 0) !== meta.dumpBytes) broken = true;
  const result = summarize(meta, events, timings, records, census);
  if (broken) { result.checks.files = false; result.complete = false; }
  const text = markdown(result, meta);
  writeFileSync(join(dir, 'summary.md'), text);
  console.log(text);
  return result.complete;
}
if (import.meta.main && !report(process.argv[2])) process.exitCode = 1;
