package com.fumbbl.ffb.test;

import com.fumbbl.ffb.server.match.CompactSessionFixture;
import com.fumbbl.ffb.server.match.SetupSession;

import com.eclipsesource.json.JsonArray;
import com.eclipsesource.json.JsonObject;
import com.eclipsesource.json.JsonValue;
import com.fumbbl.ffb.FieldCoordinate;
import com.fumbbl.ffb.PlayerState;
import com.fumbbl.ffb.Weather;
import com.fumbbl.ffb.dialog.DialogKickSkillParameter;
import com.fumbbl.ffb.model.Game;
import com.fumbbl.ffb.model.Player;
import com.fumbbl.ffb.model.RosterPlayer;
import com.fumbbl.ffb.model.Team;
import com.fumbbl.ffb.model.stadium.TrapDoor;
import com.fumbbl.ffb.option.GameOptionBoolean;
import com.fumbbl.ffb.option.GameOptionId;
import com.fumbbl.ffb.option.UtilGameOption;
import com.fumbbl.ffb.server.GameState;
import com.fumbbl.ffb.server.match.MatchDocument;
import com.fumbbl.ffb.server.match.MatchService;
import com.fumbbl.ffb.util.UtilPlayer;

import java.lang.reflect.Field;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Recovery checkpoints at transitions that retain native step-local state. */
class RecoveryScenariosTest {
	@Test void prematchCheckpointRestoresInAnotherJvm() throws Exception { restore(recoverable()); }

