import { isPermanentReadFailure, ReadBackoff } from './match-read-retry.ts';
import { useEffect, useRef, useState } from 'react';
import { createRoot } from 'react-dom/client';
import { GameView } from './GameView.tsx';
import { BuilderPanel } from './BuilderPanel.tsx';
import { V2Client } from './v2-client.ts';
import { DiagnosticsBoundary, useDiagnostics } from './PerformanceDiagnostics.tsx';
import type { V2Message } from './v2-client.ts';
import type { SavedTeamSummary } from './saved-team-protocol.ts';
import type { MatchResultMetadata, ReplayEvent, ReplayHistoryInfo } from './result-protocol.ts';
import type { TranscriptPage, TranscriptRecord } from './transcript-protocol.ts';
import { HistoryCache } from './history-cache.ts';
import { validateTranscriptOrder } from './transcript-history.ts';
import { ChatHistory, chatPageSize } from './chat-history.ts';
import type { MatchRecordPage } from './match-record-protocol.ts';
import { readReplayRange, replayPageSize } from './replay-range.ts';
import type { MatchHistoryRange } from './MatchEventLog.tsx';
import type { ChatMessage, ChatPage } from './chat-protocol.ts';
import type { RoutePoint, RoutePreview } from './route-protocol.ts';
import type { MovementPlan, MovementRange } from './movement-protocol.ts';
import { MovementRangeQueue, MovementRangeRead, matchesMovementRange } from './movement-range-read.ts';
import { HostedResult } from './HostedResult.tsx';
import { Spectate } from './Spectate.tsx';
import { MatchupTeam } from './MatchupTeam.tsx';
import { currentMatchStatus, resumeTimeLabel } from './current-matches-protocol.ts';
import type { CurrentMatch } from './current-matches-protocol.ts';
import { LobbyConcession } from './lobby-concession.ts';
import { computerCoaches } from './computer-coaches.ts';
import { rosterDisplayName } from './roster-display-name.ts';
import { ComputerCoachPicker } from './ComputerCoachPicker.tsx';
import type { ConcessionStatus } from './lobby-concession.ts';
import './play-brand.css';
import './play-lobby.css';

type ReplaySession = {
  metadata: MatchResultMetadata; history?: ReplayHistoryInfo; records: TranscriptRecord[];
  index: number | null; browsingLog: boolean;
};
const liveHistoryLimit = 128;
const sameHistory = <T,>(current: T[], next: T[]) =>
  current.length === next.length && current.every((item, index) => item === next[index]);

type LobbyMatch = CurrentMatch & { resumeCutoff?: number };
const checkingMatchStatus = (match: LobbyMatch, now: number) => match.resumeCutoff !== undefined && match.resumeCutoff <= now;

function ExpiredMatchAcknowledgement({ connection, matchId, connected }: { connection: V2Client | null; matchId: string; connected: boolean }) {
  const attempt = connection?.expiryAcknowledgement(matchId);
  if (attempt?.error === 'UNSUPPORTED_MESSAGE')
    return <p role="status">Match removal is unavailable on this server.</p>;
  const error = attempt?.status === 'failed' ? acknowledgementError(attempt.error, connected) : '';
  const pending = attempt?.status === 'pending';
  return <div className="expired-match-acknowledgement">
    <button type="button" disabled={!connected || pending} aria-busy={pending} onClick={() => connection?.acknowledgeExpired(matchId)}>
      {pending ? 'Removing match…' : 'Acknowledge and remove'}
    </button>
    {error && <p role="alert">{error}</p>}
  </div>;
}

function acknowledgementError(code: string | undefined, connected: boolean): string {
  if (!connected) return 'Removal could not be confirmed. Reconnect to try again.';
  if (code === 'MATCH_NOT_EXPIRED') return 'This match is still resumable. Refresh your games.';
  if (code === 'NOT_FOUND') return 'This match is unavailable for this account.';
  if (code === 'ACKNOWLEDGEMENT_OUTCOME_UNKNOWN') return 'Removal could not be confirmed. Try again.';
  if (code === 'RATE_LIMITED') return 'Match removal is busy. Wait a moment, then try again.';
  return 'The expired match could not be removed. Try again.';
}

declare global {
  interface Window { matchStateObserver?: EventTarget }
}

export function mountPlay(element: HTMLElement, options: { url: string; getToken: () => Promise<string>; environment?: string }) {
  const root = createRoot(element);
  root.render(<DiagnosticsBoundary environment={options.environment}><Play options={options} /></DiagnosticsBoundary>);
  return () => root.unmount();
}

export function mountBuilder(element: HTMLElement, options: { url: string; getToken: () => Promise<string> }) {
  const root = createRoot(element);
  root.render(<BuilderPanel options={options} />);
  return () => root.unmount();
}

export function mountSpectate(element: HTMLElement, options: { url: string; getToken: () => Promise<string> }) {
  const root = createRoot(element);
  root.render(<Spectate options={options} />);
  return () => root.unmount();
}

