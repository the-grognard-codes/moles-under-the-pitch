// Read-only comparison of the adjacent S1 and S2 WATCH requests in a watch-close control.
import assert from 'node:assert/strict';
import { createReadStream } from 'node:fs';
import { join } from 'node:path';
import { createInterface } from 'node:readline';

const ms = ns => (Number(ns) / 1e6).toFixed(3);

export function cleanupTiming(rows) {
  const one = pattern => {
    const matches = rows.filter(row => pattern.test(row.event));
    assert.equal(matches.length, 1, 'Expected one ' + pattern);
    return matches[0];
  };
  const start = one(/^cleanup /);
  const end = one(/^cleanup-end /);
  assert.ok(Number.isSafeInteger(end.budget) && end.budget >= 0, 'Missing cleanup-end budget');
  // Statement and result set closes also arm 50 ms timers. Only the connection arm belongs here.
  const arms = rows.filter(row => row.ns >= start.ns && row.ns <= end.ns && row.event.startsWith('arm '));
  assert.equal(arms.length, 1, 'Ambiguous cleanup timer');
  const [arm] = arms;
  assert.match(arm.event, /^arm 50 #\d+$/);
  const serial = arm.event.split('#')[1];
  const disarm = one(new RegExp('^disarm(-expired)? #' + serial + '$'));
  assert.ok(arm.ns <= disarm.ns && disarm.ns <= end.ns, 'Timer outside cleanup');
  const expired = disarm.event.startsWith('disarm-expired ');
  let sleep = null, expiry = null;
  if (expired) {
    const fired = one(new RegExp('^expiry #' + serial + '$'));
    const paused = one(/^forced-sleep$/);
    const awake = one(/^awake$/);
    assert.ok(arm.ns <= fired.ns && fired.ns <= disarm.ns, 'Expiry outside timer');
    assert.ok(arm.ns <= paused.ns && paused.ns <= awake.ns && awake.ns <= disarm.ns, 'Sleep outside timer');
    expiry = ms(fired.ns - arm.ns);
    sleep = ms(awake.ns - paused.ns);
  } else {
    assert.ok(!rows.some(row => /^(forced-sleep|awake|expiry )/.test(row.event)), 'Unexpected expiry or sleep');
  }
  return { serial, cleanup: ms(end.ns - start.ns), timer: ms(disarm.ns - arm.ns), sleep, expiry, remaining: ms(end.budget) };
}

export function timingRows(control, forced) {
  assert.ok(control.expiry === null && forced.expiry !== null, 'Expected a successful control and a forced expiry');
  return `| Connection cleanup | ${control.cleanup} | ${forced.cleanup} |
| 50 ms timer serial / arm to disarm | ${control.serial} / ${control.timer} | ${forced.serial} / ${forced.timer} |
| Arm to expiry | No expiry | ${forced.expiry} |
| Forced sleep | None | ${forced.sleep} |
| Remaining at cleanup end | ${control.remaining} | ${forced.remaining} |`;
}

if (import.meta.main) {
  const [dir, success, failure] = process.argv.slice(2);
  assert.ok(success && failure && success !== failure, 'Supply the capture directory and S1 and S2 request IDs');
  const grants = new Map([[success, []], [failure, []]]);
  const revisions = new Set();
  const input = createInterface({ input: createReadStream(join(dir, 'trace.tsv')), crlfDelay: Infinity });
  for await (const line of input) {
    const [ns, , remaining, , id, slot, revision, stage, event] = line.split('\t');
    if (!grants.has(id) || stage !== 'terminal-grant') continue;
    assert.equal(slot, id === success ? 'S1' : 'S2');
    assert.match(revision, /^\d+$/);
    revisions.add(revision);
    grants.get(id).push({ ns: BigInt(ns), budget: remaining ? Number(remaining) : NaN, event });
  }
  assert.equal(revisions.size, 1, 'Expected terminal grants for the same revision');
  console.log(timingRows(cleanupTiming(grants.get(success)), cleanupTiming(grants.get(failure))));
}
