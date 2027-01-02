import { readFileSync } from 'node:fs';
import assert from 'node:assert/strict';
import test from 'node:test';
import { V2Client, v2PendingKey } from '../src/v2-client.ts';
import { applyStagedPlacement, canPlaceReserve, decodeSetupStateValue } from '../src/setup-protocol.ts';
import { skillUseCases } from '../src/skill-use-preferences.ts';
import { solidDefenceState } from './fixtures/solid-defence-state.ts';
import contract from '../../ffb-server/src/main/resources/match/format-4.json' with { type: 'json' };

for (const negotiated of [false, true]) test(`large Solid Defence decisions retain an unresolved move across reconnect (coachChanges=${negotiated})`, async () => {
  const { client, connect } = fixture(new Map(), undefined, false, 'play');
  const socket = await connect(negotiated, account, negotiated);
  const requestId = client.open(match, false);
  const next = solidDefenceState(match);
  const response = { type: 'setupState', requestId, code: 'ACCEPTED', duplicate: false, state: next,
    ...(negotiated ? { coachChanges: true } : {}) };
  assert.ok(Buffer.byteLength(JSON.stringify(response)) > 256 * 1024);
  socket.reply(response);
  assert.equal(socket.closed, false);
  assert.equal(client.state?.actions.length, 1170);
  const actionId = next.actions[0].id;
  const pendingId = client.request('setup', { operation: 'action', matchId: match, expectedRevision: 35, actionId }, true);
  const pending = client.pending;
  const reconnected = await connect(negotiated, account, negotiated);
  const load = reconnected.sent.find(request => request.type === 'setup' && request.operation === 'load');
  reconnected.reply({ ...response, requestId: load.requestId });
  assert.equal(reconnected.closed, false);
  assert.equal(client.state?.turnMode, 'SOLID_DEFENCE');
  assert.deepEqual(client.pending, pending, 'Loading the checkpoint does not acknowledge an uncertain action');
  client.retry();
  assert.equal(reconnected.sent.at(-1).requestId, pendingId);
  assert.equal(reconnected.sent.at(-1).actionId, actionId);
});

test('large setup replies still reject invalid actions and unknown projection fields', async () => {
  for (const corrupt of [
    (next: ReturnType<typeof solidDefenceState>) => { next.actions[0].sourcePlayerId = 'unknown-player'; },
    (next: ReturnType<typeof solidDefenceState>) => Object.assign(next, { privateNativeState: {} })
  ]) {
    const { client, connect, events } = fixture(); const socket = await connect();
    const requestId = client.open(match, false);
    const next = solidDefenceState(match); corrupt(next);
    socket.reply({ type: 'setupState', requestId, code: 'ACCEPTED', duplicate: false, state: next });
    assert.equal(socket.closed, true); assert.equal(events.at(-1).code, 'INVALID_RESPONSE');
  }
});

test('account preferences acknowledge only server replies and preserve unrelated pending gameplay', async () => {
  const { client, connect, storageData } = fixture(); const socket = await connect();
  const gameplay = client.request('preparedMatch', { operation: 'create' }, true);
  client.loadSkillUsePreferences();
  const load = socket.sent.at(-1);
  assert.equal(load.type, 'skillUsePreferences'); assert.equal(load.operation, 'load');
  assert.equal(client.skillUsePreferences, null); assert.equal(client.skillUsePending, load.requestId);
  const preferences = Object.fromEntries(skillUseCases.map(([key, , mode]) => [key, mode]));
  socket.reply({ type: 'skillUsePreferences', requestId: load.requestId, code: 'ACCEPTED', preferences });
  assert.equal(client.skillUsePreferences?.catch, 'always-use'); assert.equal(client.skillUseSaved, false);
  client.updateSkillUsePreference('catch', 'always-ask');
  const update = socket.sent.at(-1);
  assert.equal(update.useCase, 'catch'); assert.equal(update.mode, 'always-ask');
  assert.equal(client.skillUsePreferences?.catch, 'always-use', 'No optimistic saved value');
  const count = socket.sent.length; client.updateSkillUsePreference('pass-ball', 'always-ask');
  assert.equal(socket.sent.length, count, 'Disable further settings updates until the reply');
  socket.reply({ type: 'skillUsePreferences', requestId: update.requestId, code: 'ACCEPTED', preferences: { ...preferences, catch: 'always-ask' } });
  assert.equal(client.skillUsePreferences?.catch, 'always-ask'); assert.equal(client.skillUseSaved, true);
  assert.equal(client.pending?.request.requestId, gameplay); assert.equal(storageData.size, 1);
});

test('preference failures and reconnect never claim saved or reuse another account policy', async () => {
  const { client, connect } = fixture(); const socket = await connect();
  client.loadSkillUsePreferences();
  socket.reply({ type: 'error', requestId: client.skillUsePending, code: 'PERSISTENCE_FAILED' });
  assert.equal(client.skillUsePending, null); assert.ok(client.skillUseError); assert.equal(client.skillUseSaved, false);
  client.updateSkillUsePreference('catch', 'always-ask');
  client.disconnect();
  assert.equal(client.skillUsePending, null); assert.equal(client.skillUsePreferences, null);
  assert.ok(client.skillUseError.includes('not confirmed')); assert.equal(client.skillUseSaved, false);
  const next = await connect();
  assert.equal(next.sent.some(request => request.type === 'skillUsePreferences'), false, 'An unconfirmed settings write is never automatically replayed');
});

test('spectator selection cannot request account settings', async () => {
  const { client, connect } = fixture(); await connect(); client.open(match, true);
  client.loadSkillUsePreferences();
  assert.equal(client.skillUsePending, null); assert.equal(client.skillUseError, 'This game is read-only.');
});

const account = 'aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa';
const match = '12345678-1234-1234-1234-123456789abc';
const state = { matchId: match, revision: 2, callerRole: 'spectator', phase: 'SETUP', actor: 'home',
  prompt: { id: 'choice', actor: 'home', kind: 'coin', options: ['heads', 'tails'] },
  players: [{ id: 'p1', name: 'Captain', slot: 1, role: 'home', x: null, y: null, state: 'reserve' }],
  weather: 'Nice', homeRerolls: 2, awayRerolls: 1, actions: [], turn: 0, turnMode: 'setup', ball: null,
  activePlayerId: null, half: 1, homeTurn: 0, awayTurn: 0, homeScore: 0, awayScore: 0, drive: 1 };
const member = { role: 'home', sourceTeamId: match, sourceDocumentVersion: 1, ruleset: 'BB2025', catalogVersion: 'catalog', rosterId: 'human', presetId: 'starter', presetVersion: '1', validation: { valid: true, total: 1, budget: 2, skillPoints: 0, messages: [] }, roster: { captainId: null, resources: { rerolls: 0 }, players: [] } };
const prepared = { type: 'preparedMatch', code: 'ACCEPTED', duplicate: false, callerRole: 'home', recoveryMatchId: null,
  document: { formatVersion: 1, matchId: match, documentVersion: 1, lifecycle: 'WAITING_FOR_OPPONENT', invitation: { intendedOpponent: 'away' }, home: member, away: null } };

test('owned match reads preserve an uncertain mutation and reject a nonadvancing page', async () => {
  const { client, connect, events } = fixture(); const socket = await connect();
  const mutation = client.request('preparedMatch', { operation: 'create' }, true);
  const page = client.request('currentMatches', { after: null });
  socket.reply({ type: 'currentMatches', requestId: page, code: 'ACCEPTED', matches: [
    { matchId: match, callerRole: 'home', lifecycle: 'ACTIVATED', homeTeamName: 'Home', awayTeamName: 'Away', phase: 'PLAY' },
  ], next: null });
  assert.equal(client.pending?.request.requestId, mutation);
  assert.equal(events.at(-1).type, 'currentMatches');
  const invalid = client.request('currentMatches', { after: match });
  socket.reply({ type: 'currentMatches', requestId: invalid, code: 'ACCEPTED', matches: [], next: match });
  assert.equal(socket.closed, true); assert.equal(events.at(-1).code, 'INVALID_RESPONSE');
  assert.equal(client.pending?.request.requestId, mutation);
});

test('concession revision reads do not reconstruct the retained engine', async () => {
  const { client, connect } = fixture(); const socket = await connect();
  client.open(match, false, true);
  assert.equal(socket.sent.at(-1).operation, 'concessionStatus');
  assert.equal(socket.sent.at(-1).matchId, match);
});

test('expired match acknowledgement retries exactly after failure and reconnect, scoped to the account', async () => {
  const { client, connect, storageData } = fixture();
  const socket = await connect();
  const gameplay = client.request('preparedMatch', { operation: 'create' }, true);
  client.acknowledgeExpired(match);
  const request = socket.sent.at(-1);
  assert.deepEqual(request, { version: 2, type: 'acknowledgeExpired', matchId: match, requestId: request.requestId });
  assert.equal(client.expiryAcknowledgement(match)?.status, 'pending');
  client.acknowledgeExpired(match);
  assert.equal(socket.sent.filter(message => message.type === 'acknowledgeExpired').length, 1);

  socket.reply({ type: 'error', code: 'PERSISTENCE_FAILED', requestId: request.requestId });
  assert.equal(client.expiryAcknowledgement(match)?.error, 'PERSISTENCE_FAILED');
  client.acknowledgeExpired(match);
  assert.deepEqual(socket.sent.at(-1), request);
  const reconnected = await connect();
  assert.equal(client.expiryAcknowledgement(match)?.error, 'ACKNOWLEDGEMENT_OUTCOME_UNKNOWN');
  assert.ok(reconnected.sent.every(message => message.type !== 'acknowledgeExpired'));
  client.acknowledgeExpired(match);
  assert.deepEqual(reconnected.sent.at(-1), request);
  reconnected.reply({ type: 'acknowledgeExpired', code: 'ACCEPTED', matchId: match, requestId: request.requestId });
  assert.equal(client.expiryAcknowledgement(match)?.status, 'accepted');
  assert.equal(client.pending?.request.requestId, gameplay);
  assert.equal(storageData.size, 1);

  const opponent = await connect(false, 'bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb');
  assert.equal(client.expiryAcknowledgement(match), undefined);
  client.acknowledgeExpired(match);
  assert.notEqual(opponent.sent.at(-1).requestId, request.requestId);
});

test('expired match acknowledgement rejects a reply for a different match', async () => {
  const { client, connect, events } = fixture();
  const socket = await connect();
  client.acknowledgeExpired(match);
  socket.reply({ type: 'acknowledgeExpired', code: 'ACCEPTED', matchId: account, requestId: socket.sent.at(-1).requestId });
  assert.equal(socket.closed, true);
  assert.equal(events.at(-1).code, 'INVALID_RESPONSE');
  assert.equal(client.expiryAcknowledgement(match)?.status, 'failed');
});

test('preparation notification reloads only the selected match and preserves an uncertain mutation', async () => {
  const { client, connect, events } = fixture(); const socket = await connect();
  const created = client.request('preparedMatch', { operation: 'create' }, true);
  socket.reply({ ...prepared, requestId: created });
  const pendingId = client.request('preparedMatch', { operation: 'activate', matchId: match, expectedRevision: 2 }, true);
  const count = socket.sent.length;
  socket.reply({ type: 'preparationChanged', requestId: null, code: 'ACCEPTED', matchId: account });
  assert.equal(socket.sent.length, count);
  socket.reply({ type: 'preparationChanged', requestId: null, code: 'ACCEPTED', matchId: match });
  const load = socket.sent.at(-1);
  assert.equal(load.type, 'preparedMatch'); assert.equal(load.operation, 'load'); assert.equal(load.matchId, match);
  socket.reply({ type: 'preparationChanged', requestId: null, code: 'ACCEPTED', matchId: match });
  assert.equal(socket.sent.length, count + 1, 'Coalesce notices while a fresh read is outstanding');
  socket.reply({ ...prepared, requestId: load.requestId, document: { ...prepared.document, lifecycle: 'ACTIVATED', documentVersion: 3, away: { ...member, role: 'away' } } });
  assert.equal(events.at(-1).document.lifecycle, 'ACTIVATED');
  assert.equal(client.pending?.request.requestId, pendingId, 'A notification/read must not acknowledge an uncertain activation');
});

test('preparation selection reloads on reconnect but is removed when opening another game view', async () => {
  const { client, connect } = fixture(); const socket = await connect();
  socket.reply({ ...prepared, requestId: client.request('preparedMatch', { operation: 'create' }, true) });
  const reconnected = await connect();
  assert.equal(reconnected.sent.at(-1).operation, 'load'); assert.equal(reconnected.sent.at(-1).type, 'preparedMatch');
  client.open(match, true); const count = reconnected.sent.length;
  reconnected.reply({ type: 'preparationChanged', requestId: null, code: 'ACCEPTED', matchId: match });
  assert.equal(reconnected.sent.length, count);
  socket.reply({ type: 'preparationChanged', requestId: null, code: 'ACCEPTED', matchId: match });
  assert.equal(reconnected.sent.length, count);
});

for (const type of ['coachOffer', 'coachReceipt']) test(`a restored lobby concession settles from a duplicate ${type}`, async () => {
  const { client, connect } = fixture(new Map(), undefined, false, 'preparation'); const socket = await connect(true, account, true);
  socket.reply({ ...prepared, requestId: client.request('preparedMatch', { operation: 'load', matchId: match }) });
  const status = client.open(account, false, true);
  socket.reply({ type: 'setupState', requestId: status, code: 'ACCEPTED', coachChanges: true,
    duplicate: false, state: { ...state, matchId: account, callerRole: 'home' } });
  assert.equal(socket.sent.some(r => r.type === 'matchTranscript'), false);
  const pending = client.request('setup', { operation: 'concede', matchId: account, expectedRevision: 1 }, true);
  const restore = client.restorePreparation(match);
  socket.reply({ ...prepared, requestId: restore });
  socket.reply({ type: 'preparationChanged', requestId: null, code: 'ACCEPTED', matchId: match });
  assert.equal(socket.sent.at(-1).matchId, match);
  assert.equal(socket.sent.at(-1).type, 'preparedMatch');
  assert.equal(client.pending?.request.requestId, pending);
  const latest = await connect(true, account, true);
  assert.equal(latest.sent.at(-1).matchId, match);
  assert.equal(latest.sent.at(-1).type, 'preparedMatch');
  client.retry();
  assert.equal(latest.sent.at(-1).requestId, pending);
  const count = latest.sent.length;
  if (type === 'coachOffer') {
    latest.reply({ type: 'coachRecord', code: 'ACCEPTED', requestId: null, matchId: account,
      record: { index: 2, revision: 2, actor: 'home', kind: 'FULL_TIME', at: 1, decision: { operation: 'concede' }, native: [] } });
    latest.reply({ type, requestId: pending, code: 'ACCEPTED', duplicate: true, role: 'home', matchId: account, revision: 2, patch: null });
  } else latest.reply({ type, requestId: pending, code: 'ACCEPTED' });
  assert.equal(latest.closed, false);
  assert.equal(client.pending, null);
  assert.equal(latest.sent.length, count, 'The lobby needs no match repair after acceptance');
});

