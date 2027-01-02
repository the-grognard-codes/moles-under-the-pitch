import { readFile } from 'node:fs/promises';
import { randomUUID } from 'node:crypto';
import { decodeSetupStateValue } from '../../browser-client/src/setup-protocol.ts';
import { assertV2Projection } from '../../browser-client/src/v2-projection.ts';
import { parseV2Response } from '../../browser-client/src/v2-response.ts';
import { chooseComputerDecision, isComputerGameOperation } from './computer-policy.mjs';
import { terminalWorkerExitCode, idleWorkerExitCode, persistenceUnavailableExitCode, suspendedWorkerExitCode } from './worker-lifecycle.mjs';
import { LivePacing } from './pacing.mjs';

const pacing = process.argv.includes('--pace') ? new LivePacing() : null;
const uuid = /^[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}$/;
const matchId = value('--match');
const url = value('--url');
const origin = value('--origin');
const tokenFile = value('--service-token-file', false);
// Direct single-match clients retain their connection unless explicitly leased.
const idleTimeoutMs = Number(value('--idle-timeout-ms', false) ?? 0);
if (!uuid.test(matchId ?? '') || !url || !origin || !['ws:', 'wss:'].includes(new URL(url).protocol)) {
  console.error(`${new Date().toISOString()} [computer-player] Usage: node src/main.mjs --match <uuid> --url <ws(s)://host/browser/v2> --origin <allowed origin> [--service-token-file <path>]`);
  process.exit(2);
}
if (new URL(url).pathname !== '/browser/v2' || new URL(url).search || new URL(url).hash || !/^https?:\/\/[^/]+$/.test(origin)) {
  throw Error('Use the exact /browser/v2 endpoint and its allowed Origin.');
}
if (!tokenFile && !process.env.FFB_COMPUTER_SERVICE_TOKEN) throw Error('Set FFB_COMPUTER_SERVICE_TOKEN or pass --service-token-file.');
if (!Number.isInteger(idleTimeoutMs) || idleTimeoutMs !== 0 && (idleTimeoutMs < 100 || idleTimeoutMs > 300000)) throw Error('Invalid idle timeout');

let socket;
let authenticated = false;
let state;
let pending;
let loadId;
let probe;
let supportsProbes = true;
let pacingNegotiated = !!pacing;
let authenticationId;
let retryDelay = 1000;
let stopped = false;
let turnKey;
let actionsThisTurn = 0;
let lastDecisionKey;
let sentAt = 0;
let setupKey;
let setupVariant = 0;
let idleTimer;
let storageGeneration = Number(value('--seen-generation', false) ?? 0);
const parkedRevision = Number(value('--seen-revision', false) ?? -1);
let seenRevision = parkedRevision;

