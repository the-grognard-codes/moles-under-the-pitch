package com.fumbbl.ffb.server.local;

import com.fumbbl.ffb.server.FantasyFootballServer;
import com.fumbbl.ffb.server.db.JdbcConnections;
import com.fumbbl.ffb.server.match.ApplicationScope;
import com.fumbbl.ffb.server.match.AuthenticatedPrincipal;
import com.fumbbl.ffb.server.match.CompactApplicationFixture;
import com.fumbbl.ffb.server.match.CompletedMatch;
import com.fumbbl.ffb.server.match.ComputerOpponentService;
import com.fumbbl.ffb.server.match.FrozenTeam;
import com.fumbbl.ffb.server.match.MatchDocument;
import com.fumbbl.ffb.server.match.MatchMembership;
import com.fumbbl.ffb.server.match.MatchMembershipRepository;
import com.fumbbl.ffb.server.match.MatchMemoryBudget;
import com.fumbbl.ffb.server.match.MatchRepository;
import com.fumbbl.ffb.server.match.MatchSafetyJournal;
import com.fumbbl.ffb.server.match.MatchService;
import com.fumbbl.ffb.server.match.PreparationResult;
import com.fumbbl.ffb.server.match.SetupApplication;
import com.fumbbl.ffb.server.match.V2MatchAccess;
import com.fumbbl.ffb.server.match.V2PreparationService;
import com.fumbbl.ffb.server.match.V2PrincipalAuthenticator;
import com.fumbbl.ffb.server.match.V2PrincipalDirectory;
import com.fumbbl.ffb.server.match.command.PreparationCommand;
import com.fumbbl.ffb.server.net.ServerCommunication;
import com.fumbbl.ffb.server.startup.StartupFixture;
import com.fumbbl.ffb.server.team.bb2025.RosterCatalog;

import com.eclipsesource.json.JsonArray;
import com.eclipsesource.json.JsonObject;
import com.eclipsesource.json.JsonValue;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

