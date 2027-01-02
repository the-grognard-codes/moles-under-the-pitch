import assert from 'node:assert/strict';
import { test } from 'node:test';
import { decodeMatchResult } from '../src/result-protocol.ts';
import { kickoffCodes, weatherCodes } from '../src/match-announcements.ts';

const state = { matchId: '12345678-1234-1234-1234-123456789abc', revision: 7, callerRole: 'home', phase: 'FULL_TIME', actor: 'home', prompt: null, players: [], weather: 'NICE', homeRerolls: 0, awayRerolls: 0, actions: [], turn: 8, turnMode: 'FULL_TIME', ball: null, activePlayerId: null, half: 2, homeTurn: 8, awayTurn: 8, homeScore: 2, awayScore: 1, drive: 3 };
const result = { formatVersion: 4, engineVersion: 'ffb-3.4.0-bb2025-m3d.1', ruleset: 'BB2025', catalogVersion: 'bb2025-human-2026-09-08.1', presetId: 'human-exhibition-1150', presetVersion: 'bb2025-human-2026-09-08.1', matchId: state.matchId, homeScore: 2, awayScore: 1, finalRevision: 7, eventCount: 8 };
const catalogue = (codes: string[]) => Object.fromEntries(codes.map(code => [code, { headline: code, reason: 'Rules text' }]));
const history = { homeName: 'Home', awayName: 'Away', players: {}, turns: [], announcements: { kickoff: catalogue(kickoffCodes), weather: catalogue(weatherCodes) } };
const response = { history, version: 1, type: 'matchResult', requestId: 'load', code: 'ACCEPTED', result, event: null };
test('rejects retired event artifacts and an inline event on a compact result', () => {
  for (const formatVersion of [1, 2, 3, 5]) {
    assert.throws(() => decodeMatchResult(JSON.stringify({ ...response, result: { ...result, formatVersion } })));
  }
  assert.throws(() => decodeMatchResult(JSON.stringify({ ...response, event: { revision: 7, kind: 'FULL_TIME', state } })));
});
test('decodes results from all frozen Human catalog versions', () => {
  const previous = 'bb2025-human-2026-09-24.1';
  const current = 'bb2025-human-2026-09-25.1';
  assert.equal(decodeMatchResult(JSON.stringify({ ...response, result: { ...result, catalogVersion: previous, presetVersion: previous } })).result?.catalogVersion, previous);
  assert.equal(decodeMatchResult(JSON.stringify({ ...response, result: { ...result, catalogVersion: current, presetVersion: current } })).result?.catalogVersion, current);
  assert.throws(() => decodeMatchResult(JSON.stringify({ ...response, result: { ...result, catalogVersion: current } })));
});
test('accepts the shared Human and Orc exhibition result version', () => {
  const version = 'bb2025-exhibition-2026-09-25.1';
  const shared = { ...result, catalogVersion: version, presetId: 'exhibition-1150', presetVersion: version };
  assert.equal(decodeMatchResult(JSON.stringify({ ...response, result: shared })).result?.catalogVersion, version);
  assert.throws(() => decodeMatchResult(JSON.stringify({ ...response, result: { ...shared, presetId: 'human-exhibition-1150' } })));
});
test('fails closed for metadata, event and rejected-response inconsistencies', () => { assert.throws(() => decodeMatchResult(JSON.stringify({ ...response, result: { ...result, extra: true } }))); assert.throws(() => decodeMatchResult(JSON.stringify({ ...response, event: { revision: 7, kind: 'FULL_TIME', state: { ...state, actions: [{ id: 'a', label: 'a', actor: 'home', kind: 'a' }] } } }))); assert.throws(() => decodeMatchResult(JSON.stringify({ ...response, code: 'NOT_COMPLETED' }))); });

test('accepts the maximum recorded history and reports unsupported formats explicitly', () => {
  assert.equal(decodeMatchResult(JSON.stringify({ ...response, result: { ...result, finalRevision: 2_147_483_646, eventCount: 2_147_483_647 } })).result?.eventCount, 2_147_483_647);
  assert.throws(() => decodeMatchResult(JSON.stringify({ ...response, result: { ...result, finalRevision: 2_147_483_647, eventCount: 2_147_483_648 } })));
  const readEngine = (engineVersion: unknown) => decodeMatchResult(JSON.stringify({ ...response, result: { ...result, engineVersion } }));
  assert.equal(readEngine('future').result?.engineVersion, 'future');
  for (const invalid of [undefined, null, 1, ' ', 'x'.repeat(101)]) assert.throws(() => readEngine(invalid));
  assert.equal(decodeMatchResult(JSON.stringify({ ...response, code: 'REPLAY_UNSUPPORTED', history: undefined, result: null })).code, 'REPLAY_UNSUPPORTED');
});

test('compact results carry only a bounded, ordered first-play index and a bounded name lookup', () => {
  const total = 50_000;
  const compact = { ...result, formatVersion: 4, finalRevision: total - 1, eventCount: total };
  const turns = [1, 2].flatMap(half => ['home', 'away'].flatMap(actor =>
    Array.from({ length: 9 }, (_, number) => ({ half, actor, number })))).map((turn, index) => ({ ...turn, revision: index + 1 }));
  const catalogue = (codes: string[]) => Object.fromEntries(codes.map(code => [code, { headline: code, reason: 'Rules text' }]));
  const announcements = { kickoff: catalogue(kickoffCodes), weather: catalogue(weatherCodes) };
  const history = { homeName: 'Home Eleven', awayName: 'Away Eleven', players: { 'home-player': 'Ada' }, turns, announcements };
  const read = (index: unknown) => decodeMatchResult(JSON.stringify({ ...response, result: compact, history: index }));
  assert.deepEqual(read(history).history?.turns, turns);
  assert.throws(() => read({ ...history, turns: [...turns, turns[0]] }), /turn index/);
  assert.throws(() => read({ ...history, turns: [turns[0], { ...turns[0], revision: 2 }] }), /turn boundary/);
  assert.throws(() => read({ ...history, turns: [turns[1], turns[0]] }), /turn boundary/);
  assert.throws(() => read({ ...history, turns: [{ ...turns[0], revision: total }] }), /Invalid integer/);
  assert.throws(() => read({ ...history, privateRoster: {} }), /Unexpected fields/);
  assert.throws(() => read({ ...history, announcements: { ...announcements, weather: {} } }), /Unexpected fields/);
});
