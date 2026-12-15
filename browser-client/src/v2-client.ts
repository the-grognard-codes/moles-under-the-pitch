import { isPermanentReadFailure, ReadBackoff } from './match-read-retry.ts';
import { applyStagedPlacement, decodeSetupStateValue } from './setup-protocol.ts';
import type { SetupState } from './setup-protocol.ts';
import { decodeSavedTeam } from './saved-team-protocol.ts';
import { parseV2Response } from './v2-response.ts';
import { decodePreparedMatch } from './prepared-match-protocol.ts';
import { decodeMatchResult } from './result-protocol.ts';
import { applyMatchRecordPage } from './match-record-reducer.ts';
import type { ReducedMatch } from './match-record-reducer.ts';
import { decodeMatchRecordPage } from './match-record-protocol.ts';
import { RecordedChanges } from './recorded-changes.ts';
import { clientBuild } from './live-keyframe.ts';
import { decodeTranscript } from './transcript-protocol.ts';
import { decodeRoutePreview } from './route-protocol.ts';
import { decodeMovementRange, decodeMovementPreview } from './movement-protocol.ts';
import { decodeChat } from './chat-protocol.ts';
import { assertV2Projection } from './v2-projection.ts';
import { decodeSkillUsePreferences } from './skill-use-preferences.ts';
import type { SkillUseCase, SkillUseMode, SkillUsePreferences } from './skill-use-preferences.ts';
import { decodeServerTiming } from './performance-diagnostics.ts';
import type { PerformanceDiagnostics } from './performance-diagnostics.ts';
import type { ClientPhase } from './diagnostic-trace.ts';

export type V2Message = Record<string, any>;
export type PendingIntent = { accountId: string; request: V2Message };
type ExpiryAcknowledgement = { requestId: string; status: 'pending' | 'accepted' | 'failed'; error?: string };
type ClientOptions = {
  url: string; getToken: () => Promise<string>; onChange: (message: V2Message) => void;
  makeSocket?: (url: string) => WebSocket; storage?: Storage;
  initialMatch?: { matchId: string; watch: boolean };
  browseOnly?: boolean;
  purpose?: 'preparation' | 'play';
  diagnostics?: PerformanceDiagnostics | null;
};
export const v2PendingKey = 'ffb.intent.v2';
const uuid = /^[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}$/;
const uncertain = new Set(['PERSISTENCE_FAILED', 'MATCH_OUTCOME_UNKNOWN', 'SAVE_OUTCOME_UNKNOWN', 'DELETE_OUTCOME_UNKNOWN']);

// Unverified JWT metadata is only a scheduling hint. Authentication stays on the server.
function credentialExpiry(bearer: string) {
  try {
    const [header, payload] = bearer.split('.');
    if (!header || !payload) return;
    const { exp } = JSON.parse(atob(payload.replace(/-/g, '+').replace(/_/g, '/')));
    const remaining = exp * 1000 - Date.now();
    if (Number.isSafeInteger(exp) && remaining > 0 && remaining <= 2_147_483_647)
      return exp * 1000;
  } catch { /* Opaque credentials rely on the server's expiry reply. */ }
}

const lobbyReadInterval = 2000;
const isLobbyRead = (type: string) => type === 'browse' || type === 'currentMatches';
const lobbyRequestKey = (request: V2Message) => JSON.stringify(Object.keys(request)
  .filter(key => key !== 'requestId').sort().map(key => [key, request[key]]));

/** Single connection and exact-intent recovery for both playing and watching. */
export class V2Client {
  private socket: WebSocket | null = null;
  private requests = new Map<string, V2Message>();
  private historyBases = new WeakMap<V2Message, ReducedMatch>();
  private selection: { matchId: string; watch: boolean; concessionOnly?: boolean } | null = null;
  private preparationMatchId: string | null = null;
  private authenticationId = '';
  private offerLiveTranscript = true;
  private offerCoachChanges = true;
  private offerLiveKeyframes = true;
  private liveKeyframes = false;
  private lastDriftReportAt = -Infinity;
  private offeredCoachChanges = false;
  private coachChangesNegotiated = false;
  private authenticationOfferedLiveTranscript = false;
  private lastAutomaticRefresh = -Infinity;
  private rapidRefreshes = 0;
  private refreshTimer?: ReturnType<typeof setTimeout>;
  private earlyTimer?: ReturnType<typeof setTimeout>;
  private expiresAt?: number;
  private previousExpiry?: number;
  private renewingAccount?: string;
  private proactiveDeadline?: number;
  private readonly renewalBackoff = new ReadBackoff();
  private includeBrowseDetails = true;
  private lobbyReadUntil = 0;
  private lobbyReadDelay = lobbyReadInterval;
  private lobbyReadInFlight = new Set<string>();
  private queuedLobbyReads = new Map<string, () => void>();
  private lobbyReadTimers = new Map<string, ReturnType<typeof setTimeout>>();
  private diagnosticRequests = new Map<string, { operation: string; at: number; details?: boolean }>();
  private acknowledgementAccountId = '';
  private expiryAcknowledgements = new Map<string, ExpiryAcknowledgement>();
  accountId = '';
  state: SetupState | null = null;
  playbackBaseline: SetupState | null = null;
  expiredMatchId: string | null = null;
  pending: PendingIntent | null = null;
  liveTranscript = false;
  coachChanges = false;
  spectatorChanges = false;
  private offerSpectatorChanges = true;
  private changes = new RecordedChanges();
  private repairRequest: string | null = null;
  private repairTimer: ReturnType<typeof setTimeout> | null = null;
  private repairBackoff = new ReadBackoff();
  private repairRevision = -1;
  private offerRepairBase = true;
  private baselineRequests = new Set<string>();
  private baselineUnavailable = false;
  lastAcceptedActionId: string | null = null;
  skillUsePreferences: SkillUsePreferences | null = null;
  skillUsePending: string | null = null;
  skillUseError = '';
  skillUseSaved = false;

  get appliedRecord(): Readonly<SetupState> | null {
    if (this.selection?.watch && !this.spectatorChanges) return null;
    return this.changes.recorded?.revision === this.state?.revision ? this.changes.recorded : null;
  }

  get recoveryPending(): boolean {
    return this.pending !== null && !this.requests.has(this.pending.request.requestId);
  }

  private detailSupported: boolean | undefined;
  private processingId: unknown;
  private processingOptional = false;
  private options: ClientOptions;
  constructor(options: ClientOptions) {
    this.options = { ...options, onChange: message => this.observe(message.type === 'matchTranscript' ? 'transcript' : 'notify',
      () => options.onChange(message), message.state?.revision ?? message.page?.records?.at(-1)?.revision) };
    options.diagnostics?.attach({ configure: enabled => this.configureDiagnostics(enabled), probe: () => this.sendDiagnostic('probe'),
      buffered: () => this.socket?.bufferedAmount ?? 0, pendingMutation: () => !!this.pending || this.requests.size > 0,
      pendingCount: () => this.requests.size + this.diagnosticRequests.size,
      maintain: () => this.expireDiagnosticRequests() });
    if (options.browseOnly) return;
    if (options.initialMatch) {
      if (!uuid.test(options.initialMatch.matchId)) throw Error('Enter a valid match ID.');
      this.selection = options.initialMatch;
    }
    try {
      const raw = options.storage?.getItem(v2PendingKey);
      if (raw && raw.length <= 20000) {
        const saved = JSON.parse(raw);
        if (uuid.test(saved.accountId) && saved.request?.version === 2
          && typeof saved.request.requestId === 'string'
          && ['setup', 'preparedMatch', 'savedTeam', 'matchChat'].includes(saved.request.type)
          && !('bearer' in saved.request)) {
          this.pending = saved;
          if (saved.request.type === 'setup' && uuid.test(saved.request.matchId)) this.selection = { matchId: saved.request.matchId, watch: false,
            concessionOnly: options.purpose === 'preparation' && saved.request.operation === 'concede' };
        }
      }
    } catch { /* Invalid local recovery data never causes an automatic mutation. */ }
  }

