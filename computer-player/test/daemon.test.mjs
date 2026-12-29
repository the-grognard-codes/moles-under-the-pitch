import assert from 'node:assert/strict';
import childProcess from 'node:child_process';
import { EventEmitter } from 'node:events';
import { syncBuiltinESMExports } from 'node:module';
import { test } from 'node:test';
import { idleWorkerExitCode } from '../src/worker-lifecycle.mjs';

async function startDaemon(t, matches, onStart) {
  let socket, registration;
  class Inventory extends EventTarget {
    static OPEN = 1;
    readyState = 1;
    constructor() { super(); socket = this; }
    send(raw) {
      const request = JSON.parse(raw);
      if (request.operation === 'register') registration = request.requestId;
      else queueMicrotask(() => this.publish('computerAuthentication', request.requestId, { code: 'ACCEPTED' }));
    }
    publish(type, requestId, fields) {
      const data = JSON.stringify({ version: 2, type, requestId, ...fields });
      this.dispatchEvent(new MessageEvent('message', { data }));
    }
    refresh() {
      this.publish('computerJobs', registration, { code: 'AVAILABLE', matches });
      this.publish('computer', registration, { code: 'READY' });
    }
  }
  const { argv, env } = process;
  const originalSocket = globalThis.WebSocket;
  t.after(() => {
    process.argv = argv;
    process.env = env;
    globalThis.WebSocket = originalSocket;
    t.mock.restoreAll();
    syncBuiltinESMExports();
  });
  process.argv = [...argv, '--url', 'ws://localhost/browser/v2', '--origin', 'http://localhost', '--refresh-ms', '150000'];
  process.env = { ...env, FFB_COMPUTER_SERVICE_TOKEN: 'test' };
  globalThis.WebSocket = Inventory;
  t.mock.timers.enable({ apis: ['Date', 'setTimeout', 'setInterval'], now: 1000 });
  t.mock.method(console, 'log', () => {});
  t.mock.method(childProcess, 'spawn', (_, args) => {
    const child = new EventEmitter();
    const id = args[args.indexOf('--match') + 1];
    onStart(child, id, args);
    return child;
  });
  syncBuiltinESMExports();
  await import(`../src/daemon.mjs?test=${encodeURIComponent(t.name)}`);
  socket.dispatchEvent(new Event('open'));
  await Promise.resolve();
  socket.refresh();
  return socket;
}

test('published turns take the next free slot ahead of first loads after restart', async t => {
  const matches = Array.from({ length: 28 }, (_, i) => `00000000-0000-0000-0000-${String(i).padStart(12, '0')}`);
  const starts = [];
  const socket = await startDaemon(t, matches, (child, id) => starts.push({ child, id }));
  assert.equal(starts.length, 4);
  const publish = matchId => socket.publish('computerJobChanged', null, { matchId, revision: 8, saveResumeChanged: false });
  publish(matches.at(-1));
  starts[0].child.emit('close', idleWorkerExitCode);
  assert.equal(starts[4].id, matches.at(-1));

  // A publication can also race the worker's final idle report.
  publish(matches[1]);
  starts[1].child.emit('message', { type: 'idle', revision: 7 });
  starts[1].child.emit('close', idleWorkerExitCode);
  assert.equal(starts[5].id, matches[1]);
  starts[2].child.emit('close', idleWorkerExitCode);
  assert.equal(starts[6].id, matches[4]);
});

test('published turns jump ahead of 24 due fallback checks with four slots', async t => {
  const parked = Array.from({ length: 24 }, (_, i) => `00000000-0000-0000-0000-${String(i).padStart(12, '0')}`);
  const active = parked.slice(-2).map(id => '1' + id.slice(1));
  const starts = new Map();
  let checking = false;
  const socket = await startDaemon(t, parked, (child, id, args) => {
    if (active.includes(id)) starts.set(id, Date.now());
    else if (starts.size < active.length) {
      // Model a full load without a storage generation, followed by the ordinary
      // idle lease unless the worker can recognize the parked revision.
      const lease = Number(args[args.indexOf('--idle-timeout-ms') + 1]);
      const delay = checking ? 100 + (args.includes('--seen-revision') ? 0 : lease) : lease;
      setTimeout(() => {
        child.emit('message', { type: 'idle', revision: 7 });
        child.emit('close', idleWorkerExitCode);
      }, delay);
    }
  });
  for (let i = 0; i < 6; i++) t.mock.timers.tick(15000);
  assert.equal(childProcess.spawn.mock.callCount(), 24);
  checking = true;
  t.mock.timers.tick(60000);
  socket.refresh();
  const changedAt = Date.now();
  for (const matchId of active) socket.publish('computerJobChanged', null, { matchId, revision: 8, saveResumeChanged: false });
  while (starts.size < 2 && Date.now() - changedAt < 100000) t.mock.timers.tick(100);
  const waits = active.map(id => starts.get(id) - changedAt);
  t.diagnostic(`Simulated slot waits (ms): ${waits.join(', ')}`);
  assert.deepEqual(waits, [0, 100]);

  // A probe that finds work can stay active. It must not keep the fourth
  // slot empty indefinitely if more fallback checks are due.
  const before = childProcess.spawn.mock.callCount();
  t.mock.timers.tick(150000);
  socket.refresh();
  assert.equal(childProcess.spawn.mock.callCount(), before + 1);
});
