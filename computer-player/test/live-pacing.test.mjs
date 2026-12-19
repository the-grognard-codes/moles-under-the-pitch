import assert from 'node:assert/strict';
import { test } from 'node:test';

test('live worker replaces a waiting choice on publication and ignores repeated copies', async t => {
  const matchId = '00000000-0000-0000-0000-000000000001';
  const sent = [];
  let socket;
  class Connection extends EventTarget {
    static OPEN = 1;
    readyState = 1;
    constructor() { super(); socket = this; }
    send(raw) { sent.push(JSON.parse(raw)); }
    close() { this.readyState = 3; }
    receive(message) {
      this.dispatchEvent(new MessageEvent('message', { data: JSON.stringify({ version: 2, code: 'ACCEPTED', ...message }) }));
    }
  }
  const original = { socket: globalThis.WebSocket, argv: process.argv, token: process.env.FFB_COMPUTER_SERVICE_TOKEN };
  t.after(() => {
    globalThis.WebSocket = original.socket;
    process.argv = original.argv;
    if (original.token === undefined) delete process.env.FFB_COMPUTER_SERVICE_TOKEN;
    else process.env.FFB_COMPUTER_SERVICE_TOKEN = original.token;
  });
  globalThis.WebSocket = Connection;
  process.argv = ['node', 'main.mjs', '--pace', '--match', matchId, '--url', 'ws://localhost/browser/v2', '--origin', 'http://localhost'];
  process.env.FFB_COMPUTER_SERVICE_TOKEN = 'fixture';
  t.mock.timers.enable({ apis: ['Date', 'setTimeout'], now: 10000 });
  await import('../src/main.mjs');
  socket.dispatchEvent(new Event('open'));
  socket.receive({ type: 'computerAuthentication', requestId: sent[0].requestId });
  assert.equal(sent[1].pacing, true);
  const publish = (revision, requestId = null) => socket.receive({
    type: 'setupState', requestId, duplicate: false,
    pacing: { publishedAt: Date.now(), presentationMs: 1000, speed: 1 },
    state: { projectionVersion: 3, matchId, revision, callerRole: 'home', phase: 'PRE_MATCH', actor: 'home',
      prompt: { id: 'coin-' + revision, actor: 'home', kind: 'coin', options: ['heads', 'tails'] },
      players: [], weather: 'NICE', homeRerolls: 0, awayRerolls: 0, actions: [], turn: 0,
      turnMode: 'REGULAR', ball: null, activePlayerId: null, half: 1, homeTurn: 0, awayTurn: 0,
      homeScore: 0, awayScore: 0, drive: 1 }
  });
  publish(0, sent[1].requestId);
  t.mock.timers.tick(900);
  publish(1);
  t.mock.timers.tick(800);
  publish(1);
  socket.dispatchEvent(new MessageEvent('message', { data: JSON.stringify({
    version: 2, type: 'computerSpeed', requestId: null, matchId, speed: 2
  }) }));
  t.mock.timers.tick(499);
  assert.equal(sent.length, 2);
  t.mock.timers.tick(1);
  assert.equal(sent.length, 3);
  assert.equal(sent[2].promptId, 'coin-1');
  assert.equal(sent[2].expectedRevision, 1);
  assert.equal(sent[2].pacing, undefined);
});
