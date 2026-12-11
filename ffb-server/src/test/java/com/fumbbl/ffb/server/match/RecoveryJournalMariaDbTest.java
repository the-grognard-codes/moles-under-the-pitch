package com.fumbbl.ffb.server.match;

import com.fumbbl.ffb.server.db.ContractDatabase;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.Scanner;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Real transactions only in the explicitly provisioned, empty, loopback test database. */
class RecoveryJournalMariaDbTest {
	@Test void membershipAcknowledgementsRemainAccountScoped() throws Exception {
		String url = ContractDatabase.url("RECOVERY_JOURNAL_TEST_JDBC_URL");
		String password = System.getenv("RECOVERY_JOURNAL_TEST_PASSWORD");
		Assumptions.assumeTrue(url != null && password != null, "Opt-in empty recovery journal test database required");
		if (!ContractDatabase.provisioned() && !url.matches("jdbc:mariadb://127\\.0\\.0\\.1:[0-9]+/ffb_recovery_journal_test"))
			throw new IllegalArgumentException("Only the isolated contract database is allowed");
		JdbcMatchRepository.Connections connections = () -> DriverManager.getConnection(url, ContractDatabase.user(), password);
		try (var connection = connections.open(); var sql = connection.createStatement(); var rows = sql.executeQuery("SHOW TABLES")) {
			assertFalse(rows.next(), "Test schema must be empty before any write");
		}
		String id = "00000000-0000-0000-0000-000000000021";
		try (var connection = connections.open(); var sql = connection.createStatement()) {
			try {
				resource(sql, "/local-schema/003-prepared-matches.sql");
				resource(sql, "/local-schema/006-v2-membership.sql");
				sql.execute("CREATE TABLE ffb_local_schema (version INT NOT NULL PRIMARY KEY)");
				sql.execute("INSERT INTO ffb_local_schema VALUES (10)");
				resource(sql, "/local-schema/011-expired-match-acknowledgement.sql");
				sql.execute("INSERT INTO ffb_prepared_matches VALUES ('" + id + "',3,'{}')");
				sql.execute("INSERT INTO ffb_v2_match_members VALUES ('" + id + "','aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa','home',NULL),"
					+ "('" + id + "','cccccccc-cccc-cccc-cccc-cccccccccccc','away',NULL)");
				verifyAccountAcknowledgements(connections, id);
			} finally {
				for (String table : List.of("ffb_local_schema", "ffb_prepared_matches", "ffb_v2_match_members", "ffb_v2_identity", "ffb_v2_account_scope", "ffb_v2_account"))
					sql.executeUpdate("DROP TABLE IF EXISTS " + table);
			}
		}
	}

	private void verifyAccountAcknowledgements(JdbcMatchRepository.Connections connections, String matchId) throws Exception {
		JdbcMatchMembershipRepository members = new JdbcMatchMembershipRepository(connections::open);
		String home = members.accountForRole(matchId, "home"), away = members.accountForRole(matchId, "away");
		assertEquals(Boolean.FALSE, members.acknowledged(matchId, home));
		try (var pool = java.util.concurrent.Executors.newFixedThreadPool(2)) {
			var gate = new java.util.concurrent.CountDownLatch(1);
			var first = pool.submit(() -> { gate.await(); members.acknowledge(matchId, home, 500); return null; });
			var second = pool.submit(() -> { gate.await(); members.acknowledge(matchId, home, 501); return null; });
			gate.countDown();
			first.get(); second.get();
		}
		String timestampQuery = "SELECT acknowledged_at_epoch_ms FROM ffb_v2_match_members WHERE matchid='" + matchId + "' AND role='home'";
		String first = scalar(connections, timestampQuery);
		assertTrue(List.of("500", "501").contains(first));
		members.acknowledge(matchId, home, 1000);
		assertEquals(first, scalar(connections, timestampQuery));
		assertEquals(Boolean.FALSE, members.acknowledged(matchId, away));
		assertTrue(members.isActive(matchId));
		assertEquals("home", members.find(matchId, home).role);

		String account = "bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb";
		try (Connection connection = connections.open(); Statement sql = connection.createStatement()) {
			for (int n = 1; n <= 205; n++) {
				String id = new java.util.UUID(1, n).toString();
				sql.addBatch("INSERT INTO ffb_prepared_matches VALUES ('" + id + "',3,'{}')");
				sql.addBatch("INSERT INTO ffb_v2_match_members VALUES ('" + id + "','" + account + "','home'," + (n <= 103 ? "900" : "NULL") + ")");
			}
			sql.executeBatch();
			try (PreparedStatement plan = connection.prepareStatement("EXPLAIN " + JdbcMatchMembershipRepository.CURRENT_MATCHES_SQL)) {
				plan.setString(1, account); plan.setString(2, "");
				try (ResultSet rows = plan.executeQuery()) {
					assertTrue(rows.next());
					assertEquals("m", rows.getString("table"));
					assertEquals("ffb_v2_match_members_visible", rows.getString("key"));
					assertFalse(rows.getString("Extra").contains("filesort"));
				}
			}
		}
		List<MatchMembership> page = members.unfinishedMatches(account, null);
		assertEquals(101, page.size());
		assertEquals(new java.util.UUID(1, 104).toString(), page.getFirst().matchId);
		List<MatchMembership> last = members.unfinishedMatches(account, page.get(99).matchId);
		assertEquals(2, last.size());
		assertEquals(page.get(100).matchId, last.getFirst().matchId);
	}

	private String scalar(JdbcMatchRepository.Connections connections, String query) throws SQLException {
		try (Connection connection = connections.open(); Statement sql = connection.createStatement(); ResultSet rows = sql.executeQuery(query)) {
			assertTrue(rows.next()); return rows.getString(1);
		}
	}
	private void resource(Statement sql, String name) throws Exception {
		try (InputStream input = getClass().getResourceAsStream(name); Scanner scanner = new Scanner(input, StandardCharsets.UTF_8.name()).useDelimiter("\\A")) {
			String text = scanner.next().replaceAll("(?m)--[^\\r\\n]*", "");
			for (String statement : text.split(";")) if (!statement.trim().isEmpty()) sql.execute(statement.trim());
		}
	}
}
