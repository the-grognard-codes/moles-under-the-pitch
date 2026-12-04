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

function presentRecord(record: MatchRecord, view: RecordedView, names: ReplayHistoryInfo): TranscriptRecord {
  const teams = { homeTeamName: names.homeName, awayTeamName: names.awayName };
  const board = resolveRecordedViewNames(view, {
    team: id => matchTeamName(teams, id.endsWith(':home') ? 'home' : 'away'),
    player: id => names.players && Object.hasOwn(names.players, id) ? names.players[id] : id,
  });
  const state = decodeSetupStateValue({ ...board, projectionVersion: 4, callerRole: 'home', actions: [], prompt: null });
  return { index: record.revision, revision: record.revision, at: record.at, kind: record.kind,
    actor: record.actor?.side ?? 'system', state, decision: displayDecision(record.decision),
    native: record.outcomes.map(outcome => displayOutcome(outcome, state)) };
}

function displayDecision(decision: MatchRecord['decision']) {
  const log = decision?.logPresentation as { action?: { kind: string; rerollSource?: string } } | undefined;
  if (!log?.action) return decision;
  const { kind, rerollSource } = log.action;
  const words = kind.replace(/([a-z])([A-Z])/g, '$1 $2').toLowerCase();
  const label = rerollSource ? `Reroll with ${rerollSource}`
    : kind === 'endAction' ? 'End player action' : words[0].toUpperCase() + words.slice(1);
  return { ...decision, logPresentation: { ...log, action: { ...log.action, label } } };
}

function displayOutcome(outcome: MatchRecord['outcomes'][number], state: TranscriptRecord['state']) {
  const envelope = outcome.matchAnnouncements as { version: number; events: Record<string, unknown>[] } | undefined;
  if (!envelope) return outcome;
  const announcements = { ...envelope, events: envelope.events.map(event => displayAnnouncement(event, state)) };
  decodeMatchAnnouncements(announcements);
  return { ...outcome, matchAnnouncements: announcements };
}

function displayAnnouncement(event: Record<string, unknown>, state: TranscriptRecord['state']) {
  const { scorerId, weather, ...facts } = event;
  const scorer = state.players.find(player => player.id === scorerId);
  const result = { ...facts, team: facts.team ?? state.actor, half: facts.half ?? state.half, turn: facts.turn ?? state.turn,
    reason: null as string | null, ...(scorer && { scorer: { name: scorer.name, number: scorer.number } }) };
  const home = matchTeamName(state, 'home'), away = matchTeamName(state, 'away');
  const score = `${home} ${state.homeScore} – ${state.awayScore} ${away}`;
  if (facts.kind === 'touchdown' || facts.kind === 'halfTime') result.reason = score;
  if (facts.kind === 'turnover') result.reason = 'A rules-triggered turnover ended the turn.';
  if (facts.kind === 'fullTime') {
    const winner = facts.code === 'DRAW' ? 'DRAW' : `${result.team === 'home' ? home : away} wins`;
    return { ...result, headline: facts.code === 'CONCEDED' ? 'MATCH CONCEDED' : 'END OF MATCH', reason: `${score} — ${winner}` };
  }
  if (facts.kind === 'kickoff' || facts.kind === 'weather') {
    const code = String(facts.code);
    const headline = displayCode(code);
    if (facts.kind === 'weather') return { ...result, headline, reason: weatherDetails[code] ?? null };
    const changed = weather as { code: string } | undefined;
    return { ...result, headline, reason: kickoffDetails[code] ?? null, teamSpecific: facts.teamSpecific ?? false,
      ...(changed && { weather: { ...changed, headline: displayCode(changed.code), reason: weatherDetails[changed.code] } }) };
  }
  return result;
}

function displayCode(code: string) {
  if (code === 'NICE') return 'Nice Weather';
  if (code === 'GET_THE_REF') return 'Get the Ref';
  if (code === 'TIME_OUT') return 'Time-out';
  return code.toLowerCase().replaceAll('_', ' ').replace(/\b\w/g, char => char.toUpperCase());
}

// The compact stream records codes. Use the same BB2025 descriptions as live announcements.
const weatherDetails: Record<string, string> = {
  SWELTERING_HEAT: 'D3 players from each team miss the next drive after this drive ends.',
  VERY_SUNNY: '−1 to Passing Ability tests.',
  POURING_RAIN: '−1 to pick up, catch and intercept.',
  BLIZZARD: '−1 to rush; only Quick and Short Passes.',
  NICE: 'No additional weather effects.',
};

const kickoffDetails: Record<string, string> = {
  GET_THE_REF: 'Each coach receives a free bribe.',
  TIME_OUT: 'Turn marker moves back by one if kicking team is on turn 6, 7 or 8 or forward otherwise.',
  SOLID_DEFENCE: 'The kicking team may setup D3+3 of its players again.',
  HIGH_KICK: 'A player on the receiving team may try to catch the ball directly.',
  CHEERING_FANS: 'The team with the most enthusiastic fans gains an additonal offensive assist on their next block.',
  WEATHER_CHANGE: 'The weather changes suddenly.',
  BRILLIANT_COACHING: 'The team with the best coaching gains a re-roll.',
  QUICK_SNAP: 'The offence may reposition D3+3 of their open players 1 square each.',
  CHARGE: 'The kicking team can select D3+3 open players to perform Move, Blitz, TTM and KTM actions as it was a regular team turn.',
  DODGY_SNACK: 'A random player gets either -MA and -AV for the Drive or is sent to reserves.',
  PITCH_INVASION: 'Random players are being stunned by the crowd.',
};
