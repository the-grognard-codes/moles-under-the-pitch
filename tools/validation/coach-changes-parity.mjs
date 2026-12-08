import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';

import { assertV2Projection } from '../../browser-client/src/v2-projection.ts';
import { CoachChanges } from '../../browser-client/src/coach-changes.ts';
import { decodeSetupStateValue } from '../../browser-client/src/setup-protocol.ts';

// The Java test emits production wire frames alongside the fixture's independent role and transcript views.
for (const journey of JSON.parse(await readFile(process.argv[2], 'utf8'))) {
  const changes = new CoachChanges();
  changes.acceptPage([journey.baseline]);
  const watcher = new CoachChanges();
  watcher.acceptPage([journey.baseline]);
  for (const { record, offer, expected, recorded, spectator, publicView } of journey.moves) {
    assertV2Projection(offer);
    if (record) {
      assertV2Projection(record);
      const page = changes.record(record.matchId, record.record);
      assert.deepEqual(page.page.records[0], recorded);
    } else {
      assert.equal(changes.offer(offer.matchId, offer.revision, offer.patch), null);
      changes.acceptPage([recorded]);
    }
    if (spectator || publicView) {
      assertV2Projection(spectator);
      const publicHistory = watcher.record(spectator.matchId, spectator.record);
      assert.deepEqual(publicHistory.page.records[0], recorded);
      const publicState = watcher.offer(spectator.matchId, recorded.revision, spectator.status);
      assert.deepEqual(decodeSetupStateValue(publicState, true), decodeSetupStateValue(publicView, true));
    }
    const applied = changes.offer(offer.matchId, offer.revision, offer.patch);
    const actual = decodeSetupStateValue(applied, true);
    const reference = decodeSetupStateValue(expected, true);
    if (journey.sampledLater && actual.clock && reference.clock) {
      // Both reads sample the running turn independently. All other role and public fields must agree.
      const side = actual.clock.activeRole;
      assert.equal(side, reference.clock.activeRole);
      if (side) {
        const waiting = side === 'home' ? 'away' : 'home';
        assert.equal(actual.clock[waiting + 'ReserveMs'], reference.clock[waiting + 'ReserveMs']);
        assert.ok(actual.clock.turnElapsedMs <= reference.clock.turnElapsedMs);
        assert.ok(actual.clock[side + 'ReserveMs'] >= reference.clock[side + 'ReserveMs']);
      } else assert.deepEqual(actual.clock, reference.clock);
      assert.deepEqual({ ...actual, clock: reference.clock }, reference);
      continue;
    }
    assert.deepEqual(actual, reference);
  }
}