function value(flag, required = true) {
  const index = process.argv.indexOf(flag);
  if (index < 0) return required ? undefined : null;
  if (index + 1 >= process.argv.length || process.argv[index + 1].startsWith('--')) throw Error(`Missing ${flag} value`);
  return process.argv[index + 1];
}
function send(request) {
  socket.send(JSON.stringify(request));
  if (request.type === 'setup') sentAt = Date.now();
}
function log(message) { console.log(`${new Date().toISOString()} [computer-player] ${message}`); }
function clearIdleTimer() { clearTimeout(idleTimer); idleTimer = undefined; }
function waitingForHuman() {
  if (!state || state.phase === 'FULL_TIME') return false;
  // A policy that can act on save/resume clears the idle timer before sending its decision.
  if (state.saveResume && state.saveResume.status !== 'ACTIVE') return true;
  return state.actor !== state.callerRole && state.prompt?.actor !== state.callerRole && state.reaction?.actor !== state.callerRole;
}
function yieldIdleWorker() {
  clearIdleTimer();
  if (!waitingForHuman()) return;
  // Never discard an unanswered read or an uncertain gameplay mutation.
  if (pending || loadId || !authenticated || socket?.readyState !== WebSocket.OPEN) {
    idleTimer = setTimeout(yieldIdleWorker, 250); return;
  }
  log(`Match ${matchId} is waiting for the human coach; yielding worker capacity.`);
  process.exitCode = idleWorkerExitCode;
  if (process.connected) process.send({ type: 'idle', revision: state.revision, storageGeneration });
  stop();
}
function requestLoad() {
  if (pacing?.waiting || !authenticated || !socket || socket.readyState !== WebSocket.OPEN || loadId || pending) return;
  loadId = randomUUID();
  probe = idleTimeoutMs && supportsProbes ? { seenGeneration: storageGeneration, seenRevision } : undefined;
  send({ version: 2, type: 'setup', operation: 'load', requestId: loadId, matchId, ...(pacingNegotiated ? { pacing: true } : {}), ...probe });
}
function stateKey(view) {
  return JSON.stringify([view.revision, view.stageSeq ?? 0, view.saveResume?.status, view.saveResume?.proposalId,
    view.phase, view.actor, view.prompt?.id, view.reaction?.id, view.gateRef, view.decisionKind, view.activePlayerId,
    view.actions.map(action => action.id)]);
}
function decide(loaded = false) {
  if (!state || pending || loadId || !authenticated || socket?.readyState !== WebSocket.OPEN) return;
  if (state.phase === 'FULL_TIME') { log(`Match complete at revision ${state.revision}.`); stop(); return; }
  if (idleTimeoutMs && state.saveResume?.status === 'SUSPENDED') {
    log(`Match ${matchId} is suspended; releasing worker capacity.`);
    process.exitCode = suspendedWorkerExitCode;
    if (process.connected) process.send({ type: 'idle', revision: state.revision, storageGeneration });
    stop();
    return;
  }
  if (!waitingForHuman()) clearIdleTimer();
  else if (idleTimeoutMs && !idleTimer) idleTimer = setTimeout(yieldIdleWorker, idleTimeoutMs);
  const decisionKey = stateKey(state);
  if (decisionKey === lastDecisionKey) return;
  const key = `${state.half}:${state.drive}:${state.homeTurn}:${state.awayTurn}:${state.actor}`;
  if (key !== turnKey) { turnKey = key; actionsThisTurn = 0; }
  const currentSetupKey = state.phase === 'SETUP' ? `${state.half}:${state.drive}:${state.actor}` : null;
  if (currentSetupKey !== setupKey) { setupKey = currentSetupKey; setupVariant = 0; }
  const outcome = chooseComputerDecision(state, { actionsThisTurn, setupVariant });
  const { decision } = outcome;
  if (!decision) {
    // Older servers can return full state even for an unchanged fallback.
    // Give same-revision resume decisions a chance before releasing the slot.
    if (loaded && idleTimeoutMs && state.revision === parkedRevision && waitingForHuman()) {
      yieldIdleWorker();
      return;
    }
    const active = !state.saveResume || state.saveResume.status === 'ACTIVE';
    if (active && state.phase === 'SETUP' && state.actor === state.callerRole) throw Error('No legal setup candidate remains');
    if (active && state.actor === state.callerRole && ['PLAY', 'READY_FOR_KICKOFF'].includes(state.phase)
      && state.actions.every(action => action.actor !== state.callerRole)) throw Error(`No server actions at ${state.phase}/${state.turnMode}`);
    return;
  }
  clearIdleTimer();
  const request = { version: 2, type: 'setup', requestId: randomUUID(), matchId, expectedRevision: state.revision, ...decision };
  if (state.computer?.opponentId === 'coach-bogruk-weak' && isComputerGameOperation(decision.operation)) request.computerDecision = {
    policyVersion: state.computer.policyVersion, reason: outcome.reason, nextPolicyState: outcome.nextPolicyState
  };
  lastDecisionKey = decisionKey;
  function submit() {
    if (stopped || !state || stateKey(state) !== decisionKey || socket?.readyState !== WebSocket.OPEN) return;
    pending = request;
    log(`Revision ${state.revision}: ${decision.operation}${decision.actionId ? ` ${decision.actionId}` : decision.optionId ? ` ${decision.optionId}` : ''}`);
    if (state.computer?.opponentId === 'coach-bogruk-weak') log(outcome.reason);
    send(pending);
  }
  if (pacingNegotiated) pacing.schedule(state, decision, submit);
  else submit();
}
function applyState(raw, timing) {
  const next = decodeSetupStateValue(raw, 'computer');
  if (next.matchId !== matchId || next.callerRole === 'spectator') throw Error('Unexpected match or role');
  if (!state || next.revision > state.revision
    || next.revision === state.revision && (next.stageSeq ?? 0) >= (state.stageSeq ?? 0)) {
    if (!state || stateKey(state) !== stateKey(next)) {
      pacing?.observe(next, timing);
      lastDecisionKey = undefined;
    } else if (timing) pacing?.reschedule(timing.speed);
    state = next;
    return true;
  }
  return false;
}
function yieldToDaemon() {
  // The daemon owns persistence backoff and emits one diagnostic per failed worker.
  // Never repeat a decision after a definite rejection; the next worker loads durable state.
  pending = null;
  loadId = null;
  process.exitCode = persistenceUnavailableExitCode;
  stop();
}
function abandon() {
  log(`Match ${matchId} was abandoned.`);
  if (process.connected) process.exitCode = terminalWorkerExitCode;
  stop();
}