test('a play retry after a failed reconnect load settles and a superseded repair reply is ignored', async () => {
  const { client, connect } = fixture(new Map(), { matchId: match, watch: false }, false, 'play');
  await connect(true, account, true);
  const pending = client.request('setup', { operation: 'concede', matchId: match, expectedRevision: 2 }, true);
  const socket = await connect(true, account, true);
  socket.reply({ type: 'error', requestId: socket.sent.at(-1).requestId, code: 'PERSISTENCE_FAILED' });
  client.retry();
  socket.reply({ type: 'coachOffer', code: 'ACCEPTED', duplicate: true, role: 'home', matchId: match,
    revision: 3, patch: null, requestId: pending });
  assert.equal(client.pending, null);
  const repair = socket.sent.at(-1);
  assert.equal(repair.operation, 'load');
  client.restorePreparation(account);
  socket.reply({ type: 'setupState', requestId: repair.requestId, code: 'ACCEPTED', duplicate: false,
    coachChanges: true, state: { ...state, revision: 3, callerRole: 'home' } });
  assert.equal(socket.closed, false);
  assert.equal(client.state, null);
});

for (const code of ['RECOVERY_CORRUPT', 'SNAPSHOT_UNSUPPORTED']) {
  test(`a retained action settles from its receipt and stops repair after ${code}`, async t => {
    t.mock.timers.enable({ apis: ['setTimeout'] });
    const { client, connect, events } = fixture(new Map(), { matchId: match, watch: false }, false, 'play');
    await connect(true, account, true);
    const pending = client.request('setup', { operation: 'action', matchId: match, expectedRevision: 2, actionId: 'move' }, true);
    const socket = await connect(true, account, true);
    socket.reply({ type: 'setupState', requestId: socket.sent.at(-1).requestId, code, duplicate: false, state: null });
    client.retry();
    assert.equal(socket.sent.at(-1).requestId, pending);
    socket.reply({ type: 'coachReceipt', requestId: pending, code: 'ACCEPTED' });
    assert.equal(client.pending, null);
    const repair = socket.sent.at(-1);
    assert.equal(repair.operation, 'load');
    socket.reply({ type: 'setupState', requestId: repair.requestId, code, duplicate: false, state: null });
    assert.equal(events.at(-1).code, code);
    const sent = socket.sent.length;
    t.mock.timers.tick(30_000);
    assert.equal(socket.sent.length, sent);
    assert.equal(socket.closed, false);
    client.disconnect();
  });
}

test('a superseded preparation read cannot clear the match selected for concession', async () => {
  const { client, connect } = fixture(); const socket = await connect();
  const preparation = client.request('preparedMatch', { operation: 'load', matchId: match });
  const native = client.open(account, false);
  socket.reply({ ...prepared, requestId: preparation });
  socket.reply({ type: 'setupState', code: 'ACCEPTED', requestId: native, duplicate: false,
    state: { ...state, matchId: account, callerRole: 'home' } });
  assert.equal(socket.closed, false);
  assert.equal(client.state?.matchId, account);
});

test('private response fields fail closed without rendering, logging or erasing uncertain intent', async () => {
  const { client, connect, events, storageData } = fixture(); const socket = await connect();
  const requestId = client.request('preparedMatch', { operation: 'create' }, true);
  socket.reply({ ...prepared, requestId, email: 'private-sentinel@example.invalid' });
  assert.equal(socket.closed, true); assert.equal(client.state, null); assert.equal(client.accountId, '');
  assert.ok(client.pending); assert.ok(storageData.has(v2PendingKey));
  assert.equal(events.at(-1).code, 'INVALID_RESPONSE');
  assert.equal(JSON.stringify(events).includes('private-sentinel'), false);
});

test('watch and player loads reject a recipient role inconsistent with their subscription', async () => {
  for (const watch of [true, false]) {
    const { client, connect, events } = fixture(); const socket = await connect();
    const requestId = client.open(match, watch);
    socket.reply({ type: 'setupState', code: 'ACCEPTED', requestId, duplicate: false,
      state: { ...state, callerRole: watch ? 'home' : 'spectator' } });
    assert.equal(socket.closed, true); assert.equal(client.state, null);
    assert.equal(events.at(-1).code, 'INVALID_RESPONSE');
  }
});

test('foreign saved-team content is rejected even on uncertain save responses', async () => {
  for (const code of ['OK', 'SAVE_OUTCOME_UNKNOWN']) {
    const { client, connect, events } = fixture(); const socket = await connect();
    const requestId = client.request('savedTeam', { operation: 'create' }, true);
    socket.reply({ type: 'savedTeam', requestId, code, document: { formatVersion: 2, owner: { namespace: 'account', subject: match } },
      versionStatus: 'CURRENT', validation: null, teams: [] });
    assert.equal(socket.closed, true); assert.ok(client.pending);
    assert.equal(events.at(-1).code, 'INVALID_RESPONSE');
    assert.ok(events.every(message => message.type !== 'savedTeam'));
  }
});

test('participant result reads retain match correlation and reject foreign replay content', async () => {
  const metadata = { formatVersion: 4, engineVersion: 'ffb-3.4.0-bb2025-m3d.1', ruleset: 'BB2025', catalogVersion: 'bb2025-human-2026-09-08.1',
    presetId: 'human-exhibition-1150', presetVersion: 'bb2025-human-2026-09-08.1', matchId: match, homeScore: 1, awayScore: 0, finalRevision: 2, eventCount: 3 };
  const accepted = fixture(); const socket = await accepted.connect();
  const requestId = accepted.client.request('matchResult', { operation: 'load', matchId: match });
  socket.reply({ type: 'matchResult', requestId, code: 'ACCEPTED', result: metadata, event: null });
  assert.equal(accepted.events.at(-1).result.matchId, match);
  const foreign = fixture(); const other = await foreign.connect();
  const foreignId = foreign.client.request('matchResult', { operation: 'load', matchId: match });
  other.reply({ type: 'matchResult', requestId: foreignId, code: 'ACCEPTED', result: { ...metadata, matchId: account }, event: null });
  assert.equal(other.closed, true); assert.equal(foreign.events.at(-1).code, 'INVALID_RESPONSE');
});

test('completed result can page its public transcript without a live watch selection', async () => {
  const { client, connect, events } = fixture(); const socket = await connect();
  const requestId = client.request('matchTranscript', { matchId: match, from: 0, limit: 8 });
  const snapshot = { ...state, revision: 0, callerRole: 'home', prompt: null };
  socket.reply({ type: 'matchTranscript', requestId, code: 'ACCEPTED', matchId: match,
    page: { formatVersion: 2, from: 0, next: 1, total: 1, records: [
      { index: 0, revision: 0, kind: 'START', actor: 'system', at: 100, decision: null, native: [], state: snapshot },
    ] } });
  assert.equal(socket.closed, false);
  assert.equal(events.at(-1).page.records[0].kind, 'START');
});

test('route previews are correlated to the active coach, revision and requested endpoint', async () => {
  const active = { ...state, callerRole: 'home', phase: 'PLAY', actor: 'home', activePlayerId: 'p1',
    players: [{ ...state.players[0], x: 7, y: 7 }] };
  const valid = fixture(); const socket = await valid.connect();
  socket.reply({ type: 'setupState', code: 'ACCEPTED', requestId: valid.client.open(match, false), duplicate: false, state: active });
  const requestId = valid.client.request('routePreview', { matchId: match, expectedRevision: 2, waypoints: [{ x: 8, y: 7 }] });
  const route = { routeVersion: 1, playerId: 'p1', from: { x: 7, y: 7 }, remaining: 8,
    steps: [{ x: 8, y: 7, dodge: 3, rush: 0, reactions: ['Diving Tackle'] }], revision: 2, actor: 'home' };
  socket.reply({ type: 'routePreview', requestId, code: 'ACCEPTED', matchId: match, route });
  assert.deepEqual(valid.events.at(-1).route, route);
  assert.equal(valid.client.pending, null, 'A read-only route forecast does not retain a mutation');

  const foreign = fixture(); const other = await foreign.connect();
  other.reply({ type: 'setupState', code: 'ACCEPTED', requestId: foreign.client.open(match, false), duplicate: false, state: active });
  const foreignId = foreign.client.request('routePreview', { matchId: match, expectedRevision: 2, waypoints: [{ x: 8, y: 7 }] });
  other.reply({ type: 'routePreview', requestId: foreignId, code: 'ACCEPTED', matchId: match,
    route: { ...route, steps: [{ ...route.steps[0], x: 9 }] } });
  assert.equal(other.closed, true);
  assert.equal(foreign.events.at(-1).code, 'INVALID_RESPONSE');

  const watcher = fixture(); await watcher.connect();
  watcher.client.open(match, true);
  assert.throws(() => watcher.client.request('routePreview', { matchId: match, expectedRevision: 2, waypoints: [{ x: 8, y: 7 }] }), /read-only/);
});

test('an expired credential during path preview refreshes the connection and restores the pitch', async () => {
  const active = { ...state, callerRole: 'home', phase: 'PLAY', actor: 'home', activePlayerId: 'p1',
    players: [{ ...state.players[0], x: 7, y: 7 }] };
  const { client, connect, sockets, events } = fixture(new Map(), { matchId: match, watch: false });
  const first = await connect();
  first.reply({ type: 'setupState', code: 'ACCEPTED', requestId: first.sent.at(-1).requestId,
    duplicate: false, state: active });
  const requestId = client.request('routePreview', { matchId: match, expectedRevision: 2,
    waypoints: [{ x: 8, y: 7 }] });
  first.reply({ type: 'error', requestId, code: 'AUTHENTICATION_REQUIRED' });
  assert.equal(sockets.length, 2, 'A preview rejection should refresh authentication without a manual reconnect');
  const renewed = sockets[1];
  await renewed.onopen!();
  renewed.reply({ type: 'authentication', code: 'ACCEPTED', requestId: renewed.sent[0].requestId, accountId: account });
  const load = renewed.sent.find(request => request.type === 'setup' && request.operation === 'load');
  assert.ok(load);
  renewed.reply({ type: 'setupState', code: 'ACCEPTED', requestId: load.requestId, duplicate: false, state: active });
  assert.equal(client.state?.activePlayerId, 'p1');
  assert.equal(events.at(-1).type, 'setupState');
  assert.equal(events.some(message => message.code === 'AUTHENTICATION_REQUIRED'), false);
});

test('a second expiry waits for the throttle and a continuing rejection loop stops without replaying intent', async t => {
  t.mock.timers.enable({ apis: ['Date', 'setTimeout'], now: 100_000 });
  const { client, connect, sockets, events, storageData } = fixture(new Map(), { matchId: match, watch: false });
  const first = await connect();
  const requestId = client.request('setup', { matchId: match, operation: 'action', expectedRevision: 2,
    actionId: 'move-p1' }, true);
  first.reply({ type: 'error', requestId, code: 'AUTHENTICATION_REQUIRED' });
  assert.equal(sockets.length, 2);
  assert.equal(client.pending?.request.requestId, requestId);
  assert.ok(storageData.has(v2PendingKey));
  const renewed = sockets[1];
  await renewed.onopen!();
  renewed.reply({ type: 'authentication', code: 'ACCEPTED', requestId: renewed.sent[0].requestId, accountId: account });
  const browse = renewed.sent.find(request => request.type === 'browse');
  renewed.reply({ type: 'error', requestId: browse.requestId, code: 'AUTHENTICATION_REQUIRED' });
  assert.equal(sockets.length, 2, 'Repeated rejection must not cause an authentication loop');
  assert.equal(renewed.closed, false);
  assert.deepEqual(events.at(-1), { type: 'status', code: 'CONNECTING' });
  t.mock.timers.tick(29_999);
  assert.equal(sockets.length, 2);
  t.mock.timers.tick(1);
  assert.equal(sockets.length, 3);
  const last = sockets[2];
  await last.onopen!();
  last.reply({ type: 'authentication', code: 'ACCEPTED', requestId: last.sent[0].requestId, accountId: account });
  assert.equal(last.sent.at(-1).operation, 'load');
  assert.equal(sockets.flatMap(socket => socket.sent).filter(r => r.operation === 'action').length, 1);
  assert.equal(client.recoveryPending, true);
  last.reply({ type: 'error', requestId: null, code: 'AUTHENTICATION_REQUIRED' });
  t.mock.timers.tick(30_000);
  assert.equal(last.closed, true);
  assert.equal(sockets.length, 3);
  assert.equal(client.pending?.request.requestId, requestId);
  assert.equal(events.at(-1).code, 'AUTHENTICATION_REQUIRED');
});

