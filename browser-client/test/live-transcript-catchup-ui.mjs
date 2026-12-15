import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import { chromium } from 'playwright';
import { createServer } from './browser-test-server.mjs';

const journey = JSON.parse(readFileSync(new URL('./fixtures/manual-skill-rerolls.json', import.meta.url), 'utf8'))[0];
const server = await createServer({ root: fileURLToPath(new URL('../', import.meta.url)), configFile: false,
  server: { host: '127.0.0.1', port: 0 } });
await server.listen();
const browser = await chromium.launch({ headless: true, executablePath: process.env.PLAYWRIGHT_CHROMIUM_EXECUTABLE_PATH
  || (process.platform === 'win32' ? 'C:\\Program Files\\Google\\Chrome\\Application\\chrome.exe' : undefined) });
try {
  for (const delivery of ['reload desktop', 'reload mobile', 'coach offer without record', 'spectator change after a gap', 'spectator tail repair', 'renewal snapshot']) {
    const coachChanges = delivery === 'coach offer without record';
    const tailRepair = delivery === 'spectator tail repair';
    const spectator = delivery === 'renewal snapshot' || tailRepair || delivery === 'spectator change after a gap';
    const needsRepair = coachChanges || spectator;
    const reload = delivery.startsWith('reload');
    const page = await browser.newPage({ viewport: delivery === 'reload mobile' ? { width: 390, height: 844 } : { width: 1440, height: 900 }, colorScheme: delivery === 'reload mobile' ? 'dark' : 'light' });
    page.setDefaultTimeout(6000);
    const errors = []; page.on('pageerror', error => errors.push(error.message));
    await page.route('**/play/match?**', route => route.fulfill({ contentType: 'text/html', body:
      '<div id="app"></div><script type="module">import {mountPlay} from "/src/play-entry.tsx"; mountPlay(document.getElementById("app"), {environment:"dev",url:"ws://unused",getToken:async()=>"token"});</script>' }));
    await page.addInitScript(({ journey, coachChanges, spectator, tailRepair, reload }) => {
      const transport = { frame: journey.frames[0], reads: [], deliveredStates: [], pending: null, loads: 0, holdLoad: false, releaseLoad: null, chat: [] };
      window.testTransport = transport;
      window.WebSocket = class {
        static OPEN = 1;
        readyState = 1;
        constructor() { window.testSocket = this; queueMicrotask(() => this.onopen?.()); }
        emit(value) { this.onmessage?.({ data: JSON.stringify(value) }); }
        send(raw) {
          const request = JSON.parse(raw);
          const reply = value => this.emit({ version: 2, requestId: request.requestId, ...value });
          if (request.type === 'authenticate') queueMicrotask(() => reply({ type:'authentication',code:'ACCEPTED',
            accountId:'aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa',liveTranscript:true, ...(coachChanges && request.coachChanges ? {coachChanges:true} : {}) }));
          if (request.type === 'matchChat') queueMicrotask(() => {
            const from = request.from, next = Math.min(transport.chat.length, from + request.limit);
            reply({type:'matchChat',code:'ACCEPTED',duplicate:false,matchId:transport.frame.state.matchId,
              page:{formatVersion:1,from,next,total:transport.chat.length,messages:transport.chat.slice(from,next)}});
          });
          if (request.type === (spectator ? 'watch' : 'setup')) {
            transport.loads++;
            if (reload) return queueMicrotask(() => reply({ type: 'error', code: 'RELOAD_REQUIRED' }));
            const loaded = () => {
              if (tailRepair && request.repairBase !== undefined) {
                const all = transport.frame.records;
                const { matchId, revision } = transport.frame.state;
                const records = all.slice(request.repairBase + 1).map(({ state, ...record }) => {
                  const before = all[record.revision - 1].state;
                  const fields = value => Object.entries(value).filter(([key]) => !['revision', 'matchId', 'players'].includes(key));
                  const sections = Object.fromEntries(fields(state).filter(([key, value]) =>
                    JSON.stringify(before[key]) !== JSON.stringify(value)));
                  return { ...record, patch: { baseRevision: before.revision, sections,
                    removeSections: fields(before).map(([key]) => key).filter(key => !(key in state)),
                    players: state.players, playerOrder: state.players.map(player => player.id),
                    removePlayers: before.players.filter(old => !state.players.some(player => player.id === old.id)).map(player => player.id) } };
                });
                return reply({ type: 'matchRepair', code: 'ACCEPTED', duplicate: false, spectatorChanges: true,
                  chatTotal: transport.chat.length, page: { matchId, base: request.repairBase, revision, records,
                    offer: { baseRevision: revision, sections: { callerRole: 'spectator' }, players: [], removePlayers: [], removeSections: [] } } });
              }
              return reply({ type:'setupState',code:'ACCEPTED',duplicate:false,
              state:spectator ? {...transport.frame.records.at(-1).state, callerRole:'spectator'} : transport.frame.state,
              ...(spectator && request.spectatorChanges ? {spectatorChanges:true} : {}),
              ...(coachChanges ? {coachChanges:true} : {}) });
            };
            if (transport.holdLoad) transport.releaseLoad = loaded; else queueMicrotask(loaded);
          }
          if (request.type === 'matchTranscript') {
            const records = transport.frame.records, from = request.from, next = Math.min(records.length, from + request.limit);
            transport.reads.push({ from, next });
            setTimeout(() => reply({ type:'matchTranscript',code:'ACCEPTED',matchId:transport.frame.state.matchId,
              page:{formatVersion:2,from,next,total:records.length,records:records.slice(from,next)} }), 30);
          }
        }
        close() { this.readyState = 3; this.onclose?.(); }
      };
      window.flushCoalesced = () => {
        // Revisions 3 and 4 were missed while the tab was stalled.
        for (const frame of journey.frames.slice(1)) transport.pending = frame;
        transport.frame = transport.pending; transport.pending = null;
        const frame = transport.frame, revision = frame.state.revision;
        transport.deliveredStates.push(revision);
        if (spectator) {
          const { state, ...record } = frame.records.at(-1);
          window.testSocket.emit({version:2,type:'spectatorChange',requestId:null,code:'ACCEPTED',matchId:state.matchId,
            record:{...record,patch:{baseRevision:revision-1,sections:{},removeSections:[],players:[],removePlayers:[]}},
            status:{baseRevision:revision,sections:{callerRole:'spectator'},removeSections:[],players:[],removePlayers:[]}});
        } else if (coachChanges) window.testSocket.emit({version:2,type:'coachOffer',requestId:null,code:'ACCEPTED',duplicate:false,
          matchId:frame.state.matchId,revision,role:frame.state.callerRole,patch:null});
      };
    }, { journey, coachChanges, spectator, tailRepair, reload });
    await page.goto(`http://127.0.0.1:${server.httpServer.address().port}/play/match?matchId=${journey.frames[0].state.matchId}${spectator ? '&watch=1' : ''}`);
    if (reload) {
      const prompt = page.getByText('Reload this tab to use the current match client.', { exact: true });
      await prompt.waitFor();
      const box = await prompt.boundingBox();
      assert.ok(box && box.x >= 0 && box.x + box.width <= page.viewportSize().width);
      assert.equal(await page.evaluate(() => window.testTransport.loads), 1);
      await page.close();
      continue;
    }
    const log = page.getByRole('log', { name: 'Authoritative match events' }); await log.waitFor();
    await page.waitForFunction(() => document.querySelector('[role="log"] [data-revision="2"]'));
    if (delivery === 'renewal snapshot') {
      await page.evaluate(() => {
        const transport = window.testTransport;
        const records = transport.frame.records.slice();
        for (let revision = 3; revision <= 12; revision++) {
          const last = records.at(-1);
          records.push({ revision, index: revision, at: last.at + 1, kind: 'ACTION', actor: 'home',
            decision: { operation: 'action', actionId: 'next' },
            native: [{ commandNr: last.native.at(-1).commandNr + 1, reportList: { reports: [{ reportId: 'goForItRoll', roll: 3, minimumRoll: 2, successful: true }] } }],
            state: { ...last.state, revision } });
        }
        transport.frame = { state: records.at(-1).state, records };
        transport.holdLoad = true;
        window.testSocket.emit({ version: 2, type: 'error', requestId: null, code: 'AUTHENTICATION_REQUIRED' });
      });
      await page.waitForFunction(() => !!window.testTransport.releaseLoad);
      await page.getByLabel('Live match pitch').waitFor();
      await page.evaluate(() => window.testTransport.releaseLoad());
      await page.waitForFunction(() => document.querySelector('[role="log"] [data-revision="12"]'));
      const reads = await page.evaluate(() => window.testTransport.reads);
      for (let revision = 3; revision <= 12; revision++)
        assert.ok(reads.some(({ from, next }) => from <= revision && revision < next), 'Missing revision ' + revision);
      assert.deepEqual(errors, []);
      await page.close();
      continue;
    }
    await page.evaluate(() => window.flushCoalesced());
    await page.waitForFunction(() => document.querySelector('[role="log"] [data-revision="5"]'));
    const reads = await page.evaluate(() => window.testTransport.reads);
    const expectedReads = [{from:0,next:3},{from:3,next:6}];
    if (needsRepair) expectedReads.splice(1, 0, {from:2,next:3});
    if (tailRepair) expectedReads.pop();
    else if (needsRepair) expectedReads.push({from:5,next:6});
    assert.deepEqual(reads.toSorted((left, right) => left.from - right.from), expectedReads,
      'Recovery fills the missing range, reuses the pushed tail, and reads snapshot baselines at their revisions');
    assert.equal(await page.evaluate(() => window.testTransport.loads), needsRepair ? 2 : 1,
      'A missing change base requests one authorized repair');
    assert.deepEqual(await page.evaluate(() => window.testTransport.deliveredStates), [5], 'Intermediate states were not pushed');
    for (const revision of [3,4,5]) assert.ok(await log.locator(`[data-revision="${revision}"]`).count(), `Recovered revision ${revision}`);
    const before = await log.locator('p').count();
    if (spectator) await page.evaluate(() => window.flushCoalesced());
    assert.equal(await log.locator('p').count(), before, 'Duplicate delivery does not duplicate history');
    await page.evaluate(() => {
      window.testTransport.holdLoad = true;
      window.testSocket.emit({version:2,type:'publicationDelayed',requestId:null,code:'PUBLICATION_DELAYED',matchId:window.testTransport.frame.state.matchId,family:'STATE'});
    });
    await page.waitForFunction(() => !!window.testTransport.releaseLoad);
    assert.equal(await page.getByLabel('Live match pitch').count(), 1, 'The board remains visible while the authorized read is pending');
    assert.equal(await page.evaluate(() => window.testTransport.loads), needsRepair ? 3 : 2, 'Recovery requests a fresh state');
    await page.evaluate(() => window.testTransport.releaseLoad());
    await page.getByLabel('Live match pitch').waitFor();
    await page.evaluate(() => {
      window.testTransport.chat.push({index:0,at:100,revision:5,authorId:'aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa',role:'home',text:'Recovered delayed chat'});
      window.testSocket.emit({version:2,type:'publicationDelayed',requestId:null,code:'PUBLICATION_DELAYED',matchId:window.testTransport.frame.state.matchId,family:'CHAT'});
    });
    await page.getByText('Recovered delayed chat', {exact:true}).waitFor();
    assert.deepEqual(errors, []); await page.close();
  }
  console.log('PASS: stale tabs prompt for reload. Coach offers and spectator changes recover each missing transcript revision through the production browser page.');
} finally { await browser.close(); await server.close(); }
