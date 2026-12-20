import timing from '../../ffb-server/src/main/resources/match/presentation-timing.json' with { type: 'json' };

export const announcementReadingMs = timing.readingMs;
export const LIVE_CATCHUP_THRESHOLD = 8;
export const LIVE_CATCHUP_RATE = 4;
export const PLAYER_STEP_MS = timing.PLAYER_STEP_MS;
export const BALL_STEP_MS = timing.BALL_STEP_MS;
export const DICE_GROUP_INTERVAL_MS = timing.DICE_GROUP_INTERVAL_MS;
export const DICE_ANIMATION_MS = 310;
// Pitch presentation uses the approved 0.5x pace; native tumble geometry stays intact.
export const PITCH_DICE_ROLL_MS = 620;
export const DICE_ENTRANCE_MS = 200;
export const DICE_EXIT_MS = timing.DICE_EXIT_MS;
export const ANNOUNCEMENT_GAP_MS = timing.ANNOUNCEMENT_GAP_MS;
export const ANNOUNCEMENT_CHAIN_GAP_MS = timing.ANNOUNCEMENT_CHAIN_GAP_MS;
export const KICKOFF_DICE_RETENTION_MS = PITCH_DICE_ROLL_MS + 1000 - DICE_ENTRANCE_MS;
export const DICE_RETENTION_MS = 2400;
export const EMPHASIZED_DICE_RETENTION_MS = 4800;

/** Live cadence is fixed; only replay exposes a speed control. */
export function playbackRate(speed: number, mode: 'live' | 'replay'): number {
  return mode === 'replay' && Number.isFinite(speed) && speed > 0 ? speed : 1;
}
