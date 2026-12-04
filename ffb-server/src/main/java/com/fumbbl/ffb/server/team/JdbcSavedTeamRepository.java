package com.fumbbl.ffb.server.team;

import com.fumbbl.ffb.server.db.JdbcConnections.CommitNotStarted;
import com.fumbbl.ffb.server.local.LocalSchema;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

/** Dedicated short JDBC transactions; never shares the legacy game updater connection. */
public final class JdbcSavedTeamRepository implements SavedTeamRepository {
	public interface Connections { Connection open() throws SQLException; }
	private final Connections connections;
	private final String table;
	private final boolean accounts;
	public JdbcSavedTeamRepository(Connections connections) { this(connections, false); }
	public JdbcSavedTeamRepository(Connections connections, boolean accounts) {
		this.connections = connections; this.accounts = accounts;
		this.table = accounts ? "ffb_v2_saved_teams" : "ffb_saved_teams";
	}

	@Override
	public Record find(String owner, String teamId) throws SQLException {
		try (Connection connection = connections.open(); PreparedStatement query = connection.prepareStatement(
			"SELECT team_id, owner_subject, document_version, catalog_version, document_json FROM " + table + " WHERE owner_subject=? AND team_id=?")) {
			query.setString(1, owner); query.setString(2, teamId);
			try (ResultSet rows = query.executeQuery()) { return rows.next() ? record(rows) : null; }
		}
	}

	@Override
	public List<Record> list(String owner) throws SQLException {
		try (Connection connection = connections.open(); PreparedStatement query = connection.prepareStatement(
			"SELECT team_id, owner_subject, document_version, catalog_version, document_json FROM " + table + " WHERE owner_subject=? ORDER BY team_id LIMIT 50")) {
			query.setString(1, owner);
			List<Record> result = new ArrayList<>();
			try (ResultSet rows = query.executeQuery()) { while (rows.next()) result.add(record(rows)); }
			return result;
		}
	}

	@Override
	public void insert(Record record) throws SQLException {
		boolean commitAttempted = false;
		try (Connection connection = connections.open()) {
			connection.setAutoCommit(false);
			try {
				// Serialize capacity checks across JVMs as well as connections. At most 50 documents per local owner.
				lockWrites(connection);
				checkName(connection, record);
				try (PreparedStatement count = connection.prepareStatement("SELECT COUNT(*) FROM " + table + " WHERE owner_subject=?")) {
					count.setString(1, record.owner);
					try (ResultSet rows = count.executeQuery()) {
						if (!rows.next() || rows.getInt(1) >= 50) throw new SQLException("Saved-team capacity reached", "54000");
					}
				}
				try (PreparedStatement insert = connection.prepareStatement(
					"INSERT INTO " + table + "(team_id,owner_subject,document_version,catalog_version,document_json) VALUES (?,?,?,?,?)")) {
					insert.setString(1, record.teamId); insert.setString(2, record.owner); insert.setInt(3, record.documentVersion);
					insert.setString(4, record.catalogVersion); insert.setString(5, record.json); insert.executeUpdate();
				}
				commitAttempted = true;
				connection.commit();
			} catch (SQLException exception) { rollback(connection, exception); throw exception; }
		} catch (SQLException failure) { if (commitAttempted && !(failure instanceof CommitNotStarted)) throw new OutcomeUnknown(record, failure); throw failure; }
	}

	@Override
	public boolean replace(Record record, int expectedVersion) throws SQLException {
		boolean commitAttempted = false;
		try (Connection connection = connections.open()) {
			connection.setAutoCommit(false);
			try {
				// Use the insert lock for renames too: concurrent create/update cannot reserve the same account name.
				if (accounts) { lockWrites(connection); checkName(connection, record); }
				try (PreparedStatement update = connection.prepareStatement(
					"UPDATE " + table + " SET document_version=?,catalog_version=?,document_json=? WHERE team_id=? AND owner_subject=? AND document_version=?")) {
					update.setInt(1, record.documentVersion); update.setString(2, record.catalogVersion); update.setString(3, record.json);
					update.setString(4, record.teamId); update.setString(5, record.owner); update.setInt(6, expectedVersion);
					boolean changed = update.executeUpdate() == 1;
					if (changed) { commitAttempted = true; connection.commit(); } else connection.rollback();
					return changed;
				}
			} catch (SQLException exception) { rollback(connection, exception); throw exception; }
		} catch (SQLException failure) { if (commitAttempted && !(failure instanceof CommitNotStarted)) throw new OutcomeUnknown(record, failure); throw failure; }
	}

	@Override
	public boolean delete(String owner, String teamId, int expectedVersion) throws SQLException {
		boolean commitAttempted = false;
		Record prior = find(owner, teamId);
		try (Connection connection = connections.open()) {
			connection.setAutoCommit(false);
			try (PreparedStatement statement = connection.prepareStatement(
				"DELETE FROM " + table + " WHERE owner_subject=? AND team_id=? AND document_version=?")) {
				statement.setString(1, owner); statement.setString(2, teamId); statement.setInt(3, expectedVersion);
				boolean changed = statement.executeUpdate() == 1;
				if (changed) { commitAttempted = true; connection.commit(); } else connection.rollback();
				return changed;
			} catch (SQLException exception) { rollback(connection, exception); throw exception; }
		} catch (SQLException failure) { if (commitAttempted && !(failure instanceof CommitNotStarted)) throw new OutcomeUnknown(prior, failure); throw failure; }
	}

	private void lockWrites(Connection connection) throws SQLException {
		try (PreparedStatement lock = connection.prepareStatement("SELECT version FROM ffb_local_schema FOR UPDATE");
			ResultSet rows = lock.executeQuery()) {
			if (!rows.next()) throw new SQLException("Saved-team schema unavailable");
			int schemaVersion = rows.getInt(1);
			if (accounts ? schemaVersion < 7 || schemaVersion > LocalSchema.CURRENT_VERSION : schemaVersion < 2 || schemaVersion > 5) throw new SQLException("Saved-team schema unavailable");
		}
	}

	private void checkName(Connection connection, Record record) throws SQLException {
		if (!accounts) return;
		SavedTeamNames names = new SavedTeamNames();
		String key = names.documentKey(record.json);
		if (key.isEmpty()) return;
		try (PreparedStatement query = connection.prepareStatement(
			"SELECT team_id, document_json FROM " + table + " WHERE owner_subject=? FOR UPDATE")) {
			query.setString(1, record.owner);
			try (ResultSet rows = query.executeQuery()) {
				while (rows.next()) {
					if (!record.teamId.equals(rows.getString(1)) && key.equals(names.documentKey(rows.getString(2)))) throw new NameTaken();
				}
			}
		}
	}

	private void rollback(Connection connection, SQLException cause) {
		try { connection.rollback(); } catch (SQLException failure) { cause.addSuppressed(failure); }
	}
	private Record record(ResultSet rows) throws SQLException {
		return new Record(rows.getString(1), rows.getString(2), rows.getInt(3), rows.getString(4), rows.getString(5));
	}
}
