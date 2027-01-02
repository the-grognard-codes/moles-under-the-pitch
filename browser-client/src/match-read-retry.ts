const permanentFailures = new Set(['AUTHORIZATION', 'NOT_FOUND', 'VIEW_UNAVAILABLE', 'REPLAY_UNSUPPORTED',
  'RELOAD_REQUIRED', 'MATCH_ABANDONED', 'INVALID_REQUEST', 'MALFORMED_MESSAGE', 'RECOVERY_UNSUPPORTED',
  'RECOVERY_CORRUPT', 'SNAPSHOT_UNSUPPORTED', 'SESSION_UNAVAILABLE']);

export function isPermanentReadFailure(code: string) {
  return permanentFailures.has(code);
}

export class ReadBackoff {
  attempts = 0;

  nextDelay() {
    const delay = Math.min(5000, 250 * 2 ** Math.min(this.attempts, 5));
    this.attempts++;
    return delay;
  }

  reset() { this.attempts = 0; }
}