  connect() {
    this.lastAutomaticRefresh = -Infinity;
    this.rapidRefreshes = 0;
    this.closeSocket(false);
    this.openSocket();
  }

  private scheduleRenewal(reactive = false) {
    if (this.baselineUnavailable || !this.accountId || !this.socket) return;
    if (!reactive && (!this.selection || this.selection.concessionOnly || this.expiresAt === undefined)) return;
    clearTimeout(this.earlyTimer);
    if (this.refreshTimer !== undefined) return;
    const socket = this.socket;
    const now = Date.now();
    const remaining = reactive ? 0 : this.expiresAt! - now;
    // Leave up to a minute for initial authentication, even on a busy connection.
    const delay = Math.max(this.lastAutomaticRefresh + 30_000 - now, remaining - Math.min(60_000, remaining / 3));
    const renew = () => {
      if (this.socket !== socket || this.baselineUnavailable) return;
      const time = Date.now();
      // Let a healthy socket deliver its acknowledgement. An unanswered decision
      // must not hold renewal past expiry or be replayed on the new socket.
      if (!reactive && this.pending && !this.recoveryPending && this.expiresAt! > time) {
        this.earlyTimer = setTimeout(renew, Math.min(250, this.expiresAt! - time));
        return;
      }
      if (time - this.lastAutomaticRefresh >= 60_000) this.rapidRefreshes = 0;
      if (++this.rapidRefreshes > 2) {
        this.disconnect();
        this.options.onChange({ type: 'error', code: 'AUTHENTICATION_REQUIRED' });
        return;
      }
      this.lastAutomaticRefresh = time;
      this.closeSocket(true);
      if (!reactive) this.proactiveDeadline = this.previousExpiry;
      this.openSocket();
    };
    if (!reactive) this.earlyTimer = setTimeout(renew, Math.max(0, delay));
    else if (delay <= 0) renew();
    else {
      this.refreshTimer = setTimeout(renew, delay);
      this.options.onChange({ type: 'status', code: 'CONNECTING' });
    }
  }

  // Retry only an early replacement, never an initial sign-in or a denied view.
  // Every attempt opens a fresh connection and obtains a new bearer.
  private retryProactiveRenewal() {
    const deadline = this.proactiveDeadline;
    if (deadline === undefined || Date.now() >= deadline) return false;
    const socket = this.socket;
    this.socket = null;
    socket?.close();
    clearTimeout(this.refreshTimer);
    this.refreshTimer = setTimeout(() => this.openSocket(),
      Math.min(this.renewalBackoff.nextDelay(), deadline - Date.now()));
    return true;
  }

  private openSocket() {
    this.refreshTimer = undefined;
    this.detailSupported = undefined;
    let socket: WebSocket;
    try {
      socket = (this.options.makeSocket ?? (url => new WebSocket(url)))(this.options.url);
    } catch {
      if (!this.retryProactiveRenewal()) {
        this.disconnect();
        this.options.onChange({ type: 'error', code: 'TRANSPORT_UNAVAILABLE' });
      }
      return;
    }
    this.socket = socket;
    if (this.proactiveDeadline !== undefined) {
      // A stalled token fetch or handshake must not strand a retained board.
      this.refreshTimer = setTimeout(() => {
        if (this.socket === socket && !this.retryProactiveRenewal()) {
          this.disconnect();
          this.options.onChange({ type: 'error', code: 'TRANSPORT_UNAVAILABLE' });
        }
      }, 5000);
    }
    this.options.onChange({ type: 'status', code: 'CONNECTING' });
    socket.onopen = () => this.authenticate(socket);
    socket.onmessage = event => {
      if (this.socket !== socket) return;
      try { this.receive(String(event.data)); }
      catch { this.disconnect(); this.options.onChange({ type: 'error', code: 'INVALID_RESPONSE' }); }
    };
    socket.onclose = () => { if (this.socket === socket && !this.retryProactiveRenewal()) this.disconnect(); };
    socket.onerror = () => {
      if (this.socket === socket && !this.retryProactiveRenewal()) {
        this.options.onChange({ type: 'error', code: 'TRANSPORT_UNAVAILABLE' });
        this.disconnect();
      }
    };
  }

  private async authenticate(socket: WebSocket) {
    try {
      const bearer = await this.options.getToken();
      if (this.socket !== socket) return;
      this.expiresAt = credentialExpiry(bearer);
      this.authenticationId = crypto.randomUUID();
      this.authenticationOfferedLiveTranscript = !!this.options.purpose && this.offerLiveTranscript;
      this.offeredCoachChanges = this.authenticationOfferedLiveTranscript && this.offerCoachChanges && !this.selection?.watch;
      this.sendMessage(socket, { version: 2, type: 'authenticate', requestId: this.authenticationId, bearer,
        ...(this.options.purpose === 'preparation' ? { purpose: 'preparation' } : {}),
        ...(this.authenticationOfferedLiveTranscript ? { liveTranscript: true } : {}),
        ...(this.options.purpose === 'play' && this.authenticationOfferedLiveTranscript && this.offerLiveKeyframes ? { liveKeyframes: true } : {}),
        ...(this.offeredCoachChanges ? { coachChanges: true } : {}) });
    } catch {
      if (this.socket === socket && !this.retryProactiveRenewal()) {
        this.options.onChange({ type: 'error', code: 'AUTHENTICATION_TOKEN_UNAVAILABLE' });
        this.disconnect();
      }
    }
  }

  disconnect() {
    this.closeSocket(false);
  }

  private closeSocket(renewing: boolean) {
    clearTimeout(this.refreshTimer);
    clearTimeout(this.earlyTimer);
    this.refreshTimer = undefined;
    this.proactiveDeadline = undefined;
    this.renewalBackoff.reset();
    this.previousExpiry = renewing ? this.expiresAt : undefined;
    this.expiresAt = undefined;
    this.renewingAccount = renewing ? this.accountId : undefined;
    for (const timer of this.lobbyReadTimers.values()) clearTimeout(timer);
    this.lobbyReadTimers.clear(); this.lobbyReadInFlight.clear(); this.queuedLobbyReads.clear(); this.lobbyReadUntil = 0; this.lobbyReadDelay = lobbyReadInterval;
    this.diagnosticRequests.clear(); this.options.diagnostics?.connection(false);
    if (this.skillUsePending) this.skillUseError = 'Preference outcome was not confirmed. Reconnect and reload your settings.';
    this.skillUsePending = null; this.skillUsePreferences = null; this.skillUseSaved = false;
    for (const attempt of this.expiryAcknowledgements.values()) {
      if (attempt.status === 'pending') {
        attempt.status = 'failed';
        attempt.error = 'ACKNOWLEDGEMENT_OUTCOME_UNKNOWN';
      }
    }
    const socket = this.socket; this.socket = null; this.accountId = ''; this.requests.clear();
    if (!renewing) this.state = null;
    this.resetMatchRepair(renewing);
    this.coachChangesNegotiated = false;
    this.liveTranscript = false;
    this.liveKeyframes = false;
    socket?.close(); this.options.onChange({ type: 'status', code: 'DISCONNECTED' });
  }

  request(type: string, fields: V2Message = {}, mutation = false) {
    return this.requestWithId(type, fields, mutation, crypto.randomUUID());
  }

