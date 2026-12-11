package com.fumbbl.ffb.server.match;

import com.eclipsesource.json.JsonArray;
import com.eclipsesource.json.JsonObject;
import com.eclipsesource.json.JsonValue;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.logging.Logger;

/** The first recorded play for each of two sides, two halves and nine turn values. */
final class MatchTurnIndex {
    private static final Logger LOG = Logger.getLogger(MatchTurnIndex.class.getName());
    private final Map<MatchRecordHistory.Turn, MatchRecordHistory.TurnIndexEntry> entries = new LinkedHashMap<>();

    MatchRecordHistory.TurnIndexEntry capture(JsonObject board, String actor) {
        try {
            return entry(board, actor);
        } catch (IllegalArgumentException | UnsupportedOperationException invalid) {
            LOG.warning(() -> "Skipping invalid replay turn at " + board.get("matchId") + " revision " + board.get("revision"));
            return null;
        }
    }

    MatchRecordHistory.TurnIndexEntry entry(JsonObject board, String actor) {
        if (!("home".equals(actor) || "away".equals(actor)) || !"PLAY".equals(board.getString("phase", null))) return null;
        int half = board.getInt("half", -1);
        int turn = board.getInt("home".equals(actor) ? "homeTurn" : "awayTurn", -1);
        int revision = board.getInt("revision", 0);
        if (revision <= 0 || half < 1 || half > 2 || turn < 0 || turn > 8)
            throw new IllegalArgumentException("Invalid recorded turn");
        return new MatchRecordHistory.TurnIndexEntry(revision, new MatchRecordHistory.Turn(half, actor, turn));
    }

    void add(MatchRecordHistory.TurnIndexEntry entry) {
        if (entry != null) entries.putIfAbsent(entry.turn(), entry);
    }

    List<MatchRecordHistory.TurnIndexEntry> entries() {
        return List.copyOf(entries.values());
    }

    JsonArray json() {
        return jsonWith(null);
    }

    JsonArray jsonWith(MatchRecordHistory.TurnIndexEntry pending) {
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

    void read(JsonArray saved, int revision) {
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

    private MatchService.Failure corrupt() {
        return new MatchService.Failure("RECOVERY_CORRUPT");
    }
}
