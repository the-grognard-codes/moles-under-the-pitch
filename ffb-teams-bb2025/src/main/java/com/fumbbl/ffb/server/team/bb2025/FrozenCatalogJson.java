package com.fumbbl.ffb.server.team.bb2025;

import java.util.Map;

import com.eclipsesource.json.JsonArray;
import com.eclipsesource.json.JsonObject;
import com.eclipsesource.json.JsonValue;

/** Frozen catalog v1. The historical header is part of the stored identity, including its null request ID. */
final class FrozenCatalogJson {
	JsonObject facts(RosterCatalog roster) {
		return appendFacts(new JsonObject(), roster);
	}

	private JsonObject appendFacts(JsonObject target, RosterCatalog roster) {
		JsonArray positions = new JsonArray(), skills = new JsonArray(), resources = new JsonArray();
		for (RosterCatalog.Position position : roster.getPositions().values()) {
			JsonArray baseSkills = new JsonArray();
			for (String id : position.baseSkills) baseSkills.add(new JsonObject().add("id", id).add("value", position.skillValue(id)));
			positions.add(new JsonObject().add("id", position.id).add("name", position.name)
				.add("maximum", position.maximum).add("cost", position.cost).add("ma", position.ma).add("st", position.st)
				.add("ag", position.ag).add("pa", position.pa).add("av", position.av).add("role", position.role).add("race", position.race)
				.add("primary", position.primary).add("secondary", position.secondary).add("baseSkills", baseSkills).add("canCaptain", position.canCaptain()));
		}
		for (RosterCatalog.SkillOption skill : roster.getSkills().values()) {
			skills.add(new JsonObject().add("id", skill.id).add("name", skill.name).add("category", skill.category)
				.add("selectable", skill.selectable).add("elite", skill.elite));
		}
		for (Map.Entry<String, RosterCatalog.Resource> entry : roster.getResources().entrySet()) {
			resources.add(new JsonObject().add("id", entry.getKey()).add("name", entry.getValue().name)
				.add("cost", entry.getValue().cost).add("maximum", entry.getValue().maximum));
		}
		return target.add("rosterId", roster.getRosterId()).add("name", roster.getName())
			.add("presetId", RosterCatalog.PRESET).add("budget", RosterCatalog.BUDGET)
			.add("minPlayers", RosterCatalog.MIN_PLAYERS).add("maxPlayers", RosterCatalog.MAX_PLAYERS)
			.add("skillPoints", RosterCatalog.SKILL_POINTS).add("maxSecondary", RosterCatalog.MAX_SECONDARY)
			.add("maxElite", RosterCatalog.MAX_ELITE).add("league", roster.getLeague()).add("specialRule", roster.getSpecialRule())
			.add("positions", positions).add("skills", skills).add("resources", resources);
	}

	String encode(RosterCatalog roster, int budget) {
		JsonObject resolved = new JsonObject().add("version", 1).add("type", "catalog").add("requestId", JsonValue.NULL)
			.add("catalogVersion", roster.key().version()).add("ruleset", roster.key().ruleset());
		appendFacts(resolved, roster).set("budget", budget)
			.add("unsupported", "Other rosters, traits for purchase, star players, inducements and progression are unsupported. Unspent budget is lost.");
		return resolved.add("validationPolicy", new JsonObject().add("formatVersion", 1).add("primarySkillPoints", 1)
			.add("secondarySkillPoints", 2).add("maximumPurchasesPerPlayer", 1).add("purchasedSkillGold", 0)
			.add("captainSkillId", "pro").add("captainGold", 0).add("captainSkillPoints", 0).add("unspentBudgetLost", true)).toString();
	}
}
