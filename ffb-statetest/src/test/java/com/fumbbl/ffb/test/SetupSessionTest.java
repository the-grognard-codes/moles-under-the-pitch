package com.fumbbl.ffb.test;

import com.fumbbl.ffb.server.match.CompactSessionFixture;

import com.eclipsesource.json.JsonObject;
import com.eclipsesource.json.JsonArray;
import com.eclipsesource.json.JsonValue;
import com.fumbbl.ffb.Weather;
import com.fumbbl.ffb.server.match.FrozenTeam;
import com.fumbbl.ffb.server.match.MatchDocument;
import com.fumbbl.ffb.server.match.MatchService;
import com.fumbbl.ffb.server.match.SetupSession;
import com.fumbbl.ffb.server.team.bb2025.RosterCatalog;
import com.fumbbl.ffb.server.team.bb2025.TeamDraft;
import com.fumbbl.ffb.server.team.bb2025.TeamValidation;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SetupSessionTest {
	@Test void humanVersusOrcNativeSessionProjectsBothRostersAndBeginsSetup() throws Exception {
		RosterCatalog catalog = new RosterCatalog();
		List<TeamDraft.Player> humans = new ArrayList<>(), orcs = new ArrayList<>();
		for (int slot = 1; slot <= 11; slot++) {
			humans.add(new TeamDraft.Player("h" + slot, slot, "lineman", Collections.emptyList()));
			orcs.add(new TeamDraft.Player("o" + slot, slot, slot == 11 ? "troll" : "orc-lineman", Collections.emptyList()));
		}
		Map<String, Integer> resources = new LinkedHashMap<>();
		for (String key : catalog.getResources().keySet()) resources.put(key, "rerolls".equals(key) ? 2 : 0);
		TeamDraft humanDraft = new TeamDraft(RosterCatalog.VERSION, "BB2025", "human", RosterCatalog.PRESET, "h1", humans, resources);
		TeamDraft orcDraft = new TeamDraft(RosterCatalog.VERSION, "BB2025", "orc", RosterCatalog.PRESET, "o1", orcs, resources);
		TeamValidation validation = new TeamValidation(catalog);
		TeamValidation.Evaluation human = validation.evaluate(humanDraft), orc = validation.evaluate(orcDraft);
		assertTrue(human.isValid()); assertTrue(orc.isValid());
		FrozenTeam home = new FrozenTeam(UUID.randomUUID().toString(), 1, "home", humanDraft, human.total, human.skillPoints, catalog);
		FrozenTeam away = new FrozenTeam(UUID.randomUUID().toString(), 1, "away", orcDraft, orc.total, orc.skillPoints, catalog);
		MatchDocument document = new MatchDocument(UUID.randomUUID().toString(), 3, "away", MatchDocument.Lifecycle.ACTIVATED,
			new MatchDocument.Member("home", "home", home), new MatchDocument.Member("away", "away", away));
		SetupSession session = new CompactSessionFixture(new TestServer().getServer(), document, -2, false, false);
		JsonObject initial = view(session);
		assertEquals("coin", initial.get("prompt").asObject().getString("kind", null));
		JsonObject awayView = session.reply("load", "ACCEPTED", false, "away").get("state").asObject();
		JsonObject spectatorView = session.spectatorView();
		JsonObject homeView = session.reply("load", "ACCEPTED", false, "home").get("state").asObject();
		assertEquals("away".equals(initial.getString("actor", null)), !awayView.get("prompt").isNull());
		assertEquals("home".equals(initial.getString("actor", null)), !homeView.get("prompt").isNull());
		assertTrue(spectatorView.get("prompt").isNull());
		assertEquals("coin", spectatorView.getString("decisionKind", null));
		assertEquals(initial.get("players"), awayView.get("players"));
		assertEquals(initial.get("players"), spectatorView.get("players"));
		int orcCount = 0; boolean troll = false;
		for (JsonValue value : initial.get("players").asArray()) {
			JsonObject projectedPlayer = value.asObject();
			for (String stat : new String[] {"ma", "st", "ag", "pa", "av"}) {
				assertTrue(projectedPlayer.getInt(stat, -1) >= 0 && projectedPlayer.getInt(stat, 31) <= 30, stat);
			}
			assertTrue(!projectedPlayer.getString("position", "").isEmpty());
			JsonObject art = projectedPlayer.get("art").asObject();
			if ("orc".equals(art.getString("rosterId", null))) { orcCount++; troll |= "troll".equals(art.getString("positionId", null)); }
		}
		assertEquals(11, orcCount); assertTrue(troll);
		choices(session); assertEquals("SETUP", view(session).getString("phase", null));
	}
	@Test void crowdedPitchFixtureUsesEnginePlacementAndFrozenArt() throws Exception {
		SetupSession session = readySession();
		JsonObject projection = view(session);
		JsonObject awayView = session.reply("load", "ACCEPTED", false, "away").get("state").asObject();
		JsonObject spectatorView = session.spectatorView();
		assertEquals(projection.get("players"), awayView.get("players"));
		assertEquals(projection.get("players"), spectatorView.get("players"));
		JsonArray players = new JsonArray();
		for (JsonValue value : projection.get("players").asArray()) {
			JsonObject player = value.asObject();
			if (player.get("x").isNull() || player.get("y").isNull()) continue;
			players.add(new JsonObject()
				.add("id", player.getString("role", "") + "-" + player.getInt("slot", 0))
				.add("name", player.get("name"))
				.add("slot", player.get("slot"))
				.add("role", player.get("role"))
				.add("x", player.get("x"))
				.add("y", player.get("y"))
				.add("state", player.get("state"))
				.add("art", player.get("art")));
		}
		assertEquals(22, players.size());
		Files.createDirectories(Paths.get("target"));
		Files.write(Paths.get("target", "m5c-crowded-players.json"), players.toString().getBytes(StandardCharsets.UTF_8));
		assertEquals(new String(Files.readAllBytes(Paths.get("..", "browser-client", "test", "fixtures", "m5c-crowded-players.json")), StandardCharsets.UTF_8), players.toString());
	}
	@Test void nativeRouteCanStopAndContinueWithAnotherDeclaration() throws Exception {
		SetupSession session = readySession(true);
		TestRolls.on(engine(session)).general(1, 1, 3, 3, 3, 3, 3, 3);
		submit(session, view(session).get("actions").asArray().get(82).asObject());
		assertEquals("REGULAR", view(session).getString("turnMode", null));
		JsonObject before = view(session);
		String role = before.getString("actor", null);
		JsonObject runner = null;
		for (JsonValue value : before.get("players").asArray()) {
			JsonObject player = value.asObject();
			if (role.equals(player.getString("role", null)) && player.getInt("slot", -1) == 11) runner = player;
		}
		assertTrue(runner != null);
		String playerId = runner.getString("id", null);
		int startX = runner.getInt("x", -1), y = runner.getInt("y", -1);
		int direction = "home".equals(role) ? -1 : 1;
		JsonObject select = null;
		for (JsonValue value : before.get("actions").asArray()) {
			JsonObject action = value.asObject();
			if ("select".equals(action.getString("kind", null))
				&& playerId.equals(action.get("target").asObject().getString("playerId", null))) select = action;
		}
		assertTrue(select != null);
		submit(session, select);
		JsonArray firstWaypoints = new JsonArray().add(new JsonObject().add("x", startX + 2 * direction).add("y", y));
		JsonObject firstPreview = session.routePreview(role, view(session).getInt("revision", -1), firstWaypoints);
		assertEquals(2, firstPreview.get("steps").asArray().size());
		assertEquals(0, firstPreview.get("steps").asArray().get(0).asObject().getInt("dodge", -1));
		JsonObject firstRoute = request(view(session), "route").add("playerId", playerId).add("waypoints", firstWaypoints);
		assertEquals("ACCEPTED", session.apply(role, firstRoute).getString("code", null));
		assertEquals(startX + 2 * direction, engine(session).getGame().getFieldModel()
			.getPlayerCoordinate(engine(session).getGame().getPlayerById(playerId)).getX());
		assertTrue(session.apply(role, firstRoute).getBoolean("duplicate", false));
		JsonArray secondWaypoints = new JsonArray().add(new JsonObject().add("x", startX + 3 * direction).add("y", y));
		assertEquals("STALE_REVISION", assertThrows(MatchService.Failure.class,
			() -> session.routePreview(role, firstPreview.getInt("revision", -1), secondWaypoints)).code);
		JsonObject secondPreview = session.routePreview(role, view(session).getInt("revision", -1), secondWaypoints);
		assertEquals(1, secondPreview.get("steps").asArray().size());
		assertEquals("ACCEPTED", session.apply(role, request(view(session), "route")
			.add("playerId", playerId).add("waypoints", secondWaypoints)).getString("code", null));
		assertEquals(startX + 3 * direction, engine(session).getGame().getFieldModel()
			.getPlayerCoordinate(engine(session).getGame().getPlayerById(playerId)).getX());
		assertEquals(view(session).get("players"), session.spectatorView().get("players"));
	}
	@Test void nativeRoutePausesForDodgeRerollThenContinuesRemainingSquares() throws Exception {
		SetupSession session = readySession(true);
		TestRolls.on(engine(session)).general(1, 1, 3, 3, 3, 3, 3, 3);
		submit(session, view(session).get("actions").asArray().get(82).asObject());
		assertEquals("REGULAR", view(session).getString("turnMode", null));
		JsonObject before = view(session);
		String role = before.getString("actor", null);
		JsonObject runner = null;
		for (JsonValue value : before.get("players").asArray()) {
			JsonObject player = value.asObject();
			if (role.equals(player.getString("role", null)) && player.getInt("slot", -1) == 1) runner = player;
		}
		assertTrue(runner != null);
		String playerId = runner.getString("id", null);
		int startX = runner.getInt("x", -1), y = runner.getInt("y", -1);
		int direction = "home".equals(role) ? -1 : 1;
		JsonObject select = null;
		for (JsonValue value : before.get("actions").asArray()) {
			JsonObject action = value.asObject();
			if ("select".equals(action.getString("kind", null))
				&& playerId.equals(action.get("target").asObject().getString("playerId", null))) select = action;
		}
		assertTrue(select != null);
		submit(session, select);
		JsonArray waypoints = new JsonArray().add(new JsonObject().add("x", startX + direction).add("y", y))
			.add(new JsonObject().add("x", startX + direction).add("y", y + 1));
		JsonObject preview = session.routePreview(role, view(session).getInt("revision", -1), waypoints);
		assertEquals(2, preview.get("steps").asArray().size());
		assertTrue(preview.get("steps").asArray().get(0).asObject().getInt("dodge", 0) > 0);
		engine(session).getDiceRoller().clearTestRolls();
		TestRolls.on(engine(session)).general(1);
		assertEquals("ACCEPTED", session.apply(role, request(view(session), "route")
			.add("playerId", playerId).add("waypoints", waypoints)).getString("code", null));
		assertEquals(startX + direction, engine(session).getGame().getFieldModel()
			.getPlayerCoordinate(engine(session).getGame().getPlayerById(playerId)).getX());
		assertEquals(y, engine(session).getGame().getFieldModel()
			.getPlayerCoordinate(engine(session).getGame().getPlayerById(playerId)).getY());
		JsonObject teamReroll = null;
		for (JsonValue value : view(session).get("actions").asArray()) {
			JsonObject action = value.asObject();
			if (action.getString("id", "").endsWith("reroll:team")) teamReroll = action;
		}
		assertTrue(teamReroll != null, "Expected a team reroll after the forced failed dodge");
		// The native team reroll checks Team Captain before rerolling Dodge.
		TestRolls.on(engine(session)).general(6, 6);
		submit(session, teamReroll);
		assertEquals(startX + direction, engine(session).getGame().getFieldModel()
			.getPlayerCoordinate(engine(session).getGame().getPlayerById(playerId)).getX());
		assertEquals(y + 1, engine(session).getGame().getFieldModel()
			.getPlayerCoordinate(engine(session).getGame().getPlayerById(playerId)).getY());
		assertEquals(view(session).get("players"), session.spectatorView().get("players"));
	}
	@Test void nativeRouteIncludesBothRushSquaresAndResumesAfterTeamReroll() throws Exception {
		SetupSession session = readySession(true);
		TestRolls.on(engine(session)).general(1, 1, 3, 3, 3, 3, 3, 3);
		submit(session, view(session).get("actions").asArray().get(82).asObject());
		assertEquals("REGULAR", view(session).getString("turnMode", null));
		JsonObject before = view(session);
		String role = before.getString("actor", null);
		JsonObject runner = null;
		for (JsonValue value : before.get("players").asArray()) {
			JsonObject player = value.asObject();
			if (role.equals(player.getString("role", null)) && player.getInt("slot", -1) == 11) runner = player;
		}
		assertTrue(runner != null);
		String playerId = runner.getString("id", null);
		int startX = runner.getInt("x", -1), y = runner.getInt("y", -1);
		int direction = "home".equals(role) ? -1 : 1;
		JsonObject select = null;
		for (JsonValue value : before.get("actions").asArray()) {
			JsonObject action = value.asObject();
			if ("select".equals(action.getString("kind", null))
				&& playerId.equals(action.get("target").asObject().getString("playerId", null))) select = action;
		}
		assertTrue(select != null);
		submit(session, select);
		JsonArray waypoints = new JsonArray().add(new JsonObject().add("x", startX + 8 * direction).add("y", y));
		JsonObject preview = session.routePreview(role, view(session).getInt("revision", -1), waypoints);
		assertEquals(8, preview.get("steps").asArray().size());
		assertEquals(0, preview.get("steps").asArray().get(5).asObject().getInt("rush", -1));
		assertTrue(preview.get("steps").asArray().get(6).asObject().getInt("rush", 0) > 0);
		assertTrue(preview.get("steps").asArray().get(7).asObject().getInt("rush", 0) > 0);
		engine(session).getDiceRoller().clearTestRolls();
		TestRolls.on(engine(session)).general(1);
		assertEquals("ACCEPTED", session.apply(role, request(view(session), "route")
			.add("playerId", playerId).add("waypoints", waypoints)).getString("code", null));
		JsonObject teamReroll = null;
		for (JsonValue value : view(session).get("actions").asArray()) {
			JsonObject action = value.asObject();
			if (action.getString("id", "").endsWith("reroll:team")) teamReroll = action;
		}
		assertTrue(teamReroll != null, "Expected a team reroll after the forced failed rush");
		TestRolls.on(engine(session)).general(6, 6);
		submit(session, teamReroll);
		assertEquals(startX + 8 * direction, engine(session).getGame().getFieldModel()
			.getPlayerCoordinate(engine(session).getGame().getPlayerById(playerId)).getX());
		assertEquals(view(session).get("players"), session.spectatorView().get("players"));
	}
	@Test void nativeRouteAvoidsDodgeWhileManualRiskyRouteRemainsAvailable() throws Exception {
		SetupSession session = readySession(true);
		TestRolls.on(engine(session)).general(1, 1, 3, 3, 3, 3, 3, 3);
		submit(session, view(session).get("actions").asArray().get(82).asObject());
		assertEquals("REGULAR", view(session).getString("turnMode", null));
		JsonObject before = view(session);
		String role = before.getString("actor", null);
		JsonObject runner = null, opponent = null;
		for (JsonValue value : before.get("players").asArray()) {
			JsonObject player = value.asObject();
			if (player.getInt("slot", -1) != 11) continue;
			if (role.equals(player.getString("role", null))) runner = player;
			else opponent = player;
		}
		assertTrue(runner != null && opponent != null);
		String playerId = runner.getString("id", null);
		int startX = runner.getInt("x", -1), y = runner.getInt("y", -1);
		int direction = "home".equals(role) ? -1 : 1;
		JsonObject select = null;
		for (JsonValue value : before.get("actions").asArray()) {
			JsonObject action = value.asObject();
			if ("select".equals(action.getString("kind", null))
				&& playerId.equals(action.get("target").asObject().getString("playerId", null))) select = action;
		}
		assertTrue(select != null);
		submit(session, select);
		engine(session).getGame().getFieldModel().setPlayerCoordinate(
			engine(session).getGame().getPlayerById(opponent.getString("id", null)),
			new com.fumbbl.ffb.FieldCoordinate(startX + 3 * direction, y));
		JsonArray target = new JsonArray().add(new JsonObject().add("x", startX + 4 * direction).add("y", y));
		JsonArray smart = session.routePreview(role, view(session).getInt("revision", -1), target).get("steps").asArray();
		assertTrue(smart.size() <= 8);
		for (JsonValue value : smart) {
			assertEquals(0, value.asObject().getInt("dodge", -1));
			assertEquals(0, value.asObject().getInt("rush", -1));
			assertEquals(0, value.asObject().get("reactions").asArray().size());
		}
		JsonArray manualWaypoints = new JsonArray()
			.add(new JsonObject().add("x", startX + direction).add("y", y))
			.add(new JsonObject().add("x", startX + 2 * direction).add("y", y))
			.add(new JsonObject().add("x", startX + 3 * direction).add("y", y + 1))
			.add(new JsonObject().add("x", startX + 4 * direction).add("y", y));
		JsonArray manual = session.routePreview(role, view(session).getInt("revision", -1), manualWaypoints).get("steps").asArray();
		assertEquals(4, manual.size());
		assertTrue(manual.get(2).asObject().getInt("dodge", 0) > 0);
	}
	@Test void twelvePlayerRosterMustFieldItsCaptainAndCanCorrectPlacementThroughReserves() throws Exception {
		SetupSession session = session(12); choices(session);
		JsonObject view = view(session); String actor = view.getString("actor", null);
		String captain = null, replacement = null;
		int index = 0;
		for (JsonValue value : view.get("players").asArray()) {
			JsonObject player = value.asObject();
			if (!actor.equals(player.getString("role", null))) continue;
			if (player.getInt("slot", 0) == 1) { captain = player.getString("id", null); continue; }
			int x = index < 3 ? 12 : 10; if ("away".equals(actor)) x = 25 - x;
			int y = index < 3 ? index + 6 : index + 1;
			assertEquals("ACCEPTED", session.apply(actor, request(view(session), "place").add("playerId", player.get("id"))
				.add("to", new JsonObject().add("x", x).add("y", y))).getString("code", null));
			replacement = player.getString("id", null); index++;
		}
		assertEquals("ILLEGAL_SETUP", session.apply(actor, request(view(session), "confirm")).getString("code", null));
		assertEquals("ACCEPTED", session.apply(actor, request(view(session), "place").add("playerId", replacement).add("to", JsonValue.NULL)).getString("code", null));
		assertEquals("ACCEPTED", session.apply(actor, request(view(session), "place").add("playerId", captain)
			.add("to", new JsonObject().add("x", "home".equals(actor) ? 10 : 15).add("y", 11))).getString("code", null));
		assertEquals("ACCEPTED", session.apply(actor, request(view(session), "confirm")).getString("code", null));
	}
	@Test void failedEngineCannotAdvertiseAnAcceptedSnapshotOrRetry() throws Exception {
		SetupSession session = session(11);
		java.lang.reflect.Field failed = SetupSession.class.getDeclaredField("failed");
		failed.setAccessible(true); failed.setBoolean(session, true);
		JsonObject response = session.reply("load", "ACCEPTED", true, "home");
		assertEquals("SESSION_UNAVAILABLE", response.getString("code", null));
		assertTrue(response.get("state").isNull());
		assertEquals(false, response.getBoolean("duplicate", true));
	}
	@Test void genuinePrematchAndBothSetupsReachKickoffWithoutFixtureDice() throws Exception {
		SetupSession session = session(11);
		JsonObject view = view(session);
		assertEquals("coin", view.get("prompt").asObject().getString("kind", null));
		choices(session);
		for (int side = 0; side < 2; side++) {
			view = view(session); String role = view.getString("actor", null);
			assertEquals("SETUP", view.getString("phase", null));
			JsonObject invalid = request(view, "confirm");
			assertEquals("ILLEGAL_SETUP", session.apply(role, invalid).getString("code", null));
			int index = 0;
			for (JsonValue value : view.get("players").asArray()) {
				JsonObject player = value.asObject();
				if (!role.equals(player.getString("role", null))) continue;
				int x = index < 3 ? 12 : 10; if ("away".equals(role)) x = 25 - x;
				int y = index < 3 ? 6 + index : 4 + index - 3;
				JsonObject move = request(view(session), "place").add("playerId", player.get("id"))
					.add("to", new JsonObject().add("x", x).add("y", y));
				assertEquals("ACCEPTED", session.apply(role, move).getString("code", null));
				String after = serialized(session);
				assertTrue(session.apply(role, move).getBoolean("duplicate", false));
				assertEquals(after, serialized(session));
				index++;
			}
			assertEquals("ACCEPTED", session.apply(role, request(view(session), "confirm")).getString("code", null));
		}
		assertEquals("READY_FOR_KICKOFF", view(session).getString("phase", null));
		assertEquals(26, view(session).getInt("revision", -1));
	}

	@Test void wrongRoleInvalidPlacementAndStaleRequestsDoNotChangeEngineView() throws Exception {
		SetupSession session = session(11);
		JsonObject view = view(session), prompt = view.get("prompt").asObject();
		JsonObject choice = request(view, "choice").add("promptId", prompt.get("id")).add("optionId", "heads");
		String role = view.getString("actor", null), before = view.toString();
        final String wrong = "home".equals(role) ? "away" : "home";
		assertEquals("WRONG_ACTOR", assertThrows(MatchService.Failure.class,
			() -> session.apply(wrong, choice)).code);
		assertEquals(before, view(session).toString());
		choices(session);
		view = view(session); role = view.getString("actor", null);
		final String actor = role;
		JsonObject bad = request(view, "place").add("playerId", view.get("players").asArray().get(0).asObject().get("id"))
			.add("to", new JsonObject().add("x", 26).add("y", 0));
		String atSetup = view.toString();
		assertThrows(MatchService.Failure.class, () -> session.apply(actor, bad));
		assertEquals(atSetup, view(session).toString());
	}

    @Test void kickoffAndBothParticipantsMoveAcrossMultipleTurns() throws Exception {
        SetupSession session = readySession();
        JsonObject snapshot = view(session);
        JsonObject kick = snapshot.get("actions").asArray().get(90).asObject();
        submit(session, kick);
        for (int i = 0; i < 20 && !"REGULAR".equals(view(session).getString("turnMode", null)); i++) {
            JsonObject current = view(session);
            assertTrue(current.get("actions").asArray().size() > 0, "Unsupported kickoff: " + serialized(session));
            JsonObject next = current.get("actions").asArray().get(0).asObject();
            for (JsonValue value : current.get("actions").asArray()) if (value.asObject().getString("id", "").contains("decline-event")) next = value.asObject();
            submit(session, next);
        }
        assertEquals("REGULAR", view(session).getString("turnMode", null));
        for (int turn = 0; turn < 4; turn++) {
            JsonObject select = findAction(session, "select");
            submit(session, select);
            JsonObject move = findAction(session, "move");
            JsonObject request = request(view(session), "action").add("actionId", move.get("id"));
            String role = move.getString("actor", null);
            String before = serialized(session);
            TestRolls.on(engine(session)).block("skull");
            int diceBefore = engine(session).getDiceRoller().getTestRolls().values().stream().mapToInt(java.util.List::size).sum();
            JsonObject illegal = request(view(session), "action").add("actionId", "not-issued");
            assertEquals("INVALID_OPTION", assertThrows(MatchService.Failure.class, () -> session.apply(role, illegal)).code);
            assertEquals(before, serialized(session));
            assertEquals(diceBefore, engine(session).getDiceRoller().getTestRolls().values().stream().mapToInt(java.util.List::size).sum());
            assertEquals("WRONG_ACTOR", assertThrows(MatchService.Failure.class,
                () -> session.apply("home".equals(role) ? "away" : "home", request)).code);
            assertEquals(before, serialized(session));
            assertEquals("ACCEPTED", session.apply(role, request).getString("code", null));
            String after = serialized(session);
            assertTrue(session.apply(role, request).getBoolean("duplicate", false));
            assertEquals(after, serialized(session));
            assertEquals(diceBefore, engine(session).getDiceRoller().getTestRolls().values().stream().mapToInt(java.util.List::size).sum());
            JsonObject stale = JsonObject.readFrom(request.toString()).set("requestId", UUID.randomUUID().toString());
            assertEquals("STALE_REVISION", assertThrows(MatchService.Failure.class, () -> session.apply(role, stale)).code);
            assertEquals(after, serialized(session));
            for (int decision = 0; decision < 10 && !hasAction(session, "endTurn"); decision++) {
                assertTrue(view(session).get("actions").asArray().size() > 0, "Unsupported decision: " + serialized(session));
                submit(session, view(session).get("actions").asArray().get(0).asObject());
            }
            submit(session, findAction(session, "endTurn"));
        }
        assertTrue(view(session).getInt("turn", 0) >= 3);
    }
    @Test void everyKickoffResultCanProgressToRegularTurn() throws Exception {
        for (int total = 2; total <= 12; total++) {
            SetupSession session = readySession(true);
            JsonObject ready = view(session).get("driveTracker").asObject();
            assertEquals("KICK_TARGET", ready.getString("phase", null));
            String receivingRole = ready.getString("receivingRole", null);
            int first = Math.min(6, total - 1), second = total - first;
            TestRolls.on(engine(session)).general(1, 1, first, second);
            for (int i = 0; i < 100; i++) TestRolls.on(engine(session)).general(3);
            submit(session, view(session).get("actions").asArray().get(82).asObject());
            for (int i = 0; i < 15 && !"REGULAR".equals(view(session).getString("turnMode", null)); i++) {
                JsonObject snapshot = view(session);
                JsonObject tracker = snapshot.get("driveTracker").asObject();
                assertEquals("KICKOFF", tracker.getString("phase", null), "Kickoff " + total);
                assertEquals(receivingRole, tracker.getString("receivingRole", null), "Kickoff side " + total);
                if (snapshot.get("kickoff") != null) {
                    assertEquals(snapshot.get("kickoff").asObject().getString("event", null), tracker.getString("event", null));
                    assertTrue(!tracker.getBoolean("eventComplete", true));
                }
                JsonObject chosen = null;
                for (JsonValue value : view(session).get("actions").asArray()) {
                    JsonObject action = value.asObject();
                    if (chosen == null || action.getString("id", "").contains("decline-event") || action.getString("id", "").contains("end-event")) chosen = action;
                }
                assertTrue(chosen != null, "Kickoff " + total + " stalled at " + engine(session).getCurrentStep().getId());
                submit(session, chosen);
            }
            assertEquals("REGULAR", view(session).getString("turnMode", null), "Kickoff " + total);
            assertTrue(view(session).get("driveTracker") == null, "Hide before the first ordinary action: " + total);
        }
    }
    @Test void selectedSolidDefencePlayerCanBeRedeployedAndConfirmed() throws Exception {
        SetupSession session = readySession();
        // Start with two players in the lower wide zone so moving a third there
        // is an invalid final formation, even though nobody enters reserves now.
        var game = engine(session).getGame();
        var widePlayer = game.getActingTeam().getPlayers()[9];
        var wideFrom = game.getFieldModel().getPlayerCoordinate(widePlayer);
        game.getFieldModel().setPlayerCoordinate(widePlayer, new com.fumbbl.ffb.FieldCoordinate(wideFrom.getX(), 12));
        TestRolls.on(engine(session)).general(1, 1, 2, 2, 3);
        submit(session, view(session).get("actions").asArray().get(82).asObject());
        JsonObject pick = null;
        for (JsonValue value : view(session).get("actions").asArray()) if (value.asObject().getString("id", "").contains("event-pick:")) { pick = value.asObject(); break; }
        assertTrue(pick != null, "Expected Solid Defence player choice");
        String playerId = pick.getString("id", "").split("event-pick:")[1];
        com.fumbbl.ffb.FieldCoordinate original = engine(session).getGame().getFieldModel().getPlayerCoordinate(engine(session).getGame().getPlayerById(playerId));
        submit(session, pick);
        submit(session, actionEnding(session, ":event-confirm"));
        assertEquals("SOLID_DEFENCE", view(session).getString("turnMode", null));
        assertEquals(original, game.getFieldModel().getPlayerCoordinate(game.getPlayerById(playerId)), "Selected players stay on the pitch");
        JsonObject intoWideZone = null;
        for (JsonValue offered : view(session).get("actions").asArray()) {
            JsonObject option = offered.asObject();
            if ("kickoffMove".equals(option.getString("kind", null)) && option.get("target").asObject().getInt("y", -1) == 13) {
                intoWideZone = option; break;
            }
        }
        assertTrue(intoWideZone != null);
        submit(session, intoWideZone);
        JsonObject invalid = request(view(session), "action").add("actionId", actionEnding(session, ":confirm-solid-defence").get("id"));
        String before = serialized(session), role = view(session).getString("actor", null);
        int revision = view(session).getInt("revision", -1);
        JsonObject rejected = session.apply(role, invalid);
        assertEquals("ILLEGAL_SETUP", rejected.getString("code", null));
        assertTrue(rejected.get("setupErrors").asArray().size() > 0);
        assertEquals(revision, rejected.get("state").asObject().getInt("revision", -1));
        JsonObject retry = session.apply(role, invalid);
        assertTrue(retry.getBoolean("duplicate", false));
        assertEquals(rejected.get("setupErrors"), retry.get("setupErrors"));
        assertEquals(before, serialized(session));
        submit(session, actionEnding(session, ":" + original.getX() + ":" + original.getY()));
        submit(session, actionEnding(session, ":confirm-solid-defence"));
        assertTrue(!"SOLID_DEFENCE".equals(view(session).getString("turnMode", null)));
    }
    @Test void selectedChargePlayerCanTakeNativeKickoffTurn() throws Exception {
        SetupSession session = readySession();
        TestRolls.on(engine(session)).general(1, 1, 5, 5, 3, 3, 3);
        submit(session, view(session).get("actions").asArray().get(82).asObject());
        JsonObject pick = null;
        for (JsonValue value : view(session).get("actions").asArray()) if (value.asObject().getString("id", "").contains("event-pick:")) { pick = value.asObject(); break; }
        assertTrue(pick != null, "Expected Charge selection");
        JsonObject toggle = request(view(session), "action").add("actionId", pick.get("id"));
        String role = pick.getString("actor", null);
        String engineBefore = serialized(session);
        assertEquals("ACCEPTED", session.apply(role, toggle).getString("code", null));
        JsonObject afterSelection = JsonObject.readFrom(serialized(session));
        assertEquals(1, afterSelection.get("currentStep").asObject().getInt("kickoffAdjustments", -1));
        afterSelection.get("currentStep").asObject().remove("kickoffAdjustments");
        assertEquals(JsonObject.readFrom(engineBefore), afterSelection,
            "Selection only spends the native stage allowance; positions, commands and step progression do not change");
        String selected = view(session).toString();
        String engineAfter = serialized(session);
        assertTrue(session.apply(role, toggle).getBoolean("duplicate", false));
        assertEquals(selected, view(session).toString());
        assertEquals(engineAfter, serialized(session), "A duplicate does not spend another adjustment");
        submit(session, actionEnding(session, ":event-confirm"));
        assertEquals("BLITZ", view(session).getString("turnMode", null));
        submit(session, findAction(session, "select"));
        submit(session, findAction(session, "move"));
        submit(session, findAction(session, "endTurn"));
        assertTrue(!"BLITZ".equals(view(session).getString("turnMode", null)));
    }

    @Test void skullChoiceCausesOneTurnoverAndRetryConsumesNoDice() throws Exception {
        SetupSession session = readySession();
        TestRolls.on(engine(session)).general(1, 1, 3, 3, 3, 3, 3, 3);
        submit(session, view(session).get("actions").asArray().get(82).asObject());
        assertEquals("REGULAR", view(session).getString("turnMode", null));
        String originalActor = view(session).getString("actor", null);
        engine(session).getDiceRoller().clearTestRolls();
        TestRolls.on(engine(session)).block("skull", "pushback").armor(2, 2);
        submit(session, findAction(session, "selectBlock"));
        submit(session, findAction(session, "block"));
        JsonObject die = findAction(session, "blockDie");
        JsonObject choose = request(view(session), "action").add("actionId", die.get("id"));
        assertEquals("ACCEPTED", session.apply(die.getString("actor", null), choose).getString("code", null));
        assertTrue(!originalActor.equals(view(session).getString("actor", null)), "Native turnover changes active team");
        String after = serialized(session);
        int queued = engine(session).getDiceRoller().getTestRolls().values().stream().mapToInt(java.util.List::size).sum();
        assertTrue(session.apply(die.getString("actor", null), choose).getBoolean("duplicate", false));
        assertEquals(after, serialized(session));
        assertEquals(queued, engine(session).getDiceRoller().getTestRolls().values().stream().mapToInt(java.util.List::size).sum());
    }

    @Test void combinedReplayAndTranscriptBudgetRejectsBeforeAnyEngineMutation() throws Exception {
        SetupSession session = session(11, true);
        java.lang.reflect.Field bytes = SetupSession.class.getDeclaredField("replayBytes");
        bytes.setAccessible(true); bytes.setInt(session, 40 * 1024 * 1024);
        java.lang.reflect.Field transcriptField = SetupSession.class.getDeclaredField("transcript");
        transcriptField.setAccessible(true);
        Object transcript = transcriptField.get(session);
        java.lang.reflect.Field transcriptBytes = transcriptField.getType().getDeclaredField("bytes");
        transcriptBytes.setAccessible(true); transcriptBytes.setInt(transcript, 24 * 1024 * 1024);
        JsonObject snapshot = view(session), prompt = snapshot.get("prompt").asObject();
        String before = serialized(session);
        JsonObject command = request(snapshot, "choice").add("promptId", prompt.get("id")).add("optionId", "heads");
        assertEquals("REPLAY_LIMIT", assertThrows(MatchService.Failure.class,
            () -> session.apply(prompt.getString("actor", null), command)).code);
        assertEquals(before, serialized(session));
    }

    @Test void fullMatchUsesNativeHalftimeAndCompletesExactlyOnce() throws Exception {
        SetupSession session = readySession();
        int halves = 0;
        JsonObject lastRequest = null; String lastRole = null;
        for (int action = 0; action < 150 && !session.isComplete(); action++) {
            JsonObject snapshot = view(session);
            if ("SETUP".equals(snapshot.getString("phase", null))) {
                assertEquals(2, snapshot.getInt("half", 0));
                halves++;
                arrangeSetup(session);
                continue;
            }
            JsonObject selected;
            if ("READY_FOR_KICKOFF".equals(snapshot.getString("phase", null))) {
                engine(session).getDiceRoller().clearTestRolls();
                TestRolls.on(engine(session)).general(1, 1, 3, 3, 3, 3, 3, 3);
                selected = snapshot.get("actions").asArray().get(82).asObject();
            } else if (hasAction(session, "endTurn")) selected = findAction(session, "endTurn");
            else {
                assertTrue(snapshot.get("actions").asArray().size() > 0, "Unsupported: " + serialized(session));
                selected = snapshot.get("actions").asArray().get(0).asObject();
            }
            lastRequest = request(snapshot, "action").add("actionId", selected.get("id"));
            lastRole = selected.getString("actor", null);
            assertEquals("ACCEPTED", session.apply(lastRole, lastRequest).getString("code", null));
            String after = serialized(session);
            assertTrue(session.apply(lastRole, lastRequest).getBoolean("duplicate", false));
            assertEquals(after, serialized(session), "Every transition retry leaves native state unchanged");
        }
        assertTrue(session.isComplete());
        assertEquals(2, halves, "Both teams set up again at halftime");
        assertEquals("FULL_TIME", view(session).getString("phase", null));
        assertEquals(0, view(session).get("actions").asArray().size());
        String artifact = session.completedMatch().json();
        assertTrue(session.apply(lastRole, lastRequest).getBoolean("duplicate", false));
        assertEquals(artifact, session.completedMatch().json(), "Completion retry records no second event");
        JsonObject replay = JsonObject.readFrom(artifact);
        assertEquals(view(session).getInt("revision", -1) + 1, replay.get("events").asArray().size());
        assertEquals(0, replay.getInt("homeScore", -1));
        assertEquals(0, replay.getInt("awayScore", -1));
        assertEquals("MATCH_COMPLETED", assertThrows(MatchService.Failure.class,
            () -> session.apply("home", request(view(session), "confirm"))).code);
    }

    @Test void nativeTouchdownStartsAnotherDriveAndRetryDoesNotScoreAgain() throws Exception {
        SetupSession session = readySession();
        TestRolls.on(engine(session)).general(1, 1, 3, 3, 3, 3, 3, 3);
        submit(session, view(session).get("actions").asArray().get(82).asObject());
        com.fumbbl.ffb.model.Game game = engine(session).getGame();
        com.fumbbl.ffb.model.Player<?> scorer = game.getActingTeam().getPlayers()[0];
        boolean home = game.isHomePlaying();
        com.fumbbl.ffb.FieldCoordinate at = new com.fumbbl.ffb.FieldCoordinate(home ? 24 : 1, 7);
        game.getFieldModel().setPlayerCoordinate(scorer, at);
        game.getFieldModel().setBallCoordinate(at);
        game.getFieldModel().setBallInPlay(true);
        game.getFieldModel().setBallMoving(false);
        JsonObject select = null;
        for (JsonValue value : view(session).get("actions").asArray()) {
            JsonObject option = value.asObject();
            if ("select".equals(option.getString("kind", null)) && option.getString("id", "").endsWith(scorer.getId())) select = option;
        }
        assertTrue(select != null); submit(session, select);
        JsonObject score = actionEnding(session, ":move-" + (home ? 25 : 0) + "-7");
        JsonObject command = request(view(session), "action").add("actionId", score.get("id"));
        String role = score.getString("actor", null);
        assertEquals("ACCEPTED", session.apply(role, command).getString("code", null));
        assertEquals(1, view(session).getInt(home ? "homeScore" : "awayScore", 0));
        assertEquals("SETUP", view(session).getString("phase", null));
        assertEquals(2, view(session).getInt("drive", 0));
        String after = serialized(session);
        assertTrue(session.apply(role, command).getBoolean("duplicate", false));
        assertEquals(after, serialized(session));
        arrangeSetup(session); arrangeSetup(session);
        assertEquals("READY_FOR_KICKOFF", view(session).getString("phase", null));
    }

    @Test void swelteringHeatExhaustionAfterTouchdownIsNotProjectedAsASetupReserve() throws Exception {
        SetupSession session = readySession();
        com.fumbbl.ffb.server.GameState engine = engine(session);
        TestRolls.on(engine).general(1, 1, 3, 3, 3, 3, 3, 3);
        submit(session, view(session).get("actions").asArray().get(82).asObject());
        com.fumbbl.ffb.model.Game game = engine.getGame();
        com.fumbbl.ffb.model.Player<?> scorer = game.getActingTeam().getPlayers()[0];
        boolean home = game.isHomePlaying();
        com.fumbbl.ffb.FieldCoordinate at = new com.fumbbl.ffb.FieldCoordinate(home ? 24 : 1, 7);
        game.getFieldModel().setPlayerCoordinate(scorer, at);
        game.getFieldModel().setBallCoordinate(at);
        game.getFieldModel().setBallInPlay(true);
        game.getFieldModel().setBallMoving(false);
        game.getFieldModel().setWeather(Weather.SWELTERING_HEAT);
        JsonObject select = null;
        for (JsonValue value : view(session).get("actions").asArray()) {
            JsonObject option = value.asObject();
            if ("select".equals(option.getString("kind", null)) && option.getString("id", "").endsWith(scorer.getId())) select = option;
        }
        assertTrue(select != null); submit(session, select);
        JsonObject score = actionEnding(session, ":move-" + (home ? 25 : 0) + "-7");
        submit(session, score);

        JsonObject snapshot = view(session);
        assertEquals("SETUP", snapshot.getString("phase", null));
        String setupActor = snapshot.getString("actor", null);
        JsonObject exhausted = null;
        for (JsonValue value : snapshot.get("players").asArray()) {
            JsonObject player = value.asObject();
            if (setupActor.equals(player.getString("role", null)) && "Exhausted".equals(player.getString("status", null))) {
                exhausted = player;
                break;
            }
        }
        assertTrue(exhausted != null, "Sweltering Heat after touchdown must leave an exhausted player on the setup actor's roster");
        assertEquals("other", exhausted.getString("offPitch", null));
        assertTrue(exhausted.get("x").isNull() && exhausted.get("y").isNull());

        JsonObject before = snapshot;
        JsonObject placeExhausted = request(before, "place").add("playerId", exhausted.get("id")).add("to", JsonValue.NULL);
        String serializedBefore = serialized(session);
        String projectionBefore = snapshot.toString();
        assertEquals("ILLEGAL_PLACEMENT", assertThrows(MatchService.Failure.class,
            () -> session.apply(setupActor, placeExhausted)).code);
        assertEquals(serializedBefore, serialized(session), "An exhausted player cannot be restored to reserve by a setup command");
        assertEquals(projectionBefore, view(session).toString(), "Rejected setup placement leaves the projection and revision unchanged");
        JsonObject targetPitch = request(before, "place").add("playerId", exhausted.get("id")).add("to",
            new JsonObject().add("x", "home".equals(setupActor) ? 1 : 24).add("y", 0));
        assertEquals("ILLEGAL_PLACEMENT", assertThrows(MatchService.Failure.class,
            () -> session.apply(setupActor, targetPitch)).code);
        assertEquals(serializedBefore, serialized(session), "An exhausted player cannot be placed on the pitch");
        assertEquals(projectionBefore, view(session).toString());
    }

    private void arrangeSetup(SetupSession session) {
        JsonObject snapshot = view(session); String role = snapshot.getString("actor", null);
        for (JsonValue value : snapshot.get("players").asArray()) {
            JsonObject player = value.asObject();
            if (role.equals(player.getString("role", null)) && !player.get("x").isNull())
                session.apply(role, request(view(session), "place").add("playerId", player.get("id")).add("to", JsonValue.NULL));
        }
        int index = 0;
        for (JsonValue value : view(session).get("players").asArray()) {
            JsonObject player = value.asObject();
            if (!role.equals(player.getString("role", null))) continue;
            String offPitch = player.getString("offPitch", "other");
            if (!"pitch".equals(offPitch) && !"reserve".equals(offPitch)) continue;
            int x = index < 3 ? 12 : 10; if ("away".equals(role)) x = 25 - x;
            int y = index < 3 ? 6 + index : index + 1;
            session.apply(role, request(view(session), "place").add("playerId", player.get("id"))
                .add("to", new JsonObject().add("x", x).add("y", y))); index++;
        }
        assertEquals("ACCEPTED", session.apply(role, request(view(session), "confirm")).getString("code", null));
    }

    private JsonObject actionEnding(SetupSession session, String ending) {
        for (JsonValue value : view(session).get("actions").asArray()) if (value.asObject().getString("id", "").endsWith(ending)) return value.asObject();
        throw new AssertionError("Missing action ending " + ending + " at " + view(session));
    }

    private boolean hasAction(SetupSession session, String kind) {
        for (JsonValue value : view(session).get("actions").asArray()) if (kind.equals(value.asObject().getString("kind", null))) return true;
        return false;
    }
    private JsonObject findAction(SetupSession session, String kind) throws Exception {
        for (JsonValue value : view(session).get("actions").asArray()) if (kind.equals(value.asObject().getString("kind", null))) return value.asObject();
        throw new AssertionError("Missing " + kind + ": " + serialized(session));
    }
    private void submit(SetupSession session, JsonObject action) {
        assertEquals("ACCEPTED", session.apply(action.getString("actor", null), request(view(session), "action").add("actionId", action.get("id"))).getString("code", null));
    }
    private SetupSession readySession() throws Exception { return readySession(false); }
    private SetupSession readySession(boolean route) throws Exception {
        SetupSession session = session(11, route); choices(session);
        for (int side = 0; side < 2; side++) {
            JsonObject snapshot = view(session); String role = snapshot.getString("actor", null); int index = 0;
            for (JsonValue value : snapshot.get("players").asArray()) {
                JsonObject player = value.asObject(); if (!role.equals(player.getString("role", null))) continue;
                int x = index < 3 ? 12 : 10; if ("away".equals(role)) x = 25 - x;
                int y = index < 3 ? 6 + index : index + 1;
                session.apply(role, request(view(session), "place").add("playerId", player.get("id")).add("to", new JsonObject().add("x", x).add("y", y))); index++;
            }
            assertEquals("ACCEPTED", session.apply(role, request(view(session), "confirm")).getString("code", null));
        }
        return session;
    }

	private void choices(SetupSession session) {
		for (int i = 0; i < 2; i++) {
			JsonObject view = view(session), prompt = view.get("prompt").asObject();
			JsonObject choice = request(view, "choice").add("promptId", prompt.get("id"))
				.add("optionId", prompt.get("options").asArray().get(0));
			assertEquals("ACCEPTED", session.apply(prompt.getString("actor", null), choice).getString("code", null));
		}
	}
	private JsonObject view(SetupSession session) { return SetupSessionFixtureState.actingView(session); }
	private String serialized(SetupSession session) throws Exception { return engine(session).toJsonValue().toString(); }
    private com.fumbbl.ffb.server.GameState engine(SetupSession session) throws Exception {
		java.lang.reflect.Field field = SetupSession.class.getDeclaredField("state"); field.setAccessible(true);
		return (com.fumbbl.ffb.server.GameState) field.get(session);
	}
	private JsonObject request(JsonObject view, String operation) {
		return new JsonObject().add("version", 1).add("type", "setup").add("operation", operation)
			.add("requestId", UUID.randomUUID().toString()).add("matchId", view.get("matchId"))
			.add("expectedRevision", view.get("revision"));
	}
	SetupSession session(int count) throws Exception { return session(count, false); }
	SetupSession session(int count, boolean route) throws Exception {
		RosterCatalog catalog = new RosterCatalog(); List<TeamDraft.Player> players = new ArrayList<>();
		for (int i = 1; i <= count; i++) players.add(new TeamDraft.Player("p" + i, i, "lineman", Collections.emptyList()));
		Map<String, Integer> resources = new LinkedHashMap<>();
		for (String key : catalog.getResources().keySet()) resources.put(key, "rerolls".equals(key) ? 2 : 0);
		TeamDraft draft = new TeamDraft(RosterCatalog.VERSION, "BB2025", "human", RosterCatalog.PRESET, "p1", players, resources);
		TeamValidation.Evaluation evaluation = new TeamValidation(catalog).evaluate(draft);
		FrozenTeam home = new FrozenTeam(UUID.randomUUID().toString(), 1, "away", draft, evaluation.total, evaluation.skillPoints, catalog);
		FrozenTeam away = new FrozenTeam(UUID.randomUUID().toString(), 1, "home", draft, evaluation.total, evaluation.skillPoints, catalog);
		MatchDocument document = new MatchDocument(UUID.randomUUID().toString(), 3, "home", MatchDocument.Lifecycle.ACTIVATED,
			new MatchDocument.Member("home", "away", home), new MatchDocument.Member("away", "home", away));
		return route ? new CompactSessionFixture(new TestServer().getServer(), document, -2, false, false)
			: new CompactSessionFixture(new TestServer().getServer(), document, -2, false, false);
	}
}
