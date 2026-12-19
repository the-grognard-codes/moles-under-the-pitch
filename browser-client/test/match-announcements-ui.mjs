import assert from 'node:assert/strict';
import { readFileSync, mkdirSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import { chromium } from 'playwright';
import { createServer } from './browser-test-server.mjs';

const initial = JSON.parse(readFileSync(new URL('./fixtures/m5a-blitz-projections.json', import.meta.url), 'utf8'))[0].actor;
const state = revision => ({ ...initial, revision, actions: [], prompt: null, phase: 'PLAY', turnMode: 'REGULAR',
  homeTeamName: 'Altdorf Blue Badgers', awayTeamName: 'Blackwater Green Giants',
  homeTeamArt: { rosterId: 'human', league: null }, awayTeamArt: { rosterId: 'orc', league: null } });
const event = (kind, team = 'home', turn = 3) => ({ kind, team, turn, half: 1,
  reason: kind === 'turnover' ? 'Teammate Pippin knocked down by a thrown player.' : null });
const record = (revision, events = []) => ({ index: revision, revision, kind: 'ACTION', actor: 'home', at: revision,
  decision: null, state: state(revision), native: events.map((event, index) => ({ commandNr: revision * 10 + index + 1,
    matchAnnouncements: { version: 1, events: [event] } })) });
const start = record(0);
const server = await createServer({ root: fileURLToPath(new URL('../', import.meta.url)), configFile: false,
  server: { host: '127.0.0.1', port: 0 } });
await server.listen();
const browser = await chromium.launch({ headless: true, executablePath: process.env.PLAYWRIGHT_CHROMIUM_EXECUTABLE_PATH
  || (process.platform === 'win32' ? 'C:\\Program Files\\Google\\Chrome\\Application\\chrome.exe' : undefined) });
const page = await browser.newPage({ hasTouch: true, viewport: { width: 1440, height: 900 } });
await page.clock.install({ time: new Date('2026-11-02T12:00:00Z') });
await page.clock.pauseAt(new Date('2026-11-02T12:00:01Z'));
const errors = []; page.on('pageerror', error => errors.push(error.message));
const publish = input => page.evaluate(input => window.publishAnnouncements(input), { enabled: true, mode: 'live', ...input });
const active = value => page.locator(`#announcement-state[data-active="${value}"]`).waitFor({ state: 'attached' });
const finishTimed = async (reading, rate = 1) => {
  await page.clock.runFor(reading / rate);
  await page.locator('.match-splash-shade[data-exiting=true]').waitFor({ state: 'attached' });
  await page.clock.runFor(550 / rate);
  await active(false);
};
const splash = kind => page.locator(`.match-splash-${kind}`);
const shade = page.locator('.match-splash-shade');
const readingMs = { turnover: 3000, touchdown: 3000, turnStart: 1500, kickoff: 2300, weather: 2300, halfTime: 2800, fullTime: 3800 };
const finishChained = async reading => {
  await page.clock.runFor(reading);
  await page.locator('.match-splash-shade[data-exiting=true]').waitFor({ state: 'attached' });
  await page.clock.runFor(200);
  await page.locator('.match-splash').waitFor({ state: 'detached' });
  await page.clock.runFor(125);
};
const tryInput = async () => {
  await page.keyboard.press('Escape');
  const { x, y, width, height } = await shade.boundingBox();
  await page.mouse.click(x + width / 2, y + height / 2);
  await page.touchscreen.tap(x + width / 2, y + height / 2);
};
const verifyFixedTiming = async kind => {
  assert.equal(await splash(kind).getByRole('button').count(), 0);
  const escapes = await page.evaluate(() => window.pitchEscapes);
  await tryInput();
  assert.equal(await page.evaluate(() => window.pitchEscapes), escapes);
  await page.clock.runFor(readingMs[kind] - 1);
  assert.equal(await shade.getAttribute('data-exiting'), 'false', kind);
  await page.clock.runFor(1);
  await page.locator('.match-splash-shade[data-exiting=true]').waitFor({ state: 'attached' });
  await page.clock.runFor(200);
  await shade.waitFor({ state: 'detached' });
  await page.keyboard.press('Escape');
  await page.mouse.click(400, 400);
  await page.touchscreen.tap(400, 400);
  await page.clock.runFor(349);
  await active(true);
  await page.clock.runFor(1);
  await active(false);
};
const shadeContent = shade.locator('.match-splash-shade-content');
const finishShadeEntrance = () => shadeContent.evaluate(node => {
  for (const animation of node.getAnimations()) animation.finish();
});
const verifyHeldShade = async () => {
  assert.deepEqual(await shade.evaluate(node => {
    const box = node.getBoundingClientRect();
    return [node === window.chainedShade, getComputedStyle(node).opacity, node.contains(document.elementFromPoint(box.left + 4, box.top + 4))];
  }), [true, '1', true], 'The same fully dimmed shade still intercepts pitch input');
};
const verifySettings = async () => {
  await page.getByRole('button', { name: 'Game Menu', exact: true }).click();
  const menu = page.getByRole('dialog', { name: 'Game Menu', exact: true });
  await menu.getByRole('tab', { name: 'Game Settings', exact: true }).click();
  assert.equal(await menu.getByText('Keep announcements until dismissed').count(), 0);
  assert.equal(await menu.getByRole('group', { name: 'Show match announcements' }).getByRole('checkbox').count(), 7);
  await page.keyboard.press('Escape');
  await menu.waitFor({ state: 'detached' });
};
const reset = async () => {
  await publish({ view: state(0), records: [start], enabled: false });
  await page.locator('#announcement-state[data-revision="0"]').waitFor({ state: 'attached' });
  await active(false);
  await publish({ view: state(0), records: [start] });
};
const advance = async (events, options = {}) => {
  const next = record(1, events);
  await publish({ view: next.state, records: [start, next], ...options });
};
try {
  await page.addInitScript(input => { localStorage.setItem('ffb.match.announcements.hold', 'true'); window.announcementInput = input; }, { view: state(0), records: [start], enabled: true, mode: 'live' });
  await page.route('**/announcement-test', route => route.fulfill({ contentType: 'text/html',
    body: '<div id="app"></div><script type="module" src="/test/announcement-ui-harness.tsx"></script>' }));
  await page.goto(`http://127.0.0.1:${server.httpServer.address().port}/announcement-test`);
  await active(false);
  assert.equal(await page.locator('.match-splash').count(), 0, 'No announcement on initial load');
  await page.locator('#focus-anchor').focus();
  await advance([event('turnover'), event('turnStart', 'away')]);
  await splash('turnover').waitFor(); await active(true);
  assert.equal(await page.evaluate(() => document.activeElement.id), 'focus-anchor', 'No focus theft');
  assert.match(await page.locator('[role=status]').last().textContent(), /TURNOVER.*Pippin/);
  assert.equal(await page.evaluate(() => localStorage.getItem('ffb.match.announcements.hold')), null);
  await verifySettings();
  await page.evaluate(() => {
    const dialog = document.createElement('dialog');
    document.body.append(dialog);
    dialog.showModal();
  });
  await page.keyboard.press('Escape');
  await page.locator('dialog[open]').waitFor({ state: 'detached' });
  await page.locator('dialog').evaluate(node => node.remove());
  await page.evaluate(() => {
    window.pitchEscapes = 0;
    window.addEventListener('keydown', event => {
      if (event.key === 'Escape' && !event.target.closest('[role="dialog"]')) window.pitchEscapes++;
    });
  });
  assert.equal(await splash('turnover').getByRole('checkbox').count(), 0);
  assert.equal(await splash('turnover').locator('h2').evaluate(node => node.getAnimations()[0]?.animationName), 'splash-impact');
  await finishShadeEntrance();
  await shade.evaluate(node => { window.chainedShade = node; });
  await page.clock.runFor(3000);
  await page.locator('.match-splash-shade[data-exiting=true]').waitFor({ state: 'attached' });
  await page.clock.runFor(100);
  await verifyHeldShade();
  await page.clock.runFor(100);
  await page.locator('.match-splash').waitFor({ state: 'detached' });
  await active(true);
  await verifyHeldShade();
  await tryInput();
  assert.equal(await page.evaluate(() => window.pitchEscapes), 0);
  await page.clock.runFor(124);
  assert.equal(await page.locator('.match-splash').count(), 0, 'Queued banner waits for the clear interval');
  await page.clock.runFor(1);
  await splash('turnStart').waitFor();
  await verifyHeldShade();
  assert.match(await splash('turnStart').textContent(), /Blackwater Green Giants.*START OF TURN 3/s);
  await splash('turnStart').evaluate(node => {
    // Let the mocked timer own the end of the full fade/gap in this timing assertion.
    node.addEventListener('animationend', event => event.stopPropagation());
  });
  await page.clock.runFor(1500);
  const fadingOpacity = await shade.evaluate(node => {
    // CSS uses the document timeline independently of the mocked JS clock.
    const fade = node.getAnimations().find(transition => transition.transitionProperty === 'opacity');
    fade.pause(); fade.currentTime = 100;
    return Number(getComputedStyle(node).opacity);
  });
  assert.ok(fadingOpacity > 0 && fadingOpacity < 1, 'The last announcement fades the shade with the card');
  await page.clock.runFor(549); await active(true);
  await page.clock.runFor(1); await active(false);
  assert.equal(await page.evaluate(() => window.pitchClicks), 0, 'Splash input never clicks through');
  await advance([event('turnover'), event('turnStart', 'away')]);
  assert.equal(await page.locator('.match-splash').count(), 0, 'Duplicate delivery is not replayed');

  // Leave the animation on its before phase until the test sets the halfway frame.
  const delayedEntrance = await page.addStyleTag({ content: '.match-splash-shade-content { animation-delay: 10s; }' });
  await reset(); await advance([event('turnover')]); await splash('turnover').waitFor();
  const entrance = await shadeContent.evaluate(node => {
    const entrance = node.getAnimations().find(animation => animation.animationName === 'match-splash-dim-in');
    entrance.pause(); entrance.currentTime = 10075;
    return { opacity: Number(getComputedStyle(node).opacity), frames: entrance.effect.getKeyframes().map(frame => frame.opacity) };
  });
  assert.deepEqual(entrance, { opacity: 0.5, frames: ['0', '1'] }, 'The initial shade fades in from transparent');
  await page.clock.runFor(3000);
  assert.deepEqual(await shadeContent.evaluate(node => [getComputedStyle(node).animationPlayState, Number(getComputedStyle(node).opacity)]),
    ['paused', entrance.opacity], 'Exit freezes the dim-in at its current opacity');
  assert.equal(await shade.evaluate(node => {
    const fade = node.getAnimations().find(transition => transition.transitionProperty === 'opacity');
    fade.pause(); fade.currentTime = 100;
    return Number(getComputedStyle(node).opacity);
  }), 0.5, 'The outer shade fades independently during a delayed entrance');
  await page.clock.runFor(550); await active(false);
  await delayedEntrance.evaluate(node => node.remove());

  for (const kind of ['touchdown', 'turnStart', 'turnover']) {
    await reset(); await advance([event(kind, 'away')]); await splash(kind).waitFor();
    await verifyFixedTiming(kind);
  }

  const longTurnover = { ...event('turnover'), reason: 'Pippin was knocked down by a thrown teammate while carrying the ball, and the ball bounced out of bounds.' };
  for (const speed of [1, 4]) {
    await reset(); await advance([longTurnover], { mode: 'replay', speed });
    await splash('turnover').waitFor();
    const reason = splash('turnover').locator('.match-splash-reason');
    assert.equal(await reason.textContent(), longTurnover.reason);
    assert.deepEqual(await reason.evaluate((node, rate) => {
      const fade = node.getAnimations().find(animation => animation.animationName === 'match-splash-dim-in');
      fade.pause(); fade.currentTime = 700 / rate;
      return [getComputedStyle(node).opacity, node.scrollWidth <= node.clientWidth];
    }, speed), ['1', true]);
    await page.clock.runFor(150);
    await advance([longTurnover], { mode: 'replay', speed: speed === 4 ? 1 : 4 });
    assert.equal(await shade.evaluate(node => node.style.getPropertyValue('--splash-rate')), String(speed));
    await page.clock.runFor(3000 / speed - 151);
    assert.equal(await shade.getAttribute('data-exiting'), 'false', 'Changing speed does not restart the current card timer');
    await page.clock.runFor(1);
    await page.locator('.match-splash-shade[data-exiting=true]').waitFor({ state: 'attached' });
    await page.clock.runFor(550 / speed); await active(false);
  }

  const score = () => page.locator('#announcement-state').evaluate(node =>
    [Number(node.dataset.homeScore), Number(node.dataset.awayScore)]);
  const baselineScore = [start.state.homeScore, start.state.awayScore];
  for (const scoringTeam of ['home', 'away']) {
    await reset();
    const next = record(1, [event('turnStart'), event('touchdown', scoringTeam)]);
    next.state[`${scoringTeam}Score`] += 1;
    await publish({ view: next.state, records: [start, next] });
    await splash('turnStart').waitFor();
    await splash('turnStart').evaluate(node => {
      node.addEventListener('animationend', event => event.stopPropagation());
    });
    assert.deepEqual(await score(), baselineScore, 'A queued touchdown keeps the old score under START OF TURN');
    await page.clock.runFor(1499);
    assert.equal(await shade.getAttribute('data-exiting'), 'false');
    await page.clock.runFor(1);
    await page.locator('.match-splash-shade[data-exiting=true]').waitFor({ state: 'attached' });
    await page.clock.runFor(324);
    assert.deepEqual(await score(), baselineScore, 'The old score survives the reading, fade and chained gap');
    await page.clock.runFor(1);
    await splash('touchdown').waitFor();
    assert.deepEqual(await score(), [next.state.homeScore, next.state.awayScore], 'TOUCHDOWN reveals the score');
    await finishTimed(3000);
  }
  for (const recovery of ['reconnect', 'seek']) {
    await reset();
    const next = record(1, [event('turnStart'), event('touchdown')]);
    next.state.homeScore += 1;
    await publish({ view: next.state, records: [start, next] });
    await splash('turnStart').waitFor();
    assert.deepEqual(await score(), baselineScore);
    await publish({ view: next.state, records: [start, next],
      ...(recovery === 'reconnect' ? { enabled: false } : { mode: 'replay', snapshotKey: 100 }) });
    await active(false);
    assert.deepEqual(await score(), [next.state.homeScore, next.state.awayScore], `${recovery} immediately shows the authoritative score`);
    assert.equal(await page.locator('.match-splash').count(), 0);
  }

  // A scoring splash keeps a same-update next-drive prompt closed.
  await reset();
  const scored = record(1, [{ ...event('touchdown'), scorer: { name: 'Lineman2', number: 8 }, reason: 'Skill-Test Humans 1 1 – 0 Bogruk\'s Almost Best' }]);
  scored.state.homeScore = start.state.homeScore + 1;
  scored.state.homeTeamName = 'Skill-Test Humans 1';
  scored.state.awayTeamName = "Bogruk's Almost Best";
  scored.state.prompt = { kind: 'setup', message: 'Prepare the next drive' };
  await publish({ view: scored.state, records: [start, scored] });
  await splash('touchdown').waitFor();
  assert.equal(await splash('touchdown').locator('.match-splash-scorer').textContent(), 'Lineman2 #8');
  assert.deepEqual(await splash('touchdown').locator('.match-splash-score dt').allTextContents(), ['Skill-Test Humans 1', "Bogruk's Almost Best"]);
  assert.deepEqual(await splash('touchdown').locator('.match-splash-score dd').allTextContents(), ['1', '0']);
  await publish({ view: { ...scored.state }, records: [start, scored] });
  await page.clock.runFor(2999);
  assert.equal(await splash('touchdown').count(), 1, 'Scoring announcement survives same-revision next-drive prompt refresh');
  assert.equal(await page.locator('#required-choice').count(), 0);
  await finishTimed(1);
  await page.locator('#required-choice').waitFor();
  await reset(); await advance([event('turnover')]); await splash('turnover').waitFor();
  await finishShadeEntrance();
  const choice = { ...state(2), actions: [{ id: 'reroll', kind: 'reroll', label: 'Reroll', actor: 'home' }] };
  const turnover = record(1, [event('turnover')]);
  await publish({ view: choice, records: [start, turnover] });
  await page.clock.runFor(1000);
  await splash('turnover').waitFor();
  assert.equal(await page.locator('#required-choice').count(), 0, 'Missing choice transcript cannot cancel a splash');
  await publish({ view: choice, records: [start, turnover, record(2)] });
  await page.locator('#announcement-state[data-revision="2"]').waitFor({ state: 'attached' });
  assert.equal(await page.locator('#required-choice').count(), 0);
  await splash('turnover').waitFor();
  await finishTimed(2000);
  await page.locator('#required-choice').waitFor(); await active(false);

  await reset(); await advance([event('turnover')]); await splash('turnover').waitFor();
  assert.equal(await page.evaluate(() => localStorage.getItem('ffb.match.announcements.hold')), null);
  await publish({ view: state(1), records: [start, record(1, [event('turnover')])], enabled: false }); await active(false);
  await publish({ view: state(1), records: [start, record(1, [event('turnover')])] });
  assert.equal(await page.locator('.match-splash').count(), 0, 'Reconnect never repeats the current event');

  await reset(); await advance([event('turnover')]); await splash('turnover').waitFor();
  await page.evaluate(() => { Object.defineProperty(document, 'hidden', { configurable: true, value: true }); document.dispatchEvent(new Event('visibilitychange')); });
  await active(false);
  await publish({ view: state(3), records: [start, record(1), record(2), record(3, [event('turnStart')])] });
  await page.evaluate(() => { Object.defineProperty(document, 'hidden', { configurable: true, value: false }); document.dispatchEvent(new Event('visibilitychange')); });
  await active(false); await shade.waitFor({ state: 'detached' }); assert.equal(await page.locator('.match-splash').count(), 0, 'Hidden-tab catch-up discards historical events');

  await reset(); await advance([event('touchdown')], { mode: 'replay', speed: 2 }); await splash('touchdown').waitFor();
  await finishTimed(3000, 2);
  await publish({ view: state(2), records: [start, record(1), record(2, [event('turnStart')])], mode: 'replay', snapshotKey: 1 });
  await active(false); assert.equal(await page.locator('.match-splash').count(), 0, 'Adjacent replay seek is also a snapshot');

  // A rapid computer backlog preserves every ordinary transition in order.
  await reset();
  const backlog = [start, record(1, [event('turnover'), event('turnStart', 'away')]), record(2, [event('turnover', 'away'), event('turnStart')])];
  await publish({ view: state(2), records: backlog });
  for (const kind of ['turnover', 'turnStart', 'turnover', 'turnStart']) {
    await splash(kind).waitFor(); await page.clock.runFor(readingMs[kind]);
    await page.clock.runFor(200);
    assert.equal(await page.locator('.match-splash').count(), 0);
    await active(true);
    await page.clock.runFor(350);
  }
  await active(false);
  assert.equal(await page.evaluate(() => window.pitchClicks), 0, 'Splashes never click through');

  await page.emulateMedia({ reducedMotion: 'reduce' });
  await reset();
  const adjacent = [start, record(1, [event('turnover')]), record(2, [event('turnStart', 'away')])];
  for (const revision of adjacent.slice(1)) {
    revision.state.homeScore += 1;
    revision.state.turn += 1;
  }
  const board = () => page.locator('#announcement-state').evaluate(node =>
    [node.dataset.revision, node.dataset.homeScore, node.dataset.turn].map(Number));
  const caughtUp = [2, adjacent[2].state.homeScore, adjacent[2].state.turn];
  await publish({ view: adjacent[2].state, records: adjacent });
  await splash('turnover').waitFor();
  await page.locator('#announcement-state[data-revision="2"]').waitFor({ state: 'attached' });
  assert.deepEqual(await board(), caughtUp);
  await finishShadeEntrance();
  await shade.evaluate(node => { window.chainedShade = node; });
  await page.clock.runFor(3000);
  assert.deepEqual(await splash('turnover').evaluate(node => node.getAnimations()
    .map(animation => animation.animationName)), ['match-splash-dim-out']);
  assert.deepEqual(await board(), caughtUp, 'The board catches up independently of the outgoing card');
  await verifyHeldShade();
  await page.clock.runFor(200);
  await page.locator('.match-splash').waitFor({ state: 'detached' });
  assert.deepEqual(await board(), caughtUp);
  await verifyHeldShade();
  await page.clock.runFor(125);
  await splash('turnStart').waitFor();
  assert.deepEqual(await board(), caughtUp);
  assert.deepEqual(await splash('turnStart').evaluate(node => node.getAnimations()
    .map(animation => animation.animationName)), ['match-splash-dim-in']);
  await verifyHeldShade();
  await finishTimed(1500);
  await page.emulateMedia({ reducedMotion: 'no-preference' });

  // A choice in the same update cannot suppress a queued turn-start.
  await reset();
  const scoringWithChoice = record(1, [event('touchdown')]);
  scoringWithChoice.state.homeScore += 1;
  const deferredChoice = record(2, [event('turnStart', 'away')]);
  deferredChoice.state.homeScore = scoringWithChoice.state.homeScore;
  deferredChoice.state.actions = choice.actions;
  await publish({ view: deferredChoice.state, records: [start, scoringWithChoice, deferredChoice] });
  await splash('touchdown').waitFor();
  await finishShadeEntrance();
  await shade.evaluate(node => { window.chainedShade = node; });
  await page.clock.runFor(3000);
  await page.clock.runFor(325);
  await splash('turnStart').waitFor();
  await verifyHeldShade();
  assert.equal(await page.locator('#required-choice').count(), 0);
  await finishTimed(1500);
  await page.locator('#required-choice').waitFor();
  assert.equal(await splash('turnStart').count(), 0);
  await shade.waitFor({ state: 'detached' });

  await reset(); await advance([event('turnover'), event('turnStart')]); await splash('turnover').waitFor();
  await finishShadeEntrance();
  await shade.evaluate(node => { window.chainedShade = node; });
  await page.clock.runFor(3000); await page.clock.runFor(200);
  await page.locator('.match-splash').waitFor({ state: 'detached' });
  await verifyHeldShade();
  await page.getByRole('button', { name: 'Game Menu', exact: true }).click();
  await page.getByRole('tab', { name: 'Game Settings', exact: true }).click();
  const turnStartSetting = page.getByRole('checkbox', { name: 'Start of turn', exact: true });
  await turnStartSetting.uncheck();
  await page.keyboard.press('Escape');
  await page.clock.runFor(125);
  const emptyFade = page.locator('.match-splash-shade[data-fading=true]');
  assert.ok(await emptyFade.evaluate(node => node === window.chainedShade
    && node.getAnimations().some(transition => transition.transitionProperty === 'opacity')),
    'A card hidden during the gap releases the held shade with a fade');
  assert.equal(await splash('turnStart').count(), 0);
  await page.clock.runFor(200); await shade.waitFor({ state: 'detached' });
  await page.getByRole('button', { name: 'Game Menu', exact: true }).click();
  await page.getByRole('tab', { name: 'Game Settings', exact: true }).click();
  await turnStartSetting.check();
  await page.keyboard.press('Escape');

  // Choices wait through fade and gap. Reconnect cancels both phases.
  for (const elapsed of [100, 300]) {
    await reset(); await advance([event('turnover'), event('turnStart')]); await splash('turnover').waitFor();
    await page.clock.runFor(3000); await page.clock.runFor(elapsed);
    await publish({ view: choice, records: [start, record(1), record(2)] });
    await active(true);
    assert.equal(await page.locator('#required-choice').count(), 0);
    await page.clock.runFor(325 - elapsed);
    await splash('turnStart').waitFor();
    await finishTimed(1500);
    await active(false); await page.locator('#required-choice').waitFor();
    await reset(); await advance([event('turnover'), event('turnStart')]); await splash('turnover').waitFor();
    await page.clock.runFor(3000); await page.clock.runFor(elapsed);
    await publish({ view: state(2), records: [start, record(1), record(2)], enabled: false });
    await active(false); await page.clock.runFor(1000);
    assert.equal(await page.locator('.match-splash').count(), 0, 'Reconnect cancels fade and gap callbacks');
  }

  await reset();
  await shade.waitFor({ state: 'detached' });
  const pitchNodes = page.locator('.live-pitch-viewport *');
  const baseline = await pitchNodes.count();
  for (let index = 0; index < 50; index++) {
    await reset(); await advance([event('touchdown')]); await splash('touchdown').waitFor();
    await finishTimed(3000);
    await shade.waitFor({ state: 'detached' });
  }
  await reset();
  await shade.waitFor({ state: 'detached' });
  assert.ok(await pitchNodes.count() <= baseline, '50 splashes retain no pitch DOM');
  await reset(); await advance([event('touchdown')]); await splash('touchdown').waitFor();
  await finishShadeEntrance();
  await page.clock.runFor(3000);
  assert.equal(await shade.evaluate(node => node.getAnimations().some(transition => transition.transitionProperty === 'opacity')), true);
  await splash('touchdown').evaluate(node => node.dispatchEvent(new AnimationEvent('animationend', { bubbles: true, animationName: 'match-splash-exit' })));
  await page.locator('.match-splash').waitFor({ state: 'detached' });
  await page.clock.runFor(350); await active(false);
  const facts = JSON.parse(readFileSync(new URL('./fixtures/match-splash-events.json', import.meta.url), 'utf8'));
  const changingWeather = facts.find(fact => fact.code === 'WEATHER_CHANGE');
  const rain = facts.find(fact => fact.code === 'POURING_RAIN');
  const presented = name => page.locator('#announcement-state').getAttribute('data-' + name);
  // The native fixture lists kick-off events in BB2025 roll order, from 2 through 12.
  const eventDice = fact => {
    const total = facts.filter(item => item.kind === 'kickoff').indexOf(fact) + 2;
    const first = Math.floor(total / 2);
    return [first, total - first];
  };
  const rollSync = (fact, dice = eventDice(fact)) => ({ commandNr: 11, reportList: { reports: [
    { reportId: 'kickoffResult', kickoffRoll: dice }] }, matchAnnouncements: { version: 1, events: [fact] } });
  const afterCard = async (rate = 1) => {
    await page.clock.runFor(2300 / rate);
    await page.locator('.match-splash-shade[data-exiting=true]').waitFor({ state: 'attached' });
    await page.clock.runFor(550 / rate);
  };
  const reveal = async (kind, faces, rate = 1) => {
    await page.locator('#announcement-state[data-dice="' + faces + '"]').waitFor({ state: 'attached' });
    await page.clock.runFor(1820 / rate - 1);
    assert.equal(await presented('dice'), faces);
    assert.equal(await splash(kind).count(), 0);
    await page.clock.runFor(1);
    await splash(kind).waitFor();
    assert.equal(await presented('dice'), '');
  };
  for (const fact of facts.filter(fact => fact.teamSpecific)) {
    await reset();
    const next = record(1);
    next.state.actions = [{ id: 'kickoff-choice', label: 'Choose', kind: 'kickoffChoice', actor: fact.team }];
    next.native = [rollSync(fact)];
    await publish({ view: next.state, records: [start, next] });
    await reveal('kickoff', eventDice(fact).join(''));
    assert.equal(await splash('kickoff').locator('.match-splash-team').textContent(), next.state[fact.team + 'TeamName']);
    assert.equal(await page.locator('#required-choice').count(), 0);
    await afterCard();
    await page.locator('#required-choice').waitFor();
  }
  for (const code of ['TIME_OUT', 'BRILLIANT_COACHING', 'DODGY_SNACK', 'PITCH_INVASION', 'GET_THE_REF']) {
    await reset();
    const next = record(1);
    const result = record(2);
    result.state.turn++;
    result.state.homeRerolls++;
    result.state.homeResources = { ...initial.homeResources, bribes: 1 };
    result.state.players = initial.players.map((player, i) => i ? player : { ...player, state: 'Stunned' });
    const fact = facts.find(fact => fact.code === code);
    next.native = [rollSync(fact)];
    result.native = [{ commandNr: 21, reportList: { reports: [{ reportId: 'dodgySnackRoll', roll: 5 }] },
      modelChangeList: { modelChangeArray: [{ modelChangeId: 'fieldModelSetPlayerState',
        modelChangeKey: initial.players[0].id, modelChangeValue: 4 }] } }];
    await publish({ view: next.state, records: [start, next] });
    await reveal('kickoff', eventDice(fact).join(''));
    await publish({ view: result.state, records: [start, next, result] });
    assert.equal(await presented('turn'), String(initial.turn));
    assert.equal(await presented('rerolls'), String(initial.homeRerolls));
    assert.equal(await presented('player'), initial.players[0].state);
    assert.equal(await presented('dice'), '');
    await afterCard();
    await page.locator('#announcement-state[data-dice="5"]').waitFor({ state: 'attached' });
    await page.clock.runFor(1000);
    await page.clock.runFor(16);
    await active(false);
    assert.equal(await presented('turn'), String(result.state.turn));
    assert.equal(await presented('rerolls'), String(result.state.homeRerolls));
    assert.equal(await presented('bribes'), '1');
    assert.equal(await presented('player'), 'Stunned');
  }
  // A fixed event has no dice. A backlog can accelerate native beats only.
  await reset();
  const fixed = record(1);
  fixed.native = [rollSync(facts.find(fact => fact.code === 'CHARGE'), [])];
  const kickoffBacklog = [start, fixed, ...Array.from({ length: 8 }, (_, index) => record(index + 2))];
  await publish({ view: kickoffBacklog.at(-1).state, records: kickoffBacklog });
  await splash('kickoff').waitFor();
  assert.equal(await presented('dice'), '');
  assert.equal(await presented('revision'), '0');
  await afterCard();
  await active(false);
  assert.equal(await presented('revision'), '9');

  // Charge grants a free turn. Only the server's post-touchback fact starts the regular turn.
  await reset();
  const charge = record(1);
  charge.native = [rollSync(facts.find(fact => fact.code === 'CHARGE'))];
  charge.state.turnMode = 'BLITZ';
  charge.state.actions = [{ id: 'end-event', kind: 'kickoffEvent', label: 'End Charge', actor: 'away' }];
  await publish({ view: charge.state, records: [start, charge] });
  await reveal('kickoff', '55');
  await afterCard();
  await page.locator('#required-choice').waitFor();
  assert.equal(await splash('turnStart').count(), 0);
  const touchback = record(2);
  touchback.state.turnMode = 'TOUCHBACK';
  touchback.state.actions = [{ id: 'receive', kind: 'touchback', label: 'Give ball', actor: 'home',
    target: { playerId: initial.players[0].id } }];
  await publish({ view: touchback.state, records: [start, charge, touchback] });
  await page.locator('#announcement-state[data-revision="2"]').waitFor({ state: 'attached' });
  await page.locator('#required-choice').waitFor();
  assert.equal(await splash('turnStart').count(), 0);
  const regular = record(3, [event('turnStart', 'home', 1)]);
  await publish({ view: regular.state, records: [start, charge, touchback, regular] });
  await splash('turnStart').waitFor();
  assert.equal(await page.locator('#required-choice').count(), 0);
  await finishTimed(1500);

  const weatherKickoff = record(1);
  weatherKickoff.state.weather = rain.code;
  weatherKickoff.native = [rollSync(changingWeather),
    { commandNr: 12, reportList: { reports: [{ reportId: 'weather', weatherRoll: [5, 6] }] },
      matchAnnouncements: { version: 1, events: [rain] } },
    { commandNr: 13, matchAnnouncements: { version: 1, events: [event('turnStart', 'away')] } }];
  await reset();
  await publish({ view: weatherKickoff.state, records: [start, weatherKickoff] });
  await reveal('kickoff', '44');
  assert.equal(await splash('kickoff').getByRole('heading').textContent(), 'CHANGING WEATHER');
  assert.equal(await splash('kickoff').locator('.match-splash-weather-condition').count(), 0);
  assert.match(await splash('kickoff').locator('img').getAttribute('src'), /\/match-events\/kickoff-changing-weather\.png$/);
  assert.equal(await presented('weather'), initial.weather);
  await afterCard();
  await reveal('weather', '56');
  assert.match(await splash('weather').locator('img').getAttribute('src'), /weather_rain\.png$/);
  assert.equal(await presented('weather'), initial.weather);
  await afterCard();
  await splash('turnStart').waitFor({ timeout: 1500 });
  await finishTimed(1500);

  await reset();
  await page.getByRole('button', { name: 'Game Menu', exact: true }).click();
  await page.getByRole('tab', { name: 'Game Settings', exact: true }).click();
  const showKickoffs = page.getByRole('checkbox', { name: 'Kick-off events', exact: true });
  await showKickoffs.uncheck();
  await page.keyboard.press('Escape');
  await publish({ view: weatherKickoff.state, records: [start, weatherKickoff] });
  await active(true);
  await page.clock.runFor(1000); // Hidden kickoff adds no barrier.
  assert.equal(await presented('dice'), '4456');
  await page.clock.runFor(1820);
  await splash('weather').waitFor();
  assert.equal(await splash('weather').getByRole('heading').textContent(), rain.headline.toUpperCase());
  await afterCard();
  await splash('turnStart').waitFor();
  await finishTimed(1500);
  await page.getByRole('button', { name: 'Game Menu', exact: true }).click();
  await page.getByRole('tab', { name: 'Game Settings', exact: true }).click();
  await showKickoffs.check();
  await page.keyboard.press('Escape');

  for (const speed of [1, 2, 4]) {
    await reset();
    await page.emulateMedia({ reducedMotion: speed === 2 ? 'reduce' : 'no-preference' });
    const nice = structuredClone(weatherKickoff);
    nice.state.weather = 'NICE';
    nice.state.callerRole = 'spectator';
    nice.state.ball = { x: 13, y: 7 };
    nice.native[1].matchAnnouncements.events = [facts.find(fact => fact.code === 'NICE')];
    nice.native[1].reportList.reports[0].weatherRoll = [3, 4];
    nice.native[2].commandNr = 14;
    nice.native.splice(2, 0, { commandNr: 13, reportList: { reports: [
      { reportId: 'scatterBall', directionArray: ['East', 'East', 'East'], rolls: [5, 5, 5] }] },
      modelChangeList: { modelChangeArray: [{ modelChangeId: 'fieldModelSetBallCoordinate', modelChangeValue: [13, 7] }] } });
    const before = { ...state(0), ball: { x: 10, y: 7 } };
    await publish({ view: before, records: [start], enabled: false });
    await page.locator('#announcement-state[data-ball="10"]').waitFor({ state: 'attached' });
    await publish({ view: nice.state, records: [start, nice], mode: speed === 1 ? 'live' : 'replay', speed });
    await reveal('kickoff', '44', speed);
    await afterCard(speed);
    await reveal('weather', '34', speed);
    assert.equal(await presented('ball'), '10');
    await afterCard(speed);
    for (const x of [11, 12, 13]) {
      await page.clock.runFor(1000 / speed);
      await page.locator('#announcement-state[data-ball="' + x + '"]').waitFor({ state: 'attached' });
      await page.clock.runFor(Math.ceil(250 / speed));
    }
    await splash('turnStart').waitFor();
    await finishTimed(1500, speed);
  }
  for (const fact of [...facts, { ...event('halfTime'), reason: 'Badgers 1 – 1 Giants' },
    { ...event('fullTime'), headline: 'END OF MATCH', code: 'WIN', reason: 'Badgers 1 – 0 Giants — Badgers wins' },
    { ...event('fullTime'), headline: 'MATCH CONCEDED', code: 'CONCEDED', reason: 'Badgers 1 – 0 Giants — Giants wins' }]) {
    await reset();
    const next = record(1, [fact]);
    next.state.callerRole = 'spectator';
    if (fact.kind === 'fullTime') next.state.phase = 'FULL_TIME';
    await publish({ view: next.state, records: [start, next] });
    await splash(fact.kind).waitFor();
    const title = fact.code === 'WEATHER_CHANGE' ? 'CHANGING WEATHER'
      : (fact.headline ?? 'HALF-TIME').toUpperCase();
    assert.equal(await splash(fact.kind).getByRole('heading').textContent(), title);
    if (fact.kind === 'halfTime' || fact.kind === 'fullTime') {
      assert.deepEqual(await splash(fact.kind).locator('.match-splash-score dt').allTextContents(), ['Altdorf Blue Badgers', 'Blackwater Green Giants']);
      assert.deepEqual(await splash(fact.kind).locator('.match-splash-score dd').allTextContents(), [String(next.state.homeScore), String(next.state.awayScore)]);
    }
    await verifyFixedTiming(fact.kind);
  }
  await reset();
  await page.getByRole('button', { name: 'Game Menu', exact: true }).click();
  await page.getByRole('tab', { name: 'Game Settings', exact: true }).click();
  await page.getByRole('checkbox', { name: 'Start of turn', exact: true }).uncheck();
  await page.keyboard.press('Escape');
  await advance([event('turnStart')]); await page.clock.runFor(1000); await active(false);
  assert.equal(await splash('turnStart').count(), 0, 'Hidden kind never blocks play');
  assert.equal(await page.evaluate(() => localStorage.getItem('ffb.match.announcements.hidden')), '["turnStart"]');
  await reset(); await advance([event('touchdown')]); await splash('touchdown').waitFor();
  await page.getByRole('button', { name: 'Game Menu', exact: true }).click();
  await page.getByRole('tab', { name: 'Game Settings', exact: true }).click();
  await page.getByRole('checkbox', { name: 'Touchdowns', exact: true }).uncheck();
  await page.locator('.match-splash-shade[data-exiting=true]').waitFor();
  await page.clock.runFor(550); await active(false);
  await page.getByRole('checkbox', { name: 'Touchdowns', exact: true }).check();
  await page.getByRole('checkbox', { name: 'Start of turn', exact: true }).check();
  await page.keyboard.press('Escape');
  const output = process.env.MATCH_ANNOUNCEMENTS_EVIDENCE_DIR ?? fileURLToPath(new URL('../test-output/match-announcements/', import.meta.url));
  mkdirSync(output, { recursive: true });
  for (const width of [1440, 390]) for (const kind of ['turnover', 'touchdown', 'turnStart']) {
    await page.setViewportSize({ width, height: width === 390 ? 844 : 900 });
    await page.emulateMedia({ reducedMotion: width === 390 ? 'reduce' : 'no-preference' });
    // Start each visual example with a camera fitted to its viewport.
    await page.reload(); await active(false);
    await reset();
    const next = record(1, [event(kind, kind === 'touchdown' ? 'away' : 'home')]);
    next.state.homeTeamName = width === 390 ? 'The Extraordinarily Persistent Altdorf Blue Badgers' : 'Altdorf Blue Badgers';
    await publish({ view: next.state, records: [start, next], colors: width === 390 ? { accent: '#49beae', secondary: '#456bb5' } : undefined });
    await splash(kind).waitFor();
    if (width === 390) assert.equal(await splash(kind).evaluate(node => getComputedStyle(node).animationName), 'none');
    assert.equal(await splash(kind).evaluate(node => node.scrollWidth <= node.clientWidth), true, 'Text fits banner width');
    const bounds = await splash(kind).boundingBox();
    assert.ok(bounds.x >= 0 && bounds.x + bounds.width <= width, 'Banner fits narrow viewport');
    await page.clock.runFor(200);
    // Freeze only the preview capture; timing and reduced-motion behavior were exercised above.
    await page.locator('.match-splash-shade, .match-splash').evaluateAll(nodes => nodes.forEach(node => { node.style.animation = 'none'; }));
    await page.screenshot({ path: `${output}/${kind}-${width}.png`, animations: 'disabled' });
  }
  for (const width of [1440, 390]) for (const reducedMotion of ['reduce', 'no-preference']) {
    await page.setViewportSize({ width, height: width === 390 ? 844 : 900 });
    await page.emulateMedia({ reducedMotion });
    await page.reload(); await active(false);
    for (const mode of ['live', 'replay']) {
      await reset();
      await advance([event('turnStart')], { mode, speed: 2 });
      await splash('turnStart').waitFor();
      await finishTimed(1500, mode === 'live' ? 1 : 2);
      await shade.waitFor({ state: 'detached' });
    }
  }
  await page.setViewportSize({ width: 320, height: 480 }); await reset();
  const lengthy = { ...event('turnover'), reason: 'Teammate Bartholomew the Surprisingly Resilient was knocked down by a thrown player. '.repeat(6).trim() };
  await advance([lengthy]); await splash('turnover').waitFor();
  assert.equal(await splash('turnover').evaluate(node => node.scrollWidth <= node.clientWidth), true);
  assert.ok((await splash('turnover').boundingBox()).y >= 0, 'Tall content starts within the scrollable overlay');
  await finishTimed(3000);
  await page.setViewportSize({ width: 1440, height: 900 });
  for (const split of [false, true]) {
    await reset();
    const baseline = record(0);
    baseline.state.homeRerolls = 1;
    const roll = record(1);
    roll.state.homeRerolls = 1;
    roll.native = [rollSync(facts.find(fact => fact.code === 'BRILLIANT_COACHING'))];
    const result = split ? record(2) : roll;
    result.state.homeRerolls = 2;
    result.native.push({ commandNr: 22, reportList: { reports: [{ reportId: 'dodgySnackRoll', roll: 5 }] } });
    const rerolls = page.locator('.live-resources.home .reroll b');
    await publish({ hosted: true, view: baseline.state, records: [baseline] });
    await rerolls.waitFor({ state: 'attached' });
    await publish({ hosted: true, view: roll.state, records: [baseline, roll] });
    await page.locator('.match-command-bar').waitFor({ state: 'detached' });
    await page.clock.runFor(1820);
    await splash('kickoff').waitFor();
    if (split) await publish({ hosted: true, view: result.state, records: [baseline, roll, result] });
    assert.equal(await rerolls.textContent(), '1');
    await afterCard();
    await page.clock.runFor(500);
    assert.equal(await rerolls.textContent(), '1', 'Follow-up dice precede the scoreboard update');
    await page.clock.runFor(500);
    await rerolls.filter({ hasText: '2' }).waitFor({ state: 'attached' });
  }
  assert.deepEqual(errors, []);
  console.log('PASS match announcements: animation, reading/fade/gap, fixed timing, choices after splashes, score timing, catch-up, replay and recovery');
} finally { await browser.close(); await server.close(); }
