import type { PlaybackBeat } from './pitch-playback.ts';
import { ANNOUNCEMENT_CHAIN_GAP_MS, ANNOUNCEMENT_GAP_MS, BALL_STEP_MS, DICE_EXIT_MS, DICE_GROUP_INTERVAL_MS } from './presentation-timing.ts';
import { movementBeatMillis } from './provisional-movement.ts';

export function beatDelay(beat: Exclude<PlaybackBeat, { kind: 'announcement' }>, rate: number, reduced: boolean) {
  switch (beat.kind) {
    // Successful movement checks accompany the square without stopping the walk.
    case 'dice': return beat.dice.continuous ? 0 : DICE_GROUP_INTERVAL_MS / rate;
    case 'move': return movementBeatMillis(rate, reduced);
    case 'ball': return BALL_STEP_MS / rate;
    case 'block':
    case 'player': return 16;
  }
}

export function announcementTransition(rate: number, chained: boolean) {
  return {
    exit: DICE_EXIT_MS / rate,
    gap: (chained ? ANNOUNCEMENT_CHAIN_GAP_MS : ANNOUNCEMENT_GAP_MS) / rate,
  };
}
