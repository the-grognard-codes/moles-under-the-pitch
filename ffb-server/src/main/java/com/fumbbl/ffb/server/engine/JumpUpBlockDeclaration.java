package com.fumbbl.ffb.server.engine;

import com.fumbbl.ffb.PlayerAction;
import com.fumbbl.ffb.net.commands.ClientCommandActingPlayer;

/** A confirmed target; the native Block sequence owns its Jump Up roll and rerolls. */
public final class JumpUpBlockDeclaration extends ClientCommandActingPlayer {
    public final String targetPlayerId;

    public JumpUpBlockDeclaration(String playerId, String targetPlayerId) {
        super(playerId, PlayerAction.BLOCK, false);
        this.targetPlayerId = targetPlayerId;
    }
}
