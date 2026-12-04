package com.fumbbl.ffb.server.match;

import java.sql.SQLException;
import java.util.List;
import java.util.Map;

public interface MatchRepository {
	Record find(String matchId) throws SQLException;
	/** Document versions 3 and 4 have published the match for play. */
	default boolean historyPublished(String matchId) throws SQLException {
		Record record = find(matchId);
		return record != null && (record.documentVersion == 3 || record.documentVersion == 4);
	}
	/** In-memory implementations may use find; JDBC must override with one batch. */
	default Map<String, Record> findAll(List<String> ids, LobbyReadBudget budget) throws SQLException {
		return new LobbyReadBatch().read(ids, budget, this::find, record -> record.json);
	}
	void insert(Record record) throws SQLException;
	boolean replace(Record record, int expectedVersion) throws SQLException;
	final class Record {
		public final String matchId, json; public final int documentVersion;
		public Record(String matchId, int documentVersion, String json) { this.matchId=matchId; this.documentVersion=documentVersion; this.json=json; }
	}
	final class OutcomeUnknown extends SQLException { public final Record attempted; public OutcomeUnknown(Record r, SQLException cause) { super("Match commit outcome unknown", cause); attempted=r; } }
}
