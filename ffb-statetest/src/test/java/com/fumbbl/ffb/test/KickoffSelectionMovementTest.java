package com.fumbbl.ffb.test;

import com.fumbbl.ffb.FieldCoordinate;
import com.fumbbl.ffb.PlayerChoiceMode;
import com.fumbbl.ffb.TurnMode;
import com.fumbbl.ffb.Weather;
import com.fumbbl.ffb.dialog.DialogPlayerChoiceParameter;
import com.fumbbl.ffb.kickoff.bb2025.KickoffResult;
import com.fumbbl.ffb.model.Game;
import com.fumbbl.ffb.model.Player;
import com.fumbbl.ffb.model.stadium.TrapDoor;
import com.fumbbl.ffb.net.commands.ClientCommandEndTurn;
import com.fumbbl.ffb.net.commands.ClientCommandPlayerChoice;
import com.fumbbl.ffb.net.commands.ClientCommandSetupPlayer;
import com.fumbbl.ffb.server.GameState;
import com.fumbbl.ffb.server.engine.bb2025.KickoffActions;
import com.fumbbl.ffb.server.step.StepParameter;
import com.fumbbl.ffb.server.step.StepParameterKey;
import com.fumbbl.ffb.server.step.StepParameterSet;
import com.fumbbl.ffb.server.step.bb2025.kickoff.StepApplyKickoffResult;

