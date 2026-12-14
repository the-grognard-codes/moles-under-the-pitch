package com.fumbbl.ffb.server.match;

import com.fumbbl.ffb.server.DebugLog;
import com.fumbbl.ffb.server.FantasyFootballServer;
import com.fumbbl.ffb.server.ServerMode;
import com.fumbbl.ffb.server.db.JdbcRequestConnections;
import com.fumbbl.ffb.server.local.BrowserMatchServlet;
import com.fumbbl.ffb.server.local.BrowserSavedTeamJson;
import com.fumbbl.ffb.server.local.BrowserV2Adapter;
import com.fumbbl.ffb.server.local.EnvelopeTransportProbe;
import com.fumbbl.ffb.server.net.ServerCommunication;
import com.fumbbl.ffb.server.team.bb2025.RosterCatalog;
import com.eclipsesource.json.JsonArray;
import com.eclipsesource.json.JsonObject;
import com.eclipsesource.json.JsonValue;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseToken;
import com.google.firebase.auth.UserRecord;
import org.eclipse.jetty.ee8.servlet.ServletContextHandler;
import org.eclipse.jetty.ee8.servlet.ServletHolder;
import org.eclipse.jetty.ee8.websocket.server.config.JettyWebSocketServletContainerInitializer;
import org.eclipse.jetty.server.Server;
import org.eclipse.jetty.server.ServerConnector;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.lang.management.ManagementFactory;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.time.Clock;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Opt-in integrated local capture. Reports target failures without turning them into missing samples. */
class OperatingEnvelopeTest {
	@TempDir Path logs;
	private static final String PROJECT = "synthetic-envelope", ISSUER = "https://securetoken.google.com/" + PROJECT;
	private static final String HOME = "aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa", AWAY = "bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb";
	private enum Workload {
		INTEGRATED(false, 32, 0),
		STORAGE(true, 33, 0),
		COLD_RESTORES(true, 2, 0),
		// At least five observations in each one-percent tail, even with only 16 turns per half.
		FIREBASE_WORKER_LATENCY(true, 33, 170);

		private final boolean compact;
		private final int preparedMatches;
		private final int firebaseDelayMillis;

		Workload(boolean compact, int preparedMatches, int firebaseDelayMillis) {
			this.compact = compact;
			this.preparedMatches = preparedMatches;
			this.firebaseDelayMillis = firebaseDelayMillis;
		}
	}
	private final JsonArray requests = new JsonArray(), resources = new JsonArray(), boundaries = new JsonArray();
	private int sequence;
	private boolean storageGate;
	private String phase = "warmup";
	private final List<Client> clients = new ArrayList<>();
	private URI endpoint;
	private final HttpClient http = HttpClient.newHttpClient();

	@Test void captureIntegratedEnvelope() throws Exception { capture(Workload.INTEGRATED); }

	@Test void storageAcceptance() throws Exception {
		Assumptions.assumeTrue(System.getenv("STORAGE_GATE_OUTPUT") != null);
		assertEquals(768L * 1024 * 1024, Runtime.getRuntime().maxMemory());
		capture(Workload.STORAGE);
	}

	@Test void coldRestoreSamples() throws Exception {
		Assumptions.assumeTrue(System.getenv("STORAGE_GATE_OUTPUT") != null);
		assertEquals(768L * 1024 * 1024, Runtime.getRuntime().maxMemory());
		capture(Workload.COLD_RESTORES);
	}

	@Test void firebaseAuthenticationOnlyWorkerLatency() throws Exception {
		Assumptions.assumeTrue(System.getenv("STORAGE_GATE_OUTPUT") != null, "Explicit measurements output required");
		capture(Workload.FIREBASE_WORKER_LATENCY);
	}

