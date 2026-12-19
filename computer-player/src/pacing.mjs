import { isComputerGameOperation } from './computer-operations.mjs';

const commitments = new Set(['select', 'selectBlock', 'stand', 'blitz', 'blitzTarget', 'secureBall',
  'block', 'jumpUpBlock', 'foul', 'foulChainsaw', 'pass', 'handOff', 'kickoff', 'kick', 'throwTeamMate', 'kickTeamMate']);
const walking = new Set(['move', 'jump', 'reactionMove']);

function gap(state, decision, moving, speed) {
  const action = state.actions.find(item => item.id === decision.actionId);
  const kind = action?.kind ?? decision.operation;
  if (kind === 'place' || kind === 'touchback' || kind === 'kickoffMove' || (action && /(^|:)event-pick:/.test(action.id))) return 150 / speed;
  if (walking.has(kind) && moving) return 0;
  const long = kind === 'confirm' || commitments.has(kind) || walking.has(kind)
    || kind.startsWith('declare') || kind.startsWith('select')
    || kind === 'kickoffChoice' && /event-confirm|end-event|confirm-solid-defence|decline-event/.test(action.id);
  const delay = Math.max(250, (long ? 1000 : 600) / speed);
  const opposingTurn = state.clock?.activeRole && state.clock.activeRole !== state.callerRole;
  return state.actor !== state.callerRole || state.reaction || opposingTurn ? Math.min(600, delay) : delay;
}

/** Only unsent choices live here. A speed change keeps the choice and its original time base. */
export class LivePacing {
  #timer;
  #choice;
  #walker;
  #timing;
  #speed = 1;
  #clockOffset = 0;

  get waiting() { return !!this.#choice; }

  observe(state, timing) {
    this.cancel();
    if (!state.activePlayerId || this.#walker !== state.activePlayerId) this.#walker = undefined;
    this.#timing = timing;
    // Capture once so policy time and speed changes consume the same budget.
    const serverNow = timing?.serverNow ?? state.reaction?.serverNow;
    this.#clockOffset = serverNow == null ? 0 : Date.now() - serverNow;
    this.#speed = timing?.speed ?? 1;
  }

  cancel() {
    clearTimeout(this.#timer);
    this.#choice = undefined;
  }

  schedule(state, decision, send) {
    this.#choice = { state, decision, send };
    this.reschedule(this.#speed);
  }

  reschedule(speed) {
    this.#speed = speed;
    if (!this.#choice) return;
    clearTimeout(this.#timer);
    const { state, decision, send } = this.#choice;
    const timing = this.#timing;
    let deadline = 0;
    if (timing && speed && isComputerGameOperation(decision.operation)) {
      deadline = timing.publishedAt + timing.presentationMs + gap(state, decision, !!this.#walker, speed);
      if (state.reaction) deadline = Math.min(deadline, state.reaction.expiresAt - 3000);
      deadline += this.#clockOffset;
    }
    const deliver = () => {
      this.#choice = undefined;
      if (walking.has(state.actions.find(item => item.id === decision.actionId)?.kind)) this.#walker = state.activePlayerId;
      send();
    };
    const remaining = Math.ceil(deadline - Date.now());
    if (remaining > 0) this.#timer = setTimeout(deliver, remaining);
    else deliver();
  }
}
