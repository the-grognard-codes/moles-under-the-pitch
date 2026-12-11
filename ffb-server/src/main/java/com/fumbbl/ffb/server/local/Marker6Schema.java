package com.fumbbl.ffb.server.local;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/** Read-only structural verification for the separately provisioned browser database. */
final class Marker6Schema {
	void verify(Connection connection) throws SQLException {
		verifyMarker(connection);
		verifyTables(connection, true);
		verifySkillUsePreferences(connection);
		verifyCompactTables(connection, true);
	}

	void verifyLegacyTables(Connection connection) throws SQLException {
		verifyTables(connection, true);
		verifySkillUsePreferences(connection);
		verifyRecoveryJournal(connection);
	}

	void verifyTables(Connection connection, boolean acknowledgements) throws SQLException {
		String[] memberColumns = new String[] {"matchid|char(36)|NO|ascii|ascii_bin", "account_id|char(36)|NO|ascii|ascii_bin", "role|enum('home','away')|NO|ascii|ascii_bin"};
		Set<String> memberIndexes = set("PRIMARY|0|matchid", "PRIMARY|0|account_id", "ffb_v2_match_members_role|0|matchid", "ffb_v2_match_members_role|0|role");
		if (acknowledgements) {
			memberColumns = Arrays.copyOf(memberColumns, 4);
			memberColumns[3] = "acknowledged_at_epoch_ms|bigint unsigned|YES|null|null";
			memberIndexes.addAll(set("ffb_v2_match_members_visible|1|account_id|1", "ffb_v2_match_members_visible|1|acknowledged_at_epoch_ms|2", "ffb_v2_match_members_visible|1|matchid|3"));
		}
		verifyTable(connection, "ffb_v2_match_members", memberColumns, memberIndexes, set(), set());
		verifyTable(connection, "ffb_v2_account",
			new String[] {"account_id|char(36)|NO|ascii|ascii_bin", "state|enum('ACTIVE','DISABLED')|NO|ascii|ascii_bin"},
			set("PRIMARY|0|account_id"), set(), set());
		verifyTable(connection, "ffb_v2_identity",
			new String[] {"issuer|varchar(255)|NO|ascii|ascii_bin", "subject|varchar(255)|NO|ascii|ascii_bin", "account_id|char(36)|NO|ascii|ascii_bin", "state|enum('ACTIVE','REVOKED')|NO|ascii|ascii_bin"},
			set("PRIMARY|0|issuer", "PRIMARY|0|subject", "ffb_v2_identity_account|1|account_id"), set(), set("account_id|ffb_v2_account|account_id"));
		verifyTable(connection, "ffb_v2_account_scope",
			new String[] {"account_id|char(36)|NO|ascii|ascii_bin", "scope|enum('PLAYER','SPECTATOR','OWNER','ADMINISTRATOR')|NO|ascii|ascii_bin"},
			set("PRIMARY|0|account_id", "PRIMARY|0|scope"), set(), set("account_id|ffb_v2_account|account_id"));
		verifyTable(connection, "ffb_v2_saved_teams",
			new String[] {"team_id|char(36)|NO|ascii|ascii_bin", "owner_subject|char(36)|NO|ascii|ascii_bin", "document_version|int|NO|null|null", "catalog_version|varchar(80)|NO|ascii|ascii_bin", "document_json|text|NO|utf8mb4|utf8mb4_bin"},
			set("PRIMARY|0|team_id", "saved_team_owner|1|owner_subject"),
			set("document_versionbetween1and2147483646", "octet_lengthdocument_json<=16384"), set("owner_subject|ffb_v2_account|account_id"));
		verifyTable(connection, "ffb_v2_preparation_invites",
			new String[] {"matchid|char(36)|NO|ascii|ascii_bin", "token_hash|char(64)|NO|ascii|ascii_bin", "creator_account_id|char(36)|NO|ascii|ascii_bin", "expires_at_epoch_ms|bigint|NO|null|null", "generation|bigint|NO|null|null", "state|enum('ACTIVE','ACCEPTED','REVOKED')|NO|ascii|ascii_bin", "accepted_account_id|char(36)|YES|ascii|ascii_bin"},
			set("PRIMARY|0|matchid", "token_hash|0|token_hash"),
			set("expires_at_epoch_ms>0", "generation>0", "state='accepted'=accepted_account_idisnotnull"), set());
		verifyTable(connection, "ffb_v2_preparation_requests",
			new String[] {"matchid|char(36)|NO|ascii|ascii_bin", "account_id|char(36)|NO|ascii|ascii_bin", "request_id|varchar(100)|NO|ascii|ascii_bin", "fingerprint|varchar(255)|NO|ascii|ascii_bin"},
			set("PRIMARY|0|matchid", "PRIMARY|0|account_id", "PRIMARY|0|request_id"), set("octet_lengthfingerprintbetween1and255"), set());
	}