	@Test
	void nativeCheckpointKeepsTheHistoricalBombardierField() throws Exception {
		CompactSessionFixture session = recoverable();
		String bomber = engine(session).getGame().getTeamHome().getPlayers()[0].getId();
		engine(session).getPassState().setOriginalBombardier(bomber);
		JsonObject artifact = JsonObject.readFrom(session.snapshot());
		JsonObject pass = artifact.get("native").asObject().get("passState").asObject();
		assertEquals(bomber, pass.getString("originalBomber", null));
		CompactSessionFixture restored = session.restore(artifact.toString());
		assertEquals(bomber, engine(restored).getPassState().getOriginalBombardier());
		assertEquals(pass, JsonObject.readFrom(restored.snapshot()).get("native").asObject().get("passState"));
	}
	@Test void postDeviationKickPreservesBothLandingSquaresAndResumesTheSkillDecision() throws Exception {
        CompactSessionFixture session = recoverable();
        Game game = engine(session).getGame();
        ready(session);
        assertTrue(UtilGameOption.isOptionEnabled(game, GameOptionId.ASK_FOR_KICK_AFTER_ROLL));
        for (Team team : new Team[] {game.getTeamHome(), game.getTeamAway()}) {
            for (Player<?> player : team.getPlayers()) {
                ((RosterPlayer) player).addSkill(game.getRules().getSkillFactory().forName("Kick"));
            }
        }
        engine(session).getDiceRoller().clearTestRolls();
        TestRolls.on(engine(session)).general(1, 4, 3, 3, 3, 3, 3, 3);
        JsonObject target = SetupSessionFixtureState.actingView(session).get("actions").asArray().get(82).asObject();
        submit(session, target, unique("kick-preview"));
        JsonObject projected = view(session, "home");
        assertTrue(hasAction(session, "kickSkill"), projected.toString());
        DialogKickSkillParameter choice = (DialogKickSkillParameter) game.getDialogParameter();
        JsonObject preview = projected.get("kickPreview").asObject();
        assertEquals(choice.getBallCoordinate().getX(), preview.get("deviation").asObject().getInt("x", -100));
        assertEquals(choice.getBallCoordinateWithKick().getX(), preview.get("withKick").asObject().getInt("x", -100));
        assertEquals(choice.getBallCoordinate().getY(), preview.get("deviation").asObject().getInt("y", -100));
        assertEquals(choice.getBallCoordinateWithKick().getY(), preview.get("withKick").asObject().getInt("y", -100));
        assertEquals(preview, view(session, "away").get("kickPreview"));
        assertEquals(preview, session.spectatorView().get("kickPreview"));
        CompactSessionFixture restored = session.restart();
        assertViewsEqual(session, restored);
        assertEquals(preview, view(restored, "home").get("kickPreview"));
        setRolls(session, 3, 3, 3, 3);
        setRolls(restored, 3, 3, 3, 3);
        resumeBoth(session, restored, action(session, "kickSkill"), unique("decide-kick"));
        assertEquals(null, view(session, "home").get("kickPreview"));
    }
	private int requestNumber;
	@Test
	void quickSnapCountsAcceptedPlayersAndRestoresLimitsAndEarlyFinish() throws Exception {
		CompactSessionFixture session = ready(recoverable());
		engine(session).getDiceRoller().clearTestRolls();
		TestRolls.on(engine(session)).general(1, 1, 4, 5, 1, 6, 6, 6, 6, 6, 6, 6);
		submit(session, SetupSessionFixtureState.actingView(session).get("actions").asArray().get(82).asObject(), unique("quick-kick"));
		JsonObject initial = SetupSessionFixtureState.actingView(session);
		assertEquals("QUICK_SNAP", initial.getString("turnMode", null));
		assertEquals(4, initial.get("kickoff").asObject().getInt("allowed", -1));
		assertEquals(0, initial.get("kickoff").asObject().getInt("completed", -1));
        assertEquals("selection", initial.get("kickoff").asObject().getString("stage", null));
        assertTrue(!hasAction(session, "kickoffMove"), "Movement waits for group confirmation");
        JsonArray chosen = new JsonArray();
        for (JsonValue offered : initial.get("actions").asArray()) {
            JsonObject option = offered.asObject();
            if (option.getString("id", "").contains(":event-pick:") && chosen.size() < 4)
                chosen.add(option.get("target").asObject().get("playerId"));
        }
        JsonObject confirm = ending(session, ":event-confirm");
        CompactSessionFixture beforeSelection = session.restart();
        assertViewsEqual(session, beforeSelection);
        resumeBoth(session, beforeSelection, confirm.getString("actor", null),
            request(initial, "action", unique("quick-select")).add("actionId", confirm.get("id")).add("playerIds", chosen));
        initial = SetupSessionFixtureState.actingView(session);
        assertEquals("movement", initial.get("kickoff").asObject().getString("stage", null));
		JsonObject move = action(session, "kickoffMove");
		String role = move.getString("actor", null), movedPlayer = move.getString("sourcePlayerId", null);
		assertTrue(movedPlayer != null);
		Game game = engine(session).getGame();
		FieldCoordinate from = game.getFieldModel().getPlayerCoordinate(game.getPlayerById(movedPlayer));
		JsonObject target = move.get("target").asObject();
		assertEquals(1, Math.max(Math.abs(from.getX() - target.getInt("x", -1)), Math.abs(from.getY() - target.getInt("y", -1))));
		JsonObject command = request(initial, "action", unique("quick-move")).add("actionId", move.get("id"));
		assertEquals("WRONG_ACTOR", assertThrows(MatchService.Failure.class,
			() -> session.apply("home".equals(role) ? "away" : "home", command)).code);
		assertEquals("ACCEPTED", session.apply(role, command).getString("code", null));
		JsonObject after = view(session, role);
		assertEquals(1, after.get("kickoff").asObject().getInt("completed", -1));
		for (JsonValue offered : after.get("actions").asArray())
			assertTrue(!JsonValue.valueOf(movedPlayer).equals(offered.asObject().get("sourcePlayerId")), "A moved player cannot move again");
		assertEquals(after.get("kickoff"), session.spectatorView().get("kickoff"));
		assertEquals(after.get("kickoff"), view(session, "home".equals(role) ? "away" : "home").get("kickoff"));
		CompactSessionFixture restored = session.restart();
		assertEquals(initial, view(restored, initial.getString("callerRole", null)));
		var checkpoint = JsonObject.readFrom(session.snapshot());
		checkpoint.get("recordedView").asObject().remove("kickoff");
		var upgraded = session.restore(checkpoint.toString());
		assertEquals(initial, view(upgraded, initial.getString("callerRole", null)),
			"Native kickoff choices remain recoverable without a recorded kickoff section");
		assertTrue(!restored.apply(role, command).getBoolean("duplicate", false));
		assertTrue(restored.apply(role, command).getBoolean("duplicate", false));
		assertEquals(1, view(restored, role).get("kickoff").asObject().getInt("completed", -1));
		JsonObject stale = request(initial, "action", unique("stale-quick")).set("expectedRevision", initial.getInt("revision", -1) - 1).add("actionId", move.get("id"));
		assertEquals("STALE_REVISION", assertThrows(MatchService.Failure.class, () -> restored.apply(role, stale)).code);
		assertEquals(1, view(restored, role).get("kickoff").asObject().getInt("completed", -1));
		// An early finish remains offered; the same checkpoint can instead use its complete native allowance.
		submit(restored, action(restored, "kickoffChoice"), unique("finish-quick"));
		assertTrue(!"QUICK_SNAP".equals(view(restored, role).getString("turnMode", null)));
		for (int completed = 1; completed < 4; completed++) {
			submit(session, action(session, "kickoffMove"), unique("limit-move"));
			if (completed < 3) assertEquals(completed + 1, view(session, role).get("kickoff").asObject().getInt("completed", -1));
		}
		assertTrue(!hasAction(session, "kickoffMove"));
		submit(session, action(session, "kickoffChoice"), unique("finish-all"));
		assertTrue(!"QUICK_SNAP".equals(view(session, role).getString("turnMode", null)));
	}
	@Test
	void highKickAndTouchbackResumeWithTheSameReceivingPlayerTargets() throws Exception {
		CompactSessionFixture highKick = ready(recoverable());
		engine(highKick).getDiceRoller().clearTestRolls();
		TestRolls.on(engine(highKick)).general(1, 1, 2, 3, 6, 6, 6);
		submit(highKick, SetupSessionFixtureState.actingView(highKick).get("actions").asArray().get(82).asObject(), unique("high-kick"));
		JsonObject highView = view(highKick, "home");
		assertEquals("HIGH_KICK", highView.getString("turnMode", null));
		assertEquals(1, highView.get("kickoff").asObject().getInt("allowed", -1));
		JsonObject redeploy = action(highKick, "kickoffMove");
		assertEquals(highView.get("ball"), redeploy.get("target"));
		String playerId = redeploy.get("sourcePlayerId").asString();
		CompactSessionFixture highKickRestored = highKick.restart();
		assertViewsEqual(highKick, highKickRestored);
		submit(highKick, redeploy, unique("redeploy"));
		assertEquals(highView.get("revision"), view(highKick, "home").get("revision"), "The provisional placement is staged");
		CompactSessionFixture stagedRestart = highKick.restart();
		assertViewsEqual(highKickRestored, stagedRestart);
		resumeBoth(stagedRestart, highKickRestored, redeploy, unique("repeat-high-placement"));
		assertViewsEqual(highKick, highKickRestored);
		setRolls(highKick, 6, 6, 6);
		setRolls(highKickRestored, 6, 6, 6);
		JsonObject finish = action(highKick, "kickoffChoice");
		String highRole = finish.getString("actor", null);
		JsonObject finishRequest = request(view(highKick, highRole), "action", unique("finish-high")).add("actionId", finish.get("id"));
		resumeBoth(highKick, highKickRestored, highRole, finishRequest);
		int confirmed = view(highKickRestored, highRole).getInt("revision", -1);
		assertEquals(highView.getInt("revision", -1) + 1, confirmed);
		JsonObject catchRoll = onlyNativeReport(highKickRestored, confirmed, "catchRoll");
		assertEquals(playerId, catchRoll.getString("playerId", null));
		assertEquals(6, catchRoll.getInt("roll", -1));
		assertTrue(catchRoll.getBoolean("successful", false));
		assertTrue(highKickRestored.apply(highRole, finishRequest).getBoolean("duplicate", false));
		assertEquals(confirmed, view(highKickRestored, highRole).getInt("revision", -1));
		FieldCoordinate moved = engine(highKick).getGame().getFieldModel().getPlayerCoordinate(engine(highKick).getGame().getPlayerById(playerId));
		assertEquals(redeploy.get("target").asObject().getInt("x", -1), moved.getX());
		assertEquals(redeploy.get("target").asObject().getInt("y", -1), moved.getY());
		CompactSessionFixture touchback = ready(recoverable());
		engine(touchback).getDiceRoller().clearTestRolls();
		TestRolls.on(engine(touchback)).general(1, 6, 1, 1, 6, 6, 6);
		submit(touchback, SetupSessionFixtureState.actingView(touchback).get("actions").asArray().get(0).asObject(), unique("out-kick"));
		assertEquals("TOUCHBACK", view(touchback, "home").getString("turnMode", null));
		JsonObject recipient = action(touchback, "touchback");
		String receiver = recipient.getString("actor", null);
		assertEquals(engine(touchback).getGame().isHomePlaying() ? "away" : "home", receiver);
		assertPublicParity(touchback, receiver, "touchback");
		String recipientId = recipient.get("target").asObject().get("playerId").asString();
		CompactSessionFixture touchbackRestored = touchback.restart();
		assertViewsEqual(touchback, touchbackRestored);
		setRolls(touchback, 6, 6, 6);
		setRolls(touchbackRestored, 6, 6, 6);
		resumeBoth(touchback, touchbackRestored, recipient, unique("assign-touchback"));
		Game game = engine(touchback).getGame();
		assertEquals(game.getFieldModel().getPlayerCoordinate(game.getPlayerById(recipientId)), game.getFieldModel().getBallCoordinate());
	}

