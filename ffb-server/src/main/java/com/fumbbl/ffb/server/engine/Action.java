package com.fumbbl.ffb.server.engine;

import com.fumbbl.ffb.FieldCoordinate;
import com.fumbbl.ffb.net.commands.ClientCommand;

/** One legal option. The opaque id identifies its ordered native parameters within one offer. */
public final class Action {
    public final String id, kind, label, role;
    public final ClientCommand command;
    public final String targetPlayerId;
    public final FieldCoordinate targetSquare;
    public final boolean spent;
    public Action(String id, String kind, String label, String role, ClientCommand command) {
        this(id, kind, label, role, command, null, null);
    }
    public Action(String id, String kind, String label, String role, ClientCommand command, String playerId) {
        this(id, kind, label, role, command, playerId, null);
    }
    public Action(String id, String kind, String label, String role, ClientCommand command, FieldCoordinate square) {
        this(id, kind, label, role, command, null, square);
    }
    private Action(String id, String kind, String label, String role, ClientCommand command, String playerId, FieldCoordinate square) {
        this(id, kind, label, role, command, playerId, square, false);
    }
    public Action(String id, String kind, String label, String role, ClientCommand command, String playerId, boolean spent) {
        this(id, kind, label, role, command, playerId, null, spent);
    }
    private Action(String id, String kind, String label, String role, ClientCommand command, String playerId, FieldCoordinate square, boolean spent) {
        this.id = id; this.kind = kind; this.label = label; this.role = role; this.command = command;
        this.targetPlayerId = playerId; this.targetSquare = square; this.spent = spent;
    }
}
