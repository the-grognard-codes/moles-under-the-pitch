// Decision 29 thresholds, fixed before capture. Empty or incomplete evidence holds the cutover.
import { readFile, writeFile } from 'node:fs/promises';
import { join } from 'node:path';
import { analyzerSourceSha256, measurementStatistics } from '../history-analysis.mjs';

const directory = process.argv[2];
const read = name => readFile(join(directory, name), 'utf8');
async function optionalJson(name) {
  try { return JSON.parse(await read(name)); }
  catch (error) { if (error.code === 'ENOENT') return {}; throw error; }
}
const data = await optionalJson('workload.json');
const browser = await optionalJson('browser.json');
async function succeeded(name) {
  try { return (await read(name)).trim() === '0'; }
  catch (error) { if (error.code === 'ENOENT') return false; throw error; }
}
const timings = (await read('run.log')).split(/\r?\n/).filter(line => line.startsWith('FFB_BROWSER_TIMING '))
  .map(line => JSON.parse(line.slice('FFB_BROWSER_TIMING '.length)));
const rows = [];
const checks = [];
function check(label, pass, value) {
  checks.push(Boolean(pass));
  rows.push(`| ${label} | ${value ?? 'missing'} | ${pass ? 'PASS' : 'FAIL'} |`);
}
function percentile(values, fraction) {
  if (!values.length || !values.every(value => Number.isFinite(value) && value >= 0)) return null;
  return values.toSorted((a, b) => a - b)[Math.ceil(values.length * fraction) - 1];
}
function latency(label, values, limit, fraction = .99) {
  const value = percentile(values, fraction);
  check(`${label} p${fraction * 100} ≤ ${limit} ms`, value != null && value <= limit,
    value == null ? null : `${value.toFixed(2)} ms (n=${values.length})`);
}
const tails = data.tails ?? [];
const last = data.fiveRecipientRevisions;
const moves = timings.filter(row => /^(early|late)-move-\d+$/.test(row.requestId));
const rev = row => Number(row.requestId.split('-').at(-1));
check('Complete workload and terminal repetitions', data.completed === true && await succeeded('java.exit'), data.completed);
check('Contiguous moves delivered to five clients', data.longCompleted && moves.length === last &&
  moves.every((row, index) => rev(row) === index + 1), last);
check('All five recipients served without a deferred reload', data.repairedDeliveries === 0, data.repairedDeliveries);
check('All three spectators negotiated and received changes', data.spectatorChanges === 3 &&
  data.spectatorChangeFrames?.length === 3 && data.spectatorChangeFrames.every(count => count > 0),
  `${data.spectatorChanges ?? '?'} negotiated, frames [${(data.spectatorChangeFrames ?? []).join(', ')}]`);
check('Workload covers the 713-revision match in #596', data.rows === last + 1 && last >= 713, data.rows);
check('Second game served alongside the terminal action', timings.some(row => row.requestId === `other-${last}`) && data.longCompleted, last);
check('No provider reads for idle spectators during publication', data.spectatorProviderReadsDuringPlay === 0, data.spectatorProviderReadsDuringPlay);
check('Terminal commit released the playable slot', data.playableSlotReleased === true, data.playableSlotReleased);
check('Both coaches read the same result and final page', data.bothCoachesRead === true, data.bothCoachesRead);
check('Chromium played through full time and rendered the Game Log', browser.revision === last && browser.chromium && await succeeded('browser.exit'), browser.chromium);
check('Outside-tail gap repaired and live offer reconstructed', browser.repaired === true, browser.repaired);
check('Resident cache at admission ceiling', data.before?.residentSessions === 32 && data.before?.residentLimit === 32 &&
  tails.length > 0 && tails.every(sample => sample.residents === 32),
  data.before?.residentSessions);
