package com.fumbbl.ffb.server.engine;

/** A refused input. No native command has run. */
public final class DecisionRejected extends IllegalArgumentException {
    public final String code;

    public DecisionRejected(String code) {
        super(code);
        this.code = code;
    }
}
