package com.fumbbl.ffb.server.match;

import com.eclipsesource.json.JsonArray;
import com.eclipsesource.json.JsonObject;
import com.eclipsesource.json.JsonValue;

import java.util.HashSet;
import java.util.Set;

/** Public wire record and the exact settled base for projecting a recipient's private offer. */
public record CoachChange(String publicFrame, JsonObject state) {
    public CoachChange(JsonObject record, JsonObject state) {
        this(new JsonObject().add("version", 2).add("type", "coachRecord").add("matchId", state.get("matchId"))
            .add("requestId", JsonValue.NULL).add("code", "ACCEPTED").add("record", record).toString(), state);
    }

    public JsonObject record() {
        return JsonObject.readFrom(publicFrame).get("record").asObject();
    }

    /** The compact committed projection and its legacy transcript equivalent share a cadence. */
    public static boolean keyframeRevision(int revision) {
        return revision > 0 && revision % Format4Json.KEYFRAME_INTERVAL == 0;
    }

    public static Set<String> driftPaths() {
        Set<String> paths = new HashSet<>(Format4Json.viewFields());
        paths.removeAll(Set.of("matchId", "revision"));
        return Set.copyOf(paths);
    }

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