check('33rd cold match refused while 32 are resident', data.overflowCode === 'ACTIVATION_LIMIT', data.overflowCode);
check('Oversized page record travels alone, >8 MiB record and keyframe refused', data.durableLimitsVerified === true, data.durableLimitsVerified);
check('Every 32nd revision has a keyframe', data.cadenceErrors === 0, data.cadenceErrors);
check('Record and keyframe each ≤ 8 MiB', data.maxRecord > 0 && data.maxKeyframe > 0 &&
  Math.max(data.maxRecord, data.maxKeyframe) <= 8 * 1024 ** 2, `${data.maxRecord ?? '?'} / ${data.maxKeyframe ?? '?'} bytes`);
check('Durable page ≤ 8 records and 512 KiB (one oversized record allowed)', data.boundedPages > 0, data.boundedPages);
check('Resident tail ≤ 32 records and ≤ 64 KiB including envelopes',
  data.retainsOversizedRecord === false && tails.length > 0 &&
    tails.every(sample => Number.isInteger(sample.records) && sample.records >= 0 && sample.records <= 32 && Number.isInteger(sample.bytes) && sample.bytes >= 0 && sample.bytes <= 65536),
  tails.length ? `maximum ${Math.max(...tails.map(t => t.records))} records, ${Math.max(...tails.map(t => t.bytes))} bytes with anchor. 65,537-byte admission: ${data.retainsOversizedRecord}` : null);
const depths = tails.map(sample => sample.records);
const depthRange = depths.length ? `${Math.min(...depths)}–${Math.max(...depths)} records (n=${depths.length})` : 'missing';
rows.push(`| Resident tail depth | ${depthRange} | INFO |`);
const snapshots = data.snapshots ?? [];
const maxSnapshot = stage => Math.max(...snapshots.filter(row => row.stage === stage).map(row => row.bytes));
const early = maxSnapshot('early'), late = maxSnapshot('late');
check('Late snapshot ≤ 125% of early', early > 0 && late > 0 && late <= 1.25 * early,
  Number.isFinite(early + late) ? `${early} / ${late} bytes` : null);
check('Long-match snapshot leaves ≥ 25% snapshot headroom (#596)', late > 0 && late <= .75 * data.before?.snapshotLimitBytes,
  late > 0 ? `${late} of ${data.before?.snapshotLimitBytes} bytes` : null);
for (const stage of ['early', 'late']) {
  const actions = moves.filter(row => row.requestId.startsWith(stage) && rev(row) !== last);
  for (const keyframe of [false, true]) {
    const group = actions.filter(row => (rev(row) % 32 === 0) === keyframe);
    const name = stage + (keyframe ? ' keyframe' : ' ordinary');
    latency(name + ' write', group.map(row => row.checkpointMs || NaN), 60);
    latency(name + ' worker', group.map(row => row.handlingMs), 100);
    latency(name + ' projection and delivery', group.map(row => row.liveDeliveryMs || NaN), 5);
    const notification = percentile(group.map(row => row.computerNotificationMs), .99);
    rows.push(`| ${name} computer-coach notification p99 | ${notification?.toFixed(3) ?? '?'} ms (n=${group.length}) | INFO |`);
    const offers = percentile(group.map(row => row.coachOfferMs), .99);
    rows.push(`| ${name} coach offer construction p99 | ${offers?.toFixed(2) ?? '?'} ms (n=${group.length}) | INFO |`);
  }
  latency(stage + ' active restore', timings.filter(row => row.requestId.startsWith(stage + '-restore-')).map(row => row.recoveryRestoreMs || NaN), 60, .9);
  for (const kind of ['restore', 'snapshot'])
    latency(`${stage} ${kind} load, whole worker`, timings.filter(row =>
      row.requestId.startsWith(`${stage}-${kind}-`)).map(row => row.handlingMs), 100);
  latency(stage + ' repair baseline (one record), whole worker', timings.filter(row =>
    row.requestId.startsWith(stage + '-baseline-')).map(row => row.handlingMs), 100);
  for (const kind of ['repair', 'log'])
    latency(`${stage} ${kind} worker (8 records across keyframe)`, timings.filter(row =>
      row.requestId.startsWith(`${stage}-${kind}-`)).map(row => row.handlingMs), 100);
  const terminal = timings.filter(row => new RegExp(`^${stage}-terminal-\\d+$`).test(row.requestId) ||
    (stage === 'late' && row.requestId === 'late-move-' + last));
  latency(stage + ' full time worker', terminal.length === 100 && new Set(terminal.map(row => row.requestId)).size === 100 ? terminal.map(row => row.handlingMs) : [], 100);
}
const gc = await read('gc.log').catch(() => '');
const collections = [...gc.matchAll(/ (\d+)M->(\d+)M\(\d+M\) ([\d.]+)ms/g)];
const peak = Math.max(0, ...collections.map(match => Number(match[1]) * 1024 ** 2),
  ...(data.resources ?? []).map(sample => sample.heapBytes));
