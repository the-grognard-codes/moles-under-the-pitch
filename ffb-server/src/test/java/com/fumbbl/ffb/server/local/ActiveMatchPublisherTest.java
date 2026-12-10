package com.fumbbl.ffb.server.local;

import com.fumbbl.ffb.server.CoachParityVerifier;
import com.fumbbl.ffb.server.match.ApplicationScope;
import com.fumbbl.ffb.server.match.AuthenticatedPrincipal;
import com.fumbbl.ffb.server.match.CoachChange;
import com.fumbbl.ffb.server.match.MatchMembershipRepository;
import com.fumbbl.ffb.server.match.MatchService;
import com.fumbbl.ffb.server.match.PublicMatchView;
import com.fumbbl.ffb.server.match.SetupApplication;
import com.fumbbl.ffb.server.match.V2MatchAccess;
import com.fumbbl.ffb.server.match.V2PrincipalDirectory;

import com.eclipsesource.json.JsonArray;
import com.eclipsesource.json.JsonObject;
import com.eclipsesource.json.JsonValue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

class ActiveMatchPublisherTest {
	@Test void browserAppliesEveryEncodedMoveToTheServerRoleView(@TempDir Path scratch) throws Exception {
		Path root = Path.of("").toAbsolutePath();
		if (!Files.exists(root.resolve("browser-client"))) root = root.getParent();
		JsonArray fixtures = JsonArray.readFrom(Files.readString(root.resolve("browser-client/test/fixtures/manual-skill-rerolls.json")));
		JsonArray journeys = new JsonArray();
		for (JsonValue fixture : fixtures) {
			JsonArray frames = fixture.asObject().get("frames").asArray();
			JsonObject initial = frames.get(0).asObject();
			int first = initial.get("state").asObject().getInt("revision", -1);
			JsonArray moves = new JsonArray();
			journeys.add(new JsonObject().add("baseline", initial.get("records").asArray().get(first)).add("moves", moves));
			SetupApplication setup = mock(SetupApplication.class);
			for (int index = 1; index < frames.size(); index++) {
				JsonObject frame = frames.get(index).asObject();
				JsonObject view = frame.get("state").asObject();
				String match = view.getString("matchId", "");
				int revision = view.getInt("revision", -1);
				JsonArray history = frame.get("records").asArray();
				JsonObject pair = new JsonObject().add("formatVersion", 2).add("from", revision - 1).add("next", revision + 1)
					.add("records", new JsonArray().add(history.get(revision - 1)).add(history.get(revision)));
				when(setup.coachChange(match, revision)).thenReturn(CoachChange.fromTranscript(match, revision, pair));
				LiveMatchTranscript delivery = new LiveMatchTranscript(setup, match, view);
				JsonObject publicView = new PublicMatchView().live(view, "spectator");
				moves.add(new JsonObject().add("spectator", JsonObject.readFrom(delivery.spectatorChange(publicView))).add("publicView", publicView)
					.add("record", JsonObject.readFrom(delivery.publicRecord()))
					.add("offer", delivery.offer(new JsonObject().add("requestId", "move"), view))
					.add("expected", view).add("recorded", history.get(revision)));
			}
		}
		new CoachParityVerifier().verify(new JsonObject().add("journeys", journeys), scratch);
	}

	@Test void coachesShareOneCommittedRecordButEachReceivesTheirOwnOfferAndCorrelation() throws Exception {
		SetupApplication setup = mock(SetupApplication.class);
		V2MatchAccess access = mock(V2MatchAccess.class);
		new PublicationTestGrants().allow(access, target -> "away");
		ActiveMatchPublisher publisher = new ActiveMatchPublisher(access, setup);
		BrowserConnection actor = mock(BrowserConnection.class), waiting = mock(BrowserConnection.class);
		publisher.enrollPlayer(waiting, mock(AuthenticatedPrincipal.class), "match");
		when(setup.supportsCoachChanges("match")).thenReturn(true);
		publisher.enableCoachChanges(waiting);
		assertTrue(publisher.enrollCoachChanges(waiting, "match"));
		JsonObject previous = new JsonObject().add("revision", 0).add("matchId", "match").add("players", new JsonArray());
		JsonObject current = new JsonObject(previous).set("revision", 1);
		when(setup.coachChange("match", 1)).thenReturn(CoachChange.fromTranscript("match", 1, new JsonObject().add("from", 0).add("next", 2).add("formatVersion", 2)
			.add("records", new JsonArray().add(new JsonObject().add("state", previous)).add(new JsonObject().add("state", current)))));
		JsonObject home = new JsonObject(current).add("callerRole", "home").add("actions", new JsonArray().add("home-only"));
		JsonObject away = new JsonObject(current).add("callerRole", "away").add("actions", new JsonArray().add("away-only"));
		when(setup.residentPublication("match", "away", false)).thenReturn(new JsonObject().add("state", away));
		LiveMatchTranscript transcript = publisher.transcript("match", home);
		publisher.sendCoachChange(actor, new JsonObject().add("requestId", "own-request").add("state", home), transcript, () -> { });
		publisher.publish("match", actor, home, transcript);
		ArgumentCaptor<String> record = ArgumentCaptor.forClass(String.class), offer = ArgumentCaptor.forClass(String.class);
		verify(actor).sendWithOptionalPredecessor(record.capture(), offer.capture());
		verify(waiting).sendWithOptionalPredecessor(record.capture(), offer.capture());
		assertEquals(record.getAllValues().getFirst(), record.getValue());
		assertNotNull(record.getValue());
		assertFalse(record.getValue().contains("-only"));
		assertEquals("own-request", JsonObject.readFrom(offer.getAllValues().getFirst()).getString("requestId", null));
		assertTrue(offer.getAllValues().getFirst().contains("home-only"));
		assertTrue(offer.getValue().contains("away-only") && !offer.getValue().contains("home-only"));
		assertEquals(JsonValue.NULL, JsonObject.readFrom(offer.getValue()).get("requestId"));
		verify(setup).coachChange("match", 1);
		verify(setup, never()).publishedState("match", "away", false);
	}

