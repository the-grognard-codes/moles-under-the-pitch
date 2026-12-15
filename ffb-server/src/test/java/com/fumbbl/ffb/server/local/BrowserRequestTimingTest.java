package com.fumbbl.ffb.server.local;


import com.fumbbl.ffb.server.FantasyFootballServer;
import com.fumbbl.ffb.server.match.MatchService;
import com.fumbbl.ffb.server.match.SetupApplication;
import com.fumbbl.ffb.server.match.V2MatchAccess;
import com.fumbbl.ffb.server.net.ServerCommunication;

import com.eclipsesource.json.JsonArray;
import com.eclipsesource.json.JsonObject;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.mockito.Answers;

import java.sql.SQLException;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@ResourceLock("ffb.browser.timing")
class BrowserRequestTimingTest {
	private static final String MATCH = "12345678-1234-1234-1234-123456789abc";
	private final AtomicLong nanos = new AtomicLong();
	private final List<String> lines = new ArrayList<>();
	private final Clock clock = mock(Clock.class);
	private final BrowserRequestTiming timing = new BrowserRequestTiming(nanos::get, clock, lines::add);
	private String previous;

	@BeforeEach void enable() {
		previous = System.getProperty("ffb.browser.timing"); System.setProperty("ffb.browser.timing", "true");
		when(clock.millis()).thenAnswer(call -> 2000000000000L + nanos.get() / 1000000);
	}
	@AfterEach void restore() {
		if (previous == null) System.clearProperty("ffb.browser.timing"); else System.setProperty("ffb.browser.timing", previous);
	}

	@Test void attributesPreviewReconstructionOnlyToTheRequestedMatch() {
		String prior = System.getProperty("ffb.soak.timing");
		System.setProperty("ffb.soak.timing", "true");
		try {
			try (var work = timing.handling(timing.queued())) {
				timing.selectRequest(new JsonObject().add("type", "movementPreview")
					.add("requestId", "preview").add("matchId", MATCH));
				timing.soakRestored("22345678-1234-1234-1234-123456789abc");
				timing.soakRestored(MATCH);
			}
			JsonObject row = JsonObject.readFrom(lines.getFirst().substring("FFB_BROWSER_TIMING ".length()));
			assertEquals("preview", row.getString("requestId", ""));
			assertEquals("movementPreview", row.getString("requestType", ""));
			assertEquals(1, row.getInt("nativeRestores", -1));
			assertEquals(0.0, row.getDouble("recoveryRestoreMs", -1));
		} finally {
			if (prior == null) System.clearProperty("ffb.soak.timing"); else System.setProperty("ffb.soak.timing", prior);
		}
	}

	@Test void disabledRequestsStillHaveBudgetAndInvalidOperationsEmitNothing() {
		System.clearProperty("ffb.browser.timing");
		assertNotNull(timing.queued());
		System.setProperty("ffb.browser.timing", "true");
		for (JsonObject request : new JsonObject[] { action().set("operation", "unbounded-secret"),
			action().set("requestId", "unsafe\nidentifier"), action().set("operation", 1), action().set("type", "authenticate") }) {
			try (BrowserRequestTiming.Scope ignored = timing.handling(timing.queued())) { timing.selectRequest(request); }
		}
		assertTrue(lines.isEmpty());
	}

	@Test void serverLogReportsLocalAuthorizationWithoutProviderActivity() {
		try (BrowserRequestTiming.Scope handling = timing.handling(timing.queued())) {
			timing.selectRequest(action());
			try (BrowserRequestTiming.Scope local = timing.span(BrowserRequestTiming.Phase.LOCAL_AUTHORIZATION)) { nanos.addAndGet(3000000); }
		}
		JsonObject event = JsonObject.readFrom(lines.get(0).substring("FFB_BROWSER_TIMING ".length()));
		assertEquals(3, event.getDouble("localAuthorizationMs", -1));
		assertEquals(1, event.getInt("localAuthorizationChecks", -1));
		assertEquals(0, event.getInt("firebaseReuseHits", -1));
		assertEquals(0, event.getInt("firebaseLookups", -1));
	}

