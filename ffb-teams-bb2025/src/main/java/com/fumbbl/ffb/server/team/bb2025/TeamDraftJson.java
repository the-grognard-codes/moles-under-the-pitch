package com.fumbbl.ffb.server.team.bb2025;

import com.fumbbl.ffb.server.team.TeamColorPalette;
import com.fumbbl.ffb.server.team.TeamColors;
import com.fumbbl.ffb.server.team.TeamData;
import com.fumbbl.ffb.server.team.TeamJsonInput;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.eclipsesource.json.JsonArray;
import com.eclipsesource.json.JsonObject;
import com.eclipsesource.json.JsonValue;

/** Saved formats 1 and 2 have unversioned choices. Formats 3 and 4 carry draft version 2. */
public final class TeamDraftJson implements TeamData.Codec<TeamDraft> {
	private final TeamJsonInput input = new TeamJsonInput();

	private String identifier(JsonValue value) {
		String id = value.asString();
		if (!id.matches("[A-Za-z0-9_.-]{1,80}")) throw new IllegalArgumentException("Invalid identifier.");
		return id;
	}

	@Override public TeamDraft decode(JsonObject draft) {
		// Copy before removing the optional versioned extension; retain caller-owned JSON.
		draft = JsonObject.readFrom(draft.toString());
		TeamColors colors = draft.get("colors") == null ? null : new TeamColorPalette().decode(draft.get("colors").asObject());
		draft.remove("colors");
		TeamFormations.FormationSet formations = draft.get("formations") == null ? null : new TeamFormations().decode(draft.get("formations").asObject());
		draft.remove("formations");
		boolean legacy = draft.get("draftVersion") == null;
		if (legacy) input.fields(draft, "catalogVersion", "ruleset", "rosterId", "presetId", "captainId", "players", "resources");
		else {
			input.fields(draft, "draftVersion", "teamName", "catalogVersion", "ruleset", "rosterId", "presetId", "captainId", "players", "resources");
			if (draft.get("draftVersion").asInt() != TeamDraft.FORMAT_VERSION) throw new IllegalArgumentException("Unsupported draft version.");
		}
		JsonArray players = draft.get("players").asArray();
		if (players.size() > 16) throw new IllegalArgumentException("Too many players.");
		List<TeamDraft.Player> choices = new ArrayList<>();
		for (JsonValue value : players) {
			JsonObject player = value.asObject();
			if (legacy) input.fields(player, "id", "slot", "positionId", "skillIds");
			else input.fields(player, "id", "slot", "jerseyNumber", "playerName", "positionId", "skillIds");
			JsonArray skillIds = player.get("skillIds").asArray();
			if (skillIds.size() > 2) throw new IllegalArgumentException("Too many skills.");
			List<String> skills = new ArrayList<>();
			for (JsonValue skill : skillIds) skills.add(identifier(skill));
			choices.add(legacy
				? new TeamDraft.Player(identifier(player.get("id")), player.get("slot").asInt(), identifier(player.get("positionId")), skills)
				: new TeamDraft.Player(identifier(player.get("id")), player.get("slot").asInt(), player.get("jerseyNumber").asInt(),
					player.get("playerName").asString(), identifier(player.get("positionId")), skills));
		}
		JsonObject resources = draft.get("resources").asObject();
		input.fields(resources, "rerolls", "assistantCoaches", "cheerleaders", "apothecary", "dedicatedFans");
		Map<String, Integer> quantities = new LinkedHashMap<>();
		for (String id : resources.names()) quantities.put(id, resources.get(id).asInt());
		String catalogVersion = identifier(draft.get("catalogVersion")), ruleset = identifier(draft.get("ruleset"));
		String roster = identifier(draft.get("rosterId")), preset = identifier(draft.get("presetId"));
		String captain = draft.get("captainId").isNull() ? null : identifier(draft.get("captainId"));
		return legacy ? new TeamDraft(1, "", catalogVersion, ruleset, roster, preset, captain, choices, quantities, colors, formations)
			: new TeamDraft(TeamDraft.FORMAT_VERSION, draft.get("teamName").asString(), catalogVersion, ruleset, roster, preset, captain, choices, quantities, colors, formations);
	}

	@Override public JsonObject encode(TeamDraft draft) {
		JsonArray players = new JsonArray();
		for (TeamDraft.Player player : draft.players) {
			JsonArray skills = new JsonArray();
			for (String skill : player.skillIds) skills.add(skill);
			JsonObject choice = new JsonObject().add("id", player.id).add("slot", player.slot).add("positionId", player.positionId).add("skillIds", skills);
			if (draft.draftVersion == TeamDraft.FORMAT_VERSION) choice.add("jerseyNumber", player.jerseyNumber).add("playerName", player.playerName);
			players.add(choice);
		}
		JsonObject resources = new JsonObject();
		for (String id : new String[] {"rerolls", "assistantCoaches", "cheerleaders", "apothecary", "dedicatedFans"}) resources.add(id, draft.resources.get(id));
		JsonObject result = new JsonObject().add("catalogVersion", draft.catalogVersion).add("ruleset", draft.ruleset).add("rosterId", draft.rosterId)
			.add("presetId", draft.presetId).add("captainId", draft.captainId).add("players", players).add("resources", resources);
		if (draft.draftVersion == TeamDraft.FORMAT_VERSION) result.add("draftVersion", draft.draftVersion).add("teamName", draft.teamName);
		if (draft.colors != null) result.add("colors", draft.colors.encode());
		if (draft.draftVersion == TeamDraft.FORMAT_VERSION || draft.formations != null)
			result.add("formations", new TeamFormations().encode(draft.effectiveFormations()));
		return result;
	}
}
