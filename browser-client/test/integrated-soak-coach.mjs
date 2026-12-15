import { squarePosition } from './projected-pitch-helper.mjs';

export const soakView = page => page.evaluate(() => window.__integratedSoak.view);
const decisionDialog = page => page.getByRole('dialog', { name: 'Match decision', exact: true });

async function advance(page, view, intent) {
  const mark = await page.evaluate(() => window.__integratedSoak.outgoing);
  await intent();
  const result = await page.waitForFunction(({ revision, stageSeq, mark }) => {
    const { view, failedDecision } = window.__integratedSoak;
    if (failedDecision?.seq > mark) return { failure: failedDecision };
    if (view && (view.revision > revision || (view.revision === revision && view.stageSeq > stageSeq)))
      return { view };
    return false;
  }, { revision: view.revision, stageSeq: view.stageSeq ?? 0, mark }, { polling: 25, timeout: 20_000 });
  try {
    const { failure, view: advanced } = await result.jsonValue();
    if (failure) throw Error(`Setup ${failure.operation} failed with ${failure.code}`);
    return advanced;
  } finally { await result.dispose(); }
}

async function debug(page, open, remaining = () => undefined) {
  const toggle = page.getByRole('button', { name: 'Debug', exact: true });
  if ((await toggle.getAttribute('aria-expanded', { timeout: remaining() })) === String(open)) return;
  await (open ? toggle : page.getByRole('button', { name: 'Close debug panel', exact: true })).click({ timeout: remaining() });
}

async function arrange(page, view) {
  const role = view.callerRole;
  await debug(page, true);
  for (const player of view.players.filter(player => player.role === role && player.x !== null)) {
    await page.getByLabel('Setup player', { exact: true }).selectOption(player.id);
    view = await advance(page, view, () => page.getByRole('button', { name: 'Return selected player to reserve', exact: true }).click());
  }
  const available = view.players.filter(player => player.role === role && ['pitch', 'reserve'].includes(player.offPitch)).slice(0, 11);
  for (let index = 0; index < available.length; index++) {
    await page.getByLabel('Setup player', { exact: true }).selectOption(available[index].id);
    const x = index < 3 ? 12 : 10, y = index < 3 ? 6 + index : 1 + index;
    await page.getByLabel('Setup X', { exact: true }).fill(String(role === 'home' ? x : 25 - x));
    await page.getByLabel('Setup Y', { exact: true }).fill(String(y));
    view = await advance(page, view, () => page.getByRole('button', { name: 'Place on empty own-half square', exact: true }).click());
  }
  await debug(page, false);
  return confirm(page, view);
}

async function confirm(page, view) {
  await page.waitForFunction(() => [...document.querySelectorAll('button')]
    .some(button => button.textContent.trim() === 'Confirmed!' && !button.disabled), null, { polling: 25 });
  return advance(page, view, () => page.getByRole('button', { name: 'Confirmed!', exact: true }).press('Enter'));
}

// The reminder can stay open while a pitch arrow receives input. Clicking a
// generic dialog action for a movement destination would stall the workload.
export async function playHitAndRun(page, preferMove = true) {
  const dialog = decisionDialog(page);
  await dialog.waitFor();
  const arrow = page.locator('.live-hit-and-run-choice').first();
  if (preferMove && await arrow.isVisible()) {
    await arrow.click();
    return 'move';
  }
  await dialog.getByRole('button', { name: 'Decline Hit and Run', exact: true }).click();
  return 'decline';
}

// Runs inside Chrome. Keep identifiers and request contents out of the returned diagnostics.
function selectionState({ matchId, revision, id, snapshot }) {
  const current = window.__integratedSoak.view;
  const root = document.querySelector('[data-revision][data-playback-active]');
  const dropdown = document.querySelector('select[aria-label="Server action"]');
  const state = {
    sameDecision: current?.matchId === matchId && current.revision === revision,
    revisionReady: root?.dataset.revision === String(revision),
    playbackActive: root ? root.dataset.playbackActive === 'true' : null,
    requestPending: root ? !!root.dataset.requestPending : null,
    debugOpen: !!document.querySelector('#match-debug'),
    dropdownPresent: !!dropdown,
    dropdownEnabled: !!dropdown && !dropdown.matches(':disabled'),
    optionPresent: !!dropdown && Array.from(dropdown.options).some(option => option.value === id),
  };
  if (snapshot) return state;
  if (!state.sameDecision) return 'stale';
  return state.revisionReady && !state.playbackActive && !state.requestPending
    && state.dropdownEnabled && state.optionPresent;
}

