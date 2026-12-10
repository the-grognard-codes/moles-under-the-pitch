package com.fumbbl.ffb.server.match;

import com.fumbbl.ffb.server.FantasyFootballServer;
import com.fumbbl.ffb.server.local.BrowserMatchSocket;
import com.fumbbl.ffb.server.local.BrowserMatchTransport;
import com.fumbbl.ffb.server.local.BrowserV2Adapter;

import com.eclipsesource.json.JsonArray;
import com.eclipsesource.json.JsonObject;
import com.eclipsesource.json.JsonValue;
import org.eclipse.jetty.ee8.websocket.api.RemoteEndpoint;
import org.eclipse.jetty.ee8.websocket.api.Session;
import org.eclipse.jetty.ee8.websocket.api.WriteCallback;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

/** Serial legacy game actions through the real socket ingress and engine worker, with immediate write callbacks. */
final class LegacyTailWorkerBenchmark {
	static final int MEASURED_MATCHES = 8;
	private static final int RECORD_LIMIT = 32;
	private static final int ACTIONS_PER_MATCH = 72;
	private final FantasyFootballServer server;
	private final boolean mixed;
	private final JsonArray leadIn = new JsonArray();
	private final JsonArray recordLimitEviction = new JsonArray();
	private final JsonArray byteLimitEviction = new JsonArray();
	private final JsonArray warmup = new JsonArray();

	private record Observation(JsonObject view, int oldestBase) { }

	LegacyTailWorkerBenchmark(FantasyFootballServer server, boolean mixed) {
		this.server = server;
		this.mixed = mixed;
		new Thread(server.getCommunication(), "legacy-tail-engine-worker").start();
	}

	void play(int match, SetupApplication app, MatchService matches, V2MatchAccess access,
		AuthenticatedPrincipal home, AuthenticatedPrincipal away, String id) throws Exception {
		assertFalse(app.usesCompactStorage(id));
		var adapter = new BrowserV2Adapter(bearer -> switch (bearer) {
			case "home" -> home;
			case "away" -> away;
			default -> throw new V2PrincipalAuthenticator.Rejected();
		}, access, app, matches, null, null);
		var transport = new BrowserMatchTransport(server);
		try (var homeSocket = new CoachSocket(transport, adapter); var awaySocket = new CoachSocket(transport, adapter)) {
			join(homeSocket, "home", id);
			join(awaySocket, "away", id);
			int homeActions = 0, awayActions = 0;
			JsonObject view = worker(() -> actingView(app, id));
			int oldestBase = view.getInt("revision", -1) - 1;
			JsonObject totals = ingress(transport);
			for (int move = 1; move <= ACTIONS_PER_MATCH; move++) {
				String actor = view.getString("actor", null);
				int revision = view.getInt("revision", -1) + 1;
				String requestId = "tail-move-" + move;
				boolean endTurn = mixed ? move % 8 == 0 : move == 1 || move == 65;
				var request = BogrukEngineFixture.recordedDecision(id, view, requestId, endTurn);
				if (!mixed && !endTurn && "action".equals(request.getString("operation", ""))) {
					view.get("actions").asArray().values().stream().map(JsonValue::asObject)
						.filter(action -> "endAction".equals(action.getString("kind", ""))).findFirst()
						.ifPresent(action -> request.set("actionId", action.get("id")));
				}
				if ("home".equals(actor)) {
					homeActions++;
					homeSocket.send(request);
				} else {
					assertEquals("away", actor);
					awayActions++;
					awaySocket.send(request);
				}
				int priorBase = oldestBase;
				var observation = worker(() -> {
					JsonObject next = actingView(app, id);
					assertEquals(revision, next.getInt("revision", -1));
					return new Observation(next, oldestBase(app, next, revision, priorBase));
				});
				view = observation.view();
				oldestBase = observation.oldestBase();
				int recordsBefore = revision - 1 - priorBase, recordsAfter = revision - oldestBase;
				JsonObject next = ingress(transport);
				assertEquals(1L, next.getLong("count", -1) - totals.getLong("count", -1));
				verifyDelivery(homeSocket, "home", actor, requestId, revision);
				verifyDelivery(awaySocket, "away", actor, requestId, revision);
				var sample = new JsonObject().add("match", match).add("move", move).add("revision", revision)
					.add("actor", actor).add("operation", request.get("operation"))
					.add("recordsBefore", recordsBefore).add("recordsAfter", recordsAfter).add("evicted", oldestBase - priorBase)
					.add("executionMs", deltaMs(next, totals, "executionNanos"))
					.add("queueMs", deltaMs(next, totals, "queueNanos"));
				if (match < 0) warmup.add(sample);
				else if (oldestBase == priorBase) leadIn.add(sample);
				else if (recordsBefore == RECORD_LIMIT && recordsAfter == RECORD_LIMIT) recordLimitEviction.add(sample);
				else byteLimitEviction.add(sample);
				totals = next;
			}
			assertTrue(homeActions > 0 && awayActions > 0, "Both coach accounts must submit actions");
		} finally {
			transport.destroy();
			worker(() -> null);
			assertEquals(0, transport.getMetrics().toJson().getLong("activeConnections", -1));
		}
	}

