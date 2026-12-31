import { createHash } from 'node:crypto';
import { existsSync } from 'node:fs';
import { cp, readFile, readdir } from 'node:fs/promises';
import { join } from 'node:path';
import { desktop, storageRuntime } from './host.mjs';

const gate = 'tools/diagnostics/storage-gate';
const matchTests = 'ffb-server/src/test/java/com/fumbbl/ffb/server/match/';
export const startupFixture = 'ffb-server/src/test/java/com/fumbbl/ffb/server/startup/StartupFixture.java';
const timingPrefix = 'FFB_BROWSER_TIMING ';
const halves = ['early', 'late'];
// Each reviewed set includes the Java fixture that seeds the measured matches.
export const stockFingerprints = [
  {
    label: 'Stage 0',
    revision: 'cee783ca1', // #822 with the nested SetupSessionMovementTest.Fixture.
    storage: 'storage:7acbc971db7498044ba7acae3951a1b884bb1c4ed19259e9e86c1508615d42ee',
    restore: 'restore:a886f53f5bf043453750c908111859c99d77148fdf933a7a2f56948d96e8775f',
  },
  {
    label: '#877',
    revision: '4bdb18e40', // Extracted MatchTurnFixture with the same constructor and seed documents.
    storage: 'storage:4be4b8625f2e45a104133d9dd62584f563548113c2c85db37290640af520fc8f',
    restore: 'restore:b26c43986e97bdcf719ecd00f23f042f69031fb6da0732b34e80edcc8e4dfdc0',
  },
  {
    label: '#828',
    revision: 'b8271b058', // Same #877 seed documents, with sealed startup on the mock server.
    compatibleWith: '4bdb18e40',
    storage: 'storage:e07d5ca3af551a2815049989d52425a338c0121b7f89ead53de960747c990bfe',
    restore: 'restore:01c878da5b365773edef374f7b354d2ea099263dd2dda758f458c56798a9f125',
  },
];
const heapBytes = 768 * 1024 ** 2;
const workerInvestigationMs = 250;

function metricDefinitions(keys) {
  return Object.fromEntries(keys.map(name => [name, { unit: 'ms' }]));
}

export const storageMetrics = metricDefinitions([
  'liveOfferP50', 'sessionApplicationP50', 'earlyKeyframeWorkerP90',
  'earlyKeyframeDeliveryP90', 'lateKeyframeWorkerP90', 'lateKeyframeDeliveryP90',
  'earlyRestoreLoadWorkerP90', 'lateHistoryWorkerP90', 'earlyOrdinaryWriteP99',
  'earlyKeyframeWriteP99', 'lateOrdinaryWriteP99', 'lateKeyframeWriteP99',
  'earlyOrdinaryWorkerP99', 'lateOrdinaryWorkerP99', 'earlyOrdinaryDeliveryP99',
  'lateOrdinaryDeliveryP99', 'earlyFullTimeWorkerP99', 'lateFullTimeWorkerP99',
  'otherMatchWorkerP99',
]);
export const restoreMetrics = metricDefinitions([
  'earlyNativeRestoreP99', 'lateNativeRestoreP99', 'earlyColdWorkerP90',
  'lateColdWorkerP90',
]);

function requireEvidence(condition, message) {
  if (!condition) throw new Error('Invalid storage gate evidence: ' + message);
}

function nearestRank(rows, field, fraction, label, minimum = 1) {
  const values = rows.map(row => row[field]);
  requireEvidence(values.length >= minimum && values.every(value => Number.isFinite(value) && value >= 0),
    label + ' has missing or invalid ' + field + ' samples');
  return values.toSorted((a, b) => a - b)[Math.ceil(values.length * fraction) - 1];
}

function timingRows(log) {
  const rows = log.split(/\r?\n/).filter(line => line.startsWith(timingPrefix))
    .map(line => JSON.parse(line.slice(timingPrefix.length)));
  requireEvidence(rows.every(row => typeof row?.requestId === 'string'), 'malformed timing row');
  return rows;
}

function inspectWorkerTail(result, label, rows) {
  const times = rows.map(row => row.handlingMs).filter(time => time > workerInvestigationMs);
  result.workerOutliers[label] = { count: times.length, maxMs: times.length ? Math.max(...times) : null };
  if (times.length) result.investigate.push(label + ' above ' + workerInvestigationMs + ' ms');
}

