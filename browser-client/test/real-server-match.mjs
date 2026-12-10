// Real Firebase /browser/v2 acceptance. No routes, fixtures, or engine commands
// are substituted. Match-changing positive paths use the production UI.
// Opt-in timing: COACH_ACCEPTANCE_PERFORMANCE=1 writes performance.json and
// measurement.json to COACH_ACCEPTANCE_EVIDENCE. Defaults: 40 PLAY decisions,
// 80 maximum; override with _PERFORMANCE_DECISIONS / _PERFORMANCE_MAX_DECISIONS.
// A bounded measurement never claims full-match acceptance.
import assert from 'node:assert/strict';
import { randomUUID } from 'node:crypto';
import { mkdir, readFile, writeFile } from 'node:fs/promises';
import { dirname, resolve } from 'node:path';
import { chromium } from 'playwright';
import { decodeSetupStateValue } from '../src/setup-protocol.ts';
import { squarePosition } from './projected-pitch-helper.mjs';
import { capturePresentation, captureNativeZoom, captureEdgeSmoke } from './real-server-presentation.mjs';
import { observeGameplayPerformance, summarizeGameplayPerformance } from './gameplay-performance-observer.mjs';
import { retainedRecoveryResults, v2ProcessRecovery } from './v2-process-recovery.mjs';

const origin = 'http://localhost:5000';
const computer = process.env.COACH_ACCEPTANCE_COMPUTER === '1';
const performanceEnabled = process.env.COACH_ACCEPTANCE_PERFORMANCE === '1';
// Retained acceptance identities may run more than once; team names are account-unique.
const acceptanceTeamSuffix = ` ${randomUUID().slice(0, 8)}`;
const performanceTarget = Number(process.env.COACH_ACCEPTANCE_PERFORMANCE_DECISIONS ?? 40);
const performanceLimit = Number(process.env.COACH_ACCEPTANCE_PERFORMANCE_MAX_DECISIONS ?? 80);
if (performanceEnabled && (!Number.isSafeInteger(performanceTarget) || performanceTarget < 1 || performanceTarget > 200
  || !Number.isSafeInteger(performanceLimit) || performanceLimit < performanceTarget || performanceLimit > 400))
  throw Error('Performance decision target must be 1..200 and maximum must be target..400');
const computerOpponent = process.env.COACH_ACCEPTANCE_OPPONENT ?? 'coach-bugman-random';
if (!['coach-bugman-random', 'coach-bogruk-weak'].includes(computerOpponent)) throw Error('Unknown acceptance computer opponent');
const output = resolve(process.env.COACH_ACCEPTANCE_EVIDENCE ?? '../.tools/coach-oriented-match-ui/real-server-evidence');
const resumed = process.env.COACH_ACCEPTANCE_RESUME_FROM ? JSON.parse(await readFile(process.env.COACH_ACCEPTANCE_RESUME_FROM, 'utf8')) : null;
const completedContinuation = resumed?.state?.phase === 'FULL_TIME';
const processRecoveryEnabled = process.env.COACH_ACCEPTANCE_PROCESS_KILL === '1';
if (processRecoveryEnabled && (computer || performanceEnabled)) throw Error('Process recovery requires two-coach full-match acceptance');
const previousRecovery = processRecoveryEnabled && resumed ? retainedRecoveryResults(
  JSON.parse(await readFile(resolve(dirname(process.env.COACH_ACCEPTANCE_RESUME_FROM), 'process-recovery.json'), 'utf8')), resumed.matchId) : [];
if (resumed) {
  assert.match(resumed.matchId ?? '', /^[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}$/);
  assert.ok(resumed.state && Array.isArray(resumed.assertions) && Array.isArray(resumed.checkpoints), 'Continuation requires the prior native-run evidence');
}
const tokens = JSON.parse(await readFile(process.env.COACH_ACCEPTANCE_TOKENS_FILE, 'utf8'));
assert.ok(tokens.home && tokens.away && tokens.spectator, 'Three independent real Firebase custom tokens are required');
await mkdir(output, { recursive: true });
if (previousRecovery.length) await writeFile(resolve(output, 'process-recovery.json'), JSON.stringify(previousRecovery, null, 2));
const proxyServer = process.env.COACH_ACCEPTANCE_PROXY;
if (proxyServer && !/^http:\/\/127\.0\.0\.1:[1-9][0-9]{0,4}$/.test(proxyServer)) throw Error('Acceptance proxy must be an explicit loopback HTTP endpoint');
const browser = await chromium.launch({ channel: process.env.COACH_ACCEPTANCE_BROWSER ?? 'chrome', headless: process.env.COACH_ACCEPTANCE_FOREGROUND !== '1',
  ...(proxyServer ? { proxy: { server: proxyServer, bypass: '<-loopback>' } } : {}) });
const pages = [], contexts = [], assertions = [], checkpoints = [], errors = [];
const invalidProjections = [];
const performanceEvents = [], performanceActions = {};
let performanceDecisions = 0, performanceOutcome = 'failed';
let performanceEventLimit;
let performanceVisualActions = 0;
let matchId, lastState, lastAction, teams = [], retainedSpectatorOnly = false;
const recovery = processRecoveryEnabled ? v2ProcessRecovery({ pages, output, matchId: () => matchId, state, wire, origin, previousResults: previousRecovery }) : null;
const record = (name, details = {}) => { assertions.push({ name, ...details }); console.log(name); };

