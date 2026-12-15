import assert from 'node:assert/strict';
import { test } from 'node:test';
import { runInNewContext } from 'node:vm';
import { installSoakObserver } from './integrated-soak-observer.mjs';
import { canStartNextMatch, preflightRestore } from './integrated-soak-policy.mjs';

test('a full-time result near cutoff leaves the window open without launching a partial match', () => {
  const deadline = 900_000;
  assert.equal(canStartNextMatch(deadline, 869_999), true);
  for (const now of [870_000, 890_000, deadline, deadline + 1])
    assert.equal(canStartNextMatch(deadline, now), false);
});

function probe(recipient = 'spectator-1') {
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
  runInNewContext(`(${installSoakObserver.toString()})({ recipient: ${JSON.stringify(recipient)} })`, sandbox);
  const socket = new window.WebSocket();
  return {
    socket, evidence, sent, state: window.__integratedSoak,
    openSocket: () => new window.WebSocket(),
    elapsed(ms) { now += ms; tick(); },
    apply(view, recorded = view, requestId = null) {
      window.matchStateObserver.dispatchEvent(new CustomEvent('applied', {
        detail: { state: view, recorded, message: { type: 'setupState', requestId } },
      }));
    },
  };
}

test('lobby authentication belongs to the current open socket only', () => {
  const { socket, state } = probe();
  socket.send(JSON.stringify({ type: 'authenticate', requestId: 'login' }));
  socket.receive({ type: 'authentication', requestId: 'other', code: 'ACCEPTED' });
  assert.equal(state.authenticated, false);
  socket.receive({ type: 'authentication', requestId: 'login', code: 'ACCEPTED' });
  assert.equal(state.authenticated, true);
  const replacement = new socket.constructor();
  assert.equal(state.authenticated, false);
  replacement.send(JSON.stringify({ type: 'authenticate', requestId: 'renew' }));
  replacement.receive({ type: 'authentication', requestId: 'renew', code: 'ACCEPTED' });
  socket.dispatchEvent(new Event('close'));
  assert.equal(state.authenticated, true);
  replacement.dispatchEvent(new Event('close'));
  assert.equal(state.authenticated, false);
});

test('movement must finish and stay quiet while unrelated reads do not block eviction', () => {
  const { socket, elapsed } = probe();
  for (const type of ['movementPreview', 'movementRange', 'routePreview', 'matchTranscript'])
    socket.send(JSON.stringify({ type, requestId: type }));
  elapsed(500);
  assert.equal(socket.movementIdle(), false);
  socket.receive({ requestId: 'movementRange', code: 'ACCEPTED' });
  socket.receive({ requestId: 'routePreview', code: 'ACCEPTED' });
  elapsed(200);
  assert.equal(socket.movementIdle(), false);
  socket.receive({ requestId: 'movementPreview', code: 'STALE_REVISION' });
  elapsed(149);
  assert.equal(socket.movementIdle(), false);
  elapsed(1);
  assert.equal(socket.movementIdle(), true);
});

test('preflight preserves warm attempts and retries only confirmed warm loads', async () => {
  const run = (verdicts, rows) => preflightRestore(async () => ({ requestId: rows.length + 1 }),
    async () => verdicts.shift(), async (_, row) => rows.push(row));
  const attempts = [];
  assert.equal((await run(['warm', 'cold'], attempts)).requestId, 2);
  assert.deepEqual(attempts.map(row => [row.requestId, row.verdict]), [[1, 'warm'], [2, 'cold']]);
  for (const failure of ['invalid', 'missing']) {
    const failed = [];
    await assert.rejects(run([failure, 'cold'], failed), /Unverified/);
    assert.equal(failed.length, 1);
  }
  const exhausted = [];
  await assert.rejects(run(['warm', 'warm', 'warm', 'cold'], exhausted), /three/);
  assert.equal(exhausted.length, 3);
});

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

for (const recipient of ['home', 'spectator-1']) {
  test(`counts ${recipient} recovery after renewed authentication and applied catch-up`, async () => {
    const { socket, openSocket, evidence, sent, state, apply } = probe(recipient);
    const view = { matchId: 'synthetic-match', revision: 5, phase: 'PLAY', half: 1 };
    const enrollment = recipient === 'home'
      ? { type: 'setup', operation: 'load', matchId: view.matchId }
      : { type: 'watch', matchId: view.matchId };
    const authentication = (socket, requestId) => {
      socket.send(JSON.stringify({ type: 'authenticate', requestId, bearer: 'private-bearer' }));
      socket.receive({ type: 'authentication', code: 'ACCEPTED', requestId, accountId: 'private-account' });
    };
    const accepted = (socket, requestId) => socket.receive({
      type: 'setupState', code: 'ACCEPTED', requestId,
      [recipient === 'home' ? 'coachChanges' : 'spectatorChanges']: true,
    });
    const load = (socket, requestId) => {
      socket.send(JSON.stringify({ ...enrollment, requestId }));
      accepted(socket, requestId);
    };
    const recovered = () => evidence.filter(row => row.event === 'client-recovered');

    // Fresh documents, including reloads, start with their initial enrollment.
    authentication(socket, 'initial-auth');
    load(socket, 'initial-load');
    apply(view, null, 'initial-load');
    load(socket, 'routine-load');
    apply(view, null, 'routine-load');
    assert.equal(recovered().length, 0);

    const connection = recipient === 'home' ? openSocket() : socket;
    authentication(connection, 'renewed-auth');
    const harnessProbe = state.request(enrollment);
    accepted(connection, sent.at(-1).requestId);
    await harnessProbe;
    apply(view, null);
    assert.equal(recovered().length, 0);

    connection.send(JSON.stringify({ ...enrollment, requestId: 'recovered-load', repairBase: 4 }));
    connection.receive({ type: 'matchRepair', code: 'ACCEPTED', requestId: 'recovered-load',
      [recipient === 'home' ? 'coachChanges' : 'spectatorChanges']: true, page: { revision: 5, records: [] } });
    assert.equal(recovered().length, 0);
    apply({ ...view, revision: 4 }, null, 'recovered-load');
    assert.equal(recovered().length, 0);
    apply(view, null);
    apply({ ...view, revision: 6 }, null);
    assert.deepEqual(recovered().map(({ recipient, matchId, revision }) => [recipient, matchId, revision]),
      [[recipient, view.matchId, 5]]);
    assert.doesNotMatch(JSON.stringify(evidence), /private-bearer|private-account/);
  });
}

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
