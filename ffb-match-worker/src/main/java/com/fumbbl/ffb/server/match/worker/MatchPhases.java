package com.fumbbl.ffb.server.match.worker;

import com.fumbbl.ffb.engine.PlayPhase;

import com.eclipsesource.json.JsonArray;
import com.eclipsesource.json.JsonObject;
import com.eclipsesource.json.JsonValue;

/** Worker-local phase observations since the last accepted record. */
public final class MatchPhases implements PlayPhase.Sink {
    private JsonObject cursor;
    private JsonArray markers = new JsonArray();
    private int synced;

    @Override
    public void enter(PlayPhase phase, int half, boolean home, int turn, PlayPhase.Boundary boundary) {
        if (cursor != null && phase.key.equals(cursor.getString("phase", null))) return;
        if (cursor != null) marker("exit");
        // The native half may already have advanced during the old drive's rewards.
        cursor = phase == PlayPhase.HALF_END ? new JsonObject(cursor).set("phase", phase.key)
            : new JsonObject().add("half", half).add("phase", phase.key)
                .add("team", home ? "home" : "away").add("turn", turn);
        marker("enter");
        if (boundary != null) marker(boundary.key);
    }

    private void marker(String kind) {
        markers.add(new JsonObject().add("kind", kind).add("cursor", cursor)
            .add("ordinal", markers.size()).add("commandNr", JsonValue.NULL));
    }

    public void sync(int commandNr) {
        while (synced < markers.size()) markers.get(synced++).asObject().set("commandNr", commandNr);
    }

    public JsonArray finish(String matchId, int revision, boolean hasDecision) {
        if (hasDecision) {
            marker("gate");
            markers.get(markers.size() - 1).asObject().add("gateRef", gateRef(matchId, revision));
        }
        JsonArray result = markers;
        markers = new JsonArray();
        synced = 0;
        return result;
    }

    public static String gateRef(String matchId, int revision) {
        return matchId + ":" + revision + ":gate";
    }

    public JsonObject cursor() { return new JsonObject(cursor); }

    public void restore(JsonObject saved) { cursor = saved; }
}