async function observe(context, role) {
  if (performanceEnabled) await observeGameplayPerformance(context, role, performanceEvents);
  await context.addInitScript(() => {
    const Native = window.WebSocket;
    window.__acceptance = { socket: null, incoming: [], outgoing: [] };
    (window.matchStateObserver ??= new EventTarget()).addEventListener('applied', ({ detail }) => {
      if (detail.message.type === 'setupState' || detail.message.type === 'stagedPlacement')
        window.__acceptance.incoming.push({ ...detail.message, type: 'setupState', state: detail.state });
      else if (detail.message.requestId === null) window.__acceptance.incoming.push(detail.message);
    });
    window.WebSocket = class extends Native {
      constructor(...args) {
        super(...args); window.__acceptance.socket = this;
        this.addEventListener('message', event => {
          const message = JSON.parse(event.data);
          if (message.type === 'setupState' && message.code === 'ACCEPTED' && message.state) return;
          if (message.type !== 'error' || !/AUTHENTICATION/.test(message.code)) window.__acceptance.incoming.push(message);
        });
      }
      send(raw) {
        const message = JSON.parse(raw);
        if (message.type !== 'authenticate' && message.type !== 'computerAuthenticate') window.__acceptance.outgoing.push(message);
        super.send(raw);
      }
    };
  });
  context.on('page', page => {
    page.on('pageerror', error => errors.push(error.message));
    page.on('websocket', socket => socket.on('framereceived', event => {
      const message = JSON.parse(String(event.payload));
      if (message.type !== 'setupState' || !message.state) return;
      try { decodeSetupStateValue(message.state, true); }
      catch (error) { invalidProjections.push({ reason: error.message, state: message.state }); }
    }));
  });
}
async function signIn(page, token) {
  await page.goto(`${origin}/login`);
  await page.evaluate(async token => {
    const { authentication } = await import('/assets/auth-client.js');
    const { signInWithCustomToken } = await import('https://www.gstatic.com/firebasejs/10.12.0/firebase-auth.js');
    await signInWithCustomToken(authentication().auth, token);
  }, typeof token === 'string' ? token : token.token);
  await page.goto(`${origin}/teambuilder`);
  await page.getByRole('status').filter({ hasText: /^Connected$/ }).waitFor();
}
async function state(page) {
  return page.evaluate(() => window.__acceptance.incoming.filter(message => message.type === 'setupState' && message.state).at(-1)?.state ?? null);
}
function canonical(view) {
  // Actor-only read-only forecasts differ by recipient, just like threats.
  const { callerRole, clock, actions, prompt, threats, blockPreview, movementForecast, playerActionMenu, savedFormations, ...fields } = view;
  if (fields.saveResume) {
    const { proposalId, ...status } = fields.saveResume;
    fields.saveResume = status;
  }
  if (fields.reaction) {
    // Each recipient gets its own clock sample; the shared deadline and choice
    // remain authoritative and must still converge.
    const { serverNow, id, ...reaction } = fields.reaction;
    fields.reaction = reaction;
  }
  return fields;
}
async function converge(revision) {
  const recovered = new Set();
  const deadline = Date.now() + 30_000;
  let states;
  let recipients;
  while (Date.now() < deadline) {
    recipients = await Promise.all(pages.map(page => page.evaluate(() => {
      const messages = window.__acceptance.incoming;
      const index = messages.findLastIndex(message => message.type === 'setupState' && message.state);
      const failure = messages.slice(index + 1).findLast(message => message.type === 'error');
      return { view: index < 0 ? null : messages[index].state, code: failure?.code,
        disconnected: window.__acceptance.socket?.readyState === WebSocket.CLOSED };
    })));
    let refreshed = false;
    for (const [index, recipient] of recipients.entries()) {
      const unavailable = recipient.code === 'VIEW_UNAVAILABLE';
      const stale = !recipient.view || recipient.view.revision < revision;
      if (!unavailable && !(stale && recipient.disconnected)) continue;
      const code = unavailable ? recipient.code : 'DISCONNECTED';
      if (recovered.has(index)) throw Error(`Recipient ${index} remains ${code} while converging revision ${revision}`);
      recovered.add(index);
      // A publication failure removes the server subscription while leaving the
      // socket connected. Reload explicitly authenticates and loads the same
      // match; it never repeats a retained mutation.
      await pages[index].reload();
      record('Explicitly reloaded an unavailable match recipient', {
        role: recipient.view?.callerRole ?? `recipient-${index}`, code,
        revision: recipient.view?.revision ?? null, expectedRevision: revision
      });
      refreshed = true;
    }
    if (refreshed) continue;
    states = recipients.map(recipient => recipient.view);
    if (states.every(view => view && view.revision >= revision && view.revision === states[0].revision)) break;
    await pages[0].waitForTimeout(20);
  }
  assert.ok(states?.every(view => view && view.revision >= revision && view.revision === states[0].revision),
    `Recipients did not converge at revision ${revision}: ${JSON.stringify(recipients?.map((recipient, index) => ({
      index, revision: recipient.view?.revision ?? null, code: recipient.code ?? null, disconnected: recipient.disconnected
    })))}`);
  for (const view of states) {
    assert.ok(view.revision >= revision); assert.equal(view.revision, states[0].revision);
    if (!computer) assert.equal(view.revision, revision);
    if (view.callerRole !== view.actor) {
      assert.deepEqual(view.actions, []);
      assert.equal(view.prompt, null);
    }
    assert.deepEqual(canonical(view), canonical(states[0]));
  }
  assert.deepEqual(states.map(view => view.callerRole), completedContinuation || (processRecoveryEnabled && pages.length === 2) ? (computer ? ['home'] : ['home', 'away'])
    : computer ? retainedSpectatorOnly ? ['home', 'spectator'] : ['home', 'spectator', 'spectator'] : ['home', 'away', 'spectator']);
  lastState = states.find(view => view.callerRole === view.actor) ?? states[0];
  return lastState;
}
async function advanced(before, intent) {
  if (recovery?.pending) {
    // The terminal result write is deliberately blocked; the process dies before acknowledgement.
    const action = intent().catch(() => {});
    await recovery.finishPending(); await action;
    return converge((await state(pages[0])).revision);
  }
  const starts = await Promise.all(pages.map(page => page.evaluate(() => ({
    incoming: window.__acceptance.incoming.length, outgoing: window.__acceptance.outgoing.length
  }))));
  await intent();
  const deadline = Date.now() + 30_000;
  while (Date.now() < deadline) {
    const outcomes = await Promise.all(pages.map((page, index) => page.evaluate(({ start, revision }) => {
      const requests = window.__acceptance.outgoing.slice(start.outgoing)
        .filter(request => request.type === 'setup' && request.operation !== 'load');
      const messages = window.__acceptance.incoming.slice(start.incoming);
      const failed = messages.find(message => message.code && message.code !== 'ACCEPTED'
        && requests.some(request => request.requestId === message.requestId));
      if (failed) {
        const request = requests.find(request => request.requestId === failed.requestId);
        return { failure: { code: failed.code, requestId: failed.requestId, operation: request.operation } };
      }
      return { advanced: messages.some(message => message.state?.revision > revision) };
    }, { start: starts[index], revision: before.revision })));
    const failure = outcomes.find(outcome => outcome.failure)?.failure;
    if (failure) throw Error(`Setup ${failure.operation} failed at revision ${before.revision}: ${failure.code} (request ${failure.requestId})`);
    if (outcomes[0].advanced) return converge((await state(pages[0])).revision);
    await pages[0].waitForTimeout(20);
  }
  throw Error(`No authoritative revision after setup intent at revision ${before.revision}`);
}
async function wire(page, fields) {
  const request = { ...fields, version: 2, requestId: fields.requestId ?? randomUUID() };
  return page.evaluate(request => new Promise((done, reject) => {
    const socket = window.__acceptance.socket;
    const timer = setTimeout(() => { socket.removeEventListener('message', receive); reject(Error('Real wire response timed out')); }, 15000);
    const receive = event => { const response = JSON.parse(event.data); if (response.requestId === request.requestId) {
      clearTimeout(timer); socket.removeEventListener('message', receive); done(response);
    } };
    socket.addEventListener('message', receive); socket.send(JSON.stringify(request));
  }), request);
}
async function buildTeam(page, roster) {
  await page.goto(`${origin}/teambuilder`);
  await page.getByRole('status').filter({ hasText: /^Connected$/ }).waitFor();
  await page.getByLabel('Team', { exact: true }).selectOption(roster);
  await page.getByLabel('Team name', { exact: true }).fill((roster === 'human' ? 'Acceptance Ironbank Rovers' : 'Acceptance Cinderclaw Crew') + acceptanceTeamSuffix);
  const catalog = await page.evaluate(roster => window.__acceptance.incoming.filter(message => message.type === 'catalog' && message.rosterId === roster).at(-1), roster);
  const positions = roster === 'human'
    ? ['ogre', 'blitzer', 'blitzer', 'catcher', 'thrower', 'halfling', ...Array(5).fill('lineman')]
    : ['troll', 'orc-blitzer', 'orc-blitzer', 'big-un-blocker', 'orc-thrower', 'goblin-lineman', ...Array(5).fill('orc-lineman')];
  for (const id of positions) await page.getByRole('button', { name: `Add ${catalog.positions.find(position => position.id === id).name}`, exact: true }).click();
  for (const [id, count] of [['rerolls', 3], ['apothecary', 1]]) for (let index = 0; index < count; index++)
    await page.getByRole('button', { name: `Add ${catalog.resources.find(resource => resource.id === id).name}`, exact: true }).click();
  await page.getByRole('button', { name: 'Validate Roster', exact: true }).click();
  await page.getByRole('status').filter({ hasText: 'Roster validated. Save to keep these changes.' }).waitFor();
  await page.getByRole('button', { name: 'Save team', exact: true }).click();
  await page.getByRole('button', { name: 'Save changes', exact: true }).waitFor();
  const document = await page.evaluate(() => window.__acceptance.incoming.filter(message => message.type === 'savedTeam' && message.document).at(-1).document);
  assert.equal(document.draft.rosterId, roster); assert.equal(document.draft.players.length, 11);
  assert.equal(new Set(document.draft.players.map(player => player.positionId)).size, 6);
  await page.goto(`${origin}/play`);
  await page.getByRole('combobox', { name: /^Saved team/ }).selectOption(document.teamId);
  return document;
}
async function arrange(view) {
  const page = pages[view.actor === 'home' ? 0 : 1], role = view.actor;
  if (!await page.getByRole('region', { name: 'Setup placement', exact: true }).isVisible())
    await page.getByRole('button', { name: 'Debug', exact: true }).click();
  for (const player of view.players.filter(player => player.role === role && player.x !== null)) {
    await page.getByLabel('Setup player', { exact: true }).selectOption(player.id);
    view = await advanced(view, () => page.getByRole('button', { name: 'Return selected player to reserve', exact: true }).click());
  }
  const available = view.players.filter(player => player.role === role && ['pitch', 'reserve'].includes(player.offPitch)).slice(0, 11);
  for (let index = 0; index < available.length; index++) {
    await page.getByLabel('Setup player', { exact: true }).selectOption(available[index].id);
    const x = index < 3 ? 12 : 10, y = index < 3 ? 6 + index : 1 + index;
    await page.getByLabel('Setup X', { exact: true }).fill(String(role === 'home' ? x : 25 - x));
    await page.getByLabel('Setup Y', { exact: true }).fill(String(y));
    view = await advanced(view, () => page.getByRole('button', { name: 'Place on empty own-half square', exact: true }).click());
  }
  return advanced(view, () => page.getByRole('button', { name: 'Confirmed!', exact: true }).click());
}
const distance = (a, b) => Math.max(Math.abs(a.x - b.x), Math.abs(a.y - b.y));
const attempts = new Set();
const blockAttempts = new Set();
function selectAction(view) {
  if (view.phase === 'READY_FOR_KICKOFF') return view.actions.find(action => action.id.endsWith(view.actor === 'home' ? 'kick-17-7' : 'kick-8-7')) ?? view.actions[0];
  for (const suffix of [':decline-event', ':end-event', ':reroll:team', ':skill:true']) {
    const offered = view.actions.find(action => action.id.endsWith(suffix)); if (offered) return offered;
  }
  if (view.actions.some(action => action.kind === 'blockDie'))
    return view.actions.find(action => action.kind === 'blockDie' && /Defender Down|Defender Stumbles|Push/i.test(action.label))
      ?? view.actions.find(action => action.kind === 'blockDie');
  if (performanceEnabled) {
    const block = view.actions.find(action => action.kind === 'block');
    if (block) return block;
  }
  const blockKey = `${view.half}:${view.actor}`;
  if (!view.activePlayerId && !blockAttempts.has(blockKey)) {
    const blocker = view.actions.find(action => action.kind === 'selectBlock'
      && /blitzer/i.test(view.players.find(player => player.id === action.sourcePlayerId)?.position ?? ''));
    if (blocker) { blockAttempts.add(blockKey); return blocker; }
  }
  if (view.actions.some(action => action.kind === 'endTurn') && view.ball) {
    const carrier = view.players.find(player => player.x === view.ball.x && player.y === view.ball.y);
    if (!carrier || carrier.role === view.actor) {
      const selecting = view.actions.filter(action => action.kind === 'select').map(action => ({ action, player: view.players.find(player => action.id.endsWith(player.id)) })).filter(item => item.player?.x !== null && item.player);
      selecting.sort((a, b) => distance(a.player, view.ball) - distance(b.player, view.ball));
      const active = view.players.find(player => player.id === view.activePlayerId);
      const key = `${view.half}:${view.drive}:${view.homeTurn}:${view.awayTurn}:${view.actor}`;
      if (!active && selecting.length && !attempts.has(key)) { attempts.add(key); return selecting[0].action; }
      if (active) {
        const target = carrier?.id === active.id ? { x: view.actor === 'home' ? 25 : 0, y: active.y } : view.ball;
        const occupied = new Set(view.players.filter(player => player.id !== active.id && player.x !== null).map(player => `${player.x},${player.y}`));
        const distances = new Map([[`${target.x},${target.y}`, 0]]), queue = [target];
        for (let index = 0; index < queue.length; index++) {
          const at = queue[index], depth = distances.get(`${at.x},${at.y}`);
          for (let dx = -1; dx <= 1; dx++) for (let dy = -1; dy <= 1; dy++) {
            const x = at.x + dx, y = at.y + dy, coordinate = `${x},${y}`;
            if (x >= 0 && x < 26 && y >= 0 && y < 15 && !occupied.has(coordinate) && !distances.has(coordinate)) { distances.set(coordinate, depth + 1); queue.push({ x, y }); }
          }
        }
        const pathDistance = player => distances.get(`${player.x},${player.y}`) ?? 1000;
        const moves = view.actions.filter(action => action.kind === 'move' && !/rush/i.test(action.label)).map(action => {
          const match = /move-(\d+)-(\d+)$/.exec(action.id); return match && { action, x: +match[1], y: +match[2] };
        }).filter(move => move && pathDistance(move) < pathDistance(active));
        moves.sort((a, b) => (/dodge/i.test(a.action.label) ? 10 : 0) - (/dodge/i.test(b.action.label) ? 10 : 0) + pathDistance(a) - pathDistance(b));
        if (moves.length) return moves[0].action;
      }
    }
  }
  return view.actions.find(action => action.kind === 'endAction') ?? view.actions.find(action => action.kind === 'endTurn')
    ?? view.actions.find(action => action.kind === 'reroll' && /^Do not/i.test(action.label)) ?? view.actions[0];
}
async function routeUI(view, action) {
  lastAction = action;
  const page = pages[action.actor === 'home' ? 0 : 1];
  let target = action.target;
  await page.locator('.live-pitch-viewport[aria-label="Pitch action preview"]').waitFor();
  const player = view.players.find(player => player.id === action.sourcePlayerId);
  const propose = async () => {
    await setDebug(page, false);
    await squarePosition(page, player.x, player.y);
    await page.locator(`.live-marker[data-player-id="${player.id}"]`).press('Enter');
    await page.getByRole('button', { name: 'Move', exact: true }).click();
    if (performanceEnabled && distance(player, target) <= 1) {
      await page.waitForFunction(expected => window.__acceptance.incoming.some(message => message.type === 'movementRange'
        && message.range?.revision === expected.revision && message.range?.playerId === expected.playerId),
      { revision: view.revision, playerId: player.id });
      const normal = await page.evaluate(expected => window.__acceptance.incoming.filter(message => message.type === 'movementRange'
        && message.range?.revision === expected.revision && message.range?.playerId === expected.playerId).at(-1).range.normal,
      { revision: view.revision, playerId: player.id });
      const occupied = new Set(view.players.filter(item => item.x !== null).map(item => `${item.x},${item.y}`));
      const goal = view.ball && !view.players.some(item => item.id === player.id && item.x === view.ball.x && item.y === view.ball.y)
        ? view.ball : { x: action.actor === 'home' ? 25 : 0, y: player.y };
      const choices = normal.filter(point => distance(player, point) >= 2 && distance(player, point) <= 3 && !occupied.has(`${point.x},${point.y}`));
      choices.sort((a, b) => distance(a, goal) - distance(b, goal));
      target = choices[0] ?? target;
    }
    const position = await squarePosition(page, target.x, target.y);
    await page.locator('.live-pitch-scene').click({ position });
    await page.waitForFunction(expected => {
      const route = window.__acceptance.incoming.filter(message => message.type === 'movementPreview').at(-1)?.plan?.route;
      return route?.revision === expected.revision && route.steps.at(-1)?.x === expected.x && route.steps.at(-1)?.y === expected.y;
    }, { revision: view.revision, x: target.x, y: target.y });
    await page.waitForFunction(() => [...document.querySelectorAll('button')].some(button => button.textContent.trim() === 'Confirmed!' && !button.disabled));
  };
  await propose();
  assert.equal((await state(page)).revision, view.revision, 'Server route preview is read-only');
  await page.reload(); await page.getByLabel('Live match pitch').waitFor();
  await converge(view.revision);
  assert.equal(await page.getByRole('button', { name: 'Confirmed!', exact: true }).isEnabled(), false, 'Reconnect discards an uncommitted route instead of sending it');
  await propose();
  const sampledRoute = performanceEnabled ? await page.evaluate(revision => window.__acceptance.incoming
    .filter(message => message.type === 'movementPreview' && message.plan?.route?.revision === revision).at(-1)?.plan?.route
      ?? window.__acceptance.incoming.filter(message => message.type === 'routePreview' && message.route?.revision === revision).at(-1)?.route,
  view.revision) : null;
  view = await advanced(view, () => page.getByRole('button', { name: 'Confirmed!', exact: true }).click());
  if (performanceEnabled && sampledRoute?.steps.length > 1) {
    // Retain the real synthetic-team route as a regression seed, separately from
    // allowlisted timing traces. Observe the UI's existing fetch; never add one.
    await page.waitForFunction(revision => window.__acceptance.incoming.some(message => message.type === 'matchTranscript'
      && message.page?.records.some(record => record.revision === revision)), view.revision, { timeout: 5000 }).catch(() => {});
    const records = await page.evaluate(revision => window.__acceptance.incoming.filter(message => message.type === 'matchTranscript')
      .flatMap(message => message.page?.records ?? []).filter(record => record.revision === revision), view.revision);
    const at = view.players.find(item => item.id === sampledRoute.playerId), destination = sampledRoute.steps.at(-1);
    await writeFile(resolve(output, 'native-route-sample.json'), JSON.stringify({ protocol: '/browser/v2', syntheticTeams: true,
      successful: at?.x === destination.x && at?.y === destination.y, transcriptAvailable: records.length > 0,
      route: sampledRoute, revision: view.revision, records }, null, 2));
  }
  record('Real server-bound route preview, reconnect discards the proposal and confirmed native route');
  return view;
}
async function setDebug(page, open) {
  const toggle = page.getByRole('button', { name: 'Debug', exact: true });
  if ((await toggle.getAttribute('aria-expanded') === 'true') !== open) await toggle.click();
}
async function actionUI(view, action) {
  assert.ok(action, `No reachable offered action at ${view.phase}/${view.turnMode}`);
  lastAction = action;
  const page = pages[action.actor === 'home' ? 0 : 1];
  await page.locator('.live-pitch-viewport[aria-label="Pitch action preview"]').waitFor();
  const dialog = page.getByRole('dialog', { name: 'Match decision', exact: true });
  const direct = page.getByRole('button', { name: action.label, exact: true });
  if (await page.getByLabel('Kickoff player choice', { exact: true }).count()) {
    const label = action.id.endsWith(':event-confirm') ? 'Confirm selection' : action.label;
    return advanced(view, () => page.getByRole('button', { name: label, exact: true }).click());
  }
  if (await dialog.count()) {
    let label = action.label;
    if (action.kind === 'followUp') label = /^Do not/i.test(label) ? 'No' : 'Yes';
    return advanced(view, () => dialog.getByRole('button', { name: label, exact: true }).click());
  }
  if (['blockDie', 'reroll', 'skill'].includes(action.kind) && await direct.count()) return advanced(view, () => direct.click());
  if (action.kind === 'kickoffChoice' && await direct.count()) return advanced(view, () => direct.click());
  if (action.kind === 'push') {
    // Push arrows expose the authoritative label; the text companion also remains usable.
    if (await direct.count()) return advanced(view, () => direct.click());
  }
  const kickoffPlayerId = view.turnMode === 'TOUCHBACK' && action.kind === 'touchback' && action.target && 'playerId' in action.target
    ? action.target.playerId : view.turnMode === 'HIGH_KICK' && action.kind === 'kickoffMove' ? action.sourcePlayerId : null;
  if (kickoffPlayerId) {
    // These kickoff decisions use a local pitch selection before confirmation;
    // pinning the server action in Debug does not select its recipient.
    await setDebug(page, false);
    const player = view.players.find(player => player.id === kickoffPlayerId);
    assert.ok(player && player.x !== null && player.y !== null, 'Kickoff recipient must be on the pitch');
    await squarePosition(page, player.x, player.y);
    await page.locator(`.live-marker[data-player-id="${player.id}"]`).press('Enter');
    assert.match(await page.getByRole('status', { name: 'Current game step', exact: true }).textContent(), /Selected 1 of 1/);
    assert.equal((await state(page)).revision, view.revision, 'Kickoff player selection is read-only until confirmed');
  } else if (action.kind === 'endTurn') {
    await page.getByRole('button', { name: 'End Turn', exact: true }).click();
  } else if (action.kind === 'move' && action.target && 'x' in action.target) {
    const player = view.players.find(player => player.id === action.sourcePlayerId);
    await squarePosition(page, player.x, player.y);
    await page.locator(`.live-marker[data-player-id="${player.id}"]`).press('Enter');
    const position = await squarePosition(page, action.target.x, action.target.y);
    await page.locator('.live-pitch-scene').click({ position });
  } else {
    await setDebug(page, true);
    await page.getByLabel('Server action', { exact: true }).selectOption(action.id);
    await page.getByRole('button', { name: 'Close debug panel', exact: true }).click();
  }
  await page.waitForFunction(() => [...document.querySelectorAll('button')].some(button => button.textContent.trim() === 'Confirmed!' && !button.disabled));
  return advanced(view, () => page.getByRole('button', { name: 'Confirmed!', exact: true }).press('Enter'));
}
async function negative(view) {
  const offered = view.actions[0]; if (!offered) return;
  const fields = { type: 'setup', operation: 'action', matchId, expectedRevision: view.revision, actionId: offered.id };
  const wrong = pages[offered.actor === 'home' ? 1 : 0];
  assert.equal((await wire(wrong, fields)).code, 'WRONG_ACTOR');
  assert.ok(['FORBIDDEN', 'WRONG_ACTOR', 'NOT_PARTICIPANT', 'NOT_FOUND'].includes((await wire(pages[2], fields)).code));
  assert.ok(['STALE_REVISION', 'ACTION_NOT_AVAILABLE'].includes((await wire(pages[offered.actor === 'home' ? 0 : 1], { ...fields, expectedRevision: Math.max(0, view.revision - 1), actionId: 'fabricated-action' })).code));
  assert.equal((await state(pages[0])).revision, view.revision);
  record('Wrong-coach, spectator and stale/fabricated requests rejected without mutation', { revision: view.revision });
}
async function pauseResume(view) {
  const menu = async (page, name) => { await page.getByRole('button', { name: /^Game Menu/ }).click(); await page.getByRole('button', { name, exact: true }).click(); await page.getByRole('button', { name: 'Close Game Menu', exact: true }).click(); };
  const saved = async (intent, status) => {
    await intent();
    // Save proposals are durable metadata and need not advance the native game revision.
    await Promise.all(pages.map(page => page.waitForFunction(status =>
      window.__acceptance.incoming.filter(message => message.type === 'setupState' && message.state).at(-1)?.state.saveResume?.status === status, status)));
    return converge((await state(pages[0])).revision);
  };
  view = await saved(() => menu(pages[0], 'Request Match Pause'), computer ? 'SUSPENDED' : 'SAVE_PENDING');
  if (!computer) view = await saved(() => menu(pages[1], 'Accept pause'), 'SUSPENDED');
  assert.equal(view.saveResume.status, 'SUSPENDED');
  await pages[1].reload(); await pages[1].getByLabel('Live match pitch').waitFor();
  await converge(view.revision);
  if (process.env.COACH_ACCEPTANCE_PRESENTATION === '1') {
    await capturePresentation(pages, resolve(output, 'presentation'));
    await captureNativeZoom({ origin, matchId, token: tokens.home, output: resolve(output, 'native-zoom') });
    await captureEdgeSmoke({ origin, matchId, token: tokens.home, output: resolve(output, 'edge') });
    await pages[0].unroute('**/assets/game/teams/**');
    await pages[0].emulateMedia({ reducedMotion: 'no-preference' });
    await Promise.all(pages.map(async page => { await page.setViewportSize({ width: 1920, height: 1080 }); await page.reload(); await page.getByLabel('Live match pitch').waitFor(); }));
    await converge(view.revision);
    record('Foreground viewport, camera, unavailable-art and native browser zoom acceptance');
  }
  view = await saved(() => menu(pages[0], 'Request resume'), computer ? 'ACTIVE' : 'RESUME_PENDING');
  if (!computer) view = await saved(() => menu(pages[1], 'Accept resume'), 'ACTIVE');
  assert.equal(view.saveResume.status, 'ACTIVE'); record('Save, agree, reconnect suspended snapshot and agree resume'); return view;
}

