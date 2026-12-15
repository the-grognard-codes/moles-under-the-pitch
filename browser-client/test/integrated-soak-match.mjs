import { randomUUID } from 'node:crypto';
import { installSoakObserver } from './integrated-soak-observer.mjs';
import { playSoakDecision, soakView } from './integrated-soak-coach.mjs';

export const names = ['home', 'away', 'spectator-1', 'spectator-2', 'spectator-3'];
export async function recipient(browser, origin, token, index, record, log) {
  const name = names[index];
  const context = await browser.newContext({ viewport: { width: 1440, height: 900 }, reducedMotion: 'reduce' });
  await context.exposeBinding('recordSoakEvent', (_source, row) => record(row));
  await context.addInitScript(installSoakObserver, { recipient: name });
  const page = await context.newPage();
  page.setDefaultTimeout(15_000);
  page.on('pageerror', () => { void log('page-error', { recipient: name }); });
  page.on('crash', () => { void log('page-crash', { recipient: name }); });
  await page.goto(`${origin}/login`);
  await page.evaluate(async token => {
    const { authentication } = await import('/assets/auth-client.js');
    const { signInWithCustomToken } = await import('https://www.gstatic.com/firebasejs/10.12.0/firebase-auth.js');
    await signInWithCustomToken(authentication().auth, token);
  }, token);
  await page.goto(`${origin}/teambuilder`);
  await page.getByRole('status').filter({ hasText: /^Connected$/ }).waitFor();
  await log('authenticated', { recipient: name });
  return page;
}

export async function buildTeam(page, roster) {
  await page.getByLabel('Team', { exact: true }).selectOption(roster);
  await page.getByLabel('Team name', { exact: true }).fill(`Format-4 soak ${roster} ${randomUUID().slice(0, 8)}`);
  await page.waitForFunction(roster => window.__integratedSoak.catalog?.rosterId === roster, roster);
  const catalog = await page.evaluate(() => window.__integratedSoak.catalog);
  const positions = roster === 'human'
    ? ['ogre', 'blitzer', 'blitzer', 'catcher', 'thrower', 'halfling', ...Array(5).fill('lineman')]
    : ['troll', 'orc-blitzer', 'orc-blitzer', 'big-un-blocker', 'orc-thrower', 'goblin-lineman', ...Array(5).fill('orc-lineman')];
  for (const id of positions) await page.getByRole('button', {
    name: `Add ${catalog.positions.find(position => position.id === id).name}`, exact: true,
  }).click();
  for (const [id, count] of [['rerolls', 3], ['apothecary', 1]]) for (let index = 0; index < count; index++)
    await page.getByRole('button', { name: `Add ${catalog.resources.find(resource => resource.id === id).name}`, exact: true }).click();
  await page.getByRole('button', { name: 'Validate Roster', exact: true }).click();
  await page.getByRole('status').filter({ hasText: 'Roster validated. Save to keep these changes.' }).waitFor();
  await page.getByRole('button', { name: 'Save team', exact: true }).click();
  await page.getByRole('button', { name: 'Save changes', exact: true }).waitFor();
  const teamId = await page.evaluate(() => window.__integratedSoak.preparedTeamId);
  if (!teamId) throw Error('Saved team reply omitted the synthetic team ID');
  return teamId;
}

export const wire = (page, fields, purpose) =>
  page.evaluate(({ fields, purpose }) => window.__integratedSoak.request(fields, purpose), { fields, purpose });

export async function waitForMovementIdle(pages) {
  const coaches = pages.slice(0, 2);
  const deadline = Date.now() + 10_000;
  do {
    const idle = await Promise.all(coaches.map(page =>
      page.evaluate(() => window.__integratedSoak.socket?.movementIdle())));
    if (idle.every(Boolean)) return;
    await new Promise(resolve => setTimeout(resolve, 50));
  } while (Date.now() < deadline);
  throw Error('Coach movement requests did not settle before eviction');
}

async function waitForDelivery(pages, matchId, revision, log) {
  await Promise.all(pages.map(async (page, index) => {
    const recipient = names[index];
    const role = recipient.startsWith('spectator') ? 'spectator' : recipient;
    const wait = () => page.waitForFunction(({ matchId, revision, role }) => {
      const { view, live } = window.__integratedSoak;
      return live && view?.matchId === matchId && view.revision >= revision && view.callerRole === role;
    }, { matchId, revision, role }, { polling: 50, timeout: 15_000 });
    try { await wait(); }
    catch (error) {
      if (!log || error.name !== 'TimeoutError') throw error;
      // The decision already committed. Never submit it a second time.
      await log('harness-reload', { matchId, revision, recipient });
      await page.reload();
      await wait();
      await log('harness-reload-restored', { matchId, revision, recipient });
    }
  }));
}

