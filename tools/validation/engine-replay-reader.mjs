// Portable, offline reader. No JVM, training policy or dice generator.
import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';
import { readFile } from 'node:fs/promises';
import { join } from 'node:path';
import { gunzipSync } from 'node:zlib';

import { parseUniqueJson } from '../../browser-client/src/saved-team-protocol.ts';
import { decodeSetupStateValue } from '../../browser-client/src/setup-protocol.ts';
import { createFormat4ParityVerifier } from './format-4-parity-verifier.mjs';

const roles = ['home', 'away'];
const dice = {
  fanFactor: [3], weather: [6], coin: [2], scatterDirection: [8], scatterDistance: [6],
  kickoff: [6], brilliantCoaching: [6], cheeringFans: [6], charge: [3], block: [6],
  pickUp: [6], teamCaptain: [6], rush: [6], boneHead: [6], armour: [6], moveDodge: [6],
  reallyStupid: [6], pro: [6], throwInDirection: [6], throwInDistance: [6], injury: [6],
  catchScatterThrowIn: [6], casualty: [16, 6], loner: [6], knockoutRecovery: [6], dedicatedFans: [6],
};

function parse(line) {
  const object = parseUniqueJson(line, { integersOnly: true, maxDepth: 64 });
  function bounds(value) {
    if (typeof value === 'number') assert.ok(Number.isSafeInteger(value), 'Unsafe integer');
    else if (value && typeof value === 'object') Object.values(value).forEach(bounds);
  }
  bounds(object);
  return object;
}

function lines(bytes) {
  assert.ok(!bytes.subarray(0, 3).equals(Buffer.from([0xef, 0xbb, 0xbf])), 'Unexpected UTF-8 BOM');
  const source = new TextDecoder('utf-8', { fatal: true }).decode(bytes);
  assert.ok(source.endsWith('\n') && !source.includes('\r'), 'Expected LF-terminated JSON Lines');
  return source.slice(0, -1).split('\n');
}

function exact(object, names) {
  assert.deepEqual(Object.keys(object).sort(), names.toSorted());
}

function validateDraw(draw, index, results, players) {
  const { purpose, type, count, sides, rerollSource, candidates } = draw;
  const fields = ['index', 'purpose', 'type', 'count', 'sides', 'rerollSource', 'results'];
  assert.equal(draw.index, index);
  assert.equal(type, ({ block: 'block', coin: 'coin', scatterDirection: 'direction', mvp: 'player' })[purpose] ?? 'number');
  if (type === 'player') {
    fields.push('candidates');
    assert.ok(Array.isArray(candidates) && candidates.every(id => players.has(id)));
    assert.equal(new Set(candidates).size, candidates.length);
    assert.equal(sides, candidates.length);
  } else assert.ok(dice[purpose]?.includes(sides), `Unsupported draw ${purpose} d${sides}`);
  exact(draw, fields);
  assert.ok([null, 'Team ReRoll', 'Dodge', 'Pro', 'Sure Hands'].includes(rerollSource));
  assert.ok(Number.isInteger(sides) && sides >= 1 && sides <= 255);
  if (type === 'block') assert.ok(count >= 1 && count <= 3);
  else assert.equal(count, ['weather', 'kickoff', 'armour', 'injury', 'throwInDistance'].includes(purpose) ? 2 : 1);
  assert.equal(draw.results.length, count);
  assert.ok(draw.results.every(value => Number.isInteger(value) && value >= 1 && value <= sides));
  assert.deepEqual(draw.results, results);
}

