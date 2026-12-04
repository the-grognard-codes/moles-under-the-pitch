package com.fumbbl.ffb.server.match;

import com.eclipsesource.json.JsonObject;
import com.eclipsesource.json.JsonValue;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Small projection of one committed generation. Contains no commands, roster or private request history. */
record MatchRowSummary(String matchId, int revision, JsonObject board, String computerRole, String actor,
	String promptActor, boolean terminal, boolean failed, SetupSession.SaveResumeState retention, long reactionDeadline) {
	record Stored(long generation, MatchRowSummary summary) { }

	JsonObject lobby(boolean owner, long now) {
		JsonObject result = scoreboard(board);
		if (owner && retention != null && !terminal) retention.addResumeDetails(result, computerRole != null, now, reactionDeadline);
		return result;
	}

	static JsonObject scoreboard(JsonObject view) {
		JsonObject result = new JsonObject();
		for (String field : List.of("phase", "half", "turn", "homeScore", "awayScore")) {
			JsonValue value = view.get(field);
			if (value != null && ("phase".equals(field) ? value.isString() : value.isNumber())) result.add(field, value);
		}
		return result;
	}

	long playableUntil() {
		if (failed || terminal) return 0;
		return retention == null ? Long.MAX_VALUE : retention.playableUntil(computerRole != null, reactionDeadline);
	}

	boolean waitingForHuman(String role, long now) {
		String human = "home".equals(role) ? "away" : "home";
		return role.equals(computerRole) && !failed && !terminal && !"FULL_TIME".equals(board.getString("phase", null)) && reactionDeadline < 0
			&& human.equals(actor) && (promptActor == null || human.equals(promptActor))
			&& (retention == null || !retention.abandoned && !retention.suspended() && retention.proposal == null
				&& retention.humanDecisionSince >= 0 && !retention.inactive(true, now));
	}

	String encode() {
		return new JsonObject().add("matchId", matchId).add("revision", revision).add("board", board)
			.add("computerRole", computerRole).add("actor", actor).add("promptActor", promptActor)
			.add("terminal", terminal).add("failed", failed).add("reactionDeadline", reactionDeadline)
			.add("retention", retention == null ? JsonValue.NULL : retention.summaryJson()).toString();
	}

	private static String role(JsonValue value) { return value.isNull() ? null : value.asString(); }

	private static MatchRowSummary decode(JsonObject json) {
		var retention = json.get("retention");
		return new MatchRowSummary(json.get("matchId").asString(), json.get("revision").asInt(), json.get("board").asObject(),
			role(json.get("computerRole")), json.get("actor").asString(), role(json.get("promptActor")),
			json.get("terminal").asBoolean(), json.get("failed").asBoolean(),
			retention.isNull() ? null : new SetupSession.SaveResumeState(retention.asObject()), json.get("reactionDeadline").asLong());
	}

	static Map<String, Stored> read(Connection db, boolean compact, List<String> ids, LobbyReadBudget budget) throws SQLException {
		budget.entries(ids.size());
		var result = new LinkedHashMap<String, Stored>();
		if (ids.isEmpty()) return result;
		var batch = new LobbyReadQuery();
		String source = compact ? "FROM compact_state s WHERE storage_version=4 AND "
			: "FROM ffb_recovery_summary s JOIN ffb_match_recovery r ON r.matchid=s.match_id AND r.generation=s.generation WHERE ";
		try (var query = db.prepareStatement("SELECT s.match_id,s.generation,s.summary " + source
			+ "OCTET_LENGTH(s.summary)<=4096 AND s.match_id IN (" + batch.slots(ids) + ")")) {
			batch.bind(query, ids);
			try (var rows = query.executeQuery()) {
				while (rows.next()) {
					String json = rows.getString(3);
					try { budget.admit(json); }
					catch (LobbyReadBudget.InvalidRecord invalid) { continue; }
					try {
						MatchRowSummary summary = decode(JsonObject.readFrom(json));
						if (summary.matchId.equals(rows.getString(1))) result.put(summary.matchId, new Stored(rows.getLong(2), summary));
					} catch (RuntimeException malformed) {
						// Older or damaged projections cannot certify a probe.
					}
				}
			}
		}
		return result;
	}
}
