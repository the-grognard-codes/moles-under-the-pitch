import { Fragment, useEffect, useLayoutEffect, useMemo, useRef, useState } from 'react';
import type { ReactNode } from 'react';

import { appendMatchLogLines } from './match-log.ts';
import type { MatchLogLine } from './match-log.ts';
import { LogDie } from './LogDie.tsx';
import { readMatchLogPreferences, saveMatchLogPreferences, subscribeMatchLogPreferences } from './match-log-preferences.ts';
import type { MatchLogPreferences } from './match-log-preferences.ts';
import type { TranscriptRecord } from './transcript-protocol.ts';
import { MatchTextSizeControls, matchTextPixels, readMatchTextSize, saveMatchTextSize } from './MatchTextSizeControls.tsx';
import type { MatchTextSize } from './MatchTextSizeControls.tsx';
import { replayPageSize } from './replay-range.ts';
import './match-log.css';

export type MatchHistoryRange = {
  from: number; end: number; latest: number; busy: boolean; onPage: (from: number, end: number) => void; resetKey?: number;
};

const fontKey = 'ffb.match.log.font-size';
const mountedLogLimit = 100;

function LogText({ line }: { line: MatchLogLine }) {
  const dice = line.dice;
  if (!dice?.inline) return <>{line.text}</>;
  let cursor = 0;
  const parts: ReactNode[] = [];
  const unmatched: number[] = [];
  dice.faces.forEach((face, index) => {
    const expression = new RegExp(`(?<![\\p{L}\\p{N}])${face}(?![\\p{L}\\p{N}])`, 'gu');
    expression.lastIndex = cursor;
    const found = expression.exec(line.text);
    if (!found) { unmatched.push(index); return; }
    if (found.index > cursor) parts.push(line.text.slice(cursor, found.index));
    parts.push(<LogDie key={`die-${index}`} kind={dice.kinds[index] ?? 'd6'} face={face}/>);
    cursor = found.index + found[0].length;
  });
  if (unmatched.length) parts.unshift(<span key="unmatched" className="match-log-dice">{unmatched.map(index =>
    <LogDie key={index} kind={dice.kinds[index] ?? 'd6'} face={dice.faces[index]}/>)}</span>);
  if (cursor < line.text.length) parts.push(line.text.slice(cursor));
  return <>{parts.map((part, index) => <Fragment key={index}>{part}</Fragment>)}</>;
}

