package com.fumbbl.ffb.test;

import com.eclipsesource.json.JsonArray;
import com.eclipsesource.json.JsonObject;
import com.fumbbl.ffb.server.GameState;
import com.fumbbl.ffb.server.db.ContractDatabase;
import com.fumbbl.ffb.server.db.JdbcConnections;
import com.fumbbl.ffb.server.local.BrowserConnection;
import com.fumbbl.ffb.server.local.BrowserSavedTeamJson;
import com.fumbbl.ffb.server.local.BrowserV2Adapter;
import com.fumbbl.ffb.server.match.JdbcMatchMembershipRepository;
import com.fumbbl.ffb.server.match.JdbcMatchRepository;
import com.fumbbl.ffb.server.match.JdbcV2PrincipalDirectory;
import com.fumbbl.ffb.server.match.MatchMemoryBudget;
import com.fumbbl.ffb.server.match.MatchSafetyJournal;
import com.fumbbl.ffb.server.match.MatchService;
import com.fumbbl.ffb.server.match.SetupApplication;
import com.fumbbl.ffb.server.match.PublicMatchView;
import com.fumbbl.ffb.server.match.SetupSession;
import com.fumbbl.ffb.server.match.V2MatchAccess;
import com.fumbbl.ffb.server.match.V2PreparationService;
import com.fumbbl.ffb.server.match.V2PrincipalAuthenticator;
import com.fumbbl.ffb.server.match.VerifiedIdentity;
import com.fumbbl.ffb.server.team.JdbcSavedTeamRepository;
import com.fumbbl.ffb.server.team.SavedTeamService;
import com.fumbbl.ffb.server.team.bb2025.RosterCatalog;
import com.fumbbl.ffb.server.team.bb2025.TeamDraft;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** Format-4 MariaDB contract at marker 14 and native engine; provider authentication is an explicit test double. */
class V2RuntimeIntegrationTest {
	private static final int SCHEMA_VERSION = 14;

