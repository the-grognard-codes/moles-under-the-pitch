package com.fumbbl.ffb.server.match;

import com.fumbbl.ffb.server.GameState;

import com.eclipsesource.json.JsonObject;

/** Keeps the pinned BogrukEngineFixture workload unchanged across the rules package move. */
record RoutePlanner(GameState state, boolean allowJump) {
    JsonObject budget() {
        return new com.fumbbl.ffb.server.engine.bb2025.RoutePlanner(state, allowJump).budget();
    }
}