	void verifyCompactTables(Connection connection, boolean playableUntil) throws SQLException {
		String[] columns = new String[] {"match_id|varbinary(128)|NO|null|null", "storage_version|tinyint|NO|null|null",
				"generation|bigint|NO|null|null", "revision|int|NO|null|null", "snapshot|longblob|NO|null|null",
				"checksum|char(64)|NO|ascii|ascii_bin", "digest|char(64)|NO|ascii|ascii_bin",
				"summary|text|NO|utf8mb4|utf8mb4_bin", "computer_work_until|bigint|NO|null|null", "terminal|tinyint(1)|NO|null|null"};
		Set<String> indexes = set("PRIMARY|0|match_id|1");
		if (playableUntil) {
			columns = Arrays.copyOf(columns, columns.length + 1);
			columns[columns.length - 1] = "playable_until|bigint|NO|null|null";
			indexes.add("playable_until|1|playable_until|1");
		}
		verifyTable(connection, "compact_state", columns, indexes, set(), set());
		verifyTable(connection, "compact_record",
			new String[] {"match_id|varbinary(128)|NO|null|null", "revision|int|NO|null|null",
				"generation|bigint|NO|null|null", "record_json|mediumblob|NO|null|null", "keyframe|mediumblob|YES|null|null"},
			set("PRIMARY|0|match_id|1", "PRIMARY|0|revision|2"), set(), set("match_id|compact_state|match_id"));
		verifyTable(connection, "compact_receipt",
			new String[] {"match_id|varbinary(128)|NO|null|null", "actor|varbinary(128)|NO|null|null",
				"request_id|varbinary(256)|NO|null|null", "fingerprint|char(64)|NO|ascii|ascii_bin",
				"revision|int|NO|null|null", "code|varchar(64)|NO|utf8mb4|utf8mb4_bin", "errors|blob|YES|null|null"},
			set("PRIMARY|0|match_id|1", "PRIMARY|0|actor|2", "PRIMARY|0|request_id|3"), set(), set("match_id|compact_state|match_id"));
		verifyTable(connection, "compact_chat",
			new String[] {"match_id|varbinary(128)|NO|null|null", "chat_index|smallint unsigned|NO|null|null",
				"at_ms|bigint|NO|null|null", "revision|int|NO|null|null", "author_id|varbinary(36)|NO|null|null",
				"author_role|varchar(9)|NO|ascii|ascii_bin", "request_id|varbinary(100)|NO|null|null",
				"message_text|varchar(300)|NO|utf8mb4|utf8mb4_bin", "spectator_number|smallint unsigned|YES|null|null"},
			set("PRIMARY|0|match_id|1", "PRIMARY|0|chat_index|2",
				"chat_request|0|match_id|1", "chat_request|0|author_id|2", "chat_request|0|request_id|3",
				"chat_author_index|1|match_id|1", "chat_author_index|1|author_id|2", "chat_author_index|1|chat_index|3",
				"chat_author_number|1|match_id|1", "chat_author_number|1|author_id|2", "chat_author_number|1|spectator_number|3",
				"chat_number|1|match_id|1", "chat_number|1|spectator_number|2"), set(), set("match_id|compact_state|match_id"));
		try (Statement statement = connection.createStatement(); ResultSet rows = statement.executeQuery(
			"SELECT COUNT(*) FROM information_schema.REFERENTIAL_CONSTRAINTS WHERE CONSTRAINT_SCHEMA=DATABASE() "
				+ "AND TABLE_NAME IN ('compact_record','compact_receipt','compact_chat') AND UNIQUE_CONSTRAINT_SCHEMA=DATABASE() "
				+ "AND UPDATE_RULE='RESTRICT' AND DELETE_RULE='RESTRICT'")) {
			if (!rows.next() || rows.getInt(1) != 3) throw new SQLException("Compact match foreign-key rules mismatch");
		}
	}

