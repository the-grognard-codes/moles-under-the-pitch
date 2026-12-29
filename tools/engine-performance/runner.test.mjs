import assert from 'node:assert/strict';
import { copyFile, mkdir, mkdtemp, readFile, rm, writeFile } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { dirname, join } from 'node:path';
import test from 'node:test';

import { comparePR } from './cli.mjs';
import { codes, compareWorkload } from './compare.mjs';
import { checkHarnesses } from './harness.mjs';
import { commandRunner, validateHost } from './host.mjs';
import { checkRevision, checkout, fetchRevisions, reference, resolvePlan } from './revisions.mjs';
import { verdictOf } from './report.mjs';
import { teamMetrics } from './teams.mjs';

const repo = { full_name: 'the-grognard-codes/moles-under-the-pitch' };
const base = { sha: 'b'.repeat(40), repo, ref: 'release' };
const head = { sha: 'a'.repeat(40), repo };
const ancestor = 'c'.repeat(40);
const request = async path => {
  if (path.startsWith('/pulls/')) return { state: 'open', base, head };
  assert.equal(path, '/compare/' + base.sha + '...' + head.sha + '?per_page=1');
  return { merge_base_commit: { sha: ancestor } };
};

async function temporary(t) {
  const root = await mkdtemp(join(tmpdir(), 'runner-test-'));
  t.after(() => rm(root, { recursive: true, force: true }));
  return root;
}

test('plans both acceptance profiles with the merge base, not a moving branch tip', async () => {
  for (const [pr, profile, required] of [[862, 'teams', 'teams'], [863, 'worker', 'training'], [901, 'full', 'teams']]) {
    const plan = await resolvePlan(pr, 'auto', request);
    assert.equal(plan.base, ancestor);
    assert.equal(plan.target, base.sha);
    assert.equal(plan.targetBranch, 'release');
    assert.equal(plan.head, head.sha);
    assert.equal(plan.profile, profile);
    assert.equal(plan.deadlineCasesRequired, pr === 863);
    assert.equal(plan.reference, reference);
    for (const check of ['replay', 'worker', 'storage', 'restore', required]) assert.ok(plan.workloads.includes(check));
  }
  assert.equal((await resolvePlan(862, 'full', request)).workloads.length, 6);
  assert.equal((await resolvePlan(863, 'full', request)).deadlineCasesRequired, true);
  assert.equal((await resolvePlan(863, 'replay', request)).deadlineCasesRequired, false);
  await assert.rejects(resolvePlan(862, 'auto', async () => ({ state: 'open', base, head: { repo: {} } })), /same-repository/);
  await assert.rejects(resolvePlan(863, 'auto', async () => ({ state: 'closed' })), /open PR/);
});