export function storageFiles(mode, cwd = join(import.meta.dirname, '../..')) {
  if (mode !== 'storage' && mode !== 'restore') throw new Error('Unknown storage gate mode: ' + mode);
  const analyzer = mode === 'storage' ? 'report.mjs' : 'restore-report.mjs';
  const paths = [matchTests + 'StorageAcceptanceWorkload.java', matchTests + 'OperatingEnvelopeTest.java',
    gate + '/run.sh', gate + '/compose.yaml', gate + '/' + analyzer, 'tools/diagnostics/history-analysis.mjs'];
  if (mode === 'storage') paths.push('browser-client/test/storage-gate-playback.mjs');
  const extracted = matchTests + 'MatchTurnFixture.java';
  paths.push((cwd instanceof Map ? cwd.has(extracted) : existsSync(join(cwd, extracted))) ? extracted : matchTests + 'SetupSessionMovementTest.java');
  if (cwd instanceof Map ? cwd.has(startupFixture) : existsSync(join(cwd, startupFixture))) paths.push(startupFixture);
  return paths;
}

export async function storageFingerprint(cwd, mode) {
  const hash = createHash('sha256').update(mode);
  for (const path of storageFiles(mode, cwd)) {
    const raw = (cwd instanceof Map ? cwd.get(path) : await readFile(join(cwd, path), 'utf8')).replaceAll('\r\n', '\n');
    hash.update(path + ':' + Buffer.byteLength(raw) + ':' + raw);
  }
  return mode + ':' + hash.digest('hex');
}

// The stock script prints its evidence path only once the database is ready.
// Discover the fresh directory even when startup fails and keep its raw files.
async function gateDirectories(cwd) {
  try {
    const entries = await readdir(join(cwd, '.tools'), { withFileTypes: true });
    return entries.filter(entry => entry.isDirectory() && /^storage-gate-[a-zA-Z0-9]{8}$/.test(entry.name))
      .map(entry => entry.name);
  } catch (error) {
    if (error.code === 'ENOENT') return [];
    throw error;
  }
}

async function capture({ cwd, dir, run }, mode) {
  const revision = (await run('git', ['rev-parse', 'HEAD'], { cwd, log: join(dir, 'revision.log') })).trim();
  requireEvidence(/^[a-f0-9]{40}$/.test(revision), 'checkout revision is unavailable');

  const before = new Set(await gateDirectories(cwd));
  const args = [gate + '/run.sh'];
  if (mode === 'restore') args.push('--restore-samples');
  const stdout = await run('bash', ['-c', 'bash "$@"; printf "\\nStock gate exit: %s\\n" "$?"', 'storage-gate', ...args],
    { cwd, log: join(dir, 'stock.log'), allowFailure: true });
  const fresh = (await gateDirectories(cwd)).filter(name => !before.has(name));
  requireEvidence(fresh.length === 1, 'expected exactly one fresh stock directory, see ' + join(dir, 'stock.log'));
  const original = join(cwd, '.tools', fresh[0]);
  const evidence = join(dir, 'stock');
  await cp(original, evidence, { recursive: true, force: false, errorOnExist: true });
  requireEvidence(stdout.split(/\r?\n/).includes('Storage gate evidence: ' + original), 'stock run did not record its evidence path');
  const exit = stdout.trimEnd().match(/\nStock gate exit: (\d+)$/)?.[1];
  requireEvidence(exit === '0' || (mode === 'storage' && exit === '1'), 'stock run failed, see ' + evidence);

  const read = name => readFile(join(evidence, name), 'utf8');
  const readJson = async name => JSON.parse(await read(name));
  requireEvidence((await read('revision')).trim() === revision && !(await read('checkout-status')).trim(),
    'the stock gate ran on a different revision or dirty checkout');
  requireEvidence((await read('java.exit')).trim() === '0', 'Java workload failed');
  const data = await readJson('workload.json');
  requireEvidence(data.completed === true, 'Java workload did not finish');
  requireEvidence(data.javaVersion?.replace(/-LTS$/, '') === desktop.java.replace('Temurin-', '') &&
    data.databaseVersion?.split('-')[0] === storageRuntime.database, 'Java or MariaDB version differs from the desktop reference');
  requireEvidence(data.maxHeapBytes === heapBytes && /^\[[^\n]*\] Using G1$/m.test(await read('gc.log')),
    '768 MiB G1 JVM was not verified');

  const summary = await read('summary.md');
  const restoreReport = mode === 'restore' ? await read('restore-summary.json') : null;
  const reporter = gate + (mode === 'storage' ? '/report.mjs' : '/restore-report.mjs');
  const regenerated = await run('node', [reporter, original], { cwd, log: join(dir, 'regenerated.log'), allowFailure: true });
  requireEvidence(regenerated.trimEnd() === summary.trimEnd() &&
    await readFile(join(original, 'summary.md'), 'utf8') === summary,
    'stock summary did not regenerate byte for byte');
  const resultFingerprint = await storageFingerprint(cwd, mode);
  if (mode === 'restore') {
    requireEvidence(await readFile(join(original, 'restore-summary.json'), 'utf8') === restoreReport,
      'stock restore JSON did not regenerate byte for byte');
    return { ...restoreComparison(data, JSON.parse(restoreReport), await read('run.log')),
      fingerprint: resultFingerprint, evidence, database: data.databaseVersion };
  }
  const browser = await readJson('browser.json');
  requireEvidence((await read('browser.exit')).trim() === '0' && browser.chromium === storageRuntime.chromium &&
    browser.repaired === true && browser.revision === data.fiveRecipientRevisions, 'Chromium playback or repair failed');
  await Promise.all(['playback.json', 'repair.json'].map(async file => requireEvidence(
    (await read(file)).trim().length > 0, 'missing ' + file)));
  return { ...storageComparison(data, summary, await read('run.log'), exit), fingerprint: resultFingerprint, evidence,
    database: data.databaseVersion, chromium: browser.chromium };
}