export async function waitForVerification(pages, revision) {
  await Promise.all(pages.map(page => page.waitForFunction(revision =>
    window.__integratedSoak.verifiedRevision >= revision, revision, { polling: 50, timeout: 15_000 })));
}

// Runs in the page. Only readiness flags leave the lobby, never team values or URLs.
function lobbyState({ team, wait }) {
  const observer = window.__integratedSoak;
  const select = document.querySelector('[aria-label="Match preparation"] select');
  const option = select && Array.from(select.options).find(item => item.value === team);
  const state = {
    connected: observer?.socket?.readyState === WebSocket.OPEN,
    authenticated: observer?.authenticated === true,
    dropdownEnabled: !!select && !select.matches(':disabled'),
    teamPresent: !!option,
    teamEnabled: !!option && !option.disabled,
    selected: select?.value === team,
  };
  const ready = state.connected && state.authenticated && state.dropdownEnabled && state.teamEnabled;
  return wait ? ready : { ...state, ready };
}

export async function prepareLobby(pages, teams, origin, log, timeout = 15_000) {
  const coaches = pages.slice(0, 2);
  for (let attempt = 1; attempt <= 2; attempt++) {
    const stages = ['navigation', 'navigation'];
    // Finish both navigations before deciding to retry. Never repeat Create, Join or Start.
    const results = await Promise.allSettled(coaches.map(async (page, index) => {
      const team = teams[index];
      const deadline = Date.now() + timeout;
      const remaining = () => Math.max(1, deadline - Date.now());
      await page.goto(`${origin}/play`, { timeout });
      stages[index] = 'opponent';
      await page.getByRole('button', { name: 'Human Opponent', exact: true }).click({ timeout: remaining() });
      stages[index] = 'readiness';
      const ready = await page.waitForFunction(lobbyState, { team, wait: true }, { polling: 50, timeout: remaining() });
      await ready.dispose();
      stages[index] = 'selection';
      await page.getByRole('combobox', { name: /^Saved team/ }).selectOption(team, { timeout: remaining() });
      stages[index] = 'verification';
    }));
    const states = await Promise.all(coaches.map((page, index) =>
      page.evaluate(lobbyState, { team: teams[index] }).catch(() => ({ ready: false }))));
    if (results.every(r => r.status === 'fulfilled') && states.every(s => s.ready && s.selected)) return;
    for (const [index, state] of states.entries()) {
      const result = results[index];
      await log('lobby-failure', { recipient: names[index], attempt, stage: stages[index], ...state,
        timeout: result.status === 'rejected' && result.reason?.name === 'TimeoutError' });
    }
  }
  throw Error('Coach lobby did not become ready after two attempts');
}

export async function openMatch(pages, teams, purpose, origin, log) {
  const [home, away] = pages;
  await prepareLobby(pages, teams, origin, log);
  await home.getByRole('button', { name: 'Create game', exact: true }).click();
  const invitation = await home.getByRole('link', { name: 'Invitation link', exact: true }).getAttribute('href');
  await away.getByLabel('Invitation code', { exact: true }).fill(new URL(invitation, origin).searchParams.get('invite'));
  await away.getByRole('button', { name: 'Join game', exact: true }).click();
  await home.getByRole('button', { name: 'Start game', exact: true }).click();
  await home.waitForURL(/\/play\/match/);
  const matchId = new URL(home.url()).searchParams.get('matchId');
  await log('started', { matchId, purpose, recipients: pages.length });
  await Promise.all(pages.slice(1).map((page, i) =>
    page.goto(`${origin}/play/match?matchId=${matchId}${i === 0 ? '' : '&watch=1'}`)));
  await Promise.all(pages.map(page => page.getByLabel('Live match pitch').waitFor()));
  await waitForDelivery(pages, matchId, 0);
  return matchId;
}

export async function diagnostics(pages, log) {
  await Promise.all(pages.map(async (page, index) => {
    const configure = await wire(page, { type: 'diagnostics', operation: 'configure', enabled: true, detailVersion: 1 });
    if (configure.code !== 'ACCEPTED') throw Error('Server diagnostics configuration was refused');
    const probe = await wire(page, { type: 'diagnostics', operation: 'probe' });
    await log('diagnostics', { recipient: names[index], requestId: probe.requestId, code: probe.code });
    if (probe.code !== 'ACCEPTED') throw Error('Server diagnostics probe was refused');
  }));
}

export async function play(pages, view, selectAction, log) {
  const role = view.prompt?.actor ?? view.actor;
  if (!['home', 'away'].includes(role)) throw Error('No coach owns the current decision');
  const actor = pages[role === 'home' ? 0 : 1];
  const next = await playSoakDecision(actor, await soakView(actor), selectAction, log);
  await waitForDelivery(pages, view.matchId, next.revision, log);
  return soakView(pages[0]);
}
