import { computerSpeeds } from './computer-speed.ts';
import { decodeBrowseGames } from './browse-protocol.ts';
import { decodeCurrentMatches } from './current-matches-protocol.ts';
import { decodeSkillUsePreferences } from './skill-use-preferences.ts';
import { decodeServerTiming } from './performance-diagnostics.ts';
import { decodeServerTrace } from './diagnostic-trace.ts';
import { validateMatchStatus } from './match-record-protocol.ts';

/** New response fields/families require a recipient projection test before rendering. */
const fields: Record<string, string[]> = {
  authentication: ['code', 'accountId'], error: ['code'], browse: ['code', 'matches'],
  diagnostics: ['code', 'enabled'], diagnosticsTiming: ['code', 'timing'],
  diagnosticsTrace: ['code', 'trace'],
  currentMatches: ['code', 'matches', 'next'],
  acknowledgeExpired: ['code', 'matchId'],
  skillUsePreferences: ['code', 'preferences'],
  computerSpeed: ['matchId', 'speed'],
  computer: ['code'], computerAuthentication: ['code'], computerJobs: ['code', 'matches'],
  computerJobChanged: ['matchId', 'revision', 'saveResumeChanged'],
  computerJobEnded: ['matchId'], computerJobSuspended: ['matchId'],
  publicationDelayed: ['code', 'matchId', 'family'],
  stagedPlacement: ['code', 'matchId', 'baseRevision', 'stageSeq', 'players', 'selectedPlayerIds'],
  preparationChanged: ['code', 'matchId'], setupState: ['code', 'duplicate', 'state'],
  matchResult: ['code', 'result', 'event'],
  matchRepair: ['code', 'duplicate', 'page'],
  matchRecordPage: ['code', 'matchId', 'page'],
  matchDrift: ['code'],
  spectatorChange: ['code', 'matchId', 'record', 'status'],
  coachReceipt: ['code'],
  coachRecord: ['code', 'matchId', 'record'],
  coachOffer: ['code', 'matchId', 'revision', 'role', 'duplicate', 'patch'],
  matchTranscript: ['code', 'matchId', 'page'],
  routePreview: ['code', 'matchId', 'route'],
  movementRange: ['code', 'matchId', 'range'],
  movementPreview: ['code', 'matchId', 'plan'],
  matchChat: ['code', 'matchId', 'duplicate', 'page'],
  preparedMatch: ['code', 'duplicate', 'callerRole', 'document', 'recoveryMatchId'],
  savedTeam: ['code', 'document', 'versionStatus', 'validation', 'teams'],
  catalog: ['catalogVersion', 'ruleset', 'draftVersion', 'rosterId', 'name', 'presetId', 'budget', 'minPlayers', 'maxPlayers',
    'skillPoints', 'maxSecondary', 'maxElite', 'league', 'specialRule', 'positions', 'skills', 'resources', 'unsupported'],
  teamValidation: ['catalogVersion', 'ruleset', 'draftVersion', 'valid', 'budget', 'skillPoints', 'messages', 'total'],
};