	@Test void spectatorsSharePublicSetupChangesAndReauthorizeAfterDeferralAndRejoin() throws Exception {
		V2MatchAccess access = mock(V2MatchAccess.class);
		new PublicationTestGrants().allow(access, target -> "spectator");
		SetupApplication setup = mock(SetupApplication.class);
		when(setup.supportsSpectatorChanges("match")).thenReturn(true);
		JsonObject previous = new JsonObject().add("matchId", "match").add("revision", 0);
		JsonObject current = new JsonObject(previous).set("revision", 1).add("actor", "home").add("decisionKind", "setup");
		JsonObject record = new JsonObject().add("state", current).add("native", new JsonArray().add("splash-cue"));
		when(setup.coachChange("match", 1)).thenReturn(CoachChange.fromTranscript("match", 1, new JsonObject().add("formatVersion", 2).add("from", 0).add("next", 2)
			.add("records", new JsonArray().add(new JsonObject().add("state", previous)).add(record))));
		when(setup.spectatorView("match")).thenReturn(previous);
		ActiveMatchPublisher publisher = new ActiveMatchPublisher(access, setup);
		BrowserConnection first = mock(BrowserConnection.class), second = mock(BrowserConnection.class), legacy = mock(BrowserConnection.class);
		AuthenticatedPrincipal principal = mock(AuthenticatedPrincipal.class);
		for (var socket : List.of(first, second)) {
			publisher.liveTranscript(socket, true);
			assertTrue(publisher.watch(socket, principal, "match", "watch", true).getBoolean("spectatorChanges", false));
		}
		publisher.watch(legacy, principal, "match", "watch");
		JsonObject coach = new JsonObject(current).add("savedFormations", new JsonArray().add("private-lineup"));
		publisher.publish("match", null, coach);
		ArgumentCaptor<String> frame = ArgumentCaptor.forClass(String.class);
		verify(first).send(frame.capture());
		verify(second).send(frame.capture());
		assertSame(frame.getAllValues().getFirst(), frame.getValue());
		assertTrue(frame.getValue().contains("spectatorChange") && frame.getValue().contains("decisionKind") && frame.getValue().contains("splash-cue"));
		assertFalse(frame.getValue().contains("private-lineup"));
		verify(legacy).send(frame.capture());
		assertEquals("setupState", JsonObject.readFrom(frame.getValue()).getString("type", ""));
		verify(setup).coachChange("match", 1);
		clearInvocations(first, second);
		doThrow(new SQLException("temporarily unavailable")).when(access).publication(any(), any(), any());
		publisher.publish("match", null, coach);
		assertTrue(publisher.hasPending());
		verifyNoInteractions(first, second);
		reset(access);
		new PublicationTestGrants().allow(access, target -> null);
		publisher.retryPublications();
		verify(first).send(frame.capture());
		assertEquals("VIEW_UNAVAILABLE", JsonObject.readFrom(frame.getValue()).getString("code", ""));
		assertEquals(0, publisher.spectatorCount("match"));
		reset(access);
		new PublicationTestGrants().allow(access, target -> "spectator");
		publisher.watch(first, principal, "match", "rejoin", true);
		publisher.publish("match", null, coach);
		verify(first, times(2)).send(frame.capture());
		assertEquals("spectatorChange", JsonObject.readFrom(frame.getValue()).getString("type", ""));
	}

	@Test void missingChangeRequestsOneRepairPerCapableSpectator() throws Exception {
		assertSpectatorRepair(false);
	}

	@Test void oversizedChangeRequestsOneRepairPerCapableSpectator() throws Exception {
		assertSpectatorRepair(true);
	}

