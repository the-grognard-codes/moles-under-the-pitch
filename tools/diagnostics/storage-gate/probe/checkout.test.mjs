import assert from 'node:assert/strict';
import { mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import test from 'node:test';
import { checkout, recordCapture } from './checkout.mjs';

test('checks the probe revision and working tree before labelling a capture', t => {
  const dir = mkdtempSync(join(tmpdir(), 'storage-source-'));
  t.after(() => rmSync(dir, { recursive: true }));
  const source = { revision: 'abc', status: ' M pom.xml\n' };
  writeFileSync(join(dir, 'source.json'), JSON.stringify(source));
  for (const stale of [{ ...source, revision: 'def' }, { ...source, status: '' }])
    assert.throws(() => recordCapture(dir, 'observe', stale, dir), /Probe source differs/);
  recordCapture(dir, 'observe', source, dir);
  assert.equal(readFileSync(join(dir, 'revision'), 'utf8'), 'abc (working tree changes) (observe)\n');
  assert.equal(readFileSync(join(dir, 'checkout-status'), 'utf8'), source.status);
  recordCapture(dir, 'stock', { revision: 'def', status: '' });
  assert.equal(readFileSync(join(dir, 'revision'), 'utf8'), 'def (stock)\n');
  assert.equal(readFileSync(join(dir, 'checkout-status'), 'utf8'), '');
});

test('requires an explicit revision in exports and labels the missing Git status', t => {
  const dir = mkdtempSync(join(tmpdir(), 'storage-export-'));
  const cwd = process.cwd();
  t.after(() => { process.chdir(cwd); rmSync(dir, { recursive: true }); });
  process.chdir(dir);
  assert.throws(() => checkout(), /Supply the source revision/);
  recordCapture(dir, 'stock', checkout('abc'));
  assert.equal(readFileSync('revision', 'utf8'), 'abc (working tree status unavailable) (stock)\n');
});
