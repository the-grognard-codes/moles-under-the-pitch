export const computerSpeeds = [0.5, 0.75, 1, 1.5, 2];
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
