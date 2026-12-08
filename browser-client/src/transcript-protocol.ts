import { validatePresentation, type PresentationMarker } from './match-record-protocol.ts';
import { parseUniqueJson } from './saved-team-protocol.ts';
import { decodeLogActors, decodeLogBlock, decodeLogOutcomes, decodeLogPresentation, decodeLogRoll, decodeLogTest } from './log-presentation.ts';
import { decodeSetupStateValue } from './setup-protocol.ts';
import { recordPageLimit } from './v2-response.ts';
import type { SetupState } from './setup-protocol.ts';
import { decodeBlockContext } from './block-context.ts';
import { decodeMatchAnnouncements } from './match-announcements.ts';

export type TranscriptRecord = {
  presentation?: PresentationMarker[];
  index: number; revision: number; kind: string; actor: 'system' | 'home' | 'away'; at: number;
  decision: Record<string, unknown> | null; native: Record<string, unknown>[]; state: SetupState;
};
export type TranscriptPage = { formatVersion: 2; from: number; next: number; total: number; records: TranscriptRecord[] };
export type TranscriptResponse = { version: 2; type: 'matchTranscript'; requestId: string | null; code: 'ACCEPTED'; matchId: string; page: TranscriptPage };

function object(value: unknown, fields: string[]): Record<string, unknown> {
  if (!value || typeof value !== 'object' || Array.isArray(value)) throw Error('Expected transcript object');
  const item = value as Record<string, unknown>;
  if (Object.keys(item).length !== fields.length || fields.some(field => !Object.hasOwn(item, field))) throw Error('Unexpected transcript fields');
  return item;
}
function integer(value: unknown, maximum: number) {
  if (!Number.isSafeInteger(value) || (value as number) < 0 || (value as number) > maximum) throw Error('Invalid transcript number');
  return value as number;
}

export function decodeTranscript(json: string, allowLive = false, coachPage = false): TranscriptResponse {
  if (new TextEncoder().encode(json).length > (coachPage ? recordPageLimit : 768 * 1024)) throw Error('Transcript page too large');
  const response = object(parseUniqueJson(json), ['version', 'type', 'requestId', 'code', 'matchId', 'page']);
  if (response.version !== 2 || response.type !== 'matchTranscript' || response.code !== 'ACCEPTED'
    || !(allowLive && response.requestId === null
      || typeof response.requestId === 'string' && /^[A-Za-z0-9_-]{1,100}$/.test(response.requestId))
    || typeof response.matchId !== 'string' || !/^[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}$/.test(response.matchId))
    throw Error('Invalid transcript response');
  const page = object(response.page, ['formatVersion', 'from', 'next', 'total', 'records']);
  const maximum = coachPage ? 2_147_483_647 : 8193;
  const from = integer(page.from, maximum), next = integer(page.next, maximum), total = integer(page.total, maximum);
  if (page.formatVersion !== 2 || next < from || next > total || !Array.isArray(page.records)
    || page.records.length > 8 || page.records.length !== next - from) throw Error('Invalid transcript page');
  if (response.requestId === null && (page.records.length !== 1 || next !== total)) throw Error('Invalid live transcript page');
  let priorTime = 0;
  let priorCommand = 0;
  const records = page.records.map((entry, offset) => {
    const record = object(entry, ['index', 'revision', 'kind', 'actor', 'at', 'decision', 'native', 'state', ...(entry && typeof entry === 'object' && 'presentation' in entry ? ['presentation'] : [])]);
    const systemSizeLimit = record.actor === 'system' && record.kind === 'FULL_TIME'
      && record.decision !== null && typeof record.decision === 'object'
      && (record.decision as Record<string, unknown>).operation === 'sizeLimit'
      && (record.decision as Record<string, unknown>).reason === 'MATCH_SIZE_LIMIT';
    if (record.index !== from + offset || record.revision !== record.index
      || (record.index === 0 ? record.actor !== 'system' : record.actor !== 'home' && record.actor !== 'away' && !systemSizeLimit)
      || !['START', 'ACTION', 'SELECTION', 'TOUCHDOWN', 'HALFTIME', 'FULL_TIME'].includes(record.kind as string))
      throw Error('Invalid transcript record');
    if (record.index === 0 ? record.kind !== 'START' : record.kind === 'START') throw Error('Invalid transcript start');
    const at = integer(record.at, 8_640_000_000_000_000);
    if (at < priorTime || (record.index === 0 ? record.decision !== null : !record.decision || typeof record.decision !== 'object' || Array.isArray(record.decision)))
      throw Error('Invalid transcript decision');
    priorTime = at;
    if (record.decision && Object.hasOwn(record.decision, 'logPresentation'))
      decodeLogPresentation((record.decision as Record<string, unknown>).logPresentation, Number(record.revision));
    if (!Array.isArray(record.native) || record.native.length > (coachPage && record.presentation !== undefined ? 4096 : 512)) throw Error('Invalid native outcome list');
    const state = decodeSetupStateValue(record.state);
    const native = record.native.map(value => {
      if (!value || typeof value !== 'object' || Array.isArray(value)) throw Error('Invalid native outcome');
      const command = value as Record<string, unknown>;
      const number = integer(command.commandNr, 2_147_483_647);
      if (number <= priorCommand) throw Error('Native outcomes out of order');
      priorCommand = number;
      if (Object.hasOwn(command, 'blockContext') && command.blockContext !== null) decodeBlockContext(command.blockContext, state.players);
      if (Object.hasOwn(command, 'logOutcomes')) decodeLogOutcomes(command.logOutcomes);
      if (Object.hasOwn(command, 'matchAnnouncements')) decodeMatchAnnouncements(command.matchAnnouncements);
      const reports = (command.reportList as { reports?: unknown[] } | undefined)?.reports;
      if (Array.isArray(reports)) for (const report of reports) {
        if (report && typeof report === 'object' && Object.hasOwn(report, 'logRoll'))
          decodeLogRoll((report as Record<string, unknown>).logRoll);
        if (report && typeof report === 'object' && Object.hasOwn(report, 'logActors'))
          decodeLogActors((report as Record<string, unknown>).logActors);
        if (report && typeof report === 'object' && Object.hasOwn(report, 'logTest'))
          decodeLogTest((report as Record<string, unknown>).logTest);
        if (report && typeof report === 'object' && Object.hasOwn(report, 'logBlock'))
          decodeLogBlock((report as Record<string, unknown>).logBlock);
      }
      return command;
    });
    if (record.presentation !== undefined)
      validatePresentation(record.presentation, response.matchId as string, from + offset, new Set(native.map(item => Number(item.commandNr))));
    if (state.matchId !== response.matchId || state.revision !== record.revision || state.callerRole !== 'home'
      || state.actions.length || state.prompt !== null) throw Error('Invalid transcript snapshot');
    return { ...record, decision: record.decision as Record<string, unknown> | null, native, state } as TranscriptRecord;
  });
  return { ...response, page: { formatVersion: 2, from, next, total, records } } as TranscriptResponse;
}
