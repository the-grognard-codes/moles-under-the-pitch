package com.fumbbl.ffb.server.match;

import com.fumbbl.ffb.server.team.SavedTeamService;
import com.fumbbl.ffb.server.team.bb2025.RosterCatalog;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.EnumSet;
import java.util.List;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class JdbcV2PrincipalDirectoryTest {
	private static final String ACCOUNT = "aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa";
	private static final Clock CLOCK = Clock.fixed(Instant.ofEpochMilli(1000), ZoneOffset.UTC);

	@Test void reauthorizationRejectsLegacyOrExpiredPrincipalBeforeAnyDatabaseAccess() throws Exception {
		JdbcV2PrincipalDirectory directory = new JdbcV2PrincipalDirectory(() -> { throw new AssertionError("database should not be opened"); }, CLOCK);

		assertThrows(V2PrincipalAuthenticator.Rejected.class, () -> directory.reauthorize(new AuthenticatedPrincipal(ACCOUNT, EnumSet.of(ApplicationScope.PLAYER), 2000)));
		assertThrows(V2PrincipalAuthenticator.Rejected.class, () -> directory.reauthorize(new AuthenticatedPrincipal(ACCOUNT, EnumSet.of(ApplicationScope.PLAYER), 1000, "issuer", "subject")));
	}

	@Test void reauthorizationLoadsCurrentScopesAndNeverCreatesAnAccount() throws Exception {
		Connection connection = mock(Connection.class);
		PreparedStatement statement = mock(PreparedStatement.class);
		when(connection.prepareStatement(anyString())).thenReturn(statement);
		ResultSet scopes = rows("SPECTATOR");
		when(statement.executeQuery()).thenReturn(scopes);
		JdbcV2PrincipalDirectory directory = new JdbcV2PrincipalDirectory(() -> connection, CLOCK);
		AuthenticatedPrincipal original = new AuthenticatedPrincipal(ACCOUNT, EnumSet.of(ApplicationScope.PLAYER), 2000, "issuer", "subject");

		AuthenticatedPrincipal refreshed = directory.reauthorize(original);

		assertFalse(refreshed.hasScope(ApplicationScope.PLAYER));
		assertTrue(refreshed.hasScope(ApplicationScope.SPECTATOR));
		verify(connection, never()).setAutoCommit(false);
		verify(statement, times(1)).executeQuery();
		verify(connection).prepareStatement(contains("i.state='ACTIVE' AND a.state='ACTIVE'"));
		verify(statement).setString(1, "issuer"); verify(statement).setString(2, "subject");
		verify(statement).setString(3, ACCOUNT);
	}

	@Test void absentInactiveOrUnknownScopeRowsFailClosed() throws Exception {
		for (String[] values : new String[][] { {}, { "UNKNOWN_SCOPE" } }) {
			Connection connection = mock(Connection.class); PreparedStatement statement = mock(PreparedStatement.class);
			when(connection.prepareStatement(anyString())).thenReturn(statement);
			ResultSet result = rows(values);
			when(statement.executeQuery()).thenReturn(result);
			JdbcV2PrincipalDirectory directory = new JdbcV2PrincipalDirectory(() -> connection, CLOCK);
			assertThrows(V2PrincipalAuthenticator.Rejected.class, () -> directory.reauthorize(
				new AuthenticatedPrincipal(ACCOUNT, EnumSet.of(ApplicationScope.PLAYER), 2000, "issuer", "subject")));
		}
	}

	@Test
	void existingIdentityRetainsScopesAndAccessToHistoricalTeams() throws Exception {
		Connection db = mock(Connection.class);
		PreparedStatement query = mock(PreparedStatement.class);
		when(db.prepareStatement(anyString())).thenReturn(query);
		ResultSet account = rows(SavedTeamCompatibilityTest.ACCOUNT), activeAccount = rows("ACTIVE"), activeIdentity = rows("ACTIVE");
		ResultSet scopes = rows("PLAYER", "SPECTATOR"), refreshed = rows("PLAYER", "SPECTATOR");
		when(query.executeQuery()).thenReturn(account, activeAccount, activeIdentity, scopes, refreshed);
		var directory = new JdbcV2PrincipalDirectory(() -> db, CLOCK);
		var identity = new VerifiedIdentity("issuer", "subject", 2000);
		var principal = directory.reauthorize(directory.authenticate(identity));
		assertEquals(identity.issuer, principal.issuer());
		assertEquals(identity.subject, principal.subject());
		assertEquals(SavedTeamCompatibilityTest.ACCOUNT, principal.accountId());
		assertTrue(principal.hasScope(ApplicationScope.PLAYER));
		assertTrue(principal.hasScope(ApplicationScope.SPECTATOR));
		var rows = new SavedTeamCompatibilityTest.Rows();
		for (int index = 2; index <= 4; index++) rows.insert(SavedTeamCompatibilityTest.row(index));
		var teams = new SavedTeamService<>(rows, new RosterCatalog());
		assertEquals(List.of("MIGRATION_REQUIRED", "CURRENT", "CURRENT"),
			teams.summaries(principal.accountId()).stream().map(summary -> summary.eligibility).toList());
		verify(query, never()).executeUpdate();
		verify(query, never()).executeBatch();
		verify(db, never()).setAutoCommit(false);
	}

	private ResultSet rows(String... values) throws Exception {
		ResultSet rows = mock(ResultSet.class);
		Boolean[] next = new Boolean[values.length + 1];
		for (int index = 0; index < values.length; index++) next[index] = true;
		next[values.length] = false;
		when(rows.next()).thenReturn(next[0], java.util.Arrays.copyOfRange(next, 1, next.length));
		if (values.length > 0) when(rows.getString(1)).thenReturn(values[0], java.util.Arrays.copyOfRange(values, 1, values.length));
		return rows;
	}
}
