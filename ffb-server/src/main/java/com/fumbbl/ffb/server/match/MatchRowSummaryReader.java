package com.fumbbl.ffb.server.match;

import com.eclipsesource.json.JsonObject;
import com.eclipsesource.json.JsonValue;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

final class MatchRowSummaryReader {
	private String role(JsonValue value) { return value.isNull() ? null : value.asString(); }

	private MatchRowSummary decode(JsonObject json) {
		var retention = json.get("retention");
		return new MatchRowSummary(json.get("matchId").asString(), json.get("revision").asInt(), json.get("board").asObject(),
			role(json.get("computerRole")), json.get("actor").asString(), role(json.get("promptActor")),
			json.get("terminal").asBoolean(), json.get("failed").asBoolean(),
			retention.isNull() ? null : new SetupSession.SaveResumeState(retention.asObject()), json.get("reactionDeadline").asLong());
	}

	Map<String, MatchRowSummary.Stored> read(Connection db, boolean compact, List<String> ids, LobbyReadBudget budget) throws SQLException {
		budget.entries(ids.size());
		var result = new LinkedHashMap<String, MatchRowSummary.Stored>();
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
						if (summary.matchId().equals(rows.getString(1))) result.put(summary.matchId(), new MatchRowSummary.Stored(rows.getLong(2), summary));
					} catch (RuntimeException malformed) {
						// Older or damaged projections cannot certify a probe.
					}
				}
			}
		}
		return result;
	}
}