test('spectator chat sends retain uncertain input and accept only the matching public message', async () => {
  const { client, connect, events, storageData } = fixture(new Map(), { matchId: match, watch: true });
  const socket = await connect();
  socket.reply({ type: 'setupState', code: 'ACCEPTED', requestId: socket.sent.at(-1).requestId, duplicate: false, state });
  const requestId = client.request('matchChat', { operation: 'send', matchId: match, text: 'Hello' }, true);
  assert.ok(storageData.has(v2PendingKey));
  const page = { formatVersion: 1, from: 0, next: 1, total: 1, messages: [{ index: 0, at: 1000,
    revision: 2, authorId: account, role: 'spectator', text: 'Hello' }] };
  socket.reply({ type: 'error', requestId, code: 'MATCH_OUTCOME_UNKNOWN' });
  assert.ok(client.pending);
  client.retry();
  socket.reply({ type: 'matchChat', requestId, code: 'ACCEPTED', matchId: match, duplicate: true, page });
  assert.equal(client.pending, null);
  assert.equal(events.at(-1).page.messages[0].text, 'Hello');
  socket.reply({ type: 'matchChat', requestId: null, code: 'ACCEPTED', matchId: match, duplicate: false,
    page: { ...page, from: 1, next: 2, total: 2, messages: [{ ...page.messages[0], index: 1, authorId: 'bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb', role: 'away' }] } });
  assert.equal(events.at(-1).page.messages[0].role, 'away');
  assert.equal(socket.closed, false);
});

test('completed replay can read public chat without an active match selection', async () => {
  const { client, connect, events } = fixture(); const socket = await connect();
  const requestId = client.request('matchChat', { operation: 'load', matchId: match, from: 0, limit: 32 });
  socket.reply({ type: 'matchChat', requestId, code: 'ACCEPTED', matchId: match, duplicate: false,
    page: { formatVersion: 1, from: 0, next: 0, total: 0, messages: [] } });
  assert.equal(socket.closed, false);
  assert.equal(events.at(-1).page.total, 0);
});

test('an opponent preparation response cannot carry a creator invitation', async () => {
  const { client, connect, events } = fixture(); const socket = await connect();
  const requestId = client.request('preparedMatch', { operation: 'load', matchId: match });
  socket.reply({ ...prepared, requestId, callerRole: 'away', invitationCode: 'abcdefghijklmnopqrstuv',
    document: { ...prepared.document, documentVersion: 2, lifecycle: 'AWAITING_SETUP', away: { ...member, role: 'away' } } });
  assert.equal(socket.closed, true); assert.equal(events.at(-1).code, 'INVALID_RESPONSE');
});

test('opponent range reads are role-safe, correlated and cannot acknowledge retained movement', async () => {
  const { client, connect } = fixture(); const socket = await connect();
  const requestId = client.open(match, false);
  const pitch = { ...state, phase: 'PLAY', actor: 'away', callerRole: 'home', players: [
    { ...state.players[0], x: 7, y: 7, state: 'is standing' },
    { ...state.players[0], id: 'p2', role: 'away', x: 9, y: 7, state: 'is standing' },
  ] };
  socket.reply({ type: 'setupState', code: 'ACCEPTED', requestId, duplicate: false, state: pitch });
  const mutation = client.request('setup', { matchId: match, operation: 'movement', expectedRevision: 2,
    playerId: 'p1', kind: 'move', targetPlayerId: null, waypoints: [{ x: 8, y: 7 }] }, true);
  const forecast = client.request('movementRange', { matchId: match, expectedRevision: 2, playerId: 'p2' });
  socket.reply({ type: 'movementRange', requestId: forecast, code: 'ACCEPTED', matchId: match, range: {
    rangeVersion: 2, playerId: 'p2', from: { x: 9, y: 7 }, remaining: 8, normalRemaining: 6, revision: 2,
    normal: [{ x: 10, y: 7 }], full: [{ x: 10, y: 7 }],
  } });
  assert.equal(socket.closed, false);
  assert.equal(client.pending?.request.requestId, mutation);
  const original = socket.sent.find(request => request.requestId === mutation);
  socket.reply({ type: 'error', requestId: mutation, code: 'MATCH_OUTCOME_UNKNOWN' });
  const retry = await connect(); client.retry();
  assert.deepEqual(retry.sent.at(-1), original);
  assert.equal(client.pending?.request.requestId, mutation);
});

test('preactivation Blitz previews bind origin, target, revision and waypoints to the selected coach', async () => {
  for (const invalid of [null, 'revision', 'target', 'origin', 'player', 'waypoint']) {
    const { client, connect, events } = fixture(); const socket = await connect();
    const requestId = client.open(match, false);
    const pitch = { ...state, phase: 'PLAY', actor: 'home', callerRole: 'home', players: [
      { ...state.players[0], x: 7, y: 7, state: 'is standing' },
      { ...state.players[0], id: 'p2', role: 'away', x: 9, y: 7, state: 'is standing' },
      { ...state.players[0], id: 'p3', role: 'away', x: 7, y: 8, state: 'is standing' },
    ] };
    socket.reply({ type: 'setupState', code: 'ACCEPTED', requestId, duplicate: false, state: pitch });
    const preview = client.request('movementPreview', { matchId: match, expectedRevision: 2,
      playerId: 'p1', kind: 'blitz', targetPlayerId: 'p2', waypoints: [{ y: 7, x: 8 }] });
    const route = { routeVersion: 3, playerId: invalid === 'player' ? 'p2' : 'p1',
      from: { x: invalid === 'origin' ? 8 : 7, y: 7 }, remaining: 8,
      revision: invalid === 'revision' ? 1 : 2, actor: 'home',
      steps: [{ x: 8, y: 7, dodge: 0, rush: 0, dodgeModifier: 0, reactions: [], checks: [] }],
    };
    socket.reply({ type: 'movementPreview', requestId: preview, code: 'ACCEPTED', matchId: match,
      plan: { planVersion: 1, kind: 'blitz', targetPlayerId: invalid === 'target' ? 'p3' : 'p2',
        waypoints: [{ x: invalid === 'waypoint' ? 9 : 8, y: 7 }], route } });
    assert.equal(socket.closed, invalid !== null);
    if (invalid) assert.equal(events.at(-1).code, 'INVALID_RESPONSE');
    else assert.equal(events.at(-1).plan.route.playerId, 'p1');
  }
});

  test('Blitz preview may append an approach without replacing the requested waypoint prefix', async () => {
    for (const replacePrefix of [false, true]) {
      const { client, connect, events } = fixture(); const socket = await connect();
      const requestId = client.open(match, false);
      socket.reply({ type: 'setupState', code: 'ACCEPTED', requestId, duplicate: false, state: {
        ...state, phase: 'PLAY', actor: 'home', callerRole: 'home', players: [
          { ...state.players[0], x: 7, y: 7, state: 'is standing' },
          { ...state.players[0], id: 'p2', role: 'away', x: 10, y: 7, state: 'is standing' },
        ] } });
      const preview = client.request('movementPreview', { matchId: match, expectedRevision: 2,
        playerId: 'p1', kind: 'blitz', targetPlayerId: 'p2', waypoints: [{ x: 8, y: 8 }] });
      socket.reply({ type: 'movementPreview', requestId: preview, code: 'ACCEPTED', matchId: match, plan: {
        planVersion: 1, kind: 'blitz', targetPlayerId: 'p2',
        waypoints: [{ x: 8, y: replacePrefix ? 7 : 8 }, { x: 9, y: 7 }], route: {
          routeVersion: 3, playerId: 'p1', from: { x: 7, y: 7 }, remaining: 8, revision: 2, actor: 'home',
          steps: [{ x: 8, y: replacePrefix ? 7 : 8, dodge: 0, rush: 0, dodgeModifier: 0, reactions: [], checks: [] },
            { x: 9, y: 7, dodge: 0, rush: 0, dodgeModifier: 0, reactions: [], checks: [] }],
        } } });
      assert.equal(socket.closed, replacePrefix);
      assert.equal(events.at(-1).type, replacePrefix ? 'error' : 'movementPreview');
    }
  });

  class Socket {
  readyState = 1; sent: any[] = []; closed = false;
  onopen: (() => Promise<void>) | null = null; onmessage: ((event: any) => void) | null = null;
  onclose: (() => void) | null = null; onerror: (() => void) | null = null;
  send(raw: string) { this.sent.push(JSON.parse(raw)); }
  close() { this.closed = true; }
  reply(message: any) { this.onmessage?.({ data: JSON.stringify({ version: 2, ...message }) }); }
}
function fixture(storageData = new Map<string, string>(), initialMatch?: { matchId: string; watch: boolean }, browseOnly = false,
  purpose?: 'preparation' | 'play', token: string | (() => string) = 'secret-bearer') {
  const sockets: Socket[] = []; const events: any[] = [];
  const storage = { getItem: (key: string) => storageData.get(key) ?? null, setItem: (key: string, value: string) => { storageData.set(key, value); }, removeItem: (key: string) => storageData.delete(key) } as Storage;
  const client = new V2Client({ url: 'ws://127.0.0.1/browser/v2', getToken: async () => typeof token === 'string' ? token : token(),
    makeSocket: () => { const socket = new Socket(); sockets.push(socket); return socket as unknown as WebSocket; }, onChange: message => events.push(message), storage, initialMatch, browseOnly, purpose });
  async function connect(liveTranscript = false, accountId = account, coachChanges = false, liveKeyframes = false) {
    client.connect(); const socket = sockets.at(-1)!; await socket.onopen!();
    socket.reply({ type: 'authentication', code: 'ACCEPTED', requestId: socket.sent[0].requestId, accountId,
      ...(liveTranscript ? { liveTranscript: true } : {}), ...(coachChanges ? { coachChanges: true } : {}),
      ...(liveKeyframes ? { liveKeyframes: true } : {}) }); return socket;
  }
  return { client, connect, sockets, events, storageData };
}

test('legacy server live history precedes the state without acknowledging a pending action', async () => {
  const { client, connect, events } = fixture(new Map(), { matchId: match, watch: false }, false, 'play');
  const socket = await connect(true);
  assert.equal(socket.closed, false, 'The negotiated live-delivery channel stays connected');
  assert.equal(socket.sent[0].liveTranscript, true);
  const view = { ...state, revision: 0, callerRole: 'home', prompt: null, actions: [] };
  const push = (revision: number) => socket.reply({ type: 'matchTranscript', requestId: null, code: 'ACCEPTED', matchId: match,
    page: { formatVersion: 2, from: revision, next: revision + 1, total: revision + 1, records: [{
      index: revision, revision, kind: revision ? 'ACTION' : 'START', actor: revision ? 'home' : 'system',
      at: 100 + revision, decision: revision ? { actionId: 'move' } : null, native: [], state: { ...view, revision }
    }] } });
  push(0);
  const load = socket.sent.find(message => message.type === 'setup' && message.operation === 'load')!;
  socket.reply({ type: 'setupState', requestId: load.requestId, code: 'ACCEPTED', duplicate: false, state: view });
  const action = client.request('setup', { matchId: match, operation: 'action', expectedRevision: 0, actionId: 'move' }, true);
  push(1);
  assert.equal(socket.closed, false);
  assert.equal(events.at(-1).type, 'matchTranscript');
  assert.equal(client.pending?.request.requestId, action, 'Public history cannot clear a retained mutation');
  assert.equal(client.state?.revision, 0, 'History is not a state acknowledgement');
  socket.reply({ type: 'setupState', requestId: action, code: 'ACCEPTED', duplicate: false, state: { ...view, revision: 1 } });
  assert.equal(client.pending, null);
  assert.equal(client.state?.revision, 1);
  client.disconnect();
});

test('a legacy server can decline live history without an authentication loop or automatic mutation', async () => {
  const { client, sockets, events } = fixture(new Map(), { matchId: match, watch: false }, false, 'play');
  client.connect(); const socket = sockets.at(-1)!; await socket.onopen!();
  const firstAuth = socket.sent[0]; assert.equal(firstAuth.liveTranscript, true);
  assert.equal(firstAuth.liveKeyframes, true);
  socket.reply({ type: 'error', requestId: firstAuth.requestId, code: 'MALFORMED_MESSAGE' });
  await new Promise(done => setImmediate(done));
  const withoutKeyframes = socket.sent.at(-1);
  assert.equal(withoutKeyframes.liveKeyframes, undefined);
  assert.equal(withoutKeyframes.coachChanges, true);
  socket.reply({ type: 'error', requestId: withoutKeyframes.requestId, code: 'MALFORMED_MESSAGE' });
  await new Promise(done => setImmediate(done));
  const transcriptOnly = socket.sent.at(-1);
  assert.equal(transcriptOnly.liveTranscript, true); assert.equal(transcriptOnly.coachChanges, undefined);
  socket.reply({ type: 'error', requestId: transcriptOnly.requestId, code: 'MALFORMED_MESSAGE' });
  await new Promise(done => setImmediate(done));
  const fallback = socket.sent.at(-1);
  assert.equal(fallback.type, 'authenticate'); assert.equal(Object.hasOwn(fallback, 'liveTranscript'), false);
  assert.notEqual(fallback.requestId, firstAuth.requestId);
  socket.reply({ type: 'authentication', requestId: fallback.requestId, code: 'ACCEPTED', accountId: account });
  assert.equal(socket.closed, false); assert.equal(client.liveTranscript, false);
  assert.equal(socket.sent.filter(message => message.type === 'setup').length, 1);
  assert.equal(socket.sent.filter(message => message.type === 'setup' && message.operation !== 'load').length, 0);
  assert.equal(events.some(message => message.code === 'INVALID_RESPONSE'), false);
  client.disconnect();
});

test('live history rejects unnegotiated, foreign and nonlatest pages while preserving retained action intent', async () => {
  for (const invalid of ['unnegotiated', 'foreign', 'nonlatest']) {
    const { client, connect, storageData } = fixture(new Map(), { matchId: match, watch: false }, false, 'play');
    const socket = await connect(invalid !== 'unnegotiated');
    const mutation = client.request('setup', { matchId: match, operation: 'action', expectedRevision: 0, actionId: 'move' }, true);
    const publicState = { ...state, revision: 0, callerRole: 'home', prompt: null, actions: [],
      matchId: invalid === 'foreign' ? account : match };
    socket.reply({ type: 'matchTranscript', requestId: null, code: 'ACCEPTED', matchId: publicState.matchId,
      page: { formatVersion: 2, from: 0, next: 1, total: invalid === 'nonlatest' ? 2 : 1, records: [{
        index: 0, revision: 0, kind: 'START', actor: 'system', at: 100, decision: null, native: [], state: publicState
      }] } });
    assert.equal(socket.closed, true);
    assert.equal(client.pending?.request.requestId, mutation);
    assert.ok(storageData.has(v2PendingKey));
  }
});

