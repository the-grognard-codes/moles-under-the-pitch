import type { MatchRecord, MatchRecordPage, RecordedView } from './match-record-protocol.ts';
import { resolveRecordedViewNames } from './match-record-protocol.ts';
import { applyMatchRecordPage, startMatchReduction } from './match-record-reducer.ts';
import { decodeMatchAnnouncements } from './match-announcements.ts';
import { matchTeamName } from './match-team-name.ts';
import { decodeSetupStateValue } from './setup-protocol.ts';
import type { ReplayHistoryInfo } from './result-protocol.ts';
import type { TranscriptPage, TranscriptRecord } from './transcript-protocol.ts';
import { TranscriptHistory } from './transcript-history.ts';

export const replayPageSize = 8;

type Reads = {
  transcript: (from: number, limit: number) => Promise<TranscriptPage>;
  records: (cursor: { from: number } | { target: number }, limit: number) => Promise<MatchRecordPage>;
};

/** Read just the requested window, assembling compact views from the nearest keyframe. */
export async function readReplayRange(reads: Reads, total: number, from: number, end: number,
  names: ReplayHistoryInfo, compact: boolean): Promise<TranscriptRecord[]> {
  const records: TranscriptRecord[] = [];
  const progress = (page: TranscriptPage | MatchRecordPage) => {
    if (page.total !== total || page.next <= page.from) throw Error('Incomplete replay history');
    return page.next;
  };
  if (!compact) {
    const history = new TranscriptHistory(from);
    for (let cursor = from; cursor < end;) {
      const page = await reads.transcript(cursor, Math.min(end - cursor, replayPageSize));
      cursor = progress(page);
      if (!history.accept(page)) throw Error('Incomplete replay history');
    }
    return history.records;
  }

  // The keyframe holds the settled board, while the anchor record still owns its dice and log.
  let page = await reads.records({ target: from }, Math.min(end - from, replayPageSize));
  const frame = page.keyframe!;
  if (frame.view.revision === from) {
    const anchor = await reads.records({ from }, 1);
    progress(anchor);
    records.push(presentRecord(anchor.records[0], frame.view, names));
  }
  let match = startMatchReduction(frame.view.matchId);
  for (;;) {
    if (page.total !== total) throw Error('Incomplete replay history');
    const reduced = applyMatchRecordPage(match, page);
    const first = page.keyframe ? 1 : 0;
    page.records.forEach((record, offset) => {
      if (record.revision >= from && record.revision < end)
        records.push(presentRecord(record, reduced.views[first + offset], names));
    });
    if (page.next >= end) return records;
    match = reduced.match;
    page = await reads.records({ from: progress(page) }, Math.min(end - page.next, replayPageSize));
  }
}

type LogText = (string | { playerId: string } | { sameNamePlayerIds: string[] })[];

function playerName(names: ReplayHistoryInfo, id: string) {
  // Raised players retain the casualty's name and append R followed by a native sequence number.
  let source = id;
  for (;;) {
    if (names.players && Object.hasOwn(names.players, source)) return names.players[source];
    const raised = /^(.+)R[1-9][0-9]*$/.exec(source);
    if (!raised) break;
    source = raised[1];
  }
  // The native Riotous Rookies step derives this display name from the same index as its ID.
  const rookie = /Riotous(0|[1-9][0-9]*)$/.exec(source);
  return rookie ? `RiotousRookie #${rookie[1]}` : id;
}

function logText(parts: LogText | undefined, names: ReplayHistoryInfo) {
  return parts?.map(part => {
    if (typeof part === 'string') return part;
    if ('playerId' in part) return playerName(names, part.playerId);
    for (const id of part.sameNamePlayerIds) {
      const name = playerName(names, id);
      if (name !== id) return name;
    }
    return part.sameNamePlayerIds[0] ?? '';
  }).join('');
}

