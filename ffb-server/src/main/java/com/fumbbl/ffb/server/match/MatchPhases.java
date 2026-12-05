package com.fumbbl.ffb.server.match;

import com.fumbbl.ffb.model.Game;

import com.eclipsesource.json.JsonArray;
import com.eclipsesource.json.JsonObject;
import com.eclipsesource.json.JsonValue;

/** Worker-local phase observations since the last accepted record. */
final class MatchPhases {
    private JsonObject cursor;
    private JsonArray markers = new JsonArray();
    private int synced;

    boolean enter(String phase, Game game) {
        if (cursor != null && phase.equals(cursor.getString("phase", null))) return false;
        transition(new JsonObject().add("half", Math.max(1, game.getHalf())).add("phase", phase)
            .add("team", game.isHomePlaying() ? "home" : "away").add("turn", game.getTurnData().getTurnNr()));
        return true;
    }

    void halfEnd() {
        // The native game may have advanced the half while finishing the old drive's rewards.
        transition(new JsonObject(cursor).set("phase", "halfEnd"));
    }

    private void transition(JsonObject next) {
        if (cursor != null) marker("exit");
        cursor = next;
        marker("enter");
    }

    void marker(String kind) {
        markers.add(new JsonObject().add("kind", kind).add("cursor", cursor)
            .add("ordinal", markers.size()).add("commandNr", JsonValue.NULL));
    }

    void sync(int commandNr) {
        while (synced < markers.size()) markers.get(synced++).asObject().set("commandNr", commandNr);
    }

    JsonArray finish(String matchId, int revision, boolean hasDecision) {
        if (hasDecision) {
            marker("gate");
            markers.get(markers.size() - 1).asObject().add("gateRef", gateRef(matchId, revision));
        }
        JsonArray result = markers;
        markers = new JsonArray();
        synced = 0;
        return result;
    }

    static String gateRef(String matchId, int revision) {
        return matchId + ":" + revision + ":gate";
    }

    JsonObject cursor() { return new JsonObject(cursor); }

    void restore(JsonObject saved) { cursor = saved; }
}
