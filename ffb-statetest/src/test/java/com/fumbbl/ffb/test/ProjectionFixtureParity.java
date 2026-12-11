package com.fumbbl.ffb.test;

import com.eclipsesource.json.JsonArray;
import com.eclipsesource.json.JsonObject;
import com.eclipsesource.json.JsonValue;

import java.util.Comparator;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Checks the fields consumed by historical browser fixtures as compact projections add new metadata. */
final class ProjectionFixtureParity {
	private ProjectionFixtureParity() { }

	static void assertFields(JsonValue expected, JsonValue actual, String path) {
		assertNotNull(actual, path);
		if (expected.isObject()) {
			assertTrue(actual.isObject(), path);
			JsonObject current = actual.asObject();
			for (JsonObject.Member member : expected.asObject()) {
				assertFields(member.getValue(), current.get(member.getName()), path + "." + member.getName());
			}
		} else if (expected.isArray()) {
			assertTrue(actual.isArray(), path);
			List<JsonValue> prior = orderedEntries(expected.asArray(), path);
			List<JsonValue> current = orderedEntries(actual.asArray(), path);
			assertEquals(prior.size(), current.size(), path);
			for (int index = 0; index < prior.size(); index++) {
				assertFields(prior.get(index), current.get(index), path + "[" + index + "]");
			}
		} else {
			assertEquals(expected, actual, path);
		}
	}


	static JsonObject legacyTeamIds(JsonObject report, String matchId) {
		JsonObject normalized = new JsonObject(report);
		for (String field : List.of("teamId", "choosingTeamId")) {
			String teamId = report.getString(field, "");
			if (teamId.equals(matchId + ":home")) {
				normalized.set(field, "homeTeam");
			} else if (teamId.equals(matchId + ":away")) {
				normalized.set(field, "awayTeam");
			}
		}
		return normalized;
	}

	private static List<JsonValue> orderedEntries(JsonArray array, String path) {
		if (path.endsWith(".actions") || path.endsWith(".players")) {
			return array.values().stream().sorted(Comparator.comparing(entry -> entry.asObject().getString("id", ""))).toList();
		}
		if (path.endsWith(".movementForecast.steps")) {
			return array.values().stream().sorted(Comparator.comparingInt((JsonValue step) -> step.asObject().getInt("x", -1))
				.thenComparingInt(step -> step.asObject().getInt("y", -1))).toList();
		}
		return array.values();
	}
}