	private void assertSpectatorRepair(boolean oversized) throws Exception {
		V2MatchAccess access = mock(V2MatchAccess.class);
		new PublicationTestGrants().allow(access, target -> "spectator");
		SetupApplication setup = mock(SetupApplication.class);
		when(setup.supportsSpectatorChanges("match")).thenReturn(true);
		JsonObject view = new JsonObject().add("matchId", "match").add("revision", 1);
		if (oversized) {
			when(setup.coachChange("match", 1)).thenReturn(new CoachChange(new JsonObject(), new JsonObject(view)));
			view.add("homeTeamName", "x".repeat(BrowserMatchTransport.MAX_LIVE_TRANSCRIPT_BYTES));
		}
		when(setup.spectatorView("match")).thenReturn(view);
		ActiveMatchPublisher publisher = new ActiveMatchPublisher(access, setup);
		BrowserConnection first = mock(BrowserConnection.class), second = mock(BrowserConnection.class), legacy = mock(BrowserConnection.class);
		AuthenticatedPrincipal principal = mock(AuthenticatedPrincipal.class);
		for (BrowserConnection socket : List.of(first, second)) {
			publisher.liveTranscript(socket, true);
			assertTrue(publisher.watch(socket, principal, "match", "watch", true).getBoolean("spectatorChanges", false));
		}
		publisher.watch(legacy, principal, "match", "watch");
		publisher.publish("match", null, view);
		for (BrowserConnection socket : List.of(first, second)) {
			ArgumentCaptor<String> frame = ArgumentCaptor.forClass(String.class);
			verify(socket).send(frame.capture());
			JsonObject message = JsonObject.readFrom(frame.getValue());
			assertEquals("publicationDelayed", message.getString("type", ""));
			assertEquals("STATE", message.getString("family", ""));
			verifyNoMoreInteractions(socket);
		}
		ArgumentCaptor<String> frame = ArgumentCaptor.forClass(String.class);
		verify(legacy).send(frame.capture());
		assertEquals("setupState", JsonObject.readFrom(frame.getValue()).getString("type", ""));
		verifyNoMoreInteractions(legacy);
		verify(setup).coachChange("match", 1);
	}

	@Test void deferredTerminalRepairChecksAccessOnEachPageUntilTheFinalOffer() throws Exception {
		V2MatchAccess access = mock(V2MatchAccess.class);
		SetupApplication setup = mock(SetupApplication.class);
		when(setup.supportsSpectatorChanges("match")).thenReturn(true);
		when(setup.spectatorView("match")).thenReturn(new JsonObject());
		AuthenticatedPrincipal principal = mock(AuthenticatedPrincipal.class);
		BrowserConnection socket = mock(BrowserConnection.class);
		ActiveMatchPublisher publisher = new ActiveMatchPublisher(access, setup);
		publisher.liveTranscript(socket, true);
		publisher.watch(socket, principal, "match", "watch", true);
		JsonObject terminal = new JsonObject().add("matchId", "match").add("revision", 42).add("phase", "FULL_TIME");
		doThrow(new SQLException("unavailable")).when(access).publication(any(), any(), any());
		publisher.publish("match", null, terminal);
		assertTrue(publisher.hasPending());
		JsonObject page = new JsonObject().add("records", new JsonArray().add(new JsonObject().add("state", terminal)));
		when(setup.transcriptPage("match", 42, 1)).thenReturn(page);
		reset(access);
		new PublicationTestGrants().allow(access, target -> "spectator");
		JsonObject response = publisher.watch(socket, principal, "match", "repair", true);
		verify(access).spectatorTranscript(principal, "match");
		verify(access, never()).spectatorSnapshot(any(), any());
		assertEquals("spectator", response.get("state").asObject().getString("callerRole", ""));
		assertEquals(42, response.get("state").asObject().getInt("revision", -1));
		when(setup.repairPage(eq(33), any())).thenReturn(new JsonObject().add("offer", JsonValue.NULL));
		publisher.sendWatchSnapshot(socket, "match", response, 33);
		assertEquals(1, publisher.spectatorCount("match"));
		var last = publisher.watch(socket, principal, "match", "last-page", true);
		verify(access, times(2)).spectatorTranscript(principal, "match");
		when(setup.repairPage(eq(41), any())).thenReturn(new JsonObject().add("offer", new JsonObject()));
		publisher.sendWatchSnapshot(socket, "match", last, 41);
		publisher.retryPublications();
		assertFalse(publisher.hasPending());
		assertEquals(0, publisher.spectatorCount("match"));
	}

	@Test void deferredTerminalRepairRejectsInvalidRecordsAndReleasesTheViewer() throws Exception {
		JsonObject wrongMatch = new JsonObject().add("matchId", "other").add("revision", 42).add("phase", "FULL_TIME");
		List<JsonArray> invalidRecords = List.of(new JsonArray(), new JsonArray().add(new JsonObject()),
			new JsonArray().add(new JsonObject().add("state", "invalid")), new JsonArray().add(new JsonObject().add("state", wrongMatch)));
		for (JsonArray records : invalidRecords) {
			V2MatchAccess access = mock(V2MatchAccess.class);
			SetupApplication setup = mock(SetupApplication.class);
			when(setup.supportsSpectatorChanges("match")).thenReturn(true);
			when(setup.spectatorView("match")).thenReturn(new JsonObject());
			when(setup.transcriptPage("match", 42, 1)).thenReturn(new JsonObject().add("records", records));
			AuthenticatedPrincipal principal = mock(AuthenticatedPrincipal.class);
			BrowserConnection socket = mock(BrowserConnection.class);
			ActiveMatchPublisher publisher = new ActiveMatchPublisher(access, setup);
			publisher.liveTranscript(socket, true);
			publisher.watch(socket, principal, "match", "watch", true);
			doThrow(new SQLException("unavailable")).when(access).publication(any(), any(), any());
			publisher.publish("match", null, new JsonObject().add("matchId", "match").add("revision", 42).add("phase", "FULL_TIME"));

			MatchService.Failure failure = assertThrows(MatchService.Failure.class,
				() -> publisher.watch(socket, principal, "match", "repair", true));
			assertEquals("VIEW_UNAVAILABLE", failure.code);
			assertEquals(0, publisher.spectatorCount("match"));
			verify(access).spectatorTranscript(principal, "match");
			verifyNoInteractions(socket);
		}
	}