export const captureStorage = options => capture(options, 'storage');
export const captureRestore = options => capture(options, 'restore');

function restoreComparison(data, report, log) {
  const config = data.configuration;
  requireEvidence(config?.plannedMatches === 2 && config.concurrentMatches === 1 && config.restoreIntervalRevisions === 6 &&
    Date.parse(config.endedAtUtc) >= Date.parse(config.startedAtUtc) &&
    data.finishedMatches?.join(',') === '1,2', 'cold restore workload configuration changed');
  requireEvidence(report.complete === true && report.matches === 2 && report.evidenceProblems?.length === 0 &&
    ['rejected', 'timeout', 'transportFailure', 'warm', 'invalid', 'malformedTimingLines'].every(kind => report[kind] === 0) &&
    report.qualified === data.restoreAttempts?.length &&
    data.restoreAttempts.every(attempt => (attempt.match === 1 || attempt.match === 2) &&
      attempt.expectedRevision > 0 && attempt.expectedRevision % config.restoreIntervalRevisions === 0),
    'cold restore contains incomplete or unqualified attempts');
  requireEvidence(report.byHalf?.length === 2 &&
    report.qualified === report.byHalf[0].native.count + report.byHalf[1].native.count, 'cold restore half counts disagree');
  const values = {}, counts = {};
  const breaches = [];
  const workerTail = { workerOutliers: {}, investigate: [] };
  const timings = new Map(timingRows(log).map(row => [row.requestId, row]));
  for (const [index, stage] of halves.entries()) {
    const { half, native, worker, queue } = report.byHalf[index];
    requireEvidence(half === index + 1 && native.count >= 100 && worker.count === native.count && queue.count === native.count &&
      [native.p99, worker.p90, worker.p99, queue.p99].every(value => Number.isFinite(value) && value >= 0) &&
      worker.p99 >= native.p99 && worker.p99 >= worker.p90, stage + ' cold restore has insufficient or invalid timing samples');
    counts[stage + 'NativeRestoreP99'] = native.count;
    counts[stage + 'ColdWorkerP90'] = worker.count;
    values[stage + 'NativeRestoreP99'] = native.p99;
    values[stage + 'ColdWorkerP90'] = worker.p90;
    if (native.p99 > 60) breaches.push(stage + ' native restore p99 ≤ 60 ms');
    const workerLabel = stage + ' cold restore whole worker';
    if (worker.p99 > 100) breaches.push(workerLabel + ' p99 ≤ 100 ms');
    const rows = data.restoreAttempts.filter(attempt => attempt.half === half).map(attempt => timings.get(attempt.requestId));
    requireEvidence(rows.length === worker.count && rows.every(row => Number.isFinite(row?.handlingMs) && row.handlingMs >= 0) &&
      Math.max(...rows.map(row => row.handlingMs)) === worker.max,
    workerLabel + ' timings disagree with the stock summary');
    inspectWorkerTail(workerTail, workerLabel, rows);
  }
  return { values, counts, breaches, ...workerTail };
}

