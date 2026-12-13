package com.fumbbl.ffb.server.match;

import com.fumbbl.ffb.server.db.JdbcConnections;

import com.eclipsesource.json.JsonObject;

import java.lang.reflect.Field;
import java.sql.SQLException;
import java.util.Map;

/** Test-only commands. All session and database operations execute on the normal engine worker. */
public final class IntegratedSoakMatchControl {
	private final SetupApplication setup;
	private final JdbcConnections connections;
	private final Runnable expireDecisions;
	private final Field sessions;

	public IntegratedSoakMatchControl(SetupApplication setup, JdbcConnections connections, Runnable expireDecisions) {
		this.setup = setup;
		this.connections = connections;
		this.expireDecisions = expireDecisions;
		try {
			sessions = SetupApplication.class.getDeclaredField("sessions");
			sessions.setAccessible(true);
		} catch (ReflectiveOperationException failure) {
			throw new IllegalStateException("The test-only control could not inspect resident matches", failure);
		}
	}

	public record Command(String requestId, String matchId, int expectedRevision, String operation) {
		public static Command parse(String body) {
			JsonObject command = JsonObject.readFrom(body);
			String id = command.getString("requestId", "");
			String match = command.getString("matchId", "");
			int revision = command.getInt("expectedRevision", -1);
			String operation = command.getString("operation", "evict");
			if (command.size() != (command.get("operation") == null ? 3 : 4)
				|| !id.matches("[A-Za-z0-9_-]{1,100}")
				|| !match.matches("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}")
				|| revision < 0 || !("evict".equals(operation) || ("expire".equals(operation) && revision == 0)))
				throw new IllegalArgumentException("Invalid soak control command");
			return new Command(id, match, revision, operation);
		}
	}

	private record Durable(int version, int revision, boolean terminal, long playableUntil, long snapshotBytes) { }

	public JsonObject ready() throws SQLException {
		try (var db = connections.open(); var sql = db.createStatement();
			var rows = sql.executeQuery("SELECT version FROM ffb_local_schema")) {
			if (!rows.next() || rows.getInt(1) != 14 || rows.next()) throw new IllegalStateException("Expected schema marker 14");
			return new JsonObject().add("schemaMarker", 14).add("databaseVersion", db.getMetaData().getDatabaseProductVersion())
				.add("javaVersion", Runtime.version().toString()).add("maxHeapBytes", Runtime.getRuntime().maxMemory());
		}
	}

	public JsonObject handle(Command command) throws SQLException, IllegalAccessException {
		String id = command.matchId();
		var evidence = new JsonObject().add("requestId", command.requestId()).add("expectedRevision", command.expectedRevision())
			.add("evicted", false);
		Durable durable = durable(id);
		if (durable == null || durable.version() != 4 || durable.terminal() || durable.playableUntil() <= System.currentTimeMillis())
			return evidence.add("code", "NOT_ACTIVE_FORMAT4");
		evidence.add("durableRevision", durable.revision()).add("snapshotBytes", durable.snapshotBytes());
		SetupSession resident = resident(id);
		if (durable.revision() != command.expectedRevision() || (resident != null && resident.revision() != durable.revision()))
			return evidence.add("code", "STALE_REVISION");
		if (resident == null) return evidence.add("code", "NOT_RESIDENT");
		if (resident.isFailed() || resident.isComplete() || resident.isAbandoned())
			return evidence.add("code", "NOT_ACTIVE_FORMAT4");
		evidence.add("half", resident.browseSummary().getInt("half", 0));
		if (resident.hasPendingReactiveDecision()) return evidence.add("code", "REACTION_PENDING");

		if ("expire".equals(command.operation())) {
			if (resident.isComputerMatch() && resident.humanDecisionSince() < 0)
				return evidence.add("code", "NO_HUMAN_DECISION_CLOCK");
			// Use only the disposable revision-zero match. The real maintenance path commits and publishes its expiry.
			boolean abandoned = expireProbe(id, resident);
			return evidence.add("abandoned", abandoned).add("code", abandoned ? "ACCEPTED" : "EXPIRY_UNCONFIRMED");
		}

		var tail = setup.residentCatchupTailMetrics(id);
		setup.release(id);
		boolean evicted = resident(id) == null;
		return evidence.add("tailRecords", tail.getInt("records", -1)).add("tailBytes", tail.getLong("bytes", -1))
			.set("evicted", evicted).add("code", evicted ? "ACCEPTED" : "EVICTION_UNCONFIRMED");
	}

	boolean expireProbe(String id, SetupSession resident) throws SQLException {
		boolean confirmed = false;
		try {
			resident.startSaveResumeRetention(0);
			expireDecisions.run();
			if (!resident.isAbandoned()) return false;
			Durable after = durable(id);
			confirmed = after != null && after.playableUntil() == 0;
			return confirmed;
		} finally {
			// Re-read the durable state on the next load, even if a write's outcome is unknown.
			if (!confirmed) setup.release(id);
		}
	}

	private SetupSession resident(String id) throws IllegalAccessException {
		return (SetupSession) ((Map<?, ?>) sessions.get(setup)).get(id);
	}

	private Durable durable(String id) throws SQLException {
		try (var db = connections.open(); var sql = db.prepareStatement(
			"SELECT storage_version, revision, terminal, playable_until, OCTET_LENGTH(snapshot) FROM compact_state WHERE match_id=?")) {
			sql.setString(1, id);
			try (var rows = sql.executeQuery()) {
				return rows.next() ? new Durable(rows.getInt(1), rows.getInt(2), rows.getBoolean(3), rows.getLong(4), rows.getLong(5)) : null;
			}
		}
	}
}
