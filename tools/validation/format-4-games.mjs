import { play } from '../../computer-player/training/match.mjs';
import { validateParameters } from '../../computer-player/src/bogruk-parameters.mjs';

const parameters = validateParameters({});
const config = { timeoutMs: 600_000, maxDecisions: 4000, trajectories: 'off', recklessness: 'off' };

export const games = new Map([[43, ['Human', 'Orc']], [44, ['Orc', 'Human']], [45, ['Human', 'Orc']]]);

export function parityJob(seed) {
  return { id: 'format-4-parity', seed, rosters: games.get(seed),
    coaches: ['bogruk', 'bogruk'], parameters: [parameters, parameters] };
}

export function playParityGame(engine, seed) {
  let homeOffer, passDeclared = false;
  const tracked = {
    get error() { return engine.error; },
    async command(request, timeout) {
      const proposed = request;
      // The normal training policy rarely chooses Pass. Exercise a real declaration and its
      // removal during one complete match by taking an offer from the human-side view.
      if (seed === 43 && request.operation === 'apply' && request.role === 'home'
        && homeOffer?.revision === request.request.expectedRevision) {
        const action = passDeclared && homeOffer.passing
          ? homeOffer.actions.find(option => option.kind === 'pass'
            && homeOffer.players.some(p => p.role === 'home' && p.id !== homeOffer.activePlayerId
              && p.x === option.target?.x && p.y === option.target?.y))
            ?? homeOffer.actions.find(option => option.kind === 'endAction')
          : !passDeclared && !homeOffer.activePlayerId && homeOffer.actions.find(option => option.kind === 'declarePass');
        if (action) {
          const { version, type, requestId, matchId, expectedRevision } = request.request;
          request = { ...request, request: { version, type, requestId, matchId, expectedRevision,
            operation: 'action', actionId: action.id } };
          if (action.kind === 'declarePass') passDeclared = true;
        }
      }
      const response = await engine.command(request, timeout, proposed);
      if (response.state?.callerRole === 'home') homeOffer = response.state;
      return response;
    },
  };
  return play(tracked, parityJob(seed), config, null);
}
