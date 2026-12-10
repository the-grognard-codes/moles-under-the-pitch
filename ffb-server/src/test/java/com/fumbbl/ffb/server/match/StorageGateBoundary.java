package com.fumbbl.ffb.server.match;

import java.sql.Connection;
import java.sql.SQLException;

/** On the isolated observer connection, save the two mutable rows before the natural last action.
 * Each timed repetition starts from that committed boundary, with all earlier records and receipts intact. */
final class StorageGateBoundary {
	private final Connection db;

	StorageGateBoundary(Connection db) throws SQLException {
		this.db = db;
		try (var sql = db.createStatement()) {
			sql.execute("CREATE TEMPORARY TABLE gate_state LIKE compact_state");
			sql.execute("CREATE TEMPORARY TABLE gate_document LIKE ffb_prepared_matches");
		}
	}

	void save(String id) throws SQLException {
		copy("REPLACE INTO gate_state SELECT * FROM compact_state WHERE match_id=? AND terminal=0", id);
		copy("REPLACE INTO gate_document SELECT * FROM ffb_prepared_matches WHERE match_id=?", id);
	}

	private void copy(String statement, String id) throws SQLException {
		try (var query = db.prepareStatement(statement)) {
			query.setString(1, id);
			if (query.executeUpdate() < 1) throw new SQLException("Missing active terminal fixture");
		}
	}

	void rewind(String id, int revision) throws SQLException {
		db.setAutoCommit(false);
		try {
			try (var expected = db.prepareStatement("SELECT revision FROM gate_state WHERE match_id=?")) {
				expected.setString(1, id);
				try (var row = expected.executeQuery()) {
					if (!row.next() || row.getInt(1) != revision) throw new SQLException("Wrong terminal boundary");
				}
			}
			for (String table : new String[]{"compact_record", "compact_receipt"}) {
				try (var undo = db.prepareStatement("DELETE FROM " + table + " WHERE match_id=? AND revision>?")) {
					undo.setString(1, id);
					undo.setInt(2, revision);
					if (undo.executeUpdate() != 1) throw new SQLException("Expected exactly one terminal " + table + " row");
				}
			}
			copy("UPDATE compact_state s JOIN gate_state p USING(match_id) SET s.revision=p.revision,"
				+ "s.generation=p.generation,s.snapshot=p.snapshot,s.digest=p.digest,s.checksum=p.checksum,s.summary=p.summary,"
				+ "s.terminal=p.terminal,s.playable_until=p.playable_until,s.computer_work_until=p.computer_work_until WHERE s.match_id=?", id);
			copy("UPDATE ffb_prepared_matches s JOIN gate_document p USING(match_id) SET s.document_version=p.document_version,"
				+ "s.document_json=p.document_json WHERE s.match_id=?", id);
			db.commit();
		} catch (SQLException exception) {
			db.rollback();
			throw exception;
		} finally {
			db.setAutoCommit(true);
		}
	}
}
