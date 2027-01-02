package com.fumbbl.ffb.engine;

/** ADR 0007 vocabulary shared by rules sessions and the worker's format-4 recorder. */
public enum PlayPhase {
    PRELUDE("prelude"), DRIVE_START("driveStart"), KICKOFF("kickoff"), TURN_START("turnStart"),
    TURN_PLAY("turnPlay"), TURN_CLEANUP("turnCleanup"), DRIVE_END("driveEnd"), HALF_END("halfEnd"),
    MATCH_END("matchEnd");

    public final String key;

    PlayPhase(String key) {
        this.key = key;
    }

    public enum Boundary {
        TURN_START("turnStart"), TOUCHDOWN("touchdown"), TURNOVER("turnover");

        public final String key;

        Boundary(String key) {
            this.key = key;
        }
    }

    /** A boundary, when present, immediately follows the phase entry. */
    @FunctionalInterface
    public interface Sink {
        void enter(PlayPhase phase, int half, boolean home, int turn, Boundary boundary);
    }
}
