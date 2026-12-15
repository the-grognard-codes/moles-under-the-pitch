// Authenticated Browser V2 workload for the dedicated format-4 Compose project.
import { randomUUID } from 'node:crypto';
import { once } from 'node:events';
import { mkdir, open, readFile, rename, writeFile } from 'node:fs/promises';
import { join, resolve } from 'node:path';
import { setTimeout as delay } from 'node:timers/promises';
import { parseArgs } from 'node:util';
import { chromium } from 'playwright';
import { soakView } from './integrated-soak-coach.mjs';
import { buildTeam, diagnostics, names, openMatch, play, recipient, waitForMovementIdle, waitForVerification, wire } from './integrated-soak-match.mjs';
import { createSoakActionPolicy, canStartNextMatch, preflightRestore } from './integrated-soak-policy.mjs';

const { values } = parseArgs({ options: {
  origin: { type: 'string', default: 'http://127.0.0.1:5173' },
  proxy: { type: 'string' }, control: { type: 'string' }, tokens: { type: 'string' },
  output: { type: 'string' }, minutes: { type: 'string', default: '15' },
  'restore-every': { type: 'string', default: '4' }, preflight: { type: 'boolean' },
  'browser-channel': { type: 'string', default: 'chrome' },
} });
const origin = loopback(values.origin);
const proxy = values.proxy ? loopback(values.proxy) : undefined;
const minutes = Number(values.minutes);
const restoreEvery = Number(values['restore-every']);
if (!values.control || !values.tokens || !values.output || !Number.isFinite(minutes) || minutes <= 0 || minutes > 1440
  || !Number.isSafeInteger(restoreEvery) || restoreEvery < 1)
  throw Error('Provide --control DIR, --tokens FILE, --output DIR, positive --minutes up to 1440 and positive integer --restore-every');

function loopback(input) {
  const url = new URL(input);
  if (url.protocol !== 'http:' || !['127.0.0.1', 'localhost'].includes(url.hostname) || url.username || url.password
    || url.pathname !== '/' || url.search || url.hash) throw Error('The integrated soak requires a loopback HTTP origin');
  return url.origin;
}

const output = resolve(values.output), controlDir = resolve(values.control);
const tokens = JSON.parse(await readFile(values.tokens, 'utf8'));
const identities = [tokens.home, tokens.away, tokens.spectator, tokens.spectator2, tokens.spectator3];
if (identities.some(identity => !identity?.uid || !identity.token) || new Set(identities.map(identity => identity.uid)).size !== names.length)
  throw Error('Five distinct minted home, away, spectator, spectator2 and spectator3 identities are required');
const ready = JSON.parse(await readFile(join(controlDir, 'ready.json'), 'utf8'));
if (ready.schemaMarker !== 14) throw Error('The dedicated control must report schema marker 14');

await mkdir(output, { recursive: true });
const evidence = await open(join(output, 'browser.jsonl'), 'wx');
let writes = Promise.resolve();
function record(row) {
  // Serialize lines from the independent browser contexts.
  writes = writes.then(() => evidence.appendFile(JSON.stringify(row) + '\n'));
  return writes;
}
function log(event, fields = {}) {
  return record({ event, wall: new Date().toISOString(), ...fields });
}

async function controlRequest(request) {
  const path = join(controlDir, `command-${randomUUID()}.tmp`);
  await writeFile(path, JSON.stringify(request), { flag: 'wx' });
  await rename(path, join(controlDir, 'command.json'));
  const deadline = Date.now() + 10_000;
  while (Date.now() < deadline) {
    try {
      const result = JSON.parse(await readFile(join(controlDir, 'result.json'), 'utf8'));
      if (result.requestId === request.requestId) return result;
    } catch (error) {
      if (error.code !== 'ENOENT') throw error;
    }
    await delay(100);
  }
  throw Error('The dedicated soak control timed out');
}

async function abandon(pages, teams, purpose) {
  const matchId = await openMatch(pages, teams, purpose, origin, log);
  const requestId = `soak-abandon-${randomUUID()}`;
  const confirmed = await controlRequest({ requestId, matchId, expectedRevision: 0, operation: 'expire' });
  const response = await wire(pages[0], { type: 'setup', operation: 'load', matchId, requestId }, 'abandonment');
  const abandoned = confirmed.code === 'ACCEPTED' && confirmed.abandoned === true && response.code === 'MATCH_ABANDONED';
  await log('abandonment', { purpose, matchId, requestId, code: response.code, confirmed: abandoned });
  if (!abandoned) throw Error('Dedicated probe did not return the authoritative abandonment reply');
}

async function classifyLoad(attempt) {
  const response = once(process, 'message', { signal: AbortSignal.timeout(15_000) });
  process.send(attempt);
  const [reply] = await response;
  if (reply.requestId !== attempt.requestId) throw Error('Mismatched preflight telemetry');
  return reply.verdict;
}

