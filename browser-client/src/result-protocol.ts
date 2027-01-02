import { parseUniqueJson } from './saved-team-protocol.ts';
import { kickoffCodes, weatherCodes } from './match-announcements.ts';
import type { SetupState } from './setup-protocol.ts';

export type MatchResultCode = 'ACCEPTED' | 'RECOVERY_UNSUPPORTED' | 'NOT_FOUND' | 'NOT_COMPLETED' | 'REPLAY_UNSUPPORTED' | 'PERSISTENCE_FAILED' | 'INVALID_REQUEST' | 'AUTHENTICATION_REQUIRED' | 'SNAPSHOT_UNSUPPORTED' | 'RECOVERY_CORRUPT';
export type MatchResultMetadata = { formatVersion: 4; engineVersion: string; ruleset: 'BB2025'; catalogVersion: string; presetId: 'human-exhibition-1150' | 'exhibition-1150'; presetVersion: string; matchId: string; homeScore: number; awayScore: number; finalRevision: number; eventCount: number };
export type ReplayEvent = { revision: number; kind: string; state: SetupState };
export type ReplayTurn = { revision: number; half: number; actor: 'home' | 'away'; number: number };
type AnnouncementText = { headline: string; reason: string };
export type ReplayHistoryInfo = { turns: ReplayTurn[]; homeName: string; awayName: string; players?: Record<string, string>;
  announcements?: Record<'kickoff' | 'weather', Record<string, AnnouncementText>> };
export type MatchResultResponse = { version: 1; type: 'matchResult'; requestId: string | null; code: MatchResultCode; result: MatchResultMetadata | null; history?: ReplayHistoryInfo };
const codes = new Set<MatchResultCode>(['ACCEPTED', 'RECOVERY_UNSUPPORTED', 'NOT_FOUND', 'NOT_COMPLETED', 'REPLAY_UNSUPPORTED', 'PERSISTENCE_FAILED', 'INVALID_REQUEST', 'AUTHENTICATION_REQUIRED', 'SNAPSHOT_UNSUPPORTED', 'RECOVERY_CORRUPT']);
const uuid = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/;
function object(value: unknown, keys: string[]) { if (!value || typeof value !== 'object' || Array.isArray(value)) throw Error('Expected object'); const result = value as Record<string, unknown>; if (Object.keys(result).length !== keys.length || keys.some(key => !Object.hasOwn(result, key))) throw Error('Unexpected fields'); return result; }
function text(value: unknown, maximum = 100): asserts value is string { if (typeof value !== 'string' || !value || value.length > maximum) throw Error('Invalid text'); }
function integer(value: unknown, maximum = 5_000_000): asserts value is number { if (!Number.isSafeInteger(value) || (value as number) < 0 || (value as number) > maximum) throw Error('Invalid integer'); }
export function decodeMatchResult(json: string): MatchResultResponse {
  if (new TextEncoder().encode(json).length > 65536) throw Error('Response too large'); const parsed = parseUniqueJson(json);
  const hasHistory = !!parsed && typeof parsed === 'object' && Object.hasOwn(parsed, 'history');
  const response = object(parsed, ['version', 'type', 'requestId', 'code', 'result', 'event', ...(hasHistory ? ['history'] : [])]);
  if (response.version !== 1 || response.type !== 'matchResult' || (response.requestId !== null && (typeof response.requestId !== 'string' || !response.requestId || response.requestId.length > 100)) || typeof response.code !== 'string' || !codes.has(response.code as MatchResultCode)) throw Error('Invalid match result response');
  if (response.event !== null) throw Error('Unexpected inline replay event');
  if (response.code !== 'ACCEPTED' && response.result !== null) throw Error('Inconsistent result response'); if (response.code === 'ACCEPTED' && response.result === null) throw Error('Missing result metadata');
  let result: MatchResultMetadata | null = null;
  if (response.result !== null) { const value = object(response.result, ['formatVersion', 'engineVersion', 'ruleset', 'catalogVersion', 'presetId', 'presetVersion', 'matchId', 'homeScore', 'awayScore', 'finalRevision', 'eventCount']); const current = value.catalogVersion === 'bb2025-exhibition-2026-09-25.1' && value.presetId === 'exhibition-1150'; const historical = ['bb2025-human-2026-09-08.1', 'bb2025-human-2026-09-24.1', 'bb2025-human-2026-09-25.1'].includes(value.catalogVersion as string) && value.presetId === 'human-exhibition-1150'; if (value.formatVersion !== 4 || typeof value.engineVersion !== 'string' || !value.engineVersion.trim() || value.engineVersion.length > 100 || value.ruleset !== 'BB2025' || !(current || historical) || value.presetVersion !== value.catalogVersion) throw Error('Unsupported result metadata'); text(value.matchId, 36); if (!uuid.test(value.matchId)) throw Error('Invalid match id'); integer(value.homeScore, 100); integer(value.awayScore, 100); const max = 2_147_483_647; integer(value.finalRevision, max - 1); integer(value.eventCount, max); if (value.eventCount !== value.finalRevision + 1) throw Error('Invalid event count'); result = value as MatchResultMetadata; }
  if (hasHistory && result === null) throw Error('Unexpected replay history');
  const history = hasHistory ? decodeHistory(response.history, result!) : undefined;
  return { version: 1, type: 'matchResult', requestId: response.requestId as string | null,
    code: response.code as MatchResultCode, result, ...(history && { history }) };
}

function decodeHistory(source: unknown, result: MatchResultMetadata): ReplayHistoryInfo {
  const info = object(source, ['turns', 'homeName', 'awayName', 'players', 'announcements']);
  for (const name of [info.homeName, info.awayName]) if (typeof name !== 'string' || name.length > 100) throw Error('Invalid team name');
  if (!Array.isArray(info.turns) || info.turns.length > 36) throw Error('Invalid turn index');
  let previous = 0;
  const seen = new Set<string>();
  for (const turn of info.turns) {
    const entry = object(turn, ['revision', 'half', 'actor', 'number']);
    integer(entry.revision, result.finalRevision);
    integer(entry.half, 2);
    integer(entry.number, 8);
    const key = `${entry.half}:${entry.actor}:${entry.number}`;
    if (entry.revision <= previous || entry.half < 1 || (entry.actor !== 'home' && entry.actor !== 'away') || seen.has(key))
      throw Error('Invalid turn boundary');
    seen.add(key);
    previous = entry.revision;
  }
  if (!info.players || typeof info.players !== 'object' || Array.isArray(info.players) || Object.keys(info.players).length > 32)
    throw Error('Invalid replay roster');
  for (const [id, name] of Object.entries(info.players)) { text(id, 200); text(name); }
  const catalogue = object(info.announcements, ['kickoff', 'weather']);
  for (const [kind, codes] of [['kickoff', kickoffCodes], ['weather', weatherCodes]] as const) {
    for (const value of Object.values(object(catalogue[kind], codes))) {
      const entry = object(value, ['headline', 'reason']);
      text(entry.headline);
      text(entry.reason, 1000);
    }
  }
  return info as ReplayHistoryInfo;
}
