package com.fumbbl.ffb.server.match;

import com.fumbbl.ffb.server.local.EnvelopeTransportProbe;
import com.fumbbl.ffb.server.match.OperatingEnvelopeTest.Client;

import com.eclipsesource.json.JsonArray;
import com.eclipsesource.json.JsonObject;
import com.eclipsesource.json.JsonValue;

import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Ticket 19a. All coach and spectator commands enter the single worker over real V2 sockets. */
final class StorageAcceptanceWorkload {
	private final OperatingEnvelopeTest wire;
	private final EnvelopeTransportProbe probe;
	private int repairedDeliveries;

	StorageAcceptanceWorkload(OperatingEnvelopeTest wire, EnvelopeTransportProbe probe) {
		this.wire = wire;
		this.probe = probe;
	}

	void run(SetupApplication application, List<String> ids, JsonObject report, Connection db, Path output,
		AtomicInteger spectatorProviderReads) throws Exception {
		report.add("databaseVersion", db.getMetaData().getDatabaseProductVersion())
			.add("javaVersion", Runtime.version().toString()).add("maxHeapBytes", Runtime.getRuntime().maxMemory())
			.add("availableProcessors", Runtime.getRuntime().availableProcessors());
		Client home = wire.connect("home", true), away = wire.connect("away", true);
		String id = ids.get(31);
		for (String candidate : ids.subList(0, 32)) wire.accepted(home, wire.setup(candidate, "load"));
		report.add("before", probe.control(application::lifecycleMetrics));
		assertEquals(32, report.get("before").asObject().getInt("residentSessions", -1));
		var overflow = home.send(wire.setup(ids.get(32), "load")).get(10, TimeUnit.SECONDS);
		report.add("overflowCode", overflow.getString("code", ""));
		wire.accepted(away, wire.setup(id, "load"));
		var spectators = List.of(wire.connect("spectator"), wire.connect("viewer2"), wire.connect("viewer3"));
		int negotiated = 0;
		for (Client spectator : spectators)
			if (wire.accepted(spectator, wire.request("watch").add("matchId", id).add("spectatorChanges", true))
				.getBoolean("spectatorChanges", false)) negotiated++;
		report.add("spectatorChanges", negotiated);
		int providerBefore = spectatorProviderReads.get();
		// A separate socket keeps its enrollment in the other game.
		Client other = wire.connect("viewer4");
		JsonArray snapshots = new JsonArray();
		report.add("snapshots", snapshots);
		var tails = new JsonArray();
		report.add("tails", tails);
		// Even the ASCII payload alone exceeds the D29 limit before envelope or keyframe overhead.
		report.add("retainsOversizedRecord", SetupSession.retainForCoachDelivery("a".repeat(64 * 1024 + 1)));
		var boundary = new StorageGateBoundary(db);
		JsonObject lastDecision = null;
		JsonObject homeBaseline = null, awayBaseline = null;
		int revision = 0;
		Deque<Integer> deliveredBytes = new ArrayDeque<>();
		try (var size = db.prepareStatement("SELECT OCTET_LENGTH(snapshot) FROM compact_state WHERE match_id=?")) {
			size.setString(1, id);
			for (;;) {
				var view = wire.accepted(home, wire.setup(id, "load")).get("state").asObject();
				if ("FULL_TIME".equals(view.getString("phase", ""))) break;
				String role = view.getString("actor", "");
				Client actor = role.equals("home") ? home : away;
				if (actor == away) view = wire.accepted(away, wire.setup(id, "load")).get("state").asObject();
				String stage = view.getInt("half", 0) < 2 ? "early" : "late";
				if (revision % 32 == 0) {
					try (var rows = size.executeQuery()) {
						assertTrue(rows.next());
						snapshots.add(new JsonObject().add("stage", stage).add("bytes", rows.getLong(1)));
					}
					deliveredBytes.clear();
					// Evict only volatile state, then time the next authorized socket load through native installation.
					probe.control(() -> { application.releaseEngine(id); return null; });
					view = wire.accepted(actor, wire.setup(id, "load").set("requestId", stage + "-restore-" + revision))
						.get("state").asObject();
					assertEquals(revision, view.getInt("revision", -1));
				}
				if (revision >= 100 && revision % 32 == 4) {
					int sampleRevision = revision;
					tails.add(probe.control(() -> residentTail(application, id, sampleRevision, deliveredBytes)));
					var repair = wire.accepted(home, wire.setup(id, "load").set("requestId", stage + "-snapshot-" + revision));
					assertEquals(revision, repair.get("state").asObject().getInt("revision", -1));
					var baseline = wire.accepted(home, wire.request("matchTranscript").set("requestId", stage + "-baseline-" + revision)
						.add("matchId", id).add("from", revision).add("limit", 1)).get("page").asObject();
					assertEquals(revision, baseline.get("records").asArray().get(0).asObject().getInt("revision", -1));
					var page = wire.accepted(home, wire.request("matchTranscript").set("requestId", stage + "-repair-" + revision)
						.add("matchId", id).add("from", revision - 72).add("limit", 8)).get("page").asObject();
					verifyCrossing(page, revision - 72);
					page = wire.accepted(away, wire.request("matchTranscript").set("requestId", stage + "-log-" + revision)
						.add("matchId", id).add("from", revision - 8).add("limit", 8)).get("page").asObject();
					verifyCrossing(page, revision - 8);
				}
				if ("late".equals(stage) && (view.getInt("homeTurn", 0) >= 7 || view.getInt("awayTurn", 0) >= 7))
					boundary.save(id);
				String moveId = stage + "-move-" + (revision + 1);
				var decision = longMatchDecision(id, view, moveId);
				CompletableFuture<JsonObject> parallel = null;
				var action = actor.send(decision);
				if (revision % 16 == 0 || view.getInt("awayTurn", 0) >= 8 || view.getInt("homeTurn", 0) >= 8)
					parallel = other.send(wire.request("watch").set("requestId", "other-" + (revision + 1)).add("matchId", ids.getFirst()));
				var reply = action.get(10, TimeUnit.SECONDS);
				assertEquals("ACCEPTED", reply.getString("code", ""), reply::toString);
				if (parallel != null) assertEquals("ACCEPTED", parallel.get(10, TimeUnit.SECONDS).getString("code", ""));
				revision++;
				if ("coachReceipt".equals(reply.getString("type", ""))) {
					assertEquals(revision, wire.accepted(actor, wire.setup(id, "load").set("requestId", repairId(moveId))).get("state").asObject().getInt("revision", -1));
				} else {
					assertEquals(revision, reply.getInt("revision", -1), reply::toString);
					verifyCoachRecord(actor, id, revision);
				}
				Client peer = actor == home ? away : home;
				received(peer, id, revision, false, moveId);
				var frame = peer.lastCoachRecord;
				if (frame != null && frame.get("record").asObject().getInt("revision", -1) == revision) {
					deliveredBytes.addLast(frame.toString().getBytes(StandardCharsets.UTF_8).length);
					if (deliveredBytes.size() > 32) deliveredBytes.removeFirst();
				} else deliveredBytes.clear();
				boolean terminal = false;
				for (Client spectator : spectators) {
					var delivered = received(spectator, id, revision, true, moveId);
					terminal |= "FULL_TIME".equals(delivered.getString("phase", ""));
				}
				report.set("fiveRecipientRevisions", revision);
				assertTrue(revision < 8192, "Match did not finish");
				if (revision == 27) {
					homeBaseline = wire.accepted(home, wire.setup(id, "load"));
					awayBaseline = wire.accepted(away, wire.setup(id, "load"));
				} else if (revision == 100) {
					captureRepair(peer, id, revision, peer == home ? homeBaseline : awayBaseline, output);
				}
				if (terminal) {
					lastDecision = new JsonObject(decision).add("seat", role);
					break;
				}
			}
		}
		var changeCounts = new JsonArray();
		for (Client spectator : spectators) changeCounts.add(spectator.spectatorChangeFrames);
		report.add("spectatorChangeFrames", changeCounts);
		report.add("longCompleted", lastDecision != null).add("after", probe.control(application::lifecycleMetrics));
		report.add("spectatorProviderReadsDuringPlay", spectatorProviderReads.get() - providerBefore);
		readFinishedMatch(home, away, id, revision, db, report, output);
		System.gc();
		report.add("retainedHeapBytes", ManagementFactory.getMemoryMXBean().getHeapMemoryUsage().getUsed());
		assertTrue(lastDecision != null, "Missing the original full-time decision");
		String role = lastDecision.getString("seat", "");
		lastDecision.remove("seat");
		repeatFullTime("late", boundary, application, id, lastDecision, role.equals("home") ? home : away,
			role.equals("home") ? away : home, spectators, other, ids.getFirst());
		String shortId = ids.get(1);
		boundary.save(shortId);
		wire.accepted(home, wire.setup(shortId, "load"));
		wire.accepted(away, wire.setup(shortId, "load"));
		for (Client spectator : spectators)
			wire.accepted(spectator, wire.request("watch").add("matchId", shortId).add("spectatorChanges", true));
		var concession = wire.setup(shortId, "concede").set("requestId", "early-terminal-0").add("expectedRevision", 0);
		var terminal = wire.accepted(home, concession);
		assertEquals(1, terminal.getInt("revision", -1));
		away.publication(shortId, 1);
		for (Client spectator : spectators) spectator.publication(shortId, 1);
		repeatFullTime("early", boundary, application, shortId, concession, home, away, spectators, other, ids.getFirst());
		verifyDurableLimits(db, shortId, home);
		report.add("durableLimitsVerified", true).add("repairedDeliveries", repairedDeliveries).add("completed", true);
	}

