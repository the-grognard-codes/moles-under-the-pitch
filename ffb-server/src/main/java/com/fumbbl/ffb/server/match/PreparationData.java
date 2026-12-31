package com.fumbbl.ffb.server.match;

import com.eclipsesource.json.JsonArray;
import com.eclipsesource.json.JsonObject;
import com.eclipsesource.json.JsonValue;

import java.util.List;
import java.util.Map;

final class PreparationData {
	/** Canonical preparation fields. Used for both public and stored documents. */
	JsonObject encode(MatchDocument document) {
		return new JsonObject().add("formatVersion", document.home.team.teamName.isEmpty()
			? document.lifecycle == MatchDocument.Lifecycle.COMPLETED ? 2 : 1
			: document.lifecycle == MatchDocument.Lifecycle.COMPLETED ? 4 : 3).add("matchId", document.matchId).add("documentVersion", document.documentVersion)
			.add("lifecycle", document.lifecycle.name()).add("invitation", new JsonObject().add("intendedOpponent", document.intendedOpponent))
			.add("home", member(document.home)).add("away", document.away == null ? JsonValue.NULL : member(document.away));
	}
	private JsonObject member(MatchDocument.Member member) {
		FrozenTeam team = member.team; JsonArray players = new JsonArray();
		for (FrozenTeam.Player player : team.players) {
			JsonObject parameters = new JsonObject(); for (Map.Entry<String, Integer> parameter : player.parameters.entrySet()) parameters.add(parameter.getKey(), parameter.getValue());
			JsonObject position = new JsonObject().add("name", player.name).add("role", player.role).add("race", player.race).add("maximum", player.maximum)
				.add("cost", player.cost).add("ma", player.ma).add("st", player.st).add("ag", player.ag).add("pa", player.pa).add("av", player.av)
				.add("primary", player.primary).add("secondary", player.secondary).add("baseSkillIds", array(player.baseSkillIds)).add("parameters", parameters);
			JsonObject choice = new JsonObject().add("id", player.id).add("slot", player.slot).add("positionId", player.positionId).add("skillIds", array(player.skillIds)).add("position", position);
			if (!team.teamName.isEmpty()) choice.add("jerseyNumber", player.jerseyNumber).add("playerName", player.playerName);
			players.add(choice);
		}
		JsonObject resources = new JsonObject(); for (Map.Entry<String, Integer> resource : team.resources.entrySet()) resources.add(resource.getKey(), resource.getValue());
		JsonObject result = new JsonObject().add("role", member.role).add("sourceTeamId", team.sourceTeamId).add("sourceDocumentVersion", team.sourceDocumentVersion)
			.add("ruleset", team.ruleset).add("catalogVersion", team.catalogVersion).add("rosterId", team.rosterId).add("presetId", team.presetId).add("presetVersion", team.presetVersion)
			.add("validation", new JsonObject().add("valid", true).add("total", team.total).add("budget", team.budget).add("skillPoints", team.skillPoints).add("messages", new JsonArray()))
			.add("roster", new JsonObject().add("captainId", team.captainId).add("resources", resources).add("players", players));
		if (!team.teamName.isEmpty()) result.add("teamName", team.teamName);
		if (team.colors != null) result.add("colors", team.colors.encode());
		return result;
	}

	private JsonArray array(List<String> values) { JsonArray result = new JsonArray(); for (String value : values) result.add(value); return result; }
}
