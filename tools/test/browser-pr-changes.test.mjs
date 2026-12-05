import assert from 'node:assert/strict';
import { execFileSync } from 'node:child_process';
import { readFileSync } from 'node:fs';
import { join } from 'node:path';
import { test } from 'node:test';
import { fileURLToPath } from 'node:url';
import { browserRequiredFor } from '../validation/browser-pr-changes.mjs';
import { repository } from './pr-diff-fixture.mjs';

test('requires the suite for browser dependencies, workflows, lockfiles and unfamiliar paths', () => {
  for (const path of [
    'browser-client/src/play-entry.tsx', 'assets/game/README.md', 'site/updates.json',
    'ffb-server/src/main/java/com/fumbbl/ffb/server/local/BrowserMatchSocket.java',
    'ffb-common/pom.xml', 'tools/validation/browser-suites.mjs', '.github/workflows/browser-validation.yml',
    'deployment/firebase/package-lock.json', 'docs/example/yarn.lock', 'new-component/config.json',
  ]) assert.equal(browserRequiredFor(path), true, path);
});

test('classifies the complete PR and writes the workflow output, defaulting to verification on uncertainty', t => {
  const { base, cwd, commit, git } = repository(t);
  const docs = commit('README.md', 'docs/specs/guide.txt', '.notes/review.md');
  const browser = commit('browser-client/src/feature.ts');
  const mixed = commit('docs/extra.md');
  git('mv', 'browser-client/src/feature.ts', 'docs/feature.md');
  const renamed = commit();
  const classifier = fileURLToPath(new URL('../validation/browser-pr-changes.mjs', import.meta.url));
  for (const [before, after, expected] of [
    [base, docs, false], [docs, mixed, true], [mixed, renamed, true],
    [browser, browser, true], ['missing', docs, true], ['1'.repeat(40), docs, true],
  ]) {
    const output = join(cwd, `output-${before}-${after}`);
    const env = { ...process.env, PR_BASE_SHA: before, PR_HEAD_SHA: after, GITHUB_OUTPUT: output };
    execFileSync(process.execPath, [classifier], { cwd, env });
    assert.equal(readFileSync(output, 'utf8'), `browser_required=${expected}\n`);
  }
});