	@Test void soakTimingRecordsSuccessfulPublicationsForOnlyTheCommittedMatchAndRevision() {
		String prior = System.getProperty("ffb.soak.timing");
		System.setProperty("ffb.soak.timing", "true");
		try {
			String other = "22345678-1234-1234-1234-123456789abc";
			try (var work = timing.handling(timing.queued())) {
				timing.selectRequest(action().set("matchId", MATCH).add("bearer", "private-token"));
				timing.soakCommitted(32, true);
				timing.soakSnapshot(5000);
				timing.soakTail(16, 30000);
				var response = new JsonObject().add("requestId", "timed-action").add("code", "ACCEPTED")
					.add("state", new JsonObject().add("half", 2).add("revision", 32).add("phase", "PLAY"));
				try (var projection = timing.soakProjection()) {
					nanos.addAndGet(1000000);
					try (var nestedProjection = timing.soakProjection()) { nanos.addAndGet(1000000); }
					timing.reply(mock(BrowserConnection.class), response, () -> timing.soakDelivery(MATCH, 32, false));
					timing.soakDelivery(MATCH, 32, false);
					for (int i = 0; i < 3; i++) timing.soakDelivery(MATCH, 32, true);
					timing.soakDelivery(MATCH, 31, true);
					timing.soakDelivery(other, 32, true);
				}
			}
			JsonObject event = JsonObject.readFrom(lines.getFirst().substring("FFB_BROWSER_TIMING ".length()));
			assertEquals(MATCH, event.getString("matchId", ""));
			assertEquals("ACCEPTED", event.getString("code", ""));
			assertEquals(2, event.getInt("half", -1));
			assertEquals(32, event.getInt("durableRevision", -1));
			assertTrue(event.getBoolean("keyframe", false));
			assertEquals(2, event.getInt("coachDeliveries", -1));
			assertEquals(3, event.getInt("spectatorDeliveries", -1));
			assertEquals(5000, event.getLong("snapshotBytes", -1));
			assertEquals(16, event.getInt("tailRecords", -1));
			assertEquals(30000, event.getLong("tailBytes", -1));
			assertEquals(2.0, event.getDouble("projectionDeliveryMs", -1));
			assertFalse(lines.getFirst().contains("private-token"));
		} finally {
			if (prior == null) System.clearProperty("ffb.soak.timing"); else System.setProperty("ffb.soak.timing", prior);
		}
	}

	@Test void telemetryIsOptInAllowlistedClampedAndSnapshotsActiveNestedPhasesBeforePublication() {
		System.clearProperty("ffb.browser.timing");
		List<String> telemetry = new ArrayList<>();
		BrowserConnection connection = new BrowserConnection() {
			@Override public void send(String message) { }
			@Override public void sendDiagnostics(String message) { telemetry.add(message); }
		};
		BrowserRequestTiming.Request queued = timing.queued();
		nanos.addAndGet(2000000);
		try (BrowserRequestTiming.Scope work = timing.handling(queued)) {
			timing.selectRequest(action());
			timing.enableReplies(connection);
			try (BrowserRequestTiming.Scope outer = timing.span(BrowserRequestTiming.Phase.SESSION_APPLY)) {
				nanos.addAndGet(1000000);
				try (BrowserRequestTiming.Scope inner = timing.span(BrowserRequestTiming.Phase.SESSION_APPLY)) {
					nanos.addAndGet(2000000);
					timing.reply(connection, new JsonObject().add("requestId", "timed-action"), () -> nanos.addAndGet(100000000));
				}
			}
			nanos.addAndGet(500000000); // Later publication is outside the acknowledged request boundary.
			timing.reply(connection, new JsonObject().add("requestId", "timed-action"), () -> { });
		}
		assertTrue(lines.isEmpty());
		assertEquals(1, telemetry.size());
		JsonObject durations = JsonObject.readFrom(telemetry.getFirst()).get("timing").asObject();
		assertEquals(3.0, durations.get("handlingMs").asDouble());
		assertEquals(2.0, durations.get("queueWaitMs").asDouble());
		assertEquals(3.0, durations.get("sessionApplyMs").asDouble());
		assertEquals(java.util.Set.of("queueWaitMs", "handlingMs", "authorizationMs", "sessionApplyMs", "checkpointMs", "dbWriteMs", "dbCommitMs"),
			new java.util.HashSet<>(durations.names()));
		telemetry.clear();
		try (BrowserRequestTiming.Scope work = timing.handling(timing.queued())) {
			timing.selectRequest(action()); timing.enableReplies(connection);
			nanos.addAndGet(4000000000000L);
			timing.reply(connection, new JsonObject().add("requestId", "timed-action"), () -> { });
		}
		assertEquals(3600000, JsonObject.readFrom(telemetry.getFirst()).get("timing").asObject().getDouble("handlingMs", -1));
		for (JsonObject.Member member : JsonObject.readFrom(telemetry.getFirst()).get("timing").asObject()) {
			double value = member.getValue().asDouble();
			assertTrue(Double.isFinite(value) && value >= 0 && value <= 3600000);
		}
	}