	private void capture(Workload mode) throws Exception {
		boolean compact = mode.compact;
		storageGate = compact;
		String base = System.getenv("ENVELOPE_TEST_URL"), password = System.getenv("ENVELOPE_TEST_PASSWORD");
		Assumptions.assumeTrue(base != null && password != null, "Explicit isolated envelope schema required");
		if (!base.matches("jdbc:mariadb://127\\.0\\.0\\.1:[0-9]+/ffb_envelope_test")) throw new IllegalArgumentException("Synthetic loopback schema only");
		Path output = Path.of(System.getenv(compact ? "STORAGE_GATE_OUTPUT" : "ENVELOPE_TEST_OUTPUT"));
		Files.writeString(output.resolveSibling("java-pid.txt"), Long.toString(ProcessHandle.current().pid()));
		JsonObject report = new JsonObject().add("requests", requests).add("resources", resources)
			.add("provider", "production Firebase authentication and circuit breaker with bounded SDK double")
			.add("socketMix", "2 authenticated coaches, 1 authenticated spectator, 13 idle real TCP sockets; one active match at a time, 32 resident")
			.add("loggingLevel", 1).add("actionSchedule", "1 workload warmup and 3 measured repetitions, 8 durable endTurn actions each; 2000ms minimum interval plus completion time; admitted lobby pair each iteration")
			.add("workloadWarmupRepetitions", 1).add("measuredRepetitions", 3).add("healthyReadIntervalMillis", 2000).add("controlTimingAvailable", true).add("phaseBoundaries", boundaries);
		if (compact) report = new JsonObject().add("resources", resources);
		int databasePort = Integer.parseInt(base.split(":")[3].split("/")[0]);
		Properties properties = new Properties();
		FantasyFootballServer nativeServer = new FantasyFootballServer(ServerMode.STANDALONE, properties);
		nativeServer.setDebugLog(new DebugLog(nativeServer, logs.resolve("envelope.log").toFile(), logs.toFile(), 1));
		ServerCommunication worker = new ServerCommunication(nativeServer); nativeServer.setCommunication(worker);
		Thread engine = new Thread(worker, "envelope-single-engine"); engine.start();
		Server jetty = new Server();
		EnvelopeTransportProbe[] observation = new EnvelopeTransportProbe[1];
		var sampler = Executors.newSingleThreadScheduledExecutor();
		try (EnvelopeDatabaseProxy proxy = compact ? null : new EnvelopeDatabaseProxy(databasePort);
			JdbcRequestConnections connections = new JdbcRequestConnections("jdbc:mariadb://127.0.0.1:" + (compact ? databasePort : proxy.port())
				+ "/ffb_envelope_test?connectTimeout=500&socketTimeout=1500&sessionVariables=innodb_lock_wait_timeout=1", "root", password, compact)) {
			initialize(base, password, compact);
			var store = new CompactMatchStore(connections::open, () -> CompactMatchStore.RESERVATION_BYTES);
			JdbcMatchRepository documents = new JdbcMatchRepository(connections::open);
			JdbcMatchMembershipRepository membership = new JdbcMatchMembershipRepository(connections);
			SetupSessionMovementTest.Fixture fixture = new SetupSessionMovementTest.Fixture(0, true);
			var seed = new JdbcMatchTestSeed();
			var seedDigests = new JsonArray();
			if (!compact) report.add("seedDigests", seedDigests);
			List<String> ids = new ArrayList<>();
			for (int index = 0; index < mode.preparedMatches; index++) {
				String id = "00000000-0000-0000-0000-%012d".formatted(index + 100); ids.add(id);
				Map<String, MatchDocument.Request> history = new LinkedHashMap<>();
				history.put("home\ncreate", new MatchDocument.Request("create|00000000-0000-0000-0000-000000000011|1|away"));
				history.put("away\njoin", new MatchDocument.Request("join|" + id + "|1|00000000-0000-0000-0000-000000000012|1"));
				history.put("home\nactivate", new MatchDocument.Request("activate|" + id + "|2"));
				MatchDocument document = new MatchDocument(id, 3, "away", MatchDocument.Lifecycle.ACTIVATED, fixture.document.home, fixture.document.away, history);
				documents.insert(new MatchRepository.Record(id, 3, new MatchJson().storageText(document)));
				var session = new SetupSession(nativeServer, document, -1000 - index, true, true);
				session.startSaveResumeRetention(System.currentTimeMillis());
				assertEquals(CompactMatchWrite.Result.DURABLE, store.commit(id, 0, session, null, () -> {}));
				if (!compact) {
					seed.advanceToTurn(store, session, id);
					seedDigests.add(store.load(id, null, null).digest());
				}
				membership.insert(new MatchMembership(id, HOME, "home")); membership.insert(new MatchMembership(id, AWAY, "away"));
			}
			MatchService matches = new MatchService(documents, null, new RosterCatalog());
			SetupApplication application = SetupApplication.forLiveMatches(nativeServer, matches, connections, Clock.systemUTC(),
				new MatchMemoryBudget(), new MatchSafetyJournal(MatchSafetyJournal.Tracking.DISABLED));
			FirebaseProviderDouble provider = new FirebaseProviderDouble(mode.firebaseDelayMillis);
			try (FirebaseV2PrincipalAuthenticator verifier = new FirebaseV2PrincipalAuthenticator(provider.auth, PROJECT,
				new JdbcV2PrincipalDirectory(connections::open, Clock.systemUTC()))) {
				V2MatchAccess access = new V2MatchAccess(membership, verifier.liveDirectory(), Clock.systemUTC());
				BrowserV2Adapter adapter = new BrowserV2Adapter(verifier, access, application, matches, mock(V2PreparationService.class), mock(BrowserSavedTeamJson.class));
				ServerConnector connector = new ServerConnector(jetty); connector.setHost("127.0.0.1"); connector.setPort(0); jetty.addConnector(connector); connector.open();
				properties.setProperty("server.base", "http://127.0.0.1:" + connector.getLocalPort());
				ServletContextHandler context = new ServletContextHandler(); context.setContextPath("/"); JettyWebSocketServletContainerInitializer.configure(context, null);
				BrowserMatchServlet servlet = new BrowserMatchServlet(nativeServer, adapter); context.addServlet(new ServletHolder(servlet), "/browser/v2"); jetty.setHandler(context); jetty.start();
				endpoint = URI.create("ws://127.0.0.1:" + connector.getLocalPort() + "/browser/v2");
				EnvelopeTransportProbe probe = new EnvelopeTransportProbe(servlet); observation[0] = probe;
				sampler.scheduleAtFixedRate(() -> {
					if (!compact) probe.collect();
					var os = (com.sun.management.OperatingSystemMXBean) ManagementFactory.getOperatingSystemMXBean();
					synchronized (resources) { resources.add(new JsonObject().add("atMillis", System.currentTimeMillis())
						.add("heapBytes", ManagementFactory.getMemoryMXBean().getHeapMemoryUsage().getUsed())
						.add("processCpuNanos", os.getProcessCpuTime()).add("processCpuLoad", os.getProcessCpuLoad())); }
				}, 0, 100, TimeUnit.MILLISECONDS);
				if (mode == Workload.FIREBASE_WORKER_LATENCY) {
					new FirebaseWorkerLatencyWorkload(this, probe).run(application, ids, report, provider);
					return;
				}
				if (compact) {
					try (var db = DriverManager.getConnection(base, "root", password)) {
						var workload = new StorageAcceptanceWorkload(this, probe);
						if (mode == Workload.COLD_RESTORES) workload.sampleColdRestores(application, ids, report, db);
						else workload.run(application, ids, report, db, output, provider.spectatorReads);
					}
					return;
				}
				Client home = connect("home", true), away = connect("away");
				for (String id : ids) accepted(home, setup(id, "load"));
				report.add("residentAfterLoad", probe.control(application::lifecycleMetrics));
				assertEquals(32, report.get("residentAfterLoad").asObject().getInt("residentSessions", -1));
				Client spectator = connect("spectator");
				for (int index = 0; index < 13; index++) connect(null);
				report.add("admittedSockets", servlet.getTransportMetrics().getLong("activeConnections", -1));
				try (Client excess = new Client()) { report.add("seventeenthCloseCode", excess.closed.get(5, TimeUnit.SECONDS)); }
				for (int repeat = -1; repeat < 3; repeat++) {
					beginPhase(probe, repeat < 0 ? "workload-warmup" : "healthy-" + repeat);
					String id = ids.get(repeat < 0 ? ids.size() - 1 : repeat);
					JsonObject homeSnapshot = accepted(home, setup(id, "load"));
					assertTrue(homeSnapshot.getBoolean("coachChanges", false));
					JsonObject state = homeSnapshot.get("state").asObject();
					JsonObject awayState = accepted(away, setup(id, "load")).get("state").asObject();
					if ("away".equals(state.getString("actor", ""))) state = awayState;
					JsonObject recorded = recordedAt(home, id, state.getInt("revision", -1));
					MatchViewPatch reducer = new MatchViewPatch();
					accepted(spectator, request("watch").add("matchId", id).add("spectatorChanges", true));
					for (int action = 0; action < 8; action++) {
						Client actor = "home".equals(state.getString("actor", "")) ? home : away;
						if (!state.get("actor").equals(state.get("callerRole")))
							state = accepted(actor, setup(id, "load")).get("state").asObject();
						JsonObject command = action(id, state);
						JsonObject reply = accepted(actor, command);
						assertEquals("coachOffer", reply.getString("type", ""));
						Client peer = actor == home ? away : home;
						int revision = reply.getInt("revision", -1);
						var publication = peer.publication(id, revision);
						var frame = peer.lastCoachRecord;
						if (publication.getBoolean("repairRequired", false) || frame == null || !id.equals(frame.getString("matchId", ""))
							|| frame.get("record").asObject().getInt("revision", -1) != revision) {
							state = accepted(peer, setup(id, "load")).get("state").asObject();
							recorded = recordedAt(peer, id, revision);
						} else {
							recorded = reducer.apply(recorded, new JsonObject(frame.get("record").asObject()).set("matchId", id));
							boolean sameActor = recorded.get("actor").equals(reply.get("role"));
							var offer = sameActor ? reply : peer.lastCoachOffer;
							state = offer.get("patch") instanceof JsonObject ? reducer.apply(recorded, offer)
								: accepted(sameActor ? actor : peer, setup(id, "load")).get("state").asObject();
						}
						accepted(home, request("currentMatches").add("after", JsonValue.NULL));
						accepted(spectator, request("browse").add("includeDetails", true));
						Thread.sleep(2000);
					}
				}
				beginPhase(probe, "reconnect");
				home.close();
				probe.control(() -> null);
				home = connect("home");
				String id = ids.get(3); JsonObject state = accepted(home, setup(id, "load")).get("state").asObject();
				boolean homeActor = "home".equals(state.getString("actor", ""));
				if (!homeActor) state = accepted(away, setup(id, "load")).get("state").asObject();
				JsonObject durable = action(id, state);
				Client actor = homeActor ? home : away; JsonObject committed = accepted(actor, durable);
				long reconnectStarted = System.nanoTime();
				actor.close(); probe.control(() -> null); if (homeActor) home = connect("home"); else away = connect("away");
				JsonObject duplicate = accepted(homeActor ? home : away, durable);
				report.add("reconnectEndToEndMs", (System.nanoTime() - reconnectStarted) / 1e6);
				report.add("reconnectDuplicate", duplicate.getBoolean("duplicate", false)).add("reconnectRevisionUnchanged",
					committed.getInt("revision", -1) == duplicate.getInt("revision", -2));
				SetupApplication restored = SetupApplication.forLiveMatches(nativeServer, matches, connections, Clock.systemUTC(),
					new MatchMemoryBudget(), new MatchSafetyJournal(MatchSafetyJournal.Tracking.DISABLED));
				JsonObject recovered = probe.control(() -> restored.handleWithOutcome("home", setup(id, "load").set("version", 1)).response());
				report.add("durableRecoveryCode", recovered.getString("code", "missing")).add("durableRecoveryRevision",
					recovered.get("state").asObject().getInt("revision", -1));
				report.add("committedRevision", committed.getInt("revision", -2));
                JsonObject restoredState = recovered.get("state").asObject(), committedState = accepted(homeActor ? home : away, setup(id, "load")).get("state").asObject();
                boolean sameState = true;
                for (String field : List.of("revision", "phase", "actor", "players", "ball", "homeScore", "awayScore", "turnMode"))
                    sameState &= java.util.Objects.equals(committedState.get(field), restoredState.get(field));
                report.add("durablePublicStateMatches", sameState);
                report.add("recoveryFixture", "one additional application instance rehydrates the durable state on the same owner thread; discarded at harness process exit, not a process-kill test");
                assertTrue(sameState, "Durable public state must survive rehydration");
				beginPhase(probe, "slow-recipient");
				clients.get(3).close(); Thread.sleep(100); probe.control(() -> null);
				CompletableFuture<JsonObject> slow = CompletableFuture.supplyAsync(() -> {
                    try { return probe.slowRecipient(nativeServer, adapter); } catch (Exception failure) { throw new java.util.concurrent.CompletionException(failure); }
                });
                Thread.sleep(200); accepted(home, setup(ids.get(0), "load"));
                report.add("slowRecipient", slow.get(10, TimeUnit.SECONDS));
				beginPhase(probe, "provider-outage");
				provider.setOutage(true);
				Client signIn = clients.get(4);
				int callsBefore = provider.calls();
				for (int index = 0; index < 20; index++) {
					accepted(home, setup(ids.get(0), "load"));
					assertEquals("AUTHENTICATION_FAILED", call(signIn, request("authenticate").add("bearer", "home")).getString("code", ""));
					Thread.sleep(100);
				}
				report.add("providerOutageAttempts", provider.calls() - callsBefore);
				provider.setOutage(false); Thread.sleep(5100); callsBefore = provider.calls();
				accepted(signIn, request("authenticate").add("bearer", "home").add("purpose", "preparation"));
				signIn.close();
				report.add("providerRecoveryAttempts", provider.calls() - callsBefore);
				beginPhase(probe, "database-outage"); proxy.unavailable = true; clients.get(5).close(); int databaseBefore = proxy.attempts.get();
				for (int index = 0; index < 20; index++) { call(home, setup(ids.get(0), "load")); Thread.sleep(100); }
				report.add("databaseOutageAttempts", proxy.attempts.get() - databaseBefore);
				proxy.unavailable = false; Thread.sleep(5100); databaseBefore = proxy.attempts.get();
				accepted(home, setup(ids.get(0), "load")); report.add("databaseRecoveryConnections", proxy.attempts.get() - databaseBefore);
				beginPhase(probe, "completed-release");
				for (String match : ids) {
					JsonObject live = accepted(home, setup(match, "load")).get("state").asObject();
					accepted(home, setup(match, "concede").add("expectedRevision", live.getInt("revision", -1)));
				}
				try (var db = DriverManager.getConnection(base, "root", password); var sql = db.createStatement();
					var rows = sql.executeQuery("SELECT COUNT(*) FROM compact_state WHERE terminal=TRUE AND playable_until=0")) {
					assertTrue(rows.next());
					assertEquals(ids.size(), rows.getInt(1));
					report.add("releasedPlayableSlots", rows.getInt(1));
				}
				JsonObject afterCompletion = probe.control(application::lifecycleMetrics);
				report.add("residentAfterCompletion", afterCompletion);
				beginPhase(probe, "ingress-saturation");
				probe.pauseWorker(250);
                List<CompletableFuture<JsonObject>> burst = new ArrayList<>();
				for (int index = 0; index < 160; index++) {
                    long sentAt = System.nanoTime();
                    burst.add(home.send(request("currentMatches").add("after", JsonValue.NULL)).whenComplete((response, failure) -> {
                        synchronized (requests) { requests.add(new JsonObject().add("phase", "ingress-saturation").add("type", "currentMatches").add("operation", "")
                            .add("code", failure == null ? response.getString("code", "missing") : "CLOSED_OR_SEND_FAILED")
                            .add("endToEndMs", (System.nanoTime() - sentAt) / 1e6)); }
                    }));
                }
				int replies = 0, unanswered = 0; for (var pending : burst) { try { pending.get(3, TimeUnit.SECONDS); replies++; } catch (Exception failure) { unanswered++; } }
				report.add("burstSubmitted", burst.size()).add("burstReplies", replies).add("burstUnansweredOrClosed", unanswered);
				beginPhase(probe, "cleanup");
                for (Client client : clients) client.close();
				long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
				while (servlet.getTransportMetrics().getLong("activeConnections", -1) != 0 && System.nanoTime() < deadline) Thread.sleep(10);
				JsonObject afterIdleRelease = probe.control(() -> {
					application.retentionTime(System.currentTimeMillis() + afterCompletion.getLong("idleMillis", 0));
					application.expireDecisions();
					return application.lifecycleMetrics();
				});
				report.add("residentAfterIdleRelease", afterIdleRelease);
				report.add("finalTransport", probe.evidence());
				assertEquals(0, afterIdleRelease.getInt("residentSessions", -1));
                assertEquals(0, servlet.getTransportMetrics().getLong("activeConnections", -1));
                assertEquals(0, probe.evidence().getLong("missingSamples", -1));
                assertTrue(report.getBoolean("reconnectDuplicate", false));
                assertTrue(report.getBoolean("reconnectRevisionUnchanged", false));
                assertEquals(report.getInt("committedRevision", -1), report.getInt("durableRecoveryRevision", -2));
                assertEquals(3, report.getInt("providerOutageAttempts", -1));
                assertEquals(1, report.getInt("providerRecoveryAttempts", -1));
                assertEquals(3, report.getInt("databaseOutageAttempts", -1));
			}
		} finally {
			for (Client client : clients) client.close(); sampler.shutdownNow(); sampler.awaitTermination(5, TimeUnit.SECONDS);
			if (!compact && observation[0] != null) report.set("finalTransport", observation[0].evidence());
			Files.writeString(output, report.toString());
			jetty.stop(); worker.shutdown(); engine.join(25000); nativeServer.shutdownResources();
		}
	}
	static final class FirebaseProviderDouble {
		private final FirebaseAuth auth = mock(FirebaseAuth.class);
		private final AtomicInteger spectatorReads = new AtomicInteger();
		private final AtomicBoolean outage = new AtomicBoolean();
		private final AtomicInteger calls = new AtomicInteger();
		private final int delayMillis;