check('Completion within 768 MiB without to-space exhaustion', data.longCompleted && data.maxHeapBytes === 768 * 1024 ** 2 && collections.length > 0 && data.retainedHeapBytes > 0 && peak > 0 &&
  peak <= 768 * 1024 ** 2 && !/to-space exhausted|outofmemoryerror/i.test(gc), `${(peak / 1024 ** 2).toFixed(1)} MiB peak observed`);
const pauses = collections.map(match => Number(match[3]));
const fullGcLiveMiB = [...gc.matchAll(/Pause Full[^\n]*? \d+M->(\d+)M\(/g)].map(match => Number(match[1]));
const other = timings.filter(row => /^other-(?:\d+|(?:early|late)-terminal-\d+)$/.test(row.requestId));
latency('Other match read on worker', other.map(row => row.handlingMs), 100);
const queue = measurementStatistics(moves.map(row => row.queueWaitMs));
const report = [`# Storage cutover: ${checks.every(Boolean) ? 'PASS' : 'HOLD'}`, '',
  `Checkout \`${(await read('revision')).trim()}\`.`, '',
  `MariaDB ${data.databaseVersion ?? '?'}, Java ${data.javaVersion ?? '?'} (${data.availableProcessors ?? '?'} available processors), Chromium ${browser.chromium ?? '?'}.`, '',
  `analyzerSha256: ${analyzerSourceSha256(import.meta.url)}`, '',
  '| Gate check | Observed | Result |', '| --- | ---: | --- |', ...rows, '',
  `Move queue wait p99 ${queue.p99?.toFixed(2) ?? '?'} ms, maximum ${queue.max?.toFixed(2) ?? '?'} ms.`,
  `Second match queue wait p99 ${percentile(other.map(row => row.queueWaitMs), .99)?.toFixed(2) ?? '?'} ms (n=${other.length}).`,
  `Deferred recipient repairs during the workload: ${data.repairedDeliveries ?? '?'}.`,
  `Full GCs ${fullGcLiveMiB.length}, live MiB after each full GC [${fullGcLiveMiB.join(', ')}], longest GC pause ${percentile(pauses, 1) ?? '?'} ms.`,
  `Observed heap margin ${peak && data.maxHeapBytes ? ((data.maxHeapBytes - peak) / 1024 ** 2).toFixed(1) : '?'} MiB.`,
  `Terminal snapshot ${data.terminalSnapshotBytes ?? '?'} bytes. Durable records ${data.recordBytes ?? '?'} bytes, keyframes ${data.keyframeBytes ?? '?'} bytes. Receipts ${data.receiptRows ?? '?'} rows and ${data.receiptPayloadBytes ?? '?'} variable-field bytes.`,
  `Retained heap after GC ${data.retainedHeapBytes ?? '?'} bytes. Residents after completion ${data.after?.residentSessions ?? '?'}, completed releases ${data.after?.completedReleases ?? '?'}, terminal-completion releases ${data.after?.terminalCompletionReleases ?? '?'}, idle releases ${data.after?.idleReleases ?? '?'}, failed releases ${data.after?.failedReleases ?? '?'}, evictions ${data.after?.memoryEvictions ?? '?'}.\n`].join('\n');
await writeFile(join(directory, 'summary.md'), report);
console.log(report);
process.exitCode = checks.every(Boolean) ? 0 : 1;