	@Test void optionalTelemetryFailureCannotChangeMandatoryReplyOrLeakIntoNextRequest() {
		System.clearProperty("ffb.browser.timing");
		java.util.concurrent.atomic.AtomicInteger replies = new java.util.concurrent.atomic.AtomicInteger();
		BrowserConnection connection = new BrowserConnection() {
			@Override public void send(String message) { }
			@Override public void sendDiagnostics(String message) { throw new IllegalStateException("diagnostics unavailable"); }
		};
		try (BrowserRequestTiming.Scope work = timing.handling(timing.queued())) {
			timing.selectRequest(action()); timing.enableReplies(connection);
			timing.reply(connection, new JsonObject().add("requestId", "timed-action"), replies::incrementAndGet);
		}
		timing.reply(connection, new JsonObject().add("requestId", "timed-action"), replies::incrementAndGet);
		assertEquals(2, replies.get());
		assertTrue(lines.isEmpty());
	}

	@Test void readOnlyRequestsEmitOnlyBoundedCorrelationFields() {
		for (String type : new String[] { "routePreview", "movementPreview", "movementRange", "matchRecordPage", "matchTranscript", "watch", "currentMatches", "browse", "catalog", "setup" }) {
			lines.clear();
			JsonObject request = action().set("type", type).set("operation", "load")
				.add("bearer", "private-token").add("playerId", "private-player").add("payload", "private-payload");
			try (BrowserRequestTiming.Scope work = timing.handling(timing.queued())) { timing.selectRequest(request); }
			assertEquals(1, lines.size(), type);
			JsonObject event = JsonObject.readFrom(lines.get(0).substring("FFB_BROWSER_TIMING ".length()));
			assertEquals(type, event.getString("requestType", null));
			assertEquals("setup".equals(type) ? "load" : "read", event.getString("operation", null));
			assertFalse(lines.get(0).contains("private-"));
			assertFalse(lines.get(0).contains(MATCH));
		}
	}

	@Test void separatesLiveDeliveryFromOfferAndComputerNotification() {
		try (var work = timing.handling(timing.queued())) {
			timing.selectRequest(action());
			try (var delivery = timing.span(BrowserRequestTiming.Phase.LIVE_DELIVERY)) { nanos.addAndGet(1_000_000); }
			try (var offer = timing.span(BrowserRequestTiming.Phase.COACH_OFFER)) { nanos.addAndGet(2_000_000); }
			try (var notification = timing.span(BrowserRequestTiming.Phase.COMPUTER_NOTIFICATION)) { nanos.addAndGet(3_000_000); }
		}
		JsonObject event = event();
		assertEquals(1.0, event.get("liveDeliveryMs").asDouble());
		assertEquals(2.0, event.get("coachOfferMs").asDouble());
		assertEquals(3.0, event.get("computerNotificationMs").asDouble());
		assertEquals(6.0, event.get("handlingMs").asDouble());
	}

	@Test void nestedSpansCountOnceAndFailureClearsWorkerContext() {
		BrowserRequestTiming.Request queued = timing.queued();
		nanos.set(2000000);
		assertThrows(IllegalStateException.class, () -> {
			try (BrowserRequestTiming.Scope work = timing.handling(queued)) {
				timing.selectRequest(action().add("bearer", "private-token").add("accountId", "private-account"));
				try (BrowserRequestTiming.Scope outer = timing.span(BrowserRequestTiming.Phase.SESSION_APPLY)) {
					nanos.addAndGet(1000000);
					try (BrowserRequestTiming.Scope inner = timing.span(BrowserRequestTiming.Phase.SESSION_APPLY)) {
						nanos.addAndGet(3000000);
						throw new IllegalStateException("private-engine-state");
					}
				}
			}
		});
		JsonObject event = event();
		assertEquals(2.0, event.get("queueWaitMs").asDouble());
		assertEquals(4.0, event.get("sessionApplyMs").asDouble());
		assertEquals(4.0, event.get("handlingMs").asDouble());
		assertEquals(6.0, event.get("totalMs").asDouble());
		assertEquals(2000000000002L, event.get("serverStartUtcMs").asLong());
		assertEquals(2000000000006L, event.get("serverEndUtcMs").asLong());
		assertEquals(0.0, event.get("checkpointMs").asDouble());
		assertEquals(0.0, event.get("liveDeliveryMs").asDouble());
		assertEquals(0.0, event.get("coachOfferMs").asDouble());
		assertEquals(0.0, event.get("computerNotificationMs").asDouble());
		assertEquals(24, event.size());
		assertFalse(lines.get(0).contains("private-"));
		try (BrowserRequestTiming.Scope work = timing.handling(timing.queued())) {
			try (BrowserRequestTiming.Scope span = timing.span(BrowserRequestTiming.Phase.CHECKPOINT)) { nanos.incrementAndGet(); }
		}
		assertEquals(1, lines.size());
	}