	@Test void measuresPublicationToTwoCoachesAndThreeSpectators() throws Exception {
		Path fixture = Path.of("../browser-client/test/fixtures/manual-skill-rerolls.json");
		JsonObject frame = JsonArray.readFrom(Files.readString(fixture)).get(0).asObject().get("frames").asArray().get(1).asObject();
		JsonObject view = frame.get("state").asObject();
		String match = view.getString("matchId", "");
		int revision = view.getInt("revision", -1);
		JsonArray records = frame.get("records").asArray();
		JsonObject page = new JsonObject().add("formatVersion", 2).add("from", revision - 1).add("next", revision + 1)
			.add("records", new JsonArray().add(records.get(revision - 1)).add(records.get(revision)));
		SetupApplication setup = mock(SetupApplication.class);
		when(setup.coachChange(match, revision)).thenReturn(CoachChange.fromTranscript(match, revision, page));
		when(setup.spectatorView(match)).thenReturn(view);
		when(setup.supportsCoachChanges(match)).thenReturn(true);
		when(setup.supportsSpectatorChanges(match)).thenReturn(true);
		V2MatchAccess access = mock(V2MatchAccess.class);
		AuthenticatedPrincipal home = mock(AuthenticatedPrincipal.class), away = mock(AuthenticatedPrincipal.class);
		new PublicationTestGrants().allow(access, target -> target.principal() == home ? "home" : target.principal() == away ? "away" : "spectator");
		ActiveMatchPublisher publisher = new ActiveMatchPublisher(access, setup);
		List<MeasuredConnection> sockets = new ArrayList<>();
		for (var principal : List.of(home, away)) {
			String role = principal == home ? "home" : "away";
			when(setup.residentPublication(match, role, false)).thenReturn(new JsonObject().add("state", new JsonObject(view).set("callerRole", role)));
			MeasuredConnection socket = new MeasuredConnection();
			sockets.add(socket);
			publisher.enrollPlayer(socket, principal, match);
			publisher.enableCoachChanges(socket);
			assertTrue(publisher.enrollCoachChanges(socket, match));
		}
		for (int index = 0; index < 3; index++) {
			MeasuredConnection socket = new MeasuredConnection();
			sockets.add(socket);
			publisher.liveTranscript(socket, true);
			publisher.watch(socket, mock(AuthenticatedPrincipal.class), match, "watch", true);
		}
		long[] elapsed = new long[200];
		for (int sample = -100; sample < elapsed.length; sample++) {
			long start = System.nanoTime();
			publisher.publish(match, null, view);
			if (sample >= 0) elapsed[sample] = System.nanoTime() - start;
		}
		for (int index = 0; index < sockets.size(); index++) {
			MeasuredConnection socket = sockets.get(index);
			assertEquals(300, socket.deliveries);
			if (index < 2) {
				assertEquals("coachRecord", JsonObject.readFrom(socket.predecessor).getString("type", ""));
				assertEquals("coachOffer", JsonObject.readFrom(socket.frame).getString("type", ""));
			} else {
				assertEquals("spectatorChange", JsonObject.readFrom(socket.frame).getString("type", ""));
				assertSame(sockets.get(2).frame, socket.frame);
			}
		}
		Arrays.sort(elapsed);
		System.out.printf("Five-recipient publication p99 %.3f ms (target 5 ms, 200 samples)%n", elapsed[197] / 1_000_000.0);
	}

	private static final class MeasuredConnection implements BrowserConnection {
		String predecessor;
		String frame;
		int deliveries;

		@Override public void send(String message) {
			frame = message;
			deliveries++;
		}

		@Override public void sendWithOptionalPredecessor(String optional, String mandatory) {
			predecessor = optional;
			send(mandatory);
		}
	}

