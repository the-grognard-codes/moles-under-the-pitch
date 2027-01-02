package com.fumbbl.ffb.server.match;

import com.eclipsesource.json.JsonArray;
import com.eclipsesource.json.JsonObject;
import com.eclipsesource.json.JsonValue;

import java.util.LinkedHashMap;
import java.util.Map;

/** Reconstruct recorded facts only, without an engine or a recipient projection. */
final class RecordedViewReducer {
    JsonObject apply(JsonObject before, JsonObject record) {
        JsonObject patch = record.get("patch").asObject();
        if (!before.get("matchId").equals(record.get("matchId")) || !before.get("revision").equals(patch.get("baseRevision")))
            throw new MatchService.Failure("RECOVERY_CORRUPT");
        JsonObject next = new JsonObject(before).set("revision", record.get("revision"));
        for (var field : patch.get("sections").asObject()) next.set(field.getName(), field.getValue());
        for (var name : patch.get("removeSections").asArray()) {
            if (next.get(name.asString()) == null) throw new MatchService.Failure("RECOVERY_CORRUPT");
            next.remove(name.asString());
        }
        var roster = players(before);
        var updates = players(patch);
        var removedPlayers = patch.get("removePlayers").asArray();
        if (patch.get("playerOrder") == null && (!removedPlayers.isEmpty() || !roster.keySet().containsAll(updates.keySet())))
            throw new MatchService.Failure("RECOVERY_CORRUPT");
        for (var id : removedPlayers)
            if (roster.remove(id.asString()) == null) throw new MatchService.Failure("RECOVERY_CORRUPT");
        roster.putAll(updates);
        JsonArray ordered = new JsonArray();
        if (patch.get("playerOrder") instanceof JsonArray order) {
            for (var id : order) {
                var player = roster.remove(id.asString());
                if (player == null) throw new MatchService.Failure("RECOVERY_CORRUPT");
                ordered.add(player);
            }
            if (!roster.isEmpty()) throw new MatchService.Failure("RECOVERY_CORRUPT");
        } else roster.values().forEach(ordered::add);
        return next.set("players", ordered);
    }

    Map<String, JsonValue> players(JsonObject view) {
        Map<String, JsonValue> players = new LinkedHashMap<>();
        if (view.get("players") instanceof JsonArray roster) {
            for (JsonValue player : roster) players.put(player.asObject().get("id").asString(), player);
        }
        return players;
    }
}