	@Test void publisherMeasuresViewerFanoutIncludingSendFailure() throws Exception {
		for (boolean failSend : new boolean[] { false, true }) {
			lines.clear();
			V2MatchAccess access = mock(V2MatchAccess.class);
			new PublicationTestGrants().allow(access, target -> "spectator");
			SetupApplication setup = mock(SetupApplication.class);
			when(setup.spectatorView(MATCH)).thenReturn(new JsonObject());
			ActiveMatchPublisher publisher = new ActiveMatchPublisher(access, setup);
			BrowserConnection viewer = mock(BrowserConnection.class, call -> {
				if ("send".equals(call.getMethod().getName())) {
					nanos.addAndGet(3000000);
					if (failSend) throw new IllegalStateException("viewer unavailable");
				}
				return Answers.RETURNS_DEFAULTS.answer(call);
			});
			publisher.watch(viewer, mock(com.fumbbl.ffb.server.match.AuthenticatedPrincipal.class), MATCH, "watch-request");
			try (BrowserRequestTiming.Scope work = timing.handling(timing.queued())) {
				timing.selectRequest(action());
				nanos.addAndGet(2000000);
				publisher.publish(MATCH, null, new JsonObject());
			}
			assertEquals(failSend ? 6.0 : 3.0, event().get("publicationMs").asDouble());
			assertEquals(failSend ? 8.0 : 5.0, event().get("handlingMs").asDouble());
		}
	}

	@Test void clockFailuresNeverEscapeAndAlwaysClearWorkerContext() {
		BrowserRequestTiming unavailable = new BrowserRequestTiming(() -> { throw new IllegalStateException("clock unavailable"); }, clock, lines::add);
		// A failed monotonic clock cannot silently disable enforcement. Wall-clock diagnostics remain optional.
		assertThrows(IllegalStateException.class, unavailable::queued);
		doThrow(new IllegalStateException("wall clock unavailable")).when(clock).millis();
		try (BrowserRequestTiming.Scope work = timing.handling(timing.queued())) { timing.selectRequest(action()); }
		assertTrue(lines.isEmpty());
		doReturn(2000000000000L).when(clock).millis();
		try (BrowserRequestTiming.Scope work = timing.handling(timing.queued())) {
			timing.selectRequest(action());
			doThrow(new IllegalStateException("wall clock unavailable")).when(clock).millis();
		}
		doReturn(2000000000000L).when(clock).millis();
		try (BrowserRequestTiming.Scope work = timing.handling(timing.queued())) { }
		assertTrue(lines.isEmpty());
	}

	@Test void budgetStartsAtExecutionAndNestedHelpersCannotExtendIt() {
		System.clearProperty("ffb.browser.timing");
		BrowserRequestTiming.Request queued = timing.queued();
		nanos.set(5_000_000_000L); // Queue wait consumes no worker allowance.
		assertNull(timing.budget());
		assertThrows(IllegalStateException.class, () -> {
			try (BrowserRequestTiming.Scope outer = timing.handling(queued)) {
				BrowserRequestTiming.Budget budget = timing.budget();
				assertEquals(2000, budget.allowanceMillis(3000, 0));
				nanos.addAndGet(1_500_000_000L);
				try (BrowserRequestTiming.Scope nested = timing.handling(timing.queued())) {
					assertSame(budget, timing.budget());
					assertEquals(450, budget.allowanceMillis(1500, 50));
					nanos.addAndGet(449_500_001L);
					assertEquals(0, budget.allowanceMillis(500, 50));
				}
				assertSame(budget, timing.budget());
				throw new IllegalStateException("unwind");
			}
		});
		assertNull(timing.budget());
		assertTrue(lines.isEmpty());
	}

