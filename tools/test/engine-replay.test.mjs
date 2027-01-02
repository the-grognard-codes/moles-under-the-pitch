import assert from 'node:assert/strict';
import { mkdir, mkdtemp, readFile, rm, writeFile } from 'node:fs/promises';
import { join } from 'node:path';
import test from 'node:test';
import { gunzipSync, gzipSync } from 'node:zlib';

import { adapter, corpus } from '../validation/engine-replay.mjs';
import { readCorpus } from '../validation/engine-replay-reader.mjs';

async function copy(t) {
  await mkdir('.tools', { recursive: true });
  const dir = await mkdtemp('.tools/recorded-match-');
  t.after(() => rm(dir, { recursive: true, force: true }));
  for (const file of ['inputs.jsonl', 'expected.jsonl.gz', 'manifest.json'])
    await writeFile(join(dir, file), await readFile(join(corpus, file)));
  return dir;
}

async function alter(dir, file, index, mutate) {
  const path = join(dir, file);
  const data = await readFile(path);
  const gzip = file.endsWith('.gz');
  const lines = (gzip ? gunzipSync(data) : data).toString().split('\n');
  const row = JSON.parse(lines[index]);
  mutate(row);
  lines[index] = JSON.stringify(row);
  const text = lines.join('\n');
  await writeFile(path, gzip ? gzipSync(text) : text);
}

test('the independent reader verifies the complete match, including both kinds of continuation', async () => {
  const match = await readCorpus(corpus);
  assert.deepEqual([match.decisions, match.draws, match.faces, match.records, match.keyframes, match.score],
    [932, 284, 397, 929, 30, [0, 1]]);
  assert.equal(match.staged, 4);
  assert.equal(match.confirmations, 1);
  assert.equal(match.reactions, 8);
  assert.ok(match.rerolls > 0);
});

for (const [field, value] of [['schema', 2], ['ruleset', 'unsupported'], ['catalog', 'unknown'], ['format', 3]]) {
  test(`unsupported ${field} fails before the first event`, async t => {
    const dir = await copy(t);
    await alter(dir, 'inputs.jsonl', 0, row => { row[field] = value; });
    await assert.rejects(readCorpus(dir), /Unsupported schema/);
  });
}

test('stage and draw cursors must agree with ordered events', async t => {
  const dir = await copy(t);
  await alter(dir, 'inputs.jsonl', 667, event => { event.stage = 0; });
  await assert.rejects(readCorpus(dir), /decision 666 revision 664 stage 1 draw/);
  await alter(dir, 'inputs.jsonl', 1, event => { event.draws.reverse(); });
  await assert.rejects(readCorpus(dir), /decision 0 revision -1 stage 0 draw 0/);
});

test('checkpoint event is an integer and its draw cursor must match the previous commit', async t => {
  const dir = await copy(t);
  await alter(dir, 'inputs.jsonl', 0, row => { row.checkpoint.event = '466'; });
  await assert.rejects(readCorpus(dir), /Invalid checkpoint event/);
  await alter(dir, 'inputs.jsonl', 0, row => { row.checkpoint = { event: 1, revision: 0, draw: 2 }; });
  await assert.rejects(readCorpus(dir), /decision 1 revision 0 stage 0 draw 3/);
});

test('the reader checks the decision receipt independently of the accepted request', async t => {
  const dir = await copy(t);
  await alter(dir, 'expected.jsonl.gz', 1, row => { row.reply.type = 'changed'; });
  await assert.rejects(readCorpus(dir), /decision 1 revision 0 stage 0 draw 3: .*changed/s);
});

test('the manifest covers both streams but the seed is only provenance', async t => {
  const dir = await copy(t);
  await alter(dir, 'manifest.json', 0, row => { row.seed = 1234567; });
  assert.deepEqual(await readCorpus(dir), await readCorpus(corpus));
  if (process.env.FFB_REPLAY_INTEGRATION === '1') {
    const result = JSON.parse(await adapter(['replay', dir, '0', '0']));
    assert.deepEqual([result.decisions, result.draws], [932, 284]);
  }
  await alter(dir, 'manifest.json', 0, row => { row.sha256 = '0'.repeat(64); });
  await assert.rejects(readCorpus(dir), /Corpus digest mismatch/);
});

// Bypass the outer integrity check deliberately so each mutation reaches the real engine boundary.
if (process.env.FFB_REPLAY_INTEGRATION === '1') {
  for (const [name, event, mutate, message, output] of [
    ['coach request', 1, e => { e.request.optionId = 'tails'; }, /output.accepted.optionId expected "heads", got "tails"/],
    ['purpose', 0, e => { e.draws[0].purpose = 'charge'; }, /draw 0 expected .*charge.*got .*fanFactor/],
    ['count', 0, e => { e.draws[2].count = 1; }, /draw 2 expected .*"count":1.*got .*"count":2/],
    ['valid but different result', 0, e => { e.draws[0].results[0] = 1; }, /draw 0 expected result\[0\] 2, got 1/],
    ['invalid result', 0, e => { e.draws[0].results[0] = 4; }, /draw 0 expected result 1..3, got 4/],
    ['missing draw', 0, e => { e.draws.pop(); }, /draw 2 expected end of draws, got .*weather/],
    ['extra draw', 0, e => { e.draws.push({ ...e.draws[0], index: 3 }); }, /draw 3 expected .*got end of decision/],
    ['reordered draws', 0, e => { e.draws.reverse(); }, /draw 0 expected .*weather.*got .*fanFactor/],
    ['offer', 0, e => { e.offers.away.prompt.options.reverse(); }, /output.offers.away.prompt.options\[0\]/, true],
    ['record', 1, e => { e.record.at++; }, /output.record.at expected 1700000000101, got 1700000000100/, true],
    ['missing turnover', 86, e => { e.record.presentation.splice(2, 1); },
      /output.record.presentation\[2\]/, true],
    ['duplicate turn start', 5, e => { e.record.presentation.splice(4, 0, e.record.presentation[4]); },
      /output.record.presentation\[5\]/, true],
    ['reordered cleanup and turnover', 86, e => { const m = e.record.presentation; [m[1], m[2]] = [m[2], m[1]]; },
      /output.record.presentation\[1\]/, true],
    ['keyframe', 0, e => { e.keyframe.view.homeScore++; }, /output.keyframe.view.homeScore/, true],
  ]) {
    test(`Java stops at the first changed ${name} and publishes no timings`, async t => {
      const dir = await copy(t);
      await alter(dir, output ? 'expected.jsonl.gz' : 'inputs.jsonl', output ? event : event + 1, mutate);
      await assert.rejects(adapter(['replay', dir, '0', '1']), error => {
        assert.equal(error.stdout, '');
        assert.match(error.stderr, new RegExp(`decision ${event} revision ${event - 1} stage 0 draw`));
        assert.match(error.stderr, message);
        return true;
      });
    });
  }
}
