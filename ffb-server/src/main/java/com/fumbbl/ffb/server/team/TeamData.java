package com.fumbbl.ffb.server.team;

import com.eclipsesource.json.JsonObject;

/** Versioned team values supplied by the selected catalog, independent of transport. */
public interface TeamData<D> {
	D decodeDraft(JsonObject draft);
	JsonObject encodeDraft(D draft);
	JsonObject catalogFacts();
	String frozenCatalog();
}
