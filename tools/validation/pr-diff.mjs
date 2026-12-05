import { execFileSync } from 'node:child_process';

const fullSha = /^[0-9a-f]{40}$/u;

export function diffRequires(base, head, requiredFor, cwd) {
  if (!fullSha.test(base) || !fullSha.test(head)) return true;

  const git = (...args) => execFileSync('git', args, { cwd, stdio: ['ignore', 'pipe', 'pipe'] });
  try {
    // Shallow history can hide a better common ancestor or entire sides of the diff.
    if (git('rev-parse', '--is-shallow-repository').toString().trim() !== 'false') return true;
    const mergeBase = git('merge-base', '--all', base, head).toString().trim();
    if (!fullSha.test(mergeBase)) return true;

    // Treat a rename as a deletion and an addition, so both paths must qualify.
    const diff = git('diff', '--name-only', '--no-renames', '--ignore-submodules=none', '-z', mergeBase, head, '--');
    if (diff.length === 0 || diff.at(-1) !== 0) return true;
    const paths = new TextDecoder('utf-8', { fatal: true, ignoreBOM: true })
      .decode(diff).slice(0, -1).split('\0');
    return paths.some(requiredFor);
  } catch {
    return true;
  }
}
