package com.fumbbl.ffb.server.local;

import com.fumbbl.ffb.server.team.TeamCatalogs;
import com.fumbbl.ffb.server.team.TeamData;
import com.fumbbl.ffb.server.team.TeamEvaluation;
import com.fumbbl.ffb.server.team.TeamJsonInput;
import com.fumbbl.ffb.server.team.TeamValidator;

import com.eclipsesource.json.JsonArray;
import com.eclipsesource.json.JsonObject;
import com.eclipsesource.json.JsonValue;

/** Explicit browser projection; never serializes the legacy model or input claims. */
public final class BrowserTeamJson<D extends TeamData.Draft> {
	private final TeamJsonInput input = new TeamJsonInput();
	private final TeamEvaluation<D> evaluation;

	public BrowserTeamJson(TeamData<D> catalog) {
		this(new TeamEvaluation<>(new TeamCatalogs<>(catalog)));
	}

	public BrowserTeamJson(TeamEvaluation<D> evaluation) {
		this.evaluation = evaluation;
	}

	public void checkEnvelope(String text) { input.checkEnvelope(text); }
	public void fields(JsonObject object, String... fields) { input.fields(object, fields); }
	public D decodeDraft(JsonObject draft) { return evaluation.decode(draft); }

	public JsonObject evaluate(String requestId, JsonObject draft) {
		D choices = decodeDraft(draft);
		var result = evaluation.evaluate(choices).validation();
		JsonArray messages = new JsonArray();
		for (TeamValidator.Message message : result.messages) {
			messages.add(new JsonObject().add("code", message.code).add("path", message.path).add("text", message.text));
		}
		JsonObject response = header("teamValidation", requestId, choices.catalogKey()).add("valid", result.isValid())
			.add("budget", result.budget).add("skillPoints", result.skillPoints).add("messages", messages);
		response.add("total", result.total == null ? JsonValue.NULL : JsonValue.valueOf(result.total));
		return response;
	}

	public JsonObject catalog(String requestId) { return catalog(requestId, evaluation.current().getRosterId()); }
	public JsonObject catalog(String requestId, String rosterId) {
		TeamData<?> roster = evaluation.current().forRoster(rosterId);
		return header("catalog", requestId, roster.key()).merge(roster.catalogFacts())
			.add("unsupported", "Other rosters, traits for purchase, star players, inducements and progression are unsupported. Unspent budget is lost.");
	}

	private JsonObject header(String type, String requestId, TeamCatalogs.Key key) {
		return new JsonObject().add("version", 1).add("type", type).add("requestId", requestId)
			.add("catalogVersion", key.version()).add("ruleset", key.ruleset()).add("draftVersion", TeamData.Draft.NAMED_VERSION);
	}
}
