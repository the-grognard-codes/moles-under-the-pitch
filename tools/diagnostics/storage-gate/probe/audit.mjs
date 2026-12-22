// Supplemental evidence only. Never write to the storage gate or replace its verdict.
import assert from 'node:assert/strict';
import { createReadStream, readFileSync } from 'node:fs';
import { join } from 'node:path';
import { createInterface } from 'node:readline';

const slots = ['C1', 'C2', 'S1', 'S2', 'S3'];
const spectators = slots.slice(2);
const move = /^(early|late)-move-\d+$/;

export function verify(rows, workload, complete) {
  const last = workload.fiveRecipientRevisions;
  assert.ok(last > 0 && workload.longCompleted, 'Long match incomplete');
  const repairs = [], attempts = [], failures = [], terminal = [];
  const bySlot = new Map(slots.map(slot => [slot, []]));
  const enqueued = new Map(), granted = new Map(), reloads = new Map();
  const moves = new Map(), fallbacks = new Map(), noticeGrants = new Map();
  let outsideTail = 0;
  for (const { id, slot, rev, stage, event } of rows) {
    const key = id + '/' + slot;
    if (/^(adapter-sql|commit-fallback|batch-grant|payload-send) /.test(event)) failures.push({ id, slot, rev, stage, event });
    if (/^(counted-failure|uncounted-failure|no-budget|attempt) /.test(event)) attempts.push({ id, slot, rev, stage, event });
    if (event === 'granted') granted.set(key, rev);
    if (event.startsWith('commit-fallback ')) fallbacks.set(key, rev);
    if (event === 'notice-grant-read') noticeGrants.set(key + '/' + stage, rev);
    if (event === 'notice-enqueued') {
      // Only direct notices may reuse a payload grant. A later notice needs its own read.
      const grant = stage === 'payload' ? granted.get(key) : noticeGrants.get(key + '/' + stage);
      assert.equal(grant, rev, key + ' ' + stage + ' notice grant');
    }
    if (event.endsWith('-enqueued')) enqueued.set(key + '/' + event, rev);
    if (stage !== 'client') continue;
    if (event === 'outside-tail') {
      assert.equal(rev, 100);
      outsideTail++;
    } else if (event === 'full-time') {
      terminal.push({ id, slot, rev });
    } else if (event === 'reloaded') {
      const source = id.replace(/-delivery-repair-\d+$/, '');
      assert.notEqual(source, id);
      assert.ok(!reloads.has(source + '/' + slot), 'Repeated repair ' + key);
      reloads.set(source + '/' + slot, { id, rev });
    } else {
      if (event === 'notice' || event === 'receipt') {
        if (event === 'receipt') assert.ok(!spectators.includes(slot), key + ' spectator receipt');
        repairs.push({ id, slot, rev, event });
      }
      if (move.test(id)) bySlot.get(slot).push({ id, rev, event });
    }
  }
  assert.equal(outsideTail, 1);
  if (complete) assert.equal(terminal.length, 594);
  for (const { id, slot, rev } of terminal) {
    assert.equal(enqueued.get(id + '/' + slot + '/watch-enqueued'), rev, id + ' terminal watch');
  }
  const frames = [];
  for (const [slot, observations] of bySlot) {
    assert.equal(observations.length, last, slot + ' revision count');
    let changes = 0;
    for (const [index, { id, rev, event }] of observations.entries()) {
      const key = id + '/' + slot;
      assert.equal(rev, index + 1, key + ' gap or duplicate');
      assert.ok(id.endsWith('-' + rev), key);
      if (!moves.has(rev)) moves.set(rev, id);
      assert.equal(moves.get(rev), id, key + ' request mismatch');
      assert.equal(enqueued.get(key + '/' + event + '-enqueued'), rev, key + ' enqueue');
      if (event === 'receipt') {
        assert.equal(fallbacks.get(key), rev, key + ' missing fallback');
      } else if (event !== 'notice') {
        assert.equal(event, spectators.includes(slot) ? 'change' : 'offer', key);
        assert.equal(granted.get(key), rev, key + ' grant');
      }
      if (event === 'change') changes++;
    }
    if (spectators.includes(slot)) {
      frames.push(changes);
      if (complete) for (const revision of [last, 1]) {
        const watches = terminal.filter(t => t.slot === slot && t.rev === revision);
        assert.equal(watches.length, 99, slot + ' terminal watches at ' + revision);
        assert.equal(new Set(watches.map(t => t.id)).size, 99);
      }
    }
  }
  assert.deepEqual(frames, workload.spectatorChangeFrames);
  assert.equal(workload.bothCoachesRead, true);
  assert.equal(workload.playableSlotReleased, true);
  assert.equal(workload.rows, last + 1);
  assert.equal(workload.receiptRows, last);
  assert.equal(repairs.length, reloads.size, 'Unpaired recovery');
  if (complete) assert.equal(repairs.length, workload.repairedDeliveries);
  for (const repair of repairs) {
    const reload = reloads.get(repair.id + '/' + repair.slot);
    assert.equal(reload?.rev, repair.rev, 'Reload diverged at ' + repair.id);
    repair.reload = reload.id;
    if (move.test(repair.id)) repair.next = bySlot.get(repair.slot)[repair.rev] ?? 'full-time';
  }
  return { last, frames, terminalWatches: terminal.length, outsideTail, repairs, attempts, failures };
}

if (import.meta.main) {
  const dir = process.argv[2];
  const read = file => readFileSync(join(dir, file), 'utf8');
  const workload = JSON.parse(read('workload.json'));
  const rows = [];
  const input = createInterface({ input: createReadStream(join(dir, 'trace.tsv')), crlfDelay: Infinity });
  for await (const line of input) {
    const fields = line.split('\t');
    assert.equal(fields.length, 9, 'Malformed diagnostic row');
    const [, , , , id, slot, revision, stage, event] = fields;
    if (stage === 'client' || /^(granted|notice-grant-read|.*-enqueued|adapter-sql|commit-fallback|batch-grant|payload-send|counted-failure|uncounted-failure|no-budget|attempt)\b/.test(event))
      rows.push({ id, slot, rev: Number(revision), stage, event });
  }
  const complete = read('java.exit').trim() === '0' && workload.completed === true;
  const evidence = verify(rows, workload, complete);
  const playback = JSON.parse(read('browser.json'));
  assert.equal(read('browser.exit').trim(), '0');
  assert.equal(playback.revision, evidence.last);
  assert.equal(playback.repaired, true);
  console.log(JSON.stringify({ complete, ...evidence }, null, 2));
  if (!complete) process.exitCode = 1;
}
