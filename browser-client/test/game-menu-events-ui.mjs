import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { mkdir } from 'node:fs/promises';
import { fileURLToPath } from 'node:url';
import { chromium } from 'playwright';
import { createServer } from './browser-test-server.mjs';

// Presentation evidence only. All game actions are recorded locally and must remain empty.
const journey = JSON.parse(readFileSync(new URL('./fixtures/m5a-blitz-projections.json', import.meta.url), 'utf8'));
const state = { ...journey[0].actor, homeTeamName: 'Tusk Love', awayTeamName: "Bugman's Best",
  saveResume: { status: 'ACTIVE', proposalId: null, proposer: null, expiresAt: null } };
const records = JSON.parse(readFileSync(new URL('./fixtures/match-log-primary.json', import.meta.url), 'utf8'))
  .find(input => input.name === 'pass-6').records;
const server = await createServer({ root: fileURLToPath(new URL('../', import.meta.url)), configFile: false,
  server: { host: '127.0.0.1', port: 0 } });
await server.listen();
const browser = await chromium.launch({ headless: true, executablePath: process.env.PLAYWRIGHT_CHROMIUM_EXECUTABLE_PATH
  || (process.platform === 'win32' ? 'C:\\Program Files\\Google\\Chrome\\Application\\chrome.exe' : undefined) });
