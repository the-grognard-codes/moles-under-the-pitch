package com.fumbbl.ffb.server.match;

import com.fumbbl.ffb.engine.PlaySettings;
import com.fumbbl.ffb.engine.RulesSelection;
import com.fumbbl.ffb.option.GameOptionId;
import com.fumbbl.ffb.server.match.MatchRulesResolver.Definition;
import com.fumbbl.ffb.server.match.MatchRulesResolver.FrozenSelection;
import com.fumbbl.ffb.server.team.Competition;
import com.fumbbl.ffb.server.team.TeamCatalogs;

import com.eclipsesource.json.JsonArray;
import com.eclipsesource.json.JsonObject;
import com.eclipsesource.json.JsonValue;

import java.util.ArrayList;
import java.util.Arrays;

/** Private versioned values only. Sessions and providers are rebound at the point of use. */
record MatchConfiguration(Definition definition, Competition competition) {
	MatchConfiguration {
		if (!definition.selection().ruleset().equals(competition.catalog().ruleset()))
			throw new IllegalArgumentException("Different team and play rulesets");
	}

	FrozenSelection identity() {
		var key = competition.catalog();
		return new FrozenSelection(key.ruleset(), key.version(), competition.preset(), key.version());
	}

	JsonObject encode() {
		var selection = definition.selection();
		var settings = definition.settings();
		var flags = new JsonArray();
		for (var flag : settings.flags())
			flags.add(new JsonObject().add("option", flag.id().getName()).add("enabled", flag.enabled()));
		var rosters = new JsonArray();
		competition.rosters().forEach(rosters::add);
		return new JsonObject().add("version", 1).add("rulesetId", selection.ruleset())
			.add("rulesetVersion", selection.rulesVersion()).add("mode", selection.mode()).add("modeVersion", selection.modeVersion())
			.add("width", settings.width()).add("height", settings.height()).add("players", settings.players())
			.add("minimumLine", settings.minimumLine()).add("maximumWide", settings.maximumWide())
			.add("turnsPerHalf", settings.turnsPerHalf()).add("flags", flags)
			.add("catalog", competition.catalog().version()).add("preset", competition.preset())
			.add("budget", competition.budget()).add("skillPoints", competition.skillPoints()).add("rosters", rosters);
	}

	static MatchConfiguration decode(JsonObject saved) {
		// The enclosing codec already rejects duplicate keys. All fields are required.
		if (saved.get("version").asInt() != 1) throw new MatchService.Failure("RECOVERY_UNSUPPORTED");
		if (saved.size() != 17)
			throw new IllegalArgumentException("Unsupported match configuration");
		var selection = new RulesSelection(saved.get("rulesetId").asString(), saved.get("rulesetVersion").asInt(),
			saved.get("mode").asString(), saved.get("modeVersion").asInt());
		var flags = new ArrayList<PlaySettings.Flag>();
		for (var item : saved.get("flags").asArray()) {
			var flag = item.asObject();
			if (flag.size() != 2) throw new IllegalArgumentException("Invalid option");
			var name = flag.get("option").asString();
			var id = Arrays.stream(GameOptionId.values()).filter(option -> name.equals(option.getName()))
				.findFirst().orElseThrow(() -> new IllegalArgumentException("Unknown option"));
			flags.add(new PlaySettings.Flag(id, flag.get("enabled").asBoolean()));
		}
		var settings = new PlaySettings(saved.get("width").asInt(), saved.get("height").asInt(),
			saved.get("players").asInt(), saved.get("minimumLine").asInt(), saved.get("maximumWide").asInt(),
			saved.get("turnsPerHalf").asInt(), flags);
		var competition = new Competition(new TeamCatalogs.Key(selection.ruleset(), saved.get("catalog").asString()),
			saved.get("preset").asString(), saved.get("budget").asInt(), saved.get("skillPoints").asInt(),
			saved.get("rosters").asArray().values().stream().map(JsonValue::asString).toList());
		return new MatchConfiguration(new Definition(selection, settings), competition);
	}
}
