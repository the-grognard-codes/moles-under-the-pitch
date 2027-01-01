package com.fumbbl.ffb.server.team;

import com.eclipsesource.json.JsonObject;

/** Published catalog facts and validation for one immutable ruleset/version pair. */
public interface TeamData<D extends TeamData.Draft> {
	interface Draft {
		int NAMED_VERSION = 2;
		TeamCatalogs.Key catalogKey();
		int draftVersion();
		String teamName();
		String rosterId();
		boolean hasColors();
	}

	/** Structural formats remain readable even after the pricing rules have been retired. */
	interface Codec<D extends Draft> {
		D decode(JsonObject value);
		JsonObject encode(D draft);
	}

	TeamCatalogs.Key key();
	Class<D> draftType();
	Codec<D> codec();
	TeamValidator<D> validator();
	D retainOmittedChoices(D draft, D previous);
	D withDefaults(D draft);
	String getRosterId();
	TeamData<D> forRoster(String rosterId);
	JsonObject catalogFacts();
	String frozenCatalog();
}