import org.eclipse.jetty.ee8.websocket.api.RemoteEndpoint;
import org.eclipse.jetty.ee8.websocket.api.Session;
import org.eclipse.jetty.ee8.websocket.api.WriteCallback;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockConstruction;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class BrowserV2AdapterTest {
    @Test void unknownRequestKeepsItsLogLabelOutOfProtocolResponses() throws Exception {
        assertNull(BrowserV2RequestType.UNKNOWN.wireName());
        AuthenticatedPrincipal player = principal(FIRST, ApplicationScope.PLAYER);
        V2MatchAccess access = mock(V2MatchAccess.class);
        when(access.require(player, ApplicationScope.PLAYER)).thenReturn(player);
        BrowserV2Adapter adapter = adapter(bearer -> player, access, mock(SetupApplication.class));
        Connection connection = new Connection();
        adapter.receive(connection, authenticate("auth", "player").toString());
        adapter.receive(connection, request("unknown-type", "unknown").toString());
        assertEquals("UNSUPPORTED_MESSAGE", code(connection, 1));
        assertEquals("error", JsonObject.readFrom(connection.messages.get(1)).getString("type", null));
        assertFalse(connection.messages.stream().anyMatch(message -> message.contains("INGRESS")));
    }

    @Test void movementPreviewAcceptsOnlyAnAdditivePassSquareWithNoRecipient() throws Exception {
        AuthenticatedPrincipal player = principal(FIRST, ApplicationScope.PLAYER);
        V2MatchAccess access = mock(V2MatchAccess.class);
        when(access.require(player, ApplicationScope.PLAYER)).thenReturn(player);
        when(access.playerRole(player, MATCH)).thenReturn("home");
        SetupApplication setup = mock(SetupApplication.class);
        JsonObject square = new JsonObject().add("x", 12).add("y", 8);
        JsonArray path = new JsonArray();
        when(setup.movementPreview("home", MATCH, 9, "p1", "pass", null, square, path)).thenReturn(new JsonObject());
        BrowserV2Adapter adapter = adapter(bearer -> player, access, setup);
        Connection connection = new Connection();
        adapter.receive(connection, authenticate("auth", "player").toString());
        JsonObject preview = request("movementPreview", "square-preview").add("matchId", MATCH)
            .add("expectedRevision", 9).add("playerId", "p1").add("kind", "pass")
            .add("targetPlayerId", JsonValue.NULL).add("targetSquare", square).add("waypoints", path);
        adapter.receive(connection, preview.toString());
        assertEquals("ACCEPTED", code(connection, 1));
        verify(setup).movementPreview("home", MATCH, 9, "p1", "pass", null, square, path);
        for (JsonObject invalid : new JsonObject[] {
            JsonObject.readFrom(preview.toString()).set("kind", "handOff"),
            JsonObject.readFrom(preview.toString()).set("targetPlayerId", "p2"),
            JsonObject.readFrom(preview.toString()).set("targetSquare", new JsonObject().add("x", 26).add("y", 8)),
            JsonObject.readFrom(preview.toString()).set("targetSquare", JsonValue.NULL) }) {
            adapter.receive(connection, invalid.toString());
            assertEquals("MALFORMED_MESSAGE", code(connection, connection.messages.size() - 1));
        }
    }

	@Test void unknownConnectionPurposeDoesNotAuthenticateOrEvictAnExistingPlayer() throws Exception {
		BrowserV2Adapter adapter = adapter(bearer -> principal(FIRST, ApplicationScope.PLAYER), mock(V2MatchAccess.class), mock(SetupApplication.class));
		Connection play = new Connection(), unknown = new Connection();
		adapter.receive(play, authenticate("play", "same").toString());
		adapter.receive(unknown, authenticate("unknown", "same").add("purpose", "unbounded-extra-window").toString());
		assertEquals("MALFORMED_MESSAGE", code(unknown, 0));
		assertEquals(0, play.closeStatusCode);
	}
	@Test void preparationRemainsUsableDuringPlayAndExpiresFifteenMinutesAfterCompletion() throws Exception {
		Clock clock = mock(Clock.class);
		long finished = 2000000000000L;
		when(clock.millis()).thenReturn(finished - 3600000L);
		AuthenticatedPrincipal player = principal(FIRST, ApplicationScope.PLAYER);
		V2MatchAccess access = mock(V2MatchAccess.class);
		when(access.require(player, ApplicationScope.PLAYER)).thenReturn(player);
		when(access.playerRole(player, MATCH)).thenReturn("home");
		when(access.currentMatches(player, null)).thenReturn(Collections.emptyList());
		SetupApplication setup = mock(SetupApplication.class);
		V2PreparationService preparation = mock(V2PreparationService.class);
		MatchService matches = mock(MatchService.class);
		FrozenTeam team = frozenTeam("The Reavers", "human", 1000000);
		MatchDocument active = new MatchDocument(MATCH, 3, "away", MatchDocument.Lifecycle.ACTIVATED,
			new MatchDocument.Member("home", "home", team), new MatchDocument.Member("away", "away", team));
		java.lang.reflect.Constructor<MatchService.Result> resultConstructor = MatchService.Result.class.getDeclaredConstructor(MatchDocument.class, boolean.class);
		resultConstructor.setAccessible(true);
		when(matches.load("home", MATCH)).thenReturn(resultConstructor.newInstance(active, false));
		when(setup.browseDocument(MATCH)).thenReturn(active);
		BrowserV2Adapter adapter = new BrowserV2Adapter(bearer -> player, access, setup, matches, preparation,
			mock(BrowserSavedTeamJson.class), new com.fumbbl.ffb.server.match.ComputerOpponentService(null), clock);
		adapter.readClock(() -> clock.millis() * 1_000_000L);
		Connection connection = new Connection();
		adapter.receive(connection, authenticate("auth", "player").add("purpose", "preparation").toString());
		adapter.receive(connection, request("preparedMatch", "prepare-load").add("operation", "load").add("matchId", MATCH).toString());
		when(clock.millis()).thenReturn(finished);
		adapter.receive(connection, request("currentMatches", "while-playing").add("after", JsonValue.NULL).toString());
		assertEquals(0, connection.closeStatusCode);
		MatchDocument completed = active.completed(mock(CompletedMatch.class));
		when(setup.browseDocument(MATCH)).thenReturn(completed);
		when(setup.completedAt(completed)).thenReturn(finished);
		when(clock.millis()).thenReturn(finished + 899999L);
		adapter.receive(connection, request("currentMatches", "retained").add("after", JsonValue.NULL).toString());
		assertEquals(0, connection.closeStatusCode);
		when(clock.millis()).thenReturn(finished + 900000L);
		adapter.receive(connection, request("currentMatches", "expired").add("after", JsonValue.NULL).toString());
		assertEquals(1000, connection.closeStatusCode);
		assertEquals("PREPARATION_EXPIRED", code(connection, connection.messages.size() - 1));
	}
	@Test void preparationAndPlayKeepIndependentBoundedConnections() throws Exception {
		V2MatchAccess access = mock(V2MatchAccess.class);
		AuthenticatedPrincipal player = principal(FIRST, ApplicationScope.PLAYER);
		when(access.currentMatches(player, null)).thenReturn(Collections.emptyList());
		BrowserV2Adapter adapter = adapter(bearer -> player, access, mock(SetupApplication.class));
		Connection preparation = new Connection(), play = new Connection(), replacement = new Connection();
		adapter.receive(preparation, authenticate("prep-auth", "same").add("purpose", "preparation").toString());
		adapter.receive(play, authenticate("play-auth", "same").toString());
		assertEquals("ACCEPTED", code(preparation, 0));
		assertEquals(0, preparation.closeStatusCode);
		adapter.receive(preparation, request("currentMatches", "still-usable").add("after", JsonValue.NULL).toString());
		assertEquals("ACCEPTED", code(preparation, 1));
		adapter.receive(replacement, authenticate("new-prep-auth", "same").add("purpose", "preparation").toString());
		assertEquals(1008, preparation.closeStatusCode);
		assertEquals(0, play.closeStatusCode);
	}
	private static final String MATCH = "12345678-1234-1234-1234-123456789abc";
	private static final String FIRST = "aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa";
	private static final String SECOND = "bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb";
	private static final String SERVICE_TOKEN = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";
	private static final String SERVICE_HASH = "66d34fba71f8f450f7e45598853e53bfc23bbd129027cbb131a2f4ffd7878cd0";

	@Test void freshSameAccountResumesAndReplacesOldSocketWhileMissingMembershipStaysNotFound() throws Exception {
		assertPlaySocketReplacement(false);
	}

	@Test void secondNegotiatedDeviceReplacesTheFirstAndResumesTheMatch() throws Exception {
		assertPlaySocketReplacement(true);
	}

	private void assertPlaySocketReplacement(boolean negotiated) throws Exception {
		MatchMembershipRepository memberships = mock(MatchMembershipRepository.class);
		when(memberships.find(MATCH, FIRST)).thenReturn(new MatchMembership(MATCH, FIRST, "home"));
		V2PrincipalDirectory directory = mock(V2PrincipalDirectory.class);
		when(directory.reauthorize(any(AuthenticatedPrincipal.class))).thenAnswer(call -> call.getArgument(0));
		V2MatchAccess access = new V2MatchAccess(memberships, directory, Clock.systemUTC());
		SetupApplication setup = mock(SetupApplication.class);
		when(setup.handlePlayerWithOutcome(eq("home"), any(JsonObject.class), any(String.class))).thenAnswer(call -> outcome(new JsonObject()
			.add("code", "ACCEPTED").add("duplicate", false).add("state", new JsonObject()
				.add("matchId", MATCH).add("revision", 42).add("phase", "PLAY")), false));
		BrowserV2Adapter adapter = adapter(bearer -> principal("outsider".equals(bearer) ? SECOND : FIRST,
			ApplicationScope.PLAYER), access, setup);
		Connection original = new Connection(), fresh = new Connection(), outsider = new Connection();
		adapter.receive(original, authenticate("original-auth", "same-account")
			.set("liveTranscript", negotiated).set("coachChanges", negotiated).toString());
		assertEquals(negotiated, JsonObject.readFrom(original.messages.getFirst()).getBoolean("coachChanges", false));
		adapter.receive(original, setup("original-load").toString());
		adapter.receive(fresh, authenticate("fresh-auth", "same-account")
			.set("liveTranscript", negotiated).set("coachChanges", negotiated).toString());
		assertEquals(negotiated, JsonObject.readFrom(fresh.messages.getFirst()).getBoolean("coachChanges", false));
		adapter.receive(fresh, setup("fresh-load").toString());
		assertEquals("CONNECTION_REPLACED", code(original, 2));
		assertEquals(1008, original.closeStatusCode);
		if (negotiated) assertEquals(42, JsonObject.readFrom(fresh.messages.get(1)).get("state").asObject().getInt("revision", -1));
		else assertEquals("RELOAD_REQUIRED", code(fresh, 1));
		assertEquals(JsonObject.readFrom(original.messages.get(1)).get("state"),
			JsonObject.readFrom(fresh.messages.get(1)).get("state"));
		adapter.receive(original, setup("queued-old-action").set("operation", "concede").add("expectedRevision", 42).toString());
		adapter.receive(outsider, authenticate("outsider-auth", "outsider").toString());
		adapter.receive(outsider, setup("foreign-load").toString());
		adapter.receive(fresh, setup("unknown-load").set("matchId", SECOND).toString());
		assertEquals("NOT_FOUND", code(outsider, 1));
		assertEquals("NOT_FOUND", code(fresh, 2));
		verify(setup, times(negotiated ? 2 : 0)).handlePlayerWithOutcome(eq("home"), any(JsonObject.class), eq(FIRST));
		verify(setup, never()).handlePlayerWithOutcome(eq(FIRST), any(JsonObject.class), any(String.class));
		verify(setup, never()).handlePlayerWithOutcome(eq("away"), any(JsonObject.class), any(String.class));
	}

	@Test void currentMatchesExposeOnlyOwnedPublicFactsIncludingUnactivatedAndUnavailableGames() throws Exception {
		AuthenticatedPrincipal player = principal(FIRST, ApplicationScope.PLAYER);
		V2MatchAccess access = mock(V2MatchAccess.class);
		when(access.currentMatches(player, null)).thenReturn(java.util.Arrays.asList(
			new MatchMembership(MATCH, FIRST, "home"), new MatchMembership(SECOND, FIRST, "away")));
		SetupApplication setup = mock(SetupApplication.class);
		MatchDocument waiting = new MatchDocument(MATCH, 1, "away", MatchDocument.Lifecycle.WAITING_FOR_OPPONENT,
			new MatchDocument.Member("home", "home", frozenTeam("The Reavers", "human", 1000000)), null);
		when(setup.browseDocuments(any(), any())).thenReturn(Map.of(MATCH, waiting));
		// A vanished row remains an unavailable owned entry.
		BrowserV2Adapter adapter = adapter(bearer -> player, access, setup);
		Connection connection = new Connection();
		adapter.receive(connection, authenticate("auth", "player").toString());
		adapter.receive(connection, request("currentMatches", "list").add("after", JsonValue.NULL).toString());
		JsonObject response = JsonObject.readFrom(connection.messages.get(1));
		JsonArray entries = response.get("matches").asArray();
		assertEquals("ACCEPTED", response.getString("code", null)); assertEquals(2, entries.size());
		assertEquals(6, entries.get(0).asObject().size());
		assertEquals("The Reavers", entries.get(0).asObject().getString("homeTeamName", null));
		assertEquals("WAITING_FOR_OPPONENT", entries.get(0).asObject().getString("lifecycle", null));
		assertTrue(entries.get(0).asObject().get("awayTeamName").isNull());
		assertEquals("UNAVAILABLE", entries.get(1).asObject().getString("lifecycle", null));
		assertTrue(response.get("next").isNull());
		verify(setup, never()).handlePlayerWithOutcome(any(String.class), any(JsonObject.class), any(String.class));
		adapter.receive(connection, request("currentMatches", "foreign").add("after", JsonValue.NULL).add("accountId", SECOND).toString());
		assertEquals("MALFORMED_MESSAGE", code(connection, 2));
	}

	@Test void activatedInventoryRequiresAReadableCheckpointBeforeOfferingResume() throws Exception {
		AuthenticatedPrincipal player = principal(FIRST, ApplicationScope.PLAYER);
		V2MatchAccess access = mock(V2MatchAccess.class);
		when(access.currentMatches(player, null)).thenReturn(Collections.singletonList(new MatchMembership(MATCH, FIRST, "home")));
		SetupApplication setup = mock(SetupApplication.class);
		FrozenTeam team = frozenTeam("The Reavers", "human", 1000000);
		when(setup.browseDocuments(any(), any())).thenReturn(Map.of(MATCH, new MatchDocument(MATCH, 3, "away", MatchDocument.Lifecycle.ACTIVATED,
			new MatchDocument.Member("home", "home", team), new MatchDocument.Member("away", "away", team))));
		BrowserV2Adapter adapter = adapter(bearer -> player, access, setup);
		Connection connection = new Connection();
		adapter.receive(connection, authenticate("auth", "player").toString());
		java.util.concurrent.atomic.AtomicLong nanos = new java.util.concurrent.atomic.AtomicLong();
		adapter.readClock(nanos::get);
		for (int attempt = 0; attempt < 3; attempt++) {
			nanos.set(attempt * 2_000_000_000L);
			if (attempt == 1) when(setup.browseStates(any(), any())).thenReturn(Map.of());
			if (attempt == 2) doReturn(Map.of(MATCH, new JsonObject().add("phase", "PRE_MATCH"))).when(setup).browseStates(any(), any());
			adapter.receive(connection, request("currentMatches", "list" + attempt).add("after", JsonValue.NULL).toString());
			JsonObject entry = JsonObject.readFrom(connection.messages.get(attempt + 1)).get("matches").asArray().get(0).asObject();
			assertEquals(attempt == 2 ? "ACTIVATED" : "UNAVAILABLE", entry.getString("lifecycle", null));
		}
		verify(setup, never()).handlePlayerWithOutcome(any(String.class), any(JsonObject.class), any(String.class));
	}

	@Test void onlyOptedInCurrentMatchesIncludeExpiryAndTheServerClock() throws Exception {
		AuthenticatedPrincipal player = principal(FIRST, ApplicationScope.PLAYER);
		V2MatchAccess access = mock(V2MatchAccess.class);
		when(access.currentMatches(player, null)).thenReturn(List.of(new MatchMembership(MATCH, FIRST, "home"),
			new MatchMembership(SECOND, FIRST, "away")));
		SetupApplication setup = mock(SetupApplication.class);
		FrozenTeam team = frozenTeam("The Reavers", "human", 1000000);
		MatchDocument.Member home = new MatchDocument.Member("home", "home", team), away = new MatchDocument.Member("away", "away", team);
		Map<String, MatchDocument> documents = Map.of(MATCH, new MatchDocument(MATCH, 3, "away", MatchDocument.Lifecycle.ACTIVATED, home, away),
			SECOND, new MatchDocument(SECOND, 3, "away", MatchDocument.Lifecycle.ACTIVATED, home, away));
		when(setup.browseDocuments(any(), any())).thenReturn(documents);
		when(setup.browseStates(any(), any())).thenReturn(Map.of(MATCH, new JsonObject().add("phase", "PLAY")));
		Clock clock = Clock.fixed(java.time.Instant.ofEpochMilli(100_000L), java.time.ZoneOffset.UTC);
		when(setup.retentionTime(anyLong())).thenAnswer(call -> call.getArgument(0));
		when(setup.currentMatchStates(any(), eq(documents), eq(clock.millis()), any())).thenReturn(Map.of(
			MATCH, new JsonObject().add("phase", "PLAY").add("expired", true),
			SECOND, new JsonObject().add("phase", "SETUP").add("resumeUntil", 110_000L)));
		BrowserV2Adapter adapter = new BrowserV2Adapter(bearer -> player, access, setup, null, null, null,
			new ComputerOpponentService(null), clock);
		Connection connection = new Connection();
		adapter.receive(connection, authenticate("auth", "player").toString());
		adapter.receive(connection, request("currentMatches", "old").add("after", JsonValue.NULL).toString());
		JsonObject legacy = JsonObject.readFrom(connection.messages.get(1));
		assertNull(legacy.get("serverNow"));
		JsonObject legacyMatch = legacy.get("matches").asArray().get(0).asObject();
		assertEquals("ACTIVATED", legacyMatch.getString("lifecycle", null));
		assertNull(legacyMatch.get("resumeUntil"));
		adapter.receive(connection, request("currentMatches", "new").add("after", JsonValue.NULL).add("includeResumeDetails", true).toString());
		JsonObject optedIn = JsonObject.readFrom(connection.messages.get(2));
		assertEquals(clock.millis(), optedIn.getLong("serverNow", -1));
		JsonArray entries = optedIn.get("matches").asArray();
		assertEquals("EXPIRED", entries.get(0).asObject().getString("lifecycle", null));
		assertNull(entries.get(0).asObject().get("resumeUntil"));
		assertEquals("ACTIVATED", entries.get(1).asObject().getString("lifecycle", null));
		assertEquals(110_000L, entries.get(1).asObject().getLong("resumeUntil", -1));
		adapter.receive(connection, request("currentMatches", "bad").add("after", JsonValue.NULL).add("includeResumeDetails", "true").toString());
		assertEquals("MALFORMED_MESSAGE", code(connection, 3));
	}

	@Test void currentMatchesRequireAuthorizationAndReturnAPagingCursorWithoutRestoringEngines() throws Exception {
		AuthenticatedPrincipal player = principal(FIRST, ApplicationScope.PLAYER);
		V2MatchAccess access = mock(V2MatchAccess.class);
		List<MatchMembership> memberships = new ArrayList<>();
		for (int index = 1; index <= 101; index++) memberships.add(new MatchMembership(
			String.format("%08x-1234-1234-1234-123456789abc", index), FIRST, "home"));
		when(access.currentMatches(player, null)).thenReturn(memberships);
		SetupApplication setup = mock(SetupApplication.class);
		when(setup.browseDocuments(any(), any())).thenReturn(Map.of());
		BrowserV2Adapter adapter = adapter(bearer -> player, access, setup);
		Connection connection = new Connection();
		adapter.receive(connection, authenticate("auth", "player").toString());
		adapter.receive(connection, request("currentMatches", "page").add("after", JsonValue.NULL).toString());
		JsonObject response = JsonObject.readFrom(connection.messages.get(1));
		assertEquals(100, response.get("matches").asArray().size());
		assertEquals(memberships.get(99).matchId, response.getString("next", null));
		when(access.currentMatches(player, MATCH)).thenThrow(new MatchService.Failure("AUTHORIZATION"));
		adapter.receive(connection, request("currentMatches", "denied").add("after", MATCH).toString());
		assertEquals("AUTHORIZATION", code(connection, 2));
		verify(setup).browseDocuments(any(), any());
		verify(setup, never()).handlePlayerWithOutcome(any(String.class), any(JsonObject.class), any(String.class));
	}

	@Test void routePreviewRequiresCoachMembershipAndKeepsTheEngineReadOnly() throws Exception {
		AuthenticatedPrincipal player = principal(FIRST, ApplicationScope.PLAYER);
		AuthenticatedPrincipal spectator = principal(SECOND, ApplicationScope.SPECTATOR);
		V2MatchAccess access = mock(V2MatchAccess.class);
		when(access.require(player, ApplicationScope.PLAYER)).thenReturn(player);
		when(access.require(spectator, ApplicationScope.PLAYER)).thenThrow(new MatchService.Failure("AUTHORIZATION"));
		when(access.playerRole(player, MATCH)).thenReturn("home");
		SetupApplication setup = mock(SetupApplication.class);
		JsonArray points = new JsonArray().add(new JsonObject().add("x", 6).add("y", 7));
		when(setup.routePreview("home", MATCH, 9, points)).thenReturn(new JsonObject().add("routeVersion", 1)
			.add("revision", 9).add("playerId", "p1").add("steps", new JsonArray()));
		BrowserV2Adapter adapter = adapter(bearer -> "player".equals(bearer) ? player : spectator, access, setup);
		Connection coach = new Connection(), viewer = new Connection();
		adapter.receive(coach, authenticate("auth-coach", "player").toString());
		adapter.receive(viewer, authenticate("auth-viewer", "spectator").toString());
		JsonObject request = request("routePreview", "route").add("matchId", MATCH)
			.add("expectedRevision", 9).add("waypoints", points);
		adapter.receive(coach, request.toString());
		assertEquals("ACCEPTED", code(coach, 1));
		assertEquals(1, JsonObject.readFrom(coach.messages.get(1)).get("route").asObject().getInt("routeVersion", -1));
		adapter.receive(viewer, request.toString());
		assertEquals("AUTHORIZATION", code(viewer, 1));
		verify(setup, times(1)).routePreview("home", MATCH, 9, points);
	}

	@Test void movementReadsAuthorizeBothCoachesAndRejectSpectators() throws Exception {
		AuthenticatedPrincipal home = principal(FIRST, ApplicationScope.PLAYER);
		AuthenticatedPrincipal away = principal(SECOND, ApplicationScope.PLAYER);
		AuthenticatedPrincipal spectator = principal("cccccccc-cccc-cccc-cccc-cccccccccccc", ApplicationScope.SPECTATOR);
		V2MatchAccess access = mock(V2MatchAccess.class);
		when(access.require(home, ApplicationScope.PLAYER)).thenReturn(home);
		when(access.require(away, ApplicationScope.PLAYER)).thenReturn(away);
		when(access.require(spectator, ApplicationScope.PLAYER)).thenThrow(new MatchService.Failure("AUTHORIZATION"));
		when(access.playerRole(home, MATCH)).thenReturn("home");
		when(access.playerRole(away, MATCH)).thenReturn("away");
		SetupApplication setup = mock(SetupApplication.class);
		JsonObject range = new JsonObject().add("rangeVersion", 2).add("playerId", "p1")
			.add("from", new JsonObject().add("x", 5).add("y", 5)).add("remaining", 8)
			.add("normalRemaining", 6).add("normal", new JsonArray()).add("full", new JsonArray())
			.add("revision", 9);
		when(setup.movementRange("home", MATCH, 9, "p1")).thenReturn(range);
		when(setup.movementRange("away", MATCH, 9, "p1")).thenReturn(range);
		BrowserV2Adapter adapter = adapter(bearer -> "home".equals(bearer) ? home : "away".equals(bearer) ? away : spectator,
			access, setup);
		Connection first = new Connection(), second = new Connection(), viewer = new Connection();
		adapter.receive(first, authenticate("auth-home", "home").toString());
		adapter.receive(second, authenticate("auth-away", "away").toString());
		adapter.receive(viewer, authenticate("auth-viewer", "viewer").toString());
		JsonObject read = request("movementRange", "range").add("matchId", MATCH)
			.add("expectedRevision", 9).add("playerId", "p1");
		adapter.receive(first, read.toString());
		adapter.receive(second, read.toString());
		adapter.receive(viewer, read.toString());
		assertEquals("ACCEPTED", code(first, 1));
		assertEquals("ACCEPTED", code(second, 1));
		assertEquals(range.toString(), JsonObject.readFrom(first.messages.get(1)).get("range").toString());
		assertEquals(range.toString(), JsonObject.readFrom(second.messages.get(1)).get("range").toString());
		assertEquals("AUTHORIZATION", code(viewer, 1));
		verify(setup).movementRange("home", MATCH, 9, "p1");
		verify(setup).movementRange("away", MATCH, 9, "p1");
	}

	@Test void authorizedSpectatorReadsBoundedTranscriptWithoutPlayerScope() throws Exception {
		AuthenticatedPrincipal spectator = principal(SECOND, ApplicationScope.SPECTATOR);
		V2MatchAccess access = mock(V2MatchAccess.class);
		when(access.playerRole(spectator, MATCH)).thenThrow(new MatchService.Failure("AUTHORIZATION"));
		SetupApplication setup = mock(SetupApplication.class);
		when(setup.authorizedTranscriptPage(eq(MATCH), eq(0), eq(4), any())).thenReturn(new JsonObject().add("formatVersion", 2)
			.add("from", 0).add("next", 0).add("total", 0).add("records", new com.eclipsesource.json.JsonArray()));
		BrowserV2Adapter adapter = adapter(bearer -> spectator, access, setup);
		Connection connection = new Connection();
		adapter.receive(connection, authenticate("auth", "viewer").toString());
		adapter.receive(connection, request("matchTranscript", "page").add("matchId", MATCH).add("from", 0).add("limit", 4).toString());
		JsonObject page = JsonObject.readFrom(connection.messages.get(1));
		assertEquals("ACCEPTED", page.getString("code", null));
		assertEquals(2, page.get("page").asObject().getInt("formatVersion", -1));
		verify(access).spectatorTranscript(spectator, MATCH);
		verify(setup).authorizedTranscriptPage(eq(MATCH), eq(0), eq(4), any());
		doThrow(new MatchService.Failure("NOT_FOUND")).when(access).spectatorTranscript(spectator, MATCH);
		adapter.receive(connection, request("matchTranscript", "denied").add("matchId", MATCH).add("from", 0).add("limit", 4).toString());
		assertEquals("NOT_FOUND", code(connection, 2));
		verify(setup, times(1)).authorizedTranscriptPage(eq(MATCH), eq(0), eq(4), any());
	}

	@Test void participantSeeksBeyondTheLegacyCursorLimit() throws Exception {
		var coach = principal(FIRST, ApplicationScope.PLAYER);
		var access = mock(V2MatchAccess.class);
		when(access.playerRole(coach, MATCH)).thenReturn("home");
		var setup = mock(SetupApplication.class);
		when(setup.seekMatchRecords(MATCH, 16384, 4)).thenReturn(new JsonObject().add("formatVersion", 4));
		var adapter = adapter(bearer -> coach, access, setup);
		var connection = new Connection();
		adapter.receive(connection, authenticate("auth", "coach").toString());
		var seek = request("matchRecordPage", "seek").add("matchId", MATCH).add("target", 16384).add("limit", 4);
		adapter.receive(connection, seek.toString());
		assertEquals("ACCEPTED", code(connection, 1));
		adapter.receive(connection, seek.add("from", 0).toString());
		assertEquals("MALFORMED_MESSAGE", code(connection, 2));
		verify(setup).seekMatchRecords(MATCH, 16384, 4);
		verify(access, never()).spectatorTranscript(coach, MATCH);
	}

	@Test void connectedSpectatorCanFinishReadingASealedHistoryUntilAccessIsRevoked() throws Exception {
		var viewer = principal(SECOND, ApplicationScope.SPECTATOR);
		var directory = mock(V2PrincipalDirectory.class);
		when(directory.reauthorize(viewer)).thenReturn(viewer);
		var memberships = mock(MatchMembershipRepository.class);
		when(memberships.isActive(MATCH)).thenReturn(true);
		when(memberships.hasMatch(MATCH)).thenReturn(true);
		var setup = mock(SetupApplication.class);
		when(setup.spectatorView(MATCH)).thenReturn(new JsonObject().add("revision", 0));
		when(directory.authorizePublication(eq(MATCH), any(), any())).thenReturn(new com.fumbbl.ffb.server.match.V2PublicationAuthorization.Snapshot(Map.of(0, "spectator")));
		var access = new V2MatchAccess(memberships, directory, Clock.systemUTC());
		var adapter = adapter(bearer -> viewer, access, setup);
		var connection = new Connection();
		adapter.receive(connection, authenticate("auth", "viewer").toString());
		adapter.receive(connection, request("watch", "watch").add("spectatorChanges", true).add("matchId", MATCH).toString());
		assertEquals("ACCEPTED", code(connection, 1));
		when(memberships.isActive(MATCH)).thenReturn(false);
		var page = new JsonObject().add("formatVersion", 4).add("total", 2).add("next", 2)
			.add("from", 1).add("records", new JsonArray().add(new JsonObject().add("revision", 1)));
		when(setup.matchRecordPage(MATCH, 1, 1)).thenReturn(page);
		var read = request("matchRecordPage", "catch-up").add("matchId", MATCH).add("from", 1).add("limit", 1);
		adapter.receive(connection, read.toString());
		JsonObject reply = JsonObject.readFrom(connection.messages.get(2));
		assertEquals("ACCEPTED", reply.getString("code", null));
		assertEquals(page, reply.get("page"));
		assertEquals(Set.of("version", "type", "requestId", "code", "matchId", "page"), Set.copyOf(reply.names()));
		for (String operation : List.of("load", "replay")) {
			var result = request("matchResult", operation).add("matchId", MATCH).add("operation", operation);
			if ("replay".equals(operation)) result.add("index", 1);
			adapter.receive(connection, result.toString());
			assertEquals("AUTHORIZATION", code(connection, connection.messages.size() - 1));
		}
		when(memberships.hasMatch(MATCH)).thenReturn(false);
		adapter.receive(connection, read.set("requestId", "revoked").toString());
		assertEquals("NOT_FOUND", code(connection, connection.messages.size() - 1));
		verify(setup, times(1)).matchRecordPage(MATCH, 1, 1);
	}

	private BrowserV2Adapter pacingAdapter(AuthenticatedPrincipal home, V2MatchAccess access,
		SetupApplication setup, V2PreparationService preparation) {
		// Speed requests need no roster discovery or engine initialization.
		try (var ignored = mockConstruction(RosterCatalog.class)) {
			return new BrowserV2Adapter(bearer -> home, access, setup,
				mock(MatchService.class), preparation, mock(BrowserSavedTeamJson.class), new ComputerOpponentService(SERVICE_HASH));
		}
	}

	@Test void onlyDiagnosticsActivationCanDisablePacingBeforeTheFirstWorkerLoad() throws Exception {
		AuthenticatedPrincipal home = principal(FIRST, ApplicationScope.PLAYER);
		V2MatchAccess access = mock(V2MatchAccess.class);
		when(access.require(home, ApplicationScope.PLAYER)).thenReturn(home);
		when(access.playerRole(home, MATCH)).thenReturn("home");
		V2PreparationService preparation = mock(V2PreparationService.class);
		when(preparation.isComputerMatch(MATCH)).thenReturn(true);
		when(preparation.activeComputerRole(MATCH)).thenReturn("away");
		SetupApplication setup = mock(SetupApplication.class);
		when(setup.activate(eq("home"), any(PreparationCommand.Activate.class))).thenAnswer(call -> {
			assertEquals(new PreparationCommand.Activate("soak", MATCH, 2), call.getArgument(1));
			return preparedResponse();
		});
		BrowserV2Adapter adapter = pacingAdapter(home, access, setup, preparation);
		Connection player = new Connection();
		adapter.receive(player, authenticate("auth", "human").toString());
		JsonObject activate = request("preparedMatch", "activate").add("operation", "activate").add("expectedRevision", 2)
			.add("matchId", MATCH).add("soakSpeed", 0);
		adapter.receive(player, activate.toString());
		assertEquals("MALFORMED_MESSAGE", code(player, 1));
		adapter.configureDiagnostics(true);
		adapter.receive(player, activate.set("requestId", "soak").toString());
		assertEquals("ACCEPTED", code(player, 2));
		adapter.receive(player, request("computer", "status").add("operation", "speedStatus").add("matchId", MATCH).toString());
		assertEquals("SPEED_UNPACED", code(player, 3));
	}

	@Test void onlyHumanOpponentCanSetTransientSpeedForOptedInWorker() throws Exception {
		AuthenticatedPrincipal home = principal(FIRST, ApplicationScope.PLAYER);
		V2MatchAccess access = mock(V2MatchAccess.class);
		when(access.require(home, ApplicationScope.PLAYER)).thenReturn(home);
		when(access.playerRole(home, MATCH)).thenReturn("home");
		when(access.playerRole(home, SECOND)).thenReturn("away");
		V2PreparationService preparation = mock(V2PreparationService.class);
		when(preparation.computerMembershipRole(MATCH)).thenReturn("away");
		when(preparation.activeComputerRole(MATCH)).thenReturn("away");
		SetupApplication setup = mock(SetupApplication.class);
		when(setup.handleComputerWithOutcome(eq("away"), any(JsonObject.class))).thenAnswer(call -> {
			JsonObject load = call.getArgument(1);
			assertNull(load.get("pacing"));
			return outcome(new JsonObject().add("type", "setupState").add("requestId", load.get("requestId"))
				.add("code", "ACCEPTED").add("duplicate", false)
				.add("state", new JsonObject().add("matchId", MATCH).add("revision", 0)), false);
		});
		BrowserV2Adapter adapter = pacingAdapter(home, access, setup, preparation);
		Connection player = new Connection(), worker = new Connection();
		adapter.receive(player, authenticate("auth", "human").toString());
		adapter.receive(worker, request("authenticateComputer", "worker").add("serviceToken", SERVICE_TOKEN).toString());
		adapter.receive(worker, setup("load").add("pacing", true).toString());
		JsonObject envelope = JsonObject.readFrom(worker.messages.get(1));
		assertNull(envelope.get("state").asObject().get("pacing"));
		assertEquals(1, envelope.get("pacing").asObject().getDouble("speed", -1));
		JsonObject speed = request("computer", "speed").add("operation", "speed").add("matchId", MATCH).add("speed", 0.75);
		adapter.receive(player, speed.toString());
		assertEquals("ACCEPTED", code(player, 1));
		assertEquals(0.75, JsonObject.readFrom(worker.messages.get(2)).getDouble("speed", -1));
		adapter.receive(worker, speed.toString());
		assertEquals("UNSUPPORTED_MESSAGE", code(worker, 3));
		adapter.receive(player, speed.set("matchId", SECOND).toString());
		assertEquals("AUTHORIZATION", code(player, 2));
		adapter.receive(player, speed.set("matchId", MATCH).set("speed", 3).toString());
		assertEquals("MALFORMED_MESSAGE", code(player, 3));
		adapter.receive(player, speed.set("speed", 0).toString());
		assertEquals("MALFORMED_MESSAGE", code(player, 4));
		when(preparation.activeComputerRole(MATCH)).thenReturn(null);
		adapter.receive(player, speed.set("speed", 1).toString());
		assertEquals("AUTHORIZATION", code(player, 5));
	}

	@Test void computerServiceHasSeparateAuthenticationAndCanServeConcurrentMatches() throws Exception {
		AuthenticatedPrincipal home = principal(FIRST, ApplicationScope.PLAYER);
		V2MatchAccess access = mock(V2MatchAccess.class);
		when(access.require(home, ApplicationScope.PLAYER)).thenReturn(home);
		V2PreparationService preparation = mock(V2PreparationService.class);
		when(preparation.activeComputerMatches()).thenReturn(new V2PreparationService.ComputerInventory(List.of(MATCH)));
		when(preparation.isComputerMatch(MATCH)).thenReturn(true);
		when(preparation.computerMembershipRole(MATCH)).thenReturn("away");
		SetupApplication setup = mock(SetupApplication.class);
		when(setup.handleComputerWithOutcome(eq("away"), any(JsonObject.class))).thenAnswer(call -> {
			JsonObject request = call.getArgument(1);
			return outcome(new JsonObject().add("type", "setupState").add("requestId", request.getString("requestId", null))
				.add("code", "ACCEPTED").add("duplicate", false).add("storageGeneration", 7)
				.add("state", new JsonObject().add("matchId", MATCH).add("callerRole", "away")), false);
		});
		BrowserV2Adapter adapter = new BrowserV2Adapter(bearer -> home, access, setup,
			mock(MatchService.class), preparation, mock(BrowserSavedTeamJson.class),
			new com.fumbbl.ffb.server.match.ComputerOpponentService(SERVICE_HASH));
		Connection player = new Connection(), dispatcher = new Connection(), workerOne = new Connection(), workerTwo = new Connection();
		adapter.receive(player, authenticate("player-auth", "human").toString());
		adapter.receive(player, request("computer", "early").add("operation", "status").toString());
		adapter.receive(player, request("computer", "human-register").add("operation", "register").toString());
		adapter.receive(dispatcher, request("authenticateComputer", "bad").add("serviceToken", "invalid").toString());
		adapter.receive(dispatcher, request("authenticateComputer", "auth").add("serviceToken", SERVICE_TOKEN).toString());
		adapter.receive(dispatcher, request("computer", "register").add("operation", "register").toString());
		adapter.receive(player, request("computer", "ready").add("operation", "status").toString());
		adapter.receive(workerOne, request("authenticateComputer", "worker-1").add("serviceToken", SERVICE_TOKEN).toString());
		adapter.receive(workerTwo, request("authenticateComputer", "worker-2").add("serviceToken", SERVICE_TOKEN).toString());
		adapter.receive(workerOne, setup("load-1").add("seenGeneration", 0).add("seenRevision", -1).toString());
		adapter.receive(workerTwo, setup("load-2").toString());
		adapter.receive(workerOne, setup("save").set("operation", "saveRequest").add("expectedRevision", 0).toString());
		adapter.receive(workerOne, setup("human-match").set("matchId", SECOND).toString());
		assertEquals("UNAVAILABLE", code(player, 1));
		assertEquals("MALFORMED_MESSAGE", code(player, 2));
		assertEquals("AUTHENTICATION_FAILED", code(dispatcher, 0));
		assertEquals("ACCEPTED", code(dispatcher, 1));
		assertEquals("READY", code(dispatcher, 2));
		assertNull(JsonObject.readFrom(dispatcher.messages.get(2)).get("inventoryPending"));
		assertEquals("computerJobs", JsonObject.readFrom(dispatcher.messages.get(3)).getString("type", null));
		assertEquals(MATCH, JsonObject.readFrom(dispatcher.messages.get(3)).get("matches").asArray().get(0).asString());
		assertEquals("READY", code(player, 3));
		assertEquals("ACCEPTED", code(workerOne, 1));
		assertEquals(7, JsonObject.readFrom(workerOne.messages.get(1)).getLong("storageGeneration", -1));
		assertEquals(7, JsonObject.readFrom(workerOne.messages.get(2)).getLong("storageGeneration", -1));
		assertNull(JsonObject.readFrom(workerTwo.messages.get(1)).get("storageGeneration"));
		assertEquals("NOT_FOUND", code(workerOne, 3));
		assertEquals("ACCEPTED", code(workerTwo, 1));
		assertEquals(0, workerOne.closeStatusCode);
		assertEquals(0, workerTwo.closeStatusCode);
		adapter.disconnect(dispatcher);
		adapter.receive(player, request("computer", "offline").add("operation", "status").toString());
		assertEquals("UNAVAILABLE", code(player, 4));
	}

	@Test void activationDispatchesComputerMatchToRegisteredDaemon() throws Exception {
		AuthenticatedPrincipal home = principal(FIRST, ApplicationScope.PLAYER);
		V2MatchAccess access = mock(V2MatchAccess.class);
		when(access.require(home, ApplicationScope.PLAYER)).thenReturn(home);
		when(access.playerRole(home, MATCH)).thenReturn("home");
		V2PreparationService preparation = mock(V2PreparationService.class);
		when(preparation.activeComputerMatches()).thenReturn(new V2PreparationService.ComputerInventory(List.of()));
		when(preparation.isComputerMatch(MATCH)).thenReturn(true);
		when(preparation.computerMembershipRole(MATCH)).thenReturn("away");
		SetupApplication setup = mock(SetupApplication.class);
		when(setup.activate(eq("home"), any(PreparationCommand.Activate.class))).thenAnswer(call -> preparedResponse());
		when(setup.handlePlayerWithOutcome(eq("home"), any(JsonObject.class), any(String.class))).thenAnswer(call -> {
			JsonObject request = call.getArgument(1);
			return outcome(new JsonObject().add("type", "setupState").add("requestId", request.getString("requestId", null))
				.add("code", "ACCEPTED").add("duplicate", false).add("state", new JsonObject().add("matchId", MATCH)
					.add("callerRole", "home").add("revision", 7)), !"load".equals(request.getString("operation", null)));
		});
		when(setup.handleComputerWithOutcome(eq("away"), any(JsonObject.class))).thenAnswer(call -> {
			JsonObject request = call.getArgument(1);
			return outcome(new JsonObject().add("type", "setupState").add("requestId", request.getString("requestId", null))
				.add("code", "ACCEPTED").add("duplicate", false).add("state", new JsonObject().add("matchId", MATCH)
					.add("callerRole", "away").add("revision", 8)), true);
		});
		JsonObject reactionExpired = new JsonObject().add("matchId", MATCH).add("callerRole", "home").add("revision", 9);
		JsonObject proposalExpired = new JsonObject(reactionExpired).add("saveResume", new JsonObject().add("status", "ACTIVE"));
		when(setup.expireDecisions()).thenReturn(
			Map.of(MATCH, new SetupApplication.DeadlinePublication(reactionExpired, false, Optional.empty())),
			Map.of(MATCH, new SetupApplication.DeadlinePublication(proposalExpired, true, Optional.empty())));
		BrowserV2Adapter adapter = new BrowserV2Adapter(bearer -> home, access, setup,
			mock(MatchService.class), preparation, mock(BrowserSavedTeamJson.class),
			new com.fumbbl.ffb.server.match.ComputerOpponentService(SERVICE_HASH));
		Connection player = new Connection(), dispatcher = new Connection(), worker = new Connection();
		adapter.receive(player, authenticate("player-auth", "human").toString());
		adapter.receive(dispatcher, request("authenticateComputer", "service-auth").add("serviceToken", SERVICE_TOKEN).toString());
		adapter.receive(dispatcher, request("computer", "register").add("operation", "register").add("watchChanges", true).toString());
		JsonObject snapshot = JsonObject.readFrom(dispatcher.messages.get(1));
		assertEquals("computerJobs", snapshot.getString("type", null));
		assertEquals("register", snapshot.getString("requestId", null));
		assertEquals(0, snapshot.get("matches").asArray().size());
		assertEquals("READY", code(dispatcher, 2));
		adapter.receive(player, request("preparedMatch", "activate").add("operation", "activate").add("expectedRevision", 2)
			.add("matchId", MATCH).toString());
		assertEquals("ACCEPTED", code(player, 1));
		JsonObject activation = JsonObject.readFrom(dispatcher.messages.get(3));
		assertEquals("computerJobs", activation.getString("type", null));
		assertTrue(activation.get("requestId").isNull());
		assertEquals(MATCH, activation.get("matches").asArray().get(0).asString());
		adapter.receive(player, setup("load").toString());
		assertEquals(4, dispatcher.messages.size(), "A human load does not wake the dispatcher by itself");
		adapter.receive(player, setup("choice").set("operation", "choice").add("expectedRevision", 6)
			.add("promptId", "coin").add("optionId", "heads").toString());
		assertEquals(new JsonObject().add("type", "computerJobChanged").add("requestId", JsonValue.NULL)
			.add("matchId", MATCH).add("revision", 7).add("saveResumeChanged", false).add("version", 2), JsonObject.readFrom(dispatcher.messages.get(4)));

		adapter.receive(worker, request("authenticateComputer", "worker-auth").add("serviceToken", SERVICE_TOKEN).toString());
		adapter.receive(worker, setup("worker-choice").set("operation", "choice").add("expectedRevision", 7)
			.add("promptId", "coin").add("optionId", "heads").toString());
		assertEquals(5, dispatcher.messages.size(), "An acknowledged computer move does not wake its dispatcher");
		adapter.expireDecisions();
		assertEquals(9, JsonObject.readFrom(dispatcher.messages.get(5)).getInt("revision", -1));
		assertFalse(JsonObject.readFrom(dispatcher.messages.get(5)).getBoolean("saveResumeChanged", true));
		adapter.expireDecisions();
		JsonObject sameRevision = JsonObject.readFrom(dispatcher.messages.get(6));
		assertEquals(9, sameRevision.getInt("revision", -1));
		assertTrue(sameRevision.getBoolean("saveResumeChanged", false), "Proposal expiry wakes a worker parked at the same revision");

		for (String operation : List.of("saveRequest", "saveAccept", "saveReject", "saveCancel",
				"resumeRequest", "resumeAccept", "resumeReject", "resumeCancel")) {
			adapter.receive(player, setup(operation).set("operation", operation).toString());
			assertTrue(JsonObject.readFrom(dispatcher.messages.getLast()).getBoolean("saveResumeChanged", false), operation);
		}
		for (String operation : List.of("saveSomethingElse", "resumeSomethingElse", "concede")) {
			adapter.receive(player, setup(operation).set("operation", operation).toString());
			assertFalse(JsonObject.readFrom(dispatcher.messages.getLast()).getBoolean("saveResumeChanged", true), operation);
		}

		JsonObject abandoned = new JsonObject().add("matchId", MATCH).add("revision", 9)
			.add("saveResume", new JsonObject().add("status", "ABANDONED"));
		when(setup.expireDecisions()).thenReturn(Map.of(MATCH, new SetupApplication.DeadlinePublication(
			new JsonObject(abandoned).add("callerRole", "home"), false, Optional.of(new JsonObject(abandoned).add("callerRole", "away")))), Map.of());
		adapter.expireDecisions();
		assertEquals(new JsonObject().add("type", "computerJobEnded").add("requestId", JsonValue.NULL)
			.add("matchId", MATCH).add("version", 2), JsonObject.readFrom(dispatcher.messages.getLast()));
		int messagesAfterAbandonment = dispatcher.messages.size();
		adapter.expireDecisions();
		assertEquals(messagesAfterAbandonment, dispatcher.messages.size());
	}

	@Test void suspensionRetiresTheJobUntilAHumanProposesResume() throws Exception {
		AuthenticatedPrincipal home = principal(FIRST, ApplicationScope.PLAYER);
		V2MatchAccess access = mock(V2MatchAccess.class);
		when(access.require(home, ApplicationScope.PLAYER)).thenReturn(home);
		when(access.playerRole(home, MATCH)).thenReturn("home");
		V2PreparationService preparation = mock(V2PreparationService.class);
		when(preparation.isComputerMatch(MATCH)).thenReturn(true);
		when(preparation.computerMembershipRole(MATCH)).thenReturn("away");
		when(preparation.activeComputerMatches()).thenReturn(new V2PreparationService.ComputerInventory(List.of(MATCH)),
			new V2PreparationService.ComputerInventory(List.of()));
		SetupApplication setup = mock(SetupApplication.class);
		when(setup.handleComputerWithOutcome(eq("away"), any(JsonObject.class))).thenAnswer(call ->
			savedSetupOutcome(call.getArgument(1), "away", "SUSPENDED"));
		when(setup.handlePlayerWithOutcome(eq("home"), any(JsonObject.class), any(String.class))).thenAnswer(call ->
			savedSetupOutcome(call.getArgument(1), "home", "RESUME_PENDING"));
		BrowserV2Adapter adapter = new BrowserV2Adapter(bearer -> home, access, setup,
			mock(MatchService.class), preparation, mock(BrowserSavedTeamJson.class), new ComputerOpponentService(SERVICE_HASH));
		Connection player = new Connection(), dispatcher = new Connection(), worker = new Connection();
		adapter.receive(player, authenticate("player-auth", "human").toString());
		for (Connection service : List.of(dispatcher, worker))
			adapter.receive(service, request("authenticateComputer", "service-auth").add("serviceToken", SERVICE_TOKEN).toString());
		adapter.receive(dispatcher, request("computer", "register").add("operation", "register")
			.add("watchChanges", true).add("watchSuspension", true).toString());
		JsonObject ready = JsonObject.readFrom(dispatcher.messages.getLast());
		assertEquals("register", ready.getString("requestId", null));
		assertEquals("READY", ready.getString("code", null));
		assertNull(ready.get("inventoryPending"));

		adapter.receive(worker, setup("accept-save").set("operation", "saveAccept").toString());
		assertEquals(new JsonObject().add("type", "computerJobSuspended").add("requestId", JsonValue.NULL)
			.add("matchId", MATCH).add("version", 2), JsonObject.readFrom(dispatcher.messages.getLast()));
		int afterSuspend = dispatcher.messages.size();
		adapter.receive(worker, setup("load-saved").toString());
		assertEquals(afterSuspend, dispatcher.messages.size(), "The suspended job stops receiving change notices");
		adapter.receive(dispatcher, request("computer", "refresh").add("operation", "register")
			.add("watchChanges", true).add("watchSuspension", true).toString());
		assertTrue(JsonObject.readFrom(dispatcher.messages.get(afterSuspend)).get("matches").asArray().isEmpty());
		assertNull(JsonObject.readFrom(dispatcher.messages.getLast()).get("inventoryPending"));

		adapter.receive(player, setup("request-resume").set("operation", "resumeRequest").toString());
		JsonObject availability = JsonObject.readFrom(dispatcher.messages.get(dispatcher.messages.size() - 2));
		assertEquals("computerJobs", availability.getString("type", null));
		assertTrue(availability.get("requestId").isNull());
		assertEquals(MATCH, availability.get("matches").asArray().get(0).asString());
		assertTrue(JsonObject.readFrom(dispatcher.messages.getLast()).getBoolean("saveResumeChanged", false));
	}

	private SetupApplication.HandleOutcome savedSetupOutcome(JsonObject request, String role, String status) {
		JsonObject state = new JsonObject().add("matchId", MATCH).add("callerRole", role).add("revision", 7)
			.add("saveResume", new JsonObject().add("status", status));
		return outcome(new JsonObject().add("type", "setupState").add("requestId", request.getString("requestId", null))
			.add("code", "ACCEPTED").add("duplicate", false).add("state", state), true);
	}

	@Test void completedParticipantResultUsesV2EnvelopeAndSpectatorScopeCannotRead() throws Exception {
		AuthenticatedPrincipal player = principal(FIRST, ApplicationScope.PLAYER);
		AuthenticatedPrincipal spectator = principal(SECOND, ApplicationScope.SPECTATOR);
		AuthenticatedPrincipal outsider = principal("cccccccc-cccc-cccc-cccc-cccccccccccc", ApplicationScope.PLAYER);
		V2MatchAccess access = mock(V2MatchAccess.class);
		when(access.require(player, ApplicationScope.PLAYER)).thenReturn(player);
		when(access.playerRole(player, MATCH)).thenReturn("home");
		when(access.require(outsider, ApplicationScope.PLAYER)).thenReturn(outsider);
		when(access.playerRole(outsider, MATCH)).thenThrow(new MatchService.Failure("NOT_FOUND"));
		when(access.require(spectator, ApplicationScope.PLAYER)).thenThrow(new MatchService.Failure("AUTHORIZATION"));
		MatchService matches = mock(MatchService.class);
		FrozenTeam team = frozenTeam("The Reavers", "human", 1000000);
		MatchDocument active = new MatchDocument(MATCH, 3, "away", MatchDocument.Lifecycle.ACTIVATED,
			new MatchDocument.Member("home", "home", team), new MatchDocument.Member("away", "away", team));
		var resultConstructor = MatchService.Result.class.getDeclaredConstructor(MatchDocument.class, boolean.class);
		resultConstructor.setAccessible(true);
		var completed = CompactApplicationFixture.completed(active, 1234L);
		when(matches.load("home", MATCH)).thenReturn(resultConstructor.newInstance(completed, false));

		java.sql.Connection db = mock(java.sql.Connection.class);
		PreparedStatement query = mock(PreparedStatement.class);
		ResultSet row = mock(ResultSet.class);
		when(db.prepareStatement(any(String.class))).thenReturn(query);
		when(query.executeQuery()).thenReturn(row);
		when(row.next()).thenReturn(true);
		when(row.getInt(1)).thenReturn(4);
		when(row.getInt(2)).thenReturn(1);
		when(row.getBoolean(3)).thenReturn(true);
		when(row.getString(5)).thenReturn("0".repeat(64));
		when(row.getString(4)).thenReturn(new JsonObject().add("matchId", MATCH).add("revision", 1)
			.add("terminal", true).add("failed", false)
			.add("turns", new JsonArray()).add("board", new JsonObject().add("phase", "FULL_TIME")
				.add("homeScore", 1).add("awayScore", 0)).toString());
		var server = mock(FantasyFootballServer.class);
		new StartupFixture().install(server);
		var setup = SetupApplication.forLiveMatches(server, matches, () -> db, Clock.systemUTC(), new MatchMemoryBudget(),
			new MatchSafetyJournal(MatchSafetyJournal.Tracking.DISABLED));
		BrowserV2Adapter adapter = new BrowserV2Adapter(bearer -> "player".equals(bearer) ? player : "outsider".equals(bearer) ? outsider : spectator,
			access, setup, matches, mock(V2PreparationService.class), mock(BrowserSavedTeamJson.class));
		Connection participant = new Connection(), viewer = new Connection();
		adapter.receive(participant, authenticate("auth-1", "player").toString());
		adapter.receive(viewer, authenticate("auth-2", "spectator").toString());
		adapter.receive(participant, request("matchResult", "load").add("operation", "load").add("matchId", MATCH).toString());
		JsonObject loaded = JsonObject.readFrom(participant.messages.get(1));
		assertEquals(2, loaded.getInt("version", -1));
		assertEquals("ACCEPTED", loaded.getString("code", null));
		assertEquals(2, loaded.get("result").asObject().getInt("eventCount", -1));
		assertTrue(loaded.get("event").isNull());
		adapter.receive(participant, request("matchResult", "replay").add("operation", "replay").add("matchId", MATCH).add("index", 0).toString());
		assertEquals("REPLAY_UNSUPPORTED", code(participant, 2));
		adapter.receive(viewer, request("matchResult", "denied").add("operation", "load").add("matchId", MATCH).toString());
		assertEquals("AUTHORIZATION", code(viewer, 1));
		Connection unrelated = new Connection();
		adapter.receive(unrelated, authenticate("auth-3", "outsider").toString());
		adapter.receive(unrelated, request("matchResult", "outside-load").add("operation", "load").add("matchId", MATCH).toString());
		adapter.receive(unrelated, request("matchResult", "outside-replay").add("operation", "replay").add("matchId", MATCH).add("index", 0).toString());
		assertEquals("NOT_FOUND", code(unrelated, 1));
		assertEquals("NOT_FOUND", code(unrelated, 2));
		verify(matches).load("home", MATCH);
		verify(matches, never()).load(FIRST, MATCH);
		verify(matches, never()).load(outsider.accountId(), MATCH);
		verify(query).executeQuery();
	}

	@Test void rejectedAuthenticationDoesNotEchoOrLogProviderOrPrivatePayloads() throws Exception {
		String privatePayload = "sentinel-token sentinel-uid sentinel@example.invalid private-account private-team";
		Connection connection = new Connection();
		BrowserV2Adapter adapter = adapter(bearer -> { throw new IllegalStateException(privatePayload); }, mock(V2MatchAccess.class), mock(SetupApplication.class));
		ByteArrayOutputStream captured = new ByteArrayOutputStream();
		PrintStream originalOut = System.out, originalError = System.err;
		try (PrintStream capture = new PrintStream(captured, true, "UTF-8")) {
			System.setOut(capture); System.setErr(capture);
			adapter.receive(connection, authenticate("rejected", privatePayload).toString());
		} finally { System.setOut(originalOut); System.setErr(originalError); }
		for (String sentinel : privatePayload.split(" ")) {
			assertFalse(captured.toString("UTF-8").contains(sentinel));
			assertFalse(connection.messages.toString().contains(sentinel));
		}
	}

	@Test void unauthenticatedBrowseAndWatchAreDeniedBeforeAnyStateRead() throws Exception {
		V2MatchAccess access = mock(V2MatchAccess.class);
		when(access.browse(isNull())).thenThrow(new MatchService.Failure("AUTHENTICATION_REQUIRED"));
		doThrow(new MatchService.Failure("AUTHENTICATION_REQUIRED")).when(access).spectatorSnapshot(isNull(), eq(MATCH));
		SetupApplication setup = mock(SetupApplication.class);
		Connection connection = new Connection();
		BrowserV2Adapter adapter = adapter(bearer -> principal(FIRST, ApplicationScope.SPECTATOR), access, setup);

		adapter.receive(connection, request("browse", "browse").toString());
		adapter.receive(connection, request("watch", "watch").add("spectatorChanges", true).add("matchId", MATCH).toString());

		assertEquals("AUTHENTICATION_REQUIRED", code(connection, 0));
		assertEquals("AUTHENTICATION_REQUIRED", code(connection, 1));
		verify(setup, never()).spectatorView(any(String.class));
		verify(setup, never()).browseDocument(any(String.class));
	}

	@Test void plainBrowseAndExplicitlyDisabledDetailsKeepTheExactLegacyEntry() throws Exception {
		AuthenticatedPrincipal spectator = principal(SECOND, ApplicationScope.SPECTATOR);
		V2MatchAccess access = mock(V2MatchAccess.class);
		when(access.browse(spectator)).thenReturn(Collections.singletonList(MATCH));
		SetupApplication setup = mock(SetupApplication.class);
		BrowserV2Adapter adapter = adapter(bearer -> spectator, access, setup);
		Connection browser = new Connection();
		adapter.receive(browser, authenticate("auth", "viewer").toString());
		adapter.receive(browser, request("browse", "plain").toString());
		adapter.receive(browser, request("browse", "disabled").add("includeDetails", false).toString());
		JsonObject legacy = new JsonObject().add("matchId", MATCH).add("label", "Home vs Away");
		for (int index = 1; index <= 2; index++) {
			assertEquals("ACCEPTED", code(browser, index));
			assertEquals(legacy, JsonObject.readFrom(browser.messages.get(index)).get("matches").asArray().get(0));
		}
		verify(setup, never()).browseDocument(any(String.class));
	}

	@Test void browseRejectsNonBooleanDetailsFlagBeforeReadingMatches() throws Exception {
		AuthenticatedPrincipal spectator = principal(SECOND, ApplicationScope.SPECTATOR);
		V2MatchAccess access = mock(V2MatchAccess.class);
		SetupApplication setup = mock(SetupApplication.class);
		BrowserV2Adapter adapter = adapter(bearer -> spectator, access, setup);
		Connection browser = new Connection();
		adapter.receive(browser, authenticate("auth", "viewer").toString());
		adapter.receive(browser, request("browse", "null").add("includeDetails", JsonValue.NULL).toString());
		adapter.receive(browser, request("browse", "text").add("includeDetails", "true").toString());
		adapter.receive(browser, request("browse", "number").add("includeDetails", 1).toString());
		for (int index = 1; index <= 3; index++) assertEquals("MALFORMED_MESSAGE", code(browser, index));
		verify(access, never()).browse(spectator);
		verify(setup, never()).browseDocument(any(String.class));
	}

	@Test void browseProjectsOnlyPublicMatchFactsAndCountsLiveSpectators() throws Exception {
		AuthenticatedPrincipal spectator = principal(SECOND, ApplicationScope.SPECTATOR);
		V2MatchAccess access = mock(V2MatchAccess.class);
		when(access.browse(spectator)).thenReturn(Collections.singletonList(MATCH));
		SetupApplication setup = mock(SetupApplication.class);
		FrozenTeam home = frozenTeam("The Reavers", "human", 1000000);
		FrozenTeam away = frozenTeam("The Raiders", "orc", 1050000);
		MatchDocument document = new MatchDocument(MATCH, 3, "away", MatchDocument.Lifecycle.ACTIVATED,
			new MatchDocument.Member("home", "home", home), new MatchDocument.Member("away", "away", away));
		when(setup.browseDocuments(any(), any())).thenReturn(Map.of(MATCH, document));
		when(setup.browseStates(any(), any())).thenReturn(Map.of(MATCH, new JsonObject().add("phase", "PLAY").add("half", 2)
			.add("turn", 5).add("homeScore", 1).add("awayScore", 2).add("private-token", "never-send")));
		when(setup.spectatorView(MATCH)).thenReturn(new JsonObject().add("matchId", MATCH));
		AuthenticatedPrincipal watcherPrincipal = principal(FIRST, ApplicationScope.SPECTATOR);
		BrowserV2Adapter adapter = adapter(bearer -> "watcher".equals(bearer) ? watcherPrincipal : spectator, access, setup);
		Connection watcher = new Connection(), browser = new Connection();
		adapter.receive(watcher, authenticate("watcher-auth", "watcher").toString());
		adapter.receive(watcher, request("watch", "watch").add("spectatorChanges", true).add("matchId", MATCH).toString());
		adapter.receive(browser, authenticate("browse-auth", "viewer").toString());
		adapter.receive(browser, request("browse", "browse").add("includeDetails", true).toString());
		JsonObject entry = JsonObject.readFrom(browser.messages.get(1)).get("matches").asArray().get(0).asObject();
		JsonObject details = entry.get("details").asObject();
		assertEquals("Home vs Away", entry.getString("label", null));
		assertEquals("The Reavers", details.get("home").asObject().getString("name", null));
		assertEquals("Human", details.get("home").asObject().getString("type", null));
		assertEquals(1000000, details.get("home").asObject().getInt("teamValue", -1));
		assertTrue(details.get("home").asObject().get("coach").isNull());
		assertEquals("Orc", details.get("away").asObject().getString("type", null));
		assertEquals(1, details.getInt("spectators", -1));
		assertEquals(2, details.getInt("awayScore", -1));
		assertTrue(details.get("competition").isNull());
		assertFalse(entry.toString().contains("private-token"));
		assertFalse(entry.toString().contains("never-send"));
		assertFalse(entry.toString().contains(FIRST));
		when(setup.browseStates(any(), any())).thenReturn(Map.of());
		adapter.receive(browser, request("browse", "retry").add("includeDetails", true).toString());
		JsonObject fallback = JsonObject.readFrom(browser.messages.get(2)).get("matches").asArray().get(0).asObject().get("details").asObject();
		assertEquals("The Reavers", fallback.get("home").asObject().getString("name", null));
		assertTrue(fallback.get("homeScore").isNull());
	}

	@Test void browseLimitsEntriesAndKeepsUnavailableSummariesOptional() throws Exception {
		AuthenticatedPrincipal spectator = principal(SECOND, ApplicationScope.SPECTATOR);
		V2MatchAccess access = mock(V2MatchAccess.class);
		when(access.browse(spectator)).thenReturn(Collections.nCopies(101, MATCH));
		SetupApplication setup = mock(SetupApplication.class);
		when(setup.browseDocuments(any(), any())).thenReturn(Map.of());
		BrowserV2Adapter adapter = adapter(bearer -> spectator, access, setup);
		Connection browser = new Connection();
		adapter.receive(browser, authenticate("auth", "viewer").toString());
		adapter.receive(browser, request("browse", "browse").add("includeDetails", true).toString());
		JsonArray entries = JsonObject.readFrom(browser.messages.get(1)).get("matches").asArray();
		assertEquals(100, entries.size());
		assertEquals(2, entries.get(0).asObject().size());
		verify(setup).browseDocuments(any(), any());
	}

	@Test void computerBrowseUsesFrozenCoachNameAndPreservesLegacyIdentity() throws Exception {
		AuthenticatedPrincipal spectator = principal(SECOND, ApplicationScope.SPECTATOR);
		V2MatchAccess access = mock(V2MatchAccess.class);
		when(access.browse(spectator)).thenReturn(Collections.singletonList(MATCH));
		SetupApplication setup = mock(SetupApplication.class);
		ComputerOpponentService computers = new ComputerOpponentService(null);
		FrozenTeam home = frozenTeam("The Reavers", "human", 1000000);
		BrowserV2Adapter adapter = new BrowserV2Adapter(bearer -> spectator, access, setup,
			mock(MatchService.class), mock(V2PreparationService.class), mock(BrowserSavedTeamJson.class), computers);
		Connection browser = new Connection();
		adapter.receive(browser, authenticate("auth", "viewer").toString());
		String[] names = {null, "Gobbo “Wot Now?” Snotpick", "Coach Bugman - Random", null, "Bogruk the Almost Clever"};
		java.util.concurrent.atomic.AtomicLong nanos = new java.util.concurrent.atomic.AtomicLong();
		adapter.readClock(nanos::get);
		for (int index = 0; index < names.length; index++) {
			nanos.set(index * 2_000_000_000L);
			String opponentId = index < 3 ? ComputerOpponentService.BUGMAN_ID : ComputerOpponentService.BOGRUK_ID;
			FrozenTeam away = home.copyForMatch(computers.cloneTeamId(MATCH, opponentId), "away", computers.teamName(opponentId), names[index]);
			MatchDocument document = new MatchDocument(MATCH, 3, "away", MatchDocument.Lifecycle.ACTIVATED,
				new MatchDocument.Member("home", "home", home), new MatchDocument.Member("away", "away", away), Collections.emptyMap());
			if (index > 1) document = document.withComputer(computers.identity(MATCH, opponentId));
			when(setup.browseDocuments(any(), any())).thenReturn(Map.of(MATCH, document));
			adapter.receive(browser, request("browse", "coach-" + index).add("includeDetails", true).toString());
			JsonObject awayDetails = JsonObject.readFrom(browser.messages.get(index + 1)).get("matches").asArray()
				.get(0).asObject().get("details").asObject().get("away").asObject();
			assertEquals(index < 3 ? names[index] == null ? "Coach Bugman - Random" : names[index] : "Bogruk the Almost Clever", awayDetails.getString("coach", null));
			assertEquals(index < 3 ? "Bugman's Best" : "Bogruk's Almost Best", awayDetails.getString("name", null));
		}
	}

	@Test void initialFallbackAndReconnectShareTwoTokensAndPreserveFailureCodes() throws Exception {
		AuthenticatedPrincipal player = new AuthenticatedPrincipal(FIRST, EnumSet.of(ApplicationScope.PLAYER, ApplicationScope.SPECTATOR), Long.MAX_VALUE);
		V2MatchAccess access = mock(V2MatchAccess.class);
		when(access.browse(player)).thenReturn(List.of(MATCH));
		when(access.currentMatches(player, null)).thenReturn(List.of());
		SetupApplication setup = mock(SetupApplication.class);
		BrowserV2Adapter adapter = adapter(bearer -> player, access, setup);
		java.util.concurrent.atomic.AtomicLong nanos = new java.util.concurrent.atomic.AtomicLong();
		adapter.readClock(nanos::get);
		Connection connection = new Connection();
		for (int cycle = 0; cycle < 2; cycle++) {
			connection.messages.clear();
			adapter.receive(connection, authenticate("auth", "player").toString());
			adapter.receive(connection, request("browse", "bad").add("includeDetails", "unsupported-shape").toString());
			assertEquals("MALFORMED_MESSAGE", code(connection, 1));
			adapter.receive(connection, request("browse", "fallback").toString());
			adapter.receive(connection, request("currentMatches", "initial").add("after", JsonValue.NULL).toString());
			assertEquals("ACCEPTED", code(connection, 2)); assertEquals("ACCEPTED", code(connection, 3));
			adapter.receive(connection, request("browse", "exhausted").add("includeDetails", true).toString());
			assertEquals("RATE_LIMITED", code(connection, 4));
			assertEquals("exhausted", JsonObject.readFrom(connection.messages.get(4)).getString("requestId", null));
			nanos.addAndGet(2_000_000_000L);
			adapter.receive(connection, request("browse", "refilled").toString());
			assertEquals("ACCEPTED", code(connection, 5));
			adapter.disconnect(connection);
		}
		verify(setup, never()).browseStates(eq(List.of(MATCH)), any());
		verify(setup, never()).browseDocuments(eq(List.of(MATCH)), any());
		verify(access, times(4)).browse(player);
	}

	@Test void socketWorkerReceiveRejectsExpiredDeadlineBeforeRepositoryReadsWithCorrelation() throws Exception {
		AtomicLong nanos = new AtomicLong();
		BrowserRequestTiming timing = new BrowserRequestTiming(nanos::get, line -> { });
		AuthenticatedPrincipal player = principal(FIRST, ApplicationScope.SPECTATOR);
		V2MatchAccess access = mock(V2MatchAccess.class);
		when(access.browse(player)).thenAnswer(call -> { nanos.set(1_950_000_000L); return List.of(MATCH); });
		MatchRepository repository = mock(MatchRepository.class, CALLS_REAL_METHODS);
		MatchService matches = new MatchService(repository, null, null);
		JdbcConnections connections = mock(JdbcConnections.class);
		SetupApplication setup = SetupApplication.forLiveMatches(null, matches, connections, Clock.systemUTC(),
			new MatchMemoryBudget(), new MatchSafetyJournal(MatchSafetyJournal.Tracking.DISABLED));
		BrowserV2Adapter adapter = adapter(bearer -> player, access, setup);
		FantasyFootballServer server = mock(FantasyFootballServer.class);
		ServerCommunication communication = mock(ServerCommunication.class);
		when(server.getCommunication()).thenReturn(communication);
		when(communication.execute(any(Runnable.class))).thenAnswer(call -> { ((Runnable) call.getArgument(0)).run(); return true; });
		Session session = mock(Session.class); RemoteEndpoint remote = mock(RemoteEndpoint.class);
		when(session.isOpen()).thenReturn(true); when(session.getRemote()).thenReturn(remote);
		List<String> replies = new ArrayList<>();
		doAnswer(call -> { replies.add(call.getArgument(0)); ((WriteCallback) call.getArgument(1)).writeSuccess(); return null; })
			.when(remote).sendString(any(String.class), any(WriteCallback.class));
		BrowserMatchTransport transport = new BrowserMatchTransport(server, timing);
		try {
			BrowserMatchSocket socket = new BrowserMatchSocket(server, adapter, transport); socket.onConnect(session);
			socket.onText(authenticate("auth", "player").toString());
			socket.onText(request("browse", "deadline").add("includeDetails", true).toString());
			JsonObject response = JsonObject.readFrom(replies.get(1));
			assertEquals("RATE_LIMITED", response.getString("code", null));
			assertEquals("deadline", response.getString("requestId", null));
			verify(repository, never()).find(any());
			verify(connections, never()).open();
			assertEquals(2, transport.getMetrics().toJson().get("workerTasks").asArray().get(0).asObject().getInt("count", -1));
			socket.onClose(1000, "done");
		} finally { transport.destroy(); }
	}

	@Test void alternatingReadTypesAndDisconnectUseOneDeterministicConnectionBucket() throws Exception {
		AtomicLong nanos = new AtomicLong();
		AuthenticatedPrincipal player = new AuthenticatedPrincipal(FIRST, EnumSet.of(ApplicationScope.PLAYER, ApplicationScope.SPECTATOR), Long.MAX_VALUE);
		V2MatchAccess access = mock(V2MatchAccess.class);
		when(access.browse(player)).thenReturn(List.of()); when(access.currentMatches(player, null)).thenReturn(List.of());
		BrowserV2Adapter adapter = adapter(bearer -> player, access, mock(SetupApplication.class)); adapter.readClock(nanos::get);
		Connection connection = new Connection();
		adapter.receive(connection, authenticate("auth", "player").toString());
		adapter.receive(connection, request("browse", "first").toString());
		adapter.receive(connection, request("currentMatches", "second").add("after", JsonValue.NULL).toString());
		nanos.set(1_999_999_999L);
		adapter.receive(connection, request("browse", "early").toString()); assertEquals("RATE_LIMITED", code(connection, 3));
		nanos.incrementAndGet();
		adapter.receive(connection, request("currentMatches", "refill").add("after", JsonValue.NULL).toString()); assertEquals("ACCEPTED", code(connection, 4));
		adapter.disconnect(connection); // Same clock: reconnect must discard exhausted bucket.
		adapter.receive(connection, authenticate("reauth", "player").toString());
		adapter.receive(connection, request("currentMatches", "fresh1").add("after", JsonValue.NULL).toString());
		adapter.receive(connection, request("browse", "fresh2").toString());
		assertEquals("ACCEPTED", code(connection, 6)); assertEquals("ACCEPTED", code(connection, 7));
	}

	@Test void aggregateReadAdmissionAndPersistenceFailuresRemainDistinct() throws Exception {
		AuthenticatedPrincipal player = principal(FIRST, ApplicationScope.SPECTATOR);
		V2MatchAccess access = mock(V2MatchAccess.class);
		when(access.browse(player)).thenReturn(List.of(MATCH));
		SetupApplication setup = mock(SetupApplication.class);
		when(setup.browseDocuments(any(), any())).thenThrow(new com.fumbbl.ffb.server.db.JdbcConnections.NotStarted(), new SQLException("storage"));
		BrowserV2Adapter adapter = adapter(bearer -> player, access, setup);
		Connection connection = new Connection();
		adapter.receive(connection, authenticate("auth", "player").toString());
		adapter.receive(connection, request("browse", "budget").add("includeDetails", true).toString());
		adapter.receive(connection, request("browse", "storage").add("includeDetails", true).toString());
		assertEquals("RATE_LIMITED", code(connection, 1)); assertEquals("PERSISTENCE_FAILED", code(connection, 2));
	}

	private FrozenTeam frozenTeam(String name, String roster, int value) {
		return new FrozenTeam(MATCH, 1, "home", RosterCatalog.RULESET, RosterCatalog.VERSION, roster,
			RosterCatalog.PRESET, RosterCatalog.VERSION, null,
			name, value, 1150000, 0, Collections.emptyList(), Collections.emptyMap(),
			new JsonObject().add("name", "orc".equals(roster) ? "Orc" : "Human").toString());
	}

	@Test void scopedPrincipalWithoutPersistedMembershipCannotReachSetupEvenOnRetry() throws Exception {
		V2MatchAccess access = mock(V2MatchAccess.class);
		AuthenticatedPrincipal principal = new AuthenticatedPrincipal(FIRST, EnumSet.of(ApplicationScope.PLAYER, ApplicationScope.SPECTATOR), Long.MAX_VALUE);
		when(access.require(eq(principal), eq(ApplicationScope.PLAYER))).thenReturn(principal);
		when(access.playerRole(eq(principal), eq(MATCH))).thenThrow(new MatchService.Failure("NOT_FOUND"));
		SetupApplication setup = mock(SetupApplication.class);
		Connection connection = new Connection();
		BrowserV2Adapter adapter = adapter(bearer -> principal, access, setup);

		adapter.receive(connection, authenticate("auth", "first").toString());
		adapter.receive(connection, setup("setup-1").toString());
		adapter.receive(connection, setup("setup-2").toString());

		assertEquals("NOT_FOUND", code(connection, 1));
		assertEquals("NOT_FOUND", code(connection, 2));
		verify(setup, never()).handlePlayerWithOutcome(any(String.class), any(JsonObject.class), any(String.class));
	}

	@Test void replacedConnectionCannotReauthenticateOrProcessQueuedMessages() throws Exception {
		V2MatchAccess access = mock(V2MatchAccess.class);
		BrowserV2Adapter adapter = adapter(bearer -> principal(FIRST, ApplicationScope.SPECTATOR), access, mock(SetupApplication.class));
		Connection older = new Connection(), newer = new Connection();

		adapter.receive(older, authenticate("old", "same-account").toString());
		adapter.receive(newer, authenticate("new", "same-account").toString());
		int replacedMessages = older.messages.size();
		adapter.receive(older, authenticate("stale-auth", "same-account").toString());
		adapter.receive(older, request("browse", "after-replacement").toString());

		assertEquals("CONNECTION_REPLACED", code(older, 1));
		assertEquals(replacedMessages, older.messages.size());
		assertEquals(1008, older.closeStatusCode);
		assertEquals("ACCEPTED", code(newer, 0));
	}

	@Test void replacingAConnectionRemovesItsLiveMatchSubscription() throws Exception {
		V2MatchAccess access = mock(V2MatchAccess.class);
		AuthenticatedPrincipal actor = principal(FIRST, ApplicationScope.PLAYER);
		AuthenticatedPrincipal spectator = principal(SECOND, ApplicationScope.SPECTATOR);
		when(access.require(eq(actor), eq(ApplicationScope.PLAYER))).thenReturn(actor);
		when(access.playerRole(actor, MATCH)).thenReturn("home");
		SetupApplication setup = mock(SetupApplication.class);
		when(setup.spectatorView(MATCH)).thenReturn(new JsonObject().add("matchId", MATCH).add("phase", "PLAY"));
		SetupApplication.HandleOutcome change = outcome(new JsonObject().add("code", "ACCEPTED")
			.add("state", new JsonObject().add("matchId", MATCH).add("phase", "PLAY")), true);
		when(setup.handlePlayerWithOutcome(any(String.class), any(JsonObject.class), any(String.class))).thenReturn(change);
		BrowserV2Adapter adapter = adapter(bearer -> "actor".equals(bearer) ? actor : spectator, access, setup);
		Connection player = new Connection(), older = new Connection(), newer = new Connection();
		adapter.receive(player, authenticate("a", "actor").toString());
		adapter.receive(older, authenticate("old", "viewer").toString());
		adapter.receive(older, request("watch", "watch").add("spectatorChanges", true).add("matchId", MATCH).toString());
		adapter.receive(newer, authenticate("new", "viewer").toString());
		assertEquals("CONNECTION_REPLACED", code(older, 2));
		adapter.receive(player, setup("change").set("operation", "saveRequest").toString());
		assertEquals(3, older.messages.size());
		assertEquals(1, newer.messages.size());
		assertEquals(2, player.messages.size());
		verify(access, never()).require(spectator, ApplicationScope.SPECTATOR);
	}

	@Test void broadcastRechecksRecipientAccessAndWithholdsStateWhenItIsNoLongerAuthorized() throws Exception {
		V2MatchAccess access = mock(V2MatchAccess.class);
		new PublicationTestGrants().allow(access, target -> null);
		AuthenticatedPrincipal source = principal(FIRST, ApplicationScope.PLAYER);
		AuthenticatedPrincipal recipient = principal(SECOND, ApplicationScope.PLAYER);
		when(access.require(any(AuthenticatedPrincipal.class), eq(ApplicationScope.PLAYER))).thenAnswer(call -> call.getArgument(0));
		when(access.playerRole(eq(source), eq(MATCH))).thenReturn("home");
		when(access.playerRole(eq(recipient), eq(MATCH))).thenReturn("away").thenThrow(new MatchService.Failure("AUTHENTICATION_REQUIRED"));
		SetupApplication setup = mock(SetupApplication.class);
		when(setup.handlePlayerWithOutcome(any(String.class), any(JsonObject.class), any(String.class))).thenAnswer(call ->
			outcome(new JsonObject().add("code", "ACCEPTED")
				.add("state", new JsonObject().add("matchId", MATCH).add("phase", "PLAY")),
				!"load".equals(((JsonObject) call.getArgument(1)).getString("operation", ""))));
		BrowserV2Adapter adapter = adapter(bearer -> "first".equals(bearer) ? source : recipient, access, setup);
		Connection first = new Connection(), second = new Connection();

		adapter.receive(first, authenticate("a", "first").toString());
		adapter.receive(second, authenticate("b", "second").toString());
		adapter.receive(second, setup("recipient-load").toString());
		adapter.receive(first, setup("source-update").set("operation", "submit").toString());

		verify(access, times(1)).playerRole(eq(recipient), eq(MATCH));
		assertEquals("VIEW_UNAVAILABLE", code(second, 2));
		assertEquals(3, second.messages.size());
	}

	private BrowserV2Adapter adapter(V2PrincipalAuthenticator authenticator, V2MatchAccess access, SetupApplication setup) {
		return adapter(authenticator, access, setup, mock(V2PreparationService.class));
	}

	@Test void reconciledCompletionNotifiesAuthorizedOpponentOnceEvenOnDuplicateLoad() throws Exception {
		V2MatchAccess access = mock(V2MatchAccess.class);
		new PublicationTestGrants().allow(access, target -> "away");
		AuthenticatedPrincipal home = principal(FIRST, ApplicationScope.PLAYER), away = principal(SECOND, ApplicationScope.PLAYER);
		when(access.require(any(AuthenticatedPrincipal.class), eq(ApplicationScope.PLAYER))).thenAnswer(call -> call.getArgument(0));
		when(access.playerRole(home, MATCH)).thenReturn("home"); when(access.playerRole(away, MATCH)).thenReturn("away");
		SetupApplication setup = mock(SetupApplication.class);
		when(setup.handlePlayerWithOutcome(any(String.class), any(JsonObject.class), any(String.class))).thenAnswer(call -> {
			JsonObject request = call.getArgument(1);
			return outcome(new JsonObject().add("code", "ACCEPTED").add("duplicate", true)
				.add("state", new JsonObject().add("matchId", MATCH).add("phase", "FULL_TIME")),
				"reconcile".equals(request.getString("requestId", "")));
		});
		when(setup.handle(any(String.class), any(JsonObject.class))).thenAnswer(call -> new JsonObject().add("code", "ACCEPTED")
			.add("duplicate", false).add("state", new JsonObject().add("matchId", MATCH).add("phase", "FULL_TIME")));
		BrowserV2Adapter adapter = adapter(bearer -> "home".equals(bearer) ? home : away, access, setup);
		Connection first = new Connection(), second = new Connection();
		adapter.receive(first, authenticate("a", "home").toString()); adapter.receive(second, authenticate("b", "away").toString());
		adapter.receive(second, setup("subscribe").toString());
		adapter.receive(first, setup("reconcile").toString());
		assertEquals(3, second.messages.size());
		assertEquals("coachOffer", JsonObject.readFrom(second.messages.get(2)).getString("type", null));
		adapter.receive(first, setup("again").toString());
		assertEquals(3, second.messages.size());
		verify(access, times(1)).playerRole(away, MATCH);
	}

	@Test void creatorIsNotifiedOfOpponentJoinAndActivationIncludingExactRetry() throws Exception {
		V2MatchAccess access = mock(V2MatchAccess.class);
		new PublicationTestGrants().allow(access, target -> "home");
		AuthenticatedPrincipal home = principal(FIRST, ApplicationScope.PLAYER), away = principal(SECOND, ApplicationScope.PLAYER);
		when(access.require(any(AuthenticatedPrincipal.class), eq(ApplicationScope.PLAYER))).thenAnswer(call -> call.getArgument(0));
		when(access.playerRole(home, MATCH)).thenReturn("home"); when(access.playerRole(away, MATCH)).thenReturn("away");
		V2PreparationService preparation = mock(V2PreparationService.class);
		when(preparation.handle(any(String.class), any(PreparationCommand.ForAccount.class))).thenAnswer(call -> preparedResponse());
		SetupApplication setup = mock(SetupApplication.class);
		when(setup.activate(eq("away"), any(PreparationCommand.Activate.class))).thenAnswer(call -> new PreparationResult("test", "ACCEPTED", true, "away", preparedResponse().document(), null, null));
		BrowserV2Adapter adapter = adapter(bearer -> "home".equals(bearer) ? home : away, access, setup, preparation);
		Connection creator = new Connection(), opponent = new Connection();
		adapter.receive(creator, authenticate("a", "home").toString()); adapter.receive(opponent, authenticate("b", "away").toString());
		adapter.receive(creator, request("preparedMatch", "create").add("operation", "create").add("teamId", MATCH).add("expectedDocumentVersion", 1).toString());
		adapter.receive(opponent, request("preparedMatch", "join").add("operation", "join").add("teamId", MATCH).add("expectedDocumentVersion", 1).add("invitationCode", "abcdefghijklmnopqrstuv").toString());
		adapter.receive(opponent, request("preparedMatch", "activate").add("operation", "activate").add("expectedRevision", 2).add("matchId", MATCH).toString());
		assertEquals(4, creator.messages.size());
		for (int index = 2; index < 4; index++) {
			JsonObject notice = JsonObject.readFrom(creator.messages.get(index));
			assertEquals("preparationChanged", notice.getString("type", null));
			assertEquals(MATCH, notice.getString("matchId", null));
			assertTrue(notice.get("requestId").isNull()); assertEquals(5, notice.size());
		}
		verify(access, never()).playerRole(home, MATCH);
		adapter.disconnect(creator);
		adapter.receive(opponent, request("preparedMatch", "again").add("operation", "activate").add("expectedRevision", 2).add("matchId", MATCH).toString());
		assertEquals(4, creator.messages.size());
	}

	@Test void revokedPreparationRecipientGetsNoMatchNotificationOrState() throws Exception {
		V2MatchAccess access = mock(V2MatchAccess.class);
		new PublicationTestGrants().allow(access, target -> null);
		AuthenticatedPrincipal home = principal(FIRST, ApplicationScope.PLAYER), away = principal(SECOND, ApplicationScope.PLAYER);
		when(access.require(any(AuthenticatedPrincipal.class), eq(ApplicationScope.PLAYER))).thenAnswer(call -> call.getArgument(0));
		when(access.playerRole(home, MATCH)).thenThrow(new MatchService.Failure("AUTHENTICATION_REQUIRED"));
		V2PreparationService preparation = mock(V2PreparationService.class);
		when(preparation.handle(any(String.class), any(PreparationCommand.ForAccount.class))).thenAnswer(call -> preparedResponse());
		BrowserV2Adapter adapter = adapter(bearer -> "home".equals(bearer) ? home : away, access, mock(SetupApplication.class), preparation);
		Connection creator = new Connection(), opponent = new Connection();
		adapter.receive(creator, authenticate("a", "home").toString()); adapter.receive(opponent, authenticate("b", "away").toString());
		adapter.receive(creator, request("preparedMatch", "create").add("operation", "create").add("teamId", MATCH).add("expectedDocumentVersion", 1).toString());
		adapter.receive(opponent, request("preparedMatch", "join").add("operation", "join").add("teamId", MATCH).add("expectedDocumentVersion", 1).add("invitationCode", "abcdefghijklmnopqrstuv").toString());
		assertEquals("VIEW_UNAVAILABLE", code(creator, 2));
		assertFalse(creator.messages.get(2).contains(MATCH));
		adapter.receive(opponent, request("preparedMatch", "retry").add("operation", "join").add("teamId", MATCH).add("expectedDocumentVersion", 1).add("invitationCode", "abcdefghijklmnopqrstuv").toString());
		assertEquals(3, creator.messages.size());
	}

	private SetupApplication.HandleOutcome outcome(JsonObject response, boolean publish) {
		if (response.get("requestId") == null) response.add("requestId", "test");
		SetupApplication.HandleOutcome outcome = mock(SetupApplication.HandleOutcome.class);
		when(outcome.response()).thenReturn(response);
		when(outcome.publish()).thenReturn(publish);
		return outcome;
	}

	@Test void authorizedSpectatorReceivesFinalPublicFrameThenLeavesLiveViewerSet() throws Exception {
		V2MatchAccess access = mock(V2MatchAccess.class);
		new PublicationTestGrants().allow(access, target -> "spectator");
		AuthenticatedPrincipal actor = principal(FIRST, ApplicationScope.PLAYER);
		AuthenticatedPrincipal spectator = principal(SECOND, ApplicationScope.SPECTATOR);
		when(access.require(eq(actor), eq(ApplicationScope.PLAYER))).thenReturn(actor);
		when(access.require(eq(spectator), eq(ApplicationScope.SPECTATOR))).thenReturn(spectator);
		when(access.playerRole(actor, MATCH)).thenReturn("home");
		SetupApplication setup = mock(SetupApplication.class);
		when(setup.coachChange(MATCH, 1)).thenReturn(new com.fumbbl.ffb.server.match.CoachChange(new JsonObject().add("revision", 1), new JsonObject().add("matchId", MATCH).add("revision", 1)));
		when(setup.spectatorView(MATCH)).thenReturn(new JsonObject().add("matchId", MATCH).add("phase", "PLAY"));
		when(setup.handlePlayerWithOutcome(any(String.class), any(JsonObject.class), any(String.class))).thenAnswer(call ->
			outcome(new JsonObject().add("code", "ACCEPTED").add("duplicate", false)
				.add("state", new JsonObject().add("matchId", MATCH).add("phase", "FULL_TIME").add("revision", 1).add("callerRole", "home")), true));
		BrowserV2Adapter adapter = adapter(bearer -> "actor".equals(bearer) ? actor : spectator, access, setup);
		Connection player = new Connection(), viewer = new Connection();
		adapter.receive(player, authenticate("actor-auth", "actor").toString());
		adapter.receive(viewer, authenticate("viewer-auth", "viewer").toString());
		adapter.receive(viewer, request("watch", "watch").add("spectatorChanges", true).add("matchId", MATCH).toString());
		adapter.receive(player, setup("finish").set("operation", "confirm").toString());

		assertEquals(3, viewer.messages.size());
		JsonObject finalFrame = JsonObject.readFrom(viewer.messages.get(2));
		assertEquals("spectator", finalFrame.get("status").asObject().get("sections").asObject().getString("callerRole", null));
		assertTrue(finalFrame.get("requestId").isNull());
		adapter.receive(player, setup("retry").set("operation", "confirm").toString());
		assertEquals(3, viewer.messages.size());
		verify(access, times(1)).spectatorSnapshot(spectator, MATCH);
		verify(access, never()).require(spectator, ApplicationScope.SPECTATOR);
	}

	@Test void revokedSpectatorIsRemovedWithoutPreventingAuthorizedPeerUpdate() throws Exception {
		V2MatchAccess access = mock(V2MatchAccess.class);
		AuthenticatedPrincipal actor = principal(FIRST, ApplicationScope.PLAYER);
		AuthenticatedPrincipal peer = principal(SECOND, ApplicationScope.PLAYER);
		AuthenticatedPrincipal spectator = principal("cccccccc-cccc-cccc-cccc-cccccccccccc", ApplicationScope.SPECTATOR);
		new PublicationTestGrants().allow(access, target -> target.principal() == spectator ? "spectator" : "away");
		when(access.require(eq(actor), eq(ApplicationScope.PLAYER))).thenReturn(actor);
		when(access.require(eq(peer), eq(ApplicationScope.PLAYER))).thenReturn(peer);
		when(access.require(eq(spectator), eq(ApplicationScope.SPECTATOR))).thenThrow(new MatchService.Failure("AUTHORIZATION"));
		when(access.playerRole(actor, MATCH)).thenReturn("home");
		when(access.playerRole(peer, MATCH)).thenReturn("away");
		SetupApplication setup = mock(SetupApplication.class);
		when(setup.spectatorView(MATCH)).thenReturn(new JsonObject().add("matchId", MATCH).add("phase", "PLAY"));
		when(setup.handlePlayerWithOutcome(any(String.class), any(JsonObject.class), any(String.class))).thenAnswer(call -> {
			JsonObject request = call.getArgument(1);
			return outcome(new JsonObject().add("code", "ACCEPTED").add("duplicate", false)
				.add("state", new JsonObject().add("matchId", MATCH).add("phase", "PLAY")),
				!"load".equals(request.getString("operation", "")));
		});
		when(setup.residentPublication(MATCH, "away", false)).thenReturn(new JsonObject().add("code", "ACCEPTED")
			.add("state", new JsonObject().add("matchId", MATCH).add("phase", "PLAY")));
		BrowserV2Adapter adapter = adapter(bearer -> "actor".equals(bearer) ? actor : "peer".equals(bearer) ? peer : spectator, access, setup);
		Connection player = new Connection(), other = new Connection(), viewer = new Connection();
		adapter.receive(player, authenticate("a", "actor").toString());
		adapter.receive(other, authenticate("b", "peer").toString());
		adapter.receive(viewer, authenticate("c", "viewer").toString());
		adapter.receive(other, setup("subscribe").toString());
		adapter.receive(viewer, request("watch", "watch").add("spectatorChanges", true).add("matchId", MATCH).toString());
		new PublicationTestGrants().allow(access, target -> target.principal() == spectator ? null : "away");
		adapter.receive(player, setup("change").set("operation", "saveRequest").toString());

		assertEquals("VIEW_UNAVAILABLE", code(viewer, 2));
		assertFalse(viewer.messages.get(2).contains(MATCH));
		assertEquals("ACCEPTED", code(other, 2));
		adapter.receive(player, setup("again").set("operation", "saveCancel").toString());
		assertEquals(3, viewer.messages.size());
		assertEquals(4, other.messages.size());
	}

	@Test void deniedWatchRemovesSpectatorBeforeTheNextStagedUpdate() throws Exception {
		AuthenticatedPrincipal actor = principal(FIRST, ApplicationScope.PLAYER);
		AuthenticatedPrincipal spectator = principal(SECOND, ApplicationScope.SPECTATOR);
		MatchMembershipRepository memberships = mock(MatchMembershipRepository.class);
		when(memberships.find(MATCH, FIRST)).thenReturn(new MatchMembership(MATCH, FIRST, "home"));
		when(memberships.isActive(MATCH)).thenReturn(true);
		V2PrincipalDirectory directory = mock(V2PrincipalDirectory.class);
		when(directory.reauthorize(any())).thenAnswer(call -> call.getArgument(0));
		when(directory.authorizePublication(eq(MATCH), any(), any())).thenReturn(new com.fumbbl.ffb.server.match.V2PublicationAuthorization.Snapshot(Map.of(0, "spectator")));
		V2MatchAccess access = new V2MatchAccess(memberships, directory, Clock.systemUTC());
		SetupApplication setup = stagedSetup();
		when(setup.spectatorView(MATCH)).thenReturn(new JsonObject().add("matchId", MATCH));
		BrowserV2Adapter adapter = adapter(bearer -> "actor".equals(bearer) ? actor : spectator, access, setup);
		Connection source = new Connection(), viewer = new Connection();
		adapter.receive(source, authenticate("actor-auth", "actor").toString());
		adapter.receive(viewer, authenticate("viewer-auth", "spectator").toString());
		adapter.receive(viewer, request("watch", "subscribe").add("spectatorChanges", true).add("matchId", MATCH).toString());
		assertEquals("ACCEPTED", code(viewer, 1));

		adapter.receive(viewer, setup("player-only").toString());
		assertEquals("AUTHORIZATION", code(viewer, 2));
		sendPlacement(adapter, source, "placement-before-denial");
		assertEquals("stagedPlacement", JsonObject.readFrom(viewer.messages.get(3)).getString("type", null));

		when(directory.reauthorize(spectator)).thenReturn(principal(SECOND, ApplicationScope.PLAYER));
		adapter.receive(viewer, request("watch", "denied-watch").add("spectatorChanges", true).add("matchId", MATCH).toString());
		assertEquals("AUTHORIZATION", code(viewer, 4));
		sendPlacement(adapter, source, "placement-after-denial");
		assertEquals(5, viewer.messages.size());
		assertEquals("ACCEPTED", code(source, 2));
	}

	@Test void missingPlayerMembershipRemovesOnlyTheMatchingEnrollment() throws Exception {
		AuthenticatedPrincipal actor = principal(FIRST, ApplicationScope.PLAYER);
		AuthenticatedPrincipal player = principal(SECOND, ApplicationScope.PLAYER);
		MatchMembershipRepository memberships = mock(MatchMembershipRepository.class);
		when(memberships.find(MATCH, FIRST)).thenReturn(new MatchMembership(MATCH, FIRST, "home"));
		when(memberships.find(MATCH, SECOND)).thenReturn(new MatchMembership(MATCH, SECOND, "away"));
		V2PrincipalDirectory directory = mock(V2PrincipalDirectory.class);
		when(directory.reauthorize(any())).thenAnswer(call -> call.getArgument(0));
		V2MatchAccess access = new V2MatchAccess(memberships, directory, Clock.systemUTC());
		BrowserV2Adapter adapter = adapter(bearer -> "actor".equals(bearer) ? actor : player, access, stagedSetup());
		Connection source = new Connection(), viewer = new Connection();
		adapter.receive(source, authenticate("actor-auth", "actor").toString());
		adapter.receive(viewer, authenticate("viewer-auth", "player").toString());
		adapter.receive(viewer, setup("subscribe").toString());
		assertEquals("ACCEPTED", code(viewer, 1));

		adapter.receive(viewer, setup("unrelated-match").set("matchId", FIRST).toString());
		assertEquals("NOT_FOUND", code(viewer, 2));
		doThrow(new SQLException("Unavailable")).when(memberships).find(MATCH, SECOND);
		adapter.receive(viewer, setup("transient").toString());
		assertEquals("PERSISTENCE_FAILED", code(viewer, 3));
		sendPlacement(adapter, source, "placement-before-removal");
		assertEquals("stagedPlacement", JsonObject.readFrom(viewer.messages.get(4)).getString("type", null));

		doReturn(null).when(memberships).find(MATCH, SECOND);
		adapter.receive(viewer, setup("removed-membership").toString());
		assertEquals("NOT_FOUND", code(viewer, 5));
		sendPlacement(adapter, source, "placement-after-removal");
		assertEquals(6, viewer.messages.size());
		assertEquals("ACCEPTED", code(source, 2));
	}

	@Test void deniedPlayerScopeRemovesEnrollmentBeforeTheNextStagedUpdate() throws Exception {
		AuthenticatedPrincipal actor = principal(FIRST, ApplicationScope.PLAYER);
		AuthenticatedPrincipal player = principal(SECOND, ApplicationScope.PLAYER);
		MatchMembershipRepository memberships = mock(MatchMembershipRepository.class);
		when(memberships.find(MATCH, FIRST)).thenReturn(new MatchMembership(MATCH, FIRST, "home"));
		when(memberships.find(MATCH, SECOND)).thenReturn(new MatchMembership(MATCH, SECOND, "away"));
		V2PrincipalDirectory directory = mock(V2PrincipalDirectory.class);
		when(directory.reauthorize(any())).thenAnswer(call -> call.getArgument(0));
		V2MatchAccess access = new V2MatchAccess(memberships, directory, Clock.systemUTC());
		BrowserV2Adapter adapter = adapter(bearer -> "actor".equals(bearer) ? actor : player, access, stagedSetup());
		Connection source = new Connection(), viewer = new Connection();
		adapter.receive(source, authenticate("actor-auth", "actor").toString());
		adapter.receive(viewer, authenticate("viewer-auth", "player").toString());
		adapter.receive(viewer, setup("subscribe").toString());
		assertEquals("ACCEPTED", code(viewer, 1));

		when(directory.reauthorize(player)).thenReturn(principal(SECOND, ApplicationScope.SPECTATOR));
		adapter.receive(viewer, setup("denied-scope").toString());
		assertEquals("AUTHORIZATION", code(viewer, 2));
		sendPlacement(adapter, source, "placement-after-denial");
		assertEquals(3, viewer.messages.size());
		assertEquals("ACCEPTED", code(source, 1));
	}

	private SetupApplication stagedSetup() throws SQLException {
		SetupApplication setup = mock(SetupApplication.class);
		when(setup.handlePlayerWithOutcome(any(String.class), any(JsonObject.class), any(String.class))).thenAnswer(call -> {
			JsonObject request = call.getArgument(1);
			SetupApplication.HandleOutcome change = outcome(new JsonObject().add("type", "setupState")
				.add("code", "ACCEPTED").add("duplicate", false).add("state", new JsonObject().add("matchId", MATCH)), false);
			if ("place".equals(request.getString("operation", ""))) {
				when(change.staged()).thenReturn(true);
				when(change.placement()).thenReturn(new JsonObject().add("version", 2).add("type", "stagedPlacement")
					.add("code", "ACCEPTED").add("requestId", JsonValue.NULL).add("matchId", MATCH)
					.add("baseRevision", 3).add("stageSeq", 1).add("players", new JsonArray()));
			}
			return change;
		});
		return setup;
	}

	private void sendPlacement(BrowserV2Adapter adapter, Connection source, String requestId) {
		adapter.receive(source, setup(requestId).set("operation", "place").add("expectedRevision", 3)
			.add("playerId", "p1").add("to", new JsonObject().add("x", 8).add("y", 7)).toString());
	}

	@Test void expiryAcknowledgementFollowsTheAccountAcrossConnectionsAndKeepsTheOpponentListing() throws Exception {
		ExpiredAcknowledgementFixture fixture = new ExpiredAcknowledgementFixture();
		Connection home = fixture.signIn("home", "play");
		Connection homeOtherDevice = fixture.signIn("home-other-device", "preparation");
		Connection away = fixture.signIn("away", "play");
		Connection unrelated = fixture.signIn("unrelated", "play");
		assertEquals("EXPIRED", fixture.lobby(home, "first-home-lobby", true).get("matches").asArray().get(0).asObject()
			.getString("lifecycle", null));
		JsonObject legacyLobby = fixture.lobby(homeOtherDevice, "legacy-lobby", false);
		assertEquals("ACCEPTED", legacyLobby.getString("code", null));
		assertEquals(Set.of("version", "type", "requestId", "code", "matches", "next"), Set.copyOf(legacyLobby.names()));
		JsonObject legacyListing = legacyLobby.get("matches").asArray().get(0).asObject();
		assertEquals("ACTIVATED", legacyListing.getString("lifecycle", null));
		assertEquals(Set.of("matchId", "callerRole", "lifecycle", "homeTeamName", "awayTeamName", "phase"), Set.copyOf(legacyListing.names()));

		JsonObject acknowledge = request("acknowledgeExpired", "ack").add("matchId", MATCH);
		assertEquals("AUTHENTICATION_REQUIRED", fixture.reply(new Connection(), acknowledge).getString("code", null));
		assertEquals("NOT_FOUND", fixture.reply(unrelated, acknowledge).getString("code", null));
		assertEquals("NOT_FOUND", fixture.reply(home, request("acknowledgeExpired", "unknown").add("matchId", SECOND)).getString("code", null));
		assertEquals("MALFORMED_MESSAGE", fixture.reply(home, request("acknowledgeExpired", "spoof")
			.add("matchId", MATCH).add("accountId", SECOND)).getString("code", null));
		fixture.expired = false;
		fixture.refillLobbyToken();
		assertEquals("MATCH_NOT_EXPIRED", fixture.reply(home, acknowledge).getString("code", null));
		assertTrue(fixture.timestamps.isEmpty());
		fixture.expired = true;
		fixture.refillLobbyToken();
		JsonObject accepted = fixture.reply(home, acknowledge);
		assertEquals("acknowledgeExpired", accepted.getString("type", null));
		assertEquals("ACCEPTED", accepted.getString("code", null));
		assertEquals(MATCH, accepted.getString("matchId", null));
		assertTrue(fixture.lobby(homeOtherDevice, "legacy-refresh", false).get("matches").asArray().isEmpty());
		fixture.adapter.disconnect(homeOtherDevice);
		Connection reauthenticated = fixture.signIn("home-other-device", "preparation");
		assertTrue(fixture.lobby(reauthenticated, "after-reauthentication", true).get("matches").asArray().isEmpty());
		JsonObject awayListing = fixture.lobby(away, "away-lobby", true).get("matches").asArray().get(0).asObject();
		assertEquals("EXPIRED", awayListing.getString("lifecycle", null));
		assertEquals("away", awayListing.getString("callerRole", null));
		assertEquals("ACCEPTED", fixture.reply(away, acknowledge).getString("code", null));
		fixture.refillLobbyToken();
		assertTrue(fixture.lobby(away, "away-removed", true).get("matches").asArray().isEmpty());
		assertEquals(Map.of(FIRST, fixture.clock.millis(), SECOND, fixture.clock.millis()), fixture.timestamps);
	}

	@Test void acknowledgementRetainsTheListingAfterAFailedWriteAndReconcilesAnUncertainCommitOnExactRetry() throws Exception {
		ExpiredAcknowledgementFixture fixture = new ExpiredAcknowledgementFixture();
		Connection coach = fixture.signIn("home", "play");
		JsonObject acknowledge = request("acknowledgeExpired", "retry-same-request").add("matchId", MATCH);
		fixture.writeFailure = new SQLException("Storage unavailable");
		assertEquals("PERSISTENCE_FAILED", fixture.reply(coach, acknowledge).getString("code", null));
		assertEquals("EXPIRED", fixture.lobby(coach, "after-failure", true).get("matches").asArray().get(0).asObject()
			.getString("lifecycle", null));
		assertTrue(fixture.timestamps.isEmpty());
		fixture.writeFailure = new MatchMembershipRepository.OutcomeUnknown(new SQLException("Commit response lost"));
		fixture.refillLobbyToken();
		assertEquals("ACKNOWLEDGEMENT_OUTCOME_UNKNOWN", fixture.reply(coach, acknowledge).getString("code", null));
		assertEquals(Map.of(FIRST, fixture.clock.millis()), fixture.timestamps);
		fixture.refillLobbyToken();
		assertEquals("ACCEPTED", fixture.reply(coach, acknowledge).getString("code", null));
		assertEquals(Map.of(FIRST, fixture.clock.millis()), fixture.timestamps);
		verify(fixture.memberships, times(2)).acknowledge(eq(MATCH), eq(FIRST), anyLong());
		fixture.refillLobbyToken();
		assertTrue(fixture.lobby(coach, "after-retry", true).get("matches").asArray().isEmpty());
	}

	@Test void acknowledgementSharesLobbyAdmissionAndRetriesAfterRefill() throws Exception {
		ExpiredAcknowledgementFixture fixture = new ExpiredAcknowledgementFixture();
		Connection coach = fixture.signIn("home", "play");
		assertEquals("ACCEPTED", fixture.lobby(coach, "first-lobby-read", true).getString("code", null));
		assertEquals("ACCEPTED", fixture.lobby(coach, "second-lobby-read", true).getString("code", null));
		JsonObject acknowledge = request("acknowledgeExpired", "retry-throttled-acknowledgement").add("matchId", MATCH);
		assertEquals("RATE_LIMITED", fixture.reply(coach, acknowledge).getString("code", null));
		verify(fixture.memberships, never()).acknowledged(eq(MATCH), eq(FIRST));
		verify(fixture.memberships, never()).acknowledge(eq(MATCH), eq(FIRST), anyLong());

		fixture.refillLobbyToken();
		assertEquals("ACCEPTED", fixture.reply(coach, acknowledge).getString("code", null));
		assertEquals(Map.of(FIRST, fixture.clock.millis()), fixture.timestamps);
		assertEquals("RATE_LIMITED", fixture.lobby(coach, "acknowledgement-used-token", true).getString("code", null));
		fixture.refillLobbyToken();
		assertTrue(fixture.lobby(coach, "after-refill", true).get("matches").asArray().isEmpty());
	}

	private final class ExpiredAcknowledgementFixture {
		private final Clock clock = Clock.fixed(Instant.ofEpochMilli(10_000L), ZoneOffset.UTC);
		private final AtomicLong readNanos = new AtomicLong();
		private final MatchMembershipRepository memberships = mock(MatchMembershipRepository.class);
		private final Map<String, Long> timestamps = new HashMap<>();
		private final BrowserV2Adapter adapter;
		private boolean expired = true;
		private SQLException writeFailure;

		ExpiredAcknowledgementFixture() throws SQLException, V2PrincipalAuthenticator.Rejected {
			Map<String, MatchMembership> seats = Map.of(FIRST, new MatchMembership(MATCH, FIRST, "home"),
				SECOND, new MatchMembership(MATCH, SECOND, "away"));
			when(memberships.acknowledged(eq(MATCH), any())).thenAnswer(call -> {
				String account = call.getArgument(1);
				return seats.containsKey(account) ? timestamps.containsKey(account) : null;
			});
			when(memberships.acknowledged(eq(SECOND), any())).thenReturn(null);
			when(memberships.unfinishedMatches(any(), isNull())).thenAnswer(call -> {
				String account = call.getArgument(0);
				return seats.containsKey(account) && !timestamps.containsKey(account) ? List.of(seats.get(account)) : List.of();
			});
			doAnswer(call -> {
				if (writeFailure == null || writeFailure instanceof MatchMembershipRepository.OutcomeUnknown)
					timestamps.putIfAbsent(call.getArgument(1), call.getArgument(2));
				if (writeFailure != null) throw writeFailure;
				return null;
			}).when(memberships).acknowledge(eq(MATCH), any(), anyLong());
			V2PrincipalDirectory directory = mock(V2PrincipalDirectory.class);
			when(directory.reauthorize(any())).thenAnswer(call -> call.getArgument(0));
			SetupApplication setup = mock(SetupApplication.class);
			FrozenTeam team = frozenTeam("The Reavers", "human", 1000000);
			MatchDocument document = new MatchDocument(MATCH, 3, "away", MatchDocument.Lifecycle.ACTIVATED,
				new MatchDocument.Member("home", "home", team), new MatchDocument.Member("away", "away", team));
			when(setup.browseDocuments(eq(List.of(MATCH)), any())).thenReturn(Map.of(MATCH, document));
			when(setup.browseStates(eq(List.of(MATCH)), any())).thenReturn(Map.of(MATCH, new JsonObject().add("phase", "PLAY")));
			when(setup.retentionTime(anyLong())).thenAnswer(call -> call.getArgument(0));
			when(setup.currentMatchStates(eq(List.of(MATCH)), any(), eq(clock.millis()), any())).thenAnswer(call ->
				Map.of(MATCH, new JsonObject().add("phase", "PLAY").add("expired", expired)));
			V2PrincipalAuthenticator authenticator = bearer -> principal(switch (bearer) {
				case "home", "home-other-device" -> FIRST;
				case "away" -> SECOND;
				default -> "cccccccc-cccc-cccc-cccc-cccccccccccc";
			}, ApplicationScope.PLAYER);
			adapter = new BrowserV2Adapter(authenticator, new V2MatchAccess(memberships, directory, clock), setup,
				mock(MatchService.class), mock(V2PreparationService.class), mock(BrowserSavedTeamJson.class),
				new ComputerOpponentService(null), clock);
			adapter.readClock(readNanos::get);
		}

		void refillLobbyToken() { readNanos.addAndGet(2_000_000_000L); }

		Connection signIn(String bearer, String purpose) {
			Connection connection = new Connection();
			assertEquals("ACCEPTED", reply(connection, authenticate("authenticate", bearer).add("purpose", purpose)).getString("code", null));
			return connection;
		}

		JsonObject lobby(Connection connection, String id, boolean includeDetails) {
			JsonObject request = request("currentMatches", id).add("after", JsonValue.NULL);
			if (includeDetails) request.add("includeResumeDetails", true);
			return reply(connection, request);
		}

		JsonObject reply(Connection connection, JsonObject request) {
			int index = connection.messages.size();
			adapter.receive(connection, request.toString());
			assertEquals(index + 1, connection.messages.size());
			JsonObject response = JsonObject.readFrom(connection.messages.get(index));
			assertEquals(request.getString("requestId", null), response.getString("requestId", null));
			return response;
		}
	}

	private PreparationResult preparedResponse() { return new PreparationResult("test", "ACCEPTED", false, "home", new JsonObject().add("matchId", MATCH), null, null); }
	private BrowserV2Adapter adapter(V2PrincipalAuthenticator authenticator, V2MatchAccess access, SetupApplication setup, V2PreparationService preparation) {
		return new BrowserV2Adapter(authenticator, access, setup, mock(MatchService.class), preparation, mock(BrowserSavedTeamJson.class));
	}

	private AuthenticatedPrincipal principal(String account, ApplicationScope scope) {
		return new AuthenticatedPrincipal(account, EnumSet.of(scope), Long.MAX_VALUE);
	}

	private JsonObject authenticate(String requestId, String bearer) { return request("authenticate", requestId).add("bearer", bearer).add("liveTranscript", true).add("coachChanges", true); }
	private JsonObject setup(String requestId) { return request("setup", requestId).add("operation", "load").add("matchId", MATCH); }
	private JsonObject request(String type, String requestId) { return new JsonObject().add("version", 2).add("type", type).add("requestId", requestId); }
	private String code(Connection connection, int index) { return JsonObject.readFrom(connection.messages.get(index)).getString("code", null); }

	private static final class Connection implements BrowserConnection {
		private final List<String> messages = new ArrayList<>();
		private int closeStatusCode;
		@Override public void send(String message) { messages.add(message); }
		@Override public void close(int statusCode, String reason) { closeStatusCode = statusCode; }
	}
}