try {
  for (const role of ['home', 'away', 'spectator']) {
    const context = await browser.newContext({ viewport: { width: 1920, height: 1080 } }); contexts.push(context); await observe(context, role);
    const page = await context.newPage(); pages.push(page); await signIn(page, tokens[role]);
  }
  if (resumed) {
    matchId = resumed.matchId; teams = resumed.teams ?? [];
    assertions.push(...resumed.assertions); checkpoints.push(...resumed.checkpoints);
    record('Continued retained native match through authenticated production UI', { matchId, priorRevision: resumed.state.revision });
    await pages[0].goto(`${origin}/play/match?matchId=${matchId}`);
  } else {
  teams = computer ? [await buildTeam(pages[0], 'human'), await buildTeam(pages[0], 'orc')]
    : await Promise.all([buildTeam(pages[0], 'human'), buildTeam(pages[1], 'orc')]);
  record('Real DEV Firebase authentication and server-validated Human/Orc teams built through the UI');
  if (computer) {
    await pages[0].getByRole('button', { name: 'AI Opponent', exact: true }).click();
    await pages[0].getByRole('button', { name: computerOpponent === 'coach-bogruk-weak' ? 'Bogruk the Almost Clever' : 'Gobbo “Wot Now?” Snotpick', exact: true }).click();
    await pages[0].getByRole('combobox', { name: /^Your saved team/ }).selectOption(teams[0].teamId);
    await pages[0].getByRole('combobox', { name: /^Roster for / }).selectOption(teams[1].teamId);
    await pages[0].getByRole('button', { name: 'Create computer game', exact: true }).click();
    await pages[0].getByRole('button', { name: 'Start game', exact: true }).waitFor();
  } else {
    await pages[0].getByRole('button', { name: 'Create game', exact: true }).click();
    await pages[0].getByLabel('Invitation code', { exact: true }).waitFor();
    await pages[0].waitForFunction(() => document.querySelector('input[autocomplete="off"]')?.value.length === 22);
    const invitation = await pages[0].getByLabel('Invitation code', { exact: true }).inputValue();
    await pages[1].getByLabel('Invitation code', { exact: true }).fill(invitation);
    await pages[1].getByRole('button', { name: 'Join game', exact: true }).click();
  }
  matchId = await pages[0].getByLabel('Match ID', { exact: true }).inputValue();
  await pages[0].getByRole('button', { name: 'Start game', exact: true }).waitFor();
  await pages[0].getByRole('button', { name: 'Start game', exact: true }).click();
  await pages[0].waitForURL(/\/play\/match/);
  }
  if (!completedContinuation || !computer) await pages[1].goto(`${origin}/play/match?matchId=${matchId}${computer ? '&watch=1' : ''}`);
  if (completedContinuation) {
    // Existing spectators received the terminal change in the original run.
    // A fresh spectator connection has public history, but no live-watch grant.
    for (const spectator of pages.slice(computer ? 1 : 2)) {
      assert.equal((await wire(spectator, { type: 'watch', spectatorChanges: true, matchId })).code, 'NOT_FOUND');
      assert.equal((await wire(spectator, { type: 'matchTranscript', matchId, from: 0, limit: 1 })).code, 'ACCEPTED');
      await spectator.close();
    }
    record('Completed match retains public transcript access and rejects new live spectators');
    pages.splice(computer ? 1 : 2);
  } else await pages[2].goto(`${origin}/play/match?matchId=${matchId}&watch=1`);
  await Promise.all(pages.map(page => page.getByLabel('Live match pitch').waitFor()));
  let view = await converge(resumed?.state.revision ?? 0);
  if (computer) {
    assert.equal(view.awayTeamName, computerOpponent === 'coach-bogruk-weak' ? "Bogruk's Almost Best" : "Bugman's Best");
    assert.ok((await Promise.all(pages.map(state))).every(snapshot => !Object.hasOwn(snapshot, 'computer')));
    record('Selected computer identity is visible and private policy state is absent from coach and spectator views');
  }
  record(completedContinuation ? 'Both coaches reload the same retained native full-time snapshot'
    : resumed ? 'Participants reload the retained native match snapshot'
    : computer ? 'Human coach and independent spectators subscribe to the native computer match'
    : 'Two independent coaches and spectator converge on the real native prematch snapshot', { matchId });
  if (!completedContinuation && !assertions.some(item => item.name === 'Durable escaped chat delivered to both coaches and spectator')) {
  const chatText = `Acceptance ${randomUUID().slice(0, 8)}: good luck <escaped>`;
  await pages[0].getByRole('button', { name: 'Click chat or press Enter to write', exact: true }).click();
  await pages[0].getByLabel('Message the match', { exact: true }).fill(chatText);
  await pages[0].getByRole('button', { name: 'Send', exact: true }).click();
  await Promise.all(pages.map(page => page.getByRole('log', { name: 'Match chat messages' }).getByText(chatText, { exact: true }).waitFor()));
  record('Durable escaped chat delivered to both coaches and spectator');
  }
  if (computer && !completedContinuation) {
    const [extraSpectator] = pages.splice(1, 1);
    await extraSpectator.close(); retainedSpectatorOnly = true;
    record('Human coach and independent spectator retained for continued native play');
  }
  let continuity = assertions.some(item => item.name.startsWith('Save, agree')), permission = assertions.some(item => item.name.startsWith('Wrong-coach')),
    route = assertions.some(item => item.name.startsWith('Real server-bound route')), decisionReconnect = assertions.some(item => item.name.startsWith('Reconnect preserved'));
  for (let index = 0; index < 1500 && view.phase !== 'FULL_TIME'; index++) {
    await recovery?.inspect(view);
    const before = view;
    if (index % 30 === 0) console.log(JSON.stringify({ decisions: index, revision: view.revision, phase: view.phase, half: view.half, turns: [view.homeTurn, view.awayTurn], score: [view.homeScore, view.awayScore] }));
    if (computer && (view.prompt?.actor ?? view.actor) === 'away') {
      let updates = 0;
      while (view.phase !== 'FULL_TIME' && (view.prompt?.actor ?? view.actor) === 'away') {
        assert.ok(++updates <= 256, 'Computer control returns within its action budget plus setup and prompt resolution');
        await pages[0].waitForFunction(revision => {
          const latest = window.__acceptance.incoming.filter(message => message.type === 'setupState' && message.state).at(-1)?.state;
          return latest?.revision > revision
            || [...document.querySelectorAll('[role="alert"]')].some(element => /INVALID RESPONSE/.test(element.textContent));
        }, view.revision, { timeout: 60000 });
        if (invalidProjections.length) throw Error(`Invalid live projection: ${invalidProjections[0].reason}`);
        const latest = await state(pages[0]);
        assert.ok(latest.revision > view.revision, 'Computer publishes a valid advancing snapshot');
        view = latest;
      }
      view = await converge(view.revision);
    } else if (view.prompt) {
      const page = pages[view.prompt.actor === 'home' ? 0 : 1];
      if (!decisionReconnect) {
        await page.reload(); await page.getByLabel('Live match pitch').waitFor();
        await converge(view.revision);
        await page.getByRole('dialog', { name: 'Match decision', exact: true }).waitFor();
        record('Reconnect preserved the native pending decision and its actor'); decisionReconnect = true;
      }
      const option = view.prompt.kind === 'coin' ? 'Heads' : 'Receive';
      view = await advanced(view, () => page.getByRole('dialog', { name: 'Match decision' }).getByRole('button', { name: option, exact: true }).click());
    } else if (view.phase === 'SETUP') view = await arrange(view);
    else {
      if (!permission && !computer) { await negative(view); permission = true; }
      if (view.phase === 'PLAY' && !continuity && view.actions.some(action => action.kind === 'endTurn')) { view = await pauseResume(view); continuity = true; }
      const action = selectAction(view);
      await recovery?.beforeAction(view, action);
      if (performanceEnabled && view.phase === 'PLAY' && action) {
        performanceDecisions++;
        performanceActions[action.kind] = (performanceActions[action.kind] ?? 0) + 1;
      }
      if (!route && action?.kind === 'move' && action.target && 'x' in action.target) {
        view = await routeUI(view, action); route = true;
      } else view = await actionUI(view, action);
    }
    if (before.half !== view.half || before.homeScore !== view.homeScore || before.awayScore !== view.awayScore || view.phase === 'FULL_TIME') {
      checkpoints.push({ revision: view.revision, half: view.half, drive: view.drive, phase: view.phase, score: [view.homeScore, view.awayScore] });
      await Promise.all(pages.map((page, index) => page.screenshot({ path: resolve(output, `transition-${view.revision}-${computer && index > 0 ? 'spectator' : ['home','away','spectator'][index]}.png`) })));
    }
    if (performanceEnabled && (performanceDecisions >= performanceLimit || performanceDecisions >= performanceTarget
      && performanceActions.move && performanceActions.block)) break;
  }
  if (performanceEnabled) {
    // Allow the final accepted revision to become visible before closing pages.
    await pages[0].waitForTimeout(1500);
    await Promise.all(pages.map(page => page.evaluate(() => window.__gameplayPerformanceStop?.())));
    performanceEventLimit = performanceEvents.length;
    const measuredRevision = view.revision;
    const visibleDecision = async () => (await Promise.all(pages.map(page =>
      page.locator('.live-dice-overlay:visible, dialog[aria-label="Match decision"]:visible').count()))).some(Boolean);
    // A bounded visual continuation is excluded from all performance samples.
    // Prefer another real block so its native dice/choice can be inspected.
    while (performanceVisualActions < 8 && view.phase === 'PLAY' && !view.prompt && !await visibleDecision()) {
      const block = view.actions.find(action => action.kind === 'block');
      const stop = view.activePlayerId ? view.actions.find(action => action.kind === 'endAction') : null;
      const blocker = view.actions.find(action => action.kind === 'selectBlock' && view.players.some(enemy => {
        const player = view.players.find(item => item.id === action.sourcePlayerId);
        return player && enemy.role !== player.role && player.x !== null && enemy.x !== null
          && /standing/i.test(enemy.state) && distance(player, enemy) <= 1;
      }));
      const action = block ?? stop ?? blocker ?? view.actions.find(action => action.kind === 'endTurn') ?? selectAction(view);
      if (!action) break;
      view = await actionUI(view, action); performanceVisualActions++;
      await Promise.any(pages.map(page => page.locator('.live-dice-overlay:visible, dialog[aria-label="Match decision"]:visible')
        .first().waitFor({ timeout: 1200 }))).catch(() => {});
    }
    // Reconnect acceptance and screenshots occur outside the timing window.
    await pages[0].reload(); await pages[0].getByLabel('Live match pitch').waitFor();
    view = await converge(view.revision);
    await pages[0].waitForFunction(() => document.querySelector('.hosted-match')?.dataset.playbackActive === 'false');
    await pages[0].evaluate(() => window.__gameplayPerformanceStop?.());
    record('Native reconnect after measurement preserved the authoritative revision and participant convergence', {
      revision: view.revision, measuredRevision, visualActionsOutsideMeasurement: performanceVisualActions });
    assert.deepEqual(errors, [], 'No browser runtime exceptions during measurement');
    assert.equal(invalidProjections.length, 0, 'Measured live projections satisfy the browser contract');
    performanceOutcome = view.phase === 'FULL_TIME' ? 'full-time-during-measurement'
      : performanceDecisions >= performanceLimit ? 'bounded-decision-limit'
      : performanceDecisions >= performanceTarget && performanceActions.move && performanceActions.block
        ? 'bounded-target-with-movement-and-block' : 'bounded-driver-limit';
    record('Bounded performance measurement completed; full-match acceptance was not evaluated', {
      decisions: performanceDecisions, actionKinds: performanceActions, phase: view.phase, outcome: performanceOutcome });
    await writeFile(resolve(output, 'measurement.json'), JSON.stringify({ measurementCompleted: true, fullMatchAcceptance: false,
      protocol: '/browser/v2', matchId, teams, assertions, checkpoints, state: view,
      measuredRevision, visualActionsOutsideMeasurement: performanceVisualActions,
      decisions: performanceDecisions, actionKinds: performanceActions, outcome: performanceOutcome }, null, 2));
    const visualEvidence = [];
    for (const [index, page] of pages.entries()) {
      const role = computer && index > 0 ? 'spectator' : ['home', 'away', 'spectator'][index];
      const file = `performance-${role}.png`;
      await page.screenshot({ path: resolve(output, file) });
      const overlays = page.locator('.live-dice-overlay, dialog[aria-label="Match decision"]');
      let decisionVisible = false;
      for (let overlay = 0; overlay < await overlays.count(); overlay++) decisionVisible ||= await overlays.nth(overlay).isVisible();
      if (decisionVisible) await page.screenshot({ path: resolve(output, `performance-decision-${role}.png`) });
      visualEvidence.push({ role, file, decisionVisible });
    }
    await writeFile(resolve(output, 'visual-evidence.json'), JSON.stringify({ revision: view.revision, phase: view.phase,
      measuredRevision, visualActionsOutsideMeasurement: performanceVisualActions,
      measurementsStoppedBeforeScreenshots: true, pages: visualEvidence }, null, 2));
  } else {
  assert.equal(view.phase, 'FULL_TIME'); assert.ok(checkpoints.some(checkpoint => checkpoint.half === 2), 'Native halftime reached');
  await recovery?.inspect(view);
  recovery?.assertComplete();
  // The recovery scenario validates durable completion for any legal final score.
  // Keep the existing touchdown requirement for the separate scoring acceptance.
  if (!processRecoveryEnabled) assert.ok(view.homeScore + view.awayScore > 0, 'Native play includes at least one touchdown');
  record(computer ? 'Human-versus-Orc computer match reached native full time with browser coach decisions'
    : 'Human-versus-Orc match reached full time through both halves using native UI decisions', { revision: view.revision, score: [view.homeScore, view.awayScore] });
  await pages[0].getByRole('link', { name: 'Open final result and replay', exact: true }).click();
  await pages[0].getByRole('region', { name: 'Authoritative result', exact: true }).waitFor();
  await pages[0].getByRole('button', { name: 'Last', exact: true }).click();
  await pages[0].getByRole('region', { name: 'Replay event', exact: true }).getByText(/FULL_TIME/).waitFor();
  await pages[0].screenshot({ path: resolve(output, 'completed-result-last.png'), fullPage: true });
  const result = await pages[0].evaluate(() => window.__acceptance.incoming.filter(message => message.type === 'matchResult' && message.result).at(-1).result);
  assert.equal(result.homeScore, view.homeScore); assert.equal(result.awayScore, view.awayScore); assert.ok(result.eventCount > 32);
  if (!computer) {
    await pages[1].goto(`${origin}/play/result?matchId=${matchId}`);
    await pages[1].getByRole('region', { name: 'Authoritative result', exact: true }).waitFor();
    await pages[1].waitForFunction(() => window.__acceptance.incoming.some(message => message.type === 'matchResult' && message.result));
    const awayResult = await pages[1].evaluate(() => window.__acceptance.incoming.filter(message => message.type === 'matchResult' && message.result).at(-1).result);
    assert.deepEqual(awayResult, result);
    record('Both independent coaches load the identical authoritative completed result');
  }
  await pages[0].getByRole('button', { name: 'First', exact: true }).click();
  await pages[0].getByRole('region', { name: 'Replay event' }).getByRole('heading').filter({ hasText: 'Event 1 of' }).waitFor();
  record('Authoritative completed result and backward replay seek preserved');
  assert.deepEqual(errors, [], 'No browser runtime exceptions');
  assert.equal(invalidProjections.length, 0, 'All live projections satisfy the browser contract');
  const frozenTeams = ['home', 'away'].map(role => ({ rosterId: role === 'home' ? 'human' : 'orc',
    teamId: view.players.find(player => player.role === role).id.split(':')[0],
    positions: [...new Set(view.players.filter(player => player.role === role).map(player => player.position))] }));
  await writeFile(resolve(output, 'acceptance.json'), JSON.stringify({ passed: true, protocol: '/browser/v2', browser: browser.version(),
    teams: frozenTeams, matchId, assertions, checkpoints, result, finalState: canonical(view) }, null, 2));
  }
} catch (failure) {
  await Promise.allSettled(pages.map((page, index) => page.screenshot({ path: resolve(output, `failure-${index}.png`) })));
  const protocol = await Promise.all(pages.map(page => page.evaluate(() => ({
    responses: window.__acceptance?.incoming.slice(-12).map(message => ({ type: message.type, code: message.code, revision: message.state?.revision })),
    intents: window.__acceptance?.outgoing.slice(-6).map(message => ({ type: message.type, operation: message.operation, actionId: message.actionId }))
  })).catch(() => ({ closed: page.isClosed() }))));
  const latestState = await state(pages[0]).catch(() => lastState);
  const wireDiagnostic = await pages[0]?.evaluate(() => ({
    incoming: window.__acceptance.incoming.slice(-12), outgoing: window.__acceptance.outgoing.slice(-12),
  })).catch(() => null);
  await writeFile(resolve(output, 'failure.json'), JSON.stringify({ passed: false, matchId, teams, assertions, checkpoints, state: latestState ?? lastState, lastAction, protocol, errors, invalidProjections, wireDiagnostic, failure: failure.message }, null, 2));
  throw failure;
} finally {
  if (performanceEnabled) {
    await Promise.allSettled(pages.map(page => page.evaluate(() => window.__gameplayPerformanceFlush?.())));
    const report = summarizeGameplayPerformance(performanceEvents.slice(0, performanceEventLimit), { browser: browser.version(),
      recordedAt: new Date().toISOString(),
      browserChannel: process.env.COACH_ACCEPTANCE_BROWSER ?? 'chrome', headless: process.env.COACH_ACCEPTANCE_FOREGROUND !== '1',
      origin, network: proxyServer ? 'explicit loopback proxy; no synthetic throttling' : 'localhost; no synthetic throttling',
      computerOpponent: computer ? computerOpponent : null, protocol: '/browser/v2', nativeEngine: true,
      outcome: performanceOutcome, fullMatchAcceptance: false, requestedPlayDecisions: performanceTarget,
      maximumPlayDecisions: performanceLimit, observedPlayDecisions: performanceDecisions, selectedActionKinds: performanceActions,
      visualActionsOutsideMeasurement: performanceVisualActions,
      label: process.env.COACH_ACCEPTANCE_PERFORMANCE_LABEL ?? 'unlabelled' });
    await writeFile(resolve(output, 'performance.json'), JSON.stringify(report, null, 2));
  }
  await recovery?.close();
  await browser.close();
}
