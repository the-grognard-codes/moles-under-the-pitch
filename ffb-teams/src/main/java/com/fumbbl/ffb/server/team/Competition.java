package com.fumbbl.ffb.server.team;

import java.util.List;
import java.util.Objects;

/** Entry constraints within a particular catalog and preset. Saved-team validity is independent. */
public record Competition(TeamCatalogs.Key catalog, String preset, int budget, int skillPoints, List<String> rosters) {
	public Competition {
		Objects.requireNonNull(catalog);
		rosters = List.copyOf(rosters);
		if (preset.isBlank() || budget <= 0 || skillPoints < 0 || rosters.isEmpty()
			|| rosters.stream().anyMatch(String::isBlank) || rosters.stream().distinct().count() != rosters.size())
			throw new IllegalArgumentException("Invalid competition");
	}

	public void requireWithin(Competition limits) {
		if (!catalog.equals(limits.catalog) || !preset.equals(limits.preset) || budget > limits.budget
			|| skillPoints > limits.skillPoints || !limits.rosters.containsAll(rosters))
			throw new IllegalArgumentException("Unsupported competition");
	}

	public void requireEligible(String roster, TeamValidator.Evaluation evaluation) {
		if (!rosters.contains(roster) || !evaluation.eligibleForBudget(budget) || evaluation.skillPoints > skillPoints)
			throw new SavedTeamService.Failure("INCOMPATIBLE_TEAM");
	}

	public void verify(MatchTeam<?> team) {
		if (!catalog.ruleset().equals(team.ruleset) || !catalog.version().equals(team.catalogVersion)
			|| !preset.equals(team.presetId) || !catalog.version().equals(team.presetVersion)
			|| !rosters.contains(team.rosterId) || team.budget != budget || team.total > budget || team.skillPoints > skillPoints)
			throw new IllegalArgumentException("Team differs from frozen competition");
	}
}