  /** Seek from a stored keyframe, or continue immediately after the supplied recorded view. */
  readMatchRecords(current: ReducedMatch, target?: number, limit = 8) {
    const cursor = target === undefined ? { from: (current.view?.revision ?? -1) + 1 } : { target };
    return this.requestWithId('matchRecordPage', { matchId: current.matchId, ...cursor, limit },
      false, crypto.randomUUID(), current);
  }

  private requestWithId(type: string, fields: V2Message, mutation: boolean, requestId: string, historyBase?: ReducedMatch) {
    if (!this.accountId || this.socket?.readyState !== 1) throw Error('Reconnect before continuing.');
    if (type === 'matchRecordPage' && this.expectsRecordPage()) throw Error('A match history read is already in progress.');
    const browseFields = type === 'browse' && this.options.browseOnly && this.includeBrowseDetails ? { includeDetails: true } : {};
    const watchFields = type === 'watch' && this.liveTranscript && this.offerSpectatorChanges ? { spectatorChanges: true } : {};
    const request = { ...fields, ...browseFields, ...watchFields, version: 2, type, requestId };
    if (isLobbyRead(type)) {
      const key = lobbyRequestKey(request);
      const pending = [...this.requests.values()].find(pending => isLobbyRead(pending.type) && lobbyRequestKey(pending) === key);
      if (pending) return pending.requestId as string;
    }
    if (this.requests.size >= 128) throw Error('Too many unanswered requests. Reconnect before continuing.');
    if (['routePreview', 'movementRange', 'movementPreview', 'skillUsePreferences'].includes(type)
      && (this.selection?.watch || this.state?.callerRole === 'spectator')) throw Error('This game is read-only.');
    if (mutation) {
      if (this.pending) throw Error('Resolve the retained request before submitting another change.');
      if (type === 'setup' && (this.selection?.watch || this.state?.callerRole === 'spectator')) throw Error('This game is read-only.');
      if (!this.options.storage) throw Error('Retry storage is unavailable.');
      const pending = { accountId: this.accountId, request };
      this.options.storage.setItem(v2PendingKey, JSON.stringify(pending));
      this.pending = pending;
    }
    if (historyBase) this.historyBases.set(request, historyBase);
    this.requests.set(request.requestId, request);
    const socket = this.socket;
    const send = () => {
      if (this.socket !== socket || !this.requests.has(request.requestId)) return;
      const timer = this.lobbyReadTimers.get(request.requestId);
      if (timer !== undefined) { clearTimeout(timer); this.lobbyReadTimers.delete(request.requestId); }
      if (isLobbyRead(type)) this.queuedLobbyReads.set(request.requestId, send);
      if (isLobbyRead(type) && [...this.lobbyReadInFlight].some(id => this.requests.get(id)?.type === type)) {
        return;
      }
      const remaining = this.lobbyReadUntil - performance.now();
      if (isLobbyRead(type) && remaining > 0) {
        const timer = setTimeout(() => { this.lobbyReadTimers.delete(request.requestId); send(); }, remaining);
        this.lobbyReadTimers.set(request.requestId, timer);
      } else {
        this.queuedLobbyReads.delete(request.requestId);
        if (isLobbyRead(type)) this.lobbyReadInFlight.add(request.requestId);
        this.sendMessage(socket, request, mutation);
        // After a throttle, spread queued reads across refill intervals.
        if (isLobbyRead(type) && this.lobbyReadUntil > 0) this.lobbyReadUntil = performance.now() + lobbyReadInterval;
      }
    };
    send();
    this.options.onChange({ type: 'pending', requestType: type, operation: fields.operation, mutation });
    return request.requestId;
  }

  expiryAcknowledgement(matchId: string): Readonly<ExpiryAcknowledgement> | undefined {
    return this.expiryAcknowledgements.get(matchId);
  }

  acknowledgeExpired(matchId: string) {
    if (!uuid.test(matchId) || !this.accountId || this.selection?.watch) return;
    const previous = this.expiryAcknowledgement(matchId);
    if (previous?.status === 'pending' || previous?.status === 'accepted') return;
    const requestId = previous?.requestId ?? crypto.randomUUID();
    this.expiryAcknowledgements.set(matchId, { requestId, status: 'pending' });
    // This write is idempotent per account and match. Its retry does not occupy the gameplay intent slot.
    try { this.requestWithId('acknowledgeExpired', { matchId }, false, requestId); }
    catch {
      this.requests.delete(requestId);
      this.expiryAcknowledgements.set(matchId, { requestId, status: 'failed', error: 'ACKNOWLEDGEMENT_OUTCOME_UNKNOWN' });
      this.options.onChange({ type: 'expiredAcknowledgement', matchId, accepted: false });
    }
  }

  private finishRequest(requestId: string) {
    const request = this.requests.get(requestId);
    this.requests.delete(requestId);
    if (!request || !isLobbyRead(request.type)) return;
    this.lobbyReadInFlight.delete(requestId);
    // Different cursors/detail modes keep their own correlation and run after the prior lobby response.
    for (const send of [...this.queuedLobbyReads.values()]) send();
  }

  loadSkillUsePreferences() { this.requestSkillUsePreferences({ operation: 'load' }); }

  updateSkillUsePreference(useCase: SkillUseCase, mode: SkillUseMode) {
    this.requestSkillUsePreferences({ operation: 'update', useCase, mode });
  }

  private requestSkillUsePreferences(fields: V2Message) {
    if (this.skillUsePending) return;
    this.skillUseError = ''; this.skillUseSaved = false;
    try { this.skillUsePending = this.request('skillUsePreferences', fields); }
    catch (error) { this.skillUseError = error instanceof Error ? error.message : 'Preferences are unavailable.'; }
    this.options.onChange({ type: 'pending' });
  }

  open(matchId: string, watch: boolean, concessionOnly = false) {
    if (!uuid.test(matchId)) throw Error('Enter a valid match ID.');
    for (const [id, request] of this.requests)
      if (request.type === 'preparedMatch' && request.operation === 'load') this.requests.delete(id);
    this.resetMatchRepair();
    this.selection = { matchId, watch, concessionOnly }; this.state = null; this.expiredMatchId = null;
    this.scheduleRenewal();
    this.preparationMatchId = null;
    return this.request(watch ? 'watch' : 'setup', watch ? { matchId } : { matchId, operation: concessionOnly ? 'concessionStatus' : 'load' });
  }

  private settleCoachReceipt(request: V2Message) {
    if (this.pending?.request.requestId === request.requestId) {
      this.pending = null; this.options.storage?.removeItem(v2PendingKey);
    }
    this.finishRequest(request.requestId);
  }

  private resetMatchRepair(preserveBase = false) {
    if (this.repairTimer !== null) clearTimeout(this.repairTimer);
    this.repairTimer = null;
    if (this.repairRequest) this.requests.delete(this.repairRequest);
    this.repairRequest = null;
    this.repairBackoff.reset();
    this.repairRevision = -1;
    for (const id of this.baselineRequests) this.requests.delete(id);
    this.baselineRequests.clear();
    if (preserveBase) return;
    this.baselineUnavailable = false;
    this.coachChanges = false;
    this.spectatorChanges = false;
    this.changes = new RecordedChanges();
    this.playbackBaseline = null;
  }

