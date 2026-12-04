package com.fumbbl.ffb.server.match;

import com.eclipsesource.json.JsonObject;
import com.eclipsesource.json.JsonValue;

import java.util.List;

final class LobbyScoreboard {
	JsonObject scoreboard(JsonObject view) {
		JsonObject result = new JsonObject();
		for (String field : List.of("phase", "half", "turn", "homeScore", "awayScore")) {
			JsonValue value = view.get(field);
			if (value != null && ("phase".equals(field) ? value.isString() : value.isNumber())) result.add(field, value);
		}
		return result;
	}
}