export function MatchEventLog({ records: received, loading, unavailable, showSettings = true, minimized = false, headerControls, range: receivedRange }: {
  records: TranscriptRecord[]; loading: boolean; unavailable: boolean; showSettings?: boolean;
  minimized?: boolean; headerControls?: ReactNode; range?: MatchHistoryRange;
}) {
  const [reading, setReading] = useState<{ records: TranscriptRecord[]; range: MatchHistoryRange } | null>(null);
  const pin = reading && receivedRange && reading.range.resetKey === receivedRange.resetKey
    && reading.records[0]?.state.matchId === received[0]?.state.matchId && !minimized ? reading : null;
  const records = pin?.records ?? received;
  const range = pin && receivedRange ? { ...receivedRange, from: pin.range.from, end: pin.range.end } : receivedRange;
  const [preferences, setPreferences] = useState(readMatchLogPreferences);
  const signature = JSON.stringify(preferences);
  const cache = useRef<{ records: TranscriptRecord[]; signature: string; lines: MatchLogLine[] }>({ records: [], signature: '', lines: [] });
  const lines = useMemo(() => {
    const old = cache.current;
    if (old.signature !== signature || old.records.length > records.length || old.records.some((record, index) => record !== records[index]))
      cache.current = { records: [], signature, lines: [] };
    for (let index = cache.current.records.length; index < records.length; index++)
      appendMatchLogLines(cache.current.lines, records[index], preferences);
    cache.current.records = records.slice();
    return cache.current.lines.slice();
  }, [records, signature, preferences]);
  const [fontSize, setFontSize] = useState<MatchTextSize>(() => readMatchTextSize(fontKey));
  const pane = useRef<HTMLDivElement>(null);
  const anchor = useRef<{ key: string; revision: number; offset: number } | null>(null);
  const follow = useRef(true);
  const wasMinimized = useRef(minimized);
  const matchId = records[0]?.state.matchId;
  const [historyEnd, setHistoryEnd] = useState<{ matchId: string | undefined; key: string; revision: number; source: 'reading' | 'paged' } | null>(null);
  const pageChanged = useRef(false);
  const retainedEnd = historyEnd?.matchId === matchId ? historyEnd : null;
  const endIndex = retainedEnd ? lines.findIndex(line => line.key === retainedEnd.key) : -1;
  const fallbackEnd = retainedEnd ? lines.reduce((found, line, index) => line.revision <= retainedEnd.revision ? index : found, -1) : -1;
  const windowEnd = retainedEnd ? Math.min(lines.length, Math.max(1, (endIndex >= 0 ? endIndex : fallbackEnd) + 1)) : lines.length;
  const windowStart = Math.max(0, windowEnd - mountedLogLimit);
  const visibleLines = minimized ? [] : lines.slice(windowStart, windowEnd);
  const showHistory = (end: number) => {
    anchor.current = null;
    follow.current = end >= lines.length;
    pageChanged.current = true;
    const line = lines[Math.max(0, end - 1)];
    setHistoryEnd(end >= lines.length || !line ? null : { matchId, key: line.key, revision: line.revision, source: 'paged' });
  };
  useLayoutEffect(() => {
    anchor.current = null; follow.current = true; setReading(null); setHistoryEnd(null);
  }, [matchId, receivedRange?.resetKey, minimized]);
  const rememberPosition = () => {
    const element = pane.current;
    if (!element || minimized) return;
    if (element.scrollHeight - element.scrollTop - element.clientHeight <= 36) {
      follow.current = true;
      anchor.current = null;
      const contiguous = !pin || receivedRange && receivedRange.from <= pin.range.end && receivedRange.end === receivedRange.latest;
      if (contiguous && retainedEnd?.source === 'reading' && lines.length - windowEnd <= mountedLogLimit) {
        setHistoryEnd(null);
        setReading(null);
      }
      return;
    }
    follow.current = false;
    // Retain the mounted window while a coach reads, even after more than 100 new events.
    if (!retainedEnd && lines[windowEnd - 1]) {
      const last = lines[windowEnd - 1];
      if (range && range.end === range.latest) setReading({ records, range });
      setHistoryEnd({ matchId, key: last.key, revision: last.revision, source: 'reading' });
    }
    const paneTop = element.getBoundingClientRect().top;
    const row = Array.from(element.querySelectorAll<HTMLElement>('[data-log-key]'))
      .find(row => row.getBoundingClientRect().bottom > paneTop);
    if (row) anchor.current = { key: row.dataset.logKey!, revision: Number(row.dataset.revision),
      offset: row.getBoundingClientRect().top - paneTop };
  };
  useLayoutEffect(() => {
    const element = pane.current;
    if (!element) return;
    if (minimized) { wasMinimized.current = true; return; }
    if (wasMinimized.current) { anchor.current = null; follow.current = true; wasMinimized.current = false; }
    if (pageChanged.current) {
      element.scrollTop = follow.current ? element.scrollHeight : 0;
      pageChanged.current = false;
    } else if (anchor.current) {
      const saved = anchor.current;
      const rows = Array.from(element.querySelectorAll<HTMLElement>('[data-log-key]'));
      const row = rows.find(row => row.dataset.logKey === saved.key) ?? rows.find(row => Number(row.dataset.revision) >= saved.revision);
      if (row) element.scrollTop += row.getBoundingClientRect().top - element.getBoundingClientRect().top - saved.offset;
      anchor.current = null;
    } else if (follow.current) element.scrollTop = element.scrollHeight;
  }, [lines, fontSize, minimized, windowEnd]);
  useEffect(() => subscribeMatchLogPreferences(next => {
    if (JSON.stringify(next) === signature) return;
    rememberPosition();
    setPreferences(next);
  }), [signature, lines, historyEnd, range]);
  const hasEarlier = !!range && range.from > 0;
  const hasLater = !!range && range.end < range.latest;
  const selectRange = (from: number, end: number) => {
    setReading(null);
    showHistory(lines.length);
    range?.onPage(from, end);
  };
  const choosePreference = (name: keyof MatchLogPreferences, value: boolean) =>
    saveMatchLogPreferences({ ...preferences, [name]: value });
  return <section className="match-event-log" data-font-size={fontSize} aria-label="Match log">
    <header><h3>Game Log</h3>{!minimized && <MatchTextSizeControls subject="log" size={fontSize} onChange={size => {
      rememberPosition(); setFontSize(size); saveMatchTextSize(fontKey, size);
    }}/>} {headerControls}</header>
    {showSettings && <div className="match-log-settings" role="group" aria-label="Game Log settings">
      {([['debug', 'Debug'], ['movement', 'Movement'], ['rollModifiers', 'Roll modifiers']] as const).map(([name, label]) =>
        <label key={name}><input type="checkbox" checked={preferences[name]}
          onChange={event => choosePreference(name, event.target.checked)}/>{label}</label>)}
    </div>}
    {!lines.length && <p>{loading ? 'Loading recorded history…' : unavailable ? 'Recorded history is unavailable for this match.' : 'No recorded events yet.'}</p>}
    {!minimized && (lines.length > mountedLogLimit || hasEarlier || hasLater) && <nav className="match-log-history" aria-label="Game Log history">
      <button type="button" aria-label="Earlier log events" disabled={range?.busy || windowStart === 0 && !hasEarlier}
        onClick={() => { if (windowStart > 0) showHistory(windowStart);
          else if (range) selectRange(Math.max(0, range.from - replayPageSize), range.from); }}>Earlier</button>
      <span>{range && lines.length <= mountedLogLimit ? `${range.from + 1} to ${range.end} of ${range.latest}` : `${windowStart + 1} to ${windowEnd} of ${lines.length}`}</span>
      <button type="button" aria-label="Later log events" disabled={range?.busy || windowEnd === lines.length && !hasLater}
        onClick={() => { if (windowEnd < lines.length) showHistory(windowEnd + mountedLogLimit);
          else if (range) selectRange(range.end, Math.min(range.end + replayPageSize, range.latest)); }}>Later</button>
      <button type="button" aria-label="Latest log events" disabled={range?.busy || !retainedEnd && !hasLater}
        onClick={() => { if (range && hasLater) selectRange(Math.max(0, range.latest - replayPageSize), range.latest);
          else { setReading(null); showHistory(lines.length); } }}>Latest</button>
    </nav>}
    <div ref={pane} tabIndex={0} role="log" aria-label="Authoritative match events" aria-live={retainedEnd ? 'off' : 'polite'} className="match-event-scroll"
      style={{ fontSize: `${matchTextPixels[fontSize]}px`, lineHeight: 1.5 }}
      onScroll={rememberPosition}>
      {visibleLines.map(line => <p key={line.key} data-log-key={line.key} data-revision={line.revision} aria-live={line.announcement ? 'off' : undefined}>
        {line.dice && !line.dice.inline && <span className="match-log-dice">{line.dice.faces.map((face, index) =>
          <LogDie key={index} kind={line.dice?.kinds[index] ?? 'block'} face={face}
            selected={line.dice?.selected === index} uphill={line.dice?.uphill} chosenBy={line.dice?.chooser}/>)}</span>}
        <LogText line={line}/>{line.debug && <small className="match-log-debug">{line.debug}</small>}</p>)}
    </div>
  </section>;
}
