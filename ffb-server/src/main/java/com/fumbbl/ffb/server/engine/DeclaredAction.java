package com.fumbbl.ffb.server.engine;

import com.fumbbl.ffb.PlayerAction;
import com.fumbbl.ffb.model.ActingPlayer;
import com.fumbbl.ffb.model.Game;

/** Native action with the persisted throwing mode applied. */
public final class DeclaredAction {
    public PlayerAction action(Game game) {
        ActingPlayer acting = game.getActingPlayer();
        if (acting.getPlayerAction() != null && acting.getPlayerAction().getDelegate() == PlayerAction.THROW_BOMB)
            return PlayerAction.THROW_BOMB;
        return acting.isHailMaryPassMode() && (acting.getPlayerAction() == PlayerAction.PASS_MOVE
            || acting.getPlayerAction() == PlayerAction.PASS) ? PlayerAction.HAIL_MARY_PASS : acting.getPlayerAction();
    }
}
