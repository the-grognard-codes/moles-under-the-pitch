// Run through BrowserV2RouteTest#liveViewerExpiry with MUTP_VIEWER_EXPIRY=1.
import assert from 'node:assert/strict';
import { chromium } from 'playwright';
import { build } from 'vite';
import { fileURLToPath } from 'node:url';

const bundle = await build({ configFile: false, logLevel: 'error', build: { write: false,
  lib: { entry: fileURLToPath(new URL('../src/v2-client.ts', import.meta.url)), name: 'viewer', formats: ['iife'] } } });
const browser = await chromium.launch({ executablePath: process.env.PLAYWRIGHT_CHROMIUM_EXECUTABLE_PATH
  || (process.platform === 'win32' ? 'C:/Program Files/Google/Chrome/Application/chrome.exe' : undefined) });
try {
  for (const scenario of [
    { watch: true, proactive: false }, { watch: false, proactive: false, pending: true },
    { watch: true, proactive: true }, { watch: false, proactive: true },
    { watch: false, proactive: true, pending: true },
  ]) {
    const { watch, proactive, pending = false } = scenario;
    const page = await browser.newPage({ permissions: ['local-network-access'] });
    page.on('console', msg => { if (msg.type() === 'error') console.error(msg.text()); });
    await page.route('http://127.0.0.1:5173/', route => route.fulfill({ contentType: 'text/html', body: '<body></body>' }));
    await page.goto('http://127.0.0.1:5173/');
    await page.addScriptTag({ content: bundle[0].output[0].code });
    const result = await page.evaluate(async ({ watch, proactive, pending, url }) => {
      const sleep = ms => new Promise(resolve => setTimeout(resolve, ms));
      const driver = new WebSocket(url);
      await new Promise((resolve, reject) => { driver.onopen = resolve; driver.onerror = () => reject(Error('Driver failed')); });
      const expires = Math.ceil(Date.now() / 1000) + 3;
      const auth = [], errors = [], revisions = [], bases = [];
      let actions = 0;
      const client = new viewer.V2Client({ url, purpose: 'play', browseOnly: true, storage: sessionStorage,
        getToken: async () => {
          const initial = auth.length === 0;
          const claims = { initial, [proactive ? 'exp' : 'opaqueExpiry']: expires + (initial ? 0 : 3600) };
          return 'test.' + btoa(JSON.stringify(claims)) + '.test';
        },
        makeSocket: url => {
          const socket = new WebSocket(url);
          const send = socket.send.bind(socket);
          socket.send = text => {
            const request = JSON.parse(text);
            if (request.operation === 'action') actions++;
            if (request.repairBase !== undefined) bases.push(request.repairBase);
            send(text);
          };
          socket.addEventListener('message', event => {
            const message = JSON.parse(event.data);
            if (message.type === 'error') errors.push(message.code);
          });
          return socket;
        },
        onChange(message) {
          if (message.type === 'authentication') auth.push(Date.now() - expires * 1000);
          if (message.type === 'matchTranscript') revisions.push(...message.page.records.map(record => record.revision));
        }
      });
      client.connect();
      while (!client.accountId && Date.now() < expires * 1000) await sleep(10);
      client.open('12345678-1234-1234-1234-123456789abc', watch);
      while (!client.appliedRecord && Date.now() < expires * 1000) await sleep(10);
      const action = !pending ? null : client.request('setup', { operation: 'action', actionId: 'uncertain',
        matchId: client.state.matchId, expectedRevision: 1 }, true);
      await sleep(expires * 1000 + 50 - Date.now());
      if (proactive && pending) {
        while (auth.length < 2 && Date.now() < expires * 1000 + 5000) await sleep(10);
      }
      const idle = (!watch || client.requests.size === 0) && client.appliedRecord?.revision === 1;
      for (const revision of [2, 3]) {
        driver.send(JSON.stringify({ type: 'advance', revision }));
        while (client.appliedRecord?.revision !== revision && Date.now() < expires * 1000 + 5000) await sleep(10);
        if (client.appliedRecord?.revision !== revision) break;
      }
      const retained = !watch && client.recoveryPending && client.pending?.request.requestId === action;
      client.disconnect();
      driver.close();
      return { watch, proactive, idle, auth, errors, revisions, bases, retained, actions, elapsed: Date.now() - expires * 1000 };
    }, { watch, proactive, pending, url: 'ws://127.0.0.1:' + process.argv[2] + '/browser/v2' });
    console.error(JSON.stringify(result));
    assert.ok(result.idle);
    assert.equal(result.actions, pending ? 1 : 0);
    assert.equal(result.retained, pending);
    assert.deepEqual(result.revisions, [1, 2, 3]);
    assert.equal(result.auth.length, 2);
    assert.equal(result.auth[1] < 0, proactive && !pending);
    assert.deepEqual(result.errors, proactive ? [] : ['AUTHENTICATION_REQUIRED']);
    assert.ok(result.bases.includes(1));
    assert.ok(result.elapsed < 5000);
    await page.close();
  }
} finally { await browser.close(); }