async function restore(pages, view, match, preflight = false) {
  const { matchId, revision: expectedRevision, half } = view;
  const requestId = preflight ? 'soak-preflight-' + randomUUID() : `soak-restore-${match}-${expectedRevision}`;
  const attempt = { match, matchId, half, expectedRevision, requestId, preflight, stage: 'movement' };
  try {
    await waitForMovementIdle(pages);
    attempt.stage = 'control';
    const control = await controlRequest({ requestId, matchId, expectedRevision });
    Object.assign(attempt, {
      evicted: control.evicted === true, durableRevision: control.durableRevision,
      tailRecords: control.tailRecords, tailBytes: control.tailBytes, snapshotBytes: control.snapshotBytes,
    });
    if (control.code !== 'ACCEPTED' || !attempt.evicted || control.durableRevision !== expectedRevision || control.half !== half) {
      Object.assign(attempt, { outcome: 'rejected', code: control.code });
    } else {
      attempt.stage = 'load';
      const reply = await wire(pages[0], { type: 'setup', operation: 'load', matchId, requestId });
      Object.assign(attempt, { outcome: reply.code === 'ACCEPTED' ? 'accepted' : 'rejected', code: reply.code,
        revision: reply.state?.revision, restoredHalf: reply.state?.half,
        active: reply.state?.phase === 'PLAY' && reply.state?.saveResume?.status === 'ACTIVE',
      });
    }
  } catch (error) {
    attempt.outcome = /timed out/i.test(error.message) ? 'timeout' : 'transportFailure';
  }
  await log('restoreAttempt', attempt);
  return attempt;
}

let browser, running = false, step = 'launch';
try {
  browser = await chromium.launch({
    channel: values['browser-channel'], headless: true,
    args: ['--disable-backgrounding-occluded-windows', '--disable-renderer-backgrounding', '--disable-background-timer-throttling'],
    ...(proxy ? { proxy: { server: proxy, bypass: '<-loopback>;*.googleapis.com;*.gstatic.com;*.firebaseapp.com;*.google.com' } } : {}),
  });
  await log('browser-build', { browserVersion: browser.version(), nodeVersion: process.version, recipients: names, minutes, restoreEvery,
    clientRecoveryTracking: true });
  step = 'sign in';
  const pages = await Promise.all(identities.map((identity, index) => recipient(browser, origin, identity.token, index, record, log)));
  step = 'provision teams';
  const teams = await Promise.all([buildTeam(pages[0], 'human'), buildTeam(pages[1], 'orc')]);
  const preflightOnly = values.preflight === true;
  let deadline;
  if (!preflightOnly) {
    const start = Date.now();
    deadline = start + minutes * 60_000;
    await record({ event: 'window-start', wall: new Date(start).toISOString(), minutes });
    running = true;
  }
  // Open and expire the disposable match before subscribing the workload
  // pages. Opening a second play-purpose socket would replace its coach.
  step = preflightOnly ? 'preflight abandonment' : 'measured abandonment';
  await abandon(pages.slice(0, 2), teams, preflightOnly ? 'preflight-abandonment' : 'measured-abandonment');
  step = 'start five recipients';
  const matchId = await openMatch(pages, teams, 'gameplay', origin, log);
  step = 'diagnostics';
  await diagnostics(pages, log);
  let view = await soakView(pages[0]);
  let policy = createSoakActionPolicy();
  if (preflightOnly) {
    const startRevision = view.revision;
    step = 'preflight gameplay';
    for (let count = 0; view.phase !== 'PLAY' && count < 40; count++) view = await play(pages, view, policy, log);
    if (view.phase !== 'PLAY' || view.revision <= startRevision) throw Error('Preflight could not reach active Format-4 gameplay');
    step = 'preflight native decisions';
    for (let count = 0; count < 3; count++) view = await play(pages, view, policy, log);
    step = 'preflight transcript verification';
    await waitForVerification(pages, Math.max(startRevision + 1, view.revision - 2));
    step = 'preflight cold restore';
    const proof = await preflightRestore(() => restore(pages, view, 1, true), classifyLoad, log);
    await log('preflight', { matchId, revision: view.revision, half: view.half, restoreRequestId: proof.requestId, recipients: pages.length, passed: true });
  } else {
    let match = 1, restoredAt = null;
    while (Date.now() < deadline) {
      if (view.phase === 'FULL_TIME') {
        step = 'next match';
        await log('completed', { matchId: view.matchId, match, revision: view.revision, half: view.half });
        if (!canStartNextMatch(deadline, Date.now())) {
          // Keep all five contexts connected until the full measured interval has elapsed.
          while (Date.now() < deadline) await delay(Math.max(1, deadline - Date.now()));
          break;
        }
        const next = await openMatch(pages, teams, 'gameplay', origin, log);
        await diagnostics(pages, log);
        view = await soakView(pages[0]);
        if (view.matchId !== next) throw Error('Loaded a different match than requested');
        match++;
        restoredAt = null;
        policy = createSoakActionPolicy();
      }
      if (view.phase === 'PLAY' && [1, 2].includes(view.half)
        && (!restoredAt || restoredAt.half !== view.half || view.revision - restoredAt.revision >= restoreEvery)) {
        step = 'measured cold restore';
        await restore(pages, view, match);
        restoredAt = { half: view.half, revision: view.revision };
      }
      step = `measured gameplay at revision ${view.revision} (${view.phase}/${view.turnMode})`;
      view = await play(pages, view, policy, log);
    }
    await log('window-end', { completed: true, matchId: view.matchId, revision: view.revision });
    running = false;
  }
} catch (error) {
  // A navigation failure can include an invitation URL. Persist only the step and error type.
  await log('driver-error', { code: error.name, step });
  if (running) await log('window-end', { completed: false });
  console.error(`${step}: ${String(error.message).split('\n')[0]}`);
  process.exitCode = 1;
} finally {
  await browser?.close();
  await writes;
  await evidence.close();
}
