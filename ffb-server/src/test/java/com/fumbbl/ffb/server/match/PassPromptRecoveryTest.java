package com.fumbbl.ffb.server.match;

import com.fumbbl.ffb.FieldCoordinate;
import com.fumbbl.ffb.PlayerState;
import com.fumbbl.ffb.ReRolledActions;
import com.fumbbl.ffb.TurnMode;
import com.fumbbl.ffb.Weather;
import com.fumbbl.ffb.dialog.DialogPassBlockParameter;
import com.fumbbl.ffb.dialog.DialogReRollPropertiesParameter;
import com.fumbbl.ffb.mechanics.PassResult;
import com.fumbbl.ffb.model.Game;
import com.fumbbl.ffb.model.Player;
import com.fumbbl.ffb.model.RosterPlayer;
import com.fumbbl.ffb.server.GameState;
import com.fumbbl.ffb.server.IServerJsonOption;
import com.fumbbl.ffb.server.step.StepId;
import com.fumbbl.ffb.server.step.bb2025.pass.StepHailMaryPass;
import com.fumbbl.ffb.util.UtilBox;

import java.util.List;
import java.util.function.Predicate;

import com.eclipsesource.json.JsonObject;
import com.eclipsesource.json.JsonValue;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PassPromptRecoveryTest {
	@Test void recoversTeamRerollAfterMissedHumanPass() throws Exception {
		assertRerollContinuation("Human", "Orc", false);
	}

	@Test void recoversTeamRerollAfterMissedOrcPass() throws Exception {
		assertRerollContinuation("Orc", "Human", false);
	}

	@Test void recoversDeclinedOnTheBallDecision() throws Exception {
		assertOnTheBallContinuation(false);
	}

	@Test void recoversAcceptedOnTheBallDecision() throws Exception {
		assertOnTheBallContinuation(true);
	}

	@Test void recoversHailMaryWithItsRolledResult() throws Exception {
		assertRerollContinuation("Human", "Orc", true);
	}

	private void assertRerollContinuation(String homeRoster, String awayRoster, boolean hailMary) throws Exception {
		for (String choice : List.of(":reroll:team", ":reroll:none")) {
			try (var fixture = new BogrukEngineFixture(homeRoster, awayRoster, 43, false, BogrukEngineFixture.Mode.MEASURED)) {
				pauseDuringPass(fixture, false, hailMary);
				assertPassReroll(fixture, hailMary ? StepId.HAIL_MARY_PASS : StepId.PASS);
				CompactSessionFixture restored = restore(fixture);
				if (hailMary) {
					JsonObject currentStep = checkpoint(restored).get("native").asObject().get("currentStep").asObject();
					var rules = fixture.nativeState().getGame().getRules();
					assertEquals(PassResult.FUMBLE, IServerJsonOption.PASS_RESULT.getFrom(rules, currentStep));
				}
				compareAction(fixture.session, restored, "home", idEndingWith(choice));
			}
		}
	}

	private void assertOnTheBallContinuation(boolean accept) throws Exception {
		try (var fixture = new BogrukEngineFixture("Human", "Orc", 43, false, BogrukEngineFixture.Mode.MEASURED)) {
			pauseDuringPass(fixture, true, false);
			GameState state = fixture.nativeState();
			assertEquals(TurnMode.PASS_BLOCK, state.getGame().getTurnMode());
			assertTrue(state.getGame().getDialogParameter() instanceof DialogPassBlockParameter);
			CompactSessionFixture restored = restore(fixture);
			if (accept) {
				compareAction(fixture.session, restored, "away", hasKind("onTheBall"));
				compareAction(fixture.session, restored, "away", hasKind("reactionMove"));
				compareAction(fixture.session, restored, "away", hasKind("reactionEndPlayer"));
			} else {
				compareAction(fixture.session, restored, "away", idEndingWith(":reaction-stop"));
			}
			assertEquals(TurnMode.REGULAR, state.getGame().getTurnMode());
		}
	}

	@Test void restoresLegacyPassFumbleFlag() throws Exception {
		try (var fixture = new BogrukEngineFixture("Human", "Orc", 43)) {
			GameState state = fixture.nativeState();
			StepHailMaryPass step = new StepHailMaryPass(state);
			JsonObject legacy = step.toJsonValue().remove(IServerJsonOption.PASS_RESULT.getKey());
			var rules = state.getGame().getRules();
			IServerJsonOption.PASS_FUMBLE.addTo(legacy, true);
			assertEquals(PassResult.FUMBLE, IServerJsonOption.PASS_RESULT.getFrom(rules, step.initFrom(rules, legacy).toJsonValue()));
			legacy.set(IServerJsonOption.PASS_FUMBLE.getKey(), false);
			assertEquals(PassResult.INACCURATE, IServerJsonOption.PASS_RESULT.getFrom(rules, step.initFrom(rules, legacy).toJsonValue()));
		}
	}

	@Test void interceptionBelongsToDefenceAndSurvivesRejectedRequestsAndRestore() throws Exception {
		for (boolean decline : List.of(false, true)) {
			try (var fixture = new BogrukEngineFixture("Human", "Orc", 43, false, BogrukEngineFixture.Mode.MEASURED)) {
				pauseDuringPass(fixture, false, false, true);
				var live = fixture.session;
				var away = view(live, "away");
				assertEquals("away", away.getString("actor", null));
				assertEquals("interception", away.getString("decisionKind", null));
				assertTrue(view(live, "home").get("actions").asArray().isEmpty());
				assertTrue(view(live, "spectator").get("actions").asArray().isEmpty());
				var before = checkpoint(live);
				var choice = actionRequest(away, idEndingWith(":intercept:none"));
				assertEquals("WRONG_ACTOR", assertThrows(MatchService.Failure.class,
					() -> live.apply("home", choice)).code);
				assertEquals("STALE_REVISION", assertThrows(MatchService.Failure.class,
					() -> live.apply("away", new JsonObject(choice).set("expectedRevision", live.revision() - 1))).code);
				assertEquals("INVALID_OPTION", assertThrows(MatchService.Failure.class,
					() -> live.apply("away", new JsonObject(choice).set("actionId", live.revision() + ":intercept:missing"))).code);
				assertEquals(before.get("dice"), checkpoint(live).get("dice"));
				assertEquals(before.get("revision").asInt(), live.revision());
				assertNull(live.engine().compactCapture());
				var restored = restore(fixture);
				compareAction(live, restored, "away", decline ? idEndingWith(":intercept:none")
					: hasKind("interception").and(idEndingWith(":intercept:none").negate()));
			}
		}
	}

	private void pauseDuringPass(BogrukEngineFixture fixture, boolean onTheBall, boolean hailMary) throws Exception {
		pauseDuringPass(fixture, onTheBall, hailMary, false);
	}

	private void pauseDuringPass(BogrukEngineFixture fixture, boolean onTheBall, boolean hailMary, boolean intercept) throws Exception {
		advanceToHomeTurn(fixture);
		GameState state = fixture.nativeState();
		Game game = state.getGame();
		Player<?> passer = game.getTeamHome().getPlayers()[0];
		Player<?> receiver = game.getTeamHome().getPlayers()[1];
		Player<?> defender = game.getTeamAway().getPlayers()[0];
		UtilBox.putAllPlayersIntoBox(game);
		place(game, passer, 7, 7);
		place(game, receiver, 11, 7);
		place(game, defender, intercept ? 9 : 15, intercept ? 7 : 10);
		if (onTheBall) ((RosterPlayer) defender).addSkill(game.getRules().getSkillFactory().forName("On The Ball"));
		if (hailMary) ((RosterPlayer) passer).addSkill(game.getRules().getSkillFactory().forName("Hail Mary Pass"));
		game.getFieldModel().setWeather(Weather.NICE);
		game.getTurnData().setPassUsed(false);
		game.getTurnData().setReRolls(2);
		game.getFieldModel().setBallCoordinate(new FieldCoordinate(7, 7));
		game.getFieldModel().setBallMoving(false);
		game.getFieldModel().setBallInPlay(true);

		String declaration = hailMary ? "declareHailMaryPass" : "declarePass";
		apply(fixture.session, "home", actionRequest(view(fixture.session, "home"), hasKind(declaration)
			.and(action -> passer.getId().equals(action.getString("sourcePlayerId", null)))));
		state.getDiceRoller().addTestRoll(onTheBall || intercept ? "6" : "1", game, game.getTeamHome());
		if (intercept) state.getDiceRoller().addTestRoll("6", game, game.getTeamHome());
		apply(fixture.session, "home", actionRequest(view(fixture.session, "home"), hasKind("pass").and(action -> {
			JsonObject square = action.get("target").asObject();
			return square.getInt("x", -1) == 11 && square.getInt("y", -1) == 7;
		})));
	}

	private void advanceToHomeTurn(BogrukEngineFixture fixture) {
		CompactSessionFixture session = fixture.session;
		for (int index = 0; index < 40; index++) {
			String role = view(session, "home").getString("actor", null);
			JsonObject current = view(session, role);
			if ("REGULAR".equals(current.getString("turnMode", null))
				&& current.get("actions").asArray().values().stream().map(JsonValue::asObject).anyMatch(hasKind("endTurn"))) {
				if ("home".equals(role)) return;
				apply(session, role, actionRequest(current, hasKind("endTurn")));
			} else {
				apply(session, role, fixture.recordedDecision(current, "advance-" + index, index));
			}
		}
		throw new AssertionError("Expected a regular home turn");
	}

	private void place(Game game, Player<?> player, int x, int y) {
		game.getFieldModel().setPlayerCoordinate(player, new FieldCoordinate(x, y));
		game.getFieldModel().setPlayerState(player, new PlayerState(PlayerState.STANDING).changeActive(true));
	}

	private void assertPassReroll(BogrukEngineFixture fixture, StepId step) throws Exception {
		GameState state = fixture.nativeState();
		assertEquals(step, state.getCurrentStep().getId());
		assertTrue(state.getGame().getDialogParameter() instanceof DialogReRollPropertiesParameter);
		DialogReRollPropertiesParameter dialog = (DialogReRollPropertiesParameter) state.getGame().getDialogParameter();
		assertEquals(ReRolledActions.PASS, dialog.getReRolledAction());
	}

	private CompactSessionFixture restore(BogrukEngineFixture fixture) {
		CompactSessionFixture restored = fixture.session.restart();
		assertSameCoachViews(fixture.session, restored);
		return restored;
	}

	private void compareAction(CompactSessionFixture live, CompactSessionFixture restored, String role, Predicate<JsonObject> choice) {
		JsonObject request = actionRequest(view(live, role), choice);
		apply(live, role, request);
		apply(restored, role, request);
		assertSameCoachViews(live, restored);
		JsonObject expected = checkpoint(live);
		JsonObject actual = checkpoint(restored);
		assertEquals(expected.get("dice"), actual.get("dice"), "Recovery must consume the same dice");
		assertEquals(reports(live), reports(restored), "Recovery must reveal the same outcomes");
	}

	private List<JsonValue> reports(CompactSessionFixture fixture) {
		var page = fixture.transcriptPage(fixture.revision(), 1);
		return page.get("records").asArray().get(0).asObject().get("native").asArray()
			.values().stream().map(command -> command.asObject().get("reportList"))
			.filter(report -> report != null && !report.isNull()).toList();
	}

	private void assertSameCoachViews(CompactSessionFixture live, CompactSessionFixture restored) {
		for (String role : List.of("home", "away")) {
			assertEquals(view(live, role), view(restored, role), role + " coach's view and choices must match");
		}
	}

	private JsonObject checkpoint(CompactSessionFixture session) {
		return JsonObject.readFrom(session.snapshot());
	}

	private JsonObject view(CompactSessionFixture session, String role) {
		return session.reply("load", "ACCEPTED", false, role).get("state").asObject();
	}

	private JsonObject actionRequest(JsonObject view, Predicate<JsonObject> choice) {
		String actionId = view.get("actions").asArray().values().stream().map(JsonValue::asObject)
			.filter(choice).findFirst().orElseThrow(() -> new AssertionError("Choice missing from " + view.get("actions")))
			.getString("id", null);
		int revision = view.getInt("revision", -1);
		return new JsonObject().add("version", 1).add("type", "setup").add("operation", "action")
			.add("requestId", "pass-" + revision).add("matchId", view.get("matchId"))
			.add("expectedRevision", revision).add("actionId", actionId);
	}

	private void apply(CompactSessionFixture session, String role, JsonObject request) {
		JsonObject response = session.apply(role, request);
		assertEquals("ACCEPTED", response.getString("code", null), request::toString);
	}

	private Predicate<JsonObject> hasKind(String kind) {
		return action -> kind.equals(action.getString("kind", null));
	}

	private Predicate<JsonObject> idEndingWith(String suffix) {
		return action -> action.getString("id", "").endsWith(suffix);
	}
}
