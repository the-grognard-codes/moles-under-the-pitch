import { readFile, writeFile } from 'node:fs/promises';
import { join, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import { measurementStatistics } from '../history-analysis.mjs';

const timingPrefix = 'FFB_BROWSER_TIMING ';
const sampleMinimum = 100;
const restoreBudgetMs = 60;

function increment(counts, key) {
  counts.set(key, (counts.get(key) ?? 0) + 1);
}

function position(attempt) {
  return `${attempt.match}:${attempt.expectedRevision}`;
}

function validPosition(attempt) {
  return Number.isSafeInteger(attempt.match) && attempt.match > 0
    && Number.isSafeInteger(attempt.expectedRevision) && attempt.expectedRevision >= 0
    && (attempt.half === 1 || attempt.half === 2)
    && attempt.requestId === `soak-restore-${attempt.match}-${attempt.expectedRevision}`;
}

function validTiming(timing) {
  return Number.isFinite(timing.recoveryRestoreMs) && timing.recoveryRestoreMs > 0
    && Number.isFinite(timing.handlingMs) && timing.handlingMs >= timing.recoveryRestoreMs
    && Number.isFinite(timing.queueWaitMs) && timing.queueWaitMs >= 0;
}

function distribution(rows, field) {
  const stats = measurementStatistics(rows.map(row => row[field]));
  // The nearest-rank p99 is the maximum when a half has fewer than 100 samples.
  return { ...stats, p99: stats.p99 ?? stats.max };
}

export function summarizeColdRestores(workload, timings, processSucceeded) {
  const attempts = workload.restoreAttempts ?? [];
  const requestCounts = new Map(), positionCounts = new Map();
  for (const attempt of attempts) {
    increment(requestCounts, attempt.requestId);
    increment(positionCounts, position(attempt));
  }
  const timingCounts = new Map(), timingByRequest = new Map();
  for (const timing of timings) {
    if (!requestCounts.has(timing.requestId)) continue;
    increment(timingCounts, timing.requestId);
    timingByRequest.set(timing.requestId, timing);
  }
  const counts = { rejected: 0, timeout: 0, transportFailure: 0, warm: 0, invalid: 0 };
  const qualified = [];
  for (const attempt of attempts) {
    const { requestId } = attempt;
    if (!validPosition(attempt) || requestCounts.get(requestId) !== 1 || positionCounts.get(position(attempt)) !== 1) {
      counts.invalid++;
      continue;
    }
    if (['rejected', 'timeout', 'transportFailure'].includes(attempt.outcome)) {
      counts[attempt.outcome]++;
      continue;
    }
    const timing = timingByRequest.get(requestId);
    if (attempt.outcome !== 'accepted' || attempt.active !== true || attempt.revision !== attempt.expectedRevision
      || attempt.restoredHalf !== attempt.half || timingCounts.get(requestId) !== 1
      || timing.requestType !== 'setup' || timing.operation !== 'load') {
      counts.invalid++;
      continue;
    }
    if (attempt.reconstructed === false && timing.recoveryRestoreMs === 0) {
      counts.warm++;
      continue;
    }
    if (attempt.evicted !== true || attempt.reconstructed !== true || !validTiming(timing)) {
      counts.invalid++;
      continue;
    }
    qualified.push({ ...timing, half: attempt.half, match: attempt.match });
  }
  const byHalf = [1, 2].map(half => {
    const rows = qualified.filter(row => row.half === half);
    const native = distribution(rows, 'recoveryRestoreMs');
    return {
      half, native, worker: distribution(rows, 'handlingMs'), queue: distribution(rows, 'queueWaitMs'),
      restoreBudget: native.count === 0 ? 'insufficient' : (native.p90 <= restoreBudgetMs ? 'pass' : 'miss'),
    };
  });
  const matches = new Set(qualified.map(row => row.match));
  const complete = processSucceeded && workload.schemaMarker === 14 && workload.completed === true
    && new Set(workload.finishedMatches).size >= 2 && matches.size >= 2
    && qualified.length >= sampleMinimum && byHalf.every(half => half.native.count > 0);
  return {
    complete, qualified: qualified.length, matches: matches.size, ...counts, byHalf,
    pooled: distribution(qualified, 'recoveryRestoreMs'),
  };
}

function formatReport(result, revision) {
  const format = stats => [stats.count, stats.p50, stats.p90, stats.p99, stats.max]
    .map((value, index) => value == null ? '—' : index === 0 ? String(value) : value.toFixed(3)).join(' | ');
  return [
    '# Format-4 cold restore workload', '',
    `Checkout ${revision}.`, '',
    `${result.complete ? 'Complete' : 'Incomplete'} evidence. ${result.qualified} qualifying restores across ${result.matches} matches.`,
    `${result.rejected} rejected, ${result.timeout} timed out, ${result.transportFailure} transport failures, ${result.warm} warm, ${result.invalid} invalid or duplicate.`, '',
    '| Half | Measurement | Count | p50 ms | p90 ms | p99 ms | Max ms |',
    '| --- | --- | ---: | ---: | ---: | ---: | ---: |',
    ...result.byHalf.flatMap(({ half, native, worker, queue }) => [
      `| ${half} | Native restore | ${format(native)} |`,
      `| ${half} | Whole worker | ${format(worker)} |`,
      `| ${half} | Queue wait | ${format(queue)} |`,
    ]),
    `| Both | Native restore | ${format(result.pooled)} |`, '',
    ...result.byHalf.map(half => `Half ${half.half} native restore p90 ≤ ${restoreBudgetMs} ms: ${half.restoreBudget}.`), '',
    'A p99 from fewer than 100 observations is the sample maximum. These results are from the focused workload.', '',
  ].join('\n');
}

async function main(directory) {
  if (!directory) throw Error('Usage: node restore-report.mjs <evidence directory>');
  async function read(name) {
    try { return await readFile(join(directory, name), 'utf8'); }
    catch (error) { if (error.code !== 'ENOENT') throw error; return ''; }
  }
  const [rawWorkload, log, revision, exitCode] = await Promise.all(['workload.json', 'run.log', 'revision', 'java.exit'].map(read));
  const timings = log.split(/\r?\n/).filter(line => line.startsWith(timingPrefix))
    .map(line => JSON.parse(line.slice(timingPrefix.length)));
  const result = summarizeColdRestores(JSON.parse(rawWorkload || '{}'), timings, exitCode.trim() === '0');
  const summary = formatReport(result, revision.trim());
  await writeFile(join(directory, 'restore-summary.json'), JSON.stringify(result, null, 2) + '\n');
  await writeFile(join(directory, 'summary.md'), summary);
  process.stdout.write(summary);
  process.exitCode = result.complete ? 0 : 1;
}

if (process.argv[1] && resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
  await main(process.argv[2]);
}
