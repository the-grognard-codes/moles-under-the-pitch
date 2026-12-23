package com.fumbbl.ffb.server.match;

import com.fumbbl.ffb.server.team.TeamColors;
import com.fumbbl.ffb.server.team.TeamData;
import com.fumbbl.ffb.server.team.bb2025.RosterCatalog;
import com.fumbbl.ffb.server.team.bb2025.TeamDraft;
import com.fumbbl.ffb.server.team.bb2025.TeamFormations;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Immutable accepted facts. Catalog content is resolved once, never refreshed when reading a match. */
public final class FrozenTeam {
	public final String sourceTeamId, owner, ruleset, catalogVersion, rosterId, presetId, presetVersion, captainId, teamName;
	public final String resolvedCatalogJson;
	public final String coachName;
	public final TeamColors colors;
	public final TeamFormations.FormationSet formations;
	public final int sourceDocumentVersion, total, budget, skillPoints;
	public final List<Player> players;
	public final Map<String, Integer> resources;

	public FrozenTeam(String sourceTeamId, int sourceDocumentVersion, String owner, TeamDraft draft,
		int total, int skillPoints, RosterCatalog catalog) {
		this(sourceTeamId, sourceDocumentVersion, owner, draft.ruleset, draft.catalogVersion, draft.rosterId,
			draft.presetId, draft.catalogVersion, draft.captainId, draft.teamName, total, RosterCatalog.BUDGET, skillPoints,
			freezePlayers(draft, catalog.forRoster(draft.rosterId)), draft.resources, frozenCatalog(catalog.forRoster(draft.rosterId)), null, draft.effectiveColors(), draft.formations != null || draft.draftVersion == TeamDraft.FORMAT_VERSION ? draft.effectiveFormations() : null);
	}

	private static String frozenCatalog(TeamData<?> catalog) {
		return catalog.frozenCatalog();
	}

	public FrozenTeam(String sourceTeamId, int sourceDocumentVersion, String owner, String ruleset, String catalogVersion,
		String rosterId, String presetId, String presetVersion, String captainId, int total, int budget, int skillPoints,
		List<Player> players, Map<String, Integer> resources, String resolvedCatalogJson) {
		this(sourceTeamId, sourceDocumentVersion, owner, ruleset, catalogVersion, rosterId, presetId, presetVersion, captainId,
			"", total, budget, skillPoints, players, resources, resolvedCatalogJson);
	}
	public FrozenTeam(String sourceTeamId, int sourceDocumentVersion, String owner, String ruleset, String catalogVersion,
		String rosterId, String presetId, String presetVersion, String captainId, String teamName, int total, int budget, int skillPoints,
		List<Player> players, Map<String, Integer> resources, String resolvedCatalogJson) {
		this(sourceTeamId, sourceDocumentVersion, owner, ruleset, catalogVersion, rosterId, presetId, presetVersion,
			captainId, teamName, total, budget, skillPoints, players, resources, resolvedCatalogJson, null);
	}

	public FrozenTeam(String sourceTeamId, int sourceDocumentVersion, String owner, String ruleset, String catalogVersion,
		String rosterId, String presetId, String presetVersion, String captainId, String teamName, int total, int budget, int skillPoints,
		List<Player> players, Map<String, Integer> resources, String resolvedCatalogJson, String coachName) {
        this(sourceTeamId, sourceDocumentVersion, owner, ruleset, catalogVersion, rosterId, presetId, presetVersion,
            captainId, teamName, total, budget, skillPoints, players, resources, resolvedCatalogJson, coachName, null);
    }
    public FrozenTeam(String sourceTeamId, int sourceDocumentVersion, String owner, String ruleset, String catalogVersion,
        String rosterId, String presetId, String presetVersion, String captainId, String teamName, int total, int budget, int skillPoints,
        List<Player> players, Map<String, Integer> resources, String resolvedCatalogJson, String coachName, TeamColors colors) {
        this(sourceTeamId, sourceDocumentVersion, owner, ruleset, catalogVersion, rosterId, presetId, presetVersion,
            captainId, teamName, total, budget, skillPoints, players, resources, resolvedCatalogJson, coachName, colors, null);
    }
    public FrozenTeam(String sourceTeamId, int sourceDocumentVersion, String owner, String ruleset, String catalogVersion,
        String rosterId, String presetId, String presetVersion, String captainId, String teamName, int total, int budget, int skillPoints,
        List<Player> players, Map<String, Integer> resources, String resolvedCatalogJson, String coachName, TeamColors colors,
        TeamFormations.FormationSet formations) {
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

	/** Copies immutable roster choices under a separate in-match identity and display name. */
	public FrozenTeam copyForMatch(String matchTeamId, String matchOwner, String matchTeamName) {
		return copyForMatch(matchTeamId, matchOwner, matchTeamName, coachName);
	}

	public FrozenTeam copyForMatch(String matchTeamId, String matchOwner, String matchTeamName, String matchCoachName) {
		return new FrozenTeam(matchTeamId, sourceDocumentVersion, matchOwner, ruleset, catalogVersion,
			rosterId, presetId, presetVersion, captainId, matchTeamName, total, budget, skillPoints,
			players, resources, resolvedCatalogJson, matchCoachName, colors, formations);
	}

	private static List<Player> freezePlayers(TeamDraft draft, RosterCatalog catalog) {
		List<Player> players = new ArrayList<>();
		for (TeamDraft.Player choice : draft.players) {
			RosterCatalog.Position position = catalog.getPositions().get(choice.positionId);
			if (position == null) throw new IllegalArgumentException("Unresolved position");
			Map<String, Integer> parameters = new LinkedHashMap<>();
			for (String skill : position.baseSkills) parameters.put(skill, position.skillValue(skill));
			players.add(new Player(choice.id, choice.slot, choice.jerseyNumber, choice.playerName, choice.positionId, choice.skillIds, position.baseSkills,
				position.name, position.role, position.race, position.primary, position.secondary, position.maximum,
				position.cost, position.ma, position.st, position.ag, position.pa, position.av, parameters));
		}
		return players;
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
