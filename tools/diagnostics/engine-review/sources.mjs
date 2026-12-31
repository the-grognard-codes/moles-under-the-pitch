import { execFile, execFileSync } from 'node:child_process';
import { promisify } from 'node:util';

const run = promisify(execFile);
const roots = ['ffb-common', 'ffb-match-worker', 'ffb-teams', 'ffb-teams-bb2025', 'ffb-server', 'ffb-statetest', 'ffb-tools'];

function git(args, input) {
  return execFileSync('git', args, { input, maxBuffer: 128 * 1024 * 1024 });
}

function revision(ref) {
  return git(['rev-parse', '--verify', '--end-of-options', ref + '^{commit}']).toString().trim();
}

export function revisions(end, start) {
  if (git(['rev-parse', '--is-shallow-repository']).toString().trim() === 'true') {
    throw new Error('Use a full clone for churn measurements.');
  }
  const from = revision(start);
  const to = revision(end);
  git(['merge-base', '--is-ancestor', from, to]);
  return { git: git(['--version']).toString().trim(), node: process.version, start: from, end: to };
}

function scope(path) {
  if (path.includes('/src/test/') || path.startsWith('ffb-statetest/')) return 'tests';
  return path.startsWith('ffb-tools/') ? 'tooling' : 'production';
}

// Read the exact blobs in one process. Git reports byte lengths, including CRs in stored CRLF.
export function sources(end) {
  const tree = git(['ls-tree', '-rz', end, '--', ...roots]).toString().split('\0');
  const files = [];
  for (const entry of tree) {
    const [metadata, path] = entry.split('\t');
    if (!path || !/^[^/]+\/src\/(main|test)\/java\/.+\.java$/.test(path)) continue;
    files.push({ path, scope: scope(path), oid: metadata.split(' ')[2] });
  }
  if (!files.length) throw new Error('No reactor Java sources found. Run from the repository root.');
  const data = git(['cat-file', '--batch'], files.map(file => file.oid + '\n').join(''));
  let offset = 0;
  return files.map(({ path, scope, oid }) => {
    const headerEnd = data.indexOf(10, offset);
    const [id, type, size] = data.toString('ascii', offset, headerEnd).split(' ');
    if (id !== oid || type !== 'blob') throw new Error(`Unexpected Git object at ${path}`);
    offset = headerEnd + 1;
    const text = data.toString('utf8', offset, offset + Number(size)).replace(/\r\n?/g, '\n');
    offset += Number(size) + 1;
    return { path, scope, text };
  });
}

// Only ask for path history on candidates. A union of merge diffs alone overcounts
// merges that Git simplifies away when following a single path.
export async function history({ start, end }, files) {
  const range = `${start}..${end}`;
  const changed = new Set(git(['log', '--full-history', '-m', '--no-renames', '--format=',
    '--name-only', '-z', range, '--', ...roots]).toString().split('\0'));
  const candidates = files.filter(file => changed.has(file.path));
  const commits = new Map();
  async function worker() {
    while (candidates.length) {
      const { path } = candidates.pop();
      const { stdout } = await run('git', ['rev-list', '--no-renames', range, '--', path]);
      commits.set(path, stdout.trim().split('\n').filter(Boolean));
    }
  }
  await Promise.all(Array.from({ length: 6 }, worker));
  return commits;
}