	// ADR 0015 Stage 4 should offer a durable move with one committed trap-door roll.
	// https://github.com/the-grognard-codes/moles-under-the-pitch/issues/792
	@Test
	void quickSnapTrapDoorDestinationIsFilteredAndTheStaleOfferCannotChangeTheCheckpoint() throws Exception {
		CompactSessionFixture session = ready(recoverable());
		setRolls(session, 1, 1, 4, 5, 1, 6, 6, 6);
		submit(session, SetupSessionFixtureState.actingView(session).get("actions").asArray().get(82).asObject(), unique("trap-kick"));
		JsonObject initial = SetupSessionFixtureState.actingView(session);
		assertEquals("QUICK_SNAP", initial.getString("turnMode", null));
		JsonObject selection = ending(session, ":event-confirm");
		JsonArray selected = new JsonArray();
		for (JsonValue offered : initial.get("actions").asArray()) {
			JsonObject option = offered.asObject();
			if (option.getString("id", "").contains(":event-pick:")) {
				selected.add(option.get("target").asObject().get("playerId"));
				break;
			}
		}
		assertEquals(1, selected.size(), "Quick Snap offers an eligible receiving player");
		assertEquals("ACCEPTED", session.apply(selection.getString("actor", null),
			request(initial, "action", unique("trap-select")).add("actionId", selection.get("id"))
				.add("playerIds", selected)).getString("code", null));

		JsonObject moving = action(session, "kickoffMove");
		String role = moving.getString("actor", null);
		JsonObject target = moving.get("target").asObject();
		engine(session).getGame().getFieldModel().add(new TrapDoor(
			new FieldCoordinate(target.getInt("x", -1), target.getInt("y", -1))));
		CompactSessionFixture restored = session.restart();
		assertViewsEqual(session, restored);
		JsonObject command = request(view(session, role), "action", unique("trap-move")).add("actionId", moving.get("id"));
		for (CompactSessionFixture candidate : new CompactSessionFixture[] {session, restored}) {
			for (JsonValue offer : view(candidate, role).get("actions").asArray()) {
				assertTrue(!moving.get("id").equals(offer.asObject().get("id")), "A trap door is excluded from the staged offers");
			}
			String checkpoint = candidate.snapshot();
			assertEquals("INVALID_OPTION", assertThrows(MatchService.Failure.class, () -> candidate.apply(role, command)).code);
			assertEquals(checkpoint, candidate.snapshot(), "Rejecting the stale offer leaves the checkpoint intact");
		}
	}

	private JsonObject onlyNativeReport(CompactSessionFixture session, int revision, String reportId) {
		JsonArray records = session.transcriptPage(revision, 1).get("records").asArray();
		assertEquals(1, records.size());
		JsonArray matches = new JsonArray();
		for (var outcome : records.get(0).asObject().get("native").asArray()) {
			if (!(outcome.asObject().get("reportList") instanceof JsonObject reports)) continue;
			for (var entry : reports.get("reports").asArray()) {
				if (reportId.equals(entry.asObject().getString("reportId", ""))) matches.add(entry);
			}
		}
		assertEquals(1, matches.size(), "The public record includes one " + reportId + " report");
		return matches.get(0).asObject();
	}

	@Test
	void placementCheckpointRestoresBaseAndAllowsRetry() throws Exception {
		CompactSessionFixture session = recoverable(); choosePrematch(session);
		JsonObject snapshot = view(session, "home"); String role = snapshot.getString("actor", null);
		JsonObject player = firstPlayer(snapshot, role);
		JsonObject request = request(snapshot, "place", "placement").add("playerId", player.get("id"))
			.add("to", new JsonObject().add("x", "home".equals(role) ? 10 : 15).add("y", 4));
		assertEquals("ACCEPTED", session.apply(role, request).getString("code", null));
		CompactSessionFixture restored = session.restart();
		assertEquals(snapshot, view(restored, "home"));
		assertTrue(!restored.apply(role, request).getBoolean("duplicate", false));
		assertEquals(view(session, role), view(restored, role));
	}

