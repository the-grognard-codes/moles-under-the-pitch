package com.fumbbl.ffb.server.match;

import com.eclipsesource.json.JsonArray;
import com.eclipsesource.json.JsonObject;

/** Public wire record and the exact settled base for projecting a recipient's private offer. */
public record CoachChange(JsonObject record, JsonObject state) {
    public static CoachChange fromTranscript(String matchId, int revision, JsonObject page) {
        if (page == null || page.getInt("formatVersion", -1) != 2 || page.getInt("from", -1) != revision - 1
            || page.getInt("next", -1) != revision + 1) return null;
        JsonArray records = page.get("records").asArray();
        JsonObject previous = records.get(0).asObject().get("state").asObject();
        JsonObject record = new JsonObject(records.get(1).asObject());
        JsonObject current = record.get("state").asObject();
        if (!matchId.equals(previous.getString("matchId", "")) || previous.getInt("revision", -1) != revision - 1
            || !matchId.equals(current.getString("matchId", "")) || current.getInt("revision", -1) != revision) return null;
        record.remove("state").add("patch", new MatchViewPatch().between(previous, current));
        return new CoachChange(record, current);
    }
}
