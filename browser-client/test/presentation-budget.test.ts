import assert from 'node:assert/strict';
import { test } from 'node:test';
import fixture from '../../ffb-server/src/test/resources/presentation-budget.json' with { type: 'json' };
import scatter from '../../ffb-server/src/test/resources/presentation-scatter.json' with { type: 'json' };
import { groupedPlaybackBeats, playbackBeats } from '../src/pitch-playback.ts';
import { announcementReadingDuration } from '../src/match-announcements.ts';
import { announcementTransition, beatDelay } from '../src/playback-delays.ts';
import type { TranscriptRecord } from '../src/transcript-protocol.ts';

for (const scenario of [fixture, scatter]) {
  const ball = 'initialBall' in scenario ? scenario.initialBall : undefined;
  const description = ball ? 'three-square scatter' : 'dodge, movement, injury and chained splashes';
  test('normal playback matches the server budget for ' + description, () => {
    const beats = groupedPlaybackBeats(playbackBeats(scenario.record as unknown as TranscriptRecord, ball));
    if (ball) assert.deepEqual(beats.map(beat => beat.kind), ['dice', 'ball', 'dice', 'ball', 'dice', 'ball']);
    const duration = beats.reduce((elapsed, beat, index) => {
      if (beat.kind !== 'announcement') return elapsed + beatDelay(beat, 1, false);
      const { exit, gap } = announcementTransition(1, beats[index + 1]?.kind === 'announcement');
      return elapsed + announcementReadingDuration(beat.announcement, 1) + exit + gap;
    }, 0);
    assert.equal(duration, scenario.milliseconds);
  });
}