test('changed measurements block only affected workloads and changed worker suites are visible', async t => {
  const root = await temporary(t);
  const repo = join(import.meta.dirname, '../..');
  const plan = await resolvePlan(863, 'full', request);
  const clean = { plan, results: {} };
  await checkHarnesses(clean, repo, repo);
  assert.deepEqual(clean.results, {});
  const paths = new Set(Object.values(clean.harnesses).flatMap(h => Object.keys(h.hashes)));
  for (const path of paths) {
    await mkdir(dirname(join(root, path)), { recursive: true });
    await copyFile(join(repo, path), join(root, path));
  }
  const edit = file => writeFile(join(root, [...paths].find(path => path.endsWith('/' + file))), 'changed');
  const seed = [...paths].find(path => /\/(MatchTurnFixture|SetupSessionMovementTest)\.java$/.test(path));
  assert.ok(seed, 'Storage and restore must hash the active match seed fixture');
  await writeFile(join(root, seed), 'changed');
  for (const other of [repo, root]) {
    const altered = { plan, results: {} };
    await checkHarnesses(altered, other, root);
    for (const name of ['storage', 'restore']) {
      assert.equal(altered.results[name].verdict, 'INCONCLUSIVE');
      if (other === repo) assert.deepEqual(altered.harnesses[name].changed, [seed]);
    }
  }
  await copyFile(join(repo, seed), join(root, seed));
  for (const file of ['RecordedMatch.java', 'engine-replay.mjs']) await edit(file);
  const matched = { plan, results: {} };
  await checkHarnesses(matched, repo, root);
  assert.deepEqual(matched.results, {});
  assert.equal(matched.harnesses.replay.changed.length, 2);
  for (const path of matched.harnesses.replay.changed) {
    assert.equal(matched.harnesses.replay.trusted[path], matched.harnesses.replay.hashes[path].base);
  }
  await edit('CompactSessionFixture.java');
  const isolated = { plan, results: {} };
  await checkHarnesses(isolated, repo, root);
  assert.deepEqual(Object.keys(isolated.results), ['replay']);
  assert.match(isolated.results.replay.error, /CompactSessionFixture.java/);
  for (const name of plan.workloads) isolated.results[name] ??= { verdict: 'PASS' };
  assert.equal(verdictOf(isolated), 'INCONCLUSIVE');
  for (const file of ['RecordedMatch.java', 'engine-replay.mjs', 'run.mjs', 'OperatingEnvelopeTest.java',
    'BrowserEngineQueueTest.java']) await edit(file);
  await comparePR(863, 'full', root, async () => plan, async (plan, dir, report) => checkHarnesses(report, repo, dir));
  const saved = JSON.parse(await readFile(join(root, 'result.json')));
  const text = await readFile(join(root, 'report.md'), 'utf8');
  assert.equal(saved.verdict, 'INCONCLUSIVE');
  for (const name of ['replay', 'training', 'storage', 'restore']) {
    assert.equal(saved.results[name].verdict, 'INCONCLUSIVE');
    for (const path of saved.harnesses[name].changed) assert.ok(text.includes(path));
  }
  assert.equal(saved.harnesses.replay.changed.length, 3);
  assert.equal(saved.results.worker, undefined);
  assert.match(saved.harnesses.worker.changed[0], /BrowserEngineQueueTest.java/);
  assert.match(text, /Review changed worker assertions[\s\S]*BrowserEngineQueueTest.java/);
  await rm(join(root, saved.harnesses.worker.changed[0]));
  const missing = { plan, results: {} };
  await checkHarnesses(missing, repo, root);
  assert.equal(missing.results.worker.verdict, 'INCONCLUSIVE');
  assert.match(missing.results.worker.error, /Missing harness files .*BrowserEngineQueueTest.java/);
});

test('team reports preserve proportional controls and require approval even when comparisons are clean', async t => {
  const root = await temporary(t);
  const plan = await resolvePlan(862, 'auto', request);
  const sample = value => ({ fingerprint: 'frozen', values: Object.fromEntries(Object.keys(teamMetrics).map(k => [k, value])) });
  const measurements = [0.02, 0.021, 0.019, 0.022, 0.021, 0.04, 0.042, 0.02, 0.021, 0.019, 0.023];
  const run = async values => compareWorkload(teamMetrics, async () => sample(values.shift()));
  await comparePR(862, 'auto', root, async () => plan, async (plan, dir, report) => {
    for (const name of plan.workloads) report.results[name] = { verdict: 'PASS' };
    report.results.teams = await run([...measurements]);
  });
  const saved = JSON.parse(await readFile(join(root, 'result.json')));
  assert.equal(codes[saved.verdict], 2);
  const teams = saved.results.teams;
  assert.equal(teams.verdict, 'INCONCLUSIVE');
  assert.equal(teams.retry, false);
  assert.equal(teams.rows.length, 7);
  assert.ok(teams.rows.every(r => r.provisional && r.limit === 0.023 && r.baseline === 0.023));
  assert.equal(teams.referenceRows[0].firstIncreaseNs, 3001);
  const text = await readFile(join(root, 'report.md'), 'utf8');
  assert.match(text, /Provisional limits require maintainer approval/);
  assert.match(text, /teams.edit.p50 .*0.023 \(provisional\)/);
  assert.match(text, /0.02 \/ 0.021 \/ 0.019 .*3001 .*0.04 \/ 0.042/);
  const slow = await run([...measurements.slice(0, -1), 0.04, 0.02, 0.04]);
  assert.equal(slow.verdict, 'FAIL');
  assert.ok(slow.failures.includes('teams.edit.p50 regression vs base'));
  const noisy = await run([0.02, 0.021, 0.019, 0.024, 0.021, 0.025, ...measurements.slice(5)]);
  assert.equal(noisy.verdict, 'INCONCLUSIVE');
  assert.match(noisy.error, /Inconclusive reference controls/);
  assert.equal(noisy.referenceRows[0].confirmation, 0.025);
  assert.deepEqual(noisy.referenceRows[0].slowed, [0.04, 0.042]);
});