export function assertV2Projection(message: Record<string, unknown>, includeResumeDetails = false, computer = false) {
  const specific = typeof message.type === 'string' && Object.hasOwn(fields, message.type) ? fields[message.type] : null;
  if (!specific) throw Error('Unknown recipient projection');
  const allowed = ['version', 'type', 'requestId', ...specific];
  if (message.type === 'authentication' && Object.hasOwn(message, 'liveTranscript')) {
    if (message.liveTranscript !== true) throw Error('Invalid live transcript negotiation');
    allowed.push('liveTranscript');
  }
  if (message.type === 'authentication' && Object.hasOwn(message, 'coachChanges')) {
    if (message.coachChanges !== true || message.liveTranscript !== true) throw Error('Invalid coach change negotiation');
    allowed.push('coachChanges');
  }
  if (message.type === 'authentication' && Object.hasOwn(message, 'liveKeyframes')) {
    if (message.liveKeyframes !== true || message.liveTranscript !== true) throw Error('Invalid live keyframe negotiation');
    allowed.push('liveKeyframes');
  }
  if ((message.type === 'coachRecord' || message.type === 'spectatorChange') && Object.hasOwn(message, 'keyframe'))
    allowed.push('keyframe');
  const validSpeed = (value: unknown) => typeof value === 'number' && computerSpeeds.includes(value);
  if (message.type === 'computerSpeed' && (!computer || message.requestId !== null
    || typeof message.matchId !== 'string' || !validSpeed(message.speed))) throw Error('Invalid computer speed');
  if (computer && message.type === 'setupState' && Object.hasOwn(message, 'pacing')) {
    const timing = message.pacing as Record<string, unknown>;
    if (!timing || Object.keys(timing).length !== (Object.hasOwn(timing, 'serverNow') ? 4 : 3)
      || Object.hasOwn(timing, 'serverNow') && (!Number.isSafeInteger(timing.serverNow) || Number(timing.serverNow) < 0) || !validSpeed(timing.speed)
      || !Number.isSafeInteger(timing.publishedAt) || Number(timing.publishedAt) < 0
      || !Number.isSafeInteger(timing.presentationMs) || Number(timing.presentationMs) < 0) throw Error('Invalid computer timing');
    allowed.push('pacing');
  }
  if (computer && message.type === 'setupState' && Object.hasOwn(message, 'storageGeneration')) {
    if (!Number.isSafeInteger(message.storageGeneration) || Number(message.storageGeneration) < 1) throw Error('Invalid storage generation');
    allowed.push('storageGeneration');
    if (message.code === 'UNCHANGED') {
      if (!Number.isSafeInteger(message.revision) || Number(message.revision) < 0 || message.state !== null
          || message.duplicate !== false || message.requestId === null) throw Error('Invalid unchanged probe');
      allowed.push('revision');
    }
  }
  if ((message.type === 'setupState' || message.type === 'matchRepair') && Object.hasOwn(message, 'spectatorChanges')) {
    if (message.code !== 'ACCEPTED' || message.spectatorChanges !== true || message.requestId === null)
      throw Error('Invalid match spectator changes');
    allowed.push('spectatorChanges');
  }
  if ((message.type === 'setupState' || message.type === 'matchRepair') && Object.hasOwn(message, 'coachChanges')) {
    if (message.code !== 'ACCEPTED' || message.coachChanges !== true || message.requestId === null)
      throw Error('Invalid match coach changes');
    allowed.push('coachChanges');
  }
  if ((message.type === 'setupState' || message.type === 'matchRepair') && Object.hasOwn(message, 'chatTotal')) {
    if (message.code !== 'ACCEPTED' || typeof message.chatTotal !== 'number' || !Number.isInteger(message.chatTotal)
      || message.chatTotal < 0 || message.chatTotal > 512) throw Error('Invalid chat watermark');
    allowed.push('chatTotal');
  }
  if (message.type === 'setupState' && message.code === 'ILLEGAL_SETUP' && Object.hasOwn(message, 'setupErrors')) {
    if (!Array.isArray(message.setupErrors) || message.setupErrors.length > 32 || message.setupErrors.some(reason => typeof reason !== 'string' || !reason || reason.length > 1000))
      throw Error('Invalid setup diagnostics');
    allowed.push('setupErrors');
  }
  // Format-4 status and retry receipts are part of ticket #664.
  if ((message.type === 'setupState' || message.type === 'coachOffer' || message.type === 'matchRepair') && Object.hasOwn(message, 'status')) {
    const status = validateMatchStatus(message.status);
    const state = message.type === 'coachOffer' ? message : (message.type === 'matchRepair' ? message.page : message.state) as Record<string, unknown> | null | undefined;
    if (state?.matchId !== status.matchId || state.revision !== status.revision)
      throw Error('Status does not match the snapshot');
    allowed.push('status');
    if (Object.hasOwn(message, 'acceptedRevision')) {
      const revision = message.acceptedRevision;
      if (message.requestId === null || typeof revision !== 'number' || !Number.isSafeInteger(revision)
        || revision < 0 || revision > status.revision) throw Error('Invalid accepted revision');
      allowed.push('acceptedRevision');
    }
  }
  if (message.type === 'matchResult' && Object.hasOwn(message, 'history')) allowed.push('history');
  if (message.type === 'preparedMatch' && Object.hasOwn(message, 'invitationCode')) allowed.push('invitationCode');
  if (message.type === 'diagnostics' && Object.hasOwn(message, 'detailVersion')) {
    if (message.detailVersion !== 1) throw Error('Unsupported diagnostic detail version');
    allowed.push('detailVersion');
  }
  let serverNow: number | undefined;
  if (message.type === 'currentMatches' && includeResumeDetails && Object.hasOwn(message, 'serverNow')) {
    if (typeof message.serverNow !== 'number' || !Number.isSafeInteger(message.serverNow) || message.serverNow < 0)
      throw Error('Invalid current match server time');
    allowed.push('serverNow');
    serverNow = message.serverNow;
  }
  if (Object.keys(message).length !== allowed.length || allowed.some(key => !Object.hasOwn(message, key)))
    throw Error('Unexpected recipient fields');
  if (message.requestId !== null && (typeof message.requestId !== 'string' || !/^[A-Za-z0-9_-]{1,100}$/.test(message.requestId)))
    throw Error('Invalid response correlation');
  if (message.type === 'browse') decodeBrowseGames(message.matches);
  if (message.type === 'diagnostics' && (message.code !== 'ACCEPTED' || typeof message.enabled !== 'boolean')) throw Error('Invalid diagnostic negotiation');
  if (message.type === 'diagnosticsTiming' && (message.code !== 'ACCEPTED' || !decodeServerTiming(message.timing))) throw Error('Invalid diagnostic timing');
  if (message.type === 'diagnosticsTrace' && (message.code !== 'ACCEPTED' || !decodeServerTrace(message.trace))) throw Error('Invalid diagnostic trace');
  if (message.type === 'skillUsePreferences') {
    if (message.code !== 'ACCEPTED') throw Error('Invalid preference response');
    decodeSkillUsePreferences(message.preferences);
  }
  if (message.type === 'currentMatches') {
    if (message.code !== 'ACCEPTED') throw Error('Invalid current match response');
    decodeCurrentMatches(message.matches, message.next, serverNow);
  }
  if (message.type === 'acknowledgeExpired' && (message.requestId === null || message.code !== 'ACCEPTED' || typeof message.matchId !== 'string'
    || !/^[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}$/.test(message.matchId)))
    throw Error('Invalid expired match acknowledgement');
  if (message.type === 'matchDrift' && (message.requestId === null || message.code !== 'ACCEPTED'))
    throw Error('Invalid drift acknowledgement');
  if (message.type === 'computerJobs' && (!Array.isArray(message.matches) || message.matches.length > 1024
    || message.matches.some(id => typeof id !== 'string' || !/^[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}$/.test(id))))
    throw Error('Invalid computer jobs');
  if (message.type === 'computerJobChanged' && (message.requestId !== null || typeof message.matchId !== 'string'
    || !/^[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}$/.test(message.matchId)
    || typeof message.revision !== 'number' || !Number.isSafeInteger(message.revision) || message.revision < 0
    || typeof message.saveResumeChanged !== 'boolean'))
    throw Error('Invalid computer job change');
  if ((message.type === 'computerJobEnded' || message.type === 'computerJobSuspended') && (message.requestId !== null || typeof message.matchId !== 'string'
    || !/^[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}$/.test(message.matchId)))
    throw Error('Invalid computer job notice');
}
