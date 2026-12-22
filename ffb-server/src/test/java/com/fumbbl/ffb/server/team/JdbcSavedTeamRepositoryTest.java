package com.fumbbl.ffb.server.team;

import com.fumbbl.ffb.server.local.LocalSchema;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Map;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class JdbcSavedTeamRepositoryTest {
	@Test
	void savedTeamMigrationsDeclareTheCatalogColumnOnBothTables() throws Exception {
		var tables = Map.of("002-saved-teams.sql", "ffb_saved_teams", "006-v2-saved-teams.sql", "ffb_v2_saved_teams");
		for (var table : tables.entrySet()) {
			try (var source = LocalSchema.class.getResourceAsStream("/local-schema/" + table.getKey())) {
				assertNotNull(source, table.getKey());
				String migration = new String(source.readAllBytes(), StandardCharsets.UTF_8);
				var definition = Pattern.compile("(?is)CREATE\\s+TABLE\\s+" + table.getValue() + "\\s*\\((.*?)\\)\\s*ENGINE")
					.matcher(migration);
				assertTrue(definition.find(), table.getValue());
				assertEquals(1, Pattern.compile("(?im)^\\s*catalog_version\\s+VARCHAR\\(80\\)\\s+CHARACTER\\s+SET\\s+ascii"
					+ "\\s+COLLATE\\s+ascii_bin\\s+NOT\\s+NULL\\s*,").matcher(definition.group(1)).results().count(),
					table.getValue() + ".catalog_version");
			}
		}
	}

	@Test void refusedCommitIsNotReportedAsAnUnknownSave() throws Exception {
		when(statement.executeUpdate()).thenReturn(1);
		doThrow(new com.fumbbl.ffb.server.db.JdbcConnections.CommitNotStarted()).when(connection).commit();
		assertThrows(com.fumbbl.ffb.server.db.JdbcConnections.CommitNotStarted.class, () -> repository.replace(record, 1));
	}
	private Connection connection;
	private PreparedStatement statement;
	private JdbcSavedTeamRepository repository;
	private final SavedTeamRepository.Record record = new SavedTeamRepository.Record("team", "home", 2, "catalog", "canonical snapshot");
	@BeforeEach
	void setup() throws Exception {
		connection = mock(Connection.class); statement = mock(PreparedStatement.class);
		when(connection.prepareStatement(anyString())).thenReturn(statement);
		repository = new JdbcSavedTeamRepository(() -> connection);
	}
	@Test
	void replacementBindsOwnerAndExpectedVersionAndCommitsOnce() throws Exception {
		when(statement.executeUpdate()).thenReturn(1);
		assertTrue(repository.replace(record, 1));
		verify(statement).setString(5, "home"); verify(statement).setInt(6, 1);
		verify(connection).setAutoCommit(false); verify(connection).commit(); verify(connection, never()).rollback(); verify(connection).close();
	}
	@Test
	void staleReplacementRollsBackWithoutCommit() throws Exception {
		when(statement.executeUpdate()).thenReturn(0);
		assertFalse(repository.replace(record, 1)); verify(connection).rollback(); verify(connection, never()).commit(); verify(connection).close();
	}
	@Test
	void failedStatementAndFailedCommitBothRollBackAndClose() throws Exception {
		when(statement.executeUpdate()).thenThrow(new SQLException("failure"));
		assertThrows(SQLException.class, () -> repository.replace(record, 1)); verify(connection).rollback(); verify(connection).close();
		setup(); when(statement.executeUpdate()).thenReturn(1); doThrow(new SQLException("failure")).when(connection).commit();
		assertThrows(SavedTeamRepository.OutcomeUnknown.class, () -> repository.replace(record, 1)); verify(connection).rollback(); verify(connection).close();
	}
	@Test
	void failureClosingAcknowledgedCommitIsAnUnknownOutcomeNotARejectedWrite() throws Exception {
		when(statement.executeUpdate()).thenReturn(1); doThrow(new SQLException("close failure")).when(connection).close();
		assertThrows(SavedTeamRepository.OutcomeUnknown.class, () -> repository.replace(record, 1)); verify(connection).commit();
	}
	@Test
	void failedInsertAndCapacityCheckRollbackWithoutPartialRow() throws Exception {
		ResultSet rows = mock(ResultSet.class); when(statement.executeQuery()).thenReturn(rows);
		when(rows.next()).thenReturn(true); when(rows.getInt(1)).thenReturn(2, 0);
		when(statement.executeUpdate()).thenThrow(new SQLException("constraint failure"));
		assertThrows(SQLException.class, () -> repository.insert(record)); verify(connection).rollback(); verify(connection, never()).commit();
		setup(); rows = mock(ResultSet.class); when(statement.executeQuery()).thenReturn(rows);
		when(rows.next()).thenReturn(true); when(rows.getInt(1)).thenReturn(2, 50);
		assertThrows(SQLException.class, () -> repository.insert(record)); verify(statement, never()).executeUpdate(); verify(connection).rollback();
	}
	@Test
	void recoverySchemaPermitsSavedTeamCreationAndFutureSchemaStillFailsClosed() throws Exception {
		ResultSet rows = mock(ResultSet.class); when(statement.executeQuery()).thenReturn(rows);
		when(rows.next()).thenReturn(true); when(rows.getInt(1)).thenReturn(5, 0);
		when(statement.executeUpdate()).thenReturn(1);
		repository.insert(record); verify(connection).commit();
		setup(); rows = mock(ResultSet.class); when(statement.executeQuery()).thenReturn(rows);
		when(rows.next()).thenReturn(true); when(rows.getInt(1)).thenReturn(6);
		assertThrows(SQLException.class, () -> repository.insert(record)); verify(statement, never()).executeUpdate();
	}
	@Test
	void namedAccountWritesRequireMigratedSchema() throws Exception {
		repository = new JdbcSavedTeamRepository(() -> connection, true);
		ResultSet rows = mock(ResultSet.class); when(statement.executeQuery()).thenReturn(rows);
		when(rows.next()).thenReturn(true); when(rows.getInt(1)).thenReturn(6);
		assertThrows(SQLException.class, () -> repository.insert(record));
		verify(statement, never()).executeUpdate();
	}
	@Test
	void accountCreatesAndUpdatesSupportNamedTeamSkillPreferenceAndJournalSchemas() throws Exception {
		for (int version = 7; version <= LocalSchema.CURRENT_VERSION; version++) {
			for (boolean insert : new boolean[] { true, false }) {
				setup(); repository = new JdbcSavedTeamRepository(() -> connection, true);
				ResultSet rows = mock(ResultSet.class); when(statement.executeQuery()).thenReturn(rows);
				when(rows.next()).thenReturn(true); when(rows.getInt(1)).thenReturn(version, 0);
				when(statement.executeUpdate()).thenReturn(1);
				if (insert) repository.insert(record); else assertTrue(repository.replace(record, 1));
				verify(connection).commit(); verify(connection, never()).rollback();
			}
		}
	}
	@Test
	void accountWritesRejectFutureSchemaAndLegacyWritesRejectAccountSchema() throws Exception {
		for (boolean accounts : new boolean[] { true, false }) {
			setup(); repository = new JdbcSavedTeamRepository(() -> connection, accounts);
			ResultSet rows = mock(ResultSet.class); when(statement.executeQuery()).thenReturn(rows);
			when(rows.next()).thenReturn(true); when(rows.getInt(1)).thenReturn(accounts ? LocalSchema.CURRENT_VERSION + 1 : LocalSchema.CURRENT_VERSION);
			assertThrows(SQLException.class, () -> repository.insert(record));
			verify(statement, never()).executeUpdate(); verify(connection).rollback();
		}
	}
	@Test
	void deleteBindsOwnerAndExpectedVersionBeforeCommit() throws Exception {
		ResultSet rows = mock(ResultSet.class); when(statement.executeQuery()).thenReturn(rows);
		when(rows.next()).thenReturn(true); when(rows.getString(1)).thenReturn(record.teamId);
		when(rows.getString(2)).thenReturn(record.owner); when(rows.getInt(3)).thenReturn(record.documentVersion);
		when(rows.getString(4)).thenReturn(record.catalogVersion); when(rows.getString(5)).thenReturn(record.json);
		when(statement.executeUpdate()).thenReturn(1);
		assertTrue(repository.delete(record.owner, record.teamId, 1));
		verify(statement, atLeastOnce()).setString(1, record.owner); verify(statement, atLeastOnce()).setString(2, record.teamId);
		verify(statement).setInt(3, 1); verify(connection).commit();
	}
	@Test
	void accountCreatesAndRenamesRejectDuplicateNamesWhileHoldingTheSharedWriteLock() throws Exception {
		for (boolean insert : new boolean[] { true, false }) {
			setup(); repository = new JdbcSavedTeamRepository(() -> connection, true);
			PreparedStatement lock = mock(PreparedStatement.class), names = mock(PreparedStatement.class);
			ResultSet schema = mock(ResultSet.class), rows = mock(ResultSet.class);
			when(connection.prepareStatement("SELECT version FROM ffb_local_schema FOR UPDATE")).thenReturn(lock);
			when(connection.prepareStatement("SELECT team_id, document_json FROM ffb_v2_saved_teams WHERE owner_subject=? FOR UPDATE")).thenReturn(names);
			when(lock.executeQuery()).thenReturn(schema); when(schema.next()).thenReturn(true); when(schema.getInt(1)).thenReturn(7);
			when(names.executeQuery()).thenReturn(rows); when(rows.next()).thenReturn(true, false);
			when(rows.getString(1)).thenReturn("different-team");
			when(rows.getString(2)).thenReturn("{\"draft\":{\"teamName\":\"The Moles\"}}");
			SavedTeamRepository.Record named = new SavedTeamRepository.Record("team", "account", 2, "catalog", "{\"draft\":{\"teamName\":\"THE MOLES\"}}");
			assertThrows(SavedTeamRepository.NameTaken.class, () -> { if (insert) repository.insert(named); else repository.replace(named, 1); });
			org.mockito.InOrder order = inOrder(lock, names, connection);
			order.verify(lock).executeQuery(); order.verify(names).executeQuery(); order.verify(connection).rollback();
			verify(names).setString(1, "account"); verify(statement, never()).executeUpdate(); verify(connection, never()).commit();
		}
	}
	@Test
	void normalizedNamesPreserveAccentsAndIgnoreCaseAndSurroundingWhitespace() {
		SavedTeamNames names = new SavedTeamNames();
		assertEquals(names.key("Caf\u00e9"), names.key(" CAFE\u0301 "));
		assertEquals("", names.documentKey("unavailable historical row"));
		assertEquals("", names.documentKey("{\"draft\":{}}"));
	}
}