test('local Git snapshots isolate exact clean revisions, preserve a dirty source and reuse public objects', async t => {
  const root = await temporary(t);
  const origin = join(root, 'origin');
  // The fixture must not inherit the caller's Git directory, work tree or index.
  const run = commandRunner(root);
  const git = (...args) => run('git', args, { cwd: origin });
  await run('git', ['init', '-q', origin], { cwd: root });
  const revisions = [];
  for (const value of ['reference', 'base', 'head']) {
    await writeFile(join(origin, 'file'), value);
    await git('add', 'file');
    await git('-c', 'user.name=Test', '-c', 'user.email=test@example.invalid', '-c', 'commit.gpgsign=false', 'commit', '-qm', value);
    revisions.push((await git('rev-parse', 'HEAD')).trim());
  }
  await writeFile(join(origin, 'file'), 'unrelated');
  const cache = join(root, 'cache');
  // Git for Windows uses an MSYS shell for local directory transports. Bundles
  // exercise native Git in restricted Windows jobs. Linux uses the desktop path.
  async function transport(directory) {
    if (process.platform !== 'win32') return directory;
    const file = directory + '.bundle';
    await run('git', ['bundle', 'create', file, '--all'], { cwd: directory });
    return file;
  }
  if (process.platform === 'win32') {
    for (const revision of revisions) await git('branch', 'source-' + revision, revision);
  }
  const remote = await transport(origin);
  await fetchRevisions(cache, revisions.slice(0, 2), run, remote);
  await fetchRevisions(cache, revisions, run, remote);
  const snapshots = await transport(cache);
  for (const [index, revision] of revisions.entries()) {
    const cwd = join(root, 'isolated ' + index);
    await checkout(cwd, revision, run, snapshots);
    assert.equal(await readFile(join(cwd, 'file'), 'utf8'), ['reference', 'base', 'head'][index]);
    await writeFile(join(cwd, 'file'), 'different');
    await assert.rejects(checkRevision(cwd, revision, run), /changed/);
  }
  assert.equal(await readFile(join(origin, 'file'), 'utf8'), 'unrelated');
});

test('host checks fail closed on an example machine or mismatched tools', () => {
  const host = { cpu: 'AMD Ryzen 7 5700X 8-Core Processor', cores: 16, memoryMiB: 20001, kernel: '6.18.58.1-microsoft-standard-WSL2',
    os: 'Ubuntu 26.04.1 LTS', node: '26.7.0', filesystem: 'ext4', maven: 'Apache Maven 3.9.9',
    mavenJava: 'Java version: 21.0.11, vendor: Eclipse Adoptium', java: 'OpenJDK Runtime Environment Temurin-21.0.11+10',
    compose: 'v5.8.1' };
  validateHost(host, true);
  for (const key of Object.keys(host)) {
    assert.throws(() => validateHost({ ...host, [key]: null }, true), /Outside the qualified/);
  }
});

test('changed PR invalidates otherwise passing results and retains both reports', async t => {
  const root = await temporary(t);
  const plan = await resolvePlan(862, 'auto', request);
  let calls = 0;
  const resolve = async () => calls++ ? { ...plan, head: 'd'.repeat(40) } : plan;
  const report = await comparePR(862, 'auto', root, resolve, async (plan, dir, report) => {
    for (const name of plan.workloads) report.results[name] = { verdict: 'PASS' };
  });
  assert.equal(report.verdict, 'INCONCLUSIVE');
  assert.match(await readFile(join(root, 'report.md'), 'utf8'), /PR head or target changed/);
  const saved = JSON.parse(await readFile(join(root, 'result.json'), 'utf8'));
  assert.equal(saved.plan.head, head.sha);
  assert.equal(saved.verdict, 'INCONCLUSIVE');
  await assert.rejects(comparePR(862, 'auto', root, resolve, async () => {}), /EEXIST/);
});

test('incomplete evidence cannot pass and a confirmed failure is retained', () => {
  const report = { plan: { workloads: ['worker', 'restore'] }, results: { worker: { verdict: 'PASS' } } };
  assert.equal(verdictOf(report), 'INCONCLUSIVE');
  report.results.restore = { verdict: 'FAIL' };
  assert.equal(verdictOf(report), 'FAIL');
  report.results.restore.verdict = 'PASS';
  assert.equal(verdictOf(report), 'PASS');
});
