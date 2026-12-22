package com.fumbbl.ffb.server.local;

import com.fumbbl.ffb.server.team.TeamData;
import com.fumbbl.ffb.server.team.TeamJsonInput;
import com.fumbbl.ffb.server.team.bb2025.RosterCatalog;
import com.fumbbl.ffb.server.team.bb2025.TeamDraft;
import com.fumbbl.ffb.server.team.bb2025.TeamValidation;

import com.eclipsesource.json.JsonArray;
import com.eclipsesource.json.JsonObject;
import com.eclipsesource.json.JsonValue;

/** Explicit browser projection; never serializes the legacy model or input claims. */
public final class BrowserTeamJson {
	private final TeamJsonInput input = new TeamJsonInput();
	private final RosterCatalog catalog;
	private final TeamData<TeamDraft> drafts;
	private final TeamValidation validation;
	public BrowserTeamJson(RosterCatalog catalog) {
		this.catalog = catalog;
		drafts = catalog;
		validation = new TeamValidation(catalog);
	}

	public void checkEnvelope(String text) { input.checkEnvelope(text); }
	public void fields(JsonObject object, String... fields) { input.fields(object, fields); }
	public TeamDraft decodeDraft(JsonObject draft) { return drafts.decodeDraft(draft); }

	public JsonObject evaluate(String requestId, JsonObject draft) {
		TeamValidation.Evaluation result = validation.evaluate(decodeDraft(draft));
		JsonArray messages = new JsonArray();
		for (TeamValidation.Message message : result.messages) {
			messages.add(new JsonObject().add("code", message.code).add("path", message.path).add("text", message.text));
		}
		JsonObject response = header("teamValidation", requestId).add("valid", result.isValid())
			.add("budget", RosterCatalog.BUDGET).add("skillPoints", result.skillPoints).add("messages", messages);
		response.add("total", result.total == null ? JsonValue.NULL : JsonValue.valueOf(result.total));
		return response;
	}

	public JsonObject catalog(String requestId) { return catalog(requestId, RosterCatalog.ROSTER); }
	public JsonObject catalog(String requestId, String rosterId) {
		TeamData<?> roster = catalog.forRoster(rosterId);
		return header("catalog", requestId).merge(roster.catalogFacts())
			.add("unsupported", "Other rosters, traits for purchase, star players, inducements and progression are unsupported. Unspent budget is lost.");
	}

	private JsonObject header(String type, String requestId) {
		return new JsonObject().add("version", 1).add("type", type).add("requestId", requestId)
			.add("catalogVersion", RosterCatalog.VERSION).add("ruleset", RosterCatalog.RULESET).add("draftVersion", TeamDraft.FORMAT_VERSION);
	}
}