async function selectDraft(page, view, action, log, timeout) {
  const target = { matchId: view.matchId, revision: view.revision, id: action.id };
  for (let attempt = 1; attempt <= 2; attempt++) {
    const deadline = Date.now() + timeout;
    try {
      const remaining = () => Math.max(1, deadline - Date.now());
      await debug(page, true, remaining);
      const ready = await page.waitForFunction(selectionState, target, { polling: 50, timeout: remaining() });
      try {
        if (await ready.jsonValue() === 'stale') throw Error('Decision changed before draft selection');
      } finally { await ready.dispose(); }
      await page.getByLabel('Server action', { exact: true }).selectOption(action.id, { timeout: remaining() });
      const current = await page.evaluate(selectionState, { ...target, snapshot: true });
      if (!current.sameDecision)
        throw Error('Decision changed during draft selection');
      return;
    } catch (error) {
      if (error.name !== 'TimeoutError') throw error;
      const state = await page.evaluate(selectionState, { ...target, snapshot: true });
      await log('selection-timeout', { attempt, revision: view.revision, recipient: view.callerRole, ...state });
      if (attempt === 2 || !state.sameDecision) throw error;
    }
  }
}

export async function playSoakDecision(page, view, selectAction, log, selectionTimeout = 15_000) {
  if (view.prompt) {
    const name = view.prompt.kind === 'coin' ? 'Heads' : 'Receive';
    return advance(page, view, () => decisionDialog(page).getByRole('button', { name, exact: true }).click());
  }
  if (view.phase === 'SETUP') return arrange(page, view);
  if (view.turnMode === 'HIT_AND_RUN') {
    let choice;
    const next = await advance(page, view, async () => { choice = await playHitAndRun(page); });
    log('hit-and-run', { matchId: view.matchId, revision: view.revision, nextRevision: next.revision, choice });
    return next;
  }
  const action = selectAction(view);
  if (!action) throw Error(`No offered browser action in ${view.phase}/${view.turnMode}`);
  const dialog = decisionDialog(page);
  await log('decision', { matchId: view.matchId, revision: view.revision, half: view.half, phase: view.phase,
    turnMode: view.turnMode, recipient: view.callerRole, actionKind: action.kind, dialog: await dialog.isVisible() });
  if (await page.getByLabel('Kickoff player choice', { exact: true }).count()) {
    const name = action.id.endsWith(':event-confirm') ? 'Confirm selection' : action.label;
    return advance(page, view, () => page.getByRole('button', { name, exact: true }).click());
  }
  if (await dialog.isVisible()) {
    const name = action.kind === 'followUp' ? (/^Do not/i.test(action.label) ? 'No' : 'Yes') : action.label;
    return advance(page, view, () => dialog.getByRole('button', { name, exact: true }).click());
  }
  const direct = page.getByRole('button', { name: action.label, exact: true });
  if (['blockDie', 'reroll', 'skill', 'kickoffChoice', 'push'].includes(action.kind) && await direct.count() === 1)
    return advance(page, view, () => direct.click());
  const skip = page.getByRole('button', { name: 'Skip event', exact: true });
  if (['kickoffChoice', 'kickoffMove', 'touchback'].includes(action.kind) && await skip.isVisible())
    return advance(page, view, () => skip.click());
  const kickoffPlayerId = view.turnMode === 'TOUCHBACK' && action.kind === 'touchback' ? action.target?.playerId
    : view.turnMode === 'HIGH_KICK' && action.kind === 'kickoffMove' ? action.sourcePlayerId : null;
  if (kickoffPlayerId) {
    const player = view.players.find(item => item.id === kickoffPlayerId);
    await squarePosition(page, player.x, player.y);
    // The applied state can arrive before the kickoff animation releases input.
    // Retry only the local draft selection, never the committed decision.
    const marker = page.locator(`.live-marker[data-player-id="${player.id}"]`);
    const selected = page.locator(`.live-selection-square[data-selection="${player.id}"]`);
    const until = Date.now() + 20_000;
    while (!await selected.isVisible()) {
      if (Date.now() > until) throw Error('Kickoff recipient did not become selectable');
      await marker.focus();
      await marker.press('Enter');
      await selected.waitFor({ timeout: 500 }).catch(error => {
        if (error.name !== 'TimeoutError') throw error;
      });
    }
  } else if (action.kind === 'endTurn') {
    await page.getByRole('button', { name: 'End Turn', exact: true }).click();
  } else {
    // Only retry the local draft. Policy selection and confirmation both run once.
    await selectDraft(page, view, action, log, selectionTimeout);
    await debug(page, false);
  }
  return confirm(page, view);
}