import com.eclipsesource.json.JsonObject;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class KickoffSelectionMovementTest {
    @Test void quickSnapCounterSurvivesRestoreAndStopsMovesAtFiftyWhileEndRemains() throws Exception {
        for (boolean home : new boolean[] { true, false }) {
            GameState state = start(home, KickoffResult.QUICK_SNAP);
            Game game = state.getGame();
            StepEngine.respond(state, new ClientCommandPlayerChoice(PlayerChoiceMode.QUICK_SNAP,
                new Player<?>[] { game.getPlayerById("one"), game.getPlayerById("two") }), home);
            StepApplyKickoffResult kickoff = (StepApplyKickoffResult) state.getCurrentStep();
            JsonObject saved = kickoff.toJsonValue().add("kickoffAdjustments", 49);
            kickoff.initFrom(game.getRules(), saved);
            FieldCoordinate to = new FieldCoordinate(home ? 13 : 12, 5);
            StepEngine.respond(state, new ClientCommandSetupPlayer("one", home ? to : to.transform()), home);
            assertEquals(50, kickoff.toJsonValue().getInt("kickoffAdjustments", -1));
            assertEquals(1, kickoff.completedParticipants());
            assertEquals(TurnMode.QUICK_SNAP, game.getTurnMode());
            StepApplyKickoffResult restored = new StepApplyKickoffResult(state).initFrom(game.getRules(), kickoff.toJsonValue());
            assertTrue(restored.kickoffAdjustmentsExhausted());
            assertEquals(1, restored.completedParticipants());
            assertEquals(1, new KickoffActions(state).actions().size());
            assertEquals("end-event", new KickoffActions(state).actions().get(0).id);
            FieldCoordinate fixed = game.getFieldModel().getPlayerCoordinate(game.getPlayerById("two"));
            FieldCoordinate further = new FieldCoordinate(home ? 13 : 12, 9);
            StepEngine.respond(state, new ClientCommandSetupPlayer("two", home ? further : further.transform()), home);
            assertEquals(fixed, game.getFieldModel().getPlayerCoordinate(game.getPlayerById("two")));
            assertEquals(TurnMode.QUICK_SNAP, game.getTurnMode());
            StepEngine.respond(state, new ClientCommandEndTurn(TurnMode.QUICK_SNAP, null), home);
            assertEquals(TurnMode.KICKOFF, game.getTurnMode());
        }
    }

    @Test void highKickBudgetRejectsFurtherMovementWithoutEndingTheStage() throws Exception {
        GameState state = start(true, KickoffResult.HIGH_KICK);
        Game game = state.getGame();
        StepApplyKickoffResult kickoff = (StepApplyKickoffResult) state.getCurrentStep();
        kickoff.initFrom(game.getRules(), kickoff.toJsonValue().add("kickoffAdjustments", 50));
        assertEquals(1, new KickoffActions(state).actions().size());
        assertEquals("end-event", new KickoffActions(state).actions().get(0).id);
        FieldCoordinate before = game.getFieldModel().getPlayerCoordinate(game.getPlayerById("one"));
        StepEngine.respond(state, new ClientCommandSetupPlayer("one", game.getFieldModel().getBallCoordinate()), true);
        assertEquals(before, game.getFieldModel().getPlayerCoordinate(game.getPlayerById("one")));
        assertEquals(TurnMode.HIGH_KICK, game.getTurnMode());
        StepEngine.respond(state, new ClientCommandEndTurn(TurnMode.HIGH_KICK, null), true);
        assertEquals(TurnMode.KICKOFF, game.getTurnMode());
    }


    @Test void quickSnapLocksOpenPlayersAndAllowsOneMoveAcrossHalfwayForEitherCoach() throws Exception {
        for (boolean home : new boolean[] { true, false }) {
            GameState state = start(home, KickoffResult.QUICK_SNAP);
            Game game = state.getGame();
            DialogPlayerChoiceParameter dialog = (DialogPlayerChoiceParameter) game.getDialogParameter();
            assertEquals(PlayerChoiceMode.QUICK_SNAP, dialog.getPlayerChoiceMode());
            assertEquals(2, dialog.getPlayerIds().length, "Marked players are not Open");
            assertFalse(new KickoffActions(state).actions().stream().anyMatch(action -> "kickoffMove".equals(action.kind)));
            StepEngine.respond(state, new ClientCommandPlayerChoice(PlayerChoiceMode.QUICK_SNAP,
                new Player<?>[] { game.getPlayerById("one"), game.getPlayerById("two") }), home);
            FieldCoordinate from = game.getFieldModel().getPlayerCoordinate(game.getPlayerById("one"));
            FieldCoordinate to = new FieldCoordinate(home ? 13 : 12, 5);
            ClientCommandSetupPlayer move = new ClientCommandSetupPlayer("one", home ? to : to.transform());
            StepEngine.respond(state, move, !home);
            assertEquals(from, game.getFieldModel().getPlayerCoordinate(game.getPlayerById("one")));
            StepEngine.respond(state, move, home);
            assertEquals(to, game.getFieldModel().getPlayerCoordinate(game.getPlayerById("one")));
            assertFalse(game.getFieldModel().getPlayerState(game.getPlayerById("one")).isActive());
            FieldCoordinate another = new FieldCoordinate(home ? 14 : 11, 5);
            StepEngine.respond(state, new ClientCommandSetupPlayer("one", home ? another : another.transform()), home);
            assertEquals(to, game.getFieldModel().getPlayerCoordinate(game.getPlayerById("one")));
            assertTrue(new KickoffActions(state).actions().stream().anyMatch(action -> action.id.startsWith("event-two-")));
            FieldCoordinate last = new FieldCoordinate(home ? 13 : 12, 9);
            StepEngine.respond(state, new ClientCommandSetupPlayer("two", home ? last : last.transform()), home);
            assertEquals(TurnMode.KICKOFF, game.getTurnMode(), "The BB2025 player limit ends Quick Snap before the technical ceiling");
        }
    }

    @Test void highKickOnlyAcceptsAnEligiblePlayerAtTheLandingSquareThenFinishes() throws Exception {
        for (boolean home : new boolean[] { true, false }) {
            GameState state = start(home, KickoffResult.HIGH_KICK);
            Game game = state.getGame();
            StepApplyKickoffResult kickoff = (StepApplyKickoffResult) state.getCurrentStep();
            FieldCoordinate from = game.getFieldModel().getPlayerCoordinate(game.getPlayerById("one"));
            FieldCoordinate wrong = new FieldCoordinate(home ? 8 : 17, 5);
            StepEngine.respond(state, new ClientCommandSetupPlayer("one", home ? wrong : wrong.transform()), home);
            assertEquals(from, game.getFieldModel().getPlayerCoordinate(game.getPlayerById("one")));
            FieldCoordinate landing = game.getFieldModel().getBallCoordinate();
            StepEngine.respond(state, new ClientCommandSetupPlayer("one", home ? landing : landing.transform()), home);
            assertEquals(landing, game.getFieldModel().getPlayerCoordinate(game.getPlayerById("one")));
            assertEquals(1, kickoff.toJsonValue().getInt("kickoffAdjustments", -1));
            assertEquals(1, kickoff.completedParticipants());
            assertEquals(TurnMode.KICKOFF, game.getTurnMode());
        }
    }

    @Test void nativeQuickSnapConsumesTheTrapDoorRollForEitherCoach() throws Exception {
        for (boolean home : new boolean[] { true, false }) {
            GameState state = start(home, KickoffResult.QUICK_SNAP);
            Game game = state.getGame();
            Player<?> player = game.getPlayerById("one");
            StepEngine.respond(state, new ClientCommandPlayerChoice(PlayerChoiceMode.QUICK_SNAP,
                new Player<?>[] { player, game.getPlayerById("two") }), home);
            FieldCoordinate square = new FieldCoordinate(home ? 13 : 12, 5);
            game.getFieldModel().add(new TrapDoor(square));
            state.getDiceRoller().clearTestRolls();
            TestRolls.on(state).general(2, 5);
            var move = new KickoffActions(state).actions().stream()
                .filter(offer -> offer.id.equals("event-one-" + square.getX() + "-" + square.getY()))
                .findFirst().orElseThrow();
            StepEngine.respond(state, move.command, home);
            assertEquals(square, game.getFieldModel().getPlayerCoordinate(player));
            assertEquals(1, state.getDiceRoller().getTestRolls().get("General").size());
            assertEquals(5, state.getDiceRoller().getTestRolls().get("General").get(0).testRoll());
        }
    }

    private GameState start(boolean home, KickoffResult event) throws Exception {
        int line = home ? 12 : 13;
        GameState state = new GameStateBuilder(new TestServer().getGameState()).withRule("BB2025").withWeather(Weather.NICE)
            .withTeam(home, team -> {
                team.player("one", player -> player.at(line, 5).stats(6, 3, 3, 4, 9));
                team.player("two", player -> player.at(line, 9).stats(6, 3, 3, 4, 9));
                team.player("marked", player -> player.at(line, 12).stats(6, 3, 3, 4, 9));
            })
            .withTeam(!home, team -> team.player("opponent", player -> player.at(home ? 13 : 12, 12).stats(6, 3, 3, 4, 9)))
            .build();
        Game game = state.getGame();
        game.setHomePlaying(!home);
        game.setTurnMode(TurnMode.KICKOFF);
        game.getFieldModel().setBallCoordinate(new FieldCoordinate(home ? 6 : 19, 7));
        StepApplyKickoffResult step = new StepApplyKickoffResult(state);
        StepParameterSet parameters = new StepParameterSet();
        parameters.add(StepParameter.from(StepParameterKey.GOTO_LABEL_ON_END, "end"));
        parameters.add(StepParameter.from(StepParameterKey.GOTO_LABEL_ON_BLITZ, "blitz"));
        step.init(parameters);
        step.setParameter(StepParameter.from(StepParameterKey.KICKOFF_RESULT, event));
        state.getStepStack().push(step);
        TestRolls.on(state).general(1);
        StepEngine.start(state);
        return state;
    }
}
