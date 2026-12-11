package com.fumbbl.ffb.test;

import com.fumbbl.ffb.server.match.CompactSessionFixture;
import com.fumbbl.ffb.server.match.SetupSession;

import com.eclipsesource.json.JsonObject;
import com.eclipsesource.json.JsonValue;
import com.fumbbl.ffb.server.match.MatchDocument;
import com.fumbbl.ffb.server.match.MatchService;

import java.lang.reflect.Field;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RecoverySessionTest {
	@Test void restoresPrivateCoinPromptWithoutExposingItToSpectators() throws Exception {
		var session = new SetupSessionTest().session(11);
		var acting = SetupSessionFixtureState.actingView(session);
		var restored = session.restart();
		assertEquals(acting, SetupSessionFixtureState.actingView(restored));
		assertEquals("coin", restored.spectatorView().getString("decisionKind", null));
		assertTrue(restored.spectatorView().get("prompt").isNull());
	}

	@Test void activeMovementForecastRestoresFromNativeStateAndStaysOutOfRecordedViews() throws Exception {
		SetupSessionTest fixtures = new SetupSessionTest();
		java.lang.reflect.Method ready = SetupSessionTest.class.getDeclaredMethod("readySession", boolean.class);
		ready.setAccessible(true);
		CompactSessionFixture current = (CompactSessionFixture) ready.invoke(fixtures, true);
		Field stateField = SetupSession.class.getDeclaredField("state"); stateField.setAccessible(true);
		com.fumbbl.ffb.server.GameState nativeState = (com.fumbbl.ffb.server.GameState) stateField.get(current.engine());
		TestRolls.on(nativeState).general(1, 1, 4, 4, 3, 3, 3);
		JsonObject initial = SetupSessionFixtureState.actingView(current);
		JsonObject kick = null;
		for (com.eclipsesource.json.JsonValue value : initial.get("actions").asArray())
			if ("kickoff".equals(value.asObject().getString("kind", null)) && value.asObject().get("target").asObject().getInt("y", -1) == 7
				&& (value.asObject().get("target").asObject().getInt("x", -1) == 6 || value.asObject().get("target").asObject().getInt("x", -1) == 19)) { kick = value.asObject(); break; }
		assertTrue(kick != null);
		submitAction(current, kick, "kick");
		assertEquals("REGULAR", view(current, "home").getString("turnMode", null));
		JsonObject select = null;
		for (com.eclipsesource.json.JsonValue value : SetupSessionFixtureState.actingView(current).get("actions").asArray())
			if ("select".equals(value.asObject().getString("kind", null))) { select = value.asObject(); break; }
		assertTrue(select != null);
		submitAction(current, select, "select");
		JsonObject acting = SetupSessionFixtureState.actingView(current);
		assertTrue(acting.get("movementForecast") != null);
		assertEquals(acting, SetupSessionFixtureState.actingView(current.restart()));
		for (JsonValue value : current.transcriptPage(0, 8).get("records").asArray())
			assertTrue(value.asObject().get("state").asObject().get("movementForecast") == null);
	}
	private void submitAction(CompactSessionFixture session, JsonObject action, String requestId) {
		JsonObject snapshot = view(session, "home");
		assertEquals("ACCEPTED", session.apply(action.getString("actor", null), new JsonObject().add("operation", "action")
			.add("requestId", requestId).add("expectedRevision", snapshot.get("revision")).add("actionId", action.get("id"))).getString("code", null));
	}
	@Test void retiredRecoveryEnvelopeIsRejectedEvenWithAValidChecksum() throws Exception {
		var current = new SetupSessionTest().session(11);
		var retired = JsonObject.readFrom(current.snapshot()).remove("snapshotVersion")
			.add("recoveryVersion", 7).add("runtimeVersion", "legacy");
		assertThrows(IllegalArgumentException.class, () -> current.restore(signed(retired)));
	}

	@Test void compactBoundaryRebuildsBothCoachViewsAndRejectsAMismatchedRecordedRevision() throws Exception {
		var original = new SetupSessionTest().session(11);
		var restored = original.restart();
		assertEquals(view(original, "home"), view(restored, "home"));
		assertEquals(view(original, "away"), view(restored, "away"));
		var tampered = JsonObject.readFrom(original.snapshot());
		tampered.get("recordedView").asObject().set("revision", 123);
		assertThrows(IllegalArgumentException.class, () -> original.restore(tampered.toString()));
	}

	@Test void prematchAndPlacementRestoreBothViewsAndCommittedRetryWithoutConsumingDice() throws Exception {
		CompactSessionFixture fixture = new SetupSessionTest().session(11);
		Field field = SetupSession.class.getDeclaredField("document"); field.setAccessible(true);
		MatchDocument document = (MatchDocument) field.get(fixture.engine());
		TestServer server = new TestServer();
		CompactSessionFixture original = new CompactSessionFixture(server.getServer(), document, -3, false, false);
		for (int decision = 0; decision < 2; decision++) {
			CompactSessionFixture restored = restore(server, document, original);
			JsonObject view = SetupSessionFixtureState.actingView(original);
			JsonObject prompt = view.get("prompt").asObject();
			JsonObject request = new JsonObject().add("operation", "choice").add("requestId", "choice" + decision)
				.add("expectedRevision", view.get("revision")).add("promptId", prompt.get("id"))
				.add("optionId", decision == 0 ? "heads" : "receive");
			String role = view.get("actor").asString();
			assertEquals(original.apply(role, request), restored.apply(role, request));
			// Separate live executions have different elapsed times in model and log.
			// Restoration itself below still compares every field exactly.
			JsonObject continued = JsonObject.readFrom(original.snapshot());
			JsonObject continuedRestored = JsonObject.readFrom(restored.snapshot());
			for (JsonObject payload : new JsonObject[] {continued, continuedRestored}) {
				removeElapsed(payload);
				payload.remove("historyBoundary").remove("lastRecordTime");
			}
			compare(continued, continuedRestored, "continued");
			CompactSessionFixture after = restore(server, document, original);
			String beforeRetry = after.snapshot();
			assertTrue(after.apply(role, request).getBoolean("duplicate", false));
			assertEquals(beforeRetry, after.snapshot());
		}
		assertEquals("SETUP", view(original, "home").getString("phase", null));
		restore(server, document, original);
	}

	@Test void badSnapshotVersionUnknownFieldsAndInconsistentRevisionAreRejected() throws Exception {
		var fixture = new SetupSessionTest().session(11);
		String snapshot = fixture.snapshot();
		for (String invalid : new String[] { "{}",
			JsonObject.readFrom(snapshot).set("snapshotVersion", 99).toString(),
			JsonObject.readFrom(snapshot).set("engineVersion", "unknown").toString(),
			JsonObject.readFrom(snapshot).add("futureSemantics", true).toString(),
			JsonObject.readFrom(snapshot).set("revision", 123).toString() }) {
			assertThrows(IllegalArgumentException.class, () -> fixture.restore(invalid));
		}
	}

	@Test void currentCheckpointRestoresMutualConsentAndRebasesOnlyThePausedTurnClock() throws Exception {
		CompactSessionFixture seed = new SetupSessionTest().session(11);
		Field field = SetupSession.class.getDeclaredField("document"); field.setAccessible(true);
		MatchDocument document = (MatchDocument) field.get(seed.engine());
		TestServer server = new TestServer();
		CompactSessionFixture session = new CompactSessionFixture(server.getServer(), document, -9, true, true);
		session.startSaveResumeRetention(1000L);
		Field state = SetupSession.class.getDeclaredField("state"); state.setAccessible(true);
		((com.fumbbl.ffb.server.GameState) state.get(session.engine())).setTurnTimeStarted(100L);
		JsonObject view = view(session, "home");
		JsonObject request = save(view, "save-request", "saveRequest", null);
		assertEquals("ACCEPTED", session.saveResume("home", request, 2000L).getString("code", null));
		JsonObject payload = JsonObject.readFrom(session.snapshot());
		assertEquals(3, payload.getInt("snapshotVersion", -1));
		String proposal = payload.get("saveResume").asObject().get("proposal").asObject().getString("id", null);
		JsonObject homeStatus = session.decorateSaveResumeState(view(session, "home")).get("saveResume").asObject();
		JsonObject awayStatus = session.decorateSaveResumeState(view(session, "away")).get("saveResume").asObject();
		JsonObject spectatorStatus = session.decorateSaveResumeState(session.spectatorView()).get("saveResume").asObject();
		assertEquals(proposal, homeStatus.getString("proposalId", null));
		assertEquals(homeStatus, awayStatus);
		assertEquals(homeStatus.get("status"), spectatorStatus.get("status"));
		assertEquals(homeStatus.get("proposer"), spectatorStatus.get("proposer"));
		assertEquals(homeStatus.get("expiresAt"), spectatorStatus.get("expiresAt"));
		assertFalse(spectatorStatus.names().contains("proposalId"));
		JsonObject replay = session.transcriptPage(0, 1).get("records").asArray().get(0).asObject().get("state").asObject();
		assertFalse(replay.names().contains("saveResume"));
		JsonObject accept = save(view, "save-accept", "saveAccept", proposal);
		assertEquals("ACCEPTED", session.saveResume("away", accept, 2100L).getString("code", null));
		String suspended = session.snapshot();
		CompactSessionFixture restored = session.restore(suspended);
		assertEquals(suspended, restored.snapshot());
		assertEquals("MATCH_SUSPENDED", assertThrows(MatchService.Failure.class,
			() -> restored.apply(view.getString("actor", null), JsonObject.readFrom(request.toString()).set("requestId", "blocked"))).code);
		JsonObject resume = save(view, "resume-request", "resumeRequest", null);
		assertEquals("ACCEPTED", restored.saveResume("away", resume, 3000L).getString("code", null));
		String resumeProposal = JsonObject.readFrom(restored.snapshot()).get("saveResume").asObject().get("proposal").asObject().getString("id", null);
		JsonObject resumeAccept = save(view, "resume-accept", "resumeAccept", resumeProposal);
		assertEquals("ACCEPTED", restored.saveResume("home", resumeAccept, 5100L).getString("code", null));
		assertEquals(3100L, ((com.fumbbl.ffb.server.GameState) state.get(restored.engine())).getTurnTimeStarted());
		String after = restored.snapshot();
		assertTrue(restored.saveResume("home", resumeAccept, 5200L).getBoolean("duplicate", false));
		assertEquals(after, restored.snapshot());
	}

	private String signed(JsonObject payload) throws Exception {
		byte[] bytes = java.security.MessageDigest.getInstance("SHA-256").digest(payload.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
		StringBuilder checksum = new StringBuilder(); for (byte value : bytes) checksum.append(String.format("%02x", value & 255));
		return new JsonObject().add("payload", payload).add("sha256", checksum.toString()).toString();
	}
	private JsonObject save(JsonObject view, String requestId, String operation, String proposalId) {
		JsonObject request = new JsonObject().add("version", 1).add("type", "setup").add("requestId", requestId)
			.add("operation", operation).add("matchId", view.get("matchId")).add("expectedRevision", view.get("revision"));
		if (proposalId != null) request.add("proposalId", proposalId);
		return request;
	}

	private CompactSessionFixture restore(TestServer server, MatchDocument document, CompactSessionFixture original) {
		CompactSessionFixture restored = original.restart();
		assertEquals(view(original, "home"), view(restored, "home"));
		assertEquals(view(original, "away"), view(restored, "away"));
		assertArtifact(original, restored);
		return restored;
	}

	private JsonObject view(CompactSessionFixture session, String role) {
		return session.reply("inspect", "ACCEPTED", false, role).get("state").asObject();
	}

	private void assertArtifact(CompactSessionFixture original, CompactSessionFixture restored) {
		assertEquals(original.snapshot(), restored.snapshot());
	}
	private void compare(com.eclipsesource.json.JsonValue a, com.eclipsesource.json.JsonValue b, String path) {
		if (a.isObject() && b.isObject()) {
			assertEquals(a.asObject().names(), b.asObject().names(), path);
			for (String key : a.asObject().names()) compare(a.asObject().get(key), b.asObject().get(key), path + "/" + key);
		} else if (a.isArray() && b.isArray()) {
			assertEquals(a.asArray().size(), b.asArray().size(), path);
			for (int i = 0; i < a.asArray().size(); i++) compare(a.asArray().get(i), b.asArray().get(i), path + "/" + i);
		} else assertTrue(a.equals(b), path);
	}
	private void removeElapsed(com.eclipsesource.json.JsonValue value) {
		if (value.isObject()) {
			value.asObject().remove("gameTime");
			if (value.asObject().get("revision") != null && value.asObject().get("kind") != null) value.asObject().remove("at");
			for (com.eclipsesource.json.JsonObject.Member member : value.asObject()) removeElapsed(member.getValue());
		} else if (value.isArray()) for (com.eclipsesource.json.JsonValue item : value.asArray()) removeElapsed(item);
	}
}
