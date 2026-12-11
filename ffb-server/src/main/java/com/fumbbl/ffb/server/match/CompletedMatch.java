package com.fumbbl.ffb.server.match;

import com.eclipsesource.json.JsonObject;

/** Terminal metadata sealed by the same transaction as the final record. */
public final class CompletedMatch {
	public static final String ENGINE_VERSION = "ffb-3.4.0-bb2025-m3d.1";
	private final String json;

	CompletedMatch(JsonObject seal, MatchDocument match) {
		new MatchJson().validateCompletion(seal, match);
		json = seal.toString();
	}

	public String json() { return json; }
}
