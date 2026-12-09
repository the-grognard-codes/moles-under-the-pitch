type PlayerIdentity = { id: string };
type ViewPatch<P extends PlayerIdentity> = {
  sections: Record<string, unknown>; removeSections: string[]; players: P[]; removePlayers: string[]; playerOrder?: string[];
};

export class MatchViewPatchMismatch extends Error {
  readonly path: string;
  constructor(path: string, message: string) {
    super(message);
    this.path = path;
  }
}

export function applyViewPatch<P extends PlayerIdentity>(before: ({ players: P[] } & Record<string, unknown>) | null,
  patch: ViewPatch<P>, matchId: string, revision: number) {
  const sections = { ...before, ...patch.sections };
  for (const key of patch.removeSections) {
    if (!Object.hasOwn(sections, key)) throw new MatchViewPatchMismatch(key, 'Match patch removes an absent section');
    delete sections[key];
  }

  const players = new Map(before?.players.map(player => [player.id, player]));
  for (const id of patch.removePlayers) {
    if (!players.delete(id)) throw new MatchViewPatchMismatch('players', 'Match patch removes an absent player');
  }
  for (const player of patch.players) players.set(player.id, player);
  const order = patch.playerOrder ?? before?.players.map(player => player.id) ?? [];
  if (order.length !== players.size || new Set(order).size !== order.length)
    throw new MatchViewPatchMismatch('players', 'Match patch has an incomplete player order');
  const roster = order.map(id => {
    const player = players.get(id);
    if (!player) throw new MatchViewPatchMismatch('players', 'Match patch orders an absent player');
    return player;
  });
  return { ...sections, matchId, revision, players: roster };
}