function validateRequest(event, previous, ids, matchId) {
  const { request, actor, revision } = event;
  if (!previous) return assert.deepEqual([request, actor], [null, null]);
  const offer = previous.offers[actor];
  assert.equal(actor, previous.state.actor);
  assert.deepEqual([request.type, request.version, request.expectedRevision, request.matchId],
    ['setup', 2, revision, matchId]);
  assert.ok(typeof request.requestId === 'string' && request.requestId.length && !ids.has(request.requestId));
  ids.add(request.requestId);
  const fields = ['type', 'version', 'requestId', 'matchId', 'operation', 'expectedRevision'];
  if (actor === 'away') {
    fields.push('computerDecision');
    exact(request.computerDecision, ['policyVersion', 'reason', 'nextPolicyState']);
    assert.equal(request.computerDecision.policyVersion, 'bogruk-v1');
    assert.equal(typeof request.computerDecision.reason, 'string');
    assert.equal(request.computerDecision.nextPolicyState.version, 1);
  }
  switch (request.operation) {
    case 'action':
      fields.push('actionId');
      assert.ok(offer.actions.some(action => action.id === request.actionId), `Not offered to ${actor}: ${request.actionId}`);
      break;
    case 'choice':
      fields.push('optionId', 'promptId');
      assert.equal(request.promptId, offer.prompt.id);
      assert.ok(offer.prompt.options.includes(request.optionId), 'Choice outside prompt');
      break;
    case 'confirm': assert.equal(offer.decisionKind, 'setup'); break;
    default: throw Error('Unsupported coach request');
  }
  exact(request, fields);
}