	private void verifyMarker(Connection connection) throws SQLException {
		try (Statement statement = connection.createStatement(); ResultSet rows = statement.executeQuery("SELECT version FROM ffb_local_schema")) {
			if (!rows.next() || rows.getInt(1) != LocalSchema.CURRENT_VERSION || rows.next()) throw new SQLException("Compact match schema version " + LocalSchema.CURRENT_VERSION + " is required");
		}
	}

	void verifySkillUsePreferences(Connection connection) throws SQLException {
		verifyTable(connection, "ffb_v2_skill_use_preferences",
			new String[] {"account_id|char(36)|NO|ascii|ascii_bin", "use_case|varchar(32)|NO|ascii|ascii_bin", "mode|enum('always-use','always-ask')|NO|ascii|ascii_bin"},
			set("PRIMARY|0|account_id", "PRIMARY|0|use_case"),
			set("use_casein'catch','dodge-movement','dodge-block','sure-feet','fend','steady-footing','strip-ball','sure-hands','tackle-movement','tackle-block','taunt','wrestle-attacker','wrestle-defender','pass-ball','pass-bomb','grab','stand-firm','pick-me-up'"),
			set("account_id|ffb_v2_account|account_id"));
	}

	void verifyRecoveryJournal(Connection connection) throws SQLException {
		verifyTable(connection, "ffb_match_recovery_journal",
			new String[] {"matchid|char(36)|NO|ascii|ascii_bin", "generation|bigint|NO|null|null", "record_json|longtext|NO|utf8mb4|utf8mb4_bin", "decoded_bytes|int|NO|null|null"},
			set("PRIMARY|0|matchid", "PRIMARY|0|generation"),
			set("generation>0", "octet_lengthrecord_json<=4194304", "decoded_bytesbetween1and4194304"),
			set("matchid|ffb_match_recovery|matchid"));
	}