	@Test void twoAccountsAndViewerShareNativeStateAndRecoverWithoutReexecuting() throws Exception {
		String url = ContractDatabase.url("M6_TEST_JDBC_URL");
		assumeTrue(url != null, "Opt-in isolated marker-14 database required");
		assertTrue(url.startsWith("jdbc:mariadb://127.0.0.1:"));
		String password = new String(Files.readAllBytes(Paths.get(System.getenv("M6_TEST_PASSWORD_FILE"))), StandardCharsets.UTF_8).trim();
		JdbcConnections connections = () -> DriverManager.getConnection(url, ContractDatabase.user(), password);
		try (Connection connection = connections.open(); java.sql.Statement statement = connection.createStatement(); java.sql.ResultSet rows = statement.executeQuery("SELECT version FROM ffb_local_schema")) {
			assertTrue(rows.next()); assertEquals(SCHEMA_VERSION, rows.getInt(1));
		}
		String run = UUID.randomUUID().toString();
		BrowserV2Adapter adapter = runtime(connections, run);
		Peer home = new Peer(), away = new Peer(), viewer = new Peer();
		authenticate(adapter, home, "home"); authenticate(adapter, away, "away"); authenticate(adapter, viewer, "viewer");
		String homeTeam = saved(adapter, home), awayTeam = saved(adapter, away);
		JsonObject created = send(adapter, home, request("preparedMatch").add("operation", "create").add("teamId", homeTeam).add("expectedDocumentVersion", 1));
		accepted(created);
		String match = created.get("document").asObject().getString("matchId", null);
		JsonObject join = request("preparedMatch").add("operation", "join").add("invitationCode", created.get("invitationCode"))
			.add("teamId", awayTeam).add("expectedDocumentVersion", 1);
		accepted(send(adapter, away, join)); assertTrue(send(adapter, away, join).getBoolean("duplicate", false));
		assertEquals("preparationChanged", home.last.getString("type", null));
		accepted(send(adapter, away, request("preparedMatch").add("operation", "activate").add("matchId", match).add("expectedRevision", 2)));
		assertEquals("preparationChanged", home.last.getString("type", null));
		JsonObject initial = send(adapter, home, load(match)).get("state").asObject();
		JsonObject awayInitial = send(adapter, away, load(match)).get("state").asObject();
		if ("away".equals(initial.getString("actor", null))) initial = awayInitial;
		JsonObject watched = send(adapter, viewer, watch(match)); accepted(watched);
		assertSpectatorParity(initial, watched.get("state").asObject());
		JsonObject spectatorChat = request("matchChat").add("operation", "send").add("matchId", match).add("text", "Watching live");
		JsonObject posted = send(adapter, viewer, spectatorChat); accepted(posted);
		assertEquals("spectator", posted.get("page").asObject().get("messages").asArray().get(0).asObject().getString("role", null));
		assertEquals("matchChat", home.last.getString("type", null));
		assertEquals("matchChat", away.last.getString("type", null));
		assertTrue(send(adapter, viewer, spectatorChat).getBoolean("duplicate", false));
		assertEquals(1, send(adapter, home, request("matchChat").add("operation", "load").add("matchId", match)
			.add("from", 0).add("limit", 32)).get("page").asObject().getInt("total", -1));
		String before = checkpoint(connections, match).snapshot();
		JsonObject choice = request("setup").add("operation", "choice").add("matchId", match)
			.add("expectedRevision", initial.get("revision")).add("promptId", initial.get("prompt").asObject().get("id"))
			.add("optionId", "heads");
		assertEquals("NOT_FOUND", send(adapter, viewer, choice).getString("code", null));
		assertEquals(before, checkpoint(connections, match).snapshot());
		Peer actor = "home".equals(initial.getString("actor", null)) ? home : away;
		JsonObject changed = send(adapter, actor, choice); accepted(changed);
		assertEquals("coachOffer", changed.getString("type", null));
		assertEquals("spectatorChange", viewer.last.getString("type", null));
		JsonObject state = send(adapter, actor, load(match)).get("state").asObject();
		assertEquals(changed.getInt("revision", -1), state.getInt("revision", -2));
		assertSpectatorParity(state, send(adapter, viewer, watch(match)).get("state").asObject());
		String after = checkpoint(connections, match).snapshot();
		BrowserV2Adapter recreated = runtime(connections, run);
		Peer restoredViewer = new Peer(), restoredActor = new Peer();
		authenticate(recreated, restoredViewer, "viewer");
		JsonObject restored = send(recreated, restoredViewer, watch(match)); accepted(restored);
		assertSpectatorParity(state, restored.get("state").asObject());
		JsonObject chatAfterRestart = send(recreated, restoredViewer, request("matchChat").add("operation", "load")
			.add("matchId", match).add("from", 0).add("limit", 32));
		accepted(chatAfterRestart);
		assertEquals("Watching live", chatAfterRestart.get("page").asObject().get("messages").asArray().get(0).asObject().getString("text", null));
		authenticate(recreated, restoredActor, actor == home ? "home" : "away");
		JsonObject repeated = send(recreated, restoredActor, choice); accepted(repeated); assertTrue(repeated.getBoolean("duplicate", false));
		assertEquals(after, checkpoint(connections, match).snapshot());
		// Reach actual setup, persist the default formation, then reconstruct a fresh runtime.
		Peer restoredOther = new Peer(); authenticate(recreated, restoredOther, actor == home ? "away" : "home");
		Peer receiver = state.getString("actor", null).equals(initial.getString("actor", null)) ? restoredActor : restoredOther;
		JsonObject receiveView = send(recreated, receiver, load(match)).get("state").asObject();
		JsonObject receive = request("setup").add("operation", "choice").add("matchId", match)
			.add("expectedRevision", receiveView.get("revision")).add("promptId", receiveView.get("prompt").asObject().get("id")).add("optionId", "receive");
		JsonObject deployed = send(recreated, receiver, receive); accepted(deployed);
		assertEquals("coachOffer", deployed.getString("type", null));
		JsonObject deployedState = send(recreated, receiver, load(match)).get("state").asObject();
		assertEquals("SETUP", deployedState.getString("phase", null));
		int placed = 0;
		for (com.eclipsesource.json.JsonValue player : deployedState.get("players").asArray()) if (!player.asObject().get("x").isNull()) placed++;
		assertEquals(11, placed);
		String deployedArtifact = checkpoint(connections, match).snapshot();
		BrowserV2Adapter finalRuntime = runtime(connections, run); Peer finalViewer = new Peer(); authenticate(finalRuntime, finalViewer, "viewer");
		JsonObject finalState = send(finalRuntime, finalViewer, watch(match)); accepted(finalState);
		assertSpectatorParity(deployedState, finalState.get("state").asObject());
		assertEquals(deployedArtifact, checkpoint(connections, match).snapshot());
		System.out.println("V2 native integration PASS: match=" + match + ", revision=" + deployedState.getInt("revision", -1) + ", preparation-notification/default-setup/recovery/exact-retry=true");
	}