	/** After all timings, pad valid JSON with whitespace in the disposable two-record concession.
	 * This exercises the stored-byte fences without changing the decoded record or its identity. */
	private void verifyDurableLimits(Connection db, String id, Client coach) throws Exception {
		try (var pad = db.prepareStatement("UPDATE compact_record SET record_json=RPAD(record_json, ?, ' ') WHERE match_id=? AND revision=1")) {
			pad.setString(2, id);
			pad.setInt(1, 512 * 1024 + 1);
			assertEquals(1, pad.executeUpdate());
			for (int from = 0; from <= 1; from++) {
				var request = wire.request("matchRecordPage").add("matchId", id).add("from", from).add("limit", 8);
				var page = wire.accepted(coach, request).get("page").asObject();
				assertEquals(1, page.get("records").asArray().size());
				assertEquals(from + 1, page.getInt("next", -1));
			}
			pad.setInt(1, 8 * 1024 * 1024 + 1);
			assertEquals(1, pad.executeUpdate());
			var read = wire.request("matchRecordPage").add("matchId", id).add("from", 1).add("limit", 1);
			assertEquals("RECOVERY_CORRUPT", coach.send(read).get(10, TimeUnit.SECONDS).getString("code", ""));
		}
		try (var pad = db.prepareStatement("UPDATE compact_record SET keyframe=RPAD(keyframe, ?, ' ') WHERE match_id=? AND revision=0")) {
			pad.setInt(1, 8 * 1024 * 1024 + 1);
			pad.setString(2, id);
			assertEquals(1, pad.executeUpdate());
			var seek = wire.request("matchRecordPage").add("matchId", id).add("target", 0).add("limit", 1);
			assertEquals("RECOVERY_CORRUPT", coach.send(seek).get(10, TimeUnit.SECONDS).getString("code", ""));
		}
	}