	private void verifyTable(Connection connection, String name, String[] expectedColumns, Set<String> expectedIndexes, Set<String> expectedChecks, Set<String> expectedReferences) throws SQLException {
		try (Statement statement = connection.createStatement()) {
			try (ResultSet table = statement.executeQuery("SELECT ENGINE FROM information_schema.TABLES WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='" + name + "'")) {
				if (!table.next() || !"InnoDB".equalsIgnoreCase(table.getString(1)) || table.next()) throw new SQLException("Marker-6 table missing or has the wrong engine: " + name);
			}
			try (ResultSet columns = statement.executeQuery("SELECT COLUMN_NAME,COLUMN_TYPE,IS_NULLABLE,CHARACTER_SET_NAME,COLLATION_NAME FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='" + name + "' ORDER BY ORDINAL_POSITION")) {
				for (String expected : expectedColumns) {
					if (!columns.next()) throw new SQLException("Marker-6 columns missing: " + name);
					String actual = columns.getString(1) + "|" + normalizeType(columns.getString(2)) + "|" + columns.getString(3) + "|" + columns.getString(4) + "|" + columns.getString(5);
					if (!expected.equals(actual)) throw new SQLException("Marker-6 column mismatch: " + name);
				}
				if (columns.next()) throw new SQLException("Unexpected marker-6 column: " + name);
			}
			Set<String> indexes = new HashSet<>();
			try (ResultSet rows = statement.executeQuery("SELECT INDEX_NAME,NON_UNIQUE,COLUMN_NAME,SEQ_IN_INDEX,SUB_PART FROM information_schema.STATISTICS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='" + name + "'")) {
				while (rows.next()) {
					if (name.startsWith("compact_") && rows.getObject(5) != null) throw new SQLException("Unexpected compact match index prefix: " + name);
					if ("ffb_v2_match_members".equals(name) && "ffb_v2_match_members_account".equals(rows.getString(1))) {
						if (rows.getInt(2) != 1 || !(rows.getInt(4) == 1 && "account_id".equals(rows.getString(3))
							|| rows.getInt(4) == 2 && "matchid".equals(rows.getString(3)))) throw new SQLException("Current match index has the wrong shape");
					}
					indexes.add(rows.getString(1) + "|" + rows.getInt(2) + "|" + rows.getString(3)
						+ (name.startsWith("compact_") || "ffb_v2_match_members_visible".equals(rows.getString(1)) ? "|" + rows.getInt(4) : ""));
				}
			}
			if ("ffb_v2_match_members".equals(name)
				&& indexes.containsAll(set("ffb_v2_match_members_account|1|account_id", "ffb_v2_match_members_account|1|matchid")))
				indexes.removeAll(set("ffb_v2_match_members_account|1|account_id", "ffb_v2_match_members_account|1|matchid"));
			if (!indexes.equals(expectedIndexes)) throw new SQLException("Marker-6 index mismatch: " + name);
			Set<String> checks = new HashSet<>();
			try (ResultSet rows = statement.executeQuery("SELECT CHECK_CLAUSE FROM information_schema.CHECK_CONSTRAINTS WHERE CONSTRAINT_SCHEMA=DATABASE() AND TABLE_NAME='" + name + "'")) {
				while (rows.next()) checks.add(normalizeCheck(rows.getString(1)));
			}
			if (!checks.equals(expectedChecks)) throw new SQLException("Marker-6 constraint mismatch: " + name);
			Set<String> references = new HashSet<>();
			try (ResultSet rows = statement.executeQuery("SELECT COLUMN_NAME,REFERENCED_TABLE_NAME,REFERENCED_COLUMN_NAME FROM information_schema.KEY_COLUMN_USAGE WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='" + name + "' AND REFERENCED_TABLE_NAME IS NOT NULL")) {
				while (rows.next()) references.add(rows.getString(1) + "|" + rows.getString(2) + "|" + rows.getString(3));
			}
			if (!references.equals(expectedReferences)) throw new SQLException("Marker-6 foreign-key mismatch: " + name);
			try (ResultSet rows = statement.executeQuery("SELECT COUNT(*) FROM information_schema.TRIGGERS WHERE TRIGGER_SCHEMA=DATABASE() AND EVENT_OBJECT_TABLE='" + name + "'")) {
				if (!rows.next() || rows.getInt(1) != 0) throw new SQLException("Unexpected marker-6 trigger: " + name);
			}
		}
	}

	void ensureCurrentMatchIndex(Connection connection) throws SQLException {
		verify(connection);
		try (Statement statement = connection.createStatement()) {
			try (ResultSet rows = statement.executeQuery("SELECT COUNT(*) FROM information_schema.STATISTICS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='ffb_v2_match_members' AND INDEX_NAME='ffb_v2_match_members_account'")) {
				if (!rows.next()) throw new SQLException("Unable to inspect current match index");
				if (rows.getInt(1) == 2) return;
				if (rows.getInt(1) != 0) throw new SQLException("Current match index has the wrong shape");
			}
			LocalAcceptanceBootstrap.executeResource(statement, "/local-schema/007-current-matches-index.sql");
		}
		verify(connection);
	}

	private String normalizeType(String value) { return value.replace("smallint(5) unsigned", "smallint unsigned").replace("tinyint(4)", "tinyint").replace("int(11)", "int").replace("bigint(20)", "bigint"); }
	private String normalizeCheck(String value) { return value.toLowerCase(Locale.ROOT).replaceAll("[\\s`()]+", ""); }
	private Set<String> set(String... values) { return new HashSet<>(Arrays.asList(values)); }
}