	@Test void aCommittedActionKeepsItsReceiptWhenItsPublicationGrantExpires() throws Exception {
		SetupApplication setup = mock(SetupApplication.class);
		V2MatchAccess access = mock(V2MatchAccess.class);
		new PublicationTestGrants().allow(access, target -> null);
		ActiveMatchPublisher publisher = new ActiveMatchPublisher(access, setup);
		BrowserConnection actor = mock(BrowserConnection.class);
		publisher.enrollPlayer(actor, mock(AuthenticatedPrincipal.class), "match");
		when(setup.supportsCoachChanges("match")).thenReturn(true);
		publisher.enableCoachChanges(actor);
		assertTrue(publisher.enrollCoachChanges(actor, "match"));
		clearInvocations(setup);
		JsonObject state = new JsonObject().add("matchId", "match").add("revision", 1).add("callerRole", "home");
		publisher.acknowledgeCommit(actor, new JsonObject().add("state", state).add("requestId", "move"), publisher.transcript("match", state));
		ArgumentCaptor<String> receipt = ArgumentCaptor.forClass(String.class);
		verify(actor).send(receipt.capture());
		var message = JsonObject.readFrom(receipt.getValue());
		assertEquals("move", message.getString("requestId", null));
		assertEquals("coachReceipt", message.getString("type", null));
		assertNull(message.get("state"));
		verifyNoInteractions(setup);
	}

	@Test void negotiatedCoachKeepsFullSnapshotsWhenTheMatchHasNoLegacyTranscript() throws Exception {
		SetupApplication setup = mock(SetupApplication.class);
		V2MatchAccess access = mock(V2MatchAccess.class);
		new PublicationTestGrants().allow(access, target -> "away");
		ActiveMatchPublisher publisher = new ActiveMatchPublisher(access, setup);
		BrowserConnection actor = mock(BrowserConnection.class), peer = mock(BrowserConnection.class);
		JsonObject state = new JsonObject().add("matchId", "match").add("revision", 1).add("callerRole", "home");
		JsonObject reply = new JsonObject().add("type", "setupState").add("code", "ACCEPTED").add("state", state);
		for (BrowserConnection coach : List.of(actor, peer)) {
			publisher.enrollPlayer(coach, mock(AuthenticatedPrincipal.class), "match");
			publisher.enableCoachChanges(coach);
			publisher.sendCoachSnapshot(coach, "match", new JsonObject(reply).add("requestId", "load"),
				publisher.transcript("match", state), -1);
		}
		when(setup.publishedState("match", "away", false)).thenReturn(new JsonObject(reply));
		var transcript = publisher.transcript("match", state);
		publisher.acknowledgeCommit(actor, new JsonObject(reply).add("requestId", "move"), transcript);
		publisher.publish("match", actor, state, transcript);

		for (BrowserConnection coach : List.of(actor, peer)) {
			ArgumentCaptor<String> frames = ArgumentCaptor.forClass(String.class);
			verify(coach, times(2)).send(frames.capture());
			for (String frame : frames.getAllValues()) {
				JsonObject message = JsonObject.readFrom(frame);
				assertEquals("setupState", message.getString("type", ""));
				assertNull(message.get("coachChanges"));
			}
		}
		verify(setup, never()).coachChange("match", 1);
	}

	@Test void oversizedPublicRecordStillProducesTheSmallCorrelatedRepairEnvelope() throws Exception {
		SetupApplication setup = mock(SetupApplication.class);
		ActiveMatchPublisher publisher = new ActiveMatchPublisher(mock(V2MatchAccess.class), setup);
		BrowserConnection connection = mock(BrowserConnection.class);
		publisher.enableCoachChanges(connection);
		JsonObject state = new JsonObject().add("matchId", "match").add("revision", 1).add("callerRole", "home");
		JsonObject previous = new JsonObject(state).set("revision", 0);
		JsonObject record = new JsonObject().add("state", state).add("native", "x".repeat(256 * 1024));
		when(setup.coachChange("match", 1)).thenReturn(CoachChange.fromTranscript("match", 1, new JsonObject().add("formatVersion", 2).add("from", 0).add("next", 2)
			.add("records", new JsonArray().add(new JsonObject().add("state", previous)).add(record))));
		publisher.sendCoachChange(connection, new JsonObject().add("state", state).add("requestId", "last"), publisher.transcript("match", state), () -> { });
		ArgumentCaptor<String> offer = ArgumentCaptor.forClass(String.class);
		verify(connection).sendWithOptionalPredecessor(isNull(), offer.capture());
		JsonObject ack = JsonObject.readFrom(offer.getValue());
		assertEquals("last", ack.getString("requestId", null));
		assertEquals(JsonValue.NULL, ack.get("patch"));
		assertEquals(1, ack.getInt("revision", -1));
	}