	private void verifyCoachRecord(Client coach, String id, int revision) {
		var frame = coach.lastCoachRecord;
		assertTrue(frame != null && id.equals(frame.getString("matchId", "")), "Missing live coach record");
		assertEquals(revision, frame.get("record").asObject().getInt("revision", -1));
	}

	private String repairId(String requestId) {
		return requestId + "-delivery-repair-" + ++repairedDeliveries;
	}

	private JsonObject received(Client client, String id, int revision, boolean spectator, String requestId) throws Exception {
		var frame = client.publication(id, revision);
		if (!frame.getBoolean("repairRequired", false)) {
			if (!spectator) verifyCoachRecord(client, id, revision);
			return frame;
		}
		var load = spectator ? wire.request("watch").add("matchId", id).add("spectatorChanges", true) : wire.setup(id, "load");
		var state = wire.accepted(client, load.set("requestId", repairId(requestId))).get("state").asObject();
		assertEquals(revision, state.getInt("revision", -1));
		return state;
	}

	private void repeatFullTime(String stage, StorageGateBoundary boundary, SetupApplication application, String id,
		JsonObject decision, Client actor, Client peer, List<Client> spectators, Client other, String otherId) throws Exception {
		int prior = decision.getInt("expectedRevision", -1);
		for (int sample = 1; sample < 100; sample++) {
			probe.control(() -> {
				boundary.rewind(id, prior);
				application.releaseEngine(id);
				return null;
			});
			for (Client coach : List.of(actor, peer)) {
				var load = wire.accepted(coach, wire.setup(id, "load"));
				assertEquals(prior, load.get("state").asObject().getInt("revision", -1));
			}
			for (Client spectator : spectators)
				wire.accepted(spectator, wire.request("watch").add("matchId", id).add("spectatorChanges", true));
			String key = stage + "-terminal-" + sample;
			var pending = actor.send(new JsonObject(decision).set("requestId", key));
			var concurrent = other.send(wire.request("watch").set("requestId", "other-" + stage + "-terminal-" + sample).add("matchId", otherId));
			var reply = pending.get(10, TimeUnit.SECONDS);
			assertEquals("ACCEPTED", reply.getString("code", ""), reply::toString);
			assertEquals(prior + 1, reply.getInt("revision", -1), reply::toString);
			assertEquals("ACCEPTED", concurrent.get(10, TimeUnit.SECONDS).getString("code", ""));
			received(peer, id, prior + 1, false, key);
			for (Client spectator : spectators)
				assertEquals("FULL_TIME", received(spectator, id, prior + 1, true, key).getString("phase", ""));
		}
	}

