import assert from 'node:assert/strict';
import { test } from 'node:test';
import { decodePreparedMatch } from '../src/prepared-match-protocol.ts';
const member = (role: 'home'|'away') => ({ role, sourceTeamId: '12345678-1234-1234-1234-123456789abc', sourceDocumentVersion: 1, ruleset: 'BB2025', catalogVersion: 'catalog', rosterId: 'human', presetId: 'starter', presetVersion: '1', validation: { valid: true, total: 1, budget: 2, skillPoints: 0, messages: [] }, roster: { captainId: null, resources: { rerolls: 0 }, players: [] } });
const response = { version: 1, type: 'preparedMatch', requestId: 'r', code: 'ACCEPTED', duplicate: false, callerRole: 'home', recoveryMatchId: null, document: { formatVersion: 1, matchId: '12345678-1234-1234-1234-123456789abc', documentVersion: 1, lifecycle: 'WAITING_FOR_OPPONENT', invitation: { intendedOpponent: 'away' }, home: member('home'), away: null } };
test('decodes authoritative frozen match documents', () => assert.equal(decodePreparedMatch(JSON.stringify(response)).document?.home.sourceDocumentVersion, 1));
test('named match format keeps public names and rejects missing names', () => {
  const home = { ...member('home'), teamName: 'The Moles' };
  const named = { ...response, document: { ...response.document, formatVersion: 3, home } };
  assert.equal(decodePreparedMatch(JSON.stringify(named)).document?.home.teamName, 'The Moles');
  assert.throws(() => decodePreparedMatch(JSON.stringify({ ...named, document: { ...named.document, home: member('home') } })));
});
test('fails closed for unknown fields and invalid frozen positions', () => { assert.throws(() => decodePreparedMatch(JSON.stringify({ ...response, private: true }))); assert.throws(() => decodePreparedMatch(JSON.stringify({ ...response, document: { ...response.document, home: { ...response.document.home, roster: { ...response.document.home.roster, players: [{ id: 'p', slot: 1, positionId: 'x', skillIds: [], position: {} }] } } } }))); });
test('enforces response and lifecycle invariants', () => { for (const invalid of [{ ...response, document: null }, { ...response, recoveryMatchId: response.document.matchId }, { ...response, document: { ...response.document, lifecycle: 'AWAITING_SETUP' } }, { ...response, callerRole: 'away' }, { ...response, document: { ...response.document, home: { ...response.document.home, validation: { ...response.document.home.validation, valid: false } } } }, { ...response, code: 'CONFLICT', callerRole: null, recoveryMatchId: null, document: null, duplicate: true }, { ...response, code: 'MATCH_OUTCOME_UNKNOWN', callerRole: null, recoveryMatchId: null, document: null }]) assert.throws(() => decodePreparedMatch(JSON.stringify(invalid))); });
test('allows only the durable revision-three activated lifecycle', () => { const activated = { ...response, document: { ...response.document, documentVersion: 3, lifecycle: 'ACTIVATED', away: member('away') } }; assert.equal(decodePreparedMatch(JSON.stringify(activated)).document?.lifecycle, 'ACTIVATED'); assert.throws(() => decodePreparedMatch(JSON.stringify({ ...activated, document: { ...activated.document, documentVersion: 2 } }))); });
test('decodes the public terminal format while retaining format-one revisions', () => { const completed = { ...response, document: { ...response.document, formatVersion: 2, documentVersion: 4, lifecycle: 'COMPLETED', away: member('away') } }; assert.equal(decodePreparedMatch(JSON.stringify(completed)).document?.lifecycle, 'COMPLETED'); assert.throws(() => decodePreparedMatch(JSON.stringify({ ...completed, document: { ...completed.document, formatVersion: 1 } }))); });
test('accepts bounded recovery errors without accepting unknown codes', () => {
  for (const code of ['RECOVERY_UNSUPPORTED', 'RECOVERY_CORRUPT', 'RECOVERY_LIMIT', 'RETENTION_LIMIT', 'STORAGE_UNAVAILABLE']) {
    assert.equal(decodePreparedMatch(JSON.stringify({ ...response, code, callerRole: null, recoveryMatchId: null, document: null })).code, code);
  }
  assert.throws(() => decodePreparedMatch(JSON.stringify({ ...response, code: 'RECOVERY_UNKNOWN', callerRole: null, recoveryMatchId: null, document: null })));
});
