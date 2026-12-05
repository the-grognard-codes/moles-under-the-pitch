import { appendFile } from 'node:fs/promises';
import { resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import { diffRequires } from './pr-diff.mjs';

const updateHistory = new Set(['site/updates.json', 'site/src/development/index.html']);

export function javaRequiredFor(path) {
  if (path.startsWith('site/')) return !updateHistory.has(path);
  // The shard workflow scans Java sources across the checkout, including archived sources.
  return /\.java$/iu.test(path) ||
    path.startsWith('tools/') ||
    path.startsWith('.github/workflows/') ||
    // Bootstrap can use its audit ZIP from this directory on a cold cache.
    path.startsWith('.notes/overhaul-analysis/verification/') ||
    !(path.startsWith('docs/') || path.startsWith('.notes/') || path.endsWith('.md'));
}

export function requiresJava(base, head, cwd) {
  return diffRequires(base, head, javaRequiredFor, cwd);
}

if (process.argv[1] && resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
  if (!process.env.GITHUB_OUTPUT) throw new Error('Missing workflow output file');
  const javaRequired = requiresJava(process.env.PR_BASE_SHA, process.env.PR_HEAD_SHA);
  await appendFile(process.env.GITHUB_OUTPUT, `java_required=${javaRequired}\n`);
  console.log(javaRequired
    ? 'Java required. The pull request diff needs verification or could not be determined.'
    : 'Java not required for the complete pull request diff.');
}