	/** Ask the resident publication reader for successive predecessors. Count the encoded public
	 * envelopes and charge the durable anchor even when it must be read from storage. */
	private JsonObject residentTail(SetupApplication application, String id, int revision, Deque<Integer> deliveredBytes) throws Exception {
		int records = 0;
		long bytes = 0;
		for (int from = revision; from >= revision - 32; from--) {
			var change = application.coachChange(id, from);
			if (change == null) break;
			var frame = new JsonObject().add("version", 2).add("type", "coachRecord").add("matchId", id)
				.add("requestId", JsonValue.NULL).add("code", "ACCEPTED").add("record", change.record());
			bytes += frame.toString().getBytes(StandardCharsets.UTF_8).length;
			records++;
		}
		// These samples are four moves after the last keyframe and cold restore. Even a cold
		// cache has seen each measured frame since that anchor.
		var anchor = application.seekMatchRecords(id, revision - deliveredBytes.size(), 1).get("keyframe");
		int anchorBytes = anchor.toString().getBytes(StandardCharsets.UTF_8).length;
		long charge = anchorBytes;
		int fit = 0;
		for (var it = deliveredBytes.descendingIterator(); it.hasNext();) {
			charge += it.next();
			if (charge > 64 * 1024) break;
			fit++;
		}
		return new JsonObject().add("records", records).add("bytes", bytes + anchorBytes).add("recentFramesThatFit", fit)
			.add("residents", application.lifecycleMetrics().get("residentSessions"));
	}

	/** Spend the active player's safe movement allowance before selecting the next player. */
	private JsonObject longMatchDecision(String id, JsonObject view, String key) {
		var request = BogrukEngineFixture.recordedDecision(id, view, key, false).set("version", 2);
		if (!"action".equals(request.getString("operation", "")) || !"REGULAR".equals(view.getString("turnMode", ""))
			|| !(view.get("movementForecast") instanceof JsonObject forecast)) return request;
		for (var value : forecast.get("steps").asArray()) {
			var step = value.asObject();
			if (!step.get("checks").asArray().isEmpty() || !step.get("reactions").asArray().isEmpty()
				|| step.getInt("dodge", 0) != 0 || step.getInt("rush", 0) != 0) continue;
			for (var option : view.get("actions").asArray()) {
				var action = option.asObject();
				if ("move".equals(action.getString("kind", "")) && action.get("target") instanceof JsonObject square
					&& square.get("x").equals(step.get("x")) && square.get("y").equals(step.get("y")))
					return request.set("actionId", action.get("id"));
			}
		}
		return request;
	}

	/** Leave the browser at 27, replay the missing durable interval, then apply the live record and private offer. */
	private void captureRepair(Client coach, String id, int revision, JsonObject initialLoad, Path output) throws Exception {
		var live = coach.lastCoachRecord;
		var offer = coach.lastCoachOffer;
		var pages = new JsonArray();
		for (int from = 28; from < revision; from += 8)
			pages.add(wire.accepted(coach, wire.request("matchTranscript").add("matchId", id).add("from", from).add("limit", 8)));
		var baseline = wire.accepted(coach, wire.request("matchTranscript").add("matchId", id).add("from", 27).add("limit", 1));
		var finalLoad = wire.accepted(coach, wire.setup(id, "load"));
		var finalBaseline = wire.accepted(coach, wire.request("matchTranscript").add("matchId", id).add("from", revision).add("limit", 1));
		Files.writeString(output.resolveSibling("repair.json"), new JsonObject().add("baseline", baseline).add("pages", pages)
			.add("authentication", coach.authentication).add("initialLoad", initialLoad).add("finalLoad", finalLoad)
			.add("finalBaseline", finalBaseline).add("live", live).add("offer", offer)
			.add("expected", finalLoad.get("state")).toString());
	}

