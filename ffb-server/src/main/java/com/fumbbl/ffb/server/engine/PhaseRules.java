package com.fumbbl.ffb.server.engine;

import com.fumbbl.ffb.engine.PlayPhase;
import com.fumbbl.ffb.model.Game;
import com.fumbbl.ffb.model.Player;
import com.fumbbl.ffb.net.commands.ClientCommand;
import com.fumbbl.ffb.server.step.StepId;

/** Match-local interpretation of native observations. Only settled facts reach the recorder. */
public interface PhaseRules {
    @FunctionalInterface
    interface Factory {
        PhaseRules bind(PlayPhase.Sink recorder, TurnEvents events);
    }

    enum Cause { DODGE, RUSH, JUMP, OTHER, CANCELLED }

    interface TurnEvents {
        void cause(Game game, Cause cause);
        void reason(String reason);
        void end(Game game, Player<?> scorer, boolean lastTurnOfHalf, PlayPhase.Boundary boundary);
        void playable(Game game);
    }

    record Pending(boolean voluntary, boolean confirmed) { }

    Pending pending();
    void restore(Pending pending);
    void prepare(Game game, ClientCommand command);
    void endTurnParameter(Game game, StepId source, boolean endTurn);
    void turnoverReason(Game game, String reason);
    void turnEnd(Game game, Player<?> scorer, boolean lastTurnOfHalf);
    void stepStart(Game game, StepId step);
    void driveEnd(Game game);
    void turnStarting(Game game);
    void halfEnd(Game game);
    void playableTurn(Game game);
    void matchFinished(Game game);
}