	@Test void fullTaskMeasurementIncludesLoggingAndObservesOverrunEvenWhenOutputFails() {
		List<BrowserRequestTiming.TaskMeasurement> measurements = new ArrayList<>();
		BrowserRequestTiming slowOutput = new BrowserRequestTiming(nanos::get, clock, line -> {
			assertNotNull(timing.budget());
			nanos.addAndGet(100_000_000);
			throw new IllegalStateException("optional log sink failure");
		});
		try (BrowserRequestTiming.Scope scope = slowOutput.handling(slowOutput.queued(), measurements::add)) {
			slowOutput.selectRequest(action());
			nanos.addAndGet(1_950_000_000L);
		}
		assertEquals(2_050_000_000L, measurements.getFirst().executionNanos());
		assertTrue(measurements.getFirst().overrun());
		assertNull(timing.budget());
	}

	@Test void publicationCatchUpGetsAFreshMeasuredControlBudgetAfterAnOverrun() {
		FantasyFootballServer server = mock(FantasyFootballServer.class);
		ServerCommunication communication = mock(ServerCommunication.class);
		List<Runnable> queue = new ArrayList<>();
		when(server.getCommunication()).thenReturn(communication);
		when(communication.execute(any(Runnable.class))).thenAnswer(call -> { queue.add(call.getArgument(0)); return true; });
		BrowserMatchTransport transport = new BrowserMatchTransport(server, timing);
		try {
			BrowserProtocol protocol = mock(BrowserProtocol.class);
			when(protocol.hasPendingPublications()).thenReturn(true);
			org.mockito.Mockito.doAnswer(call -> {
				assertEquals(BrowserRequestTiming.REQUEST_BUDGET_NANOS, timing.budget().remainingNanos());
				nanos.addAndGet(5_000_000); return null;
			}).when(protocol).retryPublications();
			transport.submit(() -> {
				nanos.addAndGet(2_100_000_000L);
				transport.queuePublicationRetry(protocol); transport.queuePublicationRetry(protocol);
				assertEquals(0, timing.budget().remainingNanos());
			}, () -> { });
			queue.removeFirst().run();
			assertEquals(1, queue.size()); queue.removeFirst().run();
			JsonArray tasks = transport.getMetrics().toJson().get("workerTasks").asArray();
			assertEquals(1, tasks.get(0).asObject().getLong("overruns", -1));
			assertEquals(1, tasks.get(1).asObject().getLong("count", -1));
			assertEquals(5_000_000, tasks.get(1).asObject().getLong("executionNanos", -1));
		} finally { transport.destroy(); }
	}

	@Test void controlAndIngressMetricsIncludeFullTaskAndCleanupWithoutCorrelation() {
		System.clearProperty("ffb.browser.timing");
		FantasyFootballServer server = mock(FantasyFootballServer.class);
		ServerCommunication communication = mock(ServerCommunication.class);
		List<Runnable> queue = new ArrayList<>();
		when(server.getCommunication()).thenReturn(communication);
		when(communication.execute(any(Runnable.class))).thenAnswer(call -> { queue.add(call.getArgument(0)); return true; });
		BrowserMatchTransport transport = new BrowserMatchTransport(server, timing);
		try {
			BrowserProtocol protocol = mock(BrowserProtocol.class);
			org.mockito.Mockito.doAnswer(call -> { assertNotNull(timing.budget()); nanos.addAndGet(3_000_000); return null; }).when(protocol).expireDecisions();
			transport.queueDecisionCheck(protocol);
			transport.submitControl(() -> { assertNotNull(timing.budget()); nanos.addAndGet(2_100_000_000L); }, () -> { });
			transport.submit(() -> { nanos.addAndGet(4_000_000); }, () -> { });
			nanos.addAndGet(7_000_000);
			queue.forEach(Runnable::run);
			JsonArray tasks = transport.getMetrics().toJson().get("workerTasks").asArray();
			assertEquals(1, tasks.get(0).asObject().getLong("count", -1));
			assertEquals(4_000_000, tasks.get(0).asObject().getLong("executionNanos", -1));
			assertEquals(1, tasks.get(1).asObject().getLong("overruns", -1));
			assertEquals(7_000_000, tasks.get(2).asObject().getLong("queueNanos", -1));
			assertEquals(3_000_000, tasks.get(2).asObject().getLong("executionNanos", -1));
			assertNull(timing.budget());
			assertTrue(lines.isEmpty());
		} finally { transport.destroy(); }
	}

