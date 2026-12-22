import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';
import { cleanupTiming, timingRows } from './watch-timing.mjs';

// Selected offsets in ns from each cleanup in watch-close-d443797b74.
const success = [
  [0, 'cleanup closed/0'], [1_100, 'arm 50 #118037'], [175_100, 'disarm #118037'],
  [241_600, 'cleanup-end closed/0', 1_995_916_200]
];
const failure = [
  [0, 'cleanup closed/0'], [2_399, 'arm 50 #118073'], [29_099, 'forced-sleep'],
  [50_101_900, 'expiry #118073'], [105_777_500, 'awake'], [105_940_600, 'disarm-expired #118073'],
  [106_843_900, 'cleanup-end closed/1', 1_887_192_900]
];

function measure(events) {
  // Earlier statement timers share the request ID and the 50 ms allowance.
  return cleanupTiming([[-2000, 'arm 50 #1'], [-1000, 'disarm #1'], ...events]
    .map(([ns, event, budget]) => ({ ns: 10_000_000_000_000_000n + BigInt(ns), event, budget })).reverse());
}

test('published WATCH rows agree with the selected monotonic marks', () => {
  const outcome = new URL('../../../../docs/specs/windows-storage-recovery-outcome.md', import.meta.url);
  const expected = timingRows(measure(success), measure(failure));
  assert.ok(readFileSync(outcome, 'utf8').includes(expected), 'Expected these rows in the outcome\n' + expected);
  assert.throws(() => timingRows(measure(failure), measure(success)), /successful control/);
});

test('rejects impossible nesting, missing marks, mixed serials and ambiguous timers', () => {
  for (const change of [
    rows => rows.at(-1)[0] = 105_287_000,
    rows => rows[4][0] = rows[5][0] + 1,
    rows => rows[3][1] = 'expiry #1',
    rows => rows[5][1] = 'disarm-expired #1',
    rows => rows.splice(2, 1),
    rows => rows.splice(3, 1),
    rows => rows.push([1200, 'arm 50 #2']),
    rows => rows.at(-1)[2] = -1
  ]) {
    const rows = structuredClone(failure);
    change(rows);
    assert.throws(() => measure(rows), assert.AssertionError);
  }
});
