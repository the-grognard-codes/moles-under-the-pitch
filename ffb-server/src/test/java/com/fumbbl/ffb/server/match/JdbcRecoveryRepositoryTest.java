package com.fumbbl.ffb.server.match;

import com.fumbbl.ffb.server.local.CaptureRequestProbe;
import com.fumbbl.ffb.server.local.LocalSchema;

import com.eclipsesource.json.JsonObject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class JdbcRecoveryRepositoryTest {
	@Test void oversizedCheckpointIsRefusedBeforeDecodeOnBothRepositoryLoadPaths() throws Exception {
		String oversized = new JsonObject().add("$codec", "ffb-match-gzip-json").add("version", 1)
			.add("decodedBytes", 65 * 1024 * 1024).add("payload", "invalid-base64!").toString();
		for (boolean journal : new boolean[] {false, true}) {
			BoundedJsonStorageCodec codec = org.mockito.Mockito.spy(new BoundedJsonStorageCodec(
				BoundedJsonStorageCodec.RECOVERY_ENCODED_LIMIT, BoundedJsonStorageCodec.RECOVERY_DECODED_LIMIT));
			JdbcRecoveryRepository bounded = new JdbcRecoveryRepository(() -> connection, 1024, codec, journal);
			ResultSet checkpoint = mock(ResultSet.class), entries = mock(ResultSet.class);
			when(checkpoint.next()).thenReturn(true, false);
			when(checkpoint.getLong(1)).thenReturn(1L);
			when(checkpoint.getLong(2)).thenReturn(1L);
			when(checkpoint.getString(1)).thenReturn("match");
			when(checkpoint.getString(3)).thenReturn(oversized);
			when(statement.executeQuery()).thenReturn(checkpoint, entries);
			assertEquals("MATCH_SIZE_LIMIT", assertThrows(MatchService.Failure.class, () -> bounded.find("match")).code);
			verify(codec, never()).decode(anyString());
		}
	}
	@Test void nativeRestoreAdmissionRunsBeforeDecodingEitherStorageFormat() throws Exception {
		MatchMemoryBudget budget = new MatchMemoryBudget(768L * 1024 * 1024);
		long declaredBytes = 5 * 1024 * 1024;
		String stored = new JsonObject().add("$codec", "ffb-match-gzip-json").add("version", 1)
			.add("decodedBytes", declaredBytes).add("payload", "invalid-base64!").toString();
		for (boolean journal : new boolean[] {false, true}) {
			BoundedJsonStorageCodec codec = org.mockito.Mockito.spy(new BoundedJsonStorageCodec(
				BoundedJsonStorageCodec.RECOVERY_ENCODED_LIMIT, BoundedJsonStorageCodec.RECOVERY_DECODED_LIMIT));
			JdbcRecoveryRepository repository = new JdbcRecoveryRepository(() -> connection, 1024, codec, journal, budget);
			ResultSet row = mock(ResultSet.class), journalRows = mock(ResultSet.class);
			when(row.next()).thenReturn(true, false);
			when(row.getLong(1)).thenReturn(1L);
			when(row.getLong(2)).thenReturn(1L);
			when(row.getString(3)).thenReturn(stored);
			when(statement.executeQuery()).thenReturn(row, journalRows);

			MatchService.Failure failure = assertThrows(MatchService.Failure.class, () ->
				repository.findForRestore("match", bytes -> {
					assertEquals(declaredBytes, bytes);
					throw new MatchService.Failure("ACTIVATION_LIMIT");
				}));
			assertEquals("ACTIVATION_LIMIT", failure.code);
			verify(codec, never()).decode(anyString());
		}
	}

	@Test void legacyComputerBackfillRefusesOversizedCheckpointsAndJournalHeadsBeforeDecode() throws Exception {
		MatchMemoryBudget budget = new MatchMemoryBudget(64L * 1024 * 1024);
		JdbcRecoveryRepository bounded = new JdbcRecoveryRepository(() -> connection, true, true, budget,
			new MatchSafetyJournal(MatchSafetyJournal.Tracking.DISABLED));
		String oversized = new JsonObject().add("$codec", "ffb-match-gzip-json").add("version", 1)
			.add("decodedBytes", budget.decodedLimit() + 1).add("payload", "invalid-base64!").toString();
		ResultSet rows = mock(ResultSet.class);
		when(statement.executeQuery()).thenReturn(rows);
		when(rows.next()).thenReturn(true);
		when(rows.getLong(1)).thenReturn(1L, 2L);
		when(rows.getLong(2)).thenReturn(1L);
		when(rows.getString(3)).thenReturn(oversized);

		for (int generation : new int[] {1, 2}) {
			assertEquals("MATCH_SIZE_LIMIT",
				assertThrows(MatchService.Failure.class, () -> bounded.readLegacyComputerWork("match")).code,
				"generation " + generation);
		}
	}

	@Test void legacyComputerBackfillSkipsQuarantinedMatchesBeforeReadingStorage() throws Exception {
		MatchSafetyJournal safety = mock(MatchSafetyJournal.class);
		doThrow(new MatchService.Failure("MATCH_QUARANTINED")).when(safety).requireAutomaticAvailable("match");
		JdbcRecoveryRepository bounded = new JdbcRecoveryRepository(() -> connection, true, true, new MatchMemoryBudget(), safety);

		assertEquals("MATCH_QUARANTINED",
			assertThrows(MatchService.Failure.class, () -> bounded.readLegacyComputerWork("match")).code);
		verify(connection, never()).prepareStatement(anyString());
		verify(statement, never()).executeQuery();
	}

	@Test void refusedCommitRemainsDefiniteBeforeAnyCommitIo() throws Exception {
		when(statement.executeUpdate()).thenReturn(1);
		doThrow(new com.fumbbl.ffb.server.db.JdbcConnections.CommitNotStarted()).when(connection).commit();
		assertThrows(com.fumbbl.ffb.server.db.JdbcConnections.CommitNotStarted.class, () -> repository.save(record(8), 7));
	}
	@Test void detailedWritesExposeConnectionCompressionStatementCommitAndByteCounts() throws Exception {
		when(statement.executeUpdate()).thenReturn(1);
		String payload = "{\"padding\":\"" + "a".repeat(8000) + "\"}";
		JsonObject trace = new CaptureRequestProbe().details(new JsonObject().add("type", "setup").add("operation", "movement").add("requestId", "measurement"), () -> {
			try { assertTrue(repository.save(new RecoveryRepository.Record("match", 2, payload), 1)); }
			catch (SQLException failure) { throw new AssertionError(failure); }
			return new JsonObject();
		});
		JsonObject totals = trace.get("totals").asObject();
		for (String phase : new String[] { "DB_CONNECT", "DB_WRITE", "DB_COMMIT", "STORAGE_ENCODE", "STORAGE_COMPRESSION" }) assertTrue(totals.get(phase).isObject(), phase);
		assertEquals(1, totals.get("DB_COMMIT").asObject().getInt("count", -1));
		JsonObject values = trace.get("values").asObject();
		assertTrue(values.getLong("storageInputBytes", 0) > values.getLong("storageOutputBytes", Long.MAX_VALUE));
		assertFalse(trace.toString().contains("padding"));
	}
	private Connection connection;
	private PreparedStatement statement;
	private JdbcRecoveryRepository repository;
	private ResultSet retained;
	private ResultSet schema;
	private RecoveryRepository.Record record(long generation) { return new RecoveryRepository.Record("match", generation, "staged recovery artifact"); }

	@BeforeEach
	void setup() throws Exception {
		connection = mock(Connection.class); statement = mock(PreparedStatement.class);
		when(connection.prepareStatement(anyString())).thenReturn(statement);
		PreparedStatement lock = mock(PreparedStatement.class), count = mock(PreparedStatement.class);
		schema = mock(ResultSet.class); retained = mock(ResultSet.class);
		when(connection.prepareStatement("SELECT version FROM ffb_local_schema FOR UPDATE")).thenReturn(lock);
		when(lock.executeQuery()).thenReturn(schema); when(schema.next()).thenReturn(true); when(schema.getInt(1)).thenReturn(6);
		when(connection.prepareStatement("SELECT COUNT(*),COUNT(CASE WHEN matchid=? THEN 1 END) FROM ffb_match_recovery")).thenReturn(count);
		when(count.executeQuery()).thenReturn(retained); when(retained.next()).thenReturn(true);
		repository = new JdbcRecoveryRepository(() -> connection);
	}

	@Test void generationLookupDoesNotFetchDecodeOrRewriteTheArtifact() throws Exception {
		BoundedJsonStorageCodec codec = mock(BoundedJsonStorageCodec.class);
		JdbcRecoveryRepository metadataRepository = new JdbcRecoveryRepository(() -> connection, 1024, codec);
		ResultSet rows = mock(ResultSet.class);
		when(statement.executeQuery()).thenReturn(rows);
		when(rows.next()).thenReturn(true, false);
		when(rows.getLong(1)).thenReturn(42L);
		assertEquals(Long.valueOf(42L), metadataRepository.generation("match"));
		assertEquals(null, metadataRepository.generation("missing"));
		verify(connection, org.mockito.Mockito.times(2)).prepareStatement("SELECT generation FROM ffb_match_recovery WHERE matchid=?");
		verify(statement).setString(1, "match");
		verifyNoInteractions(codec);
		verify(rows, never()).getString(org.mockito.ArgumentMatchers.anyInt());
		verify(statement, never()).executeUpdate();
	}

	@Test void generationLookupPropagatesTransientSqlFailure() throws Exception {
		when(statement.executeQuery()).thenThrow(new SQLException("temporary"));
		assertThrows(SQLException.class, () -> repository.generation("match"));
		verify(connection).close();
	}

	@Test void fullRetentionRejectsNewRecordsWithoutWritingOrCommitting() throws Exception {
		when(retained.getLong(1)).thenReturn(1024L);
		assertThrows(RecoveryRepository.RetentionLimit.class, () -> repository.save(record(1), 0));
		verify(statement, never()).executeUpdate(); verify(connection, never()).commit(); verify(connection).rollback();
	}

	@Test void fullRetentionStillAllowsExistingCheckpointUpdatesAndDuplicateCas() throws Exception {
		when(retained.getLong(1)).thenReturn(1024L); when(retained.getLong(2)).thenReturn(1L);
		when(statement.executeUpdate()).thenThrow(new SQLException("duplicate", "23000", 1062)).thenReturn(1);
		assertFalse(repository.save(record(1), 0));
		assertTrue(repository.save(record(2), 1));
		verify(connection).commit();
	}

	@Test
	void initialSaveInsertsGenerationOneAndCommits() throws Exception {
		when(statement.executeUpdate()).thenReturn(1);
		assertTrue(repository.save(record(1), 0));
		verify(statement).setLong(2, 1); verify(connection).commit(); verify(connection, never()).rollback();
	}

	@Test void initialCheckpointsSupportEveryPublishedRecoverySchema() throws Exception {
		for (int version = 5; version <= LocalSchema.CURRENT_VERSION; version++) {
			setup(); when(schema.getInt(1)).thenReturn(version);
			when(statement.executeUpdate()).thenReturn(1);
			assertTrue(repository.save(record(1), 0));
			verify(connection).commit(); verify(connection, never()).rollback();
		}
	}

	@Test void initialCheckpointsRejectUnsupportedSchemasBeforeWriting() throws Exception {
		for (int version : new int[] { 4, LocalSchema.CURRENT_VERSION + 1 }) {
			setup(); when(schema.getInt(1)).thenReturn(version);
			assertThrows(SQLException.class, () -> repository.save(record(1), 0));
			verify(statement, never()).executeUpdate(); verify(connection, never()).commit(); verify(connection).rollback();
		}
	}

	@Test
	void compareAndSwapAdvancesTheExpectedGeneration() throws Exception {
		when(statement.executeUpdate()).thenReturn(1);
		assertTrue(repository.save(record(8), 7));
		verify(statement).setLong(1, 8); verify(statement).setString(3, "match"); verify(statement).setLong(4, 7);
		verify(connection).commit();
	}

	@Test
	void duplicateOrStaleSaveRollsBackWithoutCommit() throws Exception {
		when(statement.executeUpdate()).thenReturn(0);
		assertFalse(repository.save(record(1), 0));
		verify(connection).rollback(); verify(connection, never()).commit();
	}

	@Test
	void commitAcknowledgementFailureIsOutcomeUnknown() throws Exception {
		when(statement.executeUpdate()).thenReturn(1);
		doThrow(new SQLException("lost acknowledgement")).when(connection).commit();
		RecoveryRepository.Record record = record(8);
		RecoveryRepository.OutcomeUnknown failure = assertThrows(RecoveryRepository.OutcomeUnknown.class, () -> repository.save(record, 7));
		org.junit.jupiter.api.Assertions.assertSame(record, failure.attempted);
		verify(connection).rollback(); verify(connection).close();
	}

	@Test
	void closeFailureAfterCommitIsOutcomeUnknown() throws Exception {
		when(statement.executeUpdate()).thenReturn(1);
		doThrow(new SQLException("close failure")).when(connection).close();
		assertThrows(RecoveryRepository.OutcomeUnknown.class, () -> repository.save(record(8), 7));
		verify(connection).commit();
	}

	@Test
	void overflowingGenerationIsRejected() {
		assertThrows(SQLException.class, () -> repository.save(record(1), Long.MAX_VALUE));
	}

	@Test
	void duplicateInsertConflictRollsBackAndReturnsFalse() throws Exception {
		when(statement.executeUpdate()).thenThrow(new SQLException("duplicate", "23000", 1062));
		assertFalse(repository.save(record(1), 0));
		verify(connection).rollback(); verify(connection, never()).commit();
	}

	@Test
	void mismatchedRecordGenerationIsRejectedBeforeWriting() throws Exception {
		assertThrows(SQLException.class, () -> repository.save(record(2), 0));
		verify(connection, never()).setAutoCommit(false);
	}

	@Test void compressesLargeCheckpointAndFindReturnsOriginalArtifactJson() throws Exception {
		String json = "{\"checkpoint\":\"" + repeat("native-recovery-state-", 500_000) + "\"}";
		RecoveryRepository.Record large = new RecoveryRepository.Record("match", 8, json);
		when(statement.executeUpdate()).thenReturn(1);
		assertTrue(repository.save(large, 7));
		org.mockito.ArgumentCaptor<String> stored = org.mockito.ArgumentCaptor.forClass(String.class);
		verify(statement).setString(eq(2), stored.capture());
		org.junit.jupiter.api.Assertions.assertNotEquals(json, stored.getValue());

		ResultSet rows = mock(ResultSet.class); PreparedStatement query = mock(PreparedStatement.class);
		when(connection.prepareStatement("SELECT matchid,generation,artifact_json FROM ffb_match_recovery WHERE matchid=?")).thenReturn(query);
		when(query.executeQuery()).thenReturn(rows); when(rows.next()).thenReturn(true);
		when(rows.getString(1)).thenReturn("match"); when(rows.getLong(2)).thenReturn(8L); when(rows.getString(3)).thenReturn(stored.getValue());
		assertEquals(json, repository.find("match").json);
	}

	private String repeat(String value, int count) {
		StringBuilder result = new StringBuilder(value.length() * count);
		for (int index = 0; index < count; index++) result.append(value);
		return result.toString();
	}
}