	private void join(CoachSocket socket, String role, String match) {
		socket.send(new JsonObject().add("type", "authenticate").add("requestId", "auth-" + role)
			.add("bearer", role).add("purpose", "play").add("liveTranscript", true).add("coachChanges", true).add("liveKeyframes", true));
		worker(() -> null);
		assertTrue(socket.read("authentication").getBoolean("coachChanges", false));
		socket.send(new JsonObject().add("type", "setup").add("matchId", match).add("operation", "load").add("requestId", "load-" + role));
		worker(() -> null);
		socket.read("matchTranscript");
		var load = socket.read("setupState");
		assertTrue(load.getBoolean("coachChanges", false), load::toString);
		assertEquals(role, load.get("state").asObject().getString("callerRole", ""));
	}

	private JsonObject actingView(SetupApplication app, String match) {
		var homeView = app.residentPublication(match, "home", false).get("state").asObject();
		return "home".equals(homeView.getString("actor", null)) ? homeView
			: app.residentPublication(match, "away", false).get("state").asObject();
	}

	private int oldestBase(SetupApplication app, JsonObject view, int revision, int priorBase) {
		int candidate = Math.max(priorBase, revision - RECORD_LIMIT);
		assertNull(app.repairPage(candidate - 1, view), "Repair accepted a base preceding the retained range");
		for (; candidate < revision; candidate++) {
			var page = app.repairPage(candidate, view);
			if (page == null) continue;
			var rows = page.get("records").asArray();
			assertEquals(Math.min(revision - candidate, PublicTranscriptPage.MAX_RECORDS), rows.size());
			assertEquals(candidate + 1, rows.get(0).asObject().getInt("revision", -1));
			return candidate;
		}
		throw new IllegalStateException("No retained repair records at revision " + revision);
	}

	private void verifyDelivery(CoachSocket socket, String role, String actor, String requestId, int revision) {
		var record = socket.read("coachRecord").get("record").asObject();
		assertEquals(revision, record.getInt("revision", -1));
		var offer = socket.read("coachOffer");
		assertEquals(revision, offer.getInt("revision", -1));
		assertEquals(role, offer.getString("role", null));
		assertEquals(role.equals(actor) ? JsonValue.valueOf(requestId) : JsonValue.NULL, offer.get("requestId"));
		assertTrue(socket.frames.isEmpty(), "Unexpected extra coach frames");
	}

	private <T> T worker(Callable<T> action) {
		var result = new CompletableFuture<T>();
		assertTrue(server.getCommunication().execute(() -> {
			try { result.complete(action.call()); }
			catch (Throwable failure) { result.completeExceptionally(failure); }
		}));
		return result.orTimeout(5, TimeUnit.SECONDS).join();
	}

