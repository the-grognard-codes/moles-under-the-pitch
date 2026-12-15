// Runs before the production page opens its authenticated Browser V2 socket.
// Only request metadata leaves the page, never tokens or request bodies.
export function installSoakObserver({ recipient }) {
  const state = window.__integratedSoak = {
    view: null, verifiedRevision: -1, live: false, socket: null, catalog: null,
    preparedTeamId: null, outgoing: 0, failedDecision: null, pending: new Map(),
  };
  let lastApplied = -1;
  let lastCheck = -Infinity;
  let candidate;
  let lastLive;
  let recovery;
  const emit = (event, fields = {}) => {
    void window.recordSoakEvent({ event, recipient, wall: new Date().toISOString(), ...fields });
  };
  const describe = view => ({ matchId: view.matchId, revision: view.revision, half: view.half, phase: view.phase });
  const sort = value => Array.isArray(value) ? value.map(sort) : value && typeof value === 'object'
    ? Object.fromEntries(Object.keys(value).sort().map(key => [key, sort(value[key])])) : value;
  // Correlated read on the same authenticated connection, without a queue of stale revisions.
  function verify(recorded, view) {
    if (!state.socket || state.socket.readyState !== WebSocket.OPEN || !state.live
      || state.pending.size || view.revision <= state.verifiedRevision || performance.now() - lastCheck < 2000) return;
    lastCheck = performance.now();
    void state.request({ type: 'matchTranscript', matchId: view.matchId, from: view.revision, limit: 1 })
      .then(reply => {
        if (reply.code !== 'ACCEPTED') return;
        if (JSON.stringify(sort(recorded)) !== JSON.stringify(sort(reply.page?.records?.[0]?.state))) {
          emit('drift', { ...describe(view), requestId: reply.requestId });
          return;
        }
        state.verifiedRevision = Math.max(view.revision, state.verifiedRevision);
        emit('verified', { ...describe(view), requestId: reply.requestId });
      })
      .catch(() => { /* the timeout or disconnect is recorded separately */ });
  }
  (window.matchStateObserver ??= new EventTarget()).addEventListener('applied', ({ detail }) => {
    const { state: view, recorded, message } = detail;
    if (!view) return;
    state.view = view;
    if (state.live && message.type === 'setupState') {
      if (recovery && recovery.matchId === view.matchId) {
        if (recovery.requestId && message.requestId === recovery.requestId) recovery.enrolled = true;
        if (recovery.enrolled && view.revision >= recovery.revision) {
          emit('client-recovered', describe(view));
          recovery = undefined;
        }
      }
      if (lastLive?.matchId !== view.matchId || view.revision > lastLive.revision)
        lastLive = { matchId: view.matchId, revision: view.revision };
    }
    if (view.revision > lastApplied && message.type === 'setupState') {
      if (lastApplied >= 0 && view.revision !== lastApplied + 1)
        emit('gap', { ...describe(view), previousRevision: lastApplied });
      lastApplied = view.revision;
      emit('applied', { ...describe(view), format4Delivery: state.live });
    }
    if (recorded?.revision === view.revision && recorded.matchId === view.matchId) {
      candidate = { recorded, view };
      verify(recorded, view);
    }
  });
  // The last applied decision must be eligible even when it lands within the
  // pacing interval and no further decisions are made during preflight.
  setInterval(() => { if (candidate) verify(candidate.recorded, candidate.view); }, 2000);
  const NativeWebSocket = window.WebSocket;
  const movement = type => ['movementPreview', 'movementRange', 'routePreview'].includes(type);
  window.WebSocket = class extends NativeWebSocket {
    #requests = new Map();
    #authenticationRequestId;
    #lastMovement = -Infinity;
    movementIdle() {
      return this.readyState === NativeWebSocket.OPEN && performance.now() - this.#lastMovement >= 150
        && !Array.from(this.#requests.values()).some(request => movement(request.type));
    }
    constructor(...args) {
      super(...args);
      if (new URL(this.url).pathname !== '/browser/v2') return;
      state.socket = this;
      state.live = false;
      state.authenticated = false;
      recovery = undefined;
      this.addEventListener('message', event => {
        let reply;
        try { reply = JSON.parse(event.data); } catch { return; }
        if (state.socket === this && this.#authenticationRequestId && reply.requestId === this.#authenticationRequestId) {
          this.#authenticationRequestId = undefined;
          state.authenticated = reply.type === 'authentication' && reply.code === 'ACCEPTED';
          // A new document starts without a live baseline, including after a harness reload.
          if (state.authenticated && lastLive) {
            state.live = false;
            recovery = { matchId: lastLive.matchId, revision: lastLive.revision };
          }
        }
        const request = this.#requests.get(reply.requestId);
        if (request) {
          this.#requests.delete(reply.requestId);
          if (movement(request.type)) this.#lastMovement = performance.now();
          const fields = {
            requestId: reply.requestId, requestType: request.type, operation: request.operation,
            matchId: request.matchId ?? reply.matchId, code: reply.code,
            revision: reply.state?.revision ?? reply.revision, durationMs: performance.now() - request.at,
          };
          const expectedAbandonment = request.purpose === 'abandonment' && reply.code === 'MATCH_ABANDONED';
          const computerStatus = request.type === 'computer' && request.operation === 'status'
            && ['READY', 'UNAVAILABLE'].includes(reply.code);
          if (reply.code && reply.code !== 'ACCEPTED' && reply.code !== 'OK' && !expectedAbandonment && !computerStatus) {
            emit(reply.code === 'RATE_LIMITED' ? 'rate-limited' : 'failure', fields);
            if (request.type === 'setup' && request.operation !== 'load') state.failedDecision = { ...fields, seq: request.seq };
          }
        } else if (reply.code === 'RATE_LIMITED') {
          emit('rate-limited', { requestId: reply.requestId ?? null, requestType: null, operation: null, code: reply.code });
        } else if (reply.type === 'error' && reply.requestId === null) {
          emit('failure', { requestId: null, matchId: reply.matchId ?? state.view?.matchId, code: reply.code });
        }
        if (request?.type === 'setup' && request.operation === 'load' && !request.purpose) {
          emit('browser-load', { requestId: reply.requestId, matchId: request.matchId,
            code: reply.code, revision: reply.state?.revision, durationMs: performance.now() - request.at });
        }
        if (reply.type === 'catalog' && Array.isArray(reply.positions)) state.catalog = reply;
        if (reply.type === 'savedTeam' && reply.code === 'OK' && reply.document) state.preparedTeamId = reply.document.teamId;
        if (state.socket === this && (reply.type === 'setupState' || reply.type === 'matchRepair') && reply.code === 'ACCEPTED' && reply.requestId
          && (reply.coachChanges === true || reply.spectatorChanges === true)) {
          state.live = true;
          const matchLoad = request?.type === 'watch' || request?.type === 'setup' && request.operation === 'load';
          if (recovery && matchLoad && !request.purpose && request.matchId === recovery.matchId) {
            recovery.requestId = reply.requestId;
          }
        }
        if (request?.repairBase !== undefined && reply.code === 'ACCEPTED') {
          emit('repair', { requestId: reply.requestId, matchId: request.matchId,
            revision: reply.page?.revision ?? reply.state?.revision,
            records: reply.page?.records?.length, bytes: new TextEncoder().encode(event.data).length });
        }
        const waiting = state.pending.get(reply.requestId);
        // Even an observer request can invalidate publication authorization.
        // Let the real client see session errors so it can refresh and re-enroll.
        const sessionError = ['AUTHENTICATION_REQUIRED', 'AUTHENTICATION_FAILED', 'CONNECTION_REPLACED'].includes(reply.code);
        if (!sessionError && (request?.purpose || waiting?.socket === this)) event.stopImmediatePropagation();
        if (waiting?.socket === this) {
          clearTimeout(waiting.timer);
          state.pending.delete(reply.requestId);
          waiting.resolve(reply);
        }
      });
      this.addEventListener('close', event => {
        if (state.socket === this) state.authenticated = false;
        emit('disconnect', { matchId: state.view?.matchId, revision: state.view?.revision, code: event.code });
        for (const [id, request] of state.pending) {
          if (request.socket !== this) continue;
          clearTimeout(request.timer);
          state.pending.delete(id);
          request.reject(Error('Browser V2 socket closed'));
        }
      });
    }
    send(raw) {
      try {
        const request = JSON.parse(raw);
        if (state.socket === this && request.type === 'authenticate') {
          state.authenticated = false;
          this.#authenticationRequestId = request.requestId;
          recovery = undefined;
        } else if (state.socket === this && request.requestId) {
          if (movement(request.type)) this.#lastMovement = performance.now();
          this.#requests.set(request.requestId, {
            type: request.type, operation: request.operation, matchId: request.matchId,
            at: performance.now(), seq: ++state.outgoing, repairBase: request.repairBase,
            purpose: state.pending.get(request.requestId)?.purpose,
          });
          if (this.#requests.size > 512) this.#requests.delete(this.#requests.keys().next().value);
        }
      } catch { /* malformed or non-protocol traffic belongs to the application */ }
      super.send(raw);
    }
  };
  state.request = (fields, purpose = 'observer') => new Promise((resolve, reject) => {
    const socket = state.socket;
    if (!socket || socket.readyState !== WebSocket.OPEN) { reject(Error('Browser V2 socket is unavailable')); return; }
    const requestId = fields.requestId ?? 'soak-' + crypto.randomUUID();
    if (state.pending.has(requestId)) { reject(Error('Soak request is still in flight')); return; }
    const at = performance.now();
    const timer = setTimeout(() => {
      state.pending.delete(requestId);
      emit('failure', { requestId, requestType: fields.type, operation: fields.operation, matchId: fields.matchId,
        code: 'TIMEOUT', durationMs: performance.now() - at });
      reject(Error('Browser V2 soak request timed out'));
    }, 10_000);
    state.pending.set(requestId, { socket, resolve, reject, timer, purpose });
    socket.send(JSON.stringify({ ...fields, version: 2, requestId }));
  });
}
