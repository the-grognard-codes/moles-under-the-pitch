package com.fumbbl.ffb.server.match.worker;

import com.fumbbl.ffb.engine.PlayPhase;
import com.fumbbl.ffb.server.match.MatchRecordHistory;

import com.eclipsesource.json.JsonArray;
import com.eclipsesource.json.JsonObject;
import com.eclipsesource.json.JsonValue;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.logging.Logger;

/** The first recorded turn-start boundary for each numbered team turn. */
public final class MatchTurnIndex {
    private static final Logger LOG = Logger.getLogger(MatchTurnIndex.class.getName());
    private final Map<MatchRecordHistory.Turn, MatchRecordHistory.TurnIndexEntry> entries = new LinkedHashMap<>();

    public MatchRecordHistory.TurnIndexEntry capture(int revision, JsonArray markers) {
        for (JsonValue value : markers) {
            JsonObject marker = value.asObject();
            if (!PlayPhase.Boundary.TURN_START.key.equals(marker.getString("kind", null))) continue;
            JsonObject cursor = marker.get("cursor").asObject();
            int half = cursor.getInt("half", -1);
            int turn = cursor.getInt("turn", -1);
            String team = cursor.getString("team", null);
            if (revision <= 0 || half < 1 || half > 2 || turn < 1 || turn > 8
                || !("home".equals(team) || "away".equals(team))) {
                LOG.warning(() -> "Skipping invalid replay turn at revision " + revision);
                return null;
            }
            return new MatchRecordHistory.TurnIndexEntry(revision, new MatchRecordHistory.Turn(half, team, turn));
        }
        return null;
    }

    public void add(MatchRecordHistory.TurnIndexEntry entry) {
        if (entry != null) entries.putIfAbsent(entry.turn(), entry);
    }

    public List<MatchRecordHistory.TurnIndexEntry> entries() {
        return List.copyOf(entries.values());
    }

    public JsonArray json() {
        return jsonWith(null);
    }

    public JsonArray jsonWith(MatchRecordHistory.TurnIndexEntry pending) {
        JsonArray result = new JsonArray();
        for (var entry : entries.values()) result.add(json(entry));
        if (pending != null && !entries.containsKey(pending.turn())) result.add(json(pending));
        return result;
    }

    private JsonObject json(MatchRecordHistory.TurnIndexEntry entry) {
        var turn = entry.turn();
        return new JsonObject().add("revision", entry.revision()).add("half", turn.half())
            .add("actor", turn.actor()).add("number", turn.number());
    }

    public void read(JsonArray saved, int revision) {
        int previous = 0;
        if (saved.size() > 36) throw corrupt();
        for (JsonValue value : saved) {
            JsonObject row = value.asObject();
            int at = row.getInt("revision", -1), half = row.getInt("half", -1), number = row.getInt("number", -1);
            String actor = row.getString("actor", null);
            var turn = new MatchRecordHistory.Turn(half, actor, number);
            if (row.size() != 4 || at <= previous || at > revision || half < 1 || half > 2 || number < 0 || number > 8
                || !("home".equals(actor) || "away".equals(actor)) || entries.containsKey(turn)) throw corrupt();
            add(new MatchRecordHistory.TurnIndexEntry(at, turn));
            previous = at;
        }
    }

    private IllegalArgumentException corrupt() {
        return new IllegalArgumentException("Invalid recorded turn index");
    }
}
