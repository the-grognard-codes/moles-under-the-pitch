import { createHash } from 'node:crypto';
import { choose, repairDefence, Setup, squads, stream } from './fuzz-policy.mjs';

const checkout = new URL('../../', import.meta.url).href;

function fail(code, message, stack) {
  const error = Object.assign(Error(message), { code });
  if (stack) error.stack = stack;
  else Error.captureStackTrace(error, fail);
  throw error;
}

export function check(state, previous) {
  const occupied = new Set(), counts = { home: 0, away: 0 };
  for (const { role, x, y, offPitch } of state.players) {
    if (x === null && y === null && offPitch !== 'pitch') continue;
    if (!Number.isInteger(x) || !Number.isInteger(y) || x < 0 || x > 25 || y < 0 || y > 14)
      fail('bounds', `Outside pitch at ${x},${y}`);
    const key = `${x},${y}`;
    if (occupied.has(key)) fail('overlap', `Shared square ${key}`);
    occupied.add(key);
    if (++counts[role] > 11) fail('player_limit', `Too many ${role} players`);
  }
  // The fixture uses the standard two eight-turn halves.
  if (![1, 2].includes(state.half) || state.half < previous?.half) fail('half', `Invalid half ${state.half}`);
  if (state.turn < 0 || state.turn > 8) fail('turn', `Invalid active turn ${state.turn}`);
  for (const role of ['home', 'away']) {
    const score = role + 'Score', turn = role + 'Turn';
    if (!Number.isInteger(state[score]) || state[score] < 0 || state[score] < previous?.[score])
      fail('score', `Invalid ${role} score ${previous?.[score]} -> ${state[score]}`);
    if (!Number.isInteger(state[turn]) || state[turn] > 8 || state[turn] < 0 ||
        state.half === previous?.half && state[turn] < previous[turn])
      fail('turn', `Invalid ${role} turn ${previous?.[turn]} -> ${state[turn]}`);
  }
}

export async function play(engine, seed, config, coverage, deadline) {
  const record = { seed, squads: squads(seed), decisions: [], probes: 0 };
  const random = stream(seed), interval = 37 + seed % 29;
  let state, defence, stagnant = 0, setup, period, count = 0, probeAt = interval;
  const started = performance.now();
  const command = async body => {
    const now = performance.now(), remaining = config.timeout - (now - started);
    if (now >= deadline) fail('budget', 'Run budget exhausted');
    if (remaining <= 0) fail('timeout', 'Match timed out');
    try {
      const result = await engine.command({ match: String(seed), ...body }, Math.ceil(Math.min(remaining, deadline - now)));
      if (engine.diagnostic.includes('DECISION_LIMIT ')) fail('emergency_guard', 'Engine decision limit reached');
      return result;
    } catch (error) {
      if (error.code === 'emergency_guard') throw error;
      if (error.code === 'timeout' && deadline - now <= remaining) fail('budget', 'Run budget exhausted');
      if (error.code === 'timeout') fail('timeout', error.message, error.stack);
      // JVM diagnostics may echo environment variables. Keep exception frames only.
      const frames = engine.diagnostic.split('\n').filter(line => /^\s*at [\w.$/]+\(/.test(line));
      fail('jvm_exit', error.message.split(':')[0], frames.length ? frames.join('\n') : undefined);
    }
  };
  function accepted(response) {
    if (response.code !== 'ACCEPTED')
      fail(response.code === 'HARNESS_FAILURE' ? 'harness_failure' : 'rejected_offer',
        `${response.code} ${response.error ?? ''}`, response.stack);
    check(response.state, state);
    return response.state;
  }
  try {
    state = accepted(await command({ operation: 'create', seed, fuzzSquads: record.squads }));
    while (state.phase !== 'FULL_TIME') {
      const n = record.decisions.length;
      if (n >= config.maxDecisions) fail('decision_cap', `Reached ${n} decisions`);
      const role = state.prompt?.actor ?? state.reaction?.actor ?? state.actor;
      if (!['home', 'away'].includes(role)) fail('no_decision', 'Missing coach');
      if (state.callerRole !== role) state = accepted(await command({ operation: 'load', role }));
      const key = [state.half, state.drive, state.homeTurn, state.awayTurn, state.kickoff?.event].join(':');
      if (period !== key) { period = key; count = 0; }
      if (state.phase === 'SETUP') setup ??= new Setup();
      else setup = null;
      if (state.actions.some(a => a.id.endsWith(':confirm-solid-defence')))
        defence ??= { original: state.players, rejections: 0 };
      else defence = null;
      const draw = random();
      let decision;
      if (setup && !state.prompt) decision = setup.decide(state, draw);
      else if (defence?.rejections) decision = repairDefence(state, defence.original);
      else decision = choose(state, draw, count);
      if (!decision) fail('no_decision', `No offer for ${role} in ${state.phase}/${state.turnMode}`);
      for (const a of state.actions) {
        if (a.actor !== role) continue;
        coverage.offered.add(a.kind);
        if (a.id === decision.actionId) coverage.chosen.add(a.kind);
      }
      const request = { version: 2, type: 'setup', requestId: 'fuzz-' + n, matchId: state.matchId,
        expectedRevision: state.revision, ...decision };
      if (role === 'away') request.computerDecision = {
        policyVersion: state.computer.policyVersion, reason: 'Seeded random play',
        nextPolicyState: { version: 1, turnKey: state.computer.progress.turnKey, actions: Math.min(256, n + 1),
          mistakeUsed: false, plan: null },
      };
      const body = { operation: 'apply', role, request };
      record.decisions.push(body);
      const response = await command(body);
      const confirmDefence = request.actionId?.endsWith(':confirm-solid-defence');
      if (response.code === 'ILLEGAL_SETUP' && (request.operation === 'confirm' || confirmDefence)) {
        if (confirmDefence ? ++defence.rejections > 20 : !setup.retry()) fail('setup_limit', 'Setup rejected 21 times');
        state = response.state ?? state;
        continue;
      }
      const next = accepted(response);
      if (request.operation === 'confirm') setup = null;
      const committed = state.revision !== next.revision;
      stagnant = committed || state.stageSeq !== next.stageSeq ? 0 : stagnant + 1;
      if (stagnant >= 11) fail('stall', 'Eleven accepted decisions without progress');
      state = next;
      count++;
      // Staged edits have no durable receipt. Probe the next committed boundary.
      if (committed && n + 1 >= probeAt) {
        const duplicate = await command(body);
        if (accepted(duplicate).revision !== state.revision || !duplicate.duplicate)
          fail('duplicate', 'Duplicate request lost its receipt or changed revision');
        const restored = accepted(await command({ operation: 'restore', role }));
        if (restored.revision !== state.revision) fail('restore', 'Restore changed revision');
        state = restored;
        record.probes++;
        probeAt = n + 1 + interval;
      }
    }
    const closed = await command({ operation: 'close' });
    if (closed.code !== 'ACCEPTED') fail('harness_failure', closed.error ?? closed.code, closed.stack);
  } catch (error) {
    Object.assign(record, { failureCode: error.code ?? 'harness_failure', message: error.message,
      stack: error.stack.replaceAll(checkout, '') });
  }
  record.decisionHash = createHash('sha256').update(JSON.stringify(record.decisions)).digest('hex');
  return record;
}