function receive(raw) {
  const message = parseV2Response(raw);
  assertV2Projection(message, false, true);
  if (message.version !== 2) throw Error('Wrong protocol version');
  if (message.type === 'computerAuthentication') {
    if (message.requestId !== authenticationId || message.code !== 'ACCEPTED') throw Error('Authentication failed');
    authenticated = true;
    retryDelay = 1000;
    if (pending) send(pending); else requestLoad();
    return;
  }
  if (message.type === 'computerSpeed' && message.matchId === matchId) { pacing?.reschedule(message.speed); return; }
  if (message.type === 'publicationDelayed') {
    if (message.requestId !== null || message.code !== 'PUBLICATION_DELAYED' || message.matchId !== matchId || message.family !== 'STATE') throw Error('Invalid publication notification');
    pacing?.cancel(); state = null; lastDecisionKey = undefined;
    requestLoad(); return;
  }
  if ((message.type === 'error' || message.type === 'setupState')
      && (loadId && message.requestId === loadId || pending && message.requestId === pending.requestId)
      && ['SNAPSHOT_UNSUPPORTED', 'RECOVERY_UNSUPPORTED', 'RECOVERY_CORRUPT', 'RECOVERY_LIMIT', 'MATCH_COMPLETED', 'NOT_FOUND'].includes(message.code)) {
    log(`Match ${matchId} stopped: ${message.code}.`);
    // The daemon remembers ended jobs until they leave the inventory.
    process.exitCode = process.connected ? terminalWorkerExitCode : 1;
    stop();
    return;
  }
  if ((message.type === 'error' || message.type === 'setupState')
      && message.code === 'PERSISTENCE_FAILED') {
    if (message.requestId === pending?.requestId) { yieldToDaemon(); return; }
    if (loadId && message.requestId === loadId) { yieldToDaemon(); return; }
  }
  if (loadId && message.requestId === loadId && (pacingNegotiated || probe)
    && ['INVALID_REQUEST', 'MALFORMED_MESSAGE'].includes(message.code)) {
    if (pacingNegotiated) pacingNegotiated = false;
    else supportsProbes = false;
    loadId = null;
    requestLoad();
    return;
  }
  if (message.type === 'error') {
    if (message.code === 'MATCH_ABANDONED' && (loadId && message.requestId === loadId || pending && message.requestId === pending.requestId)) {
      abandon(); return;
    }
    if (message.requestId === authenticationId || ['AUTHENTICATION_REQUIRED', 'AUTHENTICATION_FAILED', 'CONNECTION_REPLACED', 'AUTHORIZATION'].includes(message.code)) {
      throw Error(`Access unavailable: ${message.code}`);
    }
    if (message.requestId === pending?.requestId) throw Error(`Action rejected: ${message.code}`);
    if (message.requestId === loadId) throw Error(`Load rejected: ${message.code}`);
    return;
  }
  if (message.type !== 'setupState' || (message.requestId !== null && message.requestId !== pending?.requestId && message.requestId !== loadId)) return;
  if (message.code === 'UNCHANGED') {
    if (!loadId || message.requestId !== loadId || !probe || message.storageGeneration !== probe.seenGeneration
        || message.revision !== probe.seenRevision) throw Error('Unexpected unchanged probe');
    loadId = null;
    sentAt = 0;
    // An unsolicited newer publication can arrive while the probe is in flight.
    if (state && (storageGeneration !== probe.seenGeneration || seenRevision !== probe.seenRevision)) {
      decide();
      return;
    }
    if (process.connected) process.send({ type: 'idle', revision: seenRevision, storageGeneration });
    process.exitCode = idleWorkerExitCode;
    stop();
    return;
  }
  if (message.code === 'MATCH_ABANDONED') { abandon(); return; }
  if (pending && message.requestId === pending.requestId && message.duplicate === true && message.state === null
    && (message.code === 'ACCEPTED' || message.code === 'ILLEGAL_SETUP')) {
    // The receipt is durable, but the previous board is no longer safe for a decision.
    pending = null;
    pacing?.cancel();
    state = null;
    lastDecisionKey = undefined;
    storageGeneration = 0;
    seenRevision = -1;
    requestLoad();
    return;
  }
  if (typeof message.code !== 'string' || typeof message.duplicate !== 'boolean'
    || (message.code === 'ACCEPTED' && !message.state)) throw Error('Invalid setup response');
  if (message.requestId === null && message.code !== 'ACCEPTED') throw Error('Invalid setup response');
  if (message.state && applyState(message.state, message.pacing)) {
    if (loadId && message.requestId === loadId && !message.pacing) pacingNegotiated = false;
    storageGeneration = message.storageGeneration ?? 0;
    seenRevision = state.revision;
  }
  if (message.requestId === pending?.requestId) {
    const old = pending;
    pending = null;
    sentAt = 0;
    if (message.code === 'ACCEPTED') {
      if (old.operation === 'action') actionsThisTurn++;
      // A retry after reconnect authenticates on a new socket before its first load.
      if (pacingNegotiated && !message.pacing && state?.phase !== 'FULL_TIME') {
        state = null;
        requestLoad();
        return;
      }
    } else if (message.code === 'ILLEGAL_SETUP' && old.operation === 'confirm') {
      setupVariant++;
      lastDecisionKey = undefined;
    } else if (['STALE_REVISION', 'WRONG_PHASE', 'WRONG_ACTOR', 'PROMPT_MISMATCH'].includes(message.code)) {
      state = null; lastDecisionKey = undefined; requestLoad(); return;
    } else throw Error(`Action rejected: ${message.code}`);
  } else if (message.requestId === loadId) {
    loadId = null;
    sentAt = 0;
    if (message.code === 'NOT_ACTIVATED') { setTimeout(requestLoad, 3000); return; }
    if (message.code !== 'ACCEPTED') throw Error(`Load rejected: ${message.code}`);
    decide(true);
    return;
  }
  decide();
}
async function connect() {
  if (stopped) return;
  const serviceToken = (tokenFile ? await readFile(tokenFile, 'utf8') : process.env.FFB_COMPUTER_SERVICE_TOKEN).trim();
  if (!serviceToken) throw Error('Service token is empty');
  socket = new WebSocket(url, { headers: { Origin: origin } });
  const current = socket;
  current.addEventListener('open', () => {
    authenticationId = randomUUID();
    send({ version: 2, type: 'authenticateComputer', requestId: authenticationId, serviceToken });
  });
  current.addEventListener('message', event => {
    if (current !== socket) return;
    try { receive(String(event.data)); } catch (error) { fail(error); }
  });
  current.addEventListener('error', event => { if (current === socket) log(`Transport error: ${event.message ?? 'connection failed'}`); });
  current.addEventListener('close', () => {
    if (current !== socket || stopped) return;
    clearIdleTimer();
    pacing?.cancel();
    socket = null; loadId = null; state = null; sentAt = 0; authenticated = false;
    const delay = retryDelay;
    retryDelay = Math.min(retryDelay * 2, 30000);
    log(`Disconnected; reconnecting in ${delay} ms.`);
    setTimeout(() => connect().catch(fail), delay);
  });
}
function fail(error) {
  console.error(`${new Date().toISOString()} [computer-player] ${error.message}`);
  stop();
  process.exitCode = 1;
}
function stop() { stopped = true; pacing?.cancel(); clearIdleTimer(); try { socket?.close(); } catch { /* A connecting socket may already be closing. */ } socket = null; }
process.on('SIGINT', stop);
process.on('SIGTERM', stop);
setInterval(requestLoad, 30000).unref();
setInterval(() => {
  if (sentAt && Date.now() - sentAt > 15000 && socket?.readyState === WebSocket.OPEN) {
    log('Response timed out; reconnecting to retry or reload.');
    socket.close();
  }
}, 2000).unref();
connect().catch(fail);
