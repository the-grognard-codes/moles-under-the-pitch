import { TeamColorArtProvider } from './TeamColorArtProvider.tsx';
import { PerformanceControls, PerformanceOverlay, useDiagnostics, useDiagnosticPresentation } from './PerformanceDiagnostics.tsx';
import { useCallback, useEffect, useMemo, useState } from 'react';

import { LivePitch } from './LivePitch.tsx';
import { LiveDugouts } from './LiveDugouts.tsx';
import { PlayerHoverCard } from './PlayerHoverCard.tsx';
import { DiceFace } from './DiceFace.tsx';
import { recordDice } from './dice-presentation.ts';
import type { MatchResultMetadata, ReplayEvent, ReplayHistoryInfo } from './result-protocol.ts';
import { MatchHistory } from './MatchHistory.tsx';
import type { TranscriptRecord } from './transcript-protocol.ts';
import type { MatchHistoryRange } from './MatchEventLog.tsx';
import type { ChatMessage } from './chat-protocol.ts';
import { usePitchPlayback } from './use-pitch-playback.ts';
import { matchTeamName } from './match-team-name.ts';
import { GameMenu } from './GameMenu.tsx';
import './coach-match.css';

export function HostedResult({ matchId, result, event, index, pending, connected, onLoad, onReplay,
  logRecords, logLoading, logUnavailable, chatMessages, chatRange, chatLoading, chatUnavailable, retryChat, history, playbackRecords, onLogPage, error }: {
  matchId: string; result: MatchResultMetadata | null; event: ReplayEvent | null; index: number | null;
  pending: boolean; connected: boolean; onLoad: () => void; onReplay: (index: number, seek?: boolean) => void;
  logRecords: TranscriptRecord[]; logLoading: boolean; logUnavailable: boolean;
  error?: string; history?: ReplayHistoryInfo; playbackRecords?: TranscriptRecord[]; onLogPage?: (from: number, end: number) => void;
  chatMessages: ChatMessage[]; chatRange?: MatchHistoryRange; chatLoading: boolean; chatUnavailable: boolean;
  retryChat?: () => void;
}) {
  const ready = connected && !pending && !logLoading;
  const debugAvailable = useDiagnostics()?.available ?? false;
  const [debugOpen, setDebugOpen] = useState(false);
  const [playing, setPlaying] = useState(false);
  const [speed, setSpeed] = useState(1);
  const [skipAnimations, setSkipAnimations] = useState(true);
  const [seekInput, setSeekInput] = useState('1');
  const [replayBusy, setReplayBusy] = useState(false);
  const [displayRevision, setDisplayRevision] = useState<number | null>(null);
  const [seekRequest, setSeekRequest] = useState({ revision: -1, serial: 0 });
  const seek = (revision: number) => {
    setSeekRequest(previous => ({ revision, serial: previous.serial + 1 }));
    onReplay(revision, true);
  };
  useEffect(() => { if (index !== null) setSeekInput(String(index + 1)); }, [index]);
  useEffect(() => { if (!connected || error) setPlaying(false); }, [connected, error]);
  useEffect(() => { if (!event) { setReplayBusy(false); setDisplayRevision(null); } }, [event]);
  useEffect(() => {
    if (!playing || !ready || replayBusy || !result || index === null) return;
    if (index >= result.eventCount - 1) { setPlaying(false); return; }
    const timer = setTimeout(() => onReplay(index + 1), 1000 / speed);
    return () => clearTimeout(timer);
  }, [playing, ready, replayBusy, result?.eventCount, index, speed]);
  const turnStops = useMemo(() => {
    const stops = [{ index: 0, label: 'Match start' }];
    if (history) {
      for (const turn of history.turns) stops.push({ index: turn.revision,
        label: `Half ${turn.half} · ${matchTeamName({ homeTeamName: history.homeName, awayTeamName: history.awayName }, turn.actor)} turn ${turn.number}` });
      return stops;
    }
    const seen = new Set<string>();
    for (const record of logRecords) {
      if (record.index === 0 || record.actor === 'system' || record.state.phase !== 'PLAY') continue;
      const turn = record.actor === 'home' ? record.state.homeTurn : record.state.awayTurn;
      const key = `${record.state.half}:${record.actor}:${turn}`;
      if (seen.has(key)) continue;
      seen.add(key);
      stops.push({ index: record.index, label: `Half ${record.state.half} · ${matchTeamName(record.state, record.actor)} turn ${turn}` });
    }
    return stops;
  }, [history, logRecords]);
  const shownRevision = skipAnimations ? event?.revision ?? -1 : displayRevision ?? event?.revision ?? -1;
  const names = event?.state ?? logRecords[0]?.state ?? { homeTeamName: history?.homeName, awayTeamName: history?.awayName };
  const visibleRecords = logRecords.filter(record => record.revision <= shownRevision);
  const logRange = onLogPage && shownRevision >= 0 && visibleRecords.length ? {
    from: visibleRecords[0].revision, end: visibleRecords.at(-1)!.revision + 1, latest: shownRevision + 1,
    busy: !ready, onPage: onLogPage, resetKey: seekRequest.serial,
  } : undefined;
  return <section aria-label="Authoritative result" className="hosted-result">
    {debugAvailable && <><button type="button" aria-expanded={debugOpen} aria-controls="replay-debug" onClick={() => setDebugOpen(!debugOpen)}>Debug</button>
      {debugOpen && <section id="replay-debug" className="match-debug-drawer replay-debug" aria-label="Replay debug"><header><strong>Debug</strong><button type="button" onClick={() => setDebugOpen(false)}>Close debug panel</button></header><PerformanceControls/></section>}
      <PerformanceOverlay/></>}
    <p>Completed match {matchId}. Final score and recorded events are loaded from the game server.</p>
    <button type="button" onClick={onLoad} disabled={!ready}>Reload result</button>
    {pending && <p role="status">Loading saved match history…</p>}
    {result && <>
      <div className="match-scoreboard" aria-label="Final score"><div><span>{matchTeamName(names, 'home')}</span><strong>{result.homeScore}</strong></div><p>Full time</p><div><span>{matchTeamName(names, 'away')}</span><strong>{result.awayScore}</strong></div></div>
      <p>{result.eventCount} recorded events · {result.ruleset}</p>
      <nav className="replay-controls" aria-label="Replay controls">
        <button type="button" onClick={() => seek(0)} disabled={!ready || index === 0}>First</button>
        <button type="button" onClick={() => seek(Math.max(0, (index ?? 0) - 1))} disabled={!ready || index === null || index <= 0}>Previous</button>
        <button type="button" onClick={() => onReplay(Math.min(result.eventCount - 1, (index ?? -1) + 1))} disabled={!ready || index === result.eventCount - 1}>Next</button>
        <button type="button" onClick={() => seek(result.eventCount - 1)} disabled={!ready || index === result.eventCount - 1}>Last</button>
      </nav>
      <div className="replay-seek" aria-label="Replay navigation">
        <label>Turn <select value={[...turnStops].reverse().find(stop => stop.index <= (index ?? 0))?.index ?? 0}
          onChange={choice => seek(Number(choice.target.value))} disabled={!ready}>
          {turnStops.map(stop => <option key={stop.index} value={stop.index}>{stop.label}</option>)}
        </select></label>
        <form onSubmit={submit => { submit.preventDefault(); const number = Number(seekInput);
          if (ready && Number.isInteger(number) && number >= 1 && number <= result.eventCount) seek(number - 1); }}>
          <label>Event <input type="number" min="1" max={result.eventCount} value={seekInput} onChange={change => setSeekInput(change.target.value)}/></label>
          <button type="submit" disabled={!ready}>Seek</button>
        </form>
        <button type="button" onClick={() => { if (playing) setPlaying(false);
          else { if (index === null || index >= result.eventCount - 1) seek(0); setPlaying(true); } }} disabled={!ready}>{playing ? 'Pause' : 'Play'}</button>
        <label>Speed <select value={speed} onChange={choice => setSpeed(Number(choice.target.value))}>
          {[0.5, 1, 2, 4].map(value => <option key={value} value={value}>{value}×</option>)}
        </select></label>
        <label className="replay-skip"><input type="checkbox" checked={skipAnimations} onChange={choice => setSkipAnimations(choice.target.checked)}/> Skip animations</label>
      </div>
      {event ? <section aria-label="Replay event"><h2>Event {event.revision + 1} of {result.eventCount}: {event.kind}</h2>
        <p>Half {event.state.half} · Drive {event.state.drive} · {matchTeamName(event.state, 'home')} turn {event.state.homeTurn} · {matchTeamName(event.state, 'away')} turn {event.state.awayTurn} · {event.state.weather}</p>
        <div className="replay-menu"><GameMenu view={{ ...event.state, callerRole: 'spectator' }} replay connected={connected} pending={pending}
          mutate={() => {}} records={visibleRecords} logLoading={logLoading} logUnavailable={logUnavailable} logRange={logRange}/></div>
        <ReplayBoard event={event} records={playbackRecords ?? logRecords} skipAnimations={skipAnimations} speed={speed}
          snapshotKey={seekRequest.revision === event.revision ? seekRequest.serial : undefined}
          interactionBlocked={!ready} onBusy={setReplayBusy} onRevision={setDisplayRevision}/>
      </section> : <p>Choose First or Last to view the recorded pitch.</p>}
      {result.formatVersion >= 2 && <MatchHistory matchId={matchId} records={visibleRecords} logLoading={logLoading} logUnavailable={logUnavailable} logRange={logRange}
        homeTeamName={matchTeamName(names, 'home')} awayTeamName={matchTeamName(names, 'away')}
        messages={chatMessages.filter(message => message.revision <= shownRevision)} chatRange={chatRange && { ...chatRange, resetKey: seekRequest.serial }} chatLoading={chatLoading} chatUnavailable={chatUnavailable || result.formatVersion < 3} retryChat={retryChat}
        connected={connected} sending={false} canSend={false} onSend={() => {}} sendError="" sent={null}/>}
    </>}
  </section>;
}