test('the directory requests public details without restoring player intents or reading private teams', async () => {
  const retained = JSON.stringify({ accountId: account, request: { version: 2, type: 'setup', requestId: 'retained', matchId: match, operation: 'action' } });
  const storage = new Map([[v2PendingKey, retained]]);
  const directory = fixture(storage, { matchId: match, watch: false }, true);
  const socket = await directory.connect();
  assert.deepEqual(socket.sent.map(request => request.type), ['authenticate', 'browse']);
  assert.equal(socket.sent[1].includeDetails, true);
  assert.equal(directory.client.pending, null);
  assert.equal(storage.get(v2PendingKey), retained);
});

test('the directory retries legacy browse once and preserves the fallback on refresh and reconnect', async () => {
  const directory = fixture(new Map(), undefined, true);
  let socket = await directory.connect();
  socket.reply({ type: 'error', requestId: socket.sent[1].requestId, code: 'MALFORMED_MESSAGE' });
  assert.deepEqual(socket.sent.map(request => request.type), ['authenticate', 'browse', 'browse']);
  assert.equal(Object.hasOwn(socket.sent[2], 'includeDetails'), false);
  socket.reply({ type: 'browse', requestId: socket.sent[2].requestId, code: 'ACCEPTED', matches: [{ matchId: match, label: 'Home vs Away' }] });
  assert.equal(socket.closed, false);
  assert.equal(directory.events.at(-1).type, 'browse');
  directory.client.request('browse');
  assert.equal(Object.hasOwn(socket.sent.at(-1), 'includeDetails'), false);
  socket = await directory.connect();
  assert.deepEqual(socket.sent.map(request => request.type), ['authenticate', 'browse']);
  assert.equal(Object.hasOwn(socket.sent[1], 'includeDetails'), false);
});

test('a direct spectator match link loads and reconnects through one v2 selection', async () => {
  const { client, connect } = fixture(new Map(), { matchId: match, watch: true });
  let socket = await connect();
  assert.equal(socket.sent.filter(request => request.type === 'watch').length, 1);
  socket.reply({ type: 'setupState', code: 'ACCEPTED', requestId: socket.sent.at(-1).requestId, duplicate: false, state });
  assert.equal(client.state?.callerRole, 'spectator');
  socket = await connect();
  assert.equal(socket.sent.filter(request => request.type === 'watch').length, 1);
  assert.throws(() => client.request('setup', { matchId: match, operation: 'action' }, true), /read-only/);
});

test('a fresh direct coach link loads its existing seat without requiring browser storage', async () => {
  const { client, connect, storageData } = fixture(new Map(), { matchId: match, watch: false });
  const socket = await connect(), load = socket.sent.at(-1);
  assert.equal(load.type, 'setup'); assert.equal(load.operation, 'load'); assert.equal(load.matchId, match);
  assert.equal('role' in load, false); assert.equal('accountId' in load, false);
  socket.reply({ type: 'setupState', requestId: load.requestId, code: 'ACCEPTED', duplicate: false,
    state: { ...state, callerRole: 'away', revision: 42 } });
  assert.equal(client.state?.callerRole, 'away'); assert.equal(client.state?.revision, 42);
  assert.equal(storageData.size, 0); assert.equal(client.pending, null);
});

test('unavailable Firebase token reports a safe authentication error before disconnecting', async () => {
  const socket = new Socket(); const events: any[] = [];
  const client = new V2Client({ url: 'ws://127.0.0.1/browser/v2', getToken: async () => { throw Error('provider detail'); },
    makeSocket: () => socket as unknown as WebSocket, onChange: message => events.push(message) });
  client.connect(); await socket.onopen!();
  assert.equal(socket.closed, true);
  assert.deepEqual(events.slice(1).map(event => event.code), ['CONNECTING', 'AUTHENTICATION_TOKEN_UNAVAILABLE', 'DISCONNECTED']);
});

test('one authenticated socket browses and watches the shared state; spectator commands stay disabled', async () => {
  const { client, connect, sockets, storageData } = fixture(); const socket = await connect();
  assert.equal(sockets.length, 1); assert.deepEqual(socket.sent.slice(1).map(message => message.type), ['browse', 'savedTeam', 'catalog']);
  const requestId = client.open(match, true);
  socket.reply({ type: 'setupState', code: 'ACCEPTED', requestId, duplicate: false, state });
  assert.deepEqual(client.state, state);
  assert.equal(canPlaceReserve(client.state!, 'p1', 3, 4), false);
  assert.throws(() => client.request('setup', { matchId: match, operation: 'confirm' }, true), /read-only/);
  assert.equal(storageData.size, 0);
  assert.throws(() => decodeSetupStateValue(state)); // v1 does not silently accept the v2 seat value.
});

for (const refusal of [
  { type: 'error', code: 'MATCH_OUTCOME_UNKNOWN' },
  { type: 'setupState', code: 'PERSISTENCE_FAILED', duplicate: false, state: null },
]) test(`${refusal.code} retains the player intent for one explicit retry after reconnect`, async () => {
  const { client, connect, storageData } = fixture(); let socket = await connect();
  let requestId = client.open(match, false);
  socket.reply({ type: 'setupState', code: 'ACCEPTED', requestId, duplicate: false, state: { ...state, callerRole: 'home' } });
  const intent = { matchId: match, operation: 'confirm', expectedRevision: 2 };
  requestId = client.request('setup', intent, true); const original = socket.sent.at(-1);
  assert.ok(storageData.has(v2PendingKey)); assert.ok(!storageData.get(v2PendingKey)!.includes('secret-bearer'));
  socket.reply({ ...refusal, requestId });
  assert.deepEqual(client.pending?.request, original);
  assert.deepEqual(JSON.parse(storageData.get(v2PendingKey)!).request, original);
  socket = await connect(); assert.equal(socket.sent.filter(message => message.operation === 'confirm').length, 0);
  client.retry();
  assert.deepEqual(socket.sent.filter(message => message.operation === 'confirm'), [original]);
  socket.reply({ type: 'setupState', requestId, code: 'ACCEPTED', duplicate: true, state: { ...state, revision: 3, callerRole: 'home' } });
  assert.equal(client.pending, null); assert.equal(storageData.size, 0);
});

test('the accepted final action shows full time and acknowledges the retained intent', async () => {
  const { client, connect, storageData } = fixture();
  const socket = await connect();
  const actionId = '2:end-turn';
  const playing = { ...state, callerRole: 'home', phase: 'PLAY', prompt: null, turnMode: 'REGULAR', half: 2,
    actions: [{ id: actionId, kind: 'endTurn', label: 'End Turn', actor: 'home' }] };
  const load = client.open(match, false);
  socket.reply({ type: 'setupState', requestId: load, code: 'ACCEPTED', duplicate: false, state: playing });
  assert.deepEqual(client.state, playing);
  const requestId = client.request('setup', { matchId: match, operation: 'action', actionId, expectedRevision: 2 }, true);
  assert.equal(client.pending?.request.requestId, requestId);
  const fullTime = { ...playing, revision: 3, phase: 'FULL_TIME', turnMode: 'END_GAME', actions: [] };
  socket.reply({ type: 'setupState', requestId, code: 'ACCEPTED', duplicate: false, state: fullTime });
  assert.deepEqual(client.state, fullTime);
  assert.equal(client.pending, null);
  assert.equal(storageData.has(v2PendingKey), false);
});

test('the waiting coach receives full time from an unsolicited setup broadcast', async () => {
  const { client, connect, events } = fixture();
  const socket = await connect();
  const playing = { ...state, callerRole: 'away', phase: 'PLAY', prompt: null, turnMode: 'REGULAR', half: 2 };
  const load = client.open(match, false);
  socket.reply({ type: 'setupState', requestId: load, code: 'ACCEPTED', duplicate: false, state: playing });
  assert.deepEqual(client.state, playing);
  const fullTime = { ...playing, revision: 3, phase: 'FULL_TIME', turnMode: 'END_GAME' };
  socket.reply({ type: 'setupState', requestId: null, code: 'ACCEPTED', duplicate: false, state: fullTime });
  assert.deepEqual(client.state, fullTime);
  assert.equal(events.at(-1).state.phase, 'FULL_TIME');
  assert.equal(events.at(-1).requestId, null);
});

test('only an accepted action with an advanced revision is available for Last used', async () => {
  const { client, connect } = fixture(); const socket = await connect();
  const load = client.open(match, false);
  socket.reply({ type: 'setupState', code: 'ACCEPTED', requestId: load, duplicate: false, state: { ...state, callerRole: 'home' } });
  const rejected = client.request('setup', { matchId: match, operation: 'action', actionId: '2:declareFoul-p1', expectedRevision: 2 }, true);
  socket.reply({ type: 'setupState', requestId: rejected, code: 'STALE_REVISION', duplicate: false, state: null });
  assert.equal(client.lastAcceptedActionId, null);
  const accepted = client.request('setup', { matchId: match, operation: 'action', actionId: '2:declareFoul-p1', expectedRevision: 2 }, true);
  socket.reply({ type: 'setupState', requestId: accepted, code: 'ACCEPTED', duplicate: false, state: { ...state, revision: 3, callerRole: 'home' } });
  assert.equal(client.lastAcceptedActionId, '2:declareFoul-p1');
});

test('retired sockets and foreign match responses cannot clear retained intent', async () => {
  const { client, connect, storageData } = fixture(); const old = await connect();
  const requestId = client.request('preparedMatch', { operation: 'activate', matchId: match, expectedRevision: 2 }, true);
  const latest = await connect();
  old.reply({ type: 'preparedMatch', requestId, code: 'ACCEPTED' }); assert.ok(client.pending);
  const load = client.open(match, true);
  latest.reply({ type: 'setupState', code: 'ACCEPTED', requestId: load, state: { ...state, matchId: account } });
  assert.equal(client.accountId, ''); assert.equal(client.state, null); assert.ok(storageData.has(v2PendingKey));
});

test('authentication failure and replaced connection clear visible state', async () => {
  const { client, connect } = fixture(); const socket = await connect();
  const id = client.open(match, true); socket.reply({ type: 'setupState', code: 'ACCEPTED', requestId: id, duplicate: false, state });
  socket.reply({ type: 'error', code: 'CONNECTION_REPLACED', requestId: null });
  assert.equal(client.state, null); assert.equal(client.accountId, ''); assert.ok(socket.closed);
});

test('wrong response family and malformed preparation cannot acknowledge a retained mutation', async () => {
  for (const type of ['browse', 'preparedMatch']) {
    const { client, connect, storageData } = fixture(); const socket = await connect();
    const requestId = client.request('preparedMatch', { operation: 'activate', matchId: match, expectedRevision: 2 }, true);
    socket.reply({ type, code: 'ACCEPTED', requestId, matches: [], document: { matchId: match } });
    assert.equal(client.accountId, ''); assert.ok(client.pending); assert.ok(storageData.has(v2PendingKey));
  }
});

test('page reload recovers the pending player selection before an explicit exact retry', async () => {
  const first = fixture(); const originalSocket = await first.connect();
  first.client.request('setup', { matchId: match, operation: 'confirm', expectedRevision: 2 }, true);
  const original = originalSocket.sent.at(-1);
  const reloaded = fixture(first.storageData, { matchId: match, watch: false }); const socket = await reloaded.connect();
  assert.equal(socket.sent.at(-1).operation, 'load');
  assert.equal(socket.sent.filter(request => request.operation === 'confirm').length, 0);
  reloaded.client.retry(); assert.deepEqual(socket.sent.at(-1), original);
  socket.reply({ type: 'setupState', requestId: original.requestId, code: 'ACCEPTED', duplicate: true, state: { ...state, callerRole: 'home' } });
  assert.equal(reloaded.client.pending, null); assert.equal(reloaded.client.state?.matchId, match);
});


for (const watch of [false, true]) test(`delayed publication keeps the ${watch ? 'spectator' : 'coach'} board and reloads without replaying intent`, async () => {
  const { client, connect } = fixture(); const socket = await connect();
  const requestId = client.open(match, watch);
  const view = { ...state, callerRole: watch ? 'spectator' : 'home' };
  socket.reply({ type: 'setupState', requestId, code: 'ACCEPTED', duplicate: false, state: view });
  const intent = watch ? null : client.request('setup', { operation: 'confirm', matchId: match, expectedRevision: 2 }, true);
  const board = client.state, count = socket.sent.length;
  const notice = { type: 'publicationDelayed', requestId: null, code: 'PUBLICATION_DELAYED', matchId: match, family: 'STATE' };
  socket.reply({ ...notice, matchId: account }); assert.equal(socket.sent.length, count);
  socket.reply(notice); socket.reply(notice);
  assert.equal(socket.closed, false); assert.equal(client.state, board);
  assert.equal(socket.sent.length, count + 1, 'Duplicate notices coalesce while the fresh read is pending');
  const load = socket.sent.at(-1);
  assert.equal(load.type, watch ? 'watch' : 'setup'); assert.equal(load.operation, watch ? undefined : 'load');
  socket.reply({ type: 'setupState', requestId: load.requestId, code: 'ACCEPTED', duplicate: false, state: { ...view, revision: 3 } });
  assert.equal(client.state?.revision, 3); assert.equal(client.pending?.request.requestId ?? null, intent);
  socket.reply(notice);
  socket.reply({ type: 'error', requestId: socket.sent.at(-1).requestId, code: 'VIEW_UNAVAILABLE' });
  assert.equal(client.state, null, 'Actual access denial still clears the board');
  assert.equal(client.pending?.request.requestId ?? null, intent);
});

test('delayed preparation reloads once and delayed chat notifies only its selected view', async () => {
  const { client, connect, events } = fixture(); const socket = await connect();
  socket.reply({ ...prepared, requestId: client.request('preparedMatch', { operation: 'create' }, true) });
  const notice = { type: 'publicationDelayed', requestId: null, code: 'PUBLICATION_DELAYED', matchId: match, family: 'PREPARATION' };
  const count = socket.sent.length; socket.reply(notice); socket.reply(notice);
  assert.equal(socket.sent.length, count + 1); assert.equal(socket.sent.at(-1).type, 'preparedMatch');
  client.open(match, true);
  const before = events.length;
  socket.reply({ ...notice, family: 'CHAT', matchId: account }); assert.equal(events.length, before);
  socket.reply({ ...notice, family: 'CHAT' }); assert.equal(events.at(-1).family, 'CHAT');
});

