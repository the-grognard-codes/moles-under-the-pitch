import assert from 'node:assert/strict';
import { mkdir, readdir } from 'node:fs/promises';
import { join } from 'node:path';
import { isShort } from './baseline.mjs';

const repository = 'the-grognard-codes/moles-under-the-pitch';
// Reviewed main snapshot for offline planning in detached checkouts without remote refs.
const reviewedMain = 'e42e6d281fb875de876b7602b47868ba33679996';
const baseline = 'dbe384101c9e729a0f1fe85822685794775acd46';
export const remeasurements = [
  { base: baseline, head: baseline, profile: 'full' },
  { base: baseline, head: '1587e31a36fb37990f9f72b8254565f852a5b176', profile: 'worker', deadlines: true },
  { base: '5a0326346b7e8f636e44b09167bd6e55c90c4406', head: '4325e189f1305fff5974b3ad66278322d60839c7', profile: 'teams' },
];
const common = ['worker', 'replay', 'storage', 'restore'];
const profiles = {
  full: [...common, 'teams', 'training'],
  teams: [...common, 'teams'],
  worker: [...common, 'training'],
  storage: ['storage', 'restore'],
  training: ['training'],
  replay: ['replay'],
};

export const allWorkloads = profiles.full;

export function scopeComparison(revisions, record) {
  const { followUp } = record;
  if (followUp) {
    assert.ok(allWorkloads.includes(followUp), 'Unknown follow-up workload');
    return { ...revisions, ...record, profile: 'follow-up', workloads: [followUp],
      deadlineCasesRequired: followUp === 'worker' && revisions.deadlineCasesRequired };
  }
  if (isShort(record.settings)) assert.deepEqual(revisions.workloads, allWorkloads, 'Short comparison needs all workloads');
  return { ...revisions, ...record };
}

async function github(path) {
  const response = await fetch('https://api.github.com/repos/' + repository + path, {
    headers: { 'User-Agent': 'mutp-desktop-comparison', Accept: 'application/vnd.github+json' },
    signal: AbortSignal.timeout(30000),
  });
  if (!response.ok) throw Error('GitHub returned ' + response.status + ' for ' + path);
  return response.json();
}

export async function resolvePlan(pr, selection, request = github) {
  assert.ok(Number.isSafeInteger(pr) && pr > 0, 'Expected a positive PR number');
  const { head, base, state } = await request('/pulls/' + pr);
  assert.equal(state, 'open', 'Expected an open PR');
  for (const ref of [base, head]) {
    assert.equal(ref.repo?.full_name, repository, 'Only same-repository PRs are supported');
    assert.match(ref.sha, /^[0-9a-f]{40}$/);
  }
  const comparison = await request('/compare/' + base.sha + '...' + head.sha + '?per_page=1');
  const mergeBase = comparison.merge_base_commit.sha;
  assert.match(mergeBase, /^[0-9a-f]{40}$/);
  // Scope is explicit. Unclassified changes always get the full battery.
  const acceptance = { 862: 'teams', 863: 'worker' }[pr];
  const profile = selection === 'auto' ? (acceptance ?? 'full') : selection;
  assert.ok(Object.hasOwn(profiles, profile), 'Unknown performance profile');
  return { pr, profile, workloads: profiles[profile], head: head.sha, target: base.sha, targetBranch: base.ref,
    base: mergeBase, deadlineCasesRequired: acceptance === 'worker' && profiles[profile].includes('worker') };
}

export async function resolveNamed({ base, head, profile = 'full', deadlines = false }, git) {
  assert.ok(Object.hasOwn(profiles, profile), 'Unknown performance profile');
  assert.ok(!deadlines || profiles[profile].includes('worker'), 'Deadline cases require a worker workload');
  const main = (await git('for-each-ref', '--format=%(objectname)', 'refs/remotes/origin/main')).trim() || reviewedMain;
  assert.match(main, /^[a-f0-9]{40}$/);
  for (const revision of new Set([base, head])) {
    assert.match(revision, /^[a-f0-9]{40}$/, 'Expected full commit SHA');
    assert.equal((await git('merge-base', main, revision)).trim(), revision, revision + ' is not on main');
  }
  return { base, head, main, profile, workloads: profiles[profile], deadlineCasesRequired: deadlines };
}

// Fetch all tips together. The public cache contains no working tree, credentials or measurement output.
export async function fetchRevisions(cache, revisions, run, remote = 'https://github.com/' + repository + '.git') {
  await mkdir(cache, { recursive: true });
  const refs = [...new Set(revisions)].map(sha => {
    assert.match(sha, /^[0-9a-f]{40}$/);
    return sha + ':refs/heads/snapshot-' + sha;
  });
  await run('git', ['init', '--quiet', '--bare'], { cwd: cache });
  await run('git', ['fetch', '--quiet', '--atomic', '--no-tags', '--depth=1', remote, ...refs], { cwd: cache });
  // Independent shallow packs can duplicate almost the entire asset tree.
  const packs = await readdir(join(cache, 'objects/pack'));
  if (packs.filter(name => name.endsWith('.pack')).length > 1) {
    await run('git', ['repack', '-adq', '--window=0'], { cwd: cache });
  }
}

export async function checkout(cwd, revision, run, cache) {
  assert.match(revision, /^[0-9a-f]{40}$/);
  await mkdir(cwd);
  const git = (...args) => run('git', args, { cwd });
  await git('clone', '--quiet', '--no-checkout', '--single-branch', '--branch', 'snapshot-' + revision, cache, '.');
  await git('checkout', '--quiet', '--detach', revision);
  await checkRevision(cwd, revision, run);
}

export async function checkRevision(cwd, revision, run) {
  assert.equal((await run('git', ['rev-parse', 'HEAD'], { cwd })).trim(), revision, 'Unexpected checkout');
  assert.equal((await run('git', ['status', '--porcelain'], { cwd })).trim(), '', 'Checkout changed');
}