  private repairMatch(matchId: string, revision = -1) {
    if (this.baselineUnavailable || this.selection?.concessionOnly) return;
    this.repairRevision = Math.max(this.repairRevision, revision);
    if (this.repairRequest || this.repairTimer !== null || !this.accountId || this.selection?.matchId !== matchId) return;
    const load = [...this.requests.values()].find(r => r.matchId === matchId && (this.selection?.watch ? r.type === 'watch' : r.type === 'setup' && r.operation === 'load'));
    if (load) {
      this.repairRequest = load.requestId;
      return;
    }
    const requestId = crypto.randomUUID();
    this.repairRequest = requestId;
    try {
      const base = this.changes.recorded;
      const fields = this.offerRepairBase && this.state?.matchId === matchId && base?.matchId === matchId ? { matchId, repairBase: base.revision } : { matchId };
      if (this.selection.watch) this.requestWithId('watch', fields, false, requestId);
      else this.requestWithId('setup', { ...fields, operation: 'load' }, false, requestId);
    } catch {
      this.finishRequest(requestId);
      this.repairRequest = null;
      if (this.socket?.readyState === 1) this.retryMatchRepair(matchId);
    }
  }

  private retryMatchRepair(matchId: string) {
    if (this.baselineUnavailable || this.repairTimer !== null) return;
    this.repairTimer = setTimeout(() => {
      this.repairTimer = null;
      this.repairMatch(matchId);
    }, this.repairBackoff.nextDelay());
  }

  restorePreparation(matchId: string) {
    if (!uuid.test(matchId)) throw Error('Enter a valid match ID.');
    this.resetMatchRepair();
    clearTimeout(this.earlyTimer);
    this.selection = null; this.state = null; this.preparationMatchId = matchId;
    return this.request('preparedMatch', { operation: 'load', matchId });
  }

  retry() {
    if (!this.pending || this.pending.accountId !== this.accountId || this.socket?.readyState !== 1)
      throw Error('Reconnect with the account that submitted this request.');
    const request = this.pending.request;
    if (request.type === 'setup') {
      for (const [id, pending] of this.requests)
        if (pending.type === 'preparedMatch' && pending.operation === 'load') this.requests.delete(id);
      this.selection = { matchId: request.matchId, watch: false,
        concessionOnly: this.options.purpose === 'preparation' && request.operation === 'concede' };
    }
    this.requests.set(request.requestId, request); this.sendMessage(this.socket, request, true);
    this.options.onChange({ type: 'pending', requestType: request.type, operation: request.operation, mutation: true });
  }

  private sendMessage(socket: WebSocket, request: V2Message, mutation = false) {
    const raw = JSON.stringify(request);
    const diagnostics = this.options.diagnostics;
    if (diagnostics?.enabled) {
      diagnostics.payload('out', new TextEncoder().encode(raw).length);
      diagnostics.sent(request.requestId, request.type, request.operation, mutation);
    }
    socket.send(raw);
  }

  private configureDiagnostics(enabled: boolean) {
    if (!this.accountId || this.socket?.readyState !== 1) return;
    const diagnostics = this.options.diagnostics;
    if (diagnostics) {
      if (!enabled) diagnostics.server = 'unavailable';
      else if (diagnostics.server !== 'enabled') diagnostics.server = 'negotiating';
    }
    this.sendDiagnostic('configure', enabled);
  }

  private sendDiagnostic(operation: 'configure' | 'probe', enabled?: boolean) {
    const diagnostics = this.options.diagnostics;
    if (!diagnostics || !this.accountId || this.socket?.readyState !== 1) return;
    this.expireDiagnosticRequests();
    if (this.diagnosticRequests.size >= 2) {
      if (operation === 'probe') return;
      // Latest user setting always reaches the server, even during rapid toggles.
      const oldest = this.diagnosticRequests.keys().next().value!;
      this.diagnosticRequests.delete(oldest); diagnostics.discardDiagnostic(oldest);
    }
    const requestId = crypto.randomUUID();
    const details = operation === 'configure' && enabled === true && diagnostics.preferences.details && this.detailSupported !== false;
    this.diagnosticRequests.set(requestId, { operation, at: diagnostics.now(), details });
    if (operation === 'configure') diagnostics.detailStatus = enabled && details ? 'negotiating' : 'unavailable';
    try { this.sendMessage(this.socket, { version: 2, type: 'diagnostics', requestId, operation, ...(operation === 'configure' ? { enabled, ...(details ? { detailVersion: 1 } : {}) } : {}) }); }
    catch { this.diagnosticRequests.delete(requestId); diagnostics.server = 'unavailable'; diagnostics.detailStatus = 'unavailable'; }
  }

  private expireDiagnosticRequests() {
    const diagnostics = this.options.diagnostics; if (!diagnostics) return;
    for (const [id, request] of this.diagnosticRequests) if (diagnostics.now() - request.at >= 5000) {
      this.diagnosticRequests.delete(id); diagnostics.discardDiagnostic(id);
      if (request.operation === 'configure') { diagnostics.server = 'unavailable'; diagnostics.detailStatus = 'unavailable'; }
    }
  }

  private observe<T>(phase: ClientPhase, action: () => T, revision?: number): T {
    const diagnostics = this.options.diagnostics;
    if (!diagnostics?.detailsEnabled || this.processingOptional) return action();
    const at = diagnostics.now();
    try { return action(); }
    finally { diagnostics.processing(this.processingId, phase, at, diagnostics.now() - at, revision); }
  }
  private expectsRecordPage() {
    return [...this.requests.values()].some(request => request.type === 'matchRecordPage');
  }

  private reportDrift(matchId: string, revision: number, paths: string[]) {
    if (!paths.length || this.socket?.readyState !== 1) return;
    const now = performance.now();
    if (now - this.lastDriftReportAt < 60_000) return;
    this.lastDriftReportAt = now;
    // This optional read-only report never occupies a gameplay request slot.
    try {
      this.socket.send(JSON.stringify({ version: 2, type: 'matchDrift', requestId: crypto.randomUUID(),
        matchId, revision, clientBuild, paths }));
    } catch { /* A report cannot prevent adoption. */ }
  }

  private get expectsExpandedTranscript() {
    return this.coachChanges || this.spectatorChanges || this.liveTranscript && this.state?.chatWatermark !== undefined;
  }