test('publication recovery rejects malformed or private notification fields', async () => {
  for (const corrupt of [{ family: 'UNKNOWN' }, { requestId: 'forged' }, { code: 'ACCEPTED' }, { matchId: 'invalid' }, { privateGrant: 'sentinel' }]) {
    const { client, connect, events } = fixture(); const socket = await connect(); client.open(match, true);
    socket.reply({ type: 'publicationDelayed', requestId: null, code: 'PUBLICATION_DELAYED', matchId: match, family: 'STATE', ...corrupt });
    assert.equal(socket.closed, true); assert.equal(events.at(-1).code, 'INVALID_RESPONSE');
    assert.equal(JSON.stringify(events).includes('sentinel'), false);
  }
});


test('lobby throttling keeps selection and intent, coalesces refreshes and spaces both read types', async t => {
  t.mock.timers.enable({ apis: ['setTimeout'] });
  let now = 0; t.mock.method(performance, 'now', () => now);
  const { client, connect, events } = fixture(); const socket = await connect();
  const browse = socket.sent.find(request => request.type === 'browse');
  socket.reply({ type: 'browse', requestId: browse.requestId, code: 'ACCEPTED', matches: [] });
  const watch = client.open(match, true);
  socket.reply({ type: 'setupState', requestId: watch, code: 'ACCEPTED', duplicate: false, state });
  const retained = client.state;
  const mutation = client.request('preparedMatch', { operation: 'create' }, true);
  const read = client.request('currentMatches', { after: null });
  socket.reply({ type: 'error', requestId: read, code: 'RATE_LIMITED' });
  assert.equal(socket.closed, false); assert.equal(client.pending?.request.requestId, mutation);
  assert.equal(events.at(-1).code, 'RATE_LIMITED'); assert.equal(client.state, retained, 'Throttling preserves the selected board');
  const sent = socket.sent.length;
  const queued = client.request('currentMatches', { after: null });
  for (let repeat = 0; repeat < 50; repeat++) assert.equal(client.request('currentMatches', { after: null }), queued);
  client.request('browse'); assert.equal(socket.sent.length, sent);
  now = 1999; t.mock.timers.tick(1999); assert.equal(socket.sent.length, sent);
  now = 2000; t.mock.timers.tick(1); assert.equal(socket.sent.length, sent + 1);
  now = 4000; t.mock.timers.tick(2000); assert.equal(socket.sent.length, sent + 2);
  client.disconnect(); now = 6000; t.mock.timers.tick(2000); assert.equal(socket.sent.length, sent + 2);
  const reconnect = await connect();
  assert.equal(reconnect.sent.some(request => request.type === 'browse'), true, 'Reconnect starts with a fresh burst');
});


test('lobby coalescing preserves cursors, detail modes and queued response correlation', async () => {
  const { client, connect } = fixture(); const socket = await connect();
  const initial = socket.sent.find(request => request.type === 'browse');
  socket.reply({ type: 'browse', requestId: initial.requestId, code: 'ACCEPTED', matches: [] });
  const page = client.request('currentMatches', { after: match });
  const refresh = client.request('currentMatches', { after: null });
  assert.notEqual(page, refresh);
  assert.equal(client.request('currentMatches', { after: null }), refresh);
  assert.equal(socket.sent.at(-1).requestId, page, 'Different cursor waits for the prior page');
  socket.reply({ type: 'currentMatches', requestId: page, code: 'ACCEPTED', matches: [], next: null });
  assert.equal(socket.sent.at(-1).requestId, refresh); assert.equal(socket.sent.at(-1).after, null);
  socket.reply({ type: 'currentMatches', requestId: refresh, code: 'ACCEPTED', matches: [], next: null });
  const detailed = client.request('browse', { includeDetails: true });
  const plain = client.request('browse'); assert.notEqual(detailed, plain);
  assert.equal(socket.sent.at(-1).requestId, detailed);
  socket.reply({ type: 'browse', requestId: detailed, code: 'ACCEPTED', matches: [] });
  assert.equal(socket.sent.at(-1).requestId, plain); assert.equal(socket.sent.at(-1).includeDetails, undefined);
  client.disconnect();
});

test('an accepted lobby read ends the shared throttle cooldown', async t => {
  t.mock.timers.enable({ apis: ['setTimeout'] });
  let now = 0; t.mock.method(performance, 'now', () => now);
  const { client, connect } = fixture(); const socket = await connect();
  const initial = socket.sent.find(request => request.type === 'browse');
  socket.reply({ type: 'error', requestId: initial.requestId, code: 'RATE_LIMITED' });
  const refresh = client.request('browse'); const count = socket.sent.length;
  now = 2000; t.mock.timers.tick(2000); assert.equal(socket.sent.length, count + 1);
  socket.reply({ type: 'browse', requestId: refresh, code: 'ACCEPTED', matches: [] });
  const next = client.request('currentMatches', { after: null });
  assert.equal(socket.sent.at(-1).requestId, next, 'Successful read restores immediate admission');
  client.disconnect();
});


test('acceptance preserves another read waiting for the shared bucket refill', async t => {
  t.mock.timers.enable({ apis: ['setTimeout'] });
  let now = 0; t.mock.method(performance, 'now', () => now);
  const { client, connect } = fixture(); const socket = await connect();
  const browse = socket.sent.find(request => request.type === 'browse');
  const inventory = client.request('currentMatches', { after: null });
  socket.reply({ type: 'error', requestId: inventory, code: 'RATE_LIMITED' });
  const retry = client.request('currentMatches', { after: null }); const count = socket.sent.length;
  socket.reply({ type: 'browse', requestId: browse.requestId, code: 'ACCEPTED', matches: [] });
  assert.equal(socket.sent.length, count, 'An older accepted read cannot release a queued refill');
  now = 1999; t.mock.timers.tick(1999); assert.equal(socket.sent.length, count);
  now = 2000; t.mock.timers.tick(1);
  assert.equal(socket.sent.length, count + 1); assert.equal(socket.sent.at(-1).requestId, retry);
  socket.reply({ type: 'currentMatches', requestId: retry, code: 'ACCEPTED', matches: [], next: null });
  const next = client.request('browse');
  assert.equal(socket.sent.at(-1).requestId, next, 'Spacing ends when the queued reads complete');
  now = 30000; t.mock.timers.tick(28000);
  assert.equal(socket.sent.filter(request => request.requestId === retry).length, 1);
  client.disconnect();
});

test('gameplay responses leave queued lobby timers alone', async t => {
  t.mock.timers.enable({ apis: ['setTimeout'] });
  let now = 0; t.mock.method(performance, 'now', () => now);
  const { client, connect } = fixture(); const socket = await connect();
  const browse = socket.sent.find(request => request.type === 'browse');
  socket.reply({ type: 'error', requestId: browse.requestId, code: 'RATE_LIMITED' });
  const queued = client.request('browse');
  const timer = t.mock.method(globalThis, 'setTimeout');
  const load = client.open(match, true);
  socket.reply({ type: 'setupState', requestId: load, code: 'ACCEPTED', duplicate: false, state });
  assert.equal(timer.mock.callCount(), 0, 'Gameplay must not re-arm lobby timers');
  now = 2000; t.mock.timers.tick(2000);
  assert.equal(socket.sent.at(-1).requestId, queued);
  client.disconnect();
});

test('opponent and spectator receive live positions without advancing the confirmed revision', async () => {
  for (const watch of [false, true]) {
    const { client, connect } = fixture(new Map(), { matchId: match, watch }, false, 'play');
    const initial = await connect(true);
    const frame = JSON.parse(readFileSync(new URL('./fixtures/m5a-blitz-projections.json', import.meta.url), 'utf8'))[0].actor;
    const base = { ...frame, matchId: match, revision: 2, actor: 'home', callerRole: watch ? 'spectator' : 'away', actions: [],
      phase: 'SETUP', turnMode: 'SETUP', activePlayerId: null, prompt: null };
    delete base.playerActionMenu;
    delete base.blockPreview;
    const player = base.players.find((item: any) => item.role === 'home');
    const load = (socket: Socket, value: unknown) => socket.reply({ type: 'setupState', requestId: socket.sent.at(-1).requestId,
      code: 'ACCEPTED', duplicate: false, state: value });
    load(initial, base);
    const staged = { type: 'stagedPlacement', requestId: null, code: 'ACCEPTED', matchId: match, baseRevision: 2,
      stageSeq: 2, players: [{ playerId: player.id, x: 8, y: 7 }], selectedPlayerIds: [] };
    initial.reply(staged);
    assert.equal(client.state?.revision, 2);
    assert.equal(client.state?.players.find(item => item.id === player.id)?.x, 8);
    initial.reply({ ...staged, stageSeq: 1, players: [{ playerId: player.id, x: 7, y: 7 }] });
    assert.equal(client.state?.stageSeq, 2);
    assert.equal(client.state?.players.find(item => item.id === player.id)?.x, 8);

    const live = { ...base, stageSeq: 2, players: client.state?.players };
    client.disconnect();
    const reconnect = await connect(true);
    load(reconnect, live);
    assert.equal(client.state?.stageSeq, 2);
    assert.equal(client.state?.players.find(item => item.id === player.id)?.x, 8);
    reconnect.reply({ type: 'setupState', requestId: null, code: 'ACCEPTED', duplicate: false, state: { ...base, revision: 3 } });
    reconnect.reply({ ...staged, stageSeq: 3 });
    assert.equal(client.state?.revision, 3);
    assert.equal(client.state?.stageSeq, undefined);

    client.disconnect();
    load(await connect(true), base);
    assert.equal(client.state?.revision, 2, 'A restored server opens at the last checkpoint');
    assert.equal(client.state?.players.find(item => item.id === player.id)?.x, player.x);
  }
});

test('every staged kick-off selection updates passive viewers and respects sequence and recovery', async () => {
  for (const watch of [false, true]) for (const event of ['CHARGE', 'QUICK_SNAP', 'SOLID_DEFENCE'] as const) {
    const { client, connect } = fixture(new Map(), { matchId: match, watch }, false, 'play');
    const initial = await connect(true);
    const frame = JSON.parse(readFileSync(new URL('./fixtures/m5a-blitz-projections.json', import.meta.url), 'utf8'))[0].actor;
    const base = { ...frame, matchId: match, revision: 4, actor: 'home', callerRole: watch ? 'spectator' : 'away',
      actions: [], phase: 'PLAY', turnMode: 'KICKOFF', activePlayerId: null, prompt: null,
      kickoff: { version: 1, event, actor: 'home', stage: 'selection', allowed: 2, selected: 0, completed: 0 } };
    const player = base.players.find((item: any) => item.role === 'home');
    const load = (socket: Socket, value: unknown) => socket.reply({ type: 'setupState', requestId: socket.sent.at(-1).requestId,
      code: 'ACCEPTED', duplicate: false, state: value });
    load(initial, base);
    const staged = { type: 'stagedPlacement', requestId: null, code: 'ACCEPTED', matchId: match, baseRevision: 4,
      stageSeq: 1, players: [], selectedPlayerIds: [player.id] };
    initial.reply(staged);
    assert.equal(client.state?.revision, 4);
    assert.equal(client.state?.kickoff?.selected, 1);
    assert.deepEqual(client.state?.kickoff?.participantIds, [player.id]);
    const live = client.state;
    client.disconnect();
    const reconnect = await connect(true);
    load(reconnect, live);
    assert.deepEqual(client.state?.kickoff?.participantIds, [player.id]);
    reconnect.reply({ ...staged, stageSeq: 2, selectedPlayerIds: [] });
    reconnect.reply(staged);
    assert.equal(client.state?.kickoff?.selected, 0);
    assert.deepEqual(client.state?.kickoff?.participantIds, []);
    reconnect.reply({ type: 'setupState', requestId: null, code: 'ACCEPTED', duplicate: false,
      state: { ...base, revision: 5, kickoff: { ...base.kickoff, stage: 'movement', selected: 1, participantIds: [player.id] } } });
    reconnect.reply({ ...staged, stageSeq: 3, selectedPlayerIds: [] });
    const confirmed = client.state;
    reconnect.reply({ ...staged, baseRevision: 5, stageSeq: 4 });
    assert.equal(client.state, confirmed);
    assert.equal(client.state?.revision, 5);
    assert.deepEqual(client.state?.kickoff?.participantIds, [player.id]);
    client.disconnect();
    load(await connect(true), base);
    assert.equal(client.state?.kickoff?.selected, 0);
    assert.equal(client.state?.kickoff?.participantIds, undefined);
  }
});

test('staged selection ignores local stage mismatches and rejects malformed frames', () => {
  const frame = JSON.parse(readFileSync(new URL('./fixtures/m5a-blitz-projections.json', import.meta.url), 'utf8'))[0].actor;
  const base = decodeSetupStateValue({ ...frame, matchId: match, revision: 4, actor: 'home', actions: [], turnMode: 'KICKOFF',
    activePlayerId: null, kickoff: { version: 1, event: 'QUICK_SNAP', actor: 'home', stage: 'selection', allowed: 1,
      selected: 0, completed: 0 } }, true);
  const stage = { matchId: match, baseRevision: 4, stageSeq: 1, players: [] };
  const home = base.players.find(player => player.role === 'home')!.id;
  const away = base.players.find(player => player.role === 'away')!.id;
  assert.equal(applyStagedPlacement(base, { ...stage, selectedPlayerIds: [away] }), base);
  const finalRevision = 2_147_483_646;
  const placement = { ...stage, baseRevision: finalRevision, selectedPlayerIds: [home] };
  assert.equal(applyStagedPlacement({ ...base, revision: finalRevision }, placement).stageSeq, 1);
  assert.throws(() => applyStagedPlacement(base, { ...placement, baseRevision: finalRevision + 1 }));
  const second = { ...base.players.find(player => player.id === home)!, id: 'second-home-player' };
  const team = { ...base, players: [...base.players, second] };
  assert.equal(applyStagedPlacement(team, { ...stage, selectedPlayerIds: [home, second.id] }), team);
  const movement = { ...base, kickoff: { ...base.kickoff!, stage: 'movement' as const } };
  assert.equal(applyStagedPlacement(movement, { ...stage, selectedPlayerIds: [home] }), movement);
  assert.throws(() => applyStagedPlacement(base, { ...stage, selectedPlayerIds: [home, home] }), /Invalid staged placement/);
  assert.throws(() => applyStagedPlacement(movement, { ...stage, selectedPlayerIds: [42] }), /Invalid text/);
  assert.throws(() => applyStagedPlacement(movement, { ...stage, selectedPlayerIds: [home],
    players: [{ playerId: home, x: 100, y: 2 }] }));
});

