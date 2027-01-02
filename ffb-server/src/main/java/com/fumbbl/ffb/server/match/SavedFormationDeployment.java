package com.fumbbl.ffb.server.match;

import com.fumbbl.ffb.server.GameState;
import com.fumbbl.ffb.server.engine.DecisionRules;
import com.fumbbl.ffb.server.team.bb2025.TeamFormations;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Adapts frozen team data to the session's setup rules. */
final class SavedFormationDeployment {
	private final DecisionRules.Setup setup;

	SavedFormationDeployment(DecisionRules.Setup setup) { this.setup = setup; }

	List<TeamFormations.Formation> savedFormations(GameState state, FrozenTeam team) {
		return team.formations == null ? List.of() : team.formations.forReceiving(state.getGame().isSetupOffense());
	}

	void applyStaged(GameState state, boolean home, FrozenTeam team, int index) {
		List<TeamFormations.Formation> forms = savedFormations(state, team);
		if (index < 0 || index >= forms.size()) throw new MatchService.Failure("INVALID_OPTION");
		apply(home, team, forms.get(index), true, true);
	}

	void applyDefault(GameState state, boolean home, FrozenTeam team, boolean quiet) {
		List<TeamFormations.Formation> forms = savedFormations(state, team);
		List<Integer> jerseys = team.players.stream().map(player -> player.jerseyNumber > 0 ? player.jerseyNumber : player.slot).toList();
		if (!forms.isEmpty()) {
			apply(home, team, forms.getFirst(), true, quiet);
			if (setup.errors(0).isEmpty()) return;
		}
		apply(home, team, new TeamFormations().fallback(jerseys, state.getGame().isSetupOffense()), true, quiet);
		if (!setup.errors(0).isEmpty()) apply(home, team, null, true, quiet);
	}

	private void apply(boolean home, FrozenTeam team, TeamFormations.Formation formation, boolean complete, boolean quiet) {
		Map<String, Integer> jerseys = new HashMap<>();
		if (!team.teamName.isEmpty()) for (FrozenTeam.Player player : team.players)
			jerseys.put(team.sourceTeamId + ":" + player.id, player.jerseyNumber);
		var assignments = formation == null ? List.<DecisionRules.Assignment>of() : formation.players().stream()
			.map(slot -> new DecisionRules.Assignment(slot.jerseyNumber(), slot.depth(), slot.column())).toList();
		setup.deploy(home, jerseys, assignments, complete, quiet);
	}
}
