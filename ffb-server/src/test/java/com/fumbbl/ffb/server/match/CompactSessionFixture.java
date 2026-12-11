package com.fumbbl.ffb.server.match;

import com.fumbbl.ffb.server.FantasyFootballServer;

import com.eclipsesource.json.JsonObject;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

/** Commits format-4 candidates between decisions in isolated native rules tests. */
public final class CompactSessionFixture extends SetupSession {
	private final CompactCoachTranscript projection;
	private final Map<Integer, JsonObject> records = new HashMap<>();

	public CompactSessionFixture(FantasyFootballServer server, MatchDocument document, long engineId,
		boolean defaultSetup, boolean saveResume) {
		super(server, document, engineId, defaultSetup, saveResume);
		projection = new CompactCoachTranscript(document);
		commitPending();
	}

	public CompactSessionFixture(FantasyFootballServer server, MatchDocument document, String snapshot) {
		super(server, document, checkedSnapshot(snapshot));
		projection = new CompactCoachTranscript(document);
	}

	private static JsonObject checkedSnapshot(String snapshot) {
		JsonObject payload = JsonObject.readFrom(snapshot);
		if (!supportsCompactSnapshot(payload)) throw new IllegalArgumentException("Unsupported compact snapshot");
		return payload;
	}

	public static String snapshot(SetupSession session) {
		var capture = session.compactCapture();
		var prior = session.compactHistory();
		String digest = prior == null ? CompactRecordDigest.SEED : prior.digest();
		if (capture != null) digest = new CompactRecordDigest().advance(digest, capture.record().getBytes(StandardCharsets.UTF_8));
		var boundary = new CompactMatchWrite.History(session.revision() + 1, prior == null ? 0 : prior.chatCount(), digest);
		String[] snapshot = new String[1];
		session.writeCompactSnapshot(boundary, candidate -> {
			snapshot[0] = candidate.snapshot();
			if (session instanceof CompactSessionFixture fixture && candidate.capture() != null) {
				var record = JsonObject.readFrom(candidate.capture().record());
				var view = JsonObject.readFrom(candidate.snapshot()).get("recordedView").asObject();
				fixture.records.put(session.revision(), fixture.projection.record(record, fixture.projection.board(view)));
			}
			return CompactMatchWrite.Result.DURABLE;
		}, () -> { throw new IllegalStateException("Could not commit native test decision"); });
		return snapshot[0];
	}

	public static JsonObject transcriptPage(SetupSession session, int from, int limit) {
		CompactSessionFixture fixture = (CompactSessionFixture) session;
		fixture.commitPending();
		var page = new PublicTranscriptPage(from, session.revision() + 1, limit);
		for (int revision = from; revision <= session.revision() && revision < from + limit; revision++) {
			var record = fixture.records.get(revision);
			if (record == null) throw new IllegalStateException("Fixture has no stored record at revision " + revision);
			if (!page.add(record, new Utf8Size().bytes(record.toString()))) break;
		}
		return page.json();
	}

	public static CompactSessionFixture restart(FantasyFootballServer server, MatchDocument document, SetupSession session) {
		var restored = new CompactSessionFixture(server, document, snapshot(session));
		restored.records.putAll(((CompactSessionFixture) session).records);
		return restored;
	}

	private void commitPending() {
		if (compactCapture() != null) snapshot(this);
	}

	@Override JsonObject apply(String role, JsonObject request, long time) {
		commitPending();
		return super.apply(role, request, time);
	}

	@Override public JsonObject saveResume(String role, JsonObject request, long time) {
		commitPending();
		return super.saveResume(role, request, time);
	}

	@Override public boolean expireReactiveDecision(long time) {
		commitPending();
		return super.expireReactiveDecision(time);
	}
}
