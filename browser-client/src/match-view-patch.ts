type PlayerIdentity = { id: string };
type ViewPatch<P extends PlayerIdentity> = {
  sections: Record<string, unknown>; removeSections: string[]; players: P[]; removePlayers: string[]; playerOrder?: string[];
};

export function applyViewPatch<P extends PlayerIdentity>(before: ({ players: P[] } & Record<string, unknown>) | null,
  patch: ViewPatch<P>, matchId: string, revision: number) {
  const sections = { ...before, ...patch.sections };
  for (const key of patch.removeSections) {
    if (!Object.hasOwn(sections, key)) throw Error('Match patch removes an absent section');
    delete sections[key];
  }

  const players = new Map(before?.players.map(player => [player.id, player]));
  for (const id of patch.removePlayers) {
    if (!players.delete(id)) throw Error('Match patch removes an absent player');
  }
  for (const player of patch.players) players.set(player.id, player);
  const order = patch.playerOrder ?? before?.players.map(player => player.id) ?? [];
  if (order.length !== players.size || new Set(order).size !== order.length)
    throw Error('Match patch has an incomplete player order');
  const roster = order.map(id => {
    const player = players.get(id);
    if (!player) throw Error('Match patch orders an absent player');
    return player;
  });
  return { ...sections, matchId, revision, players: roster };
}