	@Test
	void defendingTeamBlockDecisionCheckpointRestoresNativeState() throws Exception {
		CompactSessionFixture session = ready(recoverable()); advanceKickoff(session);
		String[] players = forceUphillBlock(session);
		submit(session, actionFor(session, "selectBlock", players[0]), "select-block");
		submit(session, actionFor(session, "block", players[1]), "block");
		JsonObject die = action(session, "blockDie");
		JsonObject request = request(view(session, "home"), "action", "defending-die").add("actionId", die.get("id"));
		Game game = engine(session).getGame();
		String active = game.getTeamHome().hasPlayer(game.getActingPlayer().getPlayer()) ? "home" : "away";
		assertTrue(!active.equals(die.getString("actor", null)), "An uphill block leaves die selection to the defending team: " + game.getDialogParameter().toJsonValue());
		CompactSessionFixture restored = restore(session);
		assertEquals(session.apply(die.getString("actor", null), request), restored.apply(die.getString("actor", null), request));
		String after = restored.snapshot();
		assertTrue(restored.apply(die.getString("actor", null), request).getBoolean("duplicate", false));
		assertEquals(after, restored.snapshot());
	}

	@Test
	void blockProCheckAndRerollDieSelectionResumeIndependently() throws Exception {
		CompactSessionFixture session = ready(recoverable());
		advanceKickoff(session);
		Game game = engine(session).getGame();
		Player<?> attacker = game.getActingTeam().getPlayers()[1];
		Player<?> defender = game.getOtherTeam(game.getActingTeam()).getPlayers()[0];
		clearPitch(game);
		placeBallCarrier(game, attacker);
		game.getFieldModel().setPlayerCoordinate(defender, new FieldCoordinate(8, 7));
		attacker.setStrength(4);
		defender.setStrength(3);
		((RosterPlayer) attacker).addSkill(game.getRules().getSkillFactory().forName("Pro"));
		game.getTurnData().setReRolls(1);
		setRolls(session);
		TestRolls.on(engine(session)).block("bothdown", "skull");
		submit(session, actionFor(session, "selectBlock", attacker.getId()), unique("declare-block"));
		submit(session, actionFor(session, "block", defender.getId()), unique("block"));
		setRolls(session, 1);
		submit(session, ending(session, ":block-reroll:pro"), unique("fail-pro"));

		JsonObject retry = ending(session, ":block-pro-test:team");
		String role = retry.getString("actor", null);
		assertPublicParity(session, role, "reroll");
		CompactSessionFixture beforeRetry = session.restart();
		assertViewsEqual(session, beforeRetry);
		setRolls(session, 2, 6);
		setRolls(beforeRetry, 2, 6);
		resumeBoth(session, beforeRetry, retry, unique("retry-pro"));
		assertPublicParity(session, role, "rerollDie");
		CompactSessionFixture beforeDie = session.restart();
		assertViewsEqual(session, beforeDie);
		TestRolls.on(engine(session)).block("pushback");
		TestRolls.on(engine(beforeDie)).block("pushback");
		resumeBoth(session, beforeDie, ending(session, ":block-reroll-die:1"), unique("replace-skull"));
		int revision = view(beforeDie, role).getInt("revision", -1);
		assertEquals(new JsonArray().add(3), onlyNativeReport(beforeDie, revision, "blockReRoll").get("blockRoll"));
		assertEquals(0, view(beforeDie, role).getInt(role + "Rerolls", -1));
	}

	@Test
	void interceptionCheckpointKeepsTheDefendingOfferAndResumesEitherDecision() throws Exception {
		CompactSessionFixture session = ready(recoverable());
		advanceKickoff(session);
		Game game = engine(session).getGame();
		Team passingTeam = game.getActingTeam();
		Team defendingTeam = game.getOtherTeam(passingTeam);
		for (Team team : new Team[] {passingTeam, defendingTeam}) {
			for (Player<?> player : team.getPlayers()) game.getFieldModel().setPlayerCoordinate(player, null);
		}
		Player<?> passer = passingTeam.getPlayers()[0];
		Player<?> receiver = passingTeam.getPlayers()[1];
		Player<?> interceptor = defendingTeam.getPlayers()[0];
		FieldCoordinate start = new FieldCoordinate(7, 7);
		game.getFieldModel().setPlayerCoordinate(passer, start);
		game.getFieldModel().setPlayerCoordinate(receiver, new FieldCoordinate(11, 7));
		game.getFieldModel().setPlayerCoordinate(interceptor, new FieldCoordinate(9, 7));
		game.getFieldModel().setBallCoordinate(start);
		game.getFieldModel().setBallInPlay(true);
		game.getFieldModel().setBallMoving(false);
		setRolls(session, 6, 6, 6);
		submit(session, actionFor(session, "declarePass", passer.getId()), unique("declare-pass"));
		submit(session, ending(session, ":pass-11-7"), unique("throw-pass"));
		JsonObject attempt = ending(session, ":intercept:" + interceptor.getId());
		String defenderRole = game.getTeamHome() == defendingTeam ? "home" : "away";
		assertEquals(defenderRole, attempt.getString("actor", null));
		assertPublicParity(session, defenderRole, "interception");

		CompactSessionFixture declining = session.restart();
		for (boolean takeInterception : new boolean[] {true, false}) {
			CompactSessionFixture uninterrupted = takeInterception ? session : declining;
			CompactSessionFixture restored = uninterrupted.restart();
			assertViewsEqual(uninterrupted, restored);
			JsonObject choice = takeInterception ? attempt : ending(restored, ":intercept:none");
			setRolls(uninterrupted, 6, 6, 6);
			setRolls(restored, 6, 6, 6);
			resumeBoth(uninterrupted, restored, choice, unique("defending-interception"));
			Game resumed = engine(restored).getGame();
			assertTrue(UtilPlayer.hasBall(resumed, resumed.getPlayerById(takeInterception ? interceptor.getId() : receiver.getId())));
		}
	}