test('a correlated history read seeks and continues with the shared reducer', async () => {
  const { client, connect, events } = fixture();
  const socket = await connect();
  const source = JSON.parse(readFileSync(new URL('./fixtures/match-format-4.json', import.meta.url), 'utf8'));
  const matchId = source.start.matchId;
  const initial = { matchId, view: null, status: null };
  const seek = client.readMatchRecords(initial, 1, 1);
  assert.throws(() => client.readMatchRecords(initial, 0), /already in progress/);
  assert.equal(socket.sent.at(-1).requestId, seek);
  assert.equal(socket.sent.at(-1).target, 1);
  const reply = { type: 'matchRecordPage', code: 'ACCEPTED', matchId };
  socket.reply({ ...reply, requestId: seek, page: { formatVersion: 4, from: 1, next: 2, total: 2,
    keyframe: source.initialKeyframe, records: [source.turn] } });
  const history = events.at(-1).history;
  assert.deepEqual(history.views, [source.initialKeyframe.view, source.after]);
  const next = client.readMatchRecords(history.match);
  assert.equal(socket.sent.at(-1).from, 2);
  socket.reply({ ...reply, requestId: next, page: { formatVersion: 4, from: 2, next: 2, total: 2, records: [] } });
  assert.deepEqual(events.at(-1).history.views, []);
  const wrong = client.readMatchRecords(initial, 0);
  socket.reply({ ...reply, requestId: wrong, matchId: match, page: {} });
  assert.equal(events.at(-1).code, 'INVALID_RESPONSE');
});

test('negotiating coach changes keeps full-state behavior until a match enables it', async () => {
  const { client, connect } = fixture(new Map(), { matchId: match, watch: false }, false, 'play');
  const socket = await connect(true, account, true);
  const load = socket.sent.find(request => request.operation === 'load');
  const initial = { ...state, callerRole: 'home' };
  socket.reply({ type: 'setupState', requestId: load.requestId, code: 'ACCEPTED', duplicate: false, state: initial });
  assert.equal(client.coachChanges, false);
  assert.equal(client.playbackBaseline, null);
  const move = client.request('setup', { operation: 'concede', matchId: match, expectedRevision: 2 }, true);
  socket.reply({ type: 'setupState', requestId: move, code: 'ACCEPTED', duplicate: false,
    state: { ...initial, revision: 3, phase: 'FULL_TIME' } });
  assert.equal(client.pending, null);
  assert.equal(client.state?.revision, 3);
  assert.equal(socket.sent.filter(request => request.operation === 'load').length, 1);
  assert.equal(socket.sent.some(request => request.type === 'matchTranscript'), false);
  client.disconnect();
});

async function liveKeyframeMatch(watch: boolean, revision: number) {
  const { client, connect, events } = fixture(new Map(), { matchId: match, watch }, false, 'play');
  const socket = await connect(true, account, !watch, true);
  const base = { ...state, revision: revision - 1, prompt: null, callerRole: 'home' };
  const record = { revision: base.revision, index: base.revision, actor: 'home', at: 1,
    decision: { operation: 'action' }, kind: 'ACTION', native: [] };
  const load = socket.sent.find(request => request.type === 'watch' || request.operation === 'load');
  const role = watch ? 'spectator' : 'home';
  socket.reply({ type: 'setupState', code: 'ACCEPTED', duplicate: false, requestId: load.requestId, chatTotal: 0,
    ...(watch ? { spectatorChanges: true } : { coachChanges: true }), state: { ...base, callerRole: role } });
  socket.reply({ type: 'matchTranscript', code: 'ACCEPTED', requestId: socket.sent.findLast(request => request.type === 'matchTranscript').requestId, matchId: match,
    page: { formatVersion: 2, from: base.revision, next: revision, total: revision, records: [{ ...record, state: base }] } });
  const patch = { baseRevision: base.revision, sections: {}, players: [], removeSections: [], removePlayers: [] };
  const status = { ...patch, baseRevision: revision, sections: { callerRole: role } };
  const keyframe = { ...base, revision };
  return { client, socket, events, keyframe, patch, status,
    change: { type: watch ? 'spectatorChange' : 'coachRecord', code: 'ACCEPTED', requestId: null, matchId: match, keyframe,
      record: { ...record, revision, index: revision, at: 2, patch }, ...(watch ? { status } : {}) } };
}

test('live spectator keyframes report each recorded section and correct playback and the following patch', async () => {
  const revision = contract.keyframeInterval;
  const view = contract.schemas.view;
  const paths = [...Object.keys(view.required), ...Object.keys(view.optional)].filter(path => !['matchId', 'revision'].includes(path));
  for (const path of paths) {
    const { client, socket, events, keyframe, change, patch, status } = await liveKeyframeMatch(true, revision);
    const divergent = path === 'players'
      ? { ...patch, players: [{ ...keyframe.players[0], state: 'unexpected' }] }
      : { ...patch, sections: { [path]: 'private-test-value' } };
    socket.reply({ ...change, record: { ...change.record, patch: divergent } });
    const report = socket.sent.find(request => request.type === 'matchDrift');
    assert.deepEqual(report, { version: 2, type: 'matchDrift', requestId: report?.requestId,
      matchId: match, revision, clientBuild: 'development', paths: [path] });
    socket.reply({ type: 'matchDrift', requestId: report.requestId, code: 'ACCEPTED' });
    assert.equal(events.at(-1).type, 'setupState');
    assert.deepEqual(client.appliedRecord, decodeSetupStateValue(keyframe));
    assert.deepEqual(client.state, decodeSetupStateValue({ ...keyframe, callerRole: 'spectator' }, true));
    assert.deepEqual(events.findLast(event => event.type === 'matchTranscript').page.records[0].state, client.appliedRecord);
    const { keyframe: unused, ...next } = change;
    socket.reply({ ...next, record: { ...next.record, index: revision + 1, revision: revision + 1,
      patch: { ...patch, baseRevision: revision, sections: { homeScore: 1 } } },
      status: { ...status, baseRevision: revision + 1 } });
    assert.equal(client.state?.revision, revision + 1);
    assert.equal(client.state?.homeScore, 1);
    assert.equal(socket.sent.filter(request => request.type === 'matchDrift').length, 1);
    assert.equal(socket.closed, false);
    client.disconnect();
  }
});

test('coach keyframe comparison leaves staged and provisional positions out and preserves the private offer', async () => {
  const revision = contract.keyframeInterval;
  const { client, socket, keyframe, change, status } = await liveKeyframeMatch(false, revision);
  // Presentation may be ahead of the settled baseline while the same revision is on screen.
  client.state = { ...client.state!, stageSeq: 1, players: [{ ...client.state!.players[0], x: 12, y: 3 }] };
  socket.reply(change);
  socket.reply(change);
  const privateActions = [{ id: 'secret-action', label: 'Choose', actor: 'home', kind: 'choice' }];
  socket.reply({ type: 'coachOffer', requestId: null, code: 'ACCEPTED', duplicate: false, matchId: match, revision,
    role: 'home', patch: { ...status, sections: { actions: privateActions } } });
  assert.deepEqual(client.appliedRecord, decodeSetupStateValue(keyframe));
  assert.deepEqual(client.state?.actions, privateActions);
  assert.equal(client.state?.players[0].x, null);
  assert.equal(socket.sent.some(request => request.type === 'matchDrift'), false);
  client.disconnect();
});

test('a keyframe repairs a committed roster mismatch that prevents applying its patch', async () => {
  const revision = contract.keyframeInterval;
  const { client, socket, keyframe, patch, change } = await liveKeyframeMatch(true, revision);
  socket.reply({ ...change, record: { ...change.record, patch: { ...patch, removePlayers: ['missing-player'] } } });
  assert.deepEqual(client.appliedRecord, decodeSetupStateValue(keyframe));
  assert.deepEqual(socket.sent.find(request => request.type === 'matchDrift')?.paths, ['players']);
  assert.equal(socket.closed, false);
  client.disconnect();
});

test('a keyframe can correct an already applied revision without presenting it twice', async () => {
  const revision = contract.keyframeInterval;
  const { client, socket, events, keyframe, patch, change } = await liveKeyframeMatch(true, revision);
  const { keyframe: unused, ...unframed } = change;
  socket.reply({ ...unframed, record: { ...change.record, patch: { ...patch, sections: { homeScore: 1 } } } });
  assert.equal(client.state?.homeScore, 1);
  socket.reply(change);
  assert.deepEqual(client.appliedRecord, decodeSetupStateValue(keyframe));
  assert.equal(client.state?.homeScore, 0);
  assert.deepEqual(socket.sent.find(request => request.type === 'matchDrift')?.paths, ['homeScore']);
  assert.equal(events.filter(event => event.type === 'matchTranscript' && event.page.from === revision).length, 1);
  client.disconnect();
});

test('one client report is bounded across rapid keyframes and correction continues when reporting is limited', async () => {
  const revision = contract.keyframeInterval;
  const { client, socket, keyframe, patch, change, status } = await liveKeyframeMatch(true, revision);
  const many = Object.keys(contract.schemas.view.required).filter(path => !['matchId', 'revision', 'players'].includes(path));
  for (let next = revision; next <= 2 * revision; next++) {
    const framed = next % revision === 0;
    const { keyframe: unused, ...message } = change;
    socket.reply({ ...message, ...(framed ? { keyframe: { ...keyframe, revision: next } } : {}),
      record: { ...change.record, revision: next, index: next, patch: { ...patch, baseRevision: next - 1,
        sections: framed ? Object.fromEntries(many.map(path => [path, 'drift'])) : {} } },
      status: { ...status, baseRevision: next } });
  }
  const reports = socket.sent.filter(request => request.type === 'matchDrift');
  assert.equal(reports.length, 1);
  assert.deepEqual(reports[0].paths, many.slice(0, 16));
  assert.equal(client.state?.revision, 2 * revision);
  assert.deepEqual(client.appliedRecord, decodeSetupStateValue({ ...keyframe, revision: 2 * revision }));
  client.disconnect();
});

test('rapid coach records, overlapping history and stage-free public baselines converge on the server state', async () => {
  const { client, connect, events } = fixture(new Map(), { matchId: match, watch: false }, false, 'play');
  const socket = await connect(true, account, true);
  const initial = { ...state, revision: 0, prompt: null, callerRole: 'home' };
  const entry = { index: 0, revision: 0, kind: 'START', at: 1, native: [], decision: null, actor: 'system', state: initial };
  socket.reply({ type: 'setupState', code: 'ACCEPTED', duplicate: false, coachChanges: true, state: initial,
    requestId: socket.sent.find(r => r.operation === 'load').requestId });
  socket.reply({ type: 'matchTranscript', code: 'ACCEPTED', requestId: socket.sent.findLast(request => request.type === 'matchTranscript').requestId, matchId: match,
    page: { formatVersion: 2, from: 0, next: 1, total: 1, records: [entry] } });
  const move = client.request('setup', { operation: 'action', matchId: match, expectedRevision: 0, actionId: 'move' }, true);
  for (const revision of [1, 2]) {
    const actor = revision === 1 ? 'away' : 'home';
    const change = { type: 'coachRecord', code: 'ACCEPTED', requestId: null, matchId: match,
      record: { revision, index: revision, actor: revision === 1 ? 'home' : 'away', at: revision + 1, decision: { operation: 'action' },
        kind: 'ACTION', native: [], patch: { baseRevision: revision - 1, sections: { actor }, removeSections: [], players: [], removePlayers: [] } } };
    socket.reply(change);
    socket.reply(change);
    const actions = actor === 'home' ? [{ id: 'coin', label: 'Choose', actor: 'home', kind: 'choice' }] : [];
    socket.reply({ type: 'coachOffer', code: 'ACCEPTED', requestId: revision === 1 ? move : null, duplicate: false,
      matchId: match, role: 'home', revision, patch: { baseRevision: revision, sections: { actions }, removeSections: [], players: [], removePlayers: [] } });
    assert.deepEqual(client.state, decodeSetupStateValue({ ...initial, revision, actor, actions }, true));
    assert.deepEqual(client.appliedRecord, decodeSetupStateValue({ ...initial, revision, actor }));
  }
  assert.equal(client.pending, null);
  assert.deepEqual(events.filter(event => event.type === 'matchTranscript').map(event => event.page.from), [0, 1, 2]);
  assert.equal(socket.sent.filter(r => r.operation === 'load').length, 1);
  client.disconnect();
});

