import assert from 'node:assert/strict';
import test from 'node:test';
import { verify } from './audit.mjs';

function fixture() {
  const rows = [];
  const workload = {
    longCompleted: true, fiveRecipientRevisions: 101, spectatorChangeFrames: [101, 100, 101],
    repairedDeliveries: 3, bothCoachesRead: true, playableSlotReleased: true, rows: 102, receiptRows: 101
  };
  for (let rev = 1; rev <= 101; rev++) {
    const id = 'early-move-' + rev;
    for (const slot of ['C1', 'C2', 'S1', 'S2', 'S3']) {
      const delivery = { id, slot, rev, stage: 'payload' };
      const event = rev === 6 && slot === 'C1' ? 'receipt'
        : rev === 6 && ['C2', 'S2'].includes(slot) ? 'notice' : slot.startsWith('S') ? 'change' : 'offer';
      if (event !== 'receipt') rows.push({ ...delivery, event: 'granted' });
      if (event === 'notice' && slot === 'C2') {
        // A prior payload grant cannot authorize a pending notice. S2 gets a direct notice.
        delivery.stage = 'notice';
        rows.push({ ...delivery, event: 'notice-grant-read' });
      }
      if (event === 'receipt') rows.push({ ...delivery, stage: 'commit-grant', event: 'commit-fallback java.sql.SQLException' });
      rows.push({ ...delivery, event: event + '-enqueued' }, { ...delivery, stage: 'client', event });
      if (event === 'receipt' || event === 'notice') rows.push({
        ...delivery, id: id + '-delivery-repair-' + (slot === 'C1' ? 1 : slot === 'C2' ? 2 : 3), stage: 'client', event: 'reloaded'
      });
    }
  }
  rows.push({ id: 'early-move-100', rev: 100, slot: 'C2', stage: 'client', event: 'outside-tail' });
  for (const slot of ['S1', 'S2', 'S3']) for (const rev of [101, 1]) for (let n = 1; n <= 99; n++) {
    const watch = { id: slot + '-' + rev + '-' + n, rev, slot };
    rows.push({ ...watch, stage: 'terminal-grant', event: 'watch-enqueued' }, { ...watch, stage: 'client', event: 'full-time' });
  }
  return { rows, workload };
}

test('separates receipts, peer and spectator notices, and intentional playback', () => {
  const { rows, workload } = fixture();
  const result = verify(rows, workload, true);
  assert.deepEqual(result.repairs.map(r => [r.slot, r.event, r.next.rev, r.next.event]), [
    ['C1', 'receipt', 7, 'offer'], ['C2', 'notice', 7, 'offer'], ['S2', 'notice', 7, 'change']
  ]);
  assert.equal(result.terminalWatches, 594);
  assert.equal(result.outsideTail, 1);
});

test('rejects missing grants, wrong recipients, divergent revisions and incomplete verification', () => {
  for (const change of [
    ({ rows }) => rows.splice(rows.findIndex(r => r.event === 'granted'), 1),
    ({ rows }) => rows.splice(rows.findIndex(r => r.event === 'notice-grant-read'), 1),
    ({ rows }) => rows.find(r => r.event === 'notice-grant-read').stage = 'repair-notice',
    ({ rows }) => rows.splice(rows.findIndex(r => r.event === 'granted' && r.rev === 6 && r.slot === 'S2'), 1),
    ({ rows }) => rows.splice(rows.findIndex(r => r.event.startsWith('commit-fallback')), 1),
    ({ rows }) => rows.find(r => r.event === 'change-enqueued').rev++,
    ({ rows }) => rows.find(r => r.event === 'notice').slot = 'S3',
    ({ rows }) => rows.find(r => r.event === 'reloaded').rev++,
    ({ rows }) => rows.find(r => r.rev === 7 && r.event === 'offer').rev++,
    ({ rows }) => rows.pop(),
    ({ workload }) => workload.bothCoachesRead = false,
    ({ workload }) => workload.spectatorChangeFrames[1]++
  ]) {
    const data = fixture();
    change(data);
    assert.throws(() => verify(data.rows, data.workload, true), assert.AssertionError);
  }
});