function ReplayBoardContent({ event, records, skipAnimations, speed, snapshotKey, interactionBlocked, onBusy, onRevision }: {
  event: ReplayEvent; records: TranscriptRecord[]; skipAnimations: boolean; speed: number;
  snapshotKey?: number;
  interactionBlocked: boolean;
  onBusy: (busy: boolean) => void; onRevision: (revision: number) => void;
}) {
  const { pitchView, presentationRevision, playbackActive, diceMoment, diceSnapshot, movement,
    splash } = usePitchPlayback(event.state, records, !skipAnimations, speed, 'replay', null, snapshotKey);
  useDiagnosticPresentation(event.state.revision, pitchView.revision, playbackActive, false, !!splash?.announcement, false, 'replay', speed, `${event.state.matchId}:${snapshotKey ?? ''}`, presentationRevision);
  const [hover, setHover] = useState<{ id: string } | null>(null);
  const clearHover = useCallback(() => setHover(null), []);
  const focusPlayer = useCallback((id: string) => setHover({ id }), []);
  const hoveredPlayer = hover ? pitchView.players.find(player => player.id === hover.id) : null;
  useEffect(clearHover, [pitchView.revision, clearHover]);
  useEffect(() => { onBusy(playbackActive); onRevision(pitchView.revision); }, [playbackActive, pitchView.revision]);
  const record = records.find(record => record.revision === pitchView.revision);
  const moments = record ? recordDice(record) : [];
  // New polyhedra belong to the main pitch. Keep the compact summary's existing artwork.
  const summaryMoments = moments.filter(moment => !moment.rolls?.some(roll => roll.kind && roll.kind !== 'd6'));
  // Static seeks/skip retain their inspection result. Completed decorative
  // groups must not reappear as one combined roll when the stream expires.
  const visibleDice = diceMoment ?? (!playbackActive && (skipAnimations || diceSnapshot) ? moments.at(-1) ?? null : null);
  return <><div className="replay-board">
    <LivePitch view={pitchView} selectedId="" actions={[]} readOnly allowEndChoice diceMoment={visibleDice}
      splash={splash}
      diceSnapshot={skipAnimations || diceSnapshot && !playbackActive}
      interactionBlocked={interactionBlocked}
      animateBlockMarkers={!skipAnimations}
      movement={movement}
      onSelectPlayer={() => {}} onSquare={() => {}} onFocusPlayer={focusPlayer} onBlurPlayer={clearHover}/>
    <div className="replay-dugouts"><LiveDugouts players={pitchView.players} homeName={matchTeamName(pitchView, 'home')}
      awayName={matchTeamName(pitchView, 'away')} onSelect={() => {}} onFocusPlayer={focusPlayer} onBlurPlayer={clearHover}/></div>
    {hover && hoveredPlayer && <PlayerHoverCard player={hoveredPlayer} teamName={matchTeamName(pitchView, hoveredPlayer.role)}/>}</div>
    {summaryMoments.length > 1 && <div className="replay-dice" aria-label="Dice at this event">{summaryMoments.map((moment, index) =>
      <div key={index}><span>{moment.label}</span>{moment.faces.map((face, faceIndex) => <DiceFace key={faceIndex} face={face} selected={moment.selected === faceIndex}/>)}</div>)}</div>}
  </>;
}

function ReplayBoard(props: Parameters<typeof ReplayBoardContent>[0]) {
  return <TeamColorArtProvider home={props.event.state.homeTeamArt} away={props.event.state.awayTeamArt}><ReplayBoardContent {...props}/></TeamColorArtProvider>;
}
