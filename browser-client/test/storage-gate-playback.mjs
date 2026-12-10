import assert from 'node:assert/strict';
import { readFile, writeFile } from 'node:fs/promises';
import { join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { chromium } from 'playwright';
import { createServer } from './browser-test-server.mjs';

const directory = process.argv[2];
const capture = await readFile(join(directory, 'playback.json'), 'utf8');
const repair = await readFile(join(directory, 'repair.json'), 'utf8');
const { result } = JSON.parse(capture);
assert.equal(result.formatVersion, 4);
const server = await createServer({ root: fileURLToPath(new URL('../', import.meta.url)), configFile: false,
  server: { host: '127.0.0.1', port: 0 } });
await server.listen();
try {
  const browser = await chromium.launch({ executablePath: process.env.PLAYWRIGHT_CHROMIUM_EXECUTABLE_PATH });
  try {
    for (const viewport of [{ width: 1280, height: 660 }, { width: 390, height: 844 }]) {
      const page = await browser.newPage({ viewport });
      const errors = [];
      page.on('pageerror', error => errors.push(error.message));
      await page.route('https://fonts.googleapis.com/**', route => route.fulfill({ contentType: 'text/css', body: '' }));
      await page.route('**/capture', route => route.fulfill({ contentType: 'application/json', body: capture }));
      await page.route('**/gate', route => route.fulfill({ contentType: 'text/html', body:
        '<meta name="viewport" content="width=device-width,initial-scale=1"><div id="game-root"></div><script type="module" src="/test/storage-gate-playback.tsx"></script>' }));
      await page.goto(`http://127.0.0.1:${server.httpServer.address().port}/gate`);
      const repaired = await page.evaluate(async raw => {
        const { RecordedChanges } = await import('/src/recorded-changes.ts');
        const { TranscriptHistory } = await import('/src/transcript-history.ts');
        const { decodeTranscript } = await import('/src/transcript-protocol.ts');
        const { decodeSetupStateValue } = await import('/src/setup-protocol.ts');
        const { V2Client } = await import('/src/v2-client.ts');
        const { baseline, pages, live, offer, expected, authentication, initialLoad, finalLoad, finalBaseline } = JSON.parse(raw);
        const sent = [];
        const socket = {
          readyState: 1,
          send: message => sent.push(JSON.parse(message)),
          close() { this.readyState = 3; }
        };
        const client = new V2Client({ url: 'ws://captured.invalid', makeSocket: () => socket,
          initialMatch: { matchId: offer.matchId, watch: false }, purpose: 'play',
          getToken: async () => 'fixture', onChange: () => {} });
        const receive = frame => socket.onmessage({ data: JSON.stringify(frame) });
        function answer(frame, type, from) {
          const index = sent.findIndex(request => request.type === type && request.from === from);
          if (index === -1) throw Error(`Client did not request ${type} at ${from ?? 'connection/load'}`);
          receive({ ...frame, requestId: sent.splice(index, 1)[0].requestId });
        }
        // Only the wire is replayed. The normal client must detect the gap and request both reads.
        client.connect();
        await socket.onopen();
        answer(authentication, 'authenticate');
        answer(initialLoad, 'setup');
        answer(baseline, 'matchTranscript', 27);
        if (client.appliedRecord?.revision !== 27) throw Error('Missing initial coach baseline');
        receive(live);
        receive(offer);
        answer(finalLoad, 'setup');
        answer(finalBaseline, 'matchTranscript', 100);
        const recovered = client.state;
        if (client.appliedRecord?.revision !== 100) throw Error('Missing repaired coach baseline');
        client.disconnect();
        const decode = message => decodeTranscript(JSON.stringify(message), false, true).page;
        const changes = new RecordedChanges();
        const start = decode(baseline);
        const history = new TranscriptHistory(start.from);
        history.accept(start);
        changes.acceptPage(start.records);
        if (offer.revision - start.from <= 32 || changes.record(offer.matchId, live.record, live.keyframe) !== null)
          throw Error('Expected a gap beyond the tail');
        for (const rawPage of pages) {
          const page = decode(rawPage);
          if (!history.accept(page)) throw Error('Missing interval');
          changes.acceptPage(page.records);
        }
        const next = changes.record(offer.matchId, live.record, live.keyframe);
        if (!next?.history || !history.accept(next.history.page)) throw Error('Live playback did not resume');
        if (next.driftPaths.length) throw Error(`Live playback drifted at ${next.driftPaths.join(', ')}`);
        const state = decodeSetupStateValue(changes.offer(offer.matchId, offer.revision, offer.patch), true);
        const reference = decodeSetupStateValue(expected, true);
        // The independent load samples the running clock later.
        return { count: history.records.length, wanted: offer.revision - start.from + 1,
          clientState: recovered, expectedState: reference, actual: { ...state, clock: null }, reference: { ...reference, clock: null } };
      }, repair);
      assert.equal(repaired.count, repaired.wanted);
      assert.deepEqual(repaired.clientState, repaired.expectedState);
      assert.deepEqual(repaired.actual, repaired.reference);
      await page.getByLabel('Speed').selectOption('4');
      await page.getByRole('button', { name: 'Play', exact: true }).click();
      await page.getByRole('heading', { name: `Event ${result.eventCount} of ${result.eventCount}: FULL_TIME` }).waitFor();
      const log = page.getByRole('tabpanel', { name: 'Log' }).getByRole('log');
      await log.waitFor();
      assert.match(await log.innerText(), /full time|end of match/i);
      await page.getByLabel('Read-only replay pitch').waitFor();
      assert.deepEqual(errors, []);
      await log.scrollIntoViewIfNeeded();
      await page.screenshot({ path: join(directory, `playback-${viewport.width}.png`) });
      await page.close();
    }
    await writeFile(join(directory, 'browser.json'), JSON.stringify({ chromium: browser.version(), revision: result.finalRevision, repaired: true }));
  } finally { await browser.close(); }
} finally { await server.close(); }
