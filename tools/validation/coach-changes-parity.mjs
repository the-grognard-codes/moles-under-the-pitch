import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';

import { assertV2Projection } from '../../browser-client/src/v2-projection.ts';
import { RecordedChanges } from '../../browser-client/src/recorded-changes.ts';
import { decodeMatchKeyframe, decodeMatchRecord } from '../../browser-client/src/match-record-protocol.ts';
import { readReplayRange } from '../../browser-client/src/replay-range.ts';
import { decodeSetupStateValue } from '../../browser-client/src/setup-protocol.ts';

const { journeys = [], replay } = JSON.parse(await readFile(process.argv[2], 'utf8'));
assert.ok(journeys.length || replay, 'Expected coach journeys or a format-4 replay fixture');

// The Java test emits production wire frames alongside the fixture's independent role and transcript views.
for (const journey of journeys) {
  const changes = new RecordedChanges();
  changes.acceptPage([journey.baseline]);
  const watcher = new RecordedChanges();
  watcher.acceptPage([journey.baseline]);
  for (const { record, offer, expected, recorded, spectator, publicView } of journey.moves) {
    assertV2Projection(offer);
    if (record) {
      assertV2Projection(record);
      const { history, driftPaths } = changes.record(record.matchId, record.record, record.keyframe);
      assert.deepEqual(driftPaths, []);
      assert.deepEqual(history.page.records[0], recorded);
    } else {
      assert.equal(changes.offer(offer.matchId, offer.revision, offer.patch), null);
      changes.acceptPage([recorded]);
    }
    if (spectator || publicView) {
      assertV2Projection(spectator);
      const { history, driftPaths } = watcher.record(spectator.matchId, spectator.record, spectator.keyframe);
      assert.deepEqual(driftPaths, []);
      assert.deepEqual(history.page.records[0], recorded);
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

if (replay) {
  const coachJourneys = journeys.map(({ baseline, moves }) => [baseline, ...moves.map(move => move.recorded)]);
  if (replay.coachRecords) coachJourneys.push(replay.coachRecords);
  await assertReplayText(replay, coachJourneys);
}

async function assertReplayText({ label, records, keyframes, history }, coachJourneys) {
  const raw = records.map(record => decodeMatchRecord(JSON.stringify(record)));
  const frames = keyframes.map(frame => decodeMatchKeyframe(JSON.stringify(frame)));
  const total = raw.length;
  const presented = [];
  assert.equal(frames[0]?.view.revision, 0, label);
  for (const [index, keyframe] of frames.entries()) {
    const start = keyframe.view.revision;
    const end = frames[index + 1]?.view.revision ?? total;
    const reads = {
      transcript: () => assert.fail('Expected format-4 replay'),
      records: async (cursor, limit) => {
        const seek = 'target' in cursor;
        if (seek) assert.equal(cursor.target, start);
        const from = seek ? start + 1 : cursor.from;
        const records = raw.slice(from, from + limit);
        return { formatVersion: 4, from, next: from + records.length, total, records, ...(seek && { keyframe }) };
      },
    };
    presented.push(...await readReplayRange(reads, total, start, end, history, true));
  }
  assert.equal(presented.length, total, label);
  assert.ok(coachJourneys.length, label);
  for (const coachRecords of coachJourneys) {
    assert.equal(coachRecords.length, total, label);
    for (const [index, record] of presented.entries()) {
      const coach = coachRecords[index];
      assert.deepEqual(
        { ...record, state: decodeSetupStateValue(record.state, true) },
        { ...coach, state: decodeSetupStateValue(coach.state, true) },
        `${label}, revision ${record.revision}`,
      );
    }
  }
}
