import assert from 'node:assert/strict';
import { execFileSync } from 'node:child_process';
import { mkdtemp, readFile, rm, writeFile } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import test from 'node:test';

import { comparePR } from './cli.mjs';
import { commandRunner, validateHost } from './host.mjs';
import { checkRevision, checkout, fetchRevisions, reference, resolvePlan } from './revisions.mjs';
import { verdictOf } from './report.mjs';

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
    assert.equal(plan.reference, reference);
    for (const check of ['replay', 'worker', 'storage', 'restore', required]) assert.ok(plan.workloads.includes(check));
  }
  assert.equal((await resolvePlan(862, 'full', request)).workloads.length, 6);
  await assert.rejects(resolvePlan(862, 'auto', async () => ({ state: 'open', base, head: { repo: {} } })), /same-repository/);
  await assert.rejects(resolvePlan(863, 'auto', async () => ({ state: 'closed' })), /open PR/);
});

test('local Git snapshots isolate exact clean revisions, preserve a dirty source and reuse public objects', async t => {
  const root = await temporary(t);
  const origin = join(root, 'origin');
  const git = (...args) => execFileSync('git', ['-C', origin, ...args], { encoding: 'utf8' }).trim();
  execFileSync('git', ['init', '-q', origin]);
  const revisions = [];
  for (const value of ['reference', 'base', 'head']) {
    await writeFile(join(origin, 'file'), value);
    git('add', 'file');
    git('-c', 'user.name=Test', '-c', 'user.email=test@example.invalid', '-c', 'commit.gpgsign=false', 'commit', '-qm', value);
    revisions.push(git('rev-parse', 'HEAD'));
  }
  await writeFile(join(origin, 'file'), 'unrelated');
  const run = commandRunner(root);
  const cache = join(root, 'cache');
  await fetchRevisions(cache, revisions.slice(0, 2), run, origin);
  await fetchRevisions(cache, revisions, run, origin);
  for (const [index, revision] of revisions.entries()) {
    const cwd = join(root, 'isolated ' + index);
    await checkout(cwd, revision, run, cache);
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