test('a corrupt coach baseline stops automatic repair and makes the view unavailable', async t => {
  t.mock.timers.enable({ apis: ['setTimeout'] });
  const { client, connect, events } = fixture(new Map(), { matchId: match, watch: false }, false, 'play');
  const socket = await connect(true, account, true);
  const load = socket.sent.find(request => request.operation === 'load');
  const initial = { ...state, callerRole: 'home' };
  socket.reply({ type: 'setupState', requestId: load.requestId, code: 'ACCEPTED', duplicate: false, coachChanges: true, state: initial });
  const baseline = socket.sent.at(-1);
  assert.equal(baseline.type, 'matchTranscript');
  const log = client.request('matchTranscript', { matchId: match, from: initial.revision, limit: 8 });
  socket.reply({ type: 'error', requestId: log, code: 'RECOVERY_CORRUPT' });
  assert.equal(events.at(-1).code, 'RECOVERY_CORRUPT');
  assert.equal(client.state?.revision, initial.revision);

  const queuedLoad = client.request('setup', { matchId: match, operation: 'load' });
  socket.reply({ type: 'error', requestId: baseline.requestId, code: 'RECOVERY_CORRUPT' });
  assert.equal(events.at(-1).code, 'VIEW_UNAVAILABLE');
  assert.equal(client.state, null);
  assert.equal(client.playbackBaseline, null);
  const sent = socket.sent.length;
  socket.reply({ type: 'setupState', requestId: queuedLoad, code: 'ACCEPTED', duplicate: false, coachChanges: true, state: initial });
  assert.equal(client.state, null);
  socket.reply({ type: 'coachOffer', requestId: null, code: 'ACCEPTED', duplicate: false, role: 'home', matchId: match,
    revision: initial.revision + 1, patch: null });
  t.mock.timers.tick(30_000);
  assert.equal(socket.sent.length, sent);
  assert.equal(socket.closed, false);

  const reopen = client.open(match, false);
  socket.reply({ type: 'setupState', requestId: reopen, code: 'ACCEPTED', duplicate: false, coachChanges: true, state: initial });
  assert.equal(client.state?.revision, initial.revision);
  assert.equal(socket.sent.at(-1).type, 'matchTranscript');
  client.disconnect();
});

test('a transient baseline failure retries a terminal repair past the legacy revision limit', async t => {
  t.mock.timers.enable({ apis: ['setTimeout'] });
  const { client, connect } = fixture(new Map(), { matchId: match, watch: false }, false, 'play');
  const socket = await connect(true, account, true);
  const revision = 16384;
  const terminal = { ...state, callerRole: 'home', phase: 'FULL_TIME', prompt: null, revision };
  const loaded = () => socket.reply({ type: 'setupState', requestId: socket.sent.at(-1).requestId,
    code: 'ACCEPTED', duplicate: false, coachChanges: true, state: terminal });
  loaded();
  assert.equal(socket.sent.at(-1).type, 'matchTranscript');
  const sent = socket.sent.length;
  socket.reply({ type: 'error', requestId: socket.sent.at(-1).requestId, code: 'PERSISTENCE_FAILED' });
  t.mock.timers.tick(249);
  assert.equal(socket.sent.length, sent);
  t.mock.timers.tick(1);
  assert.equal(socket.sent.at(-1).operation, 'load');
  loaded();
  const record = { revision, index: revision, state: terminal, actor: 'home', at: 1, decision: { operation: 'concede' },
    kind: 'FULL_TIME', native: [], presentation: [] };
  socket.reply({ type: 'matchTranscript', code: 'ACCEPTED', requestId: socket.sent.at(-1).requestId, matchId: match,
    page: { formatVersion: 2, from: revision, next: revision + 1, total: revision + 1, records: [record] } });
  assert.equal(client.appliedRecord?.revision, revision);
  assert.equal(socket.closed, false);
  client.disconnect();
});

test('a missing terminal record acknowledges its request and retries the authorized repair without another move', async () => {
  const { client, connect } = fixture(new Map(), { matchId: match, watch: false }, false, 'play');
  const socket = await connect(true, account, true);
  const loads = () => socket.sent.filter(r => r.operation === 'load');
  const initial = { ...state, callerRole: 'home' };
  socket.reply({ type: 'setupState', requestId: loads()[0].requestId, code: 'ACCEPTED', duplicate: false, coachChanges: true, state: initial });
  const action = client.request('setup', { operation: 'concede', matchId: match, expectedRevision: 2 }, true);
  const envelope = { type: 'coachOffer', code: 'ACCEPTED', duplicate: false, role: 'home', matchId: match, revision: 3, patch: null };
  socket.reply({ ...envelope, requestId: action });
  socket.reply({ ...envelope, requestId: null });
  assert.equal(client.pending, null);
  assert.equal(loads().length, 2);
  socket.reply({ type: 'error', requestId: loads()[1].requestId, code: 'PERSISTENCE_FAILED' });
  await new Promise(done => setTimeout(done, 350));
  assert.equal(loads().length, 3);
  socket.reply({ ...envelope, revision: 4, requestId: null });
  socket.reply({ type: 'setupState', requestId: loads()[2].requestId, code: 'ACCEPTED', duplicate: false, state: { ...initial, revision: 3 } });
  await new Promise(done => setTimeout(done, 600));
  assert.equal(loads().length, 4);
  const terminal = { ...initial, revision: 4, phase: 'FULL_TIME', prompt: null };
  socket.reply({ type: 'setupState', requestId: loads()[3].requestId, code: 'ACCEPTED', duplicate: false, state: terminal });
  assert.deepEqual(client.state, decodeSetupStateValue(terminal, true));
  assert.equal(client.playbackBaseline?.revision, initial.revision);
  assert.equal(socket.closed, false);
  client.disconnect();
});

test('a full client request queue settles the committed move and repairs when its slot becomes free', async () => {
  const { client, connect } = fixture(new Map(), { matchId: match, watch: false }, false, 'play');
  const socket = await connect(true, account, true);
  const loads = () => socket.sent.filter(request => request.operation === 'load' && request.type === 'setup');
  socket.reply({ type: 'setupState', requestId: loads()[0].requestId, code: 'ACCEPTED', duplicate: false, coachChanges: true, state: { ...state, callerRole: 'home' } });
  const move = client.request('setup', { operation: 'concede', matchId: match, expectedRevision: 2 }, true);
  assert.throws(() => {
    for (let count = 0; count < 128; count++) client.request('catalog');
  }, /Too many unanswered requests/);
  socket.reply({ type: 'coachOffer', code: 'ACCEPTED', duplicate: false, role: 'home', matchId: match, revision: 3, patch: null, requestId: move });
  assert.equal(client.pending, null);
  assert.equal(socket.closed, false);
  await new Promise(done => setTimeout(done, 350));
  assert.equal(loads().length, 2);
  socket.reply({ type: 'setupState', requestId: loads()[1].requestId, code: 'ACCEPTED', duplicate: false,
    state: { ...state, revision: 3, callerRole: 'home' } });
  assert.equal(client.state?.revision, 3);
  assert.equal(socket.closed, false);
  assert.ok(socket.sent.some(request => request.type === 'matchTranscript' && request.from === 3));
  client.disconnect();
});

test('an uncorrelated coach offer settles only the pending move of the socket that sent it', async () => {
  async function device() {
    const { client, connect } = fixture(new Map(), { matchId: match, watch: false }, false, 'play');
    const socket = await connect(true, account, true);
    socket.reply({ type: 'setupState', requestId: socket.sent.find(r => r.operation === 'load').requestId,
      code: 'ACCEPTED', duplicate: false, coachChanges: true, state: { ...state, callerRole: 'home' } });
    const pending = client.request('setup', { operation: 'confirm', matchId: match, expectedRevision: 2 }, true);
    return { client, socket, pending };
  }
  const actor = await device(), peer = await device();
  const offer = { type: 'coachOffer', code: 'ACCEPTED', duplicate: false, role: 'home', matchId: match, revision: 3, patch: null };
  actor.socket.reply({ ...offer, requestId: actor.pending });
  peer.socket.reply({ ...offer, requestId: null });
  assert.equal(actor.client.pending, null);
  assert.equal(peer.client.pending?.request.requestId, peer.pending);
  actor.client.disconnect();
  peer.client.disconnect();
});

test('watch changes advance public playback once and repair a missed base through watch', async () => {
  const { client, connect, events } = fixture(new Map(), { matchId: match, watch: true }, false, 'play');
  const socket = await connect(true);
  const watches = () => socket.sent.filter(request => request.type === 'watch');
  assert.equal(watches()[0].spectatorChanges, true);
  const initial = { ...state, revision: 0, prompt: null, callerRole: 'home' };
  const entry = { index: 0, revision: 0, kind: 'START', at: 1, native: [], decision: null, actor: 'system', state: initial };
  const snapshot = { type: 'setupState', code: 'ACCEPTED', duplicate: false, spectatorChanges: true,
    state: { ...initial, callerRole: 'spectator' } };
  socket.reply({ ...snapshot, requestId: watches()[0].requestId });
  socket.reply({ type: 'matchTranscript', code: 'ACCEPTED', requestId: socket.sent.findLast(request => request.type === 'matchTranscript').requestId, matchId: match,
    page: { formatVersion: 2, from: 0, next: 1, total: 1, records: [entry] } });
  const change = (revision: number) => ({
    type: 'spectatorChange', code: 'ACCEPTED', requestId: null, matchId: match,
    record: { revision, index: revision, actor: 'home', at: 2, decision: { operation: 'action' }, kind: 'ACTION', native: [],
      patch: { baseRevision: revision - 1, sections: { actor: 'away' }, removeSections: [], players: [], removePlayers: [] } },
    status: { baseRevision: revision, sections: { callerRole: 'spectator' }, removeSections: [], players: [], removePlayers: [] }
  });
  socket.reply(change(1));
  socket.reply(change(1));
  assert.equal(client.state?.revision, 1);
  assert.equal(client.state?.actor, 'away');
  assert.equal(client.state?.callerRole, 'spectator');
  assert.deepEqual(events.filter(event => event.type === 'matchTranscript').map(event => event.page.from), [0, 1]);
  socket.reply(change(3));
  socket.reply(change(4));
  assert.equal(watches().length, 2);
  socket.reply({ ...snapshot, requestId: watches()[1].requestId, state: { ...snapshot.state, revision: 4 } });
  assert.equal(client.state?.revision, 4);
  assert.equal(client.playbackBaseline?.revision, 0);
  socket.reply({ type: 'coachOffer', code: 'ACCEPTED', requestId: null, role: 'home', revision: 4, duplicate: false, patch: null, matchId: match });
  assert.equal(events.at(-1).code, 'INVALID_RESPONSE');
});

test('an older server can decline spectator changes and still serve a snapshot', async () => {
  const { client, connect } = fixture(new Map(), { matchId: match, watch: true }, false, 'play');
  const socket = await connect(true);
  socket.reply({ type: 'error', code: 'MALFORMED_MESSAGE', requestId: socket.sent.find(request => request.type === 'watch').requestId });
  const retry = socket.sent.at(-1);
  assert.equal(retry.type, 'watch');
  assert.equal(retry.spectatorChanges, undefined);
  socket.reply({ type: 'setupState', code: 'ACCEPTED', duplicate: false, state, requestId: retry.requestId });
  assert.equal(client.state?.callerRole, 'spectator');
  assert.equal(client.spectatorChanges, false);
  client.disconnect();
});

test('a rate-limited initial spectator watch retries with the capability and opens the board', async t => {
  t.mock.timers.enable({ apis: ['setTimeout'] });
  const { client, connect } = fixture(new Map(), { matchId: match, watch: true }, false, 'play');
  t.after(() => client.disconnect());
  const socket = await connect(true);
  const watches = () => socket.sent.filter(request => request.type === 'watch');
  const initial = watches()[0];
  assert.equal(initial.spectatorChanges, true);
  socket.reply({ type: 'error', requestId: initial.requestId, code: 'RATE_LIMITED' });
  assert.equal(watches().length, 1);
  t.mock.timers.tick(250);
  assert.equal(watches().length, 2);
  const retry = watches()[1];
  assert.notEqual(retry.requestId, initial.requestId);
  assert.equal(retry.matchId, match);
  assert.equal(retry.spectatorChanges, true);
  socket.reply({ type: 'setupState', requestId: retry.requestId, code: 'ACCEPTED', duplicate: false, state, spectatorChanges: true });
  assert.equal(client.state?.callerRole, 'spectator');
  assert.equal(client.spectatorChanges, true);
});

test('a deferred spectator retries a failed repair and keeps full time if it arrives during the read', async () => {
  const { client, connect } = fixture(new Map(), { matchId: match, watch: true }, false, 'play');
  const socket = await connect(true);
  const watches = () => socket.sent.filter(request => request.type === 'watch');
  socket.reply({ type: 'setupState', requestId: watches()[0].requestId, code: 'ACCEPTED', duplicate: false, state, spectatorChanges: true });
  socket.reply({ type: 'publicationDelayed', requestId: null, code: 'PUBLICATION_DELAYED', family: 'STATE', matchId: match });
  socket.reply({ type: 'error', requestId: watches()[1].requestId, code: 'PERSISTENCE_FAILED' });
  await new Promise(done => setTimeout(done, 350));
  assert.equal(watches().length, 3);
  socket.reply({ type: 'setupState', requestId: null, code: 'ACCEPTED', duplicate: false,
    state: { ...state, phase: 'FULL_TIME', revision: 3, prompt: null } });
  socket.reply({ type: 'error', requestId: watches()[2].requestId, code: 'NOT_FOUND' });
  assert.equal(client.state?.phase, 'FULL_TIME');
  assert.equal(client.state?.revision, 3);
  client.disconnect();
});

test('repair pages overlap live records without moving playback past a move and finish with the current offer', async () => {
  const { client, connect, events } = fixture(new Map(), { matchId: match, watch: false }, false, 'play');
  const socket = await connect(true, account, true);
  const initial = { ...state, revision: 0, prompt: null, callerRole: 'home' };
  const entry = { index: 0, revision: 0, kind: 'START', at: 1, native: [], decision: null, actor: 'system', state: initial };
  socket.reply({ type: 'setupState', code: 'ACCEPTED', duplicate: false, coachChanges: true, state: initial,
    requestId: socket.sent.find(r => r.operation === 'load').requestId });
  socket.reply({ type: 'matchTranscript', code: 'ACCEPTED', requestId: socket.sent.findLast(request => request.type === 'matchTranscript').requestId, matchId: match,
    page: { formatVersion: 2, from: 0, next: 1, total: 1, records: [entry] } });
  socket.reply({ type: 'publicationDelayed', code: 'PUBLICATION_DELAYED', requestId: null, matchId: match, family: 'STATE' });
  assert.equal(socket.sent.at(-1).repairBase, 0);
  const patch = (baseRevision: number, sections = {}) => ({ baseRevision, sections, removeSections: [], players: [], removePlayers: [] });
  const records = Array.from({ length: 9 }, (_, i) => ({ revision: i + 1, index: i + 1, kind: 'ACTION', actor: 'home',
    at: i + 2, decision: { operation: 'action' }, native: [], patch: patch(i) }));
  socket.reply({ type: 'coachRecord', code: 'ACCEPTED', requestId: null, matchId: match, record: records[0] });
  const response = { type: 'matchRepair', code: 'ACCEPTED', duplicate: false, coachChanges: true, chatTotal: 3 };
  socket.reply({ ...response, requestId: socket.sent.at(-1).requestId,
    page: { base: 0, matchId: match, revision: 9, records: records.slice(0, 8), offer: null } });
  assert.equal(socket.sent.at(-1).repairBase, 8);
  const actions = [{ id: 'coin', label: 'Choose', actor: 'home', kind: 'choice' }];
  socket.reply({ ...response, requestId: socket.sent.at(-1).requestId,
    page: { base: 8, matchId: match, revision: 9, records: records.slice(8), offer: patch(9, { actions }) } });
  assert.equal(client.state?.revision, 9);
  assert.deepEqual(client.state?.actions, actions);
  assert.equal(client.playbackBaseline?.revision, 0);
  assert.equal(events.at(-1).chatTotal, 3);
  assert.deepEqual(events.filter(event => event.type === 'matchTranscript').map(event => event.page.from),
    Array.from({ length: 10 }, (_, i) => i));
  client.disconnect();
});