function Play({ options }: { options: { url: string; getToken: () => Promise<string> } }) {
  const diagnostics = useDiagnostics()?.service;
  const matchRoute = location.pathname === '/play/match';
  const resultRoute = location.pathname === '/play/result';
  const watchRoute = matchRoute && new URLSearchParams(location.search).get('watch') === '1';
  const [, redraw] = useState(0);
  const [status, setStatus] = useState('Connecting');
  const [error, setError] = useState('');
  const [setupErrors, setSetupErrors] = useState<string[]>([]);
  const [teams, setTeams] = useState<SavedTeamSummary[]>([]);
  const [playMode, setPlayMode] = useState<'human' | 'computer'>('human');
  const [computerAvailable, setComputerAvailable] = useState(false);
  const [computerId, setComputerId] = useState(computerCoaches[0].id!);
  const computerCoach = computerCoaches.find(coach => coach.id === computerId)!;
  const [teamId, setTeamId] = useState('');
  const [computerTeamId, setComputerTeamId] = useState('');
  const [invite, setInvite] = useState(() => new URLSearchParams(location.search).get('invite') ?? sessionStorage.getItem('moles.play.invitation') ?? '');
  const [matchId, setMatchId] = useState(() => new URLSearchParams(location.search).get('matchId') ?? '');
  const [prepared, setPrepared] = useState<V2Message | null>(null);
  const [currentMatches, setCurrentMatches] = useState<LobbyMatch[]>([]);
  const [lobbyNow, setLobbyNow] = useState(() => performance.now());
  const [currentMatchesLoading, setCurrentMatchesLoading] = useState(false);
  const [currentMatchesError, setCurrentMatchesError] = useState('');
  const [currentMatchesThrottled, setCurrentMatchesThrottled] = useState(false);
  const refreshCurrentMatches = useRef<(() => void) | null>(null);
  const [confirmConcession, setConfirmConcession] = useState<string | null>(null);
  const [concessionStatus, setConcessionStatus] = useState<ConcessionStatus>({ matchId: null, busy: false, text: '' });
  const concessionRef = useRef<LobbyConcession | null>(null);
  const [result, setResult] = useState<MatchResultMetadata | null>(null);
  const [replayEvent, setReplayEvent] = useState<ReplayEvent | null>(null);
  const [replayIndex, setReplayIndex] = useState<number | null>(null);
  const [resultPending, setResultPending] = useState(false);
  const [replayHistory, setReplayHistory] = useState<ReplayHistoryInfo>();
  const [replayRecords, setReplayRecords] = useState<TranscriptRecord[]>([]);
  const resultActions = useRef<{ load: () => void; replay: (index: number, seek?: boolean) => void; log: (from: number, end: number) => void } | null>(null);
  const [fullscreen, setFullscreen] = useState(!!document.fullscreenElement);
  const [logRecords, setLogRecords] = useState<TranscriptRecord[]>([]);
  const [liveRecords, setLiveRecords] = useState<TranscriptRecord[]>([]);
  const [liveLogEnd, setLiveLogEnd] = useState(0);
  const [liveReadFailed, setLiveReadFailed] = useState(false);
  const liveLogAction = useRef<(from: number, end: number) => void>(() => {});
  const [logLoading, setLogLoading] = useState(false);
  const [logUnavailable, setLogUnavailable] = useState(false);
  const [chatMessages, setChatMessages] = useState<ChatMessage[]>([]);
  const [chatLoading, setChatLoading] = useState(matchRoute || resultRoute);
  const [chatUnavailable, setChatUnavailable] = useState(false);
  const [chatReadFailed, setChatReadFailed] = useState(false);
  const retryChatRead = useRef<() => void>(() => {});
  const [chatSendError, setChatSendError] = useState('');
  const [chatSent, setChatSent] = useState<{ text: string; id: string } | null>(null);
  const [chatLatest, setChatLatest] = useState(0);
  const chatPageAction = useRef<(from: number, end: number) => void>(() => {});
  const chatSendRef = useRef<string | null>(null);
  const [routePreview, setRoutePreview] = useState<RoutePreview | null>(null);
  const [routeError, setRouteError] = useState('');
  const routeRequestRef = useRef<string | null>(null);
  const [movementPlan, setMovementPlan] = useState<MovementPlan | null>(null);
  const [movementError, setMovementError] = useState('');
  const movementRequestRef = useRef<{ id: string; revision: number } | null>(null);
  const [rangeResult, setRangeResult] = useState<{ matchId: string; range: MovementRange } | null>(null);
  const rangeRead = useRef(new MovementRangeRead());
  const rangeQueue = useRef<MovementRangeQueue | null>(null);
  const selectedRangePlayer = useRef<string | null>(null);
  const client = useRef<V2Client | null>(null);
  const activationWindow = useRef<{ requestId: string; matchId: string; popup: Window | null } | null>(null);
  useEffect(() => {
    const updateFullscreen = () => setFullscreen(!!document.fullscreenElement);
    document.addEventListener('fullscreenchange', updateFullscreen);
    return () => document.removeEventListener('fullscreenchange', updateFullscreen);
  }, []);
  useEffect(() => {
    let resultRequest: { id: string; indexed: boolean } | null = null;
    const historyReads = new Map<string, { receive: (message: V2Message) => void; reject: (error: Error) => void }>();
    const logCache = new HistoryCache<TranscriptRecord>(liveHistoryLimit, matchRoute ? validateTranscriptOrder : undefined);
    const playbackCache = new HistoryCache<TranscriptRecord>(liveHistoryLimit, validateTranscriptOrder);
    const chat = new ChatHistory();
    let historyGeneration = 0;
    let replaySession: ReplaySession | null = null;
    let readingReplay = false;
    const loadResult = (indexed = true) => {
      if (readingReplay || resultRequest) return;
      const id = connection.request('matchResult', { operation: 'load', matchId, ...(indexed && { includeHistory: true }) });
      resultRequest = { id, indexed };
      setResultPending(true);
    };
    const readPage = <T,>(type: string, fields: object) => new Promise<T>((resolve, reject) => {
      const id = connection.request(type, { matchId, ...fields });
      historyReads.set(id, { receive: message => resolve(message.page as T), reject });
    });
    const transcript = (from: number, limit: number) => readPage<TranscriptPage>('matchTranscript', { from, limit });
    const readWindow = (session: ReplaySession, from: number, end: number) =>
      logCache.fill(from, end, end - from, async (from, limit) => {
        const records = await readReplayRange({
          transcript, records: (position, limit) => readPage<MatchRecordPage>('matchRecordPage', { ...position, limit }),
        }, session.metadata.eventCount, from, from + limit, session.history ?? { turns: [], homeName: '', awayName: '' }, session.metadata.formatVersion === 4);
        if (replaySession !== session) throw Error('Replay session closed');
        return records;
      });
    const replay = async (index: number, seek = false) => {
      if (readingReplay || resultRequest) return;
      const session = replaySession;
      if (!session || session.metadata.formatVersion === 1) {
        try {
          resultRequest = { id: connection.request('matchResult', { operation: 'replay', matchId, index }), indexed: false };
          setResultPending(true);
        } catch (failure) { setError(failure instanceof Error ? failure.message : 'Replay could not be read.'); }
        return;
      }
      readingReplay = true;
      setResultPending(true);
      try {
        let records = session.records;
        if (!records.some(record => record.revision === index)) {
          const from = Math.max(0, index - replayPageSize + 1);
          const end = Math.min(index + replayPageSize, session.metadata.eventCount);
          records = await readWindow(session, from, end);
        }
        if (replaySession !== session) return;
        const record = records.find(record => record.revision === index);
        if (!record) throw Error('Incomplete replay history');
        session.records = records;
        session.index = index;
        if (seek) session.browsingLog = false;
        setReplayRecords(records);
        if (!session.browsingLog) setLogRecords(records.filter(record => record.revision <= index));
        setReplayEvent({ revision: index, kind: record.kind, state: record.state });
        setReplayIndex(index);
        setLogUnavailable(false);
        if (session.metadata.formatVersion >= 3) showReplayChat(index, seek);
      } catch (failure) {
        if (replaySession === session) setError(failure instanceof Error ? failure.message : 'Replay could not be read.');
      } finally {
        if (replaySession === session) { readingReplay = false; setResultPending(false); }
      }
    };
    const pageReplayLog = async (from: number, end: number) => {
      if (!replaySession || readingReplay || resultRequest) return;
      const session = replaySession;
      readingReplay = true;
      setLogLoading(true);
      try {
        const records = await readWindow(session, from, end);
        if (replaySession === session) {
          session.browsingLog = end !== (session.index ?? -1) + 1;
          setLogRecords(records);
          setLogUnavailable(false);
        }
      } catch (failure) {
        if (replaySession === session) {
          setLogUnavailable(true);
          setError(failure instanceof Error ? failure.message : 'Recorded history could not be read.');
        }
      } finally {
        if (replaySession === session) { readingReplay = false; setLogLoading(false); }
      }
    };
    let logRetryTimer: number | undefined;
    const logBackoff = new ReadBackoff();
    let includeResumeDetails = true;
    let currentMatchesRequest: string | null = null;
    let matchesInProgress: LobbyMatch[] = [];
    let refreshQueued = false;
    let shownMatches: LobbyMatch[] = [];
    let previousSample = -Infinity;
    let countdownTimer: number | undefined;
    const requestCurrentMatches = (after: string | null = null) => {
      if (matchRoute || resultRoute || !connection.accountId) return;
      if (currentMatchesRequest) { refreshQueued = true; return; }
      try {
        if (after === null) matchesInProgress = [];
        currentMatchesRequest = connection.request('currentMatches', {
          after, ...(includeResumeDetails ? { includeResumeDetails: true } : {}),
        });
        setCurrentMatchesLoading(true); setCurrentMatchesError('');
      } catch { setCurrentMatchesLoading(false); setCurrentMatchesThrottled(false); setCurrentMatchesError('Reconnect to refresh your current games.'); }
    };
    const sampleCountdown = () => {
      window.clearTimeout(countdownTimer);
      if (document.visibilityState !== 'visible') return false;
      const now = performance.now();
      let nextCutoff = Infinity;
      let reachedZero = false;
      for (const { resumeCutoff } of shownMatches) {
        if (resumeCutoff === undefined) continue;
        if (resumeCutoff > now) nextCutoff = Math.min(nextCutoff, resumeCutoff);
        else if (resumeCutoff > previousSample) reachedZero = true;
      }
      previousSample = now;
      if (reachedZero || nextCutoff < Infinity) setLobbyNow(now);
      if (nextCutoff < Infinity) countdownTimer = window.setTimeout(() => {
        if (sampleCountdown()) requestCurrentMatches();
      }, Math.max(1, Math.min(nextCutoff - now, 1000)));
      return reachedZero;
    };
    let chatBusy = false;
    let chatUnavailable = false;
    let chatSelection: { from: number; end: number } | null = null;
    let chatRevision: number | null = null;
    let chatReplayEnd: { revision: number; end: number } | null = null;
    let refreshChat = false;
    let probeChat = false;
    let chatSnapshotSeen = false;
    let chatInitialized = false;
    let chatRetryTimer: number | undefined;
    const chatBackoff = new ReadBackoff();
    const chatRead = (from: number, limit: number) => readPage<ChatPage>('matchChat', { operation: 'load', from, limit });
    const updateChat = async () => {
      if (chatBusy || chatUnavailable || chatRetryTimer !== undefined || !refreshChat) return;
      refreshChat = false;
      const generation = historyGeneration;
      const revision = chatRevision;
      const selection = chatSelection;
      const probing = probeChat || chat.total === null;
      probeChat = false;
      chatBusy = true;
      if (!chatInitialized) setChatLoading(true);
      const read = async (from: number, limit: number) => {
        const page = await chatRead(from, limit);
        if (historyGeneration !== generation) throw Error('Chat session closed');
        return page;
      };
      try {
        if (probing) chat.accept(await read(chat.total ?? 0, 1));
        const end = revision === null ? chat.total! : chatReplayEnd?.revision === revision ? chatReplayEnd.end
          : await chat.endAt(revision, read);
        if (revision !== null) chatReplayEnd = { revision, end };
        const visibleEnd = selection ? Math.min(end, selection.end) : end;
        const from = selection ? Math.min(visibleEnd, selection.from) : Math.max(0, visibleEnd - chatPageSize);
        const messages = await chat.window(from, visibleEnd, read);
        if (historyGeneration !== generation || chatSelection !== selection || chatRevision !== revision) return;
        setChatMessages(current => sameHistory(current, messages) ? current : messages);
        setChatLatest(end);
        setChatReadFailed(false);
        chatInitialized = true;
        chatBackoff.reset();
        if (revision === null && chat.total! > end) refreshChat = true;
      } catch (failure) {
        if (historyGeneration !== generation || chatSelection !== selection || chatRevision !== revision) return;
        const code = failure instanceof Error ? failure.message : '';
        if (['CHAT UNAVAILABLE', 'REPLAY UNSUPPORTED', 'NOT FOUND', 'AUTHORIZATION'].includes(code)) {
          chatUnavailable = true;
          refreshChat = false;
          setChatUnavailable(true);
        } else if (connection.accountId && chatBackoff.attempts < 3) {
          probeChat ||= probing;
          refreshChat = true;
          chatRetryTimer = window.setTimeout(() => {
            chatRetryTimer = undefined;
            void updateChat();
          }, chatBackoff.nextDelay());
        } else {
          probeChat ||= probing;
          setChatReadFailed(true);
          chatBackoff.reset();
        }
      } finally {
        if (historyGeneration === generation) {
          chatBusy = false;
          if (!refreshChat) setChatLoading(false);
          void updateChat();
        }
      }
    };
    const requestChat = (probe = false) => {
      probeChat ||= probe;
      refreshChat = true;
      void updateChat();
    };
    const showReplayChat = (revision: number, seek: boolean) => {
      chatRevision = revision;
      if (seek) {
        chatSelection = null;
        if (!chatUnavailable) setChatLoading(true);
      }
      requestChat();
    };
    chatPageAction.current = (from, end) => {
      if (chatUnavailable) return;
      const latest = chatRevision === null ? chat.total : chatReplayEnd?.end;
      chatSelection = end === latest && from === Math.max(0, end - chatPageSize) ? null : { from, end };
      setChatLoading(true);
      requestChat();
    };
    retryChatRead.current = () => {
      setChatReadFailed(false);
      setChatLoading(true);
      requestChat();
    };

    let liveCursor: number | null = null;
    let liveEnd = 0;
    let liveRead: string | null = null;
    let emptyLiveRead = false;
    let liveHistoryUnavailable = false;
    let liveLogSelection: { from: number; end: number } | null = null;
    let readingOlderLog = false;
    const showLiveTail = () => {
      if (liveLogSelection || liveCursor === null) return;
      const records = playbackCache.suffix(liveCursor, replayPageSize);
      if (records.length) setLogRecords(current => sameHistory(current, records) ? current : records);
    };
    const logReadFailed = (code: string) => {
      if ((connection.coachChanges || connection.spectatorChanges) && !isPermanentReadFailure(code) && logBackoff.attempts < 3) {
        logRetryTimer = window.setTimeout(() => {
          logRetryTimer = undefined;
          requestLog();
        }, logBackoff.nextDelay());
      } else {
        liveHistoryUnavailable = true;
        setLiveReadFailed(true);
        if (!liveLogSelection) setLogUnavailable(true);
        setLogLoading(false);
      }
    };
    const requestLog = (prefetch = false) => {
      if (liveCursor === null || liveHistoryUnavailable || connection.expiredMatchId === matchId) return;
      while (liveCursor < liveEnd && playbackCache.get(liveCursor)) liveCursor++;
      const records = playbackCache.suffix(liveCursor, liveHistoryLimit);
      setLiveRecords(current => sameHistory(current, records) ? current : records);
      showLiveTail();
      if (liveRead || logRetryTimer !== undefined || !prefetch && liveCursor >= liveEnd) return;
      try {
        const { from, next } = playbackCache.missing(liveCursor, Math.max(liveEnd, liveCursor + 1), replayPageSize);
        liveRead = connection.request('matchTranscript', { matchId, from, limit: prefetch ? replayPageSize : next - from });
        if (!liveLogSelection) setLogLoading(true);
      } catch { logReadFailed('SEND_FAILED'); }
    };
    liveLogAction.current = async (from, end) => {
      if (readingOlderLog) return;
      if (end === liveEnd && from === Math.max(0, end - replayPageSize)) {
        liveLogSelection = null;
        showLiveTail();
        requestLog();
        return;
      }
      const generation = historyGeneration;
      readingOlderLog = true;
      setLogLoading(true);
      try {
        const records = await logCache.fill(from, end, replayPageSize, async (from, limit) => {
          const page = await transcript(from, limit);
          if (historyGeneration !== generation) throw Error('Live session closed');
          return page.records;
        });
        if (historyGeneration !== generation) return;
        liveLogSelection = { from, end };
        setLogRecords(records);
        setLogUnavailable(false);
      } catch {
        if (historyGeneration === generation) setLogUnavailable(true);
      } finally {
        if (historyGeneration === generation) { readingOlderLog = false; setLogLoading(false); }
      }
    };
    const visibility = () => {
      if (!matchRoute) return;
      if (document.hidden) liveCursor = null;
      else if (connection.state?.matchId === matchId) {
        liveCursor ??= Math.max(0, connection.state.revision + 1 - replayPageSize);
        requestLog();
      }
    };
    document.addEventListener('visibilitychange', visibility);
    const connection = new V2Client({ ...options, diagnostics, storage: sessionStorage, purpose: matchRoute || resultRoute ? 'play' : 'preparation',
      initialMatch: matchRoute && matchIdPattern.test(matchId) ? { matchId, watch: watchRoute } : undefined,
      onChange: message => {
      const historyRead = historyReads.get(message.requestId);
      if (historyRead) {
        historyReads.delete(message.requestId);
        if (message.type === 'error') historyRead.reject(Error(message.code.replaceAll('_', ' ')));
        else historyRead.receive(message);
        return;
      }
      if (concessionRef.current?.receive(message)) requestCurrentMatches();
      // Legacy servers can return the next record on a read queued after the mutation.
      if (message.type === 'pending' && message.mutation && message.requestType === 'setup'
        && ['action', 'route', 'movement'].includes(message.operation)
        && !connection.liveTranscript && connection.state?.matchId === matchId) requestLog(true);
      if (window.matchStateObserver && (message.type === 'setupState' && message.state || message.type === 'matchTranscript' || message.type === 'stagedPlacement'))
        window.matchStateObserver.dispatchEvent(new CustomEvent('applied', {
          detail: { state: connection.state, recorded: connection.appliedRecord, message },
        }));
      if (message.type === 'status') {
        resultRequest = null;
        replaySession = null; readingReplay = false;
        historyGeneration++;
        for (const read of historyReads.values()) read.reject(Error('History connection closed.'));
        historyReads.clear();
        if (resultRoute) {
          setReplayHistory(undefined); setReplayRecords([]); setLogRecords([]);
          chatRevision = null;
          chatReplayEnd = null;
        }
        window.clearTimeout(logRetryTimer); logRetryTimer = undefined; logBackoff.reset();
        window.clearTimeout(chatRetryTimer); chatRetryTimer = undefined; chatBackoff.reset();
        currentMatchesRequest = null; refreshQueued = false;
        includeResumeDetails = true;
        shownMatches = []; window.clearTimeout(countdownTimer);
        setCurrentMatches([]); setCurrentMatchesLoading(false);
        liveRead = null; liveCursor = null; emptyLiveRead = false; readingOlderLog = false; setLogLoading(false);
        chatBusy = false; refreshChat = false; probeChat = false; chatSnapshotSeen = false; chatUnavailable = false; setChatUnavailable(false); chatSendRef.current = null; setChatLoading(false);
        chatInitialized = false; setChatReadFailed(false);
        routeRequestRef.current = null; setRoutePreview(null); setRouteError('');
        if (message.code === 'DISCONNECTED') { activationWindow.current?.popup?.close(); activationWindow.current = null; }
        setComputerAvailable(false);
        setStatus(message.code === 'CONNECTING' ? 'Connecting' : 'Disconnected'); setTeams([]); setPrepared(null); setResult(null); setReplayEvent(null); setReplayIndex(null); setResultPending(false);
      }
      if (message.type === 'authentication') { setStatus('Connected'); setError(''); liveHistoryUnavailable = false; setLogUnavailable(false); setLiveReadFailed(false);
        requestCurrentMatches();
        if (resultRoute && matchIdPattern.test(matchId)) loadResult();
        if (!matchRoute && !resultRoute) connection.request('computer', { operation: 'status' }); }
      if (message.type === 'expiredAcknowledgement') {
        if (message.accepted) {
          if (matchRoute && message.matchId === matchId) location.assign('/play');
          else requestCurrentMatches();
        } else if (connection.expiryAcknowledgement(message.matchId)?.error === 'MATCH_NOT_EXPIRED') requestCurrentMatches();
        redraw(value => value + 1);
        return;
      }
      if (message.type === 'currentMatches' && message.requestId === currentMatchesRequest) {
        currentMatchesRequest = null;
        if (message.serverNow === undefined) includeResumeDetails = false;
        // Convert each page as it arrives so device clock changes and pagination cannot skew its countdowns.
        const receivedAt = performance.now();
        for (const match of message.matches as CurrentMatch[]) {
          matchesInProgress.push(match.resumeUntil === undefined ? match : {
            ...match, resumeCutoff: receivedAt + (match.resumeUntil - message.serverNow),
          });
        }
        if (message.next !== null) requestCurrentMatches(message.next);
        else {
          shownMatches = matchesInProgress;
          previousSample = -Infinity;
          if (sampleCountdown()) refreshQueued = true;
          setCurrentMatches(shownMatches); setCurrentMatchesLoading(false);
          if (refreshQueued) { refreshQueued = false; requestCurrentMatches(); }
        }
      }
      const currentMatchesFailure = message.type === 'error' && currentMatchesRequest !== null && message.requestId === currentMatchesRequest;
      if (currentMatchesFailure) {
        currentMatchesRequest = null;
        if (includeResumeDetails && ['MALFORMED_MESSAGE', 'UNSUPPORTED_MESSAGE'].includes(message.code)) {
          includeResumeDetails = false;
          refreshQueued = false;
          requestCurrentMatches();
          return;
        }
        setCurrentMatchesLoading(false);
        setCurrentMatchesThrottled(message.code === 'RATE_LIMITED');
        setCurrentMatchesError(message.code === 'RATE_LIMITED' ? 'Game refresh is busy. Your games are kept; the next refresh will wait briefly.' : 'Your current games could not be refreshed. Try again after reconnecting.');
        if (refreshQueued) { refreshQueued = false; if (message.code !== 'RATE_LIMITED') requestCurrentMatches(); }
      }
      if (message.type === 'computer' && ['READY', 'UNAVAILABLE'].includes(message.code)) {
        setComputerAvailable(message.code === 'READY');
      }
      const currentState = connection.state;
      if (message.type === 'setupState' && message.state?.matchId === matchId && currentState?.matchId === matchId) {
        const end = currentState.revision + 1;
        liveEnd = Math.max(liveEnd, end);
        setLiveLogEnd(liveEnd);
        liveCursor ??= Math.max(0, end - replayPageSize);
        if (!document.hidden) requestLog();
        else liveCursor = null;
        const total = message.chatTotal ?? currentState.chatWatermark;
        if (total !== undefined && total > (chat.total ?? -1)) {
          chat.total = total;
          requestChat();
        } else if (!chatSnapshotSeen && total === undefined || message.repairChat) requestChat(true);
        else if (!chatSnapshotSeen) requestChat();
        chatSnapshotSeen = true;
      }
      if (message.type === 'publicationDelayed' && message.family === 'CHAT' && message.matchId === matchId) requestChat(true);
      if (message.type === 'setupState') setSetupErrors(message.code === 'ILLEGAL_SETUP'
        ? message.setupErrors?.length ? message.setupErrors : ['This setup is not legal. Adjust the formation and confirm again.'] : []);
      const chatFailure = message.type === 'error' && chatSendRef.current !== null && message.requestId === chatSendRef.current;
      if (message.type === 'matchChat' && message.matchId === matchId) {
        chat.accept(message.page);
        if (!chatSelection) requestChat();
        else setChatLatest(chat.total!);
        if (message.requestId !== null && message.page.messages.length === 1
          && message.page.messages[0].authorId === connection.accountId) {
          chatSendRef.current = null; setChatSendError('');
          setChatSent({ text: message.page.messages[0].text, id: message.requestId });
        }
      }
      if (message.type === 'error' && chatSendRef.current !== null && message.requestId === chatSendRef.current) {
        chatSendRef.current = null; setChatSendError(message.code.replaceAll('_', ' '));
      }
      const routeFailure = routeRequestRef.current !== null && message.type === 'error' && message.requestId === routeRequestRef.current;
      const movementFailure = movementRequestRef.current !== null && message.type === 'error' && message.requestId === movementRequestRef.current.id;
      const rangeFailure = message.type === 'error' && rangeRead.current.isRead(message.requestId);
      if (message.type === 'movementRange') {
        const current = rangeRead.current.expects(message.requestId);
        const range = rangeRead.current.accept({ requestId: message.requestId,
          matchId: message.matchId, range: message.range }, connection.state);
        if (current && range && range.playerId === selectedRangePlayer.current) setRangeResult({ matchId: message.matchId, range });
        rangeQueue.current?.finish(message.requestId);
      }
      if (rangeFailure) {
        rangeRead.current.finish(message.requestId);
        rangeQueue.current?.finish(message.requestId);
      }
      if (message.type === 'movementPreview' && message.requestId === movementRequestRef.current?.id) {
        movementRequestRef.current = null; setMovementPlan(message.plan); setMovementError('');
      }
      if (message.type === 'error' && message.requestId === movementRequestRef.current?.id) {
        movementRequestRef.current = null; setMovementPlan(null); setMovementError(message.code.replaceAll('_', ' '));
      }
      if (message.type === 'setupState' && message.state) {
        const revision = message.state.revision;
        setMovementPlan(plan => plan?.route.revision === revision ? plan : null);
        if (movementRequestRef.current?.revision !== revision) movementRequestRef.current = null;
        rangeRead.current.invalidate(message.state);
        rangeQueue.current?.invalidate(message.state);
        setRangeResult(result => result && result.matchId === message.state.matchId && result.range.revision === revision ? result : null);
      }
      if (message.type === 'status' && message.code === 'DISCONNECTED') {
        movementRequestRef.current = null;
        setMovementPlan(null); setMovementError('');
        rangeRead.current.reset(); setRangeResult(null);
        selectedRangePlayer.current = null;
        rangeQueue.current?.reset();
      }
      if (message.type === 'routePreview' && message.requestId === routeRequestRef.current) {
        routeRequestRef.current = null; setRoutePreview(message.route); setRouteError('');
      }
      if (message.type === 'error' && message.requestId === routeRequestRef.current) {
        routeRequestRef.current = null; setRoutePreview(null); setRouteError(message.code.replaceAll('_', ' '));
      }
      if (message.type === 'matchTranscript' && message.matchId === matchId) {
        const page: TranscriptPage = message.page;
        logCache.accept(page.records);
        playbackCache.accept(page.records);
        if (liveRead !== null && message.requestId === liveRead) {
          liveRead = null;
          if (!readingOlderLog) setLogLoading(false);
          if (page.records.length) {
            emptyLiveRead = false;
            logBackoff.reset();
            setLiveReadFailed(false);
          } else if (page.from < liveEnd && !playbackCache.get(page.from)) {
            if (emptyLiveRead) {
              logReadFailed('INCOMPLETE_HISTORY');
              return;
            }
            emptyLiveRead = true;
          }
        }
        if (!document.hidden) requestLog();
      }
      if (message.type === 'error' && liveRead !== null && message.requestId === liveRead) {
        liveRead = null;
        logReadFailed(message.code);
      }
      const failedLaunch = message.type === 'error' && activationWindow.current?.requestId === message.requestId ? activationWindow.current : null;
      if (failedLaunch) { failedLaunch.popup?.close(); activationWindow.current = null; }
      if (resultRequest && message.requestId === resultRequest.id && (message.type === 'matchResult' || message.type === 'error')) {
        const request = resultRequest;
        resultRequest = null;
        setResultPending(false);
        if (request.indexed && ['INVALID_REQUEST', 'MALFORMED_MESSAGE', 'UNSUPPORTED_MESSAGE'].includes(message.code)) {
          loadResult(false);
          return;
        }
        if (message.type === 'matchResult' && message.code === 'ACCEPTED') {
          if (message.result.formatVersion < 3) { chatUnavailable = true; setChatUnavailable(true); setChatLoading(false); }
          setResult(message.result);
          if (message.event) {
            setReplayEvent(message.event); setReplayIndex(message.event.revision);
          } else {
            replaySession = { metadata: message.result, history: message.history, records: [], index: null, browsingLog: false };
            setReplayHistory(message.history);
            setReplayRecords([]); setReplayEvent(null); setReplayIndex(null); setLogRecords([]);
            setChatMessages([]); setChatLatest(0); setChatLoading(false); setChatReadFailed(false);
            chatInitialized = false;
            chatRevision = -1; chatSelection = null;
          }
          setError('');
        }
      }
      if (message.code === 'VIEW_UNAVAILABLE' || message.code === 'NOT_FOUND') { setPrepared(null); setInvite(''); }
      if (message.type === 'savedTeam' && message.code === 'OK') {
        if (message.document) connection.request('savedTeam', { operation: 'list' });
        else if (Array.isArray(message.teams)) {
          setTeams(message.teams);
          const current = (previous: string) => message.teams.some((team: SavedTeamSummary) => team.teamId === previous && team.eligibility === 'CURRENT')
            ? previous : message.teams.find((team: SavedTeamSummary) => team.eligibility === 'CURRENT')?.teamId || '';
          setTeamId(current); setComputerTeamId(current);
        }
      }
      if (message.type === 'preparedMatch' && ['STALE_TEAM_REVISION', 'NOT_FOUND', 'MIGRATION_REQUIRED', 'VERSION_UNAVAILABLE', 'VALIDATION_FAILED'].includes(message.code))
        connection.request('savedTeam', { operation: 'list' });
      if (message.type === 'preparedMatch') {
        const launch = activationWindow.current?.requestId === message.requestId ? activationWindow.current : null;
        if (launch) activationWindow.current = null;
        if (message.code === 'ACCEPTED') {
          sessionStorage.removeItem('moles.play.invitation');
          setPrepared(message); setMatchId(message.document.matchId);
          requestCurrentMatches();
          setInvite(message.invitationCode ?? '');
          if (launch) {
            if (message.document.lifecycle === 'ACTIVATED' && message.document.matchId === launch.matchId) {
              const url = matchUrl(launch.matchId, false);
              let opened = false;
              if (launch.popup && !launch.popup.closed) {
                try { launch.popup.location.replace(url); opened = true; } catch { /* Fall back to the current tab. */ }
              }
              if (!opened) location.assign(url);
            } else launch.popup?.close();
          }
        } else launch?.popup?.close();
      }
      if (message.code && !['ACCEPTED', 'OK', 'CONNECTING', 'DISCONNECTED'].includes(message.code)
        && !routeFailure
        && !movementFailure
        && !(rangeFailure && message.code === 'STALE_REVISION')
        && !currentMatchesFailure
        && !chatFailure
        && !(message.type === 'error' && message.code === 'REPLAY_UNSUPPORTED')
        && !['READY', 'INVITED', 'UNAVAILABLE', 'ILLEGAL_SETUP'].includes(message.code)) setError(message.code === 'NOT_FOUND' && matchRoute
          ? 'This match is unavailable for this account. Return to game setup and choose one of your current games.'
          : message.code === 'RELOAD_REQUIRED' ? 'Reload this tab to use the current match client.'
          : message.code === 'MATCH_SIZE_LIMIT' ? 'The safe size limit has been reached for this match. Other matches remain available.'
          : message.code === 'MATCH_QUARANTINED' ? "This match is unavailable after a server memory failure. Reloads are paused for up to 30 minutes; an administrator can clear the pause. Other matches are available."
          : message.code.replaceAll('_', ' '));
      redraw(value => value + 1);
    } });
    resultActions.current = { load: loadResult, replay: (index, seek) => { void replay(index, seek); }, log: (from, end) => { void pageReplayLog(from, end); } };
    rangeQueue.current = new MovementRangeQueue(() => connection.pending ? null : connection.state, (state, playerId) => {
      try {
        const id = connection.request('movementRange', { matchId: state.matchId, expectedRevision: state.revision, playerId });
        rangeRead.current.begin(id, state, playerId);
        return id;
      } catch (failure) {
        setError(failure instanceof Error ? failure.message : 'Movement guidance could not be requested.');
        return null;
      }
    });
    const refresh = () => {
      if (document.visibilityState !== 'visible' || matchRoute || resultRoute || !connection.accountId) return;
      sampleCountdown();
      connection.request('savedTeam', { operation: 'list' }); requestCurrentMatches();
    };
    const pollCurrentMatches = () => { if (document.visibilityState === 'visible') requestCurrentMatches(); };
    window.addEventListener('focus', refresh);
    document.addEventListener('visibilitychange', refresh);
    const currentMatchesTimer = window.setInterval(pollCurrentMatches, 30_000);
    refreshCurrentMatches.current = requestCurrentMatches;
    client.current = connection;
    concessionRef.current = new LobbyConcession(connection, setConcessionStatus);
    if (!matchRoute && !resultRoute && connection.pending?.request.type === 'setup' && connection.pending.request.operation !== 'concede')
      location.replace(matchUrl(connection.pending.request.matchId, false));
    else if ((matchRoute || resultRoute) && !matchIdPattern.test(matchId)) setError('Enter a valid match ID.');
    else if (matchRoute && connection.pending?.request.type === 'setup' && (connection.pending.request.matchId !== matchId || watchRoute))
      location.replace(matchUrl(connection.pending.request.matchId, false));
    else connection.connect();
    return () => { document.removeEventListener('visibilitychange', visibility); window.clearTimeout(logRetryTimer); window.clearTimeout(chatRetryTimer); rangeQueue.current?.reset(); window.clearInterval(currentMatchesTimer); window.clearTimeout(countdownTimer); window.removeEventListener('focus', refresh); document.removeEventListener('visibilitychange', refresh); activationWindow.current?.popup?.close(); activationWindow.current = null; refreshCurrentMatches.current = null; client.current = null; connection.disconnect(); concessionRef.current = null; };
  }, [options]);
  const connection = client.current;
  const chatRange: MatchHistoryRange | undefined = chatMessages.length ? {
    from: chatMessages[0].index, end: chatMessages.at(-1)!.index + 1, latest: chatLatest,
    busy: chatLoading || chatUnavailable, onPage: (from, end) => chatPageAction.current(from, end),
  } : undefined;
  const retryChat = chatReadFailed && !chatLoading && !chatUnavailable ? retryChatRead.current : undefined;
  const liveLogRange: MatchHistoryRange | undefined = logRecords.length ? {
    from: logRecords[0].revision, end: logRecords.at(-1)!.revision + 1, latest: liveLogEnd,
    busy: logLoading, onPage: (from, end) => liveLogAction.current(from, end),
  } : undefined;
  const connected = status === 'Connected';
  const matchExpired = matchRoute && !watchRoute && connection?.expiredMatchId === matchId;
  const acknowledged = (id: string) => connection?.expiryAcknowledgement(id)?.status === 'accepted';
  const visibleMatches = currentMatches.filter(game => !acknowledged(game.matchId));
  const blocksResume = (id: string) => currentMatches.some(game => game.matchId === id
    && (game.lifecycle === 'EXPIRED' || checkingMatchStatus(game, lobbyNow)));
  const busy = !connected || !!connection?.pending || concessionStatus.busy;
  const selected = teams.find(team => team.teamId === teamId && team.eligibility === 'CURRENT');
  const selectedComputer = teams.find(team => team.teamId === computerTeamId && team.eligibility === 'CURRENT');
  function run(action: () => void) { try { setError(''); action(); } catch (failure) { setError(failure instanceof Error ? failure.message : 'Request could not be sent.'); } }
  function prepare(operation: string) {
    const fields = operation === 'create' ? { teamId, expectedDocumentVersion: selected?.documentVersion }
      : operation === 'join' ? { invitationCode: invite, teamId, expectedDocumentVersion: selected?.documentVersion }
      : { matchId };
    run(() => connection?.request('preparedMatch', { operation, ...fields }, operation !== 'load'));
  }
  function startComputer() {
    run(() => {
      if (!computerCoach.id || !computerAvailable) throw Error('Choose an available AI coach first.');
      if (!selected || !selectedComputer) throw Error('Choose both saved teams first.');
      if (!connection?.request('preparedMatch', { operation: 'createComputer', teamId: selected.teamId,
        expectedDocumentVersion: selected.documentVersion, computerId,
        computerTeamId: selectedComputer.teamId,
        expectedComputerDocumentVersion: selectedComputer.documentVersion }, true))
        throw Error('Reconnect before creating a game.');
    });
  }
  function startGame(newWindow = false) {
    // Explicit new windows must reserve their context before the activation reply.
    let popup: Window | null = null;
    try {
      if (newWindow) {
        popup = window.open('', '_blank', 'popup=yes,width=1440,height=900,menubar=no,toolbar=no,location=no,status=no');
        if (popup) {
          popup.opener = null;
          popup.name = 'moles.play.launched-window';
          popup.document.title = 'Starting game';
          popup.document.body.textContent = 'Waiting for the game server to confirm activation…';
        }
      }
    } catch { popup?.close(); popup = null; }
    try {
      setError('');
      const requestId = connection?.request('preparedMatch', { operation: 'activate', matchId, expectedRevision: prepared?.document.documentVersion }, true);
      if (!requestId) throw Error('Reconnect before starting the game.');
      activationWindow.current = { requestId, matchId, popup };
    } catch (failure) {
      popup?.close();
      setError(failure instanceof Error ? failure.message : 'Game activation could not be sent.');
    }
  }
  function exitMatch() {
    if (document.fullscreenElement) void document.exitFullscreen().catch(() => {});
    if (window.name === 'moles.play.launched-window') {
      window.close();
      if (window.closed) return;
    }
    location.assign(watchRoute ? '/spectate' : '/play');
  }
  function toggleFullscreen() {
    const request = document.fullscreenElement ? document.exitFullscreen() : document.documentElement.requestFullscreen();
    void request.catch(() => setError('Fullscreen is unavailable in this browser window.'));
  }
  return <main className={`play-runtime setup-panel${matchRoute || resultRoute ? ' live-match-page' : ' play-lobby builder-shell'}`}>
    {!matchRoute && <div className={resultRoute ? 'match-page-top' : 'builder-heading'}><div>
      {!resultRoute && <p className="kicker">BB2025 · Matchday</p>}
      <h1>{resultRoute ? 'Match result' : 'Create a game'}</h1>
      {!resultRoute && <p>Bring your team to the pitch. Challenge a friend or take on an AI coach.</p>}
      {(resultRoute || !connected) && <p className="builder-connection" role="status">{status}</p>}{error && <p className="builder-error" role="alert">{error}</p>}
      {!connected && <button onClick={() => connection?.connect()}>Reconnect</button>}
      {resultRoute && connected && <button onClick={() => connection?.disconnect()}>Disconnect</button>}
      {resultRoute && <a href="/play">Match preparation and games</a>}
    </div></div>}
    {matchExpired && <section className="match-connect-panel" aria-labelledby="expired-match-heading">
      <h1 id="expired-match-heading">Match expired</h1><p>The time to resume this match has ended.</p>
      <div className="expired-match-actions">
        <ExpiredMatchAcknowledgement connection={connection} matchId={matchId} connected={connected} />
        {!connected && <button type="button" disabled={status === 'Connecting'} onClick={() => connection?.connect()}>Reconnect</button>}
        <a href="/play">Back to lobby</a>
      </div>
    </section>}
    {matchRoute && !matchExpired && !connection?.state && <section className="match-connect-panel" aria-label="Match connection"><h1>Match</h1><p role="status">{status}</p>{error && <p role="alert">{error}</p>}
      <button type="button" onClick={() => connection?.connect()} disabled={!connection || status === 'Connecting'}>Reconnect</button><button type="button" onClick={exitMatch}>Exit match</button></section>}
    {!matchExpired && connection?.recoveryPending && <section><p>A submitted change needs confirmation. Reconnect with the same account and repeat the exact request.</p><button disabled={!connected || connection.pending?.accountId !== connection.accountId} onClick={() => run(() => connection.retry())}>Repeat retained request</button></section>}
    {!matchRoute && !resultRoute && <>

    <div className="opponent-mode" role="group" aria-label="Opponent type">
      <button type="button" className={playMode === 'human' ? '' : 'button secondary'} aria-pressed={playMode === 'human'} onClick={() => setPlayMode('human')}>Human Opponent</button>
      <button type="button" className={playMode === 'computer' ? '' : 'button secondary'} aria-pressed={playMode === 'computer'} onClick={() => setPlayMode('computer')}>AI Opponent</button>
    </div>
    {playMode === 'human' && <section className="panel" aria-label="Match preparation"><h2>Your game</h2>
      <p>Need a new roster? <a href="/teambuilder">Open Team Builder</a>, validate it, and save the resulting team definition before creating a game.</p>
      <label>Saved team <select value={teamId} onChange={event => setTeamId(event.target.value)}><option value="">Choose a team</option>{teams.map(team => <option key={team.teamId} value={team.teamId} disabled={team.eligibility !== 'CURRENT'}>{team.teamName || 'Unnamed older team'} · {rosterDisplayName(team.rosterId)}{team.eligibility !== 'CURRENT' ? ` · unavailable: ${team.eligibility}` : ''}</option>)}</select></label>
      <button disabled={!connected} onClick={() => run(() => connection?.request('savedTeam', { operation: 'list' }))}>Refresh teams</button>
      <button disabled={busy || !selected} onClick={() => prepare('create')}>Create game</button>
      <label>Invitation code <input value={invite} onChange={event => setInvite(event.target.value)} autoComplete="off" /></label>
      <button disabled={busy || !selected || !invite} onClick={() => prepare('join')}>Join game</button>
      {prepared?.callerRole === 'home' && invite && <p><a href={`/play?invite=${encodeURIComponent(invite)}`}>Invitation link</a> — share with your opponent. Expires after one hour.</p>}
      {prepared?.callerRole === 'home' && prepared.document.lifecycle !== 'ACTIVATED' && <><button disabled={busy} onClick={() => prepare('reissue')}>Refresh invitation</button><button disabled={busy} onClick={() => prepare('release')}>Release disconnected opponent</button></>}
    </section>}
    {playMode === 'computer' && <section className="panel ai-opponents" aria-label="Computer opponent">
      <div className="section-heading"><div><p className="kicker">The coaching dugout</p><h2>Choose your AI opponent</h2></div>
        <button className="button secondary" disabled={!connected} onClick={() => run(() => connection?.request('computer', { operation: 'status' }))}>Refresh computer availability</button></div>
      <ComputerCoachPicker selectedId={computerId} onSelect={setComputerId} />
      <div className="ai-match-setup">
        <div className="ai-roster"><p className="builder-hint">Selected coach · {computerCoach.name}</p>
          <label>Roster for {computerCoach.teamName} <select value={computerTeamId} onChange={event => setComputerTeamId(event.target.value)}><option value="">Choose a roster to clone</option>{teams.map(team => <option key={team.teamId} value={team.teamId} disabled={team.eligibility !== 'CURRENT'}>{team.teamName || 'Unnamed older team'} · {rosterDisplayName(team.rosterId)}</option>)}</select></label>
          <p className="builder-hint">Your opponent gets an independent copy of this roster, named {computerCoach.teamName}.</p></div>
        <div><label>Your saved team <select value={teamId} onChange={event => setTeamId(event.target.value)}><option value="">Choose your team</option>{teams.map(team => <option key={team.teamId} value={team.teamId} disabled={team.eligibility !== 'CURRENT'}>{team.teamName || 'Unnamed older team'} · {rosterDisplayName(team.rosterId)}</option>)}</select></label>
          <p className="builder-hint">Need a roster? <a href="/teambuilder">Open Team Builder</a>.</p></div>
      </div>
      {!computerAvailable && connected && <p className="builder-error" role="status">{computerCoach.name} is offline. Refresh availability to check again.</p>}
      <div className="roster-actions"><button disabled={busy || !selected || !selectedComputer || !computerAvailable || !computerCoach.id} onClick={startComputer}>Create computer game</button>
        <button className="button secondary" disabled={!connected} onClick={() => run(() => connection?.request('savedTeam', { operation: 'list' }))}>Refresh teams</button></div>
    </section>}
    <section className="panel" aria-label="Current game"><h2>Current game</h2>
      <label>Match ID <input value={matchId} onChange={event => setMatchId(event.target.value)} /></label>
      {!blocksResume(matchId) && <>
        <button disabled={!connected || !matchId} onClick={() => prepare('load')}>Reload game setup</button>
        <button disabled={busy || !matchId} onClick={() => run(() => location.assign(matchUrl(matchId, false)))}>Resume play</button>
      </>}
      {prepared?.document.lifecycle === 'AWAITING_SETUP' && <>
        <button disabled={busy} onClick={() => startGame()}>Start game</button>
        <button disabled={busy} onClick={() => startGame(true)}>Start game in a new window</button>
      </>}
      {prepared?.document.lifecycle === 'ACTIVATED' && !blocksResume(prepared.document.matchId)
        && <p role="status">Game ready. <a href={matchUrl(prepared.document.matchId, false)}>Continue in this tab</a> · <a href={matchUrl(prepared.document.matchId, false)} target="_blank" rel="noopener">Open match in a new tab or window</a></p>}
    </section>
    <section className="panel current-games spectate-section" aria-label="Your current games"><div className="spectate-section-heading"><h2>Your current games</h2>
      <button disabled={!connected || currentMatchesLoading} onClick={() => refreshCurrentMatches.current?.()}>Refresh games</button></div>
      {currentMatchesLoading && <p role="status">Loading your games…</p>}
      {currentMatchesError && <p role={currentMatchesThrottled ? 'status' : 'alert'}>{currentMatchesError}</p>}
      {concessionStatus.text && <p role="status">{concessionStatus.text}</p>}
      {connected && !currentMatchesLoading && !currentMatchesError && visibleMatches.length === 0 && <p>You have no unfinished games.</p>}
      <ul className="spectate-games">{visibleMatches.map(game => {
        const checkingStatus = checkingMatchStatus(game, lobbyNow);
        const canResume = game.lifecycle === 'ACTIVATED' && !checkingStatus;
        const resumeLabel = game.resumeCutoff === undefined ? null : resumeTimeLabel(game.resumeCutoff - lobbyNow);
        return <li key={game.matchId}>
          <article className="spectate-game" aria-label={`${game.homeTeamName ?? 'Unavailable game'}${game.awayTeamName ? ` vs. ${game.awayTeamName}` : ''}`}>
            <div className="spectate-game-top">
              <strong className="current-game-status">{checkingStatus ? resumeLabel : currentMatchStatus(game)}</strong>
              {!checkingStatus && resumeLabel && <span className="current-game-resume-time">{resumeLabel}</span>}
            </div>
            <div className="spectate-matchup">
              <MatchupTeam name={game.homeTeamName ?? 'Unavailable game'} side="home">
                {game.homeTeamName && <p>{game.callerRole === 'home' ? 'Your team' : 'Opponent'}</p>}
              </MatchupTeam>
              <div className="spectate-score"><span className="spectate-versus">vs.</span></div>
              <MatchupTeam name={game.awayTeamName ?? (game.lifecycle === 'UNAVAILABLE' ? 'Unavailable team' : 'Waiting for opponent')} side="away">
                {game.awayTeamName && <p>{game.callerRole === 'away' ? 'Your team' : 'Opponent'}</p>}
              </MatchupTeam>
            </div>
            <div className="spectate-game-bottom"><div className="spectate-game-meta">
              {game.homeTeamName && <span>Your team: {game.callerRole === 'home' ? game.homeTeamName : game.awayTeamName}<br/>
                Opponent: {(game.callerRole === 'home' ? game.awayTeamName : game.homeTeamName) ?? 'Waiting for opponent'}</span>}
              {game.lifecycle !== 'EXPIRED' && <details><summary>Game ID</summary><code>{game.matchId}</code></details>}
            </div>{game.lifecycle === 'EXPIRED' ? <ExpiredMatchAcknowledgement connection={connection} matchId={game.matchId} connected={connected} />
              : !checkingStatus && <div className="current-game-actions">
              {canResume ? <a className="button" href={matchUrl(game.matchId, false)}>Resume</a>
                : game.lifecycle === 'UNAVAILABLE' ? <span>Refresh to try again</span>
                : <button disabled={busy} onClick={() => run(() => connection!.request('preparedMatch', { operation: 'load', matchId: game.matchId }))}>Continue setup</button>}
              {canResume && <button className="secondary" disabled={busy} onClick={() => setConfirmConcession(game.matchId)}>Concede</button>}
            </div>}</div>
            {canResume && confirmConcession === game.matchId && <div className="current-game-concession" role="group" aria-label="Confirm concession">
              <p>Concede this match? This cannot be undone.</p>
              <button disabled={busy} onClick={() => run(() => { concessionRef.current!.begin(game.matchId, prepared?.document.matchId ?? null); setConfirmConcession(null); })}>Confirm concession</button>
              <button className="secondary" onClick={() => setConfirmConcession(null)}>Keep playing</button>
            </div>}
          </article>
        </li>;
      })}</ul>
    </section>
    </>}
    {matchRoute && !matchExpired && connection?.state && <GameView key={connection.state.matchId} hosted results={connection.state.callerRole !== 'spectator'} resultUrl={`/play/result?matchId=${encodeURIComponent(connection.state.matchId)}`} view={connection.state} connected={connected} pending={connection.pending?.request.requestId ?? null}
      matchControls={{ fullscreen, toggleFullscreen, exitMatch, reconnect: () => connection.connect(), error }}
      acceptedActionId={connection.lastAcceptedActionId}
      skillUseControls={connection.state.callerRole === 'spectator' ? undefined : {
        preferences: connection.skillUsePreferences, pending: connection.skillUsePending !== null,
        error: connection.skillUseError, saved: connection.skillUseSaved,
        load: () => connection.loadSkillUsePreferences(),
        update: (useCase, mode) => connection.updateSkillUsePreference(useCase, mode),
      }}
      playbackBaseline={connection.playbackBaseline ?? undefined} playbackRecords={liveRecords} playbackUnavailable={liveReadFailed}
      logRecords={logRecords} logLoading={logLoading} logUnavailable={logUnavailable} logRange={liveLogRange}
      chatMessages={chatMessages} chatRange={chatRange} chatLoading={chatLoading} chatUnavailable={chatUnavailable} chatSendError={chatSendError} chatSent={chatSent}
      retryChat={retryChat}
      chatSending={connection.pending?.request.type === 'matchChat'} sendChat={text => run(() => {
        setChatSendError(''); chatSendRef.current = connection.request('matchChat', { operation: 'send', matchId, text }, true);
      })}
      routePreview={routePreview} routeError={routeError} setupErrors={setupErrors}
      movementPlan={movementPlan} movementError={movementError}
      movementRange={rangeResult && rangeResult.matchId === connection.state?.matchId ? rangeResult.range : null}
      requestMovementRange={playerId => {
        selectedRangePlayer.current = playerId;
        const state = connection.state;
        const cached = state && playerId && rangeResult?.matchId === state.matchId
          && matchesMovementRange(rangeResult.range, state, playerId);
        rangeQueue.current?.select(state, cached ? null : playerId);
      }}
      requestMovementPreview={intent => run(() => {
        movementRequestRef.current = null; setMovementPlan(null); setMovementError('');
        if (intent) {
          const state = connection.state!;
          const id = connection.request('movementPreview', { matchId: state.matchId, expectedRevision: state.revision, ...intent });
          movementRequestRef.current = { id, revision: state.revision };
        }
      })}
      requestRoutePreview={points => run(() => {
        setRoutePreview(null); setRouteError(''); routeRequestRef.current = null;
        if (points.length) routeRequestRef.current = connection.request('routePreview', {
          matchId: connection.state!.matchId, expectedRevision: connection.state!.revision, waypoints: points });
      })}
      mutate={(operation, fields = {}) => run(() => { const state = connection.state!; connection.request('setup', { operation, matchId: state.matchId, expectedRevision: state.revision, ...fields }, true); })} />}
    {resultRoute && <HostedResult matchId={matchId} result={result} event={replayEvent} index={replayIndex} pending={resultPending} connected={connected}
      logRecords={logRecords} logLoading={logLoading} logUnavailable={logUnavailable}
      chatMessages={chatMessages} chatRange={chatRange} chatLoading={chatLoading} chatUnavailable={chatUnavailable}
      retryChat={retryChat}
      error={error} history={replayHistory} playbackRecords={replayRecords}
      onLogPage={(from, end) => run(() => resultActions.current?.log(from, end))}
      onLoad={() => run(() => resultActions.current?.load())}
      onReplay={(index, seek) => run(() => resultActions.current?.replay(index, seek))}/>}
  </main>;
}

const matchIdPattern = /^[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}$/;
function matchUrl(matchId: string, watch: boolean) {
  if (!matchIdPattern.test(matchId)) throw Error('Enter a valid match ID.');
  return `/play/match?matchId=${encodeURIComponent(matchId)}${watch ? '&watch=1' : ''}`;
}