	private void verifyCrossing(JsonObject page, int from) {
		var records = page.get("records").asArray();
		assertEquals(8, records.size());
		for (int i = 0; i < 8; i++) assertEquals(from + i, records.get(i).asObject().getInt("revision", -1));
		assertEquals(28, from % 32);
	}

	private void readFinishedMatch(Client home, Client away, String id, int revision, Connection db,
		JsonObject report, Path output) throws Exception {
		var resultRequest = wire.request("matchResult").add("operation", "load").add("matchId", id);
		var result = wire.accepted(home, resultRequest);
		assertEquals(result.get("result"), wire.accepted(away, resultRequest).get("result"));
		JsonObject coachPage = null;
		for (Client coach : List.of(home, away)) {
			var page = wire.accepted(coach, wire.request("matchTranscript").add("from", revision - 7).add("limit", 8)
				.add("matchId", id));
			var records = page.get("page").asObject().get("records").asArray();
			assertEquals("FULL_TIME", records.get(7).asObject().getString("kind", ""));
			if (coach == home) coachPage = page;
			else assertEquals(coachPage.get("page"), page.get("page"));
		}
		report.add("bothCoachesRead", true);
		Files.writeString(output.resolveSibling("playback.json"), new JsonObject().add("result", result.get("result"))
			.add("coachPage", coachPage).toString());
		new CompactHistoryAudit().verify(db, id);
		try (var query = db.prepareStatement("SELECT OCTET_LENGTH(snapshot), terminal, playable_until FROM compact_state WHERE match_id=?")) {
			query.setString(1, id);
			try (var rows = query.executeQuery()) {
				assertTrue(rows.next());
				report.add("terminalSnapshotBytes", rows.getLong(1))
					.add("playableSlotReleased", rows.getBoolean(2) && rows.getLong(3) == 0);
			}
		}
		int from = 0, pages = 0;
		while (from <= revision) {
			var page = wire.accepted(home, wire.request("matchRecordPage").add("matchId", id).add("from", from).add("limit", 8))
				.get("page").asObject();
			var raw = page.get("records").asArray();
			assertTrue(raw.size() > 0 && raw.size() <= 8);
			long bytes = 0;
			for (var record : raw) {
				assertEquals(from++, record.asObject().getInt("revision", -1));
				bytes += record.toString().getBytes(StandardCharsets.UTF_8).length;
			}
			assertTrue(raw.size() == 1 || bytes <= 512 * 1024);
			assertEquals(from, page.getInt("next", -1));
			pages++;
		}
		assertEquals(revision + 1, from);
		report.add("boundedPages", pages);
		try (var query = db.prepareStatement("SELECT COUNT(*), SUM(OCTET_LENGTH(actor) + OCTET_LENGTH(request_id) "
			+ "+ OCTET_LENGTH(fingerprint) + OCTET_LENGTH(code) + COALESCE(OCTET_LENGTH(errors),0)) FROM compact_receipt WHERE match_id=?")) {
			query.setString(1, id);
			try (var rows = query.executeQuery()) {
				assertTrue(rows.next());
				report.add("receiptRows", rows.getLong(1)).add("receiptPayloadBytes", rows.getLong(2));
			}
		}
		try (var sql = db.prepareStatement("SELECT COUNT(*), SUM(OCTET_LENGTH(record_json)), MAX(OCTET_LENGTH(record_json)), "
			+ "SUM(OCTET_LENGTH(keyframe)), MAX(OCTET_LENGTH(keyframe)), SUM((keyframe IS NOT NULL) <> (MOD(revision,32)=0)) "
			+ "FROM compact_record WHERE match_id=?")) {
			sql.setString(1, id);
			try (var rows = sql.executeQuery()) {
				assertTrue(rows.next());
				report.add("rows", rows.getInt(1)).add("recordBytes", rows.getLong(2)).add("maxRecord", rows.getInt(3))
					.add("keyframeBytes", rows.getLong(4)).add("maxKeyframe", rows.getInt(5)).add("cadenceErrors", rows.getInt(6));
			}
		}
	}
}
