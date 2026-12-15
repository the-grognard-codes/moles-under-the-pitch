// Only a verified warm load is retryable. Each attempt evicts afresh at the same revision.
export async function preflightRestore(restore, classify, log) {
  for (let attempt = 1; attempt <= 3; attempt++) {
    const proof = await restore();
    const verdict = await classify(proof);
    await log('preflight-load', { attempt, requestId: proof.requestId, verdict });
    if (verdict === 'cold') return proof;
    if (verdict !== 'warm') throw Error('Unverified preflight restore: ' + verdict);
  }
  throw Error('All three preflight loads were warm');
}

// Reserve time to join all five pages, advance gameplay and verify the transcript.
export function canStartNextMatch(deadline, now) {
  return deadline - now > 30_000;
}

export function createSoakActionPolicy() {
  let turn, selected, moved;
  const first = (actions, kind) => actions.find(action => action.kind === kind);
  const distance = (a, b) => Math.max(Math.abs(a.x - b.x), Math.abs(a.y - b.y));
  return function selectAction(view) {
    const actions = view.actions;
    if (view.phase === 'READY_FOR_KICKOFF')
      return actions.find(action => action.id.endsWith(view.callerRole === 'home' ? 'kick-17-7' : 'kick-8-7')) ?? actions[0];
    for (const suffix of [':decline-event', ':end-event', ':skill:true']) {
      const offered = actions.find(action => action.id.endsWith(suffix));
      if (offered) return offered;
    }
    const turnKey = [view.half, view.drive, view.homeTurn, view.awayTurn, view.callerRole].join(':');
    if (turnKey !== turn) {
      turn = turnKey;
      selected = false;
      moved = false;
    }
    // One routine move per turn leaves time for both halves and repeated
    // restores while still growing the durable transcript.
    if (!selected && !view.activePlayerId && first(actions, 'endTurn')) {
      const choices = actions.filter(action => action.kind === 'select')
        .map(action => ({ action, player: view.players.find(player => player.id === action.sourcePlayerId || action.id.endsWith(player.id)) }))
        .filter(({ player }) => player && player.x !== null);
      if (view.ball) choices.sort((a, b) => distance(a.player, view.ball) - distance(b.player, view.ball));
      selected = true;
      if (choices.length) return choices[0].action;
    }
    if (!moved && view.activePlayerId) {
      const move = actions.find(action => action.kind === 'move' && !/rush|dodge/i.test(action.label));
      if (move) {
        moved = true;
        return move;
      }
    }
    return first(actions, 'endAction') ?? first(actions, 'endTurn')
      ?? actions.find(action => action.kind === 'reroll' && /^Do not/i.test(action.label)) ?? actions[0];
  };
}
