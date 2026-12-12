import { decodeTeamColors, type TeamColors } from './team-colors.ts';
import { parseUniqueJson } from './saved-team-protocol.ts';

export type MatchRole = 'home' | 'away';
export type PreparedMatchCode = 'ACCEPTED' | 'AUTHORIZATION' | 'AUTHENTICATION_REQUIRED' | 'NOT_FOUND' | 'CONFLICT' | 'STALE_REVISION' | 'STALE_TEAM_REVISION' | 'INCOMPATIBLE_TEAM' | 'VALIDATION_FAILED' | 'MIGRATION_REQUIRED' | 'VERSION_UNAVAILABLE' | 'UNSUPPORTED_VERSION' | 'INVALID_REQUEST' | 'INVITATION_REQUIRED' | 'SEAT_OCCUPIED' | 'MATCH_OUTCOME_UNKNOWN' | 'SNAPSHOT_UNSUPPORTED' | 'REPLAY_UNSUPPORTED' | 'PERSISTENCE_FAILED' | 'REQUEST_ID_REUSED' | 'MALFORMED_MATCH_REQUEST' | 'ALREADY_ACTIVATED' | 'MATCH_QUARANTINED' | 'ACTIVATION_LIMIT' | 'RETENTION_LIMIT' | 'STORAGE_UNAVAILABLE' | 'MATCH_NOT_READY' | 'RECOVERY_UNSUPPORTED' | 'RECOVERY_CORRUPT' | 'RECOVERY_LIMIT';
export type FrozenMember = { colors?: TeamColors; role: MatchRole; sourceTeamId: string; sourceDocumentVersion: number; ruleset: 'BB2025'; catalogVersion: string; rosterId: string; presetId: string; presetVersion: string; teamName?: string; validation: { valid: boolean; total: number | null; budget: number; skillPoints: number; messages: { code: string; path: string; text: string }[] }; roster: { captainId: string | null; resources: Record<string, number>; players: { id: string; slot: number; jerseyNumber?: number; playerName?: string; positionId: string; skillIds: string[]; position: { name: string; role: string; race: string; maximum: number; cost: number; ma: number; st: number; ag: number; pa: number; av: number; primary: string; secondary: string; baseSkillIds: string[]; parameters: Record<string, number> } }[] } };
export type PreparedMatchDocument = { formatVersion: 1 | 2 | 3 | 4; matchId: string; documentVersion: number; lifecycle: 'WAITING_FOR_OPPONENT' | 'AWAITING_SETUP' | 'ACTIVATED' | 'COMPLETED'; invitation: { intendedOpponent: MatchRole }; home: FrozenMember; away: FrozenMember | null };
export type PreparedMatchResponse = { version: 1; type: 'preparedMatch'; requestId: string; code: PreparedMatchCode; duplicate: boolean; callerRole: MatchRole | null; recoveryMatchId: string | null; document: PreparedMatchDocument | null };
const codes = new Set<PreparedMatchCode>(['ACCEPTED','AUTHORIZATION','AUTHENTICATION_REQUIRED','NOT_FOUND','CONFLICT','STALE_REVISION','STALE_TEAM_REVISION','INCOMPATIBLE_TEAM','VALIDATION_FAILED','MIGRATION_REQUIRED','VERSION_UNAVAILABLE','UNSUPPORTED_VERSION','INVALID_REQUEST','INVITATION_REQUIRED','SEAT_OCCUPIED','MATCH_OUTCOME_UNKNOWN','SNAPSHOT_UNSUPPORTED','REPLAY_UNSUPPORTED','PERSISTENCE_FAILED','REQUEST_ID_REUSED','MALFORMED_MATCH_REQUEST','ALREADY_ACTIVATED','MATCH_QUARANTINED','ACTIVATION_LIMIT','RETENTION_LIMIT','STORAGE_UNAVAILABLE','MATCH_NOT_READY','RECOVERY_UNSUPPORTED','RECOVERY_CORRUPT','RECOVERY_LIMIT']);
const uuid = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/;
function obj(value: unknown, keys: string[]) { if (!value || typeof value !== 'object' || Array.isArray(value)) throw Error('Expected object'); const result = value as Record<string, unknown>; if (Object.keys(result).length !== keys.length || keys.some(key => !Object.hasOwn(result, key))) throw Error('Unexpected fields'); return result; }
function str(value: unknown, maximum = 300): asserts value is string { if (typeof value !== 'string' || !value || value.length > maximum) throw Error('Invalid text'); }
function num(value: unknown, max = 5_000_000): asserts value is number { if (!Number.isSafeInteger(value) || (value as number) < 0 || (value as number) > max) throw Error('Invalid integer'); }
function role(value: unknown): asserts value is MatchRole { if (value !== 'home' && value !== 'away') throw Error('Invalid role'); }
function validation(value: unknown) { const result = obj(value, ['valid','total','budget','skillPoints','messages']); const total = result.total; if (typeof result.valid !== 'boolean' || (total !== null && (!Number.isSafeInteger(total) || (total as number) < 0)) || !Number.isSafeInteger(result.budget) || !Number.isSafeInteger(result.skillPoints) || !Array.isArray(result.messages) || result.messages.length > 100 || result.valid !== (result.messages.length === 0)) throw Error('Invalid validation'); for (const entry of result.messages) { const message = obj(entry, ['code','path','text']); str(message.code); str(message.path); str(message.text); } return result as FrozenMember['validation']; }
function member(value: unknown, named = false): FrozenMember {
  const colored = !!value && typeof value === 'object' && Object.hasOwn(value, 'colors');
  const result = obj(value, [...(colored ? ['colors'] : []), 'role','sourceTeamId','sourceDocumentVersion','ruleset','catalogVersion','rosterId','presetId','presetVersion',...(named ? ['teamName'] : []),'validation','roster']);
  if (colored) decodeTeamColors(result.colors);
  role(result.role); str(result.sourceTeamId, 36);
  if (!uuid.test(result.sourceTeamId)) throw Error('Invalid team id');
  num(result.sourceDocumentVersion, 2147483646);
  if (result.sourceDocumentVersion < 1 || result.ruleset !== 'BB2025') throw Error('Invalid member');
  for (const key of ['catalogVersion','rosterId','presetId','presetVersion']) str(result[key]);
  if (named) str(result.teamName, 50);
  const roster = obj(result.roster, ['captainId','resources','players']);
  if (roster.captainId !== null) str(roster.captainId);
  if (!roster.resources || typeof roster.resources !== 'object' || Array.isArray(roster.resources) || !Array.isArray(roster.players) || roster.players.length > 16) throw Error('Invalid roster');
  for (const amount of Object.values(roster.resources)) num(amount, 100);
  const jerseys = new Set<number>();
  for (const item of roster.players) {
    const player = obj(item, ['id','slot',...(named ? ['jerseyNumber','playerName'] : []),'positionId','skillIds','position']);
    str(player.id); num(player.slot, 16); str(player.positionId);
    if (named) {
      num(player.jerseyNumber, 99); str(player.playerName, 30);
      if (player.jerseyNumber === 0 || jerseys.has(player.jerseyNumber as number)) throw Error('Invalid jersey');
      jerseys.add(player.jerseyNumber as number);
    }
    if (!Array.isArray(player.skillIds) || player.skillIds.length > 8) throw Error('Invalid skills');
    player.skillIds.forEach(skill => str(skill));
    const position = obj(player.position, ['name','role','race','maximum','cost','ma','st','ag','pa','av','primary','secondary','baseSkillIds','parameters']);
    for (const key of ['name','role','race','primary','secondary']) str(position[key]);
    for (const key of ['maximum','cost','ma','st','ag','pa','av']) num(position[key]);
    if (!Array.isArray(position.baseSkillIds) || !position.baseSkillIds.every(skill => typeof skill === 'string') || !position.parameters || typeof position.parameters !== 'object' || Array.isArray(position.parameters)) throw Error('Invalid position');
    for (const parameter of Object.values(position.parameters)) if (!Number.isSafeInteger(parameter) || (parameter as number) < 0) throw Error('Invalid parameter');
  }
  return { ...result, validation: validation(result.validation), roster: roster as FrozenMember['roster'] } as FrozenMember;
}
export function decodePreparedMatch(json: string): PreparedMatchResponse {
  if (new TextEncoder().encode(json).length > 65536) throw Error('Response too large');
  const response = obj(parseUniqueJson(json), ['version','type','requestId','code','duplicate','callerRole','recoveryMatchId','document']);
  if (response.version !== 1 || response.type !== 'preparedMatch') throw Error('Unsupported response');
  str(response.requestId, 100);
  if (typeof response.code !== 'string' || !codes.has(response.code as PreparedMatchCode) || typeof response.duplicate !== 'boolean') throw Error('Invalid response');
  if (response.callerRole !== null) role(response.callerRole);
  if (response.recoveryMatchId !== null && (typeof response.recoveryMatchId !== 'string' || !uuid.test(response.recoveryMatchId))) throw Error('Invalid recovery match');
  if (response.code === 'ACCEPTED' ? response.document === null || response.recoveryMatchId !== null
    : response.code === 'MATCH_OUTCOME_UNKNOWN' ? response.document !== null || response.callerRole !== null || response.recoveryMatchId === null
      : response.document !== null || response.callerRole !== null || response.recoveryMatchId !== null || response.duplicate) throw Error('Inconsistent response state');
  if (response.document !== null) {
    const document = obj(response.document, ['formatVersion','matchId','documentVersion','lifecycle','invitation','home','away']);
    const named = document.formatVersion === 3 || document.formatVersion === 4;
    const completed = (document.formatVersion === 2 || document.formatVersion === 4) && document.lifecycle === 'COMPLETED';
    if (!(document.formatVersion === 1 || document.formatVersion === 3 || completed)
      || !['WAITING_FOR_OPPONENT','AWAITING_SETUP','ACTIVATED','COMPLETED'].includes(document.lifecycle as string)) throw Error('Unsupported match');
    str(document.matchId, 36); if (!uuid.test(document.matchId)) throw Error('Invalid match id');
    num(document.documentVersion); if (document.documentVersion < 1) throw Error('Invalid revision');
    const invitation = obj(document.invitation, ['intendedOpponent']); role(invitation.intendedOpponent);
    const home = member(document.home, named); if (home.role !== 'home') throw Error('Invalid home');
    const away = document.away === null ? null : member(document.away, named);
    if (away !== null && away.role !== 'away') throw Error('Invalid away');
    if (document.lifecycle === 'WAITING_FOR_OPPONENT' ? completed || document.documentVersion !== 1 || away !== null
      : document.lifecycle === 'AWAITING_SETUP' ? completed || document.documentVersion !== 2 || away === null
        : document.lifecycle === 'ACTIVATED' ? completed || document.documentVersion !== 3 || away === null
          : !completed || document.documentVersion !== 4 || away === null) throw Error('Invalid lifecycle');
    if (response.callerRole === 'away' && away === null) throw Error('Caller has no away membership');
  }
  return response as PreparedMatchResponse;
}