	@Test void rolledBackTerminalCommitPublishesFullTimeOnceAfterRetry() throws Exception {
		assertTerminalPublication(false);
	}

	@Test void uncertainTerminalCommitPublishesOneFinalFrameAfterExactRetry() throws Exception {
		assertTerminalPublication(true);
	}

	private void assertTerminalPublication(boolean loseCheckpointAcknowledgement) throws Exception {
		String url = ContractDatabase.url("M6_TEST_JDBC_URL");
		assumeTrue(url != null, "Opt-in isolated marker-14 database required");
		assertTrue(url.startsWith("jdbc:mariadb://127.0.0.1:"));
		String password = new String(Files.readAllBytes(Paths.get(System.getenv("M6_TEST_PASSWORD_FILE"))), StandardCharsets.UTF_8).trim();
		JdbcConnections connections = () -> DriverManager.getConnection(url, ContractDatabase.user(), password);
		try (Connection connection = connections.open(); java.sql.Statement statement = connection.createStatement();
			java.sql.ResultSet rows = statement.executeQuery("SELECT version FROM ffb_local_schema")) {
			assertTrue(rows.next()); assertEquals(SCHEMA_VERSION, rows.getInt(1));
		}
		String run = UUID.randomUUID().toString();
		RosterCatalog catalog = new RosterCatalog(); Clock clock = Clock.systemUTC();
		SavedTeamService teams = new SavedTeamService(new JdbcSavedTeamRepository(connections::open, true), catalog);
		MatchService matches = new MatchService(new JdbcMatchRepository(connections::open), teams, catalog);
		var pendingCheckpointFault = new AtomicReference<SetupSession>();
		JdbcConnections faulting = () -> recoveryConnection(connections.open(), pendingCheckpointFault, loseCheckpointAcknowledgement);
		SetupApplication setup = runtimeSetup(matches, faulting, clock);
		JdbcV2PrincipalDirectory directory = new JdbcV2PrincipalDirectory(connections::open, clock);
		V2PrincipalAuthenticator verifier = bearer -> {
			try { return directory.authenticate(new VerifiedIdentity("local-test-issuer", run + "-" + bearer, clock.millis() + 3600000)); }
			catch (SQLException failure) { throw new V2PrincipalAuthenticator.Rejected(); }
		};
		BrowserV2Adapter adapter = new BrowserV2Adapter(verifier,
			new V2MatchAccess(new JdbcMatchMembershipRepository(connections::open), directory, clock), setup, matches,
			new V2PreparationService(connections::open, teams, catalog, clock), new BrowserSavedTeamJson(teams, true));
		Peer home = new Peer(), away = new Peer(), viewer = new Peer();
		authenticate(adapter, home, "home"); authenticate(adapter, away, "away"); authenticate(adapter, viewer, "viewer");
		String homeTeam = saved(adapter, home), awayTeam = saved(adapter, away);
		JsonObject created = send(adapter, home, request("preparedMatch").add("operation", "create")
			.add("teamId", homeTeam).add("expectedDocumentVersion", 1)); accepted(created);
		String match = created.get("document").asObject().getString("matchId", null);
		accepted(send(adapter, away, request("preparedMatch").add("operation", "join")
			.add("invitationCode", created.get("invitationCode")).add("teamId", awayTeam).add("expectedDocumentVersion", 1)));
		accepted(send(adapter, away, request("preparedMatch").add("operation", "activate")
			.add("matchId", match).add("expectedRevision", 2)));
		JsonObject initial = send(adapter, home, load(match)).get("state").asObject();
		accepted(send(adapter, away, load(match)));
		accepted(send(adapter, viewer, watch(match)));
		SetupSession session = (SetupSession) ((Map<?, ?>) field(setup, "sessions")).get(match);
		GameState engine = (GameState) field(session, "state");
		JsonObject view = initial, terminalRequest = null;
		Peer terminalActor = null, opponent = null;
		int peerFrames = -1, viewerFrames = -1;
		pendingCheckpointFault.set(session);
		for (int index = 0; index < 160 && !session.isComplete(); index++) {
			JsonObject next = request("setup").add("matchId", match);
			String role = view.getString("actor", null);
			if (!role.equals(view.getString("callerRole", null)))
				view = send(adapter, "home".equals(role) ? home : away, load(match)).get("state").asObject();
			if (!view.get("prompt").isNull()) {
				JsonObject prompt = view.get("prompt").asObject();
				next.add("operation", "choice").add("expectedRevision", view.get("revision"))
					.add("promptId", prompt.get("id")).add("optionId", prompt.get("options").asArray().get(0));
			} else if ("SETUP".equals(view.getString("phase", null))) {
				next.add("operation", "confirm").add("expectedRevision", view.get("revision"));
			} else {
				JsonObject action = view.get("actions").asArray().get(0).asObject();
				if ("READY_FOR_KICKOFF".equals(view.getString("phase", null))) {
					engine.getDiceRoller().clearTestRolls();
					TestRolls.on(engine).general(1, 1, 3, 3, 3, 3, 3, 3);
					action = view.get("actions").asArray().get(82).asObject();
				} else for (com.eclipsesource.json.JsonValue candidate : view.get("actions").asArray())
					if ("endTurn".equals(candidate.asObject().getString("kind", null))) action = candidate.asObject();
				role = action.getString("actor", null);
				next.add("operation", "action").add("expectedRevision", view.get("revision"))
					.add("actionId", action.get("id"));
			}
			Peer acting = "home".equals(role) ? home : away;
			Peer other = acting == home ? away : home;
			int beforePeer = other.unsolicited.size(), beforeViewer = viewer.unsolicited.size();
			JsonObject response = send(adapter, acting, next);
			if (pendingCheckpointFault.get() != null) {
				accepted(response);
				view = send(adapter, acting, load(match)).get("state").asObject();
				continue;
			}
			assertEquals(loseCheckpointAcknowledgement ? "MATCH_OUTCOME_UNKNOWN" : "PERSISTENCE_FAILED",
				response.getString("code", null));
			assertEquals(beforePeer, other.unsolicited.size());
			assertEquals(beforeViewer, viewer.unsolicited.size());
			assertEquals(loseCheckpointAcknowledgement, checkpoint(connections, match).terminal());
			terminalRequest = next;
			terminalActor = acting;
			opponent = other;
			peerFrames = beforePeer;
			viewerFrames = beforeViewer;
			break;
		}
		assertNotNull(terminalRequest, "Native match did not reach full time");
		assertNull(pendingCheckpointFault.get(), "The terminal transaction must have hit the simulated failure");
		JsonObject retry = send(adapter, terminalActor, terminalRequest);
		accepted(retry);
		assertEquals(loseCheckpointAcknowledgement, retry.getBoolean("duplicate", false));
		if (loseCheckpointAcknowledgement) {
			assertEquals(peerFrames, opponent.unsolicited.size());
			assertEquals(viewerFrames, viewer.unsolicited.size());
			// The worker's probe reconciles the lost acknowledgement for all viewers.
			adapter.expireDecisions();
		}
		var committedCheckpoint = checkpoint(connections, match);
		assertTrue(committedCheckpoint.terminal());
		assertEquals(peerFrames + 1, opponent.unsolicited.size());
		assertEquals("coachOffer", opponent.unsolicited.get(peerFrames).getString("type", null));
		assertEquals(viewerFrames + 1, viewer.unsolicited.size());
		var terminalNotice = viewer.unsolicited.get(viewerFrames);
		assertTrue(List.of("spectatorChange", "publicationDelayed").contains(terminalNotice.getString("type", null)));
		JsonObject finalSpectator = send(adapter, viewer, watch(match)).get("state").asObject();
		assertEquals("FULL_TIME", finalSpectator.getString("phase", null));
		assertEquals("spectator", finalSpectator.getString("callerRole", null));
		for (int attempt = 0; attempt < 2; attempt++) {
			retry = send(adapter, terminalActor, terminalRequest); accepted(retry);
			adapter.expireDecisions();
			assertTrue(retry.getBoolean("duplicate", false));
			assertEquals(committedCheckpoint, checkpoint(connections, match));
			assertEquals(peerFrames + 1, opponent.unsolicited.size());
			assertEquals(viewerFrames + 1, viewer.unsolicited.size());
		}
		JsonObject metadata = send(adapter, home, request("matchResult").add("operation", "load").add("matchId", match));
		accepted(metadata);
		assertEquals(2, metadata.getInt("version", -1));
		int last = metadata.get("result").asObject().get("finalRevision").asInt();
		assertEquals(committedCheckpoint.revision(), last);
		JsonObject replay = send(adapter, away, request("matchRecordPage").add("matchId", match)
			.add("from", last).add("limit", 1));
		accepted(replay);
		assertEquals("FULL_TIME", replay.get("page").asObject().get("records").asArray().get(0).asObject().getString("kind", null));
		assertEquals("NOT_FOUND", send(adapter, viewer, request("matchResult").add("operation", "load").add("matchId", match)).getString("code", null));
	}

