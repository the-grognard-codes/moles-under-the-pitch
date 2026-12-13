import assert from 'node:assert/strict';
import { test } from 'node:test';
import { runInNewContext } from 'node:vm';
import { installSoakObserver } from './integrated-soak-observer.mjs';
import { canStartNextMatch } from './integrated-soak-policy.mjs';

test('a full-time result near cutoff leaves the window open without launching a partial match', () => {
  const deadline = 900_000;
  assert.equal(canStartNextMatch(deadline, 869_999), true);
  for (const now of [870_000, 890_000, deadline, deadline + 1])
    assert.equal(canStartNextMatch(deadline, now), false);
});

function probe() {
  let now = 0, nextId = 0;
  let tick;
  const evidence = [], sent = [];
  const window = {
    recordSoakEvent: async row => { evidence.push(row); },
  };
  class Socket extends EventTarget {
    static OPEN = 1;
    static CLOSED = 3;
    readyState = Socket.OPEN;
    url = 'ws://127.0.0.1:22232/browser/v2';
    send(raw) { sent.push(JSON.parse(raw)); }
    receive(value) { this.dispatchEvent(new MessageEvent('message', { data: JSON.stringify(value) })); }
  }
  window.WebSocket = Socket;
  const sandbox = {
    window, JSON, Date, Object, Array, URL, TextEncoder, EventTarget, CustomEvent, setTimeout, clearTimeout,
    performance: { now: () => now }, crypto: { randomUUID: () => String(++nextId) },
    setInterval: callback => { tick = callback; },
  };
  Object.defineProperty(sandbox, 'WebSocket', { get: () => window.WebSocket });
  runInNewContext(`(${installSoakObserver.toString()})({ recipient: 'spectator-1' })`, sandbox);
  const socket = new window.WebSocket();
  return {
    socket, evidence, sent, state: window.__integratedSoak,
    elapsed(ms) { now += ms; tick(); },
    apply(view, recorded = view) {
      window.matchStateObserver.dispatchEvent(new CustomEvent('applied', {
        detail: { state: view, recorded, message: { type: 'setupState' } },
      }));
    },
  };
}

test('attributes throttled replies to the precise request and never retains request bodies', () => {
  const { socket, evidence, elapsed } = probe();
  socket.send(JSON.stringify({ type: 'authenticate', requestId: 'login', token: 'secret-value' }));
  socket.send(JSON.stringify({ type: 'setup', operation: 'route', requestId: 'route-1', matchId: 'synthetic-match', draft: ['private'] }));
  socket.send(JSON.stringify({ type: 'diagnostics', operation: 'probe', requestId: 'probe-2' }));
  elapsed(12);
  socket.receive({ type: 'error', code: 'RATE_LIMITED', requestId: 'route-1' });
  elapsed(6);
  socket.receive({ type: 'error', code: 'RATE_LIMITED', requestId: 'probe-2' });
  assert.deepEqual(evidence.map(({ event, requestId, requestType, operation, durationMs }) =>
    [event, requestId, requestType, operation, durationMs]), [
    ['rate-limited', 'route-1', 'setup', 'route', 12],
    ['rate-limited', 'probe-2', 'diagnostics', 'probe', 18],
  ]);
  assert.doesNotMatch(JSON.stringify(evidence), /secret-value|private/);
});

test('observer replies leave authentication recovery to the real browser client', async () => {
  const { socket, state, sent } = probe();
  const visible = [];
  socket.addEventListener('message', event => visible.push(JSON.parse(event.data).code));
  for (const code of ['ACCEPTED', 'AUTHENTICATION_REQUIRED']) {
    const result = state.request({ type: 'matchTranscript' });
    socket.receive({ type: 'error', requestId: sent.at(-1).requestId, code });
    assert.equal((await result).code, code);
  }
  assert.deepEqual(visible, ['AUTHENTICATION_REQUIRED']);
});

test('verifies the newest applied projection and respects the per-connection pacing interval', async () => {
  const { socket, evidence, sent, state, elapsed, apply } = probe();
  const view = { matchId: 'synthetic-match', revision: 1, phase: 'PLAY', half: 1 };
  socket.receive({ type: 'setupState', code: 'ACCEPTED', requestId: 'snapshot', spectatorChanges: true });
  apply(view);
  assert.equal(sent[0].type, 'matchTranscript');
  socket.receive({ type: 'matchTranscript', code: 'ACCEPTED', requestId: sent[0].requestId,
    page: { records: [{ state: { half: 1, phase: 'PLAY', revision: 1, matchId: view.matchId } }] } });
  await new Promise(setImmediate);
  assert.equal(state.verifiedRevision, 1);
  apply({ ...view, revision: 2 });
  elapsed(1999);
  assert.equal(sent.length, 1);
  elapsed(1);
  assert.equal(sent[1].from, 2);
  socket.receive({ type: 'matchTranscript', code: 'ACCEPTED', requestId: sent[1].requestId, page: { records: [{ state: view }] } });
  await new Promise(setImmediate);
  assert.deepEqual(evidence.filter(row => ['verified', 'drift'].includes(row.event)).map(row => [row.event, row.revision]),
    [['verified', 1], ['drift', 2]]);
});
