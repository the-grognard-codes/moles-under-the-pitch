package com.fumbbl.ffb.server.local;

import com.fumbbl.ffb.server.FantasyFootballServer;
import com.fumbbl.ffb.server.db.ContractDatabase;
import com.fumbbl.ffb.server.db.DbConnectionManager;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

/** Opt-in check against a dedicated empty schema; never touches the dev-local database. */
class BrowserSchemaMariaDbTest {

	@Test void freshBootstrapCreatesAndVerifiesOnlyBrowserTables() throws Exception {
		String url = ContractDatabase.url("BROWSER_ONLY_TEST_JDBC_URL");
		String passwordFile = System.getenv("BROWSER_ONLY_TEST_PASSWORD_FILE");
		Assumptions.assumeTrue(url != null && passwordFile != null, "Dedicated empty browser schema required");
		if (!ContractDatabase.provisioned() && !url.matches("jdbc:mariadb://127\\.0\\.0\\.1:[0-9]+/ffb_browser_only_test"))
			throw new IllegalArgumentException("Only the isolated browser schema is allowed");
		DbConnectionManager manager = new DbConnectionManager(mock(FantasyFootballServer.class));
		manager.setDbUrl(url);
		manager.setDbUser(ContractDatabase.user());
		manager.setDbPassword(Files.readString(Path.of(passwordFile), StandardCharsets.UTF_8).trim());
		try (Connection connection = manager.openDbConnection(); Statement sql = connection.createStatement();
			 ResultSet tables = sql.executeQuery("SHOW TABLES")) {
			assertFalse(tables.next(), "The test requires a fresh empty database before any write");
		}
		LocalAcceptanceBootstrap.bootstrap(manager);
		new LocalSchema().initialize(manager);
		Set<String> actual = new HashSet<>();
		try (Connection connection = manager.openDbConnection(); Statement sql = connection.createStatement()) {
			try (ResultSet tables = sql.executeQuery("SHOW TABLES")) { while (tables.next()) actual.add(tables.getString(1)); }
			try (ResultSet version = sql.executeQuery("SELECT version FROM ffb_local_schema")) {
				assertTrue(version.next(), "Missing schema version");
				assertEquals(latestMigrationVersion(), version.getInt(1));
			}
		}
		assertEquals(Set.of("compact_chat", "compact_record", "compact_receipt", "compact_state", "ffb_local_schema", "ffb_saved_teams", "ffb_prepared_matches",
			"ffb_v2_match_members", "ffb_v2_account",
			"ffb_v2_identity", "ffb_v2_account_scope", "ffb_v2_saved_teams", "ffb_v2_preparation_invites",
			"ffb_v2_preparation_requests", "ffb_v2_skill_use_preferences"), actual);
		try (Connection connection = manager.openDbConnection(); Statement sql = connection.createStatement()) {
			LocalAcceptanceBootstrap.executeResource(sql, "/local-schema/005-match-recovery.sql");
			LocalAcceptanceBootstrap.executeResource(sql, "/local-schema/009-recovery-journal.sql");
			sql.execute("ALTER TABLE compact_state DROP COLUMN playable_until");
			sql.execute("UPDATE ffb_local_schema SET version=12");
			sql.execute("CREATE TABLE ffb_games_info (id INT PRIMARY KEY)");
			sql.execute("INSERT INTO ffb_games_info VALUES (1)");
			connection.commit();
			assertEquals("Acceptance table is not empty: ffb_games_info",
				assertThrows(SQLException.class, () -> LocalAcceptanceBootstrap.bootstrap(manager)).getMessage());
			try (ResultSet version = sql.executeQuery("SELECT version FROM ffb_local_schema")) {
				assertTrue(version.next());
				assertEquals(12, version.getInt(1));
			}
			sql.execute("DROP TABLE ffb_games_info");
			LocalAcceptanceBootstrap.executeResource(sql, "/local-schema/013-compact-playable-until.sql");
			verifyLegacyRetirement(manager, connection, sql);

			sql.execute("CREATE TABLE ffb_match_spectator_consent (legacy INT)");
			try {
				LocalAcceptanceBootstrap.bootstrap(manager);
				sql.execute("INSERT INTO ffb_match_spectator_consent VALUES (1)");
				connection.commit();
				assertThrows(SQLException.class, () -> LocalAcceptanceBootstrap.bootstrap(manager));
			} finally {
				sql.execute("DROP TABLE ffb_match_spectator_consent");
			}
			sql.execute("ALTER TABLE compact_record MODIFY record_json BLOB NOT NULL");
			try {
				assertThrows(SQLException.class, () -> new LocalSchema().initialize(manager));
			} finally {
				sql.execute("ALTER TABLE compact_record MODIFY record_json MEDIUMBLOB NOT NULL");
			}
		}
		new LocalSchema().initialize(manager);
	}

	private void verifyLegacyRetirement(DbConnectionManager manager, Connection connection, Statement sql) throws SQLException {
		sql.execute("INSERT INTO ffb_match_recovery (matchid, generation, artifact_json) VALUES ('legacy',1,'{}')");
		sql.execute("INSERT INTO ffb_match_recovery_journal VALUES ('legacy',2,'{}',2)");
		sql.execute("INSERT INTO compact_state VALUES ('compact',4,1,0,0x00FF,REPEAT('a',64),REPEAT('b',64),'{}',0,0,0)");
		connection.commit();

		SQLException refusal = assertThrows(SQLException.class, () -> LocalAcceptanceBootstrap.bootstrap(manager));
		assertEquals("45000", refusal.getSQLState());
		assertQueryValue(sql, "SELECT version FROM ffb_local_schema", "13");
		assertQueryValue(sql, "SELECT COUNT(*) FROM ffb_match_recovery", "1");
		assertQueryValue(sql, "SELECT COUNT(*) FROM ffb_match_recovery_journal", "1");

		// An interrupted upgrade can leave the old marker and an already dropped journal.
		sql.execute("DELETE FROM ffb_match_recovery");
		sql.execute("DROP TABLE ffb_match_recovery_journal");
		LocalAcceptanceBootstrap.bootstrap(manager);

		assertQueryValue(sql, "SELECT version FROM ffb_local_schema", "14");
		assertQueryValue(sql, "SELECT COUNT(*) FROM information_schema.TABLES WHERE TABLE_SCHEMA=DATABASE() "
			+ "AND TABLE_NAME IN ('ffb_match_recovery', 'ffb_match_recovery_journal')", "0");
		assertQueryValue(sql, "SELECT HEX(snapshot) FROM compact_state WHERE match_id='compact'", "00FF");
	}

	private void assertQueryValue(Statement sql, String query, String expected) throws SQLException {
		try (ResultSet row = sql.executeQuery(query)) {
			assertTrue(row.next(), query);
			assertEquals(expected, row.getString(1), query);
		}
	}

	private int latestMigrationVersion() throws Exception {
		var migrations = LocalSchema.class.getResource("/local-schema");
		assertNotNull(migrations, "Missing local schema migration resources");
		try (var files = Files.list(Path.of(migrations.toURI()))) {
			return files.map(path -> path.getFileName().toString())
				.filter(name -> name.matches("[0-9]{3}-.*\\.sql"))
				.mapToInt(name -> Integer.parseInt(name.substring(0, 3)))
				.max().orElseThrow(() -> new AssertionError("No numbered local schema migrations found"));
		}
	}
}
