import { execFileSync } from 'node:child_process';
import { existsSync, readFileSync, writeFileSync } from 'node:fs';
import { join } from 'node:path';

// Never attribute a nested source export to a parent checkout.
export function checkout(revision) {
  if (!existsSync('.git')) {
    if (!revision?.trim()) throw Error('Supply the source revision for an export without Git metadata');
    return { revision, status: null };
  }
  const git = (...args) => execFileSync('git', ['--no-optional-locks', ...args], { encoding: 'utf8', windowsHide: true });
  const head = git('rev-parse', 'HEAD').trim();
  if (revision !== undefined && revision !== head) throw Error('Revision differs from checkout HEAD');
  return { revision: head, status: git('status', '--porcelain') };
}

export function recordCapture(directory, mode, source, probe) {
  if (probe) {
    const built = JSON.parse(readFileSync(join(probe, 'source.json'), 'utf8'));
    if (built.revision !== source.revision || built.status !== source.status)
      throw Error('Probe source differs from checkout. Run prepare.mjs again');
  }
  const note = source.status === null ? ' (working tree status unavailable)' : source.status ? ' (working tree changes)' : '';
  writeFileSync(join(directory, 'checkout-status'), source.status ?? 'unavailable\n');
  writeFileSync(join(directory, 'revision'), source.revision + note + ' (' + mode + ')\n');
}

if (import.meta.main) {
  const [directory, mode, revision, probe] = process.argv.slice(2);
  recordCapture(directory, mode, checkout(revision), probe);
}
