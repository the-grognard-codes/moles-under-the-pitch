package com.fumbbl.ffb.test;

import com.fumbbl.ffb.FieldCoordinate;
import com.fumbbl.ffb.PlayerState;
import com.fumbbl.ffb.Weather;
import com.fumbbl.ffb.server.GameState;
import com.fumbbl.ffb.server.engine.Action;
import com.fumbbl.ffb.server.engine.bb2025.CorePromptActions;
import com.fumbbl.ffb.server.engine.bb2025.CoreTurnActions;
import com.fumbbl.ffb.server.match.CompactSessionFixture;
import com.fumbbl.ffb.server.match.FrozenTeam;
import com.fumbbl.ffb.server.match.InjuryPresentation;
import com.fumbbl.ffb.server.match.MatchDocument;
import com.fumbbl.ffb.server.team.bb2025.RosterCatalog;
import com.fumbbl.ffb.server.team.bb2025.TeamDraft;
import com.fumbbl.ffb.server.team.bb2025.TeamValidation;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.eclipsesource.json.JsonArray;
import com.eclipsesource.json.JsonObject;
import com.eclipsesource.json.JsonValue;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PushbackArtworkTest {

	@Test void nativeKnockdownPushRetainsFrozenArtThroughChainAndProneResolution() throws Exception {
		JsonArray journeys = new JsonArray();
		for (boolean chain : new boolean[] {false, true}) {
			SetupSessionFixtureState state = new SetupSessionFixtureState();
			new GameStateBuilder(state).withRule("BB2025").withWeather(Weather.NICE)
				.withTeam(true, team -> team.player("home:1", player -> player.at(10, 7).stats(6, 3, 3, 5, 8)))
				.withTeam(false, team -> team.player("away:1", player -> player.at(11, 7).stats(6, 3, 3, 5, 8))
					.player("away:2", player -> player.at(chain ? 12 : 20, 6).stats(6, 3, 3, 5, 8))
					.player("away:3", player -> player.at(chain ? 12 : 20, 7).stats(6, 3, 3, 5, 8))
					.player("away:4", player -> player.at(chain ? 12 : 20, 8).stats(6, 3, 3, 5, 8))).build();
			StepEngine.start(state);
			RosterCatalog catalog = new RosterCatalog();
			MatchDocument document = new MatchDocument("00000000-0000-0000-0000-000000000113", 3, "home",
				MatchDocument.Lifecycle.ACTIVATED, new MatchDocument.Member("home", "home", frozen(catalog, "home", "human")),
				new MatchDocument.Member("away", "away", frozen(catalog, "away", "orc")));
			CompactSessionFixture session = new CompactSessionFixture(new TestServer().getServer(), document, -2, false, false);
			state.attachTo(session);
			TestRolls.on(state).block("pow").armor(2, 2);
			perform(session, "selectBlock");
			perform(session, "block");
			perform(session, "blockDie");
			assertEquals(PlayerState.FALLING, state.getGame().getFieldModel().getPlayerState(
				state.getGame().getPlayerById("away:1")).getBase());
			JsonArray frames = new JsonArray();
			capture(session, frames, "push-choice");
			perform(session, "push:away:1:12:6");
			if (chain) {
				assertTrue(actions(state).stream().anyMatch(action -> action.id.contains("away:2")), "Chain destination belongs to second player");
				capture(session, frames, "chain-choice");
				perform(session, "push:away:2:13:5");
			}
			capture(session, frames, "pushed");
			Action followUp = actions(state).stream().filter(action -> "follow-up:yes".equals(action.id)).findFirst().get();
			assertEquals(new FieldCoordinate(11, 7), followUp.targetSquare, "Block initiator follows into the original defender square, including chain pushes");
			assertRestoredFollowUpView(session, followUp.targetSquare);
			perform(session, "follow-up:yes");
			assertEquals(followUp.targetSquare, state.getGame().getFieldModel().getPlayerCoordinate(state.getGame().getPlayerById("home:1")));
			assertEquals(PlayerState.PRONE, state.getGame().getFieldModel().getPlayerState(
				state.getGame().getPlayerById("away:1")).getBase());
			capture(session, frames, "resolved");
			journeys.add(new JsonObject().add("chain", chain).add("frames", frames));
		}
		Files.createDirectories(Paths.get("target"));
		Files.write(Paths.get("target", "adr0003-push-artwork.json"), journeys.toString().getBytes(StandardCharsets.UTF_8));
		JsonArray prior = JsonArray.readFrom(Files.readString(
			Paths.get("..", "browser-client", "test", "fixtures", "adr0003-push-artwork.json"), StandardCharsets.UTF_8));
		for (JsonValue journey : prior) {
			for (JsonValue frame : journey.asObject().get("frames").asArray()) {
				for (String observer : List.of("away", "spectator")) {
					frame.asObject().get(observer).asObject().remove("actions").remove("prompt");
				}
			}
		}
		ProjectionFixtureParity.assertFields(prior, journeys, "adr0003-push-artwork.json");
	}

	private void assertRestoredFollowUpView(CompactSessionFixture session, FieldCoordinate target) {
		JsonObject view = session.restart().reply("load", "ACCEPTED", false, "home").get("state").asObject();
		JsonObject followUp = view.get("actions").asArray().values().stream().map(JsonValue::asObject)
			.filter(action -> action.getString("id", "").endsWith(":follow-up:yes")).findFirst().orElseThrow();
		assertEquals(new JsonObject().add("x", target.getX()).add("y", target.getY()), followUp.get("target"));
	}

	private FrozenTeam frozen(RosterCatalog catalog, String role, String roster) {
		List<TeamDraft.Player> players = new ArrayList<>();
		for (int slot = 1; slot <= 11; slot++) players.add(new TeamDraft.Player(String.valueOf(slot), slot,
			"human".equals(roster) ? "lineman" : "orc-lineman", Collections.emptyList()));
		Map<String, Integer> resources = new LinkedHashMap<>();
		for (String key : catalog.getResources().keySet()) resources.put(key, "rerolls".equals(key) ? 2 : 0);
		TeamDraft draft = new TeamDraft(RosterCatalog.VERSION, "BB2025", roster, RosterCatalog.PRESET, "1", players, resources);
		TeamValidation.Evaluation evaluation = new TeamValidation(catalog).evaluate(draft);
		assertTrue(evaluation.isValid());
		return new FrozenTeam(role, 1, role, draft, evaluation.total, evaluation.skillPoints, catalog);
	}

	private void capture(CompactSessionFixture session, JsonArray frames, String checkpoint) {
		JsonObject home = session.reply("load", "ACCEPTED", false, "home").get("state").asObject();
		JsonObject away = session.reply("load", "ACCEPTED", false, "away").get("state").asObject();
		JsonObject spectator = session.spectatorView();
		assertEquals(home.get("players"), away.get("players"));
		assertEquals(home.get("players"), spectator.get("players"));
		assertEquals(home.get("blockContext"), away.get("blockContext"));
		assertEquals(home.get("blockContext"), spectator.get("blockContext"));
		assertTrue(away.get("actions").asArray().isEmpty());
		assertTrue(spectator.get("actions").asArray().isEmpty());
		if ("push-choice".equals(checkpoint) || "chain-choice".equals(checkpoint))
			assertNotNull(home.get("blockContext"), "Committed context remains while the original target waits to move");
		else assertNull(home.get("blockContext"), "Pushing the target or finishing resolution clears committed context");
		for (JsonValue item : home.get("players").asArray()) {
			JsonObject player = item.asObject();
			assertTrue(!player.get("art").isNull(), "Frozen art is available during every push checkpoint");
		}
		frames.add(new JsonObject().add("checkpoint", checkpoint).add("home", home).add("away", away).add("spectator", spectator));
	}

	private List<Action> actions(GameState state) {
		List<Action> prompts = new CorePromptActions(state, new InjuryPresentation()).actions();
		return prompts.isEmpty() ? new CoreTurnActions(state).actions() : prompts;
	}

	private void perform(CompactSessionFixture session, String kind) {
		JsonObject view = session.reply("load", "ACCEPTED", false, "home").get("state").asObject();
		JsonObject action = null;
		for (JsonValue item : view.get("actions").asArray()) {
			JsonObject offered = item.asObject();
			if (kind.equals(offered.getString("kind", null)) || offered.getString("id", "").endsWith(":" + kind)) {
				action = offered;
				break;
			}
		}
		assertTrue(action != null, "Missing " + kind);
		JsonObject request = new JsonObject().add("operation", "action").add("requestId", UUID.randomUUID().toString())
			.add("expectedRevision", view.get("revision")).add("actionId", action.get("id"));
		assertEquals("ACCEPTED", session.apply(action.getString("actor", null), request).getString("code", null));
	}
}
