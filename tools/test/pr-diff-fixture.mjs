import { execFileSync } from 'node:child_process';
import { mkdirSync, mkdtempSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { dirname, join } from 'node:path';

export function repository(t) {
  const cwd = mkdtempSync(join(tmpdir(), 'pr-changes-'));
  t.after(() => rmSync(cwd, { recursive: true, force: true }));
  const git = (...args) => execFileSync('git', args, { cwd, encoding: 'utf8' }).trim();
  git('init', '--quiet', '--initial-branch=main');
  git('config', 'user.name', 'Validation Test');
  git('config', 'user.email', 'validation@example.invalid');
  git('config', 'commit.gpgsign', 'false');
  git('config', 'core.autocrlf', 'false');
  const commit = (...paths) => {
    for (const path of paths) {
      const file = join(cwd, path);
      mkdirSync(dirname(file), { recursive: true });
      writeFileSync(file, 'test content\n');
    }
    git('add', '--all');
    git('commit', '--quiet', '--allow-empty', '-m', 'Test revision');
    return git('rev-parse', 'HEAD');
  };
  return { cwd, git, commit, base: commit() };
}
