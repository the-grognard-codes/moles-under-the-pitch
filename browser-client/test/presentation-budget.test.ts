import assert from 'node:assert/strict';
import { test } from 'node:test';
import fixture from '../../ffb-server/src/test/resources/presentation-budget.json' with { type: 'json' };
import { groupedPlaybackBeats, playbackBeats } from '../src/pitch-playback.ts';
import { announcementReadingDuration } from '../src/match-announcements.ts';
import { ANNOUNCEMENT_CHAIN_GAP_MS, ANNOUNCEMENT_GAP_MS, DICE_EXIT_MS, DICE_GROUP_INTERVAL_MS, PLAYER_STEP_MS } from '../src/presentation-timing.ts';
import type { TranscriptRecord } from '../src/transcript-protocol.ts';

test('normal playback matches the server budget for a dodge, injury and chained splashes', () => {
  const beats = groupedPlaybackBeats(playbackBeats(fixture.record as unknown as TranscriptRecord));
  let duration = 0;
  for (const [index, beat] of beats.entries()) {
    if (beat.kind === 'dice' && !beat.dice.continuous) duration += DICE_GROUP_INTERVAL_MS;
    if (beat.kind === 'move') duration += PLAYER_STEP_MS;
    if (beat.kind === 'announcement') {
      duration += announcementReadingDuration(beat.announcement, 1) + DICE_EXIT_MS;
      duration += beats[index + 1]?.kind === 'announcement' ? ANNOUNCEMENT_CHAIN_GAP_MS : ANNOUNCEMENT_GAP_MS;
    }
  }
  assert.equal(duration, fixture.milliseconds);
});
