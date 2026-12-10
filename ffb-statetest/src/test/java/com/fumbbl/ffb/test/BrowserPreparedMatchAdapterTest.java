package com.fumbbl.ffb.test;

import com.eclipsesource.json.JsonObject;
import com.fumbbl.ffb.server.GameState;
import com.fumbbl.ffb.server.local.BrowserConnection;
import com.fumbbl.ffb.server.local.BrowserV2Adapter;
import com.fumbbl.ffb.server.match.ApplicationScope;
import com.fumbbl.ffb.server.match.AuthenticatedPrincipal;
import com.fumbbl.ffb.server.match.V2MatchAccess;
import com.fumbbl.ffb.server.match.V2PublicationAuthorization;
import com.fumbbl.ffb.server.match.MatchRepository;
import com.fumbbl.ffb.server.match.MatchService;
import com.fumbbl.ffb.server.match.SetupApplication;
import com.fumbbl.ffb.server.team.SavedTeamRepository;
import com.fumbbl.ffb.server.team.SavedTeamService;
import com.fumbbl.ffb.server.team.bb2025.RosterCatalog;
import com.fumbbl.ffb.server.team.bb2025.TeamDraft;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class BrowserPreparedMatchAdapterTest {
	@Test
	void reversedMembershipAndFrozenSourcesProtectPlacementConfirmationAndKickoff() throws Exception {
		RosterCatalog catalog = new RosterCatalog();
		Teams sources = new Teams();
		SavedTeamService teams = new SavedTeamService(sources, catalog);
		Matches repository = new Matches();
		MatchService matches = new MatchService(repository, teams, catalog);
		String home = teams.create("away", draft(catalog)).document.teamId;
		String away = teams.create("home", draft(catalog)).document.teamId;
		String id = matches.create("away", "create", home, 1, "home").document.matchId;
		matches.join("home", "join", id, 1, away, 1);
		// Frozen snapshots, including all player data, must suffice without either source document.
		sources.rows.clear();
		SetupApplication app = new SetupApplication(new TestServer().getServer(), matches);
		assertEquals("ACCEPTED", app.activate("away", new JsonObject().add("version", 1).add("type", "preparedMatch")
			.add("operation", "activate").add("requestId", "activate").add("matchId", id).add("expectedRevision", 2).toString()).getString("code", null));
		Object session = ((Map<?, ?>) field(app, "sessions")).get(id);
		GameState engine = (GameState) field(session, "state");
		assertEquals(home, engine.getGame().getTeamHome().getId());
		assertEquals(away, engine.getGame().getTeamAway().getId());
		JsonObject load = new JsonObject().add("version", 1).add("type", "setup").add("operation", "load").add("requestId", "load").add("matchId", id);
		JsonObject view = app.handle("away", load).get("state").asObject();
		List<JsonObject> submitted = new ArrayList<>();
		int number = 0;
		while ("PRE_MATCH".equals(view.getString("phase", null))) {
			view = app.handle(subjectFor(view.getString("actor", null)), load).get("state").asObject();
			JsonObject prompt = view.get("prompt").asObject();
			JsonObject request = setupRequest(id, "choice", number++, view).add("promptId", prompt.get("id"))
				.add("optionId", prompt.getString("kind", "").equals("coin") ? "heads" : "receive");
			assertEquals("ACCEPTED", app.handle(subjectFor(view.getString("actor", null)), request).getString("code", null));
			submitted.add(request);
			view = app.handle("away", load).get("state").asObject();
		}
		for (int formation = 0; formation < 2; formation++) {
			String role = view.getString("actor", null);
			int position = 0;
			for (com.eclipsesource.json.JsonValue value : view.get("players").asArray()) {
				JsonObject player = value.asObject();
				if (!role.equals(player.getString("role", null))) continue;
				int x = position < 3 ? 12 : 10;
				int y = position < 3 ? 6 + position : 1 + position;
				if (role.equals("away")) x = 25 - x;
				JsonObject request = setupRequest(id, "place", number++, view).add("playerId", player.get("id"))
					.add("to", new JsonObject().add("x", x).add("y", y));
				assertReversedMutation(app, engine, request, role);
				submitted.add(request);
				view = app.handle("away", load).get("state").asObject();
				position++;
			}
			assertEquals(11, position);
			JsonObject confirm = setupRequest(id, "confirm", number++, view);
			assertReversedMutation(app, engine, confirm, role);
			submitted.add(confirm);
			view = app.handle("away", load).get("state").asObject();
		}
		assertEquals("READY_FOR_KICKOFF", view.getString("phase", null));
		view = app.handle(subjectFor(view.getString("actor", null)), load).get("state").asObject();
		JsonObject action = view.get("actions").asArray().get(0).asObject();
		JsonObject kick = setupRequest(id, "action", number, view).add("actionId", action.get("id"));
		assertReversedMutation(app, engine, kick, action.getString("actor", null));
		submitted.add(kick);
		String before = engine.toJsonValue().toString();
		repository.rows.remove(id);
		for (JsonObject denied : submitted) {
			assertEquals("NOT_FOUND", app.handle("away", denied).getString("code", null));
		}
		assertEquals(before, engine.toJsonValue().toString());
	}

	private String subjectFor(String role) { return "home".equals(role) ? "away" : "home"; }
	private JsonObject setupRequest(String id, String operation, int number, JsonObject view) {
		return new JsonObject().add("version", 1).add("type", "setup").add("operation", operation)
			.add("requestId", "input-" + number).add("matchId", id).add("expectedRevision", view.get("revision"));
	}
	private void assertReversedMutation(SetupApplication app, GameState engine, JsonObject request, String role) {
		String before = engine.toJsonValue().toString();
		assertEquals("WRONG_ACTOR", app.handle(role, request).getString("code", null));
		assertEquals(before, engine.toJsonValue().toString());
		assertEquals("ACCEPTED", app.handle(subjectFor(role), request).getString("code", null));
		String after = engine.toJsonValue().toString();
		assertTrue(app.handle(subjectFor(role), request).getBoolean("duplicate", false));
		assertEquals(after, engine.toJsonValue().toString());
		JsonObject stale = JsonObject.readFrom(request.toString()).set("requestId", request.getString("requestId", "") + "-stale");
		assertEquals("STALE_REVISION", app.handle(subjectFor(role), stale).getString("code", null));
		assertEquals(after, engine.toJsonValue().toString());
	}

	@Test
	void activationUsesPersistedReversedRolesAndNeverReinitializesAfterRetryOrRestart() throws Exception {
		RosterCatalog catalog = new RosterCatalog();
		SavedTeamService teams = new SavedTeamService(new Teams(), catalog);
		Matches repository = new Matches();
		MatchService matches = new MatchService(repository, teams, catalog);
		String home = teams.create("away", draft(catalog)).document.teamId;
		String away = teams.create("home", draft(catalog)).document.teamId;
		String id = matches.create("away", "create", home, 1, "home").document.matchId;
		matches.join("home", "join", id, 1, away, 1);
		SetupApplication app = new SetupApplication(new TestServer().getServer(), matches);
		JsonObject activation = new JsonObject().add("version", 1).add("type", "preparedMatch").add("operation", "activate")
			.add("requestId", "activate").add("matchId", id).add("expectedRevision", 2);
		assertEquals("ACCEPTED", app.activate("away", activation.toString()).getString("code", null));
		JsonObject load = new JsonObject().add("version", 1).add("type", "setup").add("operation", "load")
			.add("requestId", "load").add("matchId", id);
		JsonObject view = app.handle("home", load).get("state").asObject();
		assertEquals("away", view.getString("callerRole", null));
		assertEquals("home", app.handle("away", load).get("state").asObject().getString("callerRole", null));
		String before = view.toString();
		assertTrue(app.activate("away", activation.toString()).getBoolean("duplicate", false));
		assertEquals(before, app.handle("home", load).get("state").toString());
		JsonObject choice = new JsonObject().add("version", 1).add("type", "setup").add("operation", "choice")
			.add("requestId", "choose").add("matchId", id).add("expectedRevision", 0)
			.add("promptId", view.get("prompt").asObject().get("id")).add("optionId", "heads");
		assertEquals("WRONG_ACTOR", app.handle("away", choice).getString("code", null));
		assertEquals("ACCEPTED", app.handle("home", choice).getString("code", null));
		String after = app.handle("home", load).get("state").toString();
		assertTrue(app.handle("home", choice).getBoolean("duplicate", false));
		assertEquals(after, app.handle("home", load).get("state").toString());
		choice.set("optionId", "tails");
		assertEquals("REQUEST_ID_REUSED", app.handle("home", choice).getString("code", null));
		load.add("role", "away");
		assertEquals("INVALID_REQUEST", app.handle("home", load).getString("code", null));
		load.remove("role");
		SetupApplication restarted = new SetupApplication(new TestServer().getServer(), matches);
		assertTrue(restarted.activate("away", activation.toString()).getBoolean("duplicate", false));
		assertEquals("SESSION_UNAVAILABLE", restarted.handle("away", load).getString("code", null));
		// Every read/action checks persisted membership, even while the engine remains resident.
		repository.rows.remove(id);
		assertEquals("NOT_FOUND", app.handle("home", load).getString("code", null));
		assertEquals("NOT_FOUND", app.handle("home", choice).getString("code", null));
	}
	@Test
	void lostActivationCommitAcknowledgementInitializesOnceOnlyOnExactInProcessReconciliation() throws Exception {
		RosterCatalog catalog = new RosterCatalog();
		SavedTeamService teams = new SavedTeamService(new Teams(), catalog);
		Matches repository = new Matches();
		MatchRepository ambiguous = new MatchRepository() {
			public Record find(String id) { return repository.find(id); }
			public void insert(Record record) { repository.insert(record); }
			public boolean replace(Record record, int expected) throws java.sql.SQLException {
				repository.replace(record, expected);
				if (record.documentVersion == 3) throw new MatchRepository.OutcomeUnknown(record, new java.sql.SQLException("lost acknowledgement"));
				return true;
			}
		};
		MatchService service = new MatchService(ambiguous, teams, catalog);
		String h = teams.create("home", draft(catalog)).document.teamId, a = teams.create("away", draft(catalog)).document.teamId;
		String id = service.create("home", "create", h, 1, "away").document.matchId;
		service.join("away", "join", id, 1, a, 1);
		SetupApplication app = new SetupApplication(new TestServer().getServer(), service);
		JsonObject activate = new JsonObject().add("version", 1).add("type", "preparedMatch").add("operation", "activate")
			.add("requestId", "activate").add("matchId", id).add("expectedRevision", 2);
		assertEquals("MATCH_OUTCOME_UNKNOWN", app.activate("home", activate.toString()).getString("code", null));
		JsonObject malformedRetry = JsonObject.readFrom(activate.toString()).set("version", 2);
		assertEquals("UNSUPPORTED_VERSION", app.activate("home", malformedRetry.toString()).getString("code", null));
		malformedRetry.set("version", 1).set("type", "setup");
		assertEquals("UNSUPPORTED_VERSION", app.activate("home", malformedRetry.toString()).getString("code", null));
		malformedRetry.set("type", "preparedMatch").set("operation", "load");
		assertEquals("INVALID_REQUEST", app.activate("home", malformedRetry.toString()).getString("code", null));
		assertTrue(app.activate("home", activate.toString()).getBoolean("duplicate", false));
		JsonObject load = new JsonObject().add("version", 1).add("type", "setup").add("operation", "load")
			.add("requestId", "load").add("matchId", id);
		assertEquals("ACCEPTED", app.handle("home", load).getString("code", null));
		String before = app.handle("home", load).toString();
		assertTrue(app.activate("home", activate.toString()).getBoolean("duplicate", false));
		assertEquals(before, app.handle("home", load).toString());
		assertEquals("SESSION_UNAVAILABLE", new SetupApplication(new TestServer().getServer(), service).handle("home", load).getString("code", null));
	}
    @Test void terminalPersistenceRetryBroadcastsOnceAndSurvivesApplicationRestart() throws Exception {
        for (boolean unknown : new boolean[] { false, true }) {
            RosterCatalog catalog = new RosterCatalog(); SavedTeamService teams = new SavedTeamService(new Teams(), catalog);
            Matches repository = new Matches(); boolean[] fail = {true}; int[] writes = {0};
            MatchRepository faulty = new MatchRepository() {
                public Record find(String id) { return repository.find(id); }
                public void insert(Record record) { repository.insert(record); }
                public boolean replace(Record record, int expected) throws java.sql.SQLException {
                    if (record.documentVersion == 4 && fail[0]) {
                        fail[0] = false;
                        if (unknown) { repository.replace(record, expected); writes[0]++; throw new OutcomeUnknown(record, new java.sql.SQLException("lost ack")); }
                        throw new java.sql.SQLException("before commit");
                    }
                    if (record.documentVersion == 4) writes[0]++;
                    return repository.replace(record, expected);
                }
            };
            MatchService service = new MatchService(faulty, teams, catalog);
            String h = teams.create("home", draft(catalog)).document.teamId, a = teams.create("away", draft(catalog)).document.teamId;
            String id = service.create("home", "create", h, 1, "away").document.matchId;
            service.join("away", "join", id, 1, a, 1);
            SetupApplication app = new SetupApplication(new TestServer().getServer(), service);
            app.activate("home", new JsonObject().add("version", 1).add("type", "preparedMatch").add("operation", "activate")
                .add("requestId", "activate").add("matchId", id).add("expectedRevision", 2).toString());
            BrowserV2Adapter adapter = v2Adapter(app, service, id);
            List<String> home = new ArrayList<>(), away = new ArrayList<>();
            BrowserConnection hc = home::add, ac = away::add;
            authenticate(adapter, hc, "home"); authenticate(adapter, ac, "away");
            JsonObject load = new JsonObject().add("version", 2).add("type", "setup").add("operation", "load").add("requestId", "load").add("matchId", id);
            adapter.receive(hc, load.toString()); adapter.receive(ac, load.toString());
            JsonObject view = JsonObject.readFrom(away.get(away.size() - 1)).get("state").asObject();
            JsonObject choice = new JsonObject().add("version", 2).add("type", "setup").add("operation", "choice")
                .add("requestId", "choose").add("matchId", id).add("expectedRevision", 0)
                .add("promptId", view.get("prompt").asObject().get("id")).add("optionId", "heads");
            adapter.receive(ac, choice.toString());
            com.fumbbl.ffb.server.match.SetupSession session = (com.fumbbl.ffb.server.match.SetupSession) ((Map<?, ?>) field(app, "sessions")).get(id);
            GameState engine = (GameState) field(session, "state");
            // A test-only terminal fixture isolates persistence and delivery from the separate native full-match characterization.
            engine.getGame().setFinished(new java.util.Date()); engine.getGame().setTurnMode(com.fumbbl.ffb.TurnMode.END_GAME);
            @SuppressWarnings("unchecked") List<String> events = (List<String>) field(session, "events");
            JsonObject last = JsonObject.readFrom(events.get(events.size() - 1));
            last.set("kind", "FULL_TIME").set("state", session.reply("test", "ACCEPTED", false, "home").get("state").asObject().set("prompt", com.eclipsesource.json.JsonValue.NULL));
            events.set(events.size() - 1, last.toString());
            home.clear(); away.clear();
            adapter.receive(ac, choice.toString());
            assertEquals(unknown ? "MATCH_OUTCOME_UNKNOWN" : "PERSISTENCE_FAILED", JsonObject.readFrom(away.get(0)).getString("code", null));
            assertTrue(home.isEmpty());
            String before = engine.toJsonValue().toString();
            adapter.receive(ac, choice.toString());
            assertTrue(JsonObject.readFrom(away.get(1)).getBoolean("duplicate", false));
            assertEquals(1, home.size());
            assertEquals("coachOffer", last(home).getString("type", null));
            assertEquals(1, last(home).getInt("revision", -1));
            adapter.receive(ac, choice.toString());
            assertEquals(1, home.size()); assertEquals(1, writes[0]);
            assertEquals(before, engine.toJsonValue().toString());
            SetupApplication restarted = new SetupApplication(new TestServer().getServer(), service);
            assertEquals("FULL_TIME", restarted.handle("home", JsonObject.readFrom(load.toString()).set("version", 1)).get("state").asObject().getString("phase", null));
            assertEquals("MATCH_COMPLETED", restarted.handle("home", JsonObject.readFrom(choice.toString()).set("version", 1)).getString("code", null));
            assertEquals(4, service.load("away", id).document.documentVersion);
        }
    }
    @Test void v2RejectionsPreserveNativeStateAndChoiceRetrySurvivesReconnectAndBlockedDelivery() throws Exception {
        RosterCatalog catalog = new RosterCatalog();
        SavedTeamService teams = new SavedTeamService(new Teams(), catalog);
        MatchService service = new MatchService(new Matches(), teams, catalog);
        String homeTeam = teams.create("home", draft(catalog)).document.teamId;
        String awayTeam = teams.create("away", draft(catalog)).document.teamId;
        String id = service.create("home", "create", homeTeam, 1, "away").document.matchId;
        service.join("away", "join", id, 1, awayTeam, 1);
        SetupApplication app = new SetupApplication(new TestServer().getServer(), service);
        assertEquals("ACCEPTED", app.activate("home", new JsonObject().add("version", 1).add("type", "preparedMatch")
            .add("operation", "activate").add("requestId", "activate").add("matchId", id).add("expectedRevision", 2).toString()).getString("code", null));
        BrowserV2Adapter adapter = v2Adapter(app, service, id);
        List<String> home = new ArrayList<>(), away = new ArrayList<>();
        BrowserConnection hc = home::add, ac = away::add;
        authenticate(adapter, hc, "home"); authenticate(adapter, ac, "away");
        JsonObject load = new JsonObject().add("version", 2).add("type", "setup").add("operation", "load")
            .add("requestId", "load").add("matchId", id);
        adapter.receive(hc, load.toString()); adapter.receive(ac, load.toString());
        JsonObject view = last(away).get("state").asObject();
        com.fumbbl.ffb.server.match.SetupSession session = (com.fumbbl.ffb.server.match.SetupSession) ((Map<?, ?>) field(app, "sessions")).get(id);
        GameState engine = (GameState) field(session, "state");
        JsonObject choice = new JsonObject().add("version", 2).add("type", "setup").add("operation", "choice")
            .add("requestId", "choice").add("matchId", id).add("expectedRevision", view.get("revision"))
            .add("promptId", view.get("prompt").asObject().get("id")).add("optionId", "heads");
        String unchanged = engine.toJsonValue().toString();
        JsonObject[] rejected = {
            JsonObject.readFrom(choice.toString()).set("version", 1),
            JsonObject.readFrom(choice.toString()).add("dice", new com.eclipsesource.json.JsonArray().add(6)),
            JsonObject.readFrom(choice.toString()).set("type", "move"),
            JsonObject.readFrom(choice.toString()).set("expectedRevision", 42),
            JsonObject.readFrom(choice.toString()).set("optionId", "invented")
        };
        String[] codes = {"UNSUPPORTED_VERSION", "INVALID_REQUEST", "UNSUPPORTED_MESSAGE", "STALE_REVISION", "INVALID_OPTION"};
        for (int index = 0; index < rejected.length; index++) {
            adapter.receive(ac, rejected[index].set("requestId", "denied-" + index).toString());
            assertEquals(codes[index], last(away).getString("code", null));
            assertEquals(unchanged, engine.toJsonValue().toString());
        }
        adapter.receive(hc, JsonObject.readFrom(choice.toString()).set("requestId", "wrong-actor").toString());
        assertEquals("WRONG_ACTOR", last(home).getString("code", null));
        assertEquals(unchanged, engine.toJsonValue().toString());
        // A stalled transport must not stop the native mutation or the other coach's publication.
        boolean[] open = {true};
        com.fumbbl.ffb.server.local.BrowserMatchDelivery delivery = new com.fumbbl.ffb.server.local.BrowserMatchDelivery(
            new com.fumbbl.ffb.server.local.BrowserMatchDelivery.Sink() {
                public boolean isOpen() { return open[0]; }
                public void close(int status, String reason) { open[0] = false; }
                public void send(String message, com.fumbbl.ffb.server.local.BrowserMatchDelivery.Completion completion) { }
            }, new com.fumbbl.ffb.server.local.BrowserMatchTransportMetrics(), 2, 2 * 1024 * 1024);
        BrowserConnection slow = delivery::send;
        adapter.disconnect(ac); authenticate(adapter, slow, "away"); adapter.receive(slow, load.toString());
        int publications = home.size();
        adapter.receive(slow, choice.toString());
        assertTrue(!open[0]);
        assertEquals(publications + 1, home.size());
        assertEquals(1, last(home).getInt("revision", -1));
        String acceptedState = engine.toJsonValue().toString();
        adapter.disconnect(slow);
        away.clear(); authenticate(adapter, ac, "away"); adapter.receive(ac, load.toString());
        assertEquals(1, last(away).get("state").asObject().getInt("revision", -1));
        publications = home.size();
        // Reordering JSON fields does not change exact retry identity.
        JsonObject reordered = new JsonObject();
        List<String> names = new ArrayList<>(choice.names()); Collections.reverse(names);
        for (String name : names) reordered.add(name, choice.get(name));
        adapter.receive(ac, reordered.toString());
        assertTrue(last(away).getBoolean("duplicate", false));
        assertEquals(publications, home.size());
        assertEquals(acceptedState, engine.toJsonValue().toString());
        adapter.receive(ac, JsonObject.readFrom(choice.toString()).set("optionId", "tails").toString());
        assertEquals("REQUEST_ID_REUSED", last(away).getString("code", null));
        assertEquals(acceptedState, engine.toJsonValue().toString());
    }

    private JsonObject last(List<String> messages) { return JsonObject.readFrom(messages.get(messages.size() - 1)); }

    private BrowserV2Adapter v2Adapter(SetupApplication app, MatchService service, String id) throws Exception {
        AuthenticatedPrincipal home = new AuthenticatedPrincipal("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa", EnumSet.of(ApplicationScope.PLAYER), Long.MAX_VALUE);
        AuthenticatedPrincipal away = new AuthenticatedPrincipal("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb", EnumSet.of(ApplicationScope.PLAYER), Long.MAX_VALUE);
        V2MatchAccess access = mock(V2MatchAccess.class);
        when(access.require(any(AuthenticatedPrincipal.class), eq(ApplicationScope.PLAYER))).thenAnswer(call -> call.getArgument(0));
        when(access.playerRole(home, id)).thenReturn("home"); when(access.playerRole(away, id)).thenReturn("away");
        when(access.publication(eq(id), any(V2PublicationAuthorization.Family.class), anyList())).thenAnswer(call -> {
            List<V2PublicationAuthorization.Target> targets = call.getArgument(2);
            Map<Integer, String> roles = new LinkedHashMap<>();
            for (int slot = 0; slot < targets.size(); slot++) {
                AuthenticatedPrincipal principal = targets.get(slot).principal();
                if (principal == home) roles.put(slot, "home");
                if (principal == away) roles.put(slot, "away");
            }
            return new V2PublicationAuthorization.Snapshot(roles);
        });
        when(access.publicationRole(any(V2PublicationAuthorization.Snapshot.class), any(V2PublicationAuthorization.Target.class), anyInt()))
            .thenAnswer(call -> call.<V2PublicationAuthorization.Snapshot>getArgument(0).role(call.getArgument(2)));
        return new BrowserV2Adapter(bearer -> "home".equals(bearer) ? home : away, access, app, service, null, null);
    }

    private void authenticate(BrowserV2Adapter adapter, BrowserConnection connection, String bearer) {
        adapter.receive(connection, new JsonObject().add("version", 2).add("type", "authenticate")
            .add("requestId", "auth").add("liveTranscript", true).add("coachChanges", true).add("bearer", bearer).toString());
    }
    private Object field(Object target, String name) throws Exception {
        Field field = target.getClass().getDeclaredField(name); field.setAccessible(true); return field.get(target);
    }

	private TeamDraft draft(RosterCatalog catalog) {
		List<TeamDraft.Player> players = new ArrayList<>();
		for (int slot = 1; slot <= 11; slot++) players.add(new TeamDraft.Player("p" + slot, slot, "lineman", Collections.emptyList()));
		Map<String, Integer> resources = new LinkedHashMap<>();
		for (String resource : catalog.getResources().keySet()) resources.put(resource, 0);
		return new TeamDraft(RosterCatalog.VERSION, "BB2025", "human", RosterCatalog.PRESET, null, players, resources);
	}
	private static final class Teams implements SavedTeamRepository {
		private final Map<String, Record> rows = new LinkedHashMap<>();
		public Record find(String owner, String id) { Record r = rows.get(id); return r != null && owner.equals(r.owner) ? r : null; }
		public List<Record> list(String owner) { return new ArrayList<>(rows.values()); }
		public void insert(Record record) { rows.put(record.teamId, record); }
		public boolean replace(Record record, int expected) { rows.put(record.teamId, record); return true; }
	}
	private static final class Matches implements MatchRepository {
		private final Map<String, Record> rows = new LinkedHashMap<>();
		public Record find(String id) { return rows.get(id); }
		public void insert(Record record) { rows.put(record.matchId, record); }
		public boolean replace(Record record, int expected) { rows.put(record.matchId, record); return true; }
	}
}
