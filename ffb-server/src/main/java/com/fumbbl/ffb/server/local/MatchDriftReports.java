package com.fumbbl.ffb.server.local;

import com.fumbbl.ffb.server.match.AuthenticatedPrincipal;
import com.fumbbl.ffb.server.match.CoachChange;
import com.fumbbl.ffb.server.match.V2MatchAccess;

import com.eclipsesource.json.JsonObject;

import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.regex.Pattern;

/** Worker-owned admission for a single local warning about a delivered keyframe. */
final class MatchDriftReports {
	private static final Logger LOG = Logger.getLogger(MatchDriftReports.class.getName());
	private static final Pattern MATCH_ID = Pattern.compile("[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}");
	private static final Pattern BUILD = Pattern.compile("(?:[0-9a-f]{40}|development)");
	private static final int MAX_PATHS = 16;
	private static final Set<String> PATHS = CoachChange.driftPaths();
	private static final long WINDOW = TimeUnit.MINUTES.toNanos(1);
	private static final int MAX_REPORTS_PER_WINDOW = 16;

	private final Map<BrowserConnection, Connection> enabled = new LinkedHashMap<>();
	private final LongSupplier nanos;
	private long windowStart;
	private int reports;

	MatchDriftReports(LongSupplier nanos) { this.nanos = nanos; this.windowStart = nanos.getAsLong(); }

	void enable(BrowserConnection connection) { enabled.put(connection, new Connection()); }
	boolean enabled(BrowserConnection connection) { return enabled.containsKey(connection); }
	void disconnect(BrowserConnection connection) { enabled.remove(connection); }

	void select(BrowserConnection connection, String matchId, boolean spectator) {
		Connection entry = enabled.get(connection);
		if (entry != null && (!matchId.equals(entry.matchId) || spectator != entry.spectator)) {
			entry.matchId = matchId;
			entry.spectator = spectator;
			entry.revision = 0;
			entry.reported = false;
		}
	}

	void published(BrowserConnection connection, String matchId, int revision) {
		Connection entry = enabled.get(connection);
		if (entry != null && matchId.equals(entry.matchId) && revision > entry.revision) {
			entry.revision = revision;
			entry.reported = false;
		}
	}

	void receive(BrowserConnection connection, AuthenticatedPrincipal principal, V2MatchAccess access, JsonObject request)
		throws SQLException {
		String matchId = request.get("matchId").asString();
		String build = request.get("clientBuild").asString();
		int revision = request.get("revision").asInt();
		var paths = request.get("paths").asArray();
		if (!MATCH_ID.matcher(matchId).matches() || !BUILD.matcher(build).matches()
			|| !CoachChange.keyframeRevision(revision) || paths.isEmpty() || paths.size() > MAX_PATHS)
			throw new IllegalArgumentException();
		var distinct = new LinkedHashSet<String>();
		for (var path : paths) {
			if (!path.isString() || !PATHS.contains(path.asString()) || !distinct.add(path.asString()))
				throw new IllegalArgumentException();
		}

		Connection entry = enabled.get(connection);
		if (entry == null || !matchId.equals(entry.matchId) || revision != entry.revision || entry.reported) return;
		entry.reported = true;
		long now = nanos.getAsLong();
		if (entry.lastReport != null && now - entry.lastReport < WINDOW) return;
		if (now - windowStart >= WINDOW) {
			windowStart = now;
			reports = 0;
		}
		if (reports >= MAX_REPORTS_PER_WINDOW) return;
		// Charge admission before authorization so repeated failing requests cannot amplify worker I/O.
		entry.lastReport = now;
		reports++;
		if (entry.spectator) access.spectatorTranscript(principal, matchId);
		else access.playerRole(principal, matchId);
		if (LOG.isLoggable(Level.WARNING))
			System.err.println("MATCH_DRIFT matchId=" + matchId + " revision=" + revision + " clientBuild=" + build
				+ " paths=" + String.join(",", distinct));
	}

	private static final class Connection {
		String matchId;
		boolean spectator;
		int revision;
		boolean reported;
		Long lastReport;
	}
}
