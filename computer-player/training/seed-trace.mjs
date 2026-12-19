import { hash } from './records.mjs';

// Object order is incidental. Array order, including the coach's actual offers, is significant.
function ordered(value) {
  if (Array.isArray(value)) return value.map(ordered);
  if (!value || typeof value !== 'object') return value;
  return Object.fromEntries(Object.keys(value).sort().map(key => [key, ordered(value[key])]));
}

export function trainingEvent(command, response, policy) {
  const { trainingRolls: rolls, clockMs, state, trainingMovement, code, duplicate, error } = response;
  if (!Array.isArray(rolls)) throw Error('Missing training rolls. Rebuild the test host.');
  const event = { policy, command, rolls, code, duplicate, error };
  if (!state) return event;
  const { clock, reaction, ...view } = state;
  const { serverNow, expiresAt, ...reactionOffer } = reaction ?? {};
  const { turnElapsedMs, ...budget } = clock ?? {};
  // Preserve sampled times for inspection. Compare ownership, reserves, allowances and expiry.
  return { ...event, revision: state.revision, stageSeq: state.stageSeq ?? 0, phase: state.phase,
    actor: state.prompt?.actor ?? reaction?.actor ?? state.actor, caller: state.callerRole,
    weather: state.weather, score: [state.homeScore, state.awayScore],
    timer: { ...budget, expired: reaction && serverNow >= expiresAt, allowanceMs: reaction?.allowanceMs },
    time: { clockMs, turnElapsedMs, serverNow, expiresAt },
    prompt: state.prompt, actions: state.actions.map(action => action.id),
    stateHash: hash(ordered({ view, reactionOffer, trainingMovement })) };
}