	@Test void terminalSaveStatusKeepsTheCoachShapeAndHidesProposalIdFromSpectators() throws Exception {
		V2MatchAccess access = mock(V2MatchAccess.class);
		SetupApplication setup = mock(SetupApplication.class);
		BrowserConnection coach = mock(BrowserConnection.class), spectator = mock(BrowserConnection.class);
		new PublicationTestGrants().allow(access, target -> "away");
		when(setup.spectatorView("match")).thenReturn(new JsonObject());
		ActiveMatchPublisher publisher = new ActiveMatchPublisher(access, setup);
		publisher.enrollPlayer(coach, mock(AuthenticatedPrincipal.class), "match");
		publisher.watch(spectator, mock(AuthenticatedPrincipal.class), "match", "watch");
		JsonObject status = JsonObject.readFrom("{\"status\":\"ACTIVE\",\"proposalId\":null,\"proposer\":null,\"expiresAt\":null}");
		publisher.publish("match", null, new JsonObject().add("phase", "FULL_TIME").add("decisionKind", "none")
			.add("saveResume", status).add("chatWatermark", 512));
		ArgumentCaptor<String> frame = ArgumentCaptor.forClass(String.class);
		verify(coach).send(frame.capture());
		JsonObject coachState = JsonObject.readFrom(frame.getValue()).get("state").asObject();
		assertEquals("away", coachState.getString("callerRole", null));
		assertEquals(512, coachState.getInt("chatWatermark", -1));
		JsonObject coachStatus = coachState.get("saveResume").asObject();
		assertEquals(status.get("status"), coachStatus.get("status"));
		assertEquals(JsonValue.NULL, coachStatus.get("proposalId"));
		assertEquals(JsonValue.NULL, coachStatus.get("proposer"));
		assertEquals(JsonValue.NULL, coachStatus.get("expiresAt"));
		verify(spectator).send(frame.capture());
		JsonObject spectatorState = JsonObject.readFrom(frame.getValue()).get("state").asObject();
		assertNull(spectatorState.get("saveResume").asObject().get("proposalId"));
		assertEquals(512, spectatorState.getInt("chatWatermark", -1));
	}

	@Test void terminalPublicationUsesTheCommittedTerminalViewAfterTheEngineIsReleased() throws Exception {
		V2MatchAccess access = mock(V2MatchAccess.class);
		SetupApplication setup = mock(SetupApplication.class);
		BrowserConnection peer = mock(BrowserConnection.class);
		new PublicationTestGrants().allow(access, target -> "away");
		ActiveMatchPublisher publisher = new ActiveMatchPublisher(access, setup);
		publisher.enrollPlayer(peer, mock(AuthenticatedPrincipal.class), "match");
		publisher.publish("match", null, new JsonObject().add("phase", "FULL_TIME").add("revision", 900)
			.add("callerRole", "home").add("computer", new JsonObject()).add("threats", new JsonObject()));
		ArgumentCaptor<String> frame = ArgumentCaptor.forClass(String.class);
		verify(peer).send(frame.capture());
		JsonObject view = JsonObject.readFrom(frame.getValue()).get("state").asObject();
		assertEquals("away", view.getString("callerRole", null));
		assertEquals(900, view.getInt("revision", -1));
		assertNull(view.get("computer")); assertNull(view.get("threats"));
		verifyNoInteractions(setup);
	}

	@Test void sizeLimitNoticesUseCurrentPublicationAuthorizationWithoutReadingAnotherMatchState() throws Exception {
		for (boolean allowed : new boolean[] {true, false}) {
			V2MatchAccess access = mock(V2MatchAccess.class);
			SetupApplication setup = mock(SetupApplication.class);
			BrowserConnection peer = mock(BrowserConnection.class);
			new PublicationTestGrants().allow(access, target -> allowed ? "home" : null);
			when(setup.failure(null, "MATCH_SIZE_LIMIT")).thenReturn(new JsonObject().add("type", "setupState")
				.add("requestId", com.eclipsesource.json.JsonValue.NULL).add("code", "MATCH_SIZE_LIMIT")
				.add("duplicate", false).add("state", com.eclipsesource.json.JsonValue.NULL));
			ActiveMatchPublisher publisher = new ActiveMatchPublisher(access, setup);
			publisher.enrollPlayer(peer, mock(AuthenticatedPrincipal.class), "match");
			publisher.publishStopped("match", null, "MATCH_SIZE_LIMIT");
			ArgumentCaptor<String> frame = ArgumentCaptor.forClass(String.class);
			verify(peer).send(frame.capture());
			assertEquals(allowed ? "MATCH_SIZE_LIMIT" : "VIEW_UNAVAILABLE", JsonObject.readFrom(frame.getValue()).getString("code", null));
			verify(setup, never()).handle(any(String.class), any(JsonObject.class));
		}
	}
	@Test void playerPublicationUsesItsOwnCommittedViewAfterAuthorization() throws Exception {
		V2MatchAccess access = mock(V2MatchAccess.class);
		SetupApplication setup = mock(SetupApplication.class);
		AuthenticatedPrincipal principal = mock(AuthenticatedPrincipal.class);
		BrowserConnection peer = mock(BrowserConnection.class);
		new PublicationTestGrants().allow(access, target -> "away");
		when(setup.publishedState("match", "away", false)).thenReturn(new JsonObject()
			.add("type", "setupState").add("code", "ACCEPTED")
			.add("state", new JsonObject().add("callerRole", "away").add("revision", 7)));
		ActiveMatchPublisher publisher = new ActiveMatchPublisher(access, setup);
		publisher.enrollPlayer(peer, principal, "match");
		publisher.publish("match", null, new JsonObject().add("callerRole", "home").add("revision", 7));
		ArgumentCaptor<String> frame = ArgumentCaptor.forClass(String.class);
		verify(peer).send(frame.capture());
		assertEquals("away", JsonObject.readFrom(frame.getValue()).get("state").asObject().getString("callerRole", null));
		verify(setup, never()).handle(any(String.class), any(JsonObject.class));
	}