const evidence = process.env.MENU_EVENTS_EVIDENCE_DIR;
try {
  const page = await browser.newPage({ viewport: { width: 1237, height: 617 } });
  const errors = []; page.on('pageerror', error => errors.push(error.message));
  await page.addInitScript(({ state, records }) => {
    window.hudState = { ...state, revision: records.at(-1).revision };
    window.hudComputer = true;
    window.hudIntents = []; window.hudMessages = []; window.hudRecords = records;
  }, { state, records });
  await page.route('**/menu-events-test', route => route.fulfill({ contentType: 'text/html', body:
    '<style>html,body{margin:0;background:#101c2b}</style><main id="app" class="play-runtime live-match-page"></main><script type="module" src="/test/coach-hud-harness.tsx"></script>' }));
  await page.goto(`http://127.0.0.1:${server.httpServer.address().port}/menu-events-test`);
  await page.addStyleTag({ content: readFileSync(new URL('../../site/src/assets/play.css', import.meta.url), 'utf8') });
  await page.evaluate(() => document.body.classList.add('game-match'));
  await page.locator('.coach-match').waitFor(); await page.evaluate(() => document.fonts.ready);
  if (evidence) await mkdir(evidence, { recursive: true });
  const menu = page.getByRole('dialog', { name: 'Game Menu', exact: true });
  const opener = page.getByRole('button', { name: 'Game Menu', exact: true });
  const liveLog = page.locator('.match-history-log');
  assert.equal(await liveLog.getByRole('group', { name: 'Game Log settings' }).count(), 0, 'Live log leaves preferences in Game Menu');
  for (const [width, height] of [[1237,617], [640,330], [375,300], [320,300]]) {
    await page.setViewportSize({ width, height });
    await opener.click();
    assert.equal(await menu.getByRole('button', { name: 'Close Game Menu' }).evaluate(element => element === document.activeElement), true);
    for (const tab of ['Game Options', 'Game Settings', 'Skills & Traits', 'Interface', 'Key Bindings', 'Game Log']) {
      const selected = menu.getByRole('tab', { name: tab, exact: true });
      await selected.click();
      if (tab === 'Game Log') await menu.locator('.match-event-scroll').evaluate(element => {
        const entry = document.createElement('p'); entry.className = 'long-content-probe';
        entry.textContent = 'ExtraLongMatchLogEntry'.repeat(12); element.append(entry);
      });
      assert.equal(await selected.getAttribute('aria-selected'), 'true');
      assert.deepEqual(await menu.evaluate(element => {
        const css = getComputedStyle(element);
        return [css.backgroundColor, css.borderTopColor, css.color];
      }), ['rgba(9, 23, 38, 0.95)', 'rgb(66, 108, 155)', 'rgb(217, 233, 247)']);
      assert.equal(await menu.locator('h2,h3,button,.game-menu-content > section > p,.match-log-settings label').evaluateAll(elements =>
        elements.every(element => getComputedStyle(element).fontFamily.includes('MUTP'))), true, `${tab}: MUTP typography`);
      assert.equal(await selected.evaluate(element => getComputedStyle(element).color), 'rgb(73, 230, 255)');
      assert.equal(await menu.evaluate(element => {
        const box = element.getBoundingClientRect();
        return box.left >= 0 && box.right <= innerWidth && box.top >= 0 && box.bottom <= innerHeight
          && element.scrollWidth <= element.clientWidth;
      }), true, `${tab}: dialog fits and scrolls vertically in short viewports`);
      const overflow = await menu.evaluate(element => [...element.querySelectorAll('*')]
        .filter(child => child.scrollWidth > child.clientWidth + 3 && getComputedStyle(child).overflowX !== 'hidden')
        .map(child => `${child.tagName.toLowerCase()}.${child.className || ''}:${child.scrollWidth}/${child.clientWidth}`));
      assert.deepEqual(overflow, [], `${tab} at ${width}×${height}: all controls and content fit without horizontal scrolling`);
      if (tab === 'Game Settings') {
        const speed = menu.getByRole('slider', { name: 'Computer coach speed' });
        await speed.press('Home');
        assert.equal(await speed.getAttribute('aria-valuetext'), '0.5×');
        await speed.press('End');
        assert.equal(await speed.getAttribute('aria-valuetext'), '2×');
      }
      if (tab === 'Game Options') {
        await menu.getByRole('button', { name: 'Concede match', exact: true }).click();
        const confirmation = menu.getByRole('button', { name: 'Confirm concession', exact: true });
        await confirmation.evaluate(element => element.scrollIntoView({ block: 'nearest' }));
        const bounds = await confirmation.boundingBox();
        assert.ok(bounds.y >= 0 && bounds.y + bounds.height <= height, 'vertical scrolling exposes confirmation controls');
        await menu.getByRole('button', { name: 'Keep playing', exact: true }).click();
      }
      if (tab === 'Game Log') await menu.locator('.match-event-scroll').evaluate(element => { element.scrollTop = element.scrollHeight; });
      if (evidence) await page.screenshot({ path: `${evidence}/menu-${tab.replaceAll(' ', '-').toLowerCase()}-${width}-${height}.png` });
      if (tab === 'Game Log') await menu.locator('.long-content-probe').evaluate(element => element.remove());
    }
    for (const [size, pixels] of [['Small',10], ['Medium',12], ['Large',14]]) {
      await menu.getByRole('button', { name: `${size} log text` }).click();
      assert.equal(await menu.locator('.match-event-scroll').evaluate(element => parseFloat(getComputedStyle(element).fontSize)), pixels);
    }
    const debug = menu.getByRole('checkbox', { name: 'Debug', exact: true });
    const modifiers = menu.getByRole('checkbox', { name: 'Roll modifiers', exact: true });
    assert.equal(await modifiers.isChecked(), true);
    const livePane = liveLog.getByRole('log', { name: 'Authoritative match events' });
    await livePane.evaluate(element => { element.scrollTop = 50; element.dispatchEvent(new Event('scroll', { bubbles: true })); });
    const firstVisibleKey = () => livePane.evaluate(element => Array.from(element.querySelectorAll('[data-log-key]'))
      .find(row => row.offsetTop + row.offsetHeight > element.scrollTop)?.dataset.logKey);
    const reading = await firstVisibleKey();
    await debug.check();
    assert.ok(await liveLog.locator('.match-log-debug').count(), 'Menu Debug applies immediately to the live log');
    assert.equal(await firstVisibleKey(), reading, 'Menu preferences preserve the live log reading position');
    await debug.uncheck();
    assert.equal(await liveLog.locator('.match-log-debug').count(), 0);
    await modifiers.uncheck();
    assert.doesNotMatch(await liveLog.textContent(), /net modifier/);
    await modifiers.check();
    assert.match(await liveLog.textContent(), /net modifier/);
    const close = menu.getByRole('button', { name: 'Close Game Menu' });
    await close.focus(); await page.keyboard.press('Shift+Tab');
    assert.equal(await menu.getByRole('checkbox', { name: 'Roll modifiers', exact: true }).evaluate(element => element === document.activeElement), true, 'Focus wraps to the final Game Log setting inside menu');
    await page.keyboard.press('Tab');
    assert.equal(await close.evaluate(element => element === document.activeElement), true);
    await page.keyboard.press('Escape');
    assert.equal(await menu.count(), 0);
    assert.equal(await opener.evaluate(element => element === document.activeElement), true, 'Closing restores opener focus');
  }
  await opener.click(); await menu.getByRole('tab', { name: 'Game Log', exact: true }).click();
  await menu.getByRole('checkbox', { name: 'Roll modifiers', exact: true }).uncheck();
  await page.reload(); await opener.waitFor(); await opener.click();
  await menu.getByRole('tab', { name: 'Game Log', exact: true }).click();
  assert.equal(await menu.getByRole('checkbox', { name: 'Roll modifiers', exact: true }).isChecked(), false, 'Menu preferences persist on reload');
  assert.doesNotMatch(await liveLog.textContent(), /net modifier/);
  await menu.getByRole('checkbox', { name: 'Roll modifiers', exact: true }).check();
  // Storage denial still broadcasts choices to both logs for this session.
  await page.evaluate(() => { Storage.prototype.setItem = () => { throw Error('fixture storage denial'); }; });
  await menu.getByRole('checkbox', { name: 'Debug', exact: true }).check();
  assert.ok(await liveLog.locator('.match-log-debug').count());
  await page.keyboard.press('Escape'); await opener.click();
  await menu.getByRole('tab', { name: 'Game Log', exact: true }).click();
  assert.equal(await menu.getByRole('checkbox', { name: 'Debug', exact: true }).isChecked(), true, 'Denied storage retains session choices when the menu remounts');
  await menu.getByRole('checkbox', { name: 'Debug', exact: true }).uncheck();
  await page.keyboard.press('Escape');
  await page.setViewportSize({ width: 1237, height: 617 });
  const banner = page.getByRole('status', { name: 'Current game step' });
  for (const callerRole of ['home', 'away', 'spectator']) {
    const view = { ...state, callerRole, actions: [] };
    for (const [phase, turnMode, title] of [['SETUP','REGULAR','Team setup'], ['READY_FOR_KICKOFF','KICKOFF','Kickoff!'],
      ['PLAY','QUICK_SNAP','Quick Snap!'], ['PLAY','CHARGE','Charge!'], ['PLAY','HIGH_KICK','High Kick!'],
      ['PLAY','SOLID_DEFENCE','Solid Defence!'], ['PLAY','TOUCHBACK','Touchback!']]) {
      await page.evaluate(view => window.publishHud(view), { ...view, phase, turnMode });
      await page.waitForFunction(title => document.querySelector('.match-game-step strong')?.textContent === title, title);
      assert.match(await banner.textContent(), new RegExp(title.replace('!', '\\!')));
    }
    await page.evaluate(view => window.publishHud(view), { ...view, turnMode: 'SELECT_BLITZ_TARGET', activePlayerId: view.players[0].id });
    await banner.waitFor({ state: 'detached' });
    await page.evaluate(view => window.publishHud(view), { ...journey[8].actor, callerRole,
      kickoff: { version: 1, event: 'CHARGE', actor: 'home', stage: 'movement', allowed: 2, completed: 0, selected: 2 } });
    await banner.waitFor({ state: 'detached' });
    if (callerRole === 'home') {
      const decision = page.getByRole('dialog', { name: 'Match decision', exact: true });
      await decision.waitFor();
      assert.equal(await decision.getByRole('button', { name: 'Yes', exact: true }).isEnabled(), true, 'Dedicated follow-up remains available');
      assert.equal(await decision.getByRole('button', { name: 'No', exact: true }).isEnabled(), true);
    }
  }
  await page.evaluate(state => window.publishHud({ ...state, phase: 'PRE_MATCH', actions: [],
    prompt: { id: 'coin', actor: 'home', kind: 'coin', options: ['heads','tails'] } }), state);
  await banner.waitFor({ state: 'detached' });
  const coin = page.getByRole('dialog', { name: 'Match decision', exact: true });
  await coin.waitFor();
  assert.equal(await coin.getByRole('button', { name: 'Heads', exact: true }).isEnabled(), true, 'Coin toss uses its dedicated prompt');
  await page.evaluate(state => window.publishHud({ ...state, callerRole: 'spectator', actions: [] }), state);
  await opener.click(); await menu.getByRole('tab', { name: 'Game Settings', exact: true }).click();
  assert.equal(await menu.getByRole('slider', { name: 'Computer coach speed' }).count(), 0);
  await menu.getByRole('tab', { name: 'Game Options', exact: true }).click();
  assert.equal(await menu.getByRole('button', { name: 'Request Match Pause', exact: true }).isDisabled(), true);
  assert.equal(await menu.getByRole('button', { name: 'Concede match', exact: true }).isDisabled(), true);
  await page.keyboard.press('Escape');

  // The kickoff splash is presented before the pitch advances to the regular turn.
  const defending = { ...state, matchId: 'solid-defence-splash', revision: 0, phase: 'PLAY',
    callerRole: 'home', actor: 'away', turnMode: 'SOLID_DEFENCE', actions: [], prompt: null,
    kickoff: { version: 1, event: 'SOLID_DEFENCE', actor: 'away', stage: 'movement', allowed: 5, completed: 0, selected: 5 } };
  const playing = { ...defending, revision: 1, turnMode: 'REGULAR', kickoff: null };
  await page.evaluate(view => { window.hudRecords = []; window.publishHud(view); }, defending);
  await banner.waitFor();
  assert.match(await banner.textContent(), /Redeploy the selected players/);
  await page.evaluate(({ defending, playing }) => {
    window.hudRecords = [
      { index: 0, revision: 0, kind: 'START', actor: 'system', at: 0, decision: null, state: defending, native: [] },
      { index: 1, revision: 1, kind: 'ACTION', actor: 'away', at: 1, decision: null, state: playing,
        native: [{ commandNr: 1, matchAnnouncements: { version: 1, events: [
          { kind: 'kickoff', team: 'away', turn: 4, half: 2, reason: 'The kicking team may setup D3+3 of its players again.',
            headline: 'Solid Defence', code: 'SOLID_DEFENCE', teamSpecific: true }
        ] } }] }
    ];
    window.publishHud(playing);
  }, { defending, playing });
  const splash = page.locator('.match-splash-kickoff');
  await splash.waitFor();
  assert.equal(await banner.count(), 0, 'The previous step does not overlap the kickoff splash');
  if (evidence) await page.screenshot({ path: `${evidence}/solid-defence-splash.png`, animations: 'disabled' });
  await splash.waitFor({ state: 'detached' });
  assert.equal(await banner.count(), 0, 'The completed step does not flash between the exit and regular play');

  await page.evaluate(view => {
    window.publishHud({ ...view, saveResume: { status: 'ABANDONED', proposalId: null, proposer: null, expiresAt: null } });
  }, playing);
  const abandoned = page.getByRole('alert').filter({ hasText: 'This match was abandoned and can no longer be resumed.' });
  for (const [width, height] of [[1237, 617], [640, 330]]) {
    await page.setViewportSize({ width, height });
    await abandoned.waitFor();
    await opener.click();
    await menu.getByRole('tab', { name: 'Game Options' }).click();
    assert.equal(await menu.getByRole('button', { name: 'Concede match', exact: true }).isDisabled(), true);
    assert.equal(await menu.getByRole('button', { name: 'Request Match Pause', exact: true }).count(), 0);
    await page.keyboard.press('Escape');
  }
  assert.deepEqual(await page.evaluate(() => window.hudIntents), [], 'Presentation checks submitted no game actions');
  assert.deepEqual(errors, []);
  console.log('PASS: MUTP menu across six tabs/four viewports, keyboard focus, log sizes, live preferences/reading position, reload and denied storage; setup/kickoff-only broadcasts with intact dedicated decisions.');
} finally { await browser.close(); await server.close(); }
