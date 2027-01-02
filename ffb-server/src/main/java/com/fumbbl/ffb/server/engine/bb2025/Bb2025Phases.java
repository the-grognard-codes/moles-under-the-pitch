package com.fumbbl.ffb.server.engine.bb2025;

import com.fumbbl.ffb.TurnMode;
import com.fumbbl.ffb.engine.PlayPhase;
import com.fumbbl.ffb.engine.PlayPhase.Boundary;
import com.fumbbl.ffb.model.Game;
import com.fumbbl.ffb.model.Player;
import com.fumbbl.ffb.net.commands.ClientCommand;
import com.fumbbl.ffb.net.commands.ClientCommandEndTurn;
import com.fumbbl.ffb.server.engine.PhaseRules;
import com.fumbbl.ffb.server.step.StepId;

public final class Bb2025Phases implements PhaseRules {
    private final PlayPhase.Sink recorder;
    private final TurnEvents events;
    private boolean voluntary;
    private boolean confirmed;

    public Bb2025Phases(PlayPhase.Sink recorder, TurnEvents events) {
        this.recorder = recorder;
        this.events = events;
    }

    @Override public Pending pending() { return new Pending(voluntary, confirmed); }

    @Override public void restore(Pending pending) {
        voluntary = pending.voluntary();
        confirmed = pending.confirmed();
    }

    @Override public void prepare(Game game, ClientCommand command) {
        if (command instanceof ClientCommandEndTurn && game.getTurnMode() == TurnMode.REGULAR) voluntary = true;
    }

    @Override public void endTurnParameter(Game game, StepId source, boolean endTurn) {
        if (!endTurn) {
            confirmed = false;
            events.cause(game, Cause.CANCELLED);
        } else if (game.getTurnMode() == TurnMode.REGULAR) {
            confirmed = true;
            events.cause(game, switch (source) {
                case MOVE_DODGE -> Cause.DODGE;
                case GO_FOR_IT -> Cause.RUSH;
                case JUMP -> Cause.JUMP;
                default -> Cause.OTHER;
            });
        }
    }

    @Override public void turnoverReason(Game game, String reason) {
        if (game.getTurnMode() == TurnMode.REGULAR) events.reason(reason);
    }

    @Override public void turnEnd(Game game, Player<?> scorer, boolean lastTurnOfHalf) {
        Boundary boundary = null;
        if (scorer != null || game.getTurnMode() == TurnMode.REGULAR) {
            if (scorer != null) boundary = Boundary.TOUCHDOWN;
            else if (confirmed && !voluntary && !game.isTimeoutEnforced()) boundary = Boundary.TURNOVER;
            enter(game, PlayPhase.TURN_CLEANUP, boundary);
        }
        events.end(game, scorer, lastTurnOfHalf, boundary);
        voluntary = false;
        confirmed = false;
    }

    @Override public void stepStart(Game game, StepId step) {
        switch (step) {
            case INIT_START_GAME -> enter(game, PlayPhase.PRELUDE, null);
            case COIN_CHOICE, INIT_KICKOFF -> enter(game, PlayPhase.DRIVE_START, null);
            case KICKOFF -> enter(game, PlayPhase.KICKOFF, null);
            case INIT_END_GAME -> matchFinished(game);
            default -> { } // Nested choices and reactions keep the phase that raised them.
        }
    }

    @Override public void driveEnd(Game game) { enter(game, PlayPhase.DRIVE_END, null); }
    @Override public void turnStarting(Game game) { enter(game, PlayPhase.TURN_START, null); }
    @Override public void halfEnd(Game game) { enter(game, PlayPhase.HALF_END, null); }
    @Override public void matchFinished(Game game) { enter(game, PlayPhase.MATCH_END, null); }

    @Override public void playableTurn(Game game) {
        if (game.getTurnMode() == TurnMode.REGULAR && game.getFinished() == null) {
            enter(game, PlayPhase.TURN_PLAY, Boundary.TURN_START);
            events.playable(game);
        }
    }

    private void enter(Game game, PlayPhase phase, Boundary boundary) {
        recorder.enter(phase, Math.max(1, game.getHalf()), game.isHomePlaying(), game.getTurnData().getTurnNr(), boundary);
    }
}
