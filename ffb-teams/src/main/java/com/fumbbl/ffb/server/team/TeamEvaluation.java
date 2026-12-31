package com.fumbbl.ffb.server.team;

import com.fumbbl.ffb.server.team.TeamValidator.Evaluation;
import com.fumbbl.ffb.server.team.TeamValidator.Message;

import java.util.List;

import com.eclipsesource.json.JsonObject;

/** Resolve before pricing. Never ask a different catalog to explain an unavailable draft. */
public final class TeamEvaluation<D extends TeamData.Draft> implements TeamData.Codec<D> {
	public record Result(String versionStatus, Evaluation validation) { }

	private final TeamCatalogs<D, ?> catalogs;

	public TeamEvaluation(TeamCatalogs<D, ?> catalogs) {
		this.catalogs = catalogs;
	}

	public TeamData<D> current() { return catalogs.current(); }

	@Override public D decode(JsonObject value) {
		var key = new TeamCatalogs.Key(value.getString("ruleset", null), value.getString("catalogVersion", null));
		D draft = catalogs.codec(key).decode(value);
		if (!key.equals(draft.catalogKey())) throw new IllegalArgumentException("Inconsistent draft identity");
		return draft;
	}

	@Override public JsonObject encode(D draft) { return catalogs.codec(draft.catalogKey()).encode(draft); }

	public Result evaluate(D draft) { return evaluate(draft, false); }

	Result evaluateForSave(D draft) { return evaluate(draft, true); }

	private Result evaluate(D draft, boolean saving) {
		var key = draft.catalogKey();
		var catalog = catalogs.resolve(key);
		if (catalog == null) {
			boolean wrongRuleset = !key.ruleset().equals(current().key().ruleset());
			Message message = wrongRuleset
				? new Message("RULESET", "ruleset", "Unsupported ruleset.")
				: new Message("CATALOG_VERSION", "catalogVersion", "Unsupported catalog version.");
			return new Result(saving && wrongRuleset ? "VALIDATION_FAILED" : "VERSION_UNAVAILABLE",
				new Evaluation(null, 0, 0, List.of(message)));
		}
		var validator = catalog.validator();
		var validation = saving ? validator.evaluateForSave(draft) : validator.evaluate(draft);
		return new Result(key.equals(current().key()) ? "CURRENT" : "MIGRATION_REQUIRED", validation);
	}
}
