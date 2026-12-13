package com.fumbbl.ffb.server.match;

import com.fumbbl.ffb.Direction;
import com.fumbbl.ffb.FactoryType;
import com.fumbbl.ffb.FieldCoordinate;
import com.fumbbl.ffb.PlayerAction;
import com.fumbbl.ffb.PlayerState;
import com.fumbbl.ffb.PushbackSquare;
import com.fumbbl.ffb.factory.SkillFactory;
import com.fumbbl.ffb.model.Game;
import com.fumbbl.ffb.model.Player;
import com.fumbbl.ffb.model.RosterPlayer;
import com.fumbbl.ffb.server.GameState;
import com.fumbbl.ffb.server.step.StepParameter;
import com.fumbbl.ffb.server.step.StepParameterKey;
import com.fumbbl.ffb.server.step.bb2025.block.StepPushback;
import com.fumbbl.ffb.util.UtilBox;

import java.lang.reflect.Field;

final class ReactiveDecisionFixture {
    private ReactiveDecisionFixture() { }

    static void pendingStandFirm(SetupSessionMovementTest.Fixture fixture) throws Exception {
        state(fixture.session).getDiceRoller().setRecoveryRoll(sides -> 1);
        fixture.advanceToTurn();
        fixture.session.snapshot();
        pushback(fixture, "Stand Firm", false);
        // Native fixture injection sets a pending dialog without a durable coach request.
        var log = state(fixture.session).getGameLog();
        log.discardCapturedCommands(log.size());
    }

    static void pushback(SetupSessionMovementTest.Fixture fixture, String skill, boolean own) throws Exception {
        GameState state = state(fixture.session);
        Game game = state.getGame();
        game.setHomePlaying(true);
        UtilBox.putAllPlayersIntoBox(game);
        Player<?> attacker = game.getTeamHome().getPlayers()[0];
        Player<?> defender = (own ? game.getTeamHome() : game.getTeamAway()).getPlayers()[1];
        place(game, attacker, 7, 7);
        place(game, defender, 8, 7);
        ((RosterPlayer) defender).addSkill(((SkillFactory) game.getFactory(FactoryType.Factory.SKILL)).forName(skill));
        game.setDefenderId(defender.getId());
        game.getActingPlayer().setPlayerId(attacker.getId());
        game.getActingPlayer().setPlayerAction(PlayerAction.BLOCK);
        game.getFieldModel().setBallCoordinate(new FieldCoordinate(20, 7));
        game.getFieldModel().setBallMoving(true);
        state.pushCurrentStepOnStack();
        StepPushback pushback = new StepPushback(state);
        pushback.setParameter(StepParameter.from(StepParameterKey.STARTING_PUSHBACK_SQUARE,
            new PushbackSquare(new FieldCoordinate(8, 7), Direction.EAST, true)));
        pushback.setParameter(StepParameter.from(StepParameterKey.OLD_DEFENDER_STATE, new PlayerState(PlayerState.STANDING)));
        state.getStepStack().push(pushback);
        state.startNextStep();
    }

    static void place(Game game, Player<?> player, int x, int y) {
        game.getFieldModel().setPlayerCoordinate(player, new FieldCoordinate(x, y));
        game.getFieldModel().setPlayerState(player, new PlayerState(PlayerState.STANDING));
    }

    static GameState state(CompactSessionFixture session) throws Exception {
        Field field = SetupSession.class.getDeclaredField("state");
        field.setAccessible(true);
        return (GameState) field.get(session.engine());
    }
}
