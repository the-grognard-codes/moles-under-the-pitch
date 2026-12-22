import assert from 'node:assert/strict';
import { mkdir, readdir } from 'node:fs/promises';
import { join } from 'node:path';

const repository = 'the-grognard-codes/moles-under-the-pitch';
export const reference = 'cee783ca10c85d8943d29ea1e7d2c4a5993c35da';
const common = ['worker', 'replay', 'storage', 'restore'];
const profiles = {
  full: [...common, 'teams', 'training'],
  teams: [...common, 'teams'],
  worker: [...common, 'training'],
  storage: ['storage', 'restore'],
  training: ['training'],
  replay: ['replay'],
};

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
    base: mergeBase, reference, deadlineCasesRequired: acceptance === 'worker' && profiles[profile].includes('worker') };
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