		private FirebaseProviderDouble(int delayMillis) throws Exception {
			this.delayMillis = delayMillis;
			when(auth.verifyIdToken(anyString(), anyBoolean())).thenAnswer(call -> {
				String role = call.getArgument(0);
				if (call.<Boolean>getArgument(1)) lookup(role);
				FirebaseToken token = mock(FirebaseToken.class);
				when(token.getUid()).thenReturn(role);
				when(token.getClaims()).thenReturn(Map.of("aud", PROJECT, "iss", ISSUER,
					"exp", System.currentTimeMillis() / 1000 + 3600, "auth_time", System.currentTimeMillis() / 1000 - 10));
				return token;
			});
			when(auth.getUser(anyString())).thenAnswer(call -> {
				lookup(call.getArgument(0));
				return mock(UserRecord.class);
			});
		}

		int delayMillis() { return delayMillis; }
		int calls() { return calls.get(); }
		private void setOutage(boolean unavailable) { outage.set(unavailable); }

		private void lookup(String uid) throws InterruptedException, FirebaseProviderFailure {
			calls.incrementAndGet();
			if (List.of("spectator", "viewer2", "viewer3").contains(uid)) spectatorReads.incrementAndGet();
			if (outage.get()) {
				Thread.sleep(250);
				throw new FirebaseProviderFailure(FirebaseProviderFailure.Kind.AVAILABILITY);
			}
			if (delayMillis > 0) Thread.sleep(delayMillis);
		}
	}
	private void beginPhase(EnvelopeTransportProbe probe, String next) throws Exception {
        probe.control(() -> null); probe.collect();
        long count = 0; for (JsonValue row : probe.evidence().get("metrics").asObject().get("workerTasks").asArray()) count += row.asObject().getLong("count", 0);
        phase = next; boundaries.add(new JsonObject().add("phase", next).add("sequence", count).add("atMillis", System.currentTimeMillis()));
        System.out.println("ENVELOPE_PHASE " + next);
    }
    private void initialize(String url, String password, boolean compact) throws Exception {
		try (Connection connection = DriverManager.getConnection(url, "root", password); Statement sql = connection.createStatement()) {
			try (var rows = sql.executeQuery("SHOW TABLES")) { assertFalse(rows.next(), "Schema must be newly owned and empty"); }
			new JdbcMatchTestSeed().initialize(sql, true);
			var roles = compact ? List.of("home", "away", "spectator", "viewer2", "viewer3", "viewer4")
				: List.of("home", "away", "spectator");
			for (String role : roles) {
				String account = switch (role) {
					case "home" -> HOME;
					case "away" -> AWAY;
					case "spectator" -> "cccccccc-cccc-cccc-cccc-cccccccccccc";
					case "viewer2" -> "dddddddd-dddd-dddd-dddd-dddddddddddd";
					case "viewer3" -> "eeeeeeee-eeee-eeee-eeee-eeeeeeeeeeee";
					case "viewer4" -> "ffffffff-ffff-ffff-ffff-ffffffffffff";
					default -> throw new IllegalArgumentException(role);
				};
				sql.executeUpdate("INSERT INTO ffb_v2_account VALUES ('" + account + "','ACTIVE')");
				sql.executeUpdate("INSERT INTO ffb_v2_identity VALUES ('" + ISSUER + "','" + role + "','" + account + "','ACTIVE')");
				sql.executeUpdate("INSERT INTO ffb_v2_account_scope VALUES ('" + account + "','SPECTATOR')");
				if ("home".equals(role) || "away".equals(role)) sql.executeUpdate("INSERT INTO ffb_v2_account_scope VALUES ('" + account + "','PLAYER')");
			}
		}
	}
	JsonObject request(String type) { return new JsonObject().add("version", 2).add("type", type).add("requestId", "envelope-" + ++sequence); }
	JsonObject setup(String id, String operation) { return request("setup").add("matchId", id).add("operation", operation); }
	private JsonObject recordedAt(Client coach, String id, int revision) throws Exception {
		var page = accepted(coach, request("matchTranscript").add("matchId", id).add("from", revision).add("limit", 1));
		return page.get("page").asObject().get("records").asArray().get(0).asObject().get("state").asObject();
	}
	private JsonObject action(String id, JsonObject state) {
		for (JsonValue value : state.get("actions").asArray()) if ("endTurn".equals(value.asObject().getString("kind", "")))
			return setup(id, "action").add("expectedRevision", state.getInt("revision", -1)).add("actionId", value.asObject().get("id"));
		throw new AssertionError("Expected a regular turn for declared workload");
	}
	Client connect(String role) throws Exception { return connect(role, "home".equals(role) || "away".equals(role)); }
	Client connect(String role, boolean coachChanges) throws Exception {
		Client client = new Client();
		clients.add(client);
		if (role != null) {
			JsonObject auth = request("authenticate").add("bearer", role).add("liveTranscript", true);
			if (coachChanges) auth.add("coachChanges", true);
			client.authentication = accepted(client, auth);
			assertEquals(coachChanges, client.authentication.getBoolean("coachChanges", false));
		}
		return client;
	}
	JsonObject accepted(Client client, JsonObject request) throws Exception { JsonObject response = call(client, request); assertEquals("ACCEPTED", response.getString("code", "missing"), response.toString()); return response; }
	private JsonObject call(Client client, JsonObject request) throws Exception {
		long start = System.nanoTime(); String code = "TIMEOUT_OR_CLOSED";
		try { JsonObject response = client.send(request).get(10, TimeUnit.SECONDS); code = response.getString("code", "missing"); return response; }
		finally { if (!storageGate) requests.add(new JsonObject().add("phase", phase).add("type", request.getString("type", ""))
			.add("operation", request.getString("operation", "")).add("code", code).add("endToEndMs", (System.nanoTime() - start) / 1e6)); }
	}
	final class Client implements WebSocket.Listener, AutoCloseable {
		private final Map<String, CompletableFuture<JsonObject>> pending = new ConcurrentHashMap<>();
		JsonObject authentication;
		volatile JsonObject lastCoachRecord;
		volatile JsonObject lastCoachOffer;
		volatile int spectatorChangeFrames;
		private volatile String lastFrame;
		private final StringBuilder text = new StringBuilder();
		private final ArrayBlockingQueue<JsonObject> states = new ArrayBlockingQueue<>(64);
		JsonObject publication(String matchId, int revision) throws InterruptedException {
			long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
			while (true) {
				JsonObject next = states.poll(until - System.nanoTime(), TimeUnit.NANOSECONDS);
				if (next == null) throw new AssertionError("Missing publication at revision " + revision + ", last frame " + lastFrame);
				if (matchId.equals(next.getString("matchId", "")) && (next.getBoolean("repairRequired", false) || next.getInt("revision", -1) == revision)) return next;
			}
		}
		private final CompletableFuture<Integer> closed = new CompletableFuture<>();
		private final WebSocket socket;
        private CompletableFuture<WebSocket> writing;
		Client() throws Exception { socket = http.newWebSocketBuilder().header("Origin", "http://localhost:5000").buildAsync(endpoint, this).get(10, TimeUnit.SECONDS); writing = CompletableFuture.completedFuture(socket); }
		@Override public void onOpen(WebSocket opened) { opened.request(1); }
		@Override public CompletionStage<?> onText(WebSocket opened, CharSequence part, boolean last) {
			text.append(part); if (last) { JsonObject response = JsonObject.readFrom(text.toString()); text.setLength(0);
				lastFrame = response.getString("type", "") + "/" + response.getString("code", "");
				if ("coachRecord".equals(response.getString("type", ""))) lastCoachRecord = response;
				JsonValue key = response.get("requestId");
				if ("publicationDelayed".equals(response.getString("type", "")))
					states.offer(new JsonObject().add("matchId", response.get("matchId")).add("repairRequired", true));
				if ("spectatorChange".equals(response.getString("type", ""))) {
					spectatorChangeFrames++;
					var record = response.get("record").asObject();
					states.offer(new JsonObject().add("matchId", response.get("matchId")).add("revision", record.get("revision"))
						.add("phase", record.getString("kind", "")));
				}
				if (JsonValue.NULL.equals(key) && "coachOffer".equals(response.getString("type", ""))) {
					lastCoachOffer = response;
					JsonObject sections = response.get("patch") instanceof JsonObject patch ? patch.get("sections").asObject() : new JsonObject();
					states.offer(new JsonObject(sections).set("matchId", response.get("matchId")).set("revision", response.get("revision")));
				}
				if (key != null && key.isString()) { var future = pending.remove(key.asString()); if (future != null) future.complete(response); } }
			opened.request(1); return null;
		}
		@Override public CompletionStage<?> onClose(WebSocket opened, int status, String reason) { closed.complete(status); fail(); return null; }
		@Override public void onError(WebSocket opened, Throwable failure) { closed.completeExceptionally(failure); fail(); }
		private void fail() { for (var future : pending.values()) future.completeExceptionally(new IllegalStateException("Socket closed")); }
		synchronized CompletableFuture<JsonObject> send(JsonObject request) {
			CompletableFuture<JsonObject> response = new CompletableFuture<>(); pending.put(request.getString("requestId", ""), response);
			writing = writing.thenCompose(ready -> ready.sendText(request.toString(), true));
            writing.whenComplete((sent, failure) -> { if (failure != null) response.completeExceptionally(failure); }); return response;
		}
		@Override public void close() { socket.abort(); fail(); }
	}
}
