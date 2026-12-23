// Mulberry32. Only the outer policy stream advances once per request.
export function stream(seed) {
  return () => {
    seed = (seed + 0x6d2b79f5) >>> 0;
    let x = Math.imul(seed ^ seed >>> 15, seed | 1);
    x ^= x + Math.imul(x ^ x >>> 7, x | 61);
    return ((x ^ x >>> 14) >>> 0) / 2 ** 32;
  };
}

function shuffled(items, random) {
  for (let i = items.length - 1; i > 0; i--) {
    const j = Math.floor(random() * (i + 1));
    [items[i], items[j]] = [items[j], items[i]];
  }
  return items;
}

export function squads(seed) {
  const random = stream(seed ^ 0x517cc1b7);
  function team(line, specialists) {
    // Keep four general-skill linemen and draw without replacement from legal position slots.
    const skills = shuffled(['block', 'wrestle', 'tackle', 'fend', 'strip-ball', 'kick', 'sure-hands'], random);
    const players = skills.slice(0, 4).map(skill => ({ position: line, skill }));
    const pool = [...Array(8).fill(line), ...specialists, ...specialists];
    for (const position of shuffled(pool, random).slice(0, 8)) players.push({ position });
    return players;
  }
  return {
    home: team('lineman', ['catcher', 'blitzer', 'thrower', 'halfling']),
    away: team('orc-lineman', ['orc-blitzer', 'orc-thrower', 'big-un-blocker', 'goblin-lineman']),
  };
}

const pick = (items, draw) => items[Math.floor(draw * items.length)];

export function choose(state, draw, count) {
  if (state.prompt) {
    const { id, options } = state.prompt;
    return options.length ? { operation: 'choice', promptId: id, optionId: pick(options, draw) } : null;
  }
  const actions = state.actions.filter(a => a.actor === state.callerRole);
  if (!actions.length) return null;
  const end = actions.find(a => ['endTurn', 'reactionEnd'].includes(a.kind))
    ?? actions.find(a => /:(event-confirm|end-event|confirm-solid-defence)$/.test(a.id))
    ?? actions.find(a => ['endAction', 'forgo', 'reactionEndPlayer'].includes(a.kind));
  // Reserve some probability for exits even in very large menus.
  const weight = !end ? 0 : count >= 30 ? 1 : 0.16;
  const action = draw < weight ? end : pick(actions, (draw - weight) / (1 - weight));
  return { operation: 'action', actionId: action.id };
}

export class Setup {
  rejections = 0;
  decide(state, draw) {
    if (state.setupAdjustmentsExhausted) return { operation: 'confirm' };
    if (!this.plan) {
      if (!this.rejections && state.savedFormations?.length && draw < 0.5) {
        this.plan = [];
        return { operation: 'formation', formationIndex: pick(state.savedFormations, draw * 2).index };
      }
      const random = stream(draw * 2 ** 32);
      const players = state.players.filter(p => p.role === state.callerRole && ['reserve', 'pitch'].includes(p.offPitch));
      this.plan = players.filter(p => p.x !== null).map(p => ({ operation: 'place', playerId: p.id, to: null }));
      for (const [i, player] of shuffled(players, random).slice(0, 11).entries()) {
        const depth = i < 3 ? 0 : 1 + Math.floor(random() * 11);
        const x = state.callerRole === 'home' ? 12 - depth : 13 + depth;
        this.plan.push({ operation: 'place', playerId: player.id, to: { x, y: i < 3 ? 6 + i : i + 1 } });
      }
    }
    return this.plan.shift() ?? { operation: 'confirm' };
  }
  retry() {
    this.plan = null;
    return ++this.rejections <= 20;
  }
}

// The kick-off event starts from a legal setup. Restore misplaced participants via
// offered swaps after an illegal confirmation, then submit the repaired formation.
export function repairDefence(state, original) {
  for (const { id, x, y } of original) {
    const move = state.actions.find(a => a.actor === state.callerRole && a.id.endsWith(`:solid-place:${id}:${x}:${y}`));
    if (move) return { operation: 'action', actionId: move.id };
  }
  const confirm = state.actions.find(a => a.id.endsWith(':confirm-solid-defence'));
  return confirm && { operation: 'action', actionId: confirm.id };
}
