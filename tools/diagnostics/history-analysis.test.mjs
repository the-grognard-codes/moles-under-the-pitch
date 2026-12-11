import assert from 'node:assert/strict';
import { pathToFileURL } from 'node:url';
import { appendFileSync, mkdirSync, mkdtempDisposableSync, readFileSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { test } from 'node:test';
import { measurementStatistics } from './history-analysis.mjs';

test('state sync measurements report p99 only with at least 100 samples', () => {
  const values = Array.from({ length: 100 }, (_, index) => index + 1);
  assert.deepEqual(measurementStatistics([]), { count: 0, p50: null, p90: null, p99: null, max: null });
  assert.deepEqual(measurementStatistics(values.slice(0, 99)), { count: 99, p50: 50, p90: 90, p99: null, max: 99 });
  assert.deepEqual(measurementStatistics(values), { count: 100, p50: 50.5, p90: 90, p99: 99, max: 100 });
});

test('storage gate fingerprints the analyzer and shared helper on LF and CRLF checkouts', async context => {
  const directory = mkdtempDisposableSync(join(tmpdir(), 'history-analysis-'));
  context.after(() => directory.remove());
  const helper = 'history-analysis.mjs';
  const analyzer = 'storage-gate/report.mjs';
  const writeSources = lineEnding => {
    for (const source of [helper, analyzer]) {
      const content = readFileSync(new URL(source, import.meta.url), 'utf8');
      writeFileSync(join(directory.path, source), content.replace(/\r?\n/g, lineEnding));
    }
  };
  mkdirSync(join(directory.path, 'storage-gate'));
  writeSources('\n');
  const url = pathToFileURL(join(directory.path, analyzer));
  const { analyzerSourceSha256 } = await import(pathToFileURL(join(directory.path, helper)));
  const hash = analyzerSourceSha256(url);
  assert.match(hash, /^[a-f0-9]{64}$/);
  writeSources('\r\n');
  assert.equal(analyzerSourceSha256(url), hash);
  for (const source of [helper, analyzer]) {
    writeSources('\n');
    appendFileSync(join(directory.path, source), '\n// changed source\n');
    assert.notEqual(analyzerSourceSha256(url), hash);
  }
});