	private JsonObject ingress(BrowserMatchTransport transport) {
		var ingress = transport.getMetrics().toJson().get("workerTasks").asArray().get(0).asObject();
		assertEquals(0, ingress.getInt("kind", -1));
		return ingress;
	}

	private double deltaMs(JsonObject next, JsonObject before, String field) {
		return (next.getLong(field, -1) - before.getLong(field, -1)) / 1_000_000.0;
	}

	void report(JsonArray fixtureDigests) throws Exception {
		var summary = new JsonObject().add("mixed", mixed).add("leadInWorkerMs", distribution(leadIn, "executionMs"))
			.add("recordLimitWorkerMs", distribution(recordLimitEviction, "executionMs"))
			.add("byteLimitWorkerMs", distribution(byteLimitEviction, "executionMs"))
			.add("recordLimitQueueMs", distribution(recordLimitEviction, "queueMs"))
			.add("byteLimitQueueMs", distribution(byteLimitEviction, "queueMs"));
		System.out.println("JDBC_BOUNDS_LEGACY_TAIL " + summary);
		String output = System.getenv("JDBC_BOUNDS_MEASUREMENT_OUTPUT");
		if (output != null) {
			Path path = Path.of(output);
			if (!path.isAbsolute()) throw new IllegalArgumentException("Measurement output must be absolute");
			Files.writeString(path, new JsonObject().add("summary", summary).add("warmup", warmup).add("leadIn", leadIn)
				.add("recordLimitEviction", recordLimitEviction).add("byteLimitEviction", byteLimitEviction).add("fixtureDigests", fixtureDigests).toString());
		}
		assertTrue((mixed ? byteLimitEviction : recordLimitEviction).size() >= 100, "Need 100 samples for the target eviction limit");
	}

	private JsonObject distribution(JsonArray samples, String metric) {
		double[] sorted = samples.values().stream().mapToDouble(sample -> sample.asObject().getDouble(metric, -1)).sorted().toArray();
		if (sorted.length == 0) return new JsonObject().add("count", 0);
		return new JsonObject().add("count", sorted.length).add("p50", percentile(sorted, .50)).add("p90", percentile(sorted, .90))
			.add("p99", sorted.length >= 100 ? JsonValue.valueOf(percentile(sorted, .99)) : JsonValue.NULL)
			.add("max", sorted[sorted.length - 1]);
	}

	private double percentile(double[] sorted, double fraction) {
		return sorted[(int) Math.ceil(sorted.length * fraction) - 1];
	}

	private final class CoachSocket implements AutoCloseable {
		private final ArrayDeque<String> frames = new ArrayDeque<>();
		private final BrowserMatchSocket socket;

		CoachSocket(BrowserMatchTransport transport, BrowserV2Adapter adapter) {
			var session = mock(Session.class, withSettings().stubOnly());
			var remote = mock(RemoteEndpoint.class, withSettings().stubOnly());
			when(session.isOpen()).thenReturn(true);
			when(session.getRemote()).thenReturn(remote);
			doAnswer(call -> {
				frames.add(call.getArgument(0));
				call.<WriteCallback>getArgument(1).writeSuccess();
				return null;
			}).when(remote).sendString(anyString(), any(WriteCallback.class));
			socket = new BrowserMatchSocket(server, adapter, transport);
			socket.onConnect(session);
		}

		void send(JsonObject request) { socket.onText(request.set("version", 2).toString()); }

		JsonObject read(String type) {
			String frame = frames.pollFirst();
			assertNotNull(frame, "Expected " + type);
			var json = JsonObject.readFrom(frame);
			assertEquals(type, json.getString("type", null));
			assertEquals("ACCEPTED", json.getString("code", null));
			return json;
		}

		@Override public void close() { socket.onClose(1000, "finished benchmark"); }
	}
}