	@Test
	void passRerollCheckpointSpendsOneRerollAndCompletesThePass() throws Exception {
		CompactSessionFixture session = ready(recoverable());
		advanceKickoff(session);
		Game game = engine(session).getGame();
		Player<?> passer = game.getActingTeam().getPlayers()[1];
		Player<?> receiver = game.getActingTeam().getPlayers()[2];
		clearPitch(game);
		placeBallCarrier(game, passer);
		game.getFieldModel().setPlayerCoordinate(receiver, new FieldCoordinate(9, 7));
		game.getTurnData().setReRolls(1);
		setRolls(session, 1);
		submit(session, actionFor(session, "declarePass", passer.getId()), unique("declare-pass"));
		submit(session, ending(session, ":pass-9-7"), unique("failed-pass"));
		JsonObject reroll = ending(session, ":reroll:team");
		String role = reroll.getString("actor", null);
		assertPublicParity(session, role, "reroll");
		CompactSessionFixture restored = session.restart();
		assertViewsEqual(session, restored);
		// The captain fails to save the reroll, then the passer and receiver succeed.
		setRolls(session, 2, 6, 6);
		setRolls(restored, 2, 6, 6);
		int revision = view(restored, role).getInt("revision", -1) + 1;
		resumeBoth(session, restored, reroll, unique("reroll-pass"));
		Game resumed = engine(restored).getGame();
		assertTrue(UtilPlayer.hasBall(resumed, resumed.getPlayerById(receiver.getId())));
		assertEquals(0, view(restored, role).getInt(role + "Rerolls", -1));
		assertEquals(6, onlyNativeReport(restored, revision, "passRoll").getInt("roll", -1));
	}

	@Test
	void refereeArgumentCheckpointRecordsOneSuccessfulAppeal() throws Exception {
		CompactSessionFixture session = ready(recoverable());
		advanceKickoff(session);
		Game game = engine(session).getGame();
		Player<?> fouler = game.getActingTeam().getPlayers()[1];
		Player<?> opponent = game.getOtherTeam(game.getActingTeam()).getPlayers()[0];
		clearPitch(game);
		placeBallCarrier(game, fouler);
		game.getOptions().addOption(new GameOptionBoolean(GameOptionId.ARGUE_THE_CALL).setValue(true));
		game.getFieldModel().setPlayerCoordinate(opponent, new FieldCoordinate(8, 7));
		game.getFieldModel().setPlayerState(opponent, new PlayerState(PlayerState.PRONE));
		setRolls(session);
		TestRolls.on(engine(session)).armor(1, 1);
		submit(session, actionFor(session, "declareFoul", fouler.getId()), unique("declare-foul"));
		submit(session, action(session, "foul"), unique("doubles-foul"));
		JsonObject argue = ending(session, ":argue:" + fouler.getId());
		String role = argue.getString("actor", null);
		assertPublicParity(session, role, "argueTheCall");
		CompactSessionFixture restored = session.restart();
		assertViewsEqual(session, restored);
		setRolls(session, 6, 1);
		setRolls(restored, 6, 1);
		int revision = view(restored, role).getInt("revision", -1) + 1;
		resumeBoth(session, restored, argue, unique("argue-call"));
		JsonObject report = onlyNativeReport(restored, revision, "argueTheCall");
		assertEquals(fouler.getId(), report.getString("playerId", null));
		assertEquals(6, report.getInt("roll", -1));
		assertTrue(report.getBoolean("successful", false));
	}

	@Test
	void apothecaryCheckpointsKeepTheResourceAndDistinctInjuryChoices() throws Exception {
		CompactSessionFixture session = ready(recoverable());
		advanceKickoff(session);
		Game game = engine(session).getGame();
		Team defending = game.getOtherTeam(game.getActingTeam());
		Player<?> attacker = game.getActingTeam().getPlayers()[1];
		Player<?> defender = defending.getPlayers()[0];
		clearPitch(game);
		placeBallCarrier(game, attacker);
		game.getFieldModel().setPlayerCoordinate(defender, new FieldCoordinate(8, 7));
		(game.getTeamHome() == defending ? game.getTurnDataHome() : game.getTurnDataAway()).setApothecaries(1);
		setRolls(session);
		TestRolls.on(engine(session)).block("pow");
		submit(session, actionFor(session, "selectBlock", attacker.getId()), unique("declare-block"));
		submit(session, actionFor(session, "block", defender.getId()), unique("block"));
		// The block declaration can draw dice of its own. Prime the injury after it has offered the block die.
		setRolls(session, 6, 6, 6, 6, 16, 6);
		submit(session, action(session, "blockDie"), unique("select-pow"));
		for (int choices = 0; choices < 8 && !hasAction(session, "apothecary"); choices++) {
			JsonObject next = SetupSessionFixtureState.actingView(session).get("actions").asArray().get(0).asObject();
			assertTrue(java.util.Set.of("push", "followUp", "skill").contains(next.getString("kind", "")), next::toString);
			submit(session, next, unique("resolve-block"));
		}
		JsonObject use = ending(session, ":apothecary:TEAM");
		String role = use.getString("actor", null);
		JsonObject originalInjury = ending(session, ":apothecary:no");
		assertEquals("Accept Dead", originalInjury.getString("label", null));
		assertEquals(game.getTeamHome() == defending ? "home" : "away", role);
		assertPublicParity(session, role, "apothecary");
		CompactSessionFixture beforeTreatment = session.restart();
		assertViewsEqual(session, beforeTreatment);
		setRolls(session, 10, 2);
		setRolls(beforeTreatment, 10, 2);
		int treatmentRevision = view(session, role).getInt("revision", -1) + 1;
		resumeBoth(session, beforeTreatment, use, unique("use-apothecary"));
		JsonObject treatment = onlyNativeReport(beforeTreatment, treatmentRevision, "apothecaryRoll");
		assertEquals(new JsonArray().add(10).add(2), treatment.get("casualtyRoll"), treatment::toString);
		JsonObject keep = ending(session, ":injury:old");
		JsonObject replace = ending(session, ":injury:new");
		assertTrue(!keep.get("label").equals(replace.get("label")), "The two casualty outcomes are distinguishable");
		CompactSessionFixture beforeInjuryChoice = session.restart();
		assertViewsEqual(session, beforeInjuryChoice);
		resumeBoth(session, beforeInjuryChoice, replace, unique("choose-injury"));
		Game resumed = engine(beforeInjuryChoice).getGame();
		assertEquals(PlayerState.SERIOUS_INJURY, resumed.getFieldModel().getPlayerState(resumed.getPlayerById(defender.getId())).getBase());
		assertEquals(0, view(beforeInjuryChoice, role).get(role + "Resources").asObject().getInt("apothecaries", -1));
	}