test('a spectator catches up through a missed move and adopts the keyframe received across the gap', async () => {
  const revision = contract.keyframeInterval;
  const { client, socket, events, keyframe, change, patch, status } = await liveKeyframeMatch(true, revision - 1);
  const frame = { ...keyframe, revision, homeScore: 2 };
  const finalRecord = { ...change.record, index: revision, revision, patch: { ...patch, baseRevision: revision - 1 } };
  const offer = { ...status, baseRevision: revision };
  socket.reply({ ...change, keyframe: frame, record: finalRecord, status: offer });
  const repair = socket.sent.at(-1);
  assert.equal(repair.repairBase, revision - 2);
  socket.reply({ type: 'matchRepair', code: 'ACCEPTED', duplicate: false, requestId: repair.requestId,
    spectatorChanges: true, page: { base: repair.repairBase, matchId: match, revision,
      records: [change.record, finalRecord], offer } });
  assert.equal(client.state?.homeScore, 2);
  assert.deepEqual(socket.sent.find(request => request.type === 'matchDrift')?.paths, ['homeScore']);
  assert.deepEqual(events.filter(event => event.type === 'matchTranscript').map(event => event.page.from),
    [revision - 2, revision - 1, revision]);
  client.disconnect();
});


for (const watch of [false, true]) test('renewal retains the board only for the same signed-in account, watch=' + watch, async t => {
  t.mock.timers.enable({ apis: ['Date', 'setTimeout'], now: 100_000 });
  const token = 'test.' + btoa(JSON.stringify({ exp: 160 })) + '.test';
  const { client, connect, sockets, events } = fixture(new Map(), { matchId: match, watch }, false, 'play', token);
  const first = await connect(true, account, !watch);
  first.reply({ type: 'setupState', code: 'ACCEPTED', requestId: first.sent.at(-1).requestId, duplicate: false,
    state: { ...state, callerRole: watch ? 'spectator' : 'home' }, ...(watch ? { spectatorChanges: true } : { coachChanges: true }) });
  const board = client.state;
  t.mock.timers.tick(40_000);
  assert.equal(sockets.length, 2);
  assert.ok(board);
  assert.equal(client.state, board);
  const next = sockets[1];
  await next.onopen!();
  next.reply({ type: 'authentication', code: 'ACCEPTED', requestId: next.sent[0].requestId, accountId: match });
  assert.equal(client.state, null);
  assert.equal(next.sent.length, 1);
  assert.equal(events.at(-1).code, 'AUTHENTICATION_FAILED');
});

for (const code of ['VIEW_UNAVAILABLE', 'AUTHORIZATION', 'NOT_FOUND', 'disconnect']) {
  test('cancel scheduled renewal on ' + code, async t => {
    t.mock.timers.enable({ apis: ['Date', 'setTimeout'], now: 100_000 });
    const token = 'test.' + btoa(JSON.stringify({ exp: 160 })) + '.test';
    const { client, connect, sockets } = fixture(new Map(), { matchId: match, watch: false }, false, 'play', token);
    const socket = await connect(true, account, true);
    socket.reply({ type: 'setupState', code: 'ACCEPTED', requestId: socket.sent.at(-1).requestId, duplicate: false,
      state: { ...state, callerRole: 'home' }, coachChanges: true });
    const count = socket.sent.length;
    if (code === 'disconnect') client.disconnect();
    else socket.reply({ type: 'error', code, requestId: null });
    t.mock.timers.tick(120_000);
    assert.equal(client.state, null);
    assert.equal(socket.sent.length, count);
    assert.equal(sockets.length, 1);
  });
}

test('successful short-lived renewals with advancing expiry do not exhaust the rejection limit', async t => {
  t.mock.timers.enable({ apis: ['Date', 'setTimeout'], now: 100_000 });
  const token = () => 'test.' + btoa(JSON.stringify({ exp: Date.now() / 1000 + 60 })) + '.test';
  const { client, connect, sockets } = fixture(new Map(), { matchId: match, watch: true }, false, 'play', token);
  let socket = await connect(true);
  for (let index = 1; index <= 4; index++) {
    socket.reply({ type: 'setupState', code: 'ACCEPTED', requestId: socket.sent.at(-1).requestId, duplicate: false,
      state, spectatorChanges: true });
    t.mock.timers.tick(40_000);
    assert.equal(sockets.length, index + 1);
    socket = sockets[index];
    await socket.onopen!();
    socket.reply({ type: 'authentication', code: 'ACCEPTED', requestId: socket.sent[0].requestId,
      accountId: account, liveTranscript: true });
    assert.equal(socket.sent.at(-1).type, 'watch');
  }
  client.disconnect();
});

function shortCredential(exp = 160) {
  return 'test.' + btoa(JSON.stringify({ exp })) + '.test';
}

for (const acknowledged of [true, false]) test('proactive renewal waits for a decision until expiry, acknowledged=' + acknowledged, async t => {
  t.mock.timers.enable({ apis: ['Date', 'setTimeout'], now: 100_000 });
  const { client, connect, sockets } = fixture(new Map(), { matchId: match, watch: false }, false, 'play', shortCredential());
  const socket = await connect(true, account, true);
  const id = client.request('setup', { matchId: match, operation: 'action', expectedRevision: 2, actionId: 'move' }, true);
  t.mock.timers.tick(40_000);
  assert.equal(socket.closed, false);
  assert.equal(client.recoveryPending, false);
  if (acknowledged) {
    socket.reply({ type: 'coachReceipt', requestId: id, code: 'ACCEPTED' });
    t.mock.timers.tick(250);
    assert.equal(client.pending, null);
  } else {
    t.mock.timers.tick(19_999);
    assert.equal(socket.closed, false);
    t.mock.timers.tick(1);
    assert.equal(client.pending?.request.requestId, id);
    assert.equal(client.recoveryPending, true);
  }
  assert.equal(sockets.length, 2);
  const next = sockets[1];
  await next.onopen!();
  next.reply({ type: 'authentication', code: 'ACCEPTED', requestId: next.sent[0].requestId, accountId: account });
  assert.equal(sockets.flatMap(s => s.sent).filter(r => r.operation === 'action').length, 1);
  client.disconnect();
});

test('early replacement retries token, network and sign-in failures with backoff and keeps the board', async t => {
  t.mock.timers.enable({ apis: ['Date', 'setTimeout'], now: 100_000 });
  let calls = 0;
  const { client, connect, sockets, events } = fixture(new Map(), { matchId: match, watch: true }, false, 'play', () => {
    if (++calls === 2) throw Error('provider offline');
    return shortCredential(calls === 1 ? 160 : 300);
  });
  const socket = await connect(true);
  socket.reply({ type: 'setupState', requestId: socket.sent.at(-1).requestId, code: 'ACCEPTED', duplicate: false,
    state, spectatorChanges: true });
  const board = client.state;
  assert.ok(board);
  t.mock.timers.tick(40_000);
  await sockets[1].onopen!();
  t.mock.timers.tick(249);
  assert.equal(sockets.length, 2);
  t.mock.timers.tick(1);
  sockets[2].onerror!();
  sockets[2].onclose!();
  t.mock.timers.tick(500);
  await sockets[3].onopen!();
  sockets[3].reply({ type: 'error', requestId: sockets[3].sent[0].requestId, code: 'AUTHENTICATION_FAILED' });
  t.mock.timers.tick(1000);
  assert.equal(sockets.length, 5);
  assert.equal(client.state, board);
  assert.ok(!events.some(event => event.type === 'error'));
  const next = sockets[4];
  await next.onopen!();
  next.reply({ type: 'authentication', requestId: next.sent[0].requestId, code: 'ACCEPTED', accountId: account, liveTranscript: true });
  assert.equal(next.sent.at(-1).type, 'watch');
  assert.equal(client.state, board);
  client.disconnect();
});

for (const cancel of [false, true]) test('early sign-in retries end at the old expiry or on disconnect, cancel=' + cancel, async t => {
  t.mock.timers.enable({ apis: ['Date', 'setTimeout'], now: 100_000 });
  const { client, connect, sockets } = fixture(new Map(), { matchId: match, watch: true }, false, 'play', shortCredential(103));
  await connect(true);
  t.mock.timers.tick(2000);
  sockets[1].onclose!();
  if (cancel) client.disconnect();
  else {
    t.mock.timers.tick(250);
    sockets[2].onclose!();
    t.mock.timers.tick(500);
    sockets[3].onclose!();
    t.mock.timers.tick(250);
    sockets[4].onclose!();
  }
  t.mock.timers.tick(60_000);
  assert.equal(sockets.length, cancel ? 2 : 5);
});

for (const denial of ['concession', 'preparation', 'new preparation']) test('lobby renews after denied ' + denial, async () => {
  const { client, connect, sockets } = fixture(new Map(), undefined, false, 'preparation');
  const socket = await connect();
  if (denial === 'concession') {
    socket.reply({ type: 'error', requestId: client.open(match, false, true), code: 'NOT_FOUND' });
  } else {
    socket.reply({ ...prepared, requestId: client.request('preparedMatch', { operation: 'create' }, true) });
    socket.reply({ type: 'error', requestId: null, code: 'VIEW_UNAVAILABLE' });
    if (denial === 'new preparation')
      socket.reply({ ...prepared, requestId: client.request('preparedMatch', { operation: 'create' }, true) });
  }
  socket.reply({ type: 'error', requestId: client.request('currentMatches'), code: 'AUTHENTICATION_REQUIRED' });
  const next = sockets[1];
  await next.onopen!();
  next.reply({ type: 'authentication', requestId: next.sent[0].requestId, code: 'ACCEPTED', accountId: account });
  assert.ok(next.sent.some(r => r.type === 'browse'));
  assert.ok(!next.sent.some(r => r.type === 'setup'));
  assert.equal(next.sent.some(r => r.type === 'preparedMatch'), denial === 'new preparation');
  client.disconnect();
});

test('a corrupt spectator baseline stays unavailable when the next change arrives', async () => {
  const { client, connect, events } = fixture(new Map(), { matchId: match, watch: true }, false, 'play');
  const socket = await connect(true);
  socket.reply({ type: 'setupState', code: 'ACCEPTED', duplicate: false, requestId: socket.sent.at(-1).requestId,
    spectatorChanges: true, state });
  const baseline = socket.sent.at(-1);
  assert.equal(baseline.type, 'matchTranscript');
  socket.reply({ type: 'error', requestId: baseline.requestId, code: 'RECOVERY_CORRUPT' });
  const count = socket.sent.length;
  socket.reply({ type: 'spectatorChange', requestId: null, code: 'ACCEPTED', matchId: match,
    record: { revision: 3 }, status: null });
  assert.equal(events.at(-1).code, 'VIEW_UNAVAILABLE');
  assert.equal(client.state, null);
  assert.equal(socket.closed, false);
  assert.equal(socket.sent.length, count);
  client.disconnect();
});

test('a stalled early handshake times out and a late reply cannot replace its successor', async t => {
  t.mock.timers.enable({ apis: ['Date', 'setTimeout'], now: 100_000 });
  const { client, connect, sockets } = fixture(new Map(), { matchId: match, watch: true }, false, 'play', shortCredential());
  await connect(true);
  t.mock.timers.tick(40_000);
  const stalled = sockets[1];
  await stalled.onopen!();
  t.mock.timers.tick(5000);
  assert.equal(stalled.closed, true);
  t.mock.timers.tick(250);
  const next = sockets[2];
  await next.onopen!();
  next.reply({ type: 'authentication', requestId: next.sent[0].requestId, code: 'ACCEPTED', accountId: account });
  stalled.reply({ type: 'error', requestId: stalled.sent[0].requestId, code: 'AUTHENTICATION_FAILED' });
  t.mock.timers.tick(5000);
  assert.equal(next.closed, false);
  assert.equal(sockets.length, 3);
  assert.equal(client.accountId, account);
  client.disconnect();
});

test('a lobby denial and later preparation cannot cancel a throttled session renewal', async t => {
  t.mock.timers.enable({ apis: ['Date', 'setTimeout'], now: 100_000 });
  const { client, connect, sockets } = fixture(new Map(), undefined, false, 'preparation');
  const first = await connect();
  first.reply({ type: 'error', requestId: null, code: 'AUTHENTICATION_REQUIRED' });
  const next = sockets[1];
  await next.onopen!();
  next.reply({ type: 'authentication', requestId: next.sent[0].requestId, code: 'ACCEPTED', accountId: account });
  const load = client.request('preparedMatch', { operation: 'load', matchId: match });
  next.reply({ type: 'error', requestId: null, code: 'AUTHENTICATION_REQUIRED' });
  next.reply({ type: 'error', requestId: null, code: 'VIEW_UNAVAILABLE' });
  next.reply({ ...prepared, requestId: load });
  t.mock.timers.tick(30_000);
  assert.equal(sockets.length, 3);
  client.disconnect();
});