  private receive(raw: string) {
    const diagnostics = this.options.diagnostics;
    const at = diagnostics?.detailsEnabled ? diagnostics.now() : undefined;
    const message = parseV2Response(raw, diagnostics?.enabled ? bytes => diagnostics.payload('in', bytes) : undefined,
      () => this.expectsRecordPage(), id => this.expectsExpandedTranscript && (id === undefined
        ? [...this.requests.values()].some(r => r.type === 'matchTranscript')
        : typeof id === 'string' && this.requests.get(id)?.type === 'matchTranscript')) as V2Message;
    const previous = this.processingId, optional = this.processingOptional; this.processingId = message.requestId;
    this.processingOptional = ['diagnosticsTrace','diagnosticsTiming','diagnostics'].includes(message.type) || this.diagnosticRequests.has(message.requestId);
    if (at !== undefined && !this.processingOptional) diagnostics?.processing(message.requestId, 'parse', at, diagnostics.now() - at);
    try { this.observe('receive', () => this.receiveDecoded(raw, message), message.state?.revision); }
    finally { this.processingId = previous; this.processingOptional = optional; }
  }
  private receiveDecoded(raw: string, message: V2Message) {
    const diagnostics = this.options.diagnostics;
    if (message.type === 'diagnosticsTrace') {
      try { if (message.version !== 2) return; this.observe('validate', () => assertV2Projection(message)); diagnostics?.serverTrace(message.requestId, message.trace); } catch { /* Optional trace isolation. */ }
      return;
    }
    // Optional telemetry is isolated from strict gameplay projection/correlation handling.
    if (message.type === 'diagnosticsTiming') {
      try { if (message.version !== 2) throw Error('Unsupported diagnostic version'); this.observe('validate', () => assertV2Projection(message)); const timing = decodeServerTiming(message.timing);
        if (timing && message.code === 'ACCEPTED' && typeof message.requestId === 'string') diagnostics?.timing(message.requestId, timing);
      } catch { /* Malformed optional diagnostics never strands an accepted action. */ }
      return;
    }
    const diagnosticRequest = this.diagnosticRequests.get(message.requestId);
    if (diagnosticRequest && message.type === 'error' && message.code === 'AUTHENTICATION_REQUIRED') {
      this.diagnosticRequests.delete(message.requestId);
      diagnostics?.discardDiagnostic(message.requestId);
    } else if (diagnosticRequest && (message.type === 'diagnostics' || message.type === 'error')) {
      this.diagnosticRequests.delete(message.requestId);
      if (diagnosticRequest.details && message.type === 'error' && ['MALFORMED_MESSAGE','UNSUPPORTED_MESSAGE'].includes(message.code) && diagnostics?.enabled) {
        diagnostics.discardDiagnostic(message.requestId); this.detailSupported = false; this.sendDiagnostic('configure', true); return;
      }
      try {
        if (message.version !== 2) throw Error('Unsupported diagnostic version');
        this.observe('validate', () => assertV2Projection(message));
        diagnostics?.response(message.requestId, undefined, message.type === 'error');
        if (diagnostics && diagnosticRequest.operation === 'configure') diagnostics.server = diagnostics.enabled && message.type === 'diagnostics'
          && message.code === 'ACCEPTED' && message.enabled === true ? 'enabled' : 'unavailable';
        if (diagnostics && diagnosticRequest.operation === 'configure') {
          if (diagnosticRequest.details) this.detailSupported = message.detailVersion === 1;
          diagnostics.detailStatus = diagnostics.enabled && diagnostics.server === 'enabled' && diagnosticRequest.details && message.detailVersion === 1 ? 'enabled' : 'unavailable';
        }
      } catch { diagnostics?.discardDiagnostic(message.requestId); if (diagnostics) { diagnostics.server = 'unavailable'; diagnostics.detailStatus = 'unavailable'; } }
      return;
    }
    if (message.type === 'diagnostics') return; // Late optional response after timeout/off/reconnect.
    const request = message.requestId === null ? undefined : this.requests.get(message.requestId);
    this.observe('validate', () => assertV2Projection(message, request?.type === 'currentMatches' && request.includeResumeDetails === true));
    diagnostics?.response(message.requestId, message.type === 'coachOffer' ? message.revision : message.state?.revision, message.type === 'error');
    if (message.version !== 2 || typeof message.type !== 'string'
      || (!['catalog', 'teamValidation'].includes(message.type) && typeof message.code !== 'string')) throw Error('Invalid envelope');
    if (message.type === 'authentication') {
      if (message.requestId !== this.authenticationId || message.code !== 'ACCEPTED' || !uuid.test(message.accountId)) throw Error('Invalid authentication');
      if (message.liveTranscript && !this.authenticationOfferedLiveTranscript) throw Error('Unrequested live transcript');
      this.liveTranscript = message.liveTranscript === true;
      if (message.coachChanges && !this.offeredCoachChanges) throw Error('Unrequested coach changes');
      this.coachChangesNegotiated = message.coachChanges === true;
      if (message.liveKeyframes && (!this.authenticationOfferedLiveTranscript || !this.offerLiveKeyframes))
        throw Error('Unrequested live keyframes');
      this.liveKeyframes = message.liveKeyframes === true;
      if (this.acknowledgementAccountId !== message.accountId) {
        this.acknowledgementAccountId = message.accountId;
        this.expiryAcknowledgements.clear();
      }
      const renewing = this.renewingAccount !== undefined;
      if (renewing && this.renewingAccount !== message.accountId) {
        this.disconnect();
        this.options.onChange({ type: 'error', code: 'AUTHENTICATION_FAILED' });
        return;
      }
      clearTimeout(this.refreshTimer);
      this.refreshTimer = undefined;
      this.proactiveDeadline = undefined;
      this.renewingAccount = undefined;
      this.accountId = message.accountId; this.options.onChange(message);
      diagnostics?.connection(true);
      this.request('browse');
      if (!this.options.browseOnly) { this.request('savedTeam', { operation: 'list' }); this.request('catalog'); }
      if (renewing && this.selection && this.state && this.liveTranscript
        && (this.selection.watch ? this.spectatorChanges : this.coachChanges && this.coachChangesNegotiated)) {
        this.scheduleRenewal();
        this.repairMatch(this.selection.matchId);
      } else if (this.selection) this.open(this.selection.matchId, this.selection.watch, this.selection.concessionOnly);
      else if (this.preparationMatchId) this.request('preparedMatch', { operation: 'load', matchId: this.preparationMatchId });
      return;
    }
    if (message.type === 'error' && message.requestId === this.authenticationId) {
      if (this.authenticationOfferedLiveTranscript && ['MALFORMED_MESSAGE', 'UNSUPPORTED_MESSAGE'].includes(message.code)) {
        if (this.offerLiveKeyframes) this.offerLiveKeyframes = false;
        else if (this.offeredCoachChanges) this.offerCoachChanges = false;
        else this.offerLiveTranscript = false;
        if (this.socket) void this.authenticate(this.socket);
        return;
      }
      if (message.code === 'AUTHENTICATION_FAILED' && this.retryProactiveRenewal()) return;
      this.disconnect(); this.options.onChange(message); return;
    }
    if (message.type === 'stagedPlacement') {
      if (!this.accountId || message.requestId !== null || message.code !== 'ACCEPTED' || !uuid.test(message.matchId))
        throw Error('Invalid placement notification');
      if (this.state && this.selection?.matchId === message.matchId) {
        const staged = applyStagedPlacement(this.state, message);
        if (staged !== this.state) {
          this.state = staged;
          this.options.onChange(message);
        }
      }
      return;
    }
    if (message.type === 'publicationDelayed') {
      if (!this.accountId || message.requestId !== null || message.code !== 'PUBLICATION_DELAYED'
        || !uuid.test(message.matchId) || !['STATE', 'CHAT', 'PREPARATION'].includes(message.family)) throw Error('Invalid publication notification');
      if (message.family === 'PREPARATION' && message.matchId === this.preparationMatchId) {
        if (![...this.requests.values()].some(pending => pending.type === 'preparedMatch' && pending.operation === 'load' && pending.matchId === message.matchId))
          this.request('preparedMatch', { operation: 'load', matchId: message.matchId });
      } else if (this.selection && !this.selection.concessionOnly && message.matchId === this.selection.matchId) {
        if (message.family === 'STATE' && (this.coachChanges || this.spectatorChanges)) {
          this.repairMatch(message.matchId);
        } else if (message.family === 'STATE') {
          const type = this.selection.watch ? 'watch' : 'setup';
          if (![...this.requests.values()].some(pending => pending.matchId === message.matchId
            && (pending.type === 'watch' || pending.type === 'setup' && pending.operation === 'load')))
            this.request(type, { matchId: message.matchId, ...(this.selection.watch ? {} : { operation: 'load' }) });
        } else if (message.family === 'CHAT') this.options.onChange(message);
      }
      return;
    }
    if (message.type === 'preparationChanged') {
      if (!this.accountId || message.requestId !== null || message.code !== 'ACCEPTED'
        || !uuid.test(message.matchId) || Object.keys(message).length !== 5) throw Error('Invalid preparation notification');
      if (message.matchId === this.preparationMatchId) {
        if (![...this.requests.values()].some(pending => pending.type === 'preparedMatch' && pending.operation === 'load' && pending.matchId === message.matchId))
          this.request('preparedMatch', { operation: 'load', matchId: message.matchId });
      }
      return;
    }
    // A session rejection also applies when an observer initiated the read on this socket.
    if (message.requestId !== null && !request && !(message.type === 'error' && message.code === 'AUTHENTICATION_REQUIRED')) return;
    if (message.type === 'error' && request?.type === 'browse' && request.includeDetails === true
      && ['MALFORMED_MESSAGE', 'UNSUPPORTED_MESSAGE'].includes(message.code)) {
      this.finishRequest(message.requestId);
      this.includeBrowseDetails = false;
      this.request('browse');
      return;
    }
    if (request && isLobbyRead(request.type)) {
      if (message.type === 'error' && message.code === 'RATE_LIMITED') {
        this.lobbyReadUntil = Math.max(this.lobbyReadUntil, performance.now() + this.lobbyReadDelay);
        this.lobbyReadDelay = Math.min(30_000, this.lobbyReadDelay * 2);
      } else if (message.code === 'ACCEPTED') {
        this.lobbyReadDelay = lobbyReadInterval;
        // An earlier accepted read does not replenish the shared server bucket.
        if (this.queuedLobbyReads.size === 0) this.lobbyReadUntil = 0;
      }
    }
    if (message.type === 'error' && message.code === 'AUTHENTICATION_REQUIRED' && this.accountId && !this.baselineUnavailable) {
      // Keep uncertain mutations in storage. Only the authorized read is repeated.
      if (request) this.finishRequest(request.requestId);
      this.scheduleRenewal(true);
      return;
    }
    if (message.type === 'error' && ['AUTHENTICATION_REQUIRED', 'AUTHENTICATION_FAILED', 'CONNECTION_REPLACED'].includes(message.code)) {
      this.disconnect(); this.options.onChange(message); return;
    }
    if (request?.repairBase !== undefined && (message.type === 'error' || message.type === 'setupState')
      && ['INVALID_REQUEST', 'MALFORMED_MESSAGE', 'UNSUPPORTED_MESSAGE'].includes(message.code)) {
      this.offerRepairBase = false;
      this.finishRequest(request.requestId);
      this.repairRequest = null;
      this.repairMatch(request.matchId);
      return;
    }
    if (message.type === 'matchRepair') {
      if (!request || request.requestId !== this.repairRequest || !this.selection
        || request.repairBase === undefined || request.matchId !== this.selection.matchId || message.code !== 'ACCEPTED'
        || message.duplicate !== false || (message.spectatorChanges === true) !== this.selection.watch
        || (message.coachChanges === true) === this.selection.watch)
        throw Error('Unrequested match repair');
      const repaired = this.changes.repairPage(request.matchId, request.repairBase, message.page);
      message.state = repaired.state;
      if (message.state && message.state.callerRole !== this.state?.callerRole) throw Error('Wrong repair recipient');
      for (const { revision, paths } of repaired.drift) this.reportDrift(request.matchId, revision, paths);
      for (const history of repaired.history) this.options.onChange(history);
      if (!repaired.state) {
        this.finishRequest(request.requestId);
        this.repairRequest = null;
        this.repairMatch(request.matchId, repaired.revision);
        return;
      }
      message.type = 'setupState';
      delete message.page;
    }
    if (message.type === 'error' && request?.type === 'watch' && request.spectatorChanges && this.selection?.watch
      && request.matchId === this.selection.matchId && ['MALFORMED_MESSAGE', 'UNSUPPORTED_MESSAGE'].includes(message.code)) {
      this.offerSpectatorChanges = false;
      this.finishRequest(request.requestId);
      if (this.repairRequest === request.requestId) {
        this.repairRequest = null;
        this.repairMatch(request.matchId);
      } else this.request('watch', { matchId: request.matchId });
      return;
    }
    if (message.type === 'spectatorChange') {
      if (this.baselineUnavailable && message.requestId === null) return;
      if (!this.spectatorChanges || !this.selection?.watch || message.matchId !== this.selection.matchId
        || message.requestId !== null || message.code !== 'ACCEPTED') throw Error('Foreign spectator update');
      const revision = message.record?.revision;
      if (!Number.isSafeInteger(revision) || revision < 1 || revision > 2_147_483_646) throw Error('Invalid spectator revision');
      if (this.state && revision < this.state.revision) return;
      if (Object.hasOwn(message, 'keyframe') && !this.liveKeyframes) throw Error('Unrequested live keyframe');
      const applied = this.changes.record(message.matchId, message.record, message.keyframe);
      if (this.changes.recorded?.revision !== revision || !this.state || this.state.revision < revision - 1) {
        this.repairMatch(message.matchId, revision);
        return;
      }
      message.state = this.changes.offer(message.matchId, revision, message.status);
      delete message.status;
      delete message.record;
      delete message.keyframe;
      message.duplicate = false;
      message.type = 'setupState';
      diagnostics?.transcript(revision);
      if (applied) {
        this.reportDrift(message.matchId, revision, applied.driftPaths);
        if (applied.history) this.options.onChange(applied.history);
      }
    }
    if (message.type === 'coachReceipt') {
      if (!this.coachChangesNegotiated || !request || request.type !== 'setup' || request.requestId !== this.pending?.request.requestId || message.code !== 'ACCEPTED'
        || request.matchId !== this.selection?.matchId || this.selection?.watch) throw Error('Invalid coach receipt');
      this.settleCoachReceipt(request);
      this.repairMatch(request.matchId);
      this.options.onChange(message);
      return;
    }
    if (message.type === 'coachRecord' || message.type === 'coachOffer') {
      if (this.baselineUnavailable && message.requestId === null) return;
      // A reconnect can acknowledge an exact retry before the selected match has a playback baseline.
      if (this.coachChangesNegotiated && !this.coachChanges && message.requestId === null
        && (message.type === 'coachRecord' || this.selection?.concessionOnly)) return;
      if (!this.coachChangesNegotiated || !this.coachChanges && (!request || request.requestId !== this.pending?.request.requestId)
        || !this.selection || this.selection.watch || this.selection.matchId !== message.matchId
        || message.code !== 'ACCEPTED') throw Error('Foreign coach update');
      if (message.type === 'coachRecord') {
        if (message.requestId !== null) throw Error('Correlated public record');
        if (Object.hasOwn(message, 'keyframe') && !this.liveKeyframes) throw Error('Unrequested live keyframe');
        const applied = this.observe('validate', () => this.changes.record(message.matchId, message.record, message.keyframe));
        if (!applied) return; // A missing base is repaired when the mandatory offer arrives.
        const { history, driftPaths } = applied;
        this.reportDrift(message.matchId, message.record.revision, driftPaths);
        if (history) {
          diagnostics?.transcript(history.page.from);
          this.options.onChange(history);
        }
        return;
      }
      if (!Number.isSafeInteger(message.revision) || message.revision < 0 || message.revision > 2_147_483_646 || typeof message.duplicate !== 'boolean'
        || !['home', 'away'].includes(message.role) || this.state && message.role !== this.state.callerRole
        || request && (request.type !== 'setup' || request.matchId !== message.matchId || request.operation === 'load'))
        throw Error('Invalid coach offer');
      if (!this.state || this.state.revision <= message.revision) {
        const next = this.coachChanges && this.state && this.changes.offer(message.matchId, message.revision, message.patch);
        if (next) {
          message.state = next;
          if (message.state.callerRole !== message.role) throw Error('Wrong offer recipient');
          message.type = 'setupState';
        } else this.repairMatch(message.matchId, message.revision);
      }
      if (message.type === 'coachOffer') {
        // Acceptance belongs to this request even when the optional record was dropped.
        if (request) this.settleCoachReceipt(request);
        this.options.onChange(message);
        return;
      }
    }
    if (request && message.requestId === this.repairRequest) {
      this.repairRequest = null;
      if (message.type === 'setupState' && message.code === 'ACCEPTED' && message.state?.revision >= this.repairRevision) {
        if (this.changes.recorded?.revision === message.state.revision) this.repairBackoff.reset();
        this.repairRevision = -1;
      } else if (request.type === 'watch' && message.code === 'NOT_FOUND' && this.state?.matchId === request.matchId
        && this.state?.phase === 'FULL_TIME') {
        // The final push arrived while the watch repair was in flight and ended the live enrollment.
        this.finishRequest(request.requestId);
        this.repairRevision = -1;
        return;
      } else if (!isPermanentReadFailure(message.code))
        this.retryMatchRepair(request.matchId);
    } else if (message.type === 'error' && request?.type === 'watch' && request.spectatorChanges
      && this.selection?.watch && request.matchId === this.selection.matchId
      && !isPermanentReadFailure(message.code)) {
      this.retryMatchRepair(request.matchId);
    }
    const baselineRead = this.baselineRequests.delete(message.requestId);
    if ((this.coachChanges || this.spectatorChanges) && request?.type === 'matchTranscript' && this.selection?.matchId === request.matchId
      && request.from === this.state?.revision && this.changes.recorded?.revision !== request.from) {
      if (baselineRead && message.type === 'error' && message.code === 'RECOVERY_CORRUPT') {
        this.baselineUnavailable = true;
        if (this.repairTimer !== null) clearTimeout(this.repairTimer);
        this.repairTimer = null;
        this.playbackBaseline = null;
        message.code = 'VIEW_UNAVAILABLE';
      } else if (message.type === 'error' && !isPermanentReadFailure(message.code)
        || message.type === 'matchTranscript' && message.page?.records?.length === 0) {
        this.retryMatchRepair(request.matchId);
      }
    }
    if (message.type !== 'error') {
      const expected = request?.type === 'watch' || request?.type === 'setup' ? 'setupState'
        : request?.type === 'validateTeam' ? 'teamValidation' : request?.type;
      if (request ? message.type !== expected : message.type !== 'setupState' && message.type !== 'matchChat'
        && !(this.liveTranscript && message.type === 'matchTranscript')) throw Error('Uncorrelated response');
    }
    if (request?.type === 'acknowledgeExpired') {
      const accepted = message.type === 'acknowledgeExpired';
      if (accepted && message.matchId !== request.matchId) throw Error('Foreign expired match acknowledgement');
      this.expiryAcknowledgements.set(request.matchId, accepted ? { requestId: request.requestId, status: 'accepted' }
        : { requestId: request.requestId, status: 'failed', error: message.code });
      this.finishRequest(request.requestId);
      this.options.onChange({ type: 'expiredAcknowledgement', matchId: request.matchId, accepted });
      return;
    }
    if (request?.type === 'skillUsePreferences') {
      if (message.type === 'skillUsePreferences') {
        this.skillUsePreferences = decodeSkillUsePreferences(message.preferences);
        this.skillUseSaved = request.operation === 'update'; this.skillUseError = '';
      } else {
        this.skillUseError = 'Your preferences could not be confirmed. Reload and try again.';
        this.skillUseSaved = false;
      }
      this.skillUsePending = null;
    }
    if (message.type === 'preparedMatch' && message.code === 'ACCEPTED') {
      const { invitationCode, ...response } = message;
      decodePreparedMatch(JSON.stringify({ ...response, version: 1 }));
      if (invitationCode !== undefined && invitationCode !== null && !/^[A-Za-z0-9_-]{22}$/.test(invitationCode)) throw Error('Invalid invitation');
      if (invitationCode != null && message.callerRole !== 'home') throw Error('Foreign invitation');
      if (request?.matchId && request.matchId !== message.document.matchId) throw Error('Foreign match');
      clearTimeout(this.earlyTimer);
      this.resetMatchRepair();
      this.preparationMatchId = message.document.matchId;
      this.selection = null; this.state = null;
    }
    if (message.type === 'currentMatches') {
      const after = request?.after ?? '';
      if (message.matches.some((match: V2Message) => match.matchId <= after)
        || message.next !== null && message.next <= after) throw Error('Invalid current match page correlation');
    }
    if (message.type === 'matchResult') {
      const decoded = this.observe('validate', () => decodeMatchResult(JSON.stringify({ ...message, version: 1 })));
      if (!request || request.type !== 'matchResult' || (decoded.result && decoded.result.matchId !== request.matchId)) throw Error('Foreign result');
      if (decoded.history && request.includeHistory !== true
        || decoded.code === 'ACCEPTED' && request.operation !== 'load') throw Error('Unexpected match result');
      message.result = decoded.result; message.history = decoded.history;
    }
    if (message.type === 'matchRecordPage') {
      if (!request || message.code !== 'ACCEPTED' || message.matchId !== request.matchId
        || this.selection && this.selection.matchId !== message.matchId) throw Error('Foreign match record page');
      message.page = decodeMatchRecordPage(raw, message.matchId, request.target, request.from, request.limit);
      const base = this.historyBases.get(request);
      if (base) message.history = applyMatchRecordPage(base, message.page);
    }
    if (message.type === 'matchTranscript') {
      const decoded = this.observe('validate', () => decodeTranscript(raw, this.liveTranscript, this.expectsExpandedTranscript && request?.type === 'matchTranscript'));
      const live = decoded.requestId === null;
      if (live ? !this.liveTranscript || !this.selection || this.selection.matchId !== decoded.matchId
        : !request || request.type !== 'matchTranscript' || decoded.matchId !== request.matchId
          || this.selection && this.selection.matchId !== decoded.matchId || decoded.page.from !== request.from || decoded.page.records.length > request.limit)
        throw Error('Foreign transcript');
      message.page = decoded.page;
      const watching = this.selection?.watch && (this.spectatorChanges || [...this.requests.values()].some(pending =>
        pending.type === 'watch' && pending.spectatorChanges && pending.matchId === decoded.matchId));
      if ((this.coachChangesNegotiated || watching) && this.selection?.matchId === decoded.matchId)
        this.changes.acceptPage(decoded.page.records);
      if (this.changes.recorded && this.changes.recorded.revision === this.state?.revision) this.repairBackoff.reset();
      for (const record of decoded.page.records) diagnostics?.transcript(record.revision);
    }
    if (message.type === 'routePreview') {
      const decoded = this.observe('validate', () => decodeRoutePreview(JSON.stringify(message)));
      if (!request || request.type !== 'routePreview' || decoded.matchId !== request.matchId
        || this.selection?.watch || this.selection?.matchId !== decoded.matchId
        || decoded.route.revision !== request.expectedRevision || decoded.route.actor !== this.state?.callerRole
        || !Array.isArray(request.waypoints) || !request.waypoints.length
        || decoded.route.steps.at(-1)?.x !== request.waypoints.at(-1)?.x
        || decoded.route.steps.at(-1)?.y !== request.waypoints.at(-1)?.y
        || this.state?.revision === decoded.route.revision && decoded.route.playerId !== this.state.activePlayerId)
        throw Error('Foreign route preview');
      message.route = decoded.route;
    }
    if (message.type === 'movementRange' || message.type === 'movementPreview') {
      const decoded = message.type === 'movementRange' ? this.observe('validate', () => decodeMovementRange(raw)) : this.observe('validate', () => decodeMovementPreview(raw));
      const route = 'range' in decoded ? decoded.range : decoded.plan.route;
      if (!request || request.type !== decoded.type || decoded.matchId !== request.matchId
        || this.selection?.watch || this.selection?.matchId !== decoded.matchId
        || route.revision !== request.expectedRevision || route.playerId !== request.playerId)
        throw Error('Foreign movement forecast');
      if (this.state?.revision === route.revision) {
        const player = this.state.players.find(player => player.id === route.playerId);
        if (!player || player.x !== route.from.x || player.y !== route.from.y)
          throw Error('Foreign movement origin');
      }
      if ('plan' in decoded) {
        const plan = decoded.plan;
        if (plan.kind !== request.kind || plan.targetPlayerId !== request.targetPlayerId
          || plan.route.actor !== this.state?.callerRole || !Array.isArray(request.waypoints)
            || (plan.kind === 'move' ? plan.waypoints.length !== request.waypoints.length : plan.waypoints.length < request.waypoints.length)
              || request.waypoints.some((point: { x: number; y: number; jump?: true }, index: number) => point.x !== plan.waypoints[index]?.x || point.y !== plan.waypoints[index]?.y
                || !!point.jump !== !!plan.waypoints[index]?.jump))
          throw Error('Foreign movement plan');
        if (this.state?.revision === plan.route.revision) {
          const player = this.state.players.find(player => player.id === plan.route.playerId);
          const target = this.state.players.find(player => player.id === plan.targetPlayerId);
          const end = plan.route.steps.at(-1) ?? plan.route.from;
          if (player?.role !== this.state.callerRole || plan.kind === 'blitz'
            && (!target || target.role === player.role || target.x === null || target.y === null
              || Math.max(Math.abs(target.x - end.x), Math.abs(target.y - end.y)) !== 1))
            throw Error('Foreign movement player or target');
        }
        message.plan = plan;
      } else message.range = decoded.range;
    }
    if (message.type === 'matchChat') {
      const decoded = this.observe('validate', () => decodeChat(JSON.stringify(message)));
      if (this.selection && decoded.matchId !== this.selection.matchId
        || !this.selection && !request
        || request && (request.type !== 'matchChat' || decoded.matchId !== request.matchId
          || request.operation === 'load' && (decoded.page.from !== request.from || decoded.page.messages.length > request.limit)
          || request.operation === 'send' && (decoded.page.messages.length !== 1
            || decoded.page.messages[0].authorId !== this.accountId || decoded.page.messages[0].text !== request.text))
        || !request && decoded.requestId !== null) throw Error('Foreign chat response');
      message.page = decoded.page;
    }
    if (message.type === 'savedTeam') {
      const document = message.document;
      if (document && (![2, 3, 4].includes(document.formatVersion) || document.owner?.namespace !== 'account'
        || Object.keys(document.owner).length !== 2 || document.owner.subject !== this.accountId
        || (request?.teamId && request.teamId !== document.teamId))) throw Error('Foreign team');
      decodeSavedTeam(JSON.stringify({ ...message, version: 1 }));
    }
    if (message.type === 'setupState' && message.code === 'ACCEPTED' && !message.state) throw Error('Missing state');
    if (message.type === 'setupState' && message.state) {
      const state = this.observe('validate', () => decodeSetupStateValue(message.state, true));
      if (!this.selection || state.matchId !== this.selection.matchId || (request?.matchId && request.matchId !== state.matchId)) throw Error('Foreign match');
      if (this.selection.watch !== (state.callerRole === 'spectator')) throw Error('Wrong recipient role');
      if (message.coachChanges) {
        if (!this.coachChangesNegotiated || this.selection.watch || request?.type !== 'setup' || !['load', 'concessionStatus'].includes(request.operation))
          throw Error('Unrequested match coach changes');
        this.coachChanges = request.operation === 'load';
      }
      if (request?.type === 'watch' || message.spectatorChanges) {
        if (message.spectatorChanges && (!this.selection.watch || !request?.spectatorChanges))
          throw Error('Unrequested spectator changes');
        this.spectatorChanges = message.spectatorChanges === true;
      }
      if ((request?.type === 'watch' || request?.operation === 'load') && message.code === 'ACCEPTED'
        && this.previousExpiry !== undefined && this.expiresAt !== undefined && this.expiresAt > this.previousExpiry) {
        this.rapidRefreshes = 0;
        this.previousExpiry = undefined;
      }
      const snapshot = this.spectatorChanges && request?.type === 'watch' || this.coachChanges && request?.operation === 'load';
      if (snapshot && message.chatTotal === undefined) message.repairChat = true;
      if (!this.baselineUnavailable && snapshot && request
        && this.changes.recorded?.revision !== state.revision) {
        const read = [...this.requests.values()].find(pending => pending.type === 'matchTranscript'
          && pending.matchId === state.matchId && pending.from === state.revision);
        this.finishRequest(request.requestId); // Reuse this answered load's slot for its missing baseline.
        this.baselineRequests.add(read?.requestId ?? this.request('matchTranscript', { matchId: state.matchId, from: state.revision, limit: 1 }));
      }
      if (!this.baselineUnavailable) {
        if (!this.state && (this.coachChanges || this.spectatorChanges)) this.playbackBaseline = state;
        if (!this.state || state.revision > this.state.revision
          || state.revision === this.state.revision && (state.stageSeq ?? 0) >= (this.state.stageSeq ?? 0)) this.state = state;
      }
    }
    if (this.options.initialMatch && this.selection && !this.selection.watch
      && (this.state?.saveResume?.status === 'ABANDONED' || request?.type === 'setup' && request.matchId === this.selection.matchId
        && ['setupState', 'error'].includes(message.type) && message.code === 'MATCH_ABANDONED')) {
      this.expiredMatchId = this.selection.matchId;
      // The terminal match view must be able to return to the lobby without reopening a stale intent.
      if (this.pending?.accountId === this.accountId && this.pending.request.matchId === this.expiredMatchId
        && ['setup', 'matchChat'].includes(this.pending.request.type)) {
        this.pending = null;
        this.options.storage?.removeItem(v2PendingKey);
      }
    }
    if (['NOT_FOUND', 'VIEW_UNAVAILABLE', 'AUTHORIZATION'].includes(message.code)
      && (message.requestId === null || request?.type === 'setup' || request?.type === 'watch' || baselineRead)) {
      clearTimeout(this.earlyTimer);
      this.resetMatchRepair();
      if (this.selection?.concessionOnly) this.selection = null;
      this.baselineUnavailable = this.selection !== null;
      if (this.baselineUnavailable && this.refreshTimer !== undefined) {
        clearTimeout(this.refreshTimer);
        this.refreshTimer = undefined;
        this.disconnect();
      }
      this.state = null;
      this.preparationMatchId = null;
    } else if (message.code === 'NOT_FOUND' || message.code === 'VIEW_UNAVAILABLE') {
      this.state = null;
      this.preparationMatchId = null;
    }
    if (request?.type === 'setup' && request.operation === 'action' && message.code === 'ACCEPTED'
      && typeof request.actionId === 'string' && (message.state?.revision > request.expectedRevision
        || message.state?.stageSeq > 0))
      this.lastAcceptedActionId = request.actionId;
    if (request && this.pending?.request.requestId === message.requestId && !uncertain.has(message.code)) {
      this.pending = null; this.options.storage?.removeItem(v2PendingKey);
    }
    if (request) this.finishRequest(message.requestId);
    this.options.onChange(message);
    if (request?.type === 'setup' && ['action', 'route', 'movement'].includes(request.operation)
      && ['STALE_REVISION', 'WRONG_PHASE', 'WRONG_ACTOR', 'PROMPT_MISMATCH'].includes(message.code)
      && this.selection && !this.selection.watch) {
      this.request('setup', { operation: 'load', matchId: this.selection.matchId });
    }
  }
}