	@Test void revokedPlayerCannotReadCommittedPublication() throws Exception {
		V2MatchAccess access = mock(V2MatchAccess.class);
		SetupApplication setup = mock(SetupApplication.class);
		AuthenticatedPrincipal principal = mock(AuthenticatedPrincipal.class);
		BrowserConnection peer = mock(BrowserConnection.class);
		new PublicationTestGrants().allow(access, target -> null);
		ActiveMatchPublisher publisher = new ActiveMatchPublisher(access, setup);
		publisher.enrollPlayer(peer, principal, "match");
		publisher.publish("match", null, new JsonObject());
		publisher.publishPlacement("match", null, new JsonObject().add("type", "stagedPlacement"));
		verifyNoInteractions(setup);
		ArgumentCaptor<String> frame = ArgumentCaptor.forClass(String.class);
		verify(peer).send(frame.capture());
		assertEquals("VIEW_UNAVAILABLE", JsonObject.readFrom(frame.getValue()).getString("code", null));
	}

	@Test void abandonmentPublishesTheAuthorizedCoachsViewAfterTheEngineIsReleased() throws Exception {
		V2MatchAccess access = mock(V2MatchAccess.class);
		SetupApplication setup = mock(SetupApplication.class);
		AuthenticatedPrincipal home = mock(AuthenticatedPrincipal.class), away = mock(AuthenticatedPrincipal.class);
		BrowserConnection homeConnection = mock(BrowserConnection.class), awayConnection = mock(BrowserConnection.class);
		new PublicationTestGrants().allow(access, target -> target.principal() == home ? "home" : "away");
		ActiveMatchPublisher publisher = new ActiveMatchPublisher(access, setup);
		publisher.enrollPlayer(homeConnection, home, "match");
		publisher.enrollPlayer(awayConnection, away, "match");
		JsonObject terminal = new JsonObject().add("revision", 7).add("saveResume", new JsonObject().add("status", "ABANDONED"));

		publisher.publishAbandonment("match", new JsonObject(terminal).add("callerRole", "home"),
			new JsonObject(terminal).add("callerRole", "away"));

		ArgumentCaptor<String> frame = ArgumentCaptor.forClass(String.class);
		verify(homeConnection).send(frame.capture());
		verify(awayConnection).send(frame.capture());
		List<JsonObject> states = frame.getAllValues().stream().map(value -> JsonObject.readFrom(value).get("state").asObject()).toList();
		assertEquals(List.of("home", "away"), states.stream().map(state -> state.getString("callerRole", null)).toList());
		for (JsonObject state : states) assertEquals("ABANDONED", state.get("saveResume").asObject().getString("status", null));
		verifyNoInteractions(setup);
	}

	@Test void placementSendsIdenticalFramesToEnrolledPeersWithoutServiceReads() throws Exception {
		MatchMembershipRepository memberships = mock(MatchMembershipRepository.class);
		V2PrincipalDirectory directory = mock(V2PrincipalDirectory.class);
		V2MatchAccess access = new V2MatchAccess(memberships, directory, Clock.fixed(Instant.ofEpochMilli(1000), ZoneOffset.UTC));
		SetupApplication setup = mock(SetupApplication.class);
		BrowserConnection coach = mock(BrowserConnection.class);
		BrowserConnection opponent = mock(BrowserConnection.class);
		BrowserConnection spectator = mock(BrowserConnection.class);
		BrowserConnection computer = mock(BrowserConnection.class);
		AuthenticatedPrincipal player = new AuthenticatedPrincipal(
			"00000000-0000-0000-0000-000000000001", Set.of(ApplicationScope.PLAYER), 2000);
		AuthenticatedPrincipal watcher = new AuthenticatedPrincipal(
			"00000000-0000-0000-0000-000000000002", Set.of(ApplicationScope.SPECTATOR), 2000);
		when(setup.spectatorView("match")).thenReturn(new JsonObject());
		when(directory.reauthorize(watcher)).thenReturn(watcher);
		when(memberships.isActive("match")).thenReturn(true);
		ActiveMatchPublisher publisher = new ActiveMatchPublisher(access, setup);
		publisher.enrollPlayer(coach, player, "match");
		publisher.enrollPlayer(opponent, player, "match");
		publisher.watch(spectator, watcher, "match", "watch");
		publisher.enrollComputer(computer, "match", false);
		JsonObject frame = new JsonObject().add("version", 2).add("type", "stagedPlacement")
			.add("baseRevision", 8).add("stageSeq", 1);

		publisher.publishPlacement("match", coach, frame);
		publisher.retryPublications();

		verify(coach, never()).send(any(String.class));
		verify(opponent).send(frame.toString());
		verify(spectator).send(frame.toString());
		verify(computer).send(frame.toString());
		verify(setup).spectatorView("match");
		verify(directory).reauthorize(watcher);
		verify(memberships).isActive("match");
		verifyNoMoreInteractions(setup, directory, memberships);
	}