	private void clearPitch(Game game) {
		for (Team team : new Team[] {game.getTeamHome(), game.getTeamAway()}) {
			for (Player<?> player : team.getPlayers()) game.getFieldModel().setPlayerCoordinate(player, null);
		}
	}

	private void placeBallCarrier(Game game, Player<?> player) {
		FieldCoordinate square = new FieldCoordinate(7, 7);
		game.getFieldModel().setPlayerCoordinate(player, square);
		game.getFieldModel().setBallCoordinate(square);
		game.getFieldModel().setBallInPlay(true);
		game.getFieldModel().setBallMoving(false);
	}

	@Test
	void touchdownDriveAndTerminalCompletedMatchRestoreExactly() throws Exception {
		CompactSessionFixture session = ready(recoverable()); advanceKickoff(session);
		Game game = engine(session).getGame(); Player<?> scorer = game.getActingTeam().getPlayers()[0];
		boolean home = game.isHomePlaying(); FieldCoordinate at = new FieldCoordinate(home ? 24 : 1, 7);
		game.getFieldModel().setPlayerCoordinate(scorer, at); game.getFieldModel().setBallCoordinate(at);
		game.getFieldModel().setBallInPlay(true); game.getFieldModel().setBallMoving(false);
		game.getFieldModel().setWeather(Weather.SWELTERING_HEAT);
		JsonObject select = null;
		for (JsonValue item : SetupSessionFixtureState.actingView(session).get("actions").asArray()) {
			JsonObject candidate = item.asObject();
			if ("select".equals(candidate.getString("kind", null)) && candidate.getString("id", "").endsWith(scorer.getId())) select = candidate;
		}
		assertTrue(select != null); submit(session, select, "score-select");
		JsonObject score = ending(session, ":move-" + (home ? 25 : 0) + "-7");
		JsonObject touchdown = request(view(session, "home"), "action", "touchdown").add("actionId", score.get("id"));
		assertEquals("ACCEPTED", session.apply(score.getString("actor", null), touchdown).getString("code", null));
		assertEquals("SETUP", view(session, "home").getString("phase", null));
		boolean exhausted = false;
		for (JsonValue value : view(session, "home").get("players").asArray())
			if ("Exhausted".equals(value.asObject().getString("status", null))) exhausted = true;
		assertTrue(exhausted, "The recovered drive must exercise unavailable setup players");
		assertRestoresAndRetries(session, score.getString("actor", null), touchdown);
		CompactSessionFixture terminal = playToFullTime(session);
		assertPublicParity(terminal, view(terminal, "home").getString("actor", null), "none");
		CompactSessionFixture restored = restore(terminal);
		assertEquals(terminal.snapshot(), restored.snapshot());
	}

	private void assertPublicParity(CompactSessionFixture session, String actor, String kind) {
		String checkpoint = session.snapshot();
		JsonObject deciding = view(session, actor);
		JsonObject waiting = view(session, "home".equals(actor) ? "away" : "home");
		JsonObject spectator = session.spectatorView();
		JsonObject replay = session.transcriptPage(deciding.getInt("revision", -1), 1)
			.get("records").asArray().get(0).asObject().get("state").asObject();
		assertEquals(checkpoint, session.snapshot(), "Reading offers and projections leaves the native continuation intact");
		assertEquals(kind, deciding.getString("decisionKind", null));
		assertEquals(actor, deciding.getString("actor", null));
		assertEquals("none".equals(kind), deciding.get("actions").asArray().isEmpty());
		for (JsonObject observer : java.util.List.of(waiting, spectator, replay)) {
			for (String field : java.util.List.of("actor", "decisionKind", "phase", "ball", "homeScore", "awayScore"))
				assertEquals(deciding.get(field), observer.get(field), field);
			for (String field : java.util.List.of("carrierPlayerId", "inPlay", "moving"))
				assertEquals(deciding.get("ballState").asObject().get(field), observer.get("ballState").asObject().get(field), field);
			JsonArray players = observer.get("players").asArray();
			JsonArray expected = deciding.get("players").asArray();
			assertEquals(expected.size(), players.size());
			for (int index = 0; index < players.size(); index++)
				for (String field : java.util.List.of("id", "x", "y", "state"))
					assertEquals(expected.get(index).asObject().get(field), players.get(index).asObject().get(field), field);
			assertTrue(observer.get("actions").asArray().isEmpty());
			assertTrue(observer.get("prompt").isNull());
		}
	}