export async function readCorpus(directory, original) {
  const input = await readFile(join(directory, 'inputs.jsonl'));
  const output = gunzipSync(await readFile(join(directory, 'expected.jsonl.gz')));
  const [start, ...events] = lines(input);
  const rows = lines(output);
  const header = parse(start);
  assert.deepEqual([header.schema, header.format, header.ruleset, header.catalog],
    [1, 4, 'BB2025', 'bb2025-exhibition-2026-09-25.1'], 'Unsupported schema, format, ruleset or catalog');
  exact(header, ['schema', 'format', 'ruleset', 'catalog', 'matchId', 'defaultSetup', 'saveResume', 'teams', 'checkpoint']);
  assert.match(header.matchId, /^[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}$/);
  exact(header.teams, ['home', 'away', 'homeOwner', 'awayOwner']);
  assert.equal(events.length, rows.length, 'Input and output lengths differ');
  assert.deepEqual([header.defaultSetup, header.saveResume], [true, true]);
  const players = new Set();
  for (const [i, role] of roles.entries()) {
    const team = header.teams[role];
    assert.deepEqual([team.role, team.ruleset, team.catalogVersion, team.rosterId, team.presetId],
      [role, header.ruleset, header.catalog, ['orc', 'human'][i], 'exhibition-1150']);
    assert.deepEqual([header.teams[role + 'Owner'], team.presetVersion], [role, header.catalog]);
    assert.equal(team.roster.players.length, 11);
    for (const player of team.roster.players) players.add(team.sourceTeamId + ':' + player.id);
  }
  assert.equal(players.size, 22);
  const verifier = createFormat4ParityVerifier('recorded match');
  const ids = new Set();
  let previous, revision = -1, stage = 0, clock = -1, draw = 0, faces = 0;
  let staged = 0, confirmations = 0, reactions = 0, rerolls = 0;
  assert.ok(Number.isInteger(header.checkpoint.event) && header.checkpoint.event > 0
    && header.checkpoint.event < events.length, 'Invalid checkpoint event');
  for (let i = 0; i < events.length; i++) {
    const label = `decision ${i} revision ${revision} stage ${stage}`;
    try {
      const event = parse(events[i]), row = parse(rows[i]);
      exact(event, ['event', 'clockMs', 'actor', 'request', 'revision', 'stage', 'draws']);
      exact(row, ['event', 'results', 'actor', 'accepted', 'reply', 'revision', 'stage', 'offers', 'state',
        ...(row.stage > 0 ? ['placement'] : ['record', 'keyframe']), ...(i === events.length - 1 ? ['result'] : [])]);
      assert.deepEqual([event.event, event.revision, event.stage, row.event], [i, revision, stage, i]);
      assert.ok(Array.isArray(event.draws) && Array.isArray(row.results));
      assert.ok(Number.isSafeInteger(event.clockMs) && event.clockMs > clock);
      clock = event.clockMs;
      if (header.checkpoint.event === i) {
        assert.equal(stage, 0);
        assert.deepEqual(header.checkpoint, { event: i, draw, revision });
      }
      validateRequest(event, previous, ids, header.matchId);
      assert.deepEqual([row.actor, row.accepted], [event.actor, event.request]);
      assert.deepEqual(row.reply, i
        ? { version: 1, type: 'setupState', requestId: event.request.requestId, code: 'ACCEPTED', duplicate: false }
        : { code: 'ACCEPTED' });
      if (i && previous.offers[event.actor].reaction) reactions++;
      for (const [j, request] of event.draws.entries()) {
        validateDraw(request, draw, row.results[j], players);
        if (request.rerollSource && !['pro', 'teamCaptain', 'loner'].includes(request.purpose)) rerolls++;
        faces += request.count;
        draw++;
      }
      assert.equal(row.results.length, event.draws.length);
      if (row.stage > 0) {
        assert.match(event.request.actionId, /^\d+:event-pick:/);
        assert.deepEqual([row.placement.baseRevision, row.placement.stageSeq, row.placement.matchId],
          [revision, ++stage, header.matchId]);
        const selected = [...(previous.placement?.selectedPlayerIds ?? []), event.request.actionId.split(':event-pick:')[1]];
        assert.deepEqual(row.placement.selectedPlayerIds, selected);
        assert.deepEqual(row.state.kickoff.participantIds, selected);
        staged++;
      } else {
        if (stage) {
          assert.equal(event.request.actionId, revision + ':event-confirm');
          confirmations++;
        }
        stage = 0;
        const { record, keyframe, state } = row;
        assert.deepEqual([record.matchId, record.at, record.revision], [header.matchId, clock, ++revision]);
        if (i) assert.deepEqual([record.actor.side, record.decision.operation, record.decision.optionId],
          [event.actor, event.request.operation, event.request.optionId]);
        verifier.accept({ record: JSON.stringify(record), keyframe: keyframe && JSON.stringify(keyframe), expected: state });
      }
      assert.deepEqual([row.revision, row.stage, row.state.revision, row.state.stageSeq ?? 0],
        [revision, stage, revision, stage]);
      if (!i) assert.deepEqual(row.state.players.map(player => player.id), [...players]);
      exact(row.offers, roles);
      for (const role of roles) {
        const offer = row.offers[role];
        assert.deepEqual([offer.callerRole, offer.actor, offer.decisionKind, offer.stageSeq ?? 0],
          [role, row.state.actor, row.state.decisionKind, stage]);
        decodeSetupStateValue({ ...row.state, ...offer }, 'computer');
        assert.ok(offer.actions.every(action => action.actor === role));
        if (offer.prompt) assert.equal(offer.prompt.actor, role);
        if (role !== row.state.actor) assert.deepEqual([offer.actions, offer.prompt], [[], null]);
        const actions = offer.actions.map(action => action.id);
        assert.deepEqual(actions, [...new Set(actions)].sort());
      }
      if (original) {
        const { record, keyframe, values } = original[i];
        assert.deepEqual(row.record, record);
        assert.deepEqual(row.keyframe, keyframe);
        assert.deepEqual(row.results.flat(), values);
      }
      previous = row;
    } catch (error) {
      throw Error(`${label} draw ${draw}: ${error.message.slice(0, 500)}`, { cause: error });
    }
  }
  const { records, outcomes, keyframes, view } = verifier.finish();
  const { phase, half, turn, homeScore, awayScore } = view;
  assert.deepEqual(previous.result, { phase, half, turn, homeScore, awayScore });
  assert.ok(staged && confirmations && rerolls && reactions, 'Incomplete exercise of staged choices, rerolls or reactions');
  const digest = createHash('sha256').update(input).update(output).digest('hex');
  if (!original) {
    const manifest = parse(await readFile(join(directory, 'manifest.json'), 'utf8'));
    exact(manifest, ['schema', 'seed', 'sha256']);
    assert.ok(Number.isInteger(manifest.seed) && manifest.seed >= 0 && manifest.seed <= 0xffffffff);
    assert.equal(manifest.schema, 1, 'Unsupported manifest schema');
    assert.equal(manifest.sha256, digest, 'Corpus digest mismatch');
  }
  return { sha256: digest, decisions: ids.size, draws: draw, faces, staged, confirmations, reactions, rerolls,
    records, outcomes, keyframes, score: [homeScore, awayScore] };
}
