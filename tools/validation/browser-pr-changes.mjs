import { appendFile } from 'node:fs/promises';
import { resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import { diffRequires } from './pr-diff.mjs';

const browserInputs = ['browser-client/', 'assets/', 'site/', 'ffb-server/', 'tools/validation/', '.github/workflows/'];

export function browserRequiredFor(path) {
  if (browserInputs.some(directory => path.startsWith(directory))) return true;
  if (/(^|\/)(package-lock\.json|npm-shrinkwrap\.json|pnpm-lock\.yaml|[^/]+\.lock)$/u.test(path)) return true;
  return !(path.startsWith('docs/') || path.startsWith('.notes/') || path.endsWith('.md'));
}

if (process.argv[1] && resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
  if (!process.env.GITHUB_OUTPUT) throw new Error('Missing workflow output file');
  const required = diffRequires(process.env.PR_BASE_SHA, process.env.PR_HEAD_SHA, browserRequiredFor);
  await appendFile(process.env.GITHUB_OUTPUT, `browser_required=${required}\n`);
}
