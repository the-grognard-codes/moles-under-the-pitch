import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';

import { CoachChanges } from '../../browser-client/src/coach-changes.ts';
import { decodeSetupStateValue } from '../../browser-client/src/setup-protocol.ts';

// The Java test emits production wire frames alongside the fixture's independent role and transcript views.
for (const journey of JSON.parse(await readFile(process.argv[2], 'utf8'))) {
  const changes = new CoachChanges();
  changes.acceptPage([journey.baseline]);
  const watcher = new CoachChanges();
  watcher.acceptPage([journey.baseline]);
  for (const { record, offer, expected, recorded, spectator, publicView } of journey.moves) {
    const page = changes.record(record.matchId, record.record);
    assert.deepEqual(page.page.records[0], recorded);
    const publicHistory = watcher.record(spectator.matchId, spectator.record);
    assert.deepEqual(publicHistory.page.records[0], recorded);
    const publicState = watcher.offer(spectator.matchId, recorded.revision, spectator.status);
    assert.deepEqual(decodeSetupStateValue(publicState, true), decodeSetupStateValue(publicView, true));
    const applied = changes.offer(offer.matchId, offer.revision, offer.patch);
    assert.deepEqual(decodeSetupStateValue(applied, true), decodeSetupStateValue(expected, true));
  }
}