	@Test void diagnosticOutputFailureDoesNotEscapeOrContaminateTheNextRequest() {
		BrowserRequestTiming broken = new BrowserRequestTiming(nanos::get, line -> { throw new IllegalStateException("sink unavailable"); });
		try (BrowserRequestTiming.Scope work = broken.handling(broken.queued())) { broken.selectRequest(action()); }
		try (BrowserRequestTiming.Scope work = timing.handling(timing.queued())) { }
		assertTrue(lines.isEmpty());
	}

	@Test void adapterSelectsReadOnlyRequestsAfterEnvelopeVersionCheckAndPreservesReply() throws SQLException {
		V2MatchAccess access = mock(V2MatchAccess.class);
		when(access.require(any(), any())).thenThrow(new MatchService.Failure("NOT_FOUND"));
		BrowserV2Adapter adapter = new BrowserV2Adapter(mock(com.fumbbl.ffb.server.match.V2PrincipalAuthenticator.class), access, null, null, null, null);
		BrowserConnection connection = mock(BrowserConnection.class);
		JsonObject request = new JsonObject().add("version", 1).add("type", "routePreview")
			.add("requestId", "timed-preview").add("matchId", MATCH).add("expectedRevision", 3)
			.add("waypoints", new JsonArray().add(new JsonObject().add("x", 1).add("y", 2)));
		try (BrowserRequestTiming.Scope work = timing.handling(timing.queued())) { adapter.receive(connection, request.toString()); }
		assertTrue(lines.isEmpty());
		request.set("version", 2);
		try (BrowserRequestTiming.Scope work = timing.handling(timing.queued())) { adapter.receive(connection, request.toString()); }
		assertEquals(1, lines.size());
		JsonObject event = JsonObject.readFrom(lines.get(0).substring("FFB_BROWSER_TIMING ".length()));
		assertEquals("routePreview", event.getString("requestType", null));
		assertEquals("read", event.getString("operation", null));
		org.mockito.Mockito.verify(connection).send("{\"type\":\"error\",\"requestId\":\"timed-preview\",\"code\":\"NOT_FOUND\",\"version\":2}");
	}

	@Test void transportMeasuresQueueAndV2SelectsRequestsWithoutChangingTheReply() throws Exception {
		FantasyFootballServer server = mock(FantasyFootballServer.class);
		ServerCommunication communication = mock(ServerCommunication.class);
		List<Runnable> queued = new ArrayList<>();
		when(server.getCommunication()).thenReturn(communication);
		when(communication.execute(any(Runnable.class))).thenAnswer(call -> { queued.add(call.getArgument(0)); return true; });
		V2MatchAccess access = mock(V2MatchAccess.class);
		when(access.require(any(), any())).thenThrow(new MatchService.Failure("NOT_FOUND"));
		BrowserV2Adapter adapter = new BrowserV2Adapter(mock(com.fumbbl.ffb.server.match.V2PrincipalAuthenticator.class), access, null, null, null, null);
		BrowserConnection connection = mock(BrowserConnection.class);
		try {
			BrowserMatchTransport transport = new BrowserMatchTransport(server, timing);
			try {
				assertTrue(transport.submit(() -> {
					nanos.addAndGet(3000000);
					adapter.receive(connection, action().set("version", 2).toString());
				}, () -> { throw new AssertionError("Unexpected rejection"); }));
				assertTrue(lines.isEmpty());
				nanos.set(7000000);
				queued.get(0).run();
				assertEquals(7.0, event().get("queueWaitMs").asDouble());
				assertEquals(10.0, event().get("totalMs").asDouble());
				org.mockito.Mockito.verify(connection).send("{\"type\":\"error\",\"requestId\":\"timed-action\",\"code\":\"NOT_FOUND\",\"version\":2}");
			} finally { transport.destroy(); }
		} finally { assertEquals(1, lines.size()); }
	}

	private JsonObject event() {
		assertEquals(1, lines.size());
		assertTrue(lines.get(0).startsWith("FFB_BROWSER_TIMING "));
		JsonObject event = JsonObject.readFrom(lines.get(0).substring("FFB_BROWSER_TIMING ".length()));
		assertEquals("timed-action", event.getString("requestId", null));
		assertEquals("setup", event.getString("requestType", null));
		assertEquals("action", event.getString("operation", null));
		return event;
	}
	private JsonObject action() {
		return new JsonObject().add("version", 1).add("type", "setup").add("operation", "action").add("requestId", "timed-action")
			.add("matchId", MATCH).add("expectedRevision", 3).add("actionId", "server-action");
	}
}