	@Test void expiredViewerIsRemovedBeforeStagedDelivery() {
		Clock clock = mock(Clock.class);
		when(clock.millis()).thenReturn(1000L, 2000L);
		MatchMembershipRepository memberships = mock(MatchMembershipRepository.class);
		V2PrincipalDirectory directory = mock(V2PrincipalDirectory.class);
		SetupApplication setup = mock(SetupApplication.class);
		BrowserConnection player = mock(BrowserConnection.class);
		AuthenticatedPrincipal principal = new AuthenticatedPrincipal(
			"00000000-0000-0000-0000-000000000001", Set.of(ApplicationScope.PLAYER), 2000);
		ActiveMatchPublisher publisher = new ActiveMatchPublisher(new V2MatchAccess(memberships, directory, clock), setup);
		publisher.enrollPlayer(player, principal, "match");
		JsonObject frame = new JsonObject().add("version", 2).add("type", "stagedPlacement");

		publisher.publishPlacement("match", null, frame);
		publisher.publishPlacement("match", null, frame);
		publisher.publishPlacement("match", null, frame);

		ArgumentCaptor<String> frames = ArgumentCaptor.forClass(String.class);
		verify(player, times(2)).send(frames.capture());
		List<String> messages = frames.getAllValues();
		assertEquals(frame.toString(), messages.getFirst());
		assertEquals("VIEW_UNAVAILABLE", JsonObject.readFrom(messages.getLast()).getString("code", null));
		verifyNoInteractions(setup, directory, memberships);
	}

	@Test void spectatorBroadcastExcludesCoachOnlyGuidanceWithoutChangingTheCoachResponse() throws Exception {
		V2MatchAccess access = mock(V2MatchAccess.class);
		SetupApplication setup = mock(SetupApplication.class);
		BrowserConnection spectator = mock(BrowserConnection.class);
		when(setup.spectatorView("match")).thenReturn(new JsonObject());
		new PublicationTestGrants().allow(access, target -> "spectator");
		ActiveMatchPublisher publisher = new ActiveMatchPublisher(access, setup);
		publisher.watch(spectator, mock(AuthenticatedPrincipal.class), "match", "watch");
		JsonObject coach = new JsonObject().add("callerRole", "away").add("phase", "PLAY")
			.add("revision", 51).add("computer", new JsonObject().add("policyVersion", "bogruk-v1"))
			.add("actor", "away").add("decisionKind", "reroll")
			.add("prompt", new JsonObject().add("id", "private"))
			.add("actions", new com.eclipsesource.json.JsonArray().add(new JsonObject().add("id", "private")))
			.add("reaction", new JsonObject().add("id", "private").add("actor", "away").add("expiresAt", 250))
			.add("threats", new JsonObject().add("role", "away")).add("savedFormations", new com.eclipsesource.json.JsonArray()).add("blockPreview", new JsonObject());

		publisher.publish("match", null, coach);

		ArgumentCaptor<String> frame = ArgumentCaptor.forClass(String.class);
		verify(spectator).send(frame.capture());
		JsonObject view = JsonObject.readFrom(frame.getValue()).get("state").asObject();
		assertEquals("spectator", view.getString("callerRole", null));
		assertEquals(51, view.getInt("revision", -1));
		assertEquals("reroll", view.getString("decisionKind", null));
		assertEquals("away", view.getString("actor", null));
		assertTrue(view.get("actions").asArray().isEmpty());
		assertTrue(view.get("prompt").isNull());
		assertNull(view.get("reaction").asObject().get("id"));
		assertEquals(250, view.get("reaction").asObject().getInt("expiresAt", -1));
		assertNull(view.get("computer"));
		assertNull(view.get("threats"));
		assertNull(view.get("savedFormations"));
		assertNull(view.get("blockPreview"));
		assertEquals("away", coach.getString("callerRole", null));
		assertNotNull(coach.get("computer"));
		assertNotNull(coach.get("threats"));
	}

	@Test void chatDoesNotTreatTheComputerAsAHumanOrRemoveItsGameplaySubscription() throws Exception {
		V2MatchAccess access = mock(V2MatchAccess.class);
		SetupApplication setup = mock(SetupApplication.class);
		BrowserConnection computer = mock(BrowserConnection.class);
		new PublicationTestGrants().allow(access, target -> "away");
		when(setup.publishedState("match", "away", true)).thenReturn(new JsonObject().add("type", "setupState").add("code", "ACCEPTED")
			.add("storageGeneration", 8).add("state", new JsonObject().add("callerRole", "away")));
		ActiveMatchPublisher publisher = new ActiveMatchPublisher(access, setup);
		publisher.enrollComputer(computer, "match", true);

		publisher.publishChat("match", null, new JsonObject());
		verifyNoInteractions(access, computer);
		publisher.publish("match", null, new JsonObject().add("phase", "PLAY"));

		ArgumentCaptor<String> frame = ArgumentCaptor.forClass(String.class);
		verify(computer).send(frame.capture());
		assertEquals("setupState", JsonObject.readFrom(frame.getValue()).getString("type", null));
		assertEquals(8, JsonObject.readFrom(frame.getValue()).getLong("storageGeneration", -1));
		verify(setup, never()).handleComputerWithOutcome(any(), any(JsonObject.class));
	}
}
