package com.fumbbl.ffb.server.match;

import com.fumbbl.ffb.server.team.MatchTeam;
import com.fumbbl.ffb.server.team.TeamColors;
import com.fumbbl.ffb.server.team.TeamData;
import com.fumbbl.ffb.server.team.TeamEntry;
import com.fumbbl.ffb.server.team.bb2025.TeamFormations;

import java.util.List;
import java.util.Map;

/** Application view of Teams' immutable selection, with the retained formation format. */
public final class FrozenTeam extends MatchTeam<TeamFormations.FormationSet> {
	public <D extends TeamData.Draft> FrozenTeam(String sourceTeamId, int sourceDocumentVersion, String owner, D draft,
		int total, int skillPoints, TeamEntry<D, ?> catalog) {
		this(catalog.freeze(sourceTeamId, sourceDocumentVersion, owner, draft, total, skillPoints, catalog.exhibition().budget()));
	}

	FrozenTeam(MatchTeam<?> team) {
		this(team.sourceTeamId, team.sourceDocumentVersion, team.owner, team.ruleset, team.catalogVersion,
			team.rosterId, team.presetId, team.presetVersion, team.captainId, team.teamName, team.total, team.budget,
			team.skillPoints, team.players, team.resources, team.resolvedCatalogJson, team.coachName, team.colors,
			TeamFormations.FormationSet.class.cast(team.formations));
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
		super(sourceTeamId, sourceDocumentVersion, owner, ruleset, catalogVersion, rosterId, presetId, presetVersion,
			captainId, teamName, total, budget, skillPoints, players, resources, resolvedCatalogJson, coachName, colors, formations);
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
}