function storageComparison(data, summary, log, exit) {
  const measured = timingRows(log).filter(row => /^(?:early|late)-(?:move|terminal|restore|snapshot|baseline|repair|log)-\d+$|^other-(?:\d+|(?:early|late)-terminal-\d+)$/.test(row.requestId));
  const byId = new Map(measured.map(row => [row.requestId, row]));
  const last = data.fiveRecipientRevisions;
  const moves = measured.filter(row => /^(?:early|late)-move-/.test(row.requestId));
  requireEvidence(byId.size === measured.length && Number.isInteger(last) && last >= 713 && last === moves.length &&
    moves.every((row, i) => row.requestId.endsWith('-move-' + (i + 1))) && moves.at(-1)?.requestId === 'late-move-' + last,
    'missing or duplicate stock action timings');
  requireEvidence(data.spectatorChangeFrames?.length === 3 && data.spectatorChangeFrames.every(count => count === last),
    'spectator change counts differ from the stock workload');
  nearestRank(measured, 'queueWaitMs', .99, 'stock request queue');

  const checks = new Map();
  for (const match of summary.matchAll(/^\| (.+?) \| (.*?) \| (PASS|FAIL) \|$/gm)) {
    requireEvidence(!checks.has(match[1]), 'duplicate stock check ' + match[1]);
    checks.set(match[1], { observed: match[2], status: match[3] });
  }
  const breaches = [];
  const values = {}, counts = {};
  const workerTail = { workerOutliers: {}, investigate: [] };
  function latency(label, rows, field, limit, fraction = .99) {
    const check = label + ' p' + (fraction * 100) + ' ≤ ' + limit + ' ms';
    const p = nearestRank(rows, field, fraction, label);
    const status = p > limit ? 'FAIL' : 'PASS';
    requireEvidence((limit === 100 || p > 0) && checks.get(check)?.status === status &&
      checks.get(check)?.observed === p.toFixed(2) + ' ms (n=' + rows.length + ')',
    'stock timing check disagrees with raw samples for ' + label);
    checks.delete(check);
    if (status === 'FAIL') breaches.push(check);
    if (field === 'handlingMs') inspectWorkerTail(workerTail, label, rows);
    return p;
  }

  const nonterminal = moves.slice(0, -1);
  counts.liveOfferP50 = counts.sessionApplicationP50 = nonterminal.length;
  values.liveOfferP50 = nearestRank(nonterminal, 'coachOfferMs', .5, 'live offer');
  values.sessionApplicationP50 = nearestRank(nonterminal, 'sessionApplyMs', .5, 'session application');
  for (const stage of halves) {
    const group = nonterminal.filter(row => row.requestId.startsWith(stage + '-'));
    for (const kind of ['Ordinary', 'Keyframe']) {
      const selected = group.filter(row => (Number(row.requestId.split('-').at(-1)) % 32 === 0) === (kind === 'Keyframe'));
      const label = stage + ' ' + kind.toLowerCase();
      const key = stage + kind;
      requireEvidence(selected.length >= (kind === 'Ordinary' ? 100 : 1), 'too few stock moves for ' + label);
      const percentile = kind === 'Ordinary' ? '99' : '90';
      counts[key + 'WriteP99'] = counts[key + 'WorkerP' + percentile] = counts[key + 'DeliveryP' + percentile] = selected.length;
      values[key + 'WriteP99'] = latency(label + ' write', selected, 'checkpointMs', 60);
      const workerP99 = latency(label + ' worker', selected, 'handlingMs', 100);
      const deliveryP99 = latency(label + ' projection and delivery', selected, 'liveDeliveryMs', 5);
      values[key + 'WorkerP' + percentile] =
        kind === 'Ordinary' ? workerP99 : nearestRank(selected, 'handlingMs', .9, label);
      values[key + 'DeliveryP' + percentile] =
        kind === 'Ordinary' ? deliveryP99 : nearestRank(selected, 'liveDeliveryMs', .9, label);
    }

    const stageMoves = moves.filter(row => row.requestId.startsWith(stage + '-'));
    function cohort(kind, expected) {
      const prefix = stage + '-' + kind + '-';
      const rows = measured.filter(row => row.requestId.startsWith(prefix));
      requireEvidence(rows.length === expected.length && expected.every(revision => byId.has(prefix + revision)),
        'missing or unexpected requests in ' + prefix);
      return rows;
    }
    const priorRevisions = stageMoves.map(row => Number(row.requestId.split('-').at(-1)) - 1);
    const restores = cohort('restore', priorRevisions.filter(revision => revision % 32 === 0));
    const pageRevisions = priorRevisions.filter(revision => revision >= 100 && revision % 32 === 4);
    latency(stage + ' active restore', restores, 'recoveryRestoreMs', 60, .9);
    latency(stage + ' restore load, whole worker', restores, 'handlingMs', 100);
    latency(stage + ' snapshot load, whole worker', cohort('snapshot', pageRevisions), 'handlingMs', 100);
    latency(stage + ' repair baseline (one record), whole worker', cohort('baseline', pageRevisions), 'handlingMs', 100);
    latency(stage + ' repair worker (8 records across keyframe)', cohort('repair', pageRevisions), 'handlingMs', 100);
    const history = cohort('log', pageRevisions);
    latency(stage + ' log worker (8 records across keyframe)', history, 'handlingMs', 100);
    if (stage === 'early') counts.earlyRestoreLoadWorkerP90 = restores.length;
    if (stage === 'late') counts.lateHistoryWorkerP90 = history.length;
    if (stage === 'early') values.earlyRestoreLoadWorkerP90 = nearestRank(restores, 'handlingMs', .9, 'early restore load');
    if (stage === 'late') values.lateHistoryWorkerP90 = nearestRank(history, 'handlingMs', .9, 'late history');
    const repetitions = Array.from({ length: 99 }, (_, index) => index + 1);
    const terminals = cohort('terminal', stage === 'early' ? [0, ...repetitions] : repetitions);
    if (stage === 'late') terminals.push(moves.at(-1));
    requireEvidence(repetitions.every(index => byId.has('other-' + stage + '-terminal-' + index)),
      'missing concurrent reads during ' + stage + ' terminal repetitions');
    counts[stage + 'FullTimeWorkerP99'] = terminals.length;
    values[stage + 'FullTimeWorkerP99'] = latency(stage + ' full time worker', terminals, 'handlingMs', 100);
  }
  const other = measured.filter(row => row.requestId.startsWith('other-'));
  requireEvidence(byId.has('other-' + last) &&
    moves.every((_, index) => index % 16 !== 0 || byId.has('other-' + (index + 1))), 'missing concurrent match reads');
  counts.otherMatchWorkerP99 = other.length;
  values.otherMatchWorkerP99 = latency('Other match read on worker', other, 'handlingMs', 100);

  // Completion, outcome and playback checks must all pass before a timing HOLD
  // can be treated as a comparable breach.
  for (const [label, { observed, status }] of checks) {
    if (status === 'PASS') continue;
    requireEvidence((label === 'Late snapshot ≤ 125% of early' ||
      label === 'Long-match snapshot leaves ≥ 25% snapshot headroom (#596)') && /^\d+ (?:\/|of) \d+ bytes$/.test(observed),
    label + ' failed (' + observed + ')');
    breaches.push(label);
  }
  const verdict = breaches.length ? 'HOLD' : 'PASS';
  requireEvidence(summary.startsWith('# Storage cutover: ' + verdict + '\n') && exit === (breaches.length ? '1' : '0'),
    'stock verdict disagrees with the evidence');
  return { values, counts, breaches, ...workerTail };
}
