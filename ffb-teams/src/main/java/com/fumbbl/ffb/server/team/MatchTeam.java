package com.fumbbl.ffb.server.team;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Immutable selections and resolved facts, including the catalog-specific formation value. */
public class MatchTeam<F> {
	public final String sourceTeamId, owner, ruleset, catalogVersion, rosterId, presetId, presetVersion, captainId, teamName;
	public final String resolvedCatalogJson;
	public final String coachName;
	public final TeamColors colors;
	public final F formations;
	public final int sourceDocumentVersion, total, budget, skillPoints;
	public final List<Player> players;
	public final Map<String, Integer> resources;

    public MatchTeam(String sourceTeamId, int sourceDocumentVersion, String owner, String ruleset, String catalogVersion,
        String rosterId, String presetId, String presetVersion, String captainId, String teamName, int total, int budget, int skillPoints,
        List<Player> players, Map<String, Integer> resources, String resolvedCatalogJson, String coachName, TeamColors colors,
        F formations) {
        this.formations = formations;
        this.colors = colors;
		this.sourceTeamId = sourceTeamId; this.sourceDocumentVersion = sourceDocumentVersion; this.owner = owner;
		this.coachName = coachName;
		this.teamName = teamName;
		this.ruleset = ruleset; this.catalogVersion = catalogVersion; this.rosterId = rosterId;
		this.presetId = presetId; this.presetVersion = presetVersion; this.captainId = captainId;
		this.total = total; this.budget = budget; this.skillPoints = skillPoints;
		this.players = Collections.unmodifiableList(new ArrayList<>(players));
		this.resources = Collections.unmodifiableMap(new LinkedHashMap<>(resources));
		this.resolvedCatalogJson = resolvedCatalogJson;
	}

	public static final class Player {
		public final String id, positionId, name, role, race, primary, secondary, playerName;
		public final int slot, jerseyNumber, maximum, cost, ma, st, ag, pa, av;
		public final List<String> skillIds, baseSkillIds;
		public final Map<String, Integer> parameters;

		public Player(String id, int slot, String positionId, List<String> skillIds, List<String> baseSkillIds,
			String name, String role, String race, String primary, String secondary, int maximum, int cost,
			int ma, int st, int ag, int pa, int av, Map<String, Integer> parameters) {
			this(id, slot, 0, "", positionId, skillIds, baseSkillIds, name, role, race, primary, secondary,
				maximum, cost, ma, st, ag, pa, av, parameters);
		}
		public Player(String id, int slot, int jerseyNumber, String playerName, String positionId, List<String> skillIds, List<String> baseSkillIds,
			String name, String role, String race, String primary, String secondary, int maximum, int cost,
			int ma, int st, int ag, int pa, int av, Map<String, Integer> parameters) {
			this.id = id; this.slot = slot; this.positionId = positionId;
			this.jerseyNumber = jerseyNumber; this.playerName = playerName;
			this.skillIds = Collections.unmodifiableList(new ArrayList<>(skillIds));
			this.baseSkillIds = Collections.unmodifiableList(new ArrayList<>(baseSkillIds));
			this.parameters = Collections.unmodifiableMap(new LinkedHashMap<>(parameters));
			this.name = name; this.role = role; this.race = race; this.primary = primary; this.secondary = secondary;
			this.maximum = maximum; this.cost = cost; this.ma = ma; this.st = st; this.ag = ag; this.pa = pa; this.av = av;
		}
	}
}
