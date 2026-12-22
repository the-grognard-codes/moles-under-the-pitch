import assert from 'node:assert/strict';
import { copyFile, readFile, readdir, stat } from 'node:fs/promises';
import { basename, join } from 'node:path';

// Timing assertions live in the tests. JUnit's wall clock also includes setup and is not an occupancy metric.
export const workerFiles = ['net/BrowserEngineQueueTest', 'local/BrowserMatchTransportTest', 'db/JdbcDeadlineSocketTest',
  'local/JdbcRequestDeadlineTest', 'match/CompactResidentAdmissionTest', 'local/FirebaseOwnedTransportCandidateTest']
  .map(name => 'ffb-server/src/test/java/com/fumbbl/ffb/server/' + name + '.java');
const suites = workerFiles.map(file => basename(file, '.java'));
const stalled = 'stalledCredentialRefreshReleasesTheActualWorkerForQueuedRequestExpiryAndDisconnect';
const deadlineCases = ['nestedStalledAcquisitionClosesTheSocketAndReleasesTheWorkerToTheNextMatch',
  'healthyResidentLoadsOnOneWorkerStayWithinTheExecutionBudget',
  'expiryAfterNativeApplyDiscardsTheCandidateAndAllowsOneDurableRetry'];

export function workerEvidence(reports, deadlines) {
  const cases = new Set(), breaches = [];
  for (const suite of suites) {
    const xml = reports[suite];
    const header = xml?.match(/<testsuite\s[^>]+>/)?.[0];
    assert.ok(header && xml.includes('</testsuite>') && /\bskipped="0"/.test(header), 'Missing or skipped ' + suite);
    const names = [...xml.matchAll(/<testcase\s[^>]*?\bname="([^"]+)"/g)].map(m => m[1]);
    assert.ok(names.length && names.length === Number(header.match(/\btests="(\d+)"/)?.[1]), 'Incomplete ' + suite);
    for (const name of names) cases.add(name);
    if (!/\berrors="0"/.test(header) || !/\bfailures="0"/.test(header)) breaches.push(suite);
  }
  const hasDeadlines = deadlines || deadlineCases.some(name => cases.has(name));
  for (const name of [stalled, ...(hasDeadlines ? deadlineCases : [])]) {
    assert.ok(cases.has(name), 'Missing required worker case ' + name);
  }
  const resident = reports.CompactResidentAdmissionTest.match(/RESIDENT_LOAD samples=200 p99Nanos=(\d+) maxNanos=(\d+)/);
  if (hasDeadlines && !breaches.length) assert.ok(resident && Number(resident[1]) > 0, 'Missing resident load sample');
  if (resident && Number(resident[1]) > 100e6) breaches.push('resident p99 > 100 ms');
  return { values: {}, fingerprint: 'worker deadline contracts', breaches, suites, hasDeadlines,
    investigate: resident && Number(resident[2]) > 250e6 ? ['resident worker above 250 ms'] : [],
    residentP99Ms: resident ? Number(resident[1]) / 1e6 : undefined };
}

export async function captureWorker({ cwd, dir, run, deadlineCasesRequired }) {
  const started = Date.now();
  await run('mvn', ['-B', '-ntp', '-pl', 'ffb-server', '-am', 'test', '-Dtest=' + suites.join(','),
    '-Dsurefire.failIfNoSpecifiedTests=false', '-Dmaven.test.failure.ignore=true'],
  { cwd, log: join(dir, 'worker.log') });
  const root = join(cwd, 'ffb-server/target/surefire-reports');
  const files = await readdir(root);
  const reports = {};
  for (const suite of suites) {
    const candidates = files.filter(file => file.startsWith('TEST-') && file.endsWith('.' + suite + '.xml'));
    assert.equal(candidates.length, 1, 'Missing or ambiguous report for ' + suite);
    const file = join(root, candidates[0]);
    assert.ok((await stat(file)).mtimeMs >= started, 'Stale worker report for ' + suite);
    await copyFile(file, join(dir, candidates[0]));
    reports[suite] = await readFile(file, 'utf8');
  }
  return workerEvidence(reports, deadlineCasesRequired);
}