	private CompactSessionFixture playToFullTime(CompactSessionFixture session) throws Exception {
		boolean restoredAtHalftime = false;
		JsonObject last = null; String role = null;
		for (int number = 0; number < 160 && !session.isComplete(); number++) {
			JsonObject snapshot = SetupSessionFixtureState.actingView(session);
			if ("SETUP".equals(snapshot.getString("phase", null))) {
				if (snapshot.getInt("half", 0) == 2 && !restoredAtHalftime) {
					session = restore(session); restoredAtHalftime = true;
				}
				arrange(session); continue;
			}
			JsonObject selected;
			if ("READY_FOR_KICKOFF".equals(snapshot.getString("phase", null))) {
				engine(session).getDiceRoller().clearTestRolls();
				TestRolls.on(engine(session)).general(1, 1, 3, 3, 3, 3, 3, 3);
				selected = snapshot.get("actions").asArray().get(82).asObject();
			} else if (hasAction(session, "endTurn")) selected = action(session, "endTurn");
			else selected = snapshot.get("actions").asArray().get(0).asObject();
			last = request(snapshot, "action", "full-" + number).add("actionId", selected.get("id"));
			role = selected.getString("actor", null);
			assertEquals("ACCEPTED", session.apply(role, last).getString("code", null));
		}
		assertTrue(session.isComplete()); assertTrue(restoredAtHalftime);
		String artifact = session.snapshot();
		assertTrue(session.apply(role, last).getBoolean("duplicate", false)); assertEquals(artifact, session.snapshot());
		return session;
	}

	private CompactSessionFixture ready(CompactSessionFixture session) { choosePrematch(session); arrange(session); arrange(session); return session; }
	private void choosePrematch(CompactSessionFixture session) {
		for (int i = 0; i < 2; i++) {
			JsonObject state = SetupSessionFixtureState.actingView(session), prompt = state.get("prompt").asObject();
			JsonObject command = request(state, "choice", "prematch-" + i).add("promptId", prompt.get("id")).add("optionId", prompt.get("options").asArray().get(0));
			assertEquals("ACCEPTED", session.apply(prompt.getString("actor", null), command).getString("code", null));
		}
	}
	private void arrange(CompactSessionFixture session) {
		JsonObject snapshot = view(session, "home"); String role = snapshot.getString("actor", null); int index = 0;
		for (JsonValue value : snapshot.get("players").asArray()) {
			JsonObject player = value.asObject(); if (!role.equals(player.getString("role", null))) continue;
			// Native setup retains exhausted/injured players on the roster but cannot place them.
			Player<?> nativePlayer = engine(session).getGame().getPlayerById(player.getString("id", null));
			if (!engine(session).getGame().getFieldModel().getPlayerState(nativePlayer).canBeMovedDuringSetup()) continue;
			int x = index < 3 ? 12 : 10; if ("away".equals(role)) x = 25 - x;
			JsonObject command = request(view(session, "home"), "place", unique("setup-" + role + "-" + index)).add("playerId", player.get("id"))
				.add("to", new JsonObject().add("x", x).add("y", index < 3 ? 6 + index : index + 1));
			assertEquals("ACCEPTED", session.apply(role, command).getString("code", null)); index++;
		}
		assertEquals("ACCEPTED", session.apply(role, request(view(session, "home"), "confirm", unique("confirm-" + role))).getString("code", null));
	}
	private void advanceKickoff(CompactSessionFixture session) {
		TestRolls.on(engine(session)).general(1, 1, 3, 3, 3, 3, 3, 3);
		submit(session, SetupSessionFixtureState.actingView(session).get("actions").asArray().get(82).asObject(), "kickoff");
		for (int i = 0; i < 20 && !"REGULAR".equals(view(session, "home").getString("turnMode", null)); i++)
			submit(session, SetupSessionFixtureState.actingView(session).get("actions").asArray().get(0).asObject(), "kickoff-next-" + i);
		assertEquals("REGULAR", view(session, "home").getString("turnMode", null));
	}
	private void assertRestoresAndRetries(CompactSessionFixture original, String role, JsonObject prior) throws Exception {
		CompactSessionFixture restored = restore(original); String before = restored.snapshot();
		assertTrue(restored.apply(role, prior).getBoolean("duplicate", false)); assertEquals(before, restored.snapshot());
	}

	private void assertViewsEqual(CompactSessionFixture original, CompactSessionFixture restored) {
		assertEquals(view(original, "home"), view(restored, "home"), "Home offer after recovery");
		assertEquals(view(original, "away"), view(restored, "away"), "Away offer after recovery");
		assertEquals(original.spectatorView(), restored.spectatorView(), "Public match state after recovery");
	}

	private void setRolls(CompactSessionFixture session, int... rolls) {
		GameState state = engine(session);
		state.getDiceRoller().clearTestRolls();
		TestRolls.on(state).general(rolls);
	}

	private void resumeBoth(CompactSessionFixture original, CompactSessionFixture restored, JsonObject action, String id) {
		String role = action.getString("actor", null);
		resumeBoth(original, restored, role, request(view(original, role), "action", id).add("actionId", action.get("id")));
	}