function presentRecord(record: MatchRecord, view: RecordedView, names: ReplayHistoryInfo): TranscriptRecord {
  const teams = { homeTeamName: names.homeName, awayTeamName: names.awayName };
  const board = resolveRecordedViewNames(view, {
    team: id => matchTeamName(teams, id.endsWith(':home') ? 'home' : 'away'),
    player: id => playerName(names, id),
  });
  const state = decodeSetupStateValue({ ...board, projectionVersion: 4, callerRole: 'home', actions: [], prompt: null });
  return { index: record.revision, revision: record.revision, at: record.at, kind: record.kind, presentation: record.presentation,
    actor: record.actor?.side ?? 'system', state, decision: displayDecision(record.decision, names),
    native: record.outcomes.map(outcome => displayOutcome(outcome, state, names)) };
}

function displayDecision(decision: MatchRecord['decision'], names: ReplayHistoryInfo) {
  const log = decision?.logPresentation as { action?: { kind: string; rerollSource?: string; description?: LogText } } | undefined;
  if (!log?.action) return decision;
  const { rerollSource, description, ...action } = log.action;
  const { kind } = action;
  const words = kind.replace(/([a-z])([A-Z])/g, '$1 $2').toLowerCase();
  const label = logText(description, names) || (rerollSource ? `Reroll with ${rerollSource}`
    : kind === 'endAction' ? 'End player action' : words[0].toUpperCase() + words.slice(1));
  return { ...decision, logPresentation: { ...log, action: { ...action, label } } };
}

function displayOutcome(outcome: MatchRecord['outcomes'][number], state: TranscriptRecord['state'], names: ReplayHistoryInfo) {
  const envelope = outcome.matchAnnouncements as { version: number; events: Record<string, unknown>[] } | undefined;
  if (!envelope) return outcome;
  const announcements = { ...envelope, events: envelope.events.map(event => displayAnnouncement(event, state, names)) };
  decodeMatchAnnouncements(announcements);
  return { ...outcome, matchAnnouncements: announcements };
}

function displayAnnouncement(event: Record<string, unknown>, state: TranscriptRecord['state'], names: ReplayHistoryInfo) {
  const { scorerId, weather, cause, ...facts } = event;
  const scorer = state.players.find(player => player.id === scorerId);
  const result = { ...facts, team: facts.team ?? state.actor, half: facts.half ?? state.half, turn: facts.turn ?? state.turn,
    reason: null as string | null, ...(scorer && { scorer: { name: scorer.name, number: scorer.number } }) };
  const home = matchTeamName(state, 'home'), away = matchTeamName(state, 'away');
  const score = `${home} ${state.homeScore} – ${state.awayScore} ${away}`;
  if (facts.kind === 'touchdown' || facts.kind === 'halfTime') result.reason = score;
  if (facts.kind === 'turnover') result.reason = logText(cause as LogText | undefined, names) || 'A rules-triggered turnover ended the turn.';
  if (facts.kind === 'fullTime') {
    const winner = facts.code === 'DRAW' ? 'DRAW' : `${result.team === 'home' ? home : away} wins`;
    return { ...result, headline: facts.code === 'CONCEDED' ? 'MATCH CONCEDED' : 'END OF MATCH', reason: `${score} — ${winner}` };
  }
  if (facts.kind === 'kickoff' || facts.kind === 'weather') {
    const catalogue = names.announcements;
    const code = String(facts.code);
    if (!catalogue) throw Error('Missing replay announcement catalogue');
    const texts = catalogue[facts.kind];
    if (!Object.hasOwn(texts, code)) throw Error('Unknown replay announcement');
    const details = texts[code];
    if (facts.kind === 'weather') return { ...result, ...details };
    const changed = weather as { code: string } | undefined;
    if (changed && !Object.hasOwn(catalogue.weather, changed.code)) throw Error('Unknown replay weather');
    return { ...result, ...details, teamSpecific: facts.teamSpecific ?? false,
      ...(changed && { weather: { ...changed, ...catalogue.weather[changed.code] } }) };
  }
  return result;
}
