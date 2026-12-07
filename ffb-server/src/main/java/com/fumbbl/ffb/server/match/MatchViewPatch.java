package com.fumbbl.ffb.server.match;

import com.eclipsesource.json.JsonArray;
import com.eclipsesource.json.JsonObject;
import com.eclipsesource.json.JsonValue;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Whole-section and whole-player changes between two projections of the same match. */
public final class MatchViewPatch {
    private static final Set<String> VIEW_IDENTITY = Set.of("matchId", "revision", "players");

    public JsonObject between(JsonObject previous, JsonObject current) {
        JsonObject before = previous == null ? new JsonObject() : previous;
        JsonObject sections = new JsonObject();
        JsonArray removeSections = new JsonArray();
        for (JsonObject.Member field : current) if (!VIEW_IDENTITY.contains(field.getName())
            && !same(before.get(field.getName()), field.getValue()))
            sections.add(field.getName(), field.getValue());
        before.names().stream().filter(field -> !VIEW_IDENTITY.contains(field) && current.get(field) == null)
            .sorted().forEach(removeSections::add);
        Map<String, JsonValue> oldPlayers = players(before);
        Map<String, JsonValue> newPlayers = players(current);
        JsonArray put = new JsonArray();
        JsonArray remove = new JsonArray();
        newPlayers.forEach((id, player) -> { if (!same(player, oldPlayers.get(id))) put.add(player); });
        oldPlayers.keySet().forEach(id -> { if (!newPlayers.containsKey(id)) remove.add(id); });
        JsonObject patch = new JsonObject().add("baseRevision", previous == null ? JsonValue.NULL : previous.get("revision"))
            .add("sections", sections).add("removeSections", removeSections).add("players", put).add("removePlayers", remove);
        if (previous == null || !oldPlayers.keySet().stream().toList().equals(newPlayers.keySet().stream().toList())) {
            JsonArray order = new JsonArray();
            newPlayers.keySet().forEach(order::add);
            patch.add("playerOrder", order);
        }
        return patch;
    }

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

    // Snapshot JSON sorts object keys. A restored baseline compares by contents and roster order.
    private boolean same(JsonValue first, JsonValue second) {
        if (Objects.equals(first, second)) return true;
        if (first instanceof JsonObject left && second instanceof JsonObject right) {
            if (left.size() != right.size()) return false;
            for (JsonObject.Member field : left) if (!same(field.getValue(), right.get(field.getName()))) return false;
            return true;
        }
        if (first instanceof JsonArray left && second instanceof JsonArray right) {
            if (left.size() != right.size()) return false;
            for (int index = 0; index < left.size(); index++) if (!same(left.get(index), right.get(index))) return false;
            return true;
        }
        return false;
    }

    private Map<String, JsonValue> players(JsonObject view) {
        Map<String, JsonValue> players = new LinkedHashMap<>();
        if (view.get("players") instanceof JsonArray roster) {
            for (JsonValue player : roster) players.put(player.asObject().get("id").asString(), player);
        }
        return players;
    }

}