	private Connection recoveryConnection(Connection db, AtomicReference<SetupSession> pendingCheckpointFault,
		boolean loseCheckpointAcknowledgement) {
		return (Connection) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{Connection.class},
			(proxy, method, args) -> {
				SetupSession candidate = pendingCheckpointFault.get();
				boolean terminalCommit = "commit".equals(method.getName()) && candidate != null && candidate.isComplete();
				if (terminalCommit && !loseCheckpointAcknowledgement) {
					pendingCheckpointFault.set(null);
					throw new JdbcConnections.CommitNotStarted();
				}
				try {
					Object result = method.invoke(db, args);
					if (terminalCommit) {
						pendingCheckpointFault.set(null);
						throw new SQLException("simulated lost terminal checkpoint acknowledgement after real commit");
					}
					return result;
				} catch (InvocationTargetException failure) {
					throw failure.getCause();
				}
			});
	}

	private Object field(Object target, String name) throws Exception {
		Field field = target.getClass().getDeclaredField(name);
		field.setAccessible(true);
		return field.get(target);
	}

	private BrowserV2Adapter runtime(JdbcConnections connections, String run) throws Exception {
		RosterCatalog catalog = new RosterCatalog(); Clock clock = Clock.systemUTC();
		SavedTeamService teams = new SavedTeamService(new JdbcSavedTeamRepository(connections::open, true), catalog);
		MatchService matches = new MatchService(new JdbcMatchRepository(connections::open), teams, catalog);
		JdbcV2PrincipalDirectory directory = new JdbcV2PrincipalDirectory(connections::open, clock);
		V2PrincipalAuthenticator verifier = bearer -> {
			try { return directory.authenticate(new VerifiedIdentity("local-test-issuer", run + "-" + bearer, clock.millis() + 3600000)); }
			catch (SQLException failure) { throw new V2PrincipalAuthenticator.Rejected(); }
		};
		return new BrowserV2Adapter(verifier, new V2MatchAccess(new JdbcMatchMembershipRepository(connections::open), directory, clock),
			runtimeSetup(matches, connections, clock), matches,
			new V2PreparationService(connections::open, teams, catalog, clock), new BrowserSavedTeamJson(teams, true));
	}

	private SetupApplication runtimeSetup(MatchService matches, JdbcConnections connections, Clock clock) throws Exception {
		return SetupApplication.forLiveMatches(new TestServer().getServer(), matches, connections, clock,
			new MatchMemoryBudget(), new MatchSafetyJournal(MatchSafetyJournal.Tracking.DISABLED));
	}

	private record Checkpoint(long generation, int revision, String snapshot, boolean terminal) { }

	private Checkpoint checkpoint(JdbcConnections connections, String matchId) throws SQLException {
		try (var connection = connections.open(); var query = connection.prepareStatement(
			"SELECT generation,revision,snapshot,terminal FROM compact_state WHERE match_id=?")) {
			query.setString(1, matchId);
			try (var row = query.executeQuery()) {
				assertTrue(row.next());
				return new Checkpoint(row.getLong(1), row.getInt(2), row.getString(3), row.getBoolean(4));
			}
		}
	}

	private void authenticate(BrowserV2Adapter adapter, Peer peer, String identity) { accepted(send(adapter, peer, request("authenticate").add("bearer", identity).add("liveTranscript", true).add("coachChanges", !"viewer".equals(identity)))); }
	private JsonObject request(String type) { return new JsonObject().add("version", 2).add("type", type).add("requestId", UUID.randomUUID().toString()); }
	private void assertSpectatorParity(JsonObject coach, JsonObject spectator) {
		assertTrue(spectator.get("prompt").isNull());
		assertTrue(spectator.get("actions").asArray().isEmpty());
		assertEquals("spectator", spectator.getString("callerRole", null));
		PublicMatchView projection = new PublicMatchView();
		assertEquals(projection.live(coach, "spectator"), projection.live(spectator, "spectator"));
	}

	private JsonObject watch(String match) { return request("watch").add("matchId", match).add("spectatorChanges", true); }
	private JsonObject load(String match) { return request("setup").add("operation", "load").add("matchId", match); }
	private JsonObject send(BrowserV2Adapter adapter, Peer peer, JsonObject request) {
		adapter.receive(peer, request.toString()); return peer.responses.get(request.getString("requestId", null));
	}
	private void accepted(JsonObject response) { assertEquals("ACCEPTED", response.getString("code", null)); }
	private String saved(BrowserV2Adapter adapter, Peer peer) {
		JsonArray players = new JsonArray();
		for (int slot = 1; slot <= 11; slot++) players.add(new JsonObject().add("id", "p" + slot).add("slot", slot)
			.add("jerseyNumber", slot).add("playerName", "Player " + slot).add("positionId", "lineman").add("skillIds", new JsonArray()));
		JsonObject draft = new JsonObject().add("draftVersion", TeamDraft.FORMAT_VERSION).add("teamName", "Integration Team")
			.add("catalogVersion", RosterCatalog.VERSION).add("ruleset", "BB2025")
			.add("rosterId", "human").add("presetId", RosterCatalog.PRESET).add("captainId", "p1").add("players", players)
			.add("resources", new JsonObject().add("rerolls", 2).add("assistantCoaches", 0).add("cheerleaders", 0).add("apothecary", 1).add("dedicatedFans", 0));
		JsonObject response = send(adapter, peer, request("savedTeam").add("operation", "create").add("draft", draft));
		assertEquals("OK", response.getString("code", null)); return response.get("document").asObject().getString("teamId", null);
	}
	private static final class Peer implements BrowserConnection {
		final Map<String, JsonObject> responses = new LinkedHashMap<>();
		final List<JsonObject> unsolicited = new ArrayList<>(); JsonObject last;
		@Override public void send(String text) {
			last = JsonObject.readFrom(text);
			if (!last.get("requestId").isNull()) responses.put(last.getString("requestId", null), last);
			else unsolicited.add(last);
		}
	}
}
