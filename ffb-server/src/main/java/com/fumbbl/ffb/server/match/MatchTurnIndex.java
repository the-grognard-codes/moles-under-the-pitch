package com.fumbbl.ffb.server.match;

import com.eclipsesource.json.JsonArray;
import com.eclipsesource.json.JsonObject;
import com.eclipsesource.json.JsonValue;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** The first recorded play for each of two sides, two halves and nine turn values. */
final class MatchTurnIndex {
    private final Map<MatchHistory.Turn, MatchHistory.TurnIndexEntry> entries = new LinkedHashMap<>();

    MatchHistory.TurnIndexEntry entry(JsonObject board, String actor) {
        if (!("home".equals(actor) || "away".equals(actor)) || !"PLAY".equals(board.getString("phase", null))) return null;
        int half = board.getInt("half", -1);
        int turn = board.getInt("home".equals(actor) ? "homeTurn" : "awayTurn", -1);
        int revision = board.getInt("revision", 0);
        if (revision <= 0 || half < 1 || half > 2 || turn < 0 || turn > 8)
            throw new IllegalArgumentException("Invalid recorded turn");
        return new MatchHistory.TurnIndexEntry(revision, new MatchHistory.Turn(half, actor, turn));
    }

    void add(MatchHistory.TurnIndexEntry entry) {
        if (entry != null) entries.putIfAbsent(entry.turn(), entry);
    }

    List<MatchHistory.TurnIndexEntry> entries() {
        return List.copyOf(entries.values());
    }

    JsonArray json() {
        JsonArray result = new JsonArray();
        for (var entry : entries.values()) {
            var turn = entry.turn();
            result.add(new JsonObject().add("revision", entry.revision()).add("half", turn.half())
                .add("actor", turn.actor()).add("number", turn.number()));
        }
        return result;
    }

    void read(JsonArray saved, int revision) {
        int previous = 0;
        if (saved.size() > 36) throw corrupt();
        for (JsonValue value : saved) {
            JsonObject row = value.asObject();
            int at = row.getInt("revision", -1), half = row.getInt("half", -1), number = row.getInt("number", -1);
            String actor = row.getString("actor", null);
            var turn = new MatchHistory.Turn(half, actor, number);
            if (row.size() != 4 || at <= previous || at > revision || half < 1 || half > 2 || number < 0 || number > 8
                || !("home".equals(actor) || "away".equals(actor)) || entries.containsKey(turn)) throw corrupt();
            add(new MatchHistory.TurnIndexEntry(at, turn));
            previous = at;
        }
    }

    private MatchService.Failure corrupt() {
        return new MatchService.Failure("RECOVERY_CORRUPT");
    }
}