	private void resumeBoth(CompactSessionFixture original, CompactSessionFixture restored, String role, JsonObject command) {
		int before = view(original, role).getInt("revision", -1);
		long now = System.currentTimeMillis();
		JsonObject expected = original.apply(role, command, now);
		assertEquals("ACCEPTED", expected.getString("code", null));
		assertEquals(expected, restored.apply(role, command, now));
		assertViewsEqual(original, restored);
		if (view(original, role).getInt("revision", -1) > before) {
			assertEquals(continuedTranscript(original, before + 1), continuedTranscript(restored, before + 1),
				"The resumed decision records the same ordered public outcome");
		}
	}
	private JsonObject continuedTranscript(CompactSessionFixture session, int revision) {
		JsonObject transcript = session.transcriptPage(revision, 1);
		// Each execution assigns its own wall-clock timestamp when capturing the record.
		for (JsonValue record : transcript.get("records").asArray()) record.asObject().remove("at");
		return transcript;
	}
	private CompactSessionFixture restore(CompactSessionFixture original) throws Exception {
		java.nio.file.Path directory = java.nio.file.Paths.get("target", "r2-process-characterization");
		java.nio.file.Files.createDirectories(directory);
		java.nio.file.Path artifact = java.nio.file.Files.createTempFile(directory, "checkpoint-", ".json");
		java.nio.file.Files.write(artifact, new JsonObject().add("document", new com.fumbbl.ffb.server.match.MatchJson().encode(document(original)))
			.add("artifact", original.snapshot()).toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
		String javaExecutable = java.nio.file.Paths.get(System.getProperty("java.home"), "bin", "java").toString();
		Process process = new ProcessBuilder(javaExecutable, "-cp", System.getProperty("surefire.test.class.path"),
			RecoveryProcessFixture.class.getName(), artifact.toAbsolutePath().toString()).redirectErrorStream(true).start();
		assertTrue(process.waitFor(45, java.util.concurrent.TimeUnit.SECONDS), "Separate recovery JVM timed out");
		String output = new String(process.getInputStream().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
		assertEquals(0, process.exitValue(), output);
		CompactSessionFixture restored = original.restart();
		assertEquals(view(original, "home"), view(restored, "home")); assertEquals(view(original, "away"), view(restored, "away"));
		assertEquals(original.snapshot(), restored.snapshot()); return restored;
	}
	private CompactSessionFixture recoverable() throws Exception {
		MatchDocument seed = document(new SetupSessionTest().session(11));
		java.util.Map<String, MatchDocument.Request> requests = new java.util.LinkedHashMap<>();
		requests.put(seed.home.owner + "\ncreate", new MatchDocument.Request("create|" + seed.home.team.sourceTeamId + "|1|" + seed.away.owner));
		requests.put(seed.away.owner + "\njoin", new MatchDocument.Request("join|" + seed.matchId + "|1|" + seed.away.team.sourceTeamId + "|1"));
		requests.put(seed.home.owner + "\nactivate", new MatchDocument.Request("activate|" + seed.matchId + "|2"));
		MatchDocument document = new MatchDocument(seed.matchId, 3, seed.intendedOpponent, seed.lifecycle, seed.home, seed.away, requests);
		return new CompactSessionFixture(new TestServer().getServer(), document, -9, false, false);
	}
	private MatchDocument document(CompactSessionFixture session) throws Exception { Field field = SetupSession.class.getDeclaredField("document"); field.setAccessible(true); return (MatchDocument) field.get(session.engine()); }
	private GameState engine(CompactSessionFixture session) { try { Field field = SetupSession.class.getDeclaredField("state"); field.setAccessible(true); return (GameState) field.get(session.engine()); } catch (Exception failure) { throw new AssertionError(failure); } }
	private JsonObject view(CompactSessionFixture session, String role) { return session.reply("inspect", "ACCEPTED", false, role).get("state").asObject(); }
	private JsonObject firstPlayer(JsonObject state, String role) { for (JsonValue value : state.get("players").asArray()) if (role.equals(value.asObject().getString("role", null))) return value.asObject(); throw new AssertionError("No player"); }
	private String unique(String prefix) { return prefix + "-" + requestNumber++; }
	private String[] forceUphillBlock(CompactSessionFixture session) {
		Game game = engine(session).getGame(); Team attacker = game.isHomePlaying() ? game.getTeamHome() : game.getTeamAway();
		Team defender = game.isHomePlaying() ? game.getTeamAway() : game.getTeamHome();
		game.getTurnDataHome().setReRolls(0); game.getTurnDataAway().setReRolls(0);
		for (Player<?> player : attacker.getPlayers()) game.getFieldModel().setPlayerCoordinate(player, null);
		for (Player<?> player : defender.getPlayers()) game.getFieldModel().setPlayerCoordinate(player, null);
		Player<?> attackerPlayer = attacker.getPlayers()[1], target = defender.getPlayers()[0];
		// Explicit native-state fixture: an injured attacker facing a stronger defender.
		attackerPlayer.setStrength(1); target.setStrength(6);
		game.getFieldModel().setPlayerCoordinate(attackerPlayer, new FieldCoordinate(10, 7));
		game.getFieldModel().setPlayerCoordinate(target, new FieldCoordinate(11, 7));
		game.getFieldModel().setPlayerCoordinate(defender.getPlayers()[1], new FieldCoordinate(10, 6));
		game.getFieldModel().setPlayerCoordinate(defender.getPlayers()[2], new FieldCoordinate(10, 8));
		return new String[] { attackerPlayer.getId(), target.getId() };
	}
	private JsonObject request(JsonObject state, String operation, String id) { return new JsonObject().add("operation", operation).add("requestId", id).add("expectedRevision", state.get("revision")); }
	private JsonObject action(CompactSessionFixture session, String kind) { for (JsonValue value : SetupSessionFixtureState.actingView(session).get("actions").asArray()) if (kind.equals(value.asObject().getString("kind", null))) return value.asObject(); throw new AssertionError("Missing " + kind); }
	private JsonObject actionFor(CompactSessionFixture session, String kind, String player) { for (JsonValue value : SetupSessionFixtureState.actingView(session).get("actions").asArray()) { JsonObject action = value.asObject(); if (kind.equals(action.getString("kind", null)) && action.getString("id", "").endsWith(player)) return action; } throw new AssertionError("Missing " + kind + " for " + player); }
	private boolean hasAction(CompactSessionFixture session, String kind) { for (JsonValue value : SetupSessionFixtureState.actingView(session).get("actions").asArray()) if (kind.equals(value.asObject().getString("kind", null))) return true; return false; }
	private JsonObject ending(CompactSessionFixture session, String ending) { for (JsonValue value : SetupSessionFixtureState.actingView(session).get("actions").asArray()) if (value.asObject().getString("id", "").endsWith(ending)) return value.asObject(); throw new AssertionError("Missing " + ending); }
	private void submit(CompactSessionFixture session, JsonObject action, String id) { assertEquals("ACCEPTED", session.apply(action.getString("actor", null), request(view(session, "home"), "action", id).add("actionId", action.get("id"))).getString("code", null)); }
}
