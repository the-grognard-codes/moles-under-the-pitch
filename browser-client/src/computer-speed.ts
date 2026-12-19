import timing from '../../ffb-server/src/main/resources/match/presentation-timing.json' with { type: 'json' };

export const computerSpeeds = Object.values(timing.computerSpeeds);
export type ComputerSpeedControl = { speed: number; change: (speed: number) => void };

const key = 'mutp.computerSpeed';
export function savedComputerSpeed() {
  try {
    const speed = Number(localStorage.getItem(key));
    return computerSpeeds.includes(speed) ? speed : 1;
  } catch { return 1; }
}

export function rememberComputerSpeed(speed: number) {
  try { localStorage.setItem(key, String(speed)); } catch { /* Storage can be disabled. */ }
}
