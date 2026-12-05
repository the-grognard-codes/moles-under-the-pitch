package com.fumbbl.ffb.server.match;

import com.eclipsesource.json.JsonArray;
import com.eclipsesource.json.JsonObject;
import com.eclipsesource.json.JsonValue;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** Builds a record and optional keyframe from the worker's committed public projection. */
final class Format4Records {
    private static final Set<String> VIEW_IDENTITY = Set.of("matchId", "revision", "players");


    private final Format4Json codec = new Format4Json();
    private final PublicMatchView publicView = new PublicMatchView();
    private final PublicMatchRecord publicRecord = new PublicMatchRecord();

    JsonObject view(JsonObject board) {
        JsonObject result = publicView.recordedFacts(board);
        result.remove("homeTeamName").remove("awayTeamName");
        for (JsonValue player : result.get("players").asArray()) player.asObject().remove("name");
        // An out-of-bounds ball has no location section in the recorded view.
        if (result.get("ball") != null && result.get("ball").isNull()) result.remove("ball");
        return result;
    }

    record NativeSide(String teamId, String coach) { }

    record MatchSides(String matchId, NativeSide home, NativeSide away) {
        String publicSide(String coach) {
            if (coach == null) return null;
            if (coach.equals(home.coach())) return "home";
            return coach.equals(away.coach()) ? "away" : null;
        }

        JsonValue publicTeamId(JsonValue nativeId, Format4Json codec) {
            if (nativeId.isString()) {
                String value = nativeId.asString();
                if (value.equals(home.teamId())) return JsonValue.valueOf(codec.teamId(matchId, "home"));
                if (value.equals(away.teamId())) return JsonValue.valueOf(codec.teamId(matchId, "away"));
            }
            return JsonValue.NULL;
        }
    }

    /** Current worker-owned projection and the timestamp used to order the next record. */
    record Baseline(JsonObject view, long at) { }

    /** Immutable payload to hand to storage. */
    record Encoded(String record, String keyframe) { }

    record Captured(Baseline baseline, Encoded encoded) { }

    Baseline restoreBaseline(JsonObject view, String matchId, int revision, JsonValue at) {
        codec.validateBaseline(view, matchId, revision, at);
        return new Baseline(view, at.asLong());
    }

    Captured capture(Baseline previous, JsonObject board, long now, String kind, String side,
        JsonValue decision, JsonArray nativeOutcomes, MatchSides sides, JsonArray presentation) {
        JsonObject current = view(board);
        LogText logText = new LogText(board.get("players").asArray());
        int revision = current.get("revision").asInt();
        String matchId = sides.matchId();
        long at = previous == null ? now : Math.max(previous.at(), now);
        JsonValue actor = "system".equals(side) ? JsonValue.NULL
            : new JsonObject().add("side", side).add("teamId", codec.teamId(matchId, side));
        JsonValue accepted = decision.isNull() ? JsonValue.NULL : accepted(decision.asObject(), logText);
        JsonArray outcomes = new JsonArray();
        for (JsonValue value : nativeOutcomes) {
            JsonObject outcome = publicRecord.outcome(value.asObject());
            normalizeOutcomes(outcome, current, sides, logText);
            outcomes.add(outcome);
        }
        JsonObject record = new JsonObject().add("formatVersion", 4).add("matchId", matchId)
            .add("revision", revision).add("kind", kind).add("actor", actor).add("at", at)
            .add("decision", accepted).add("outcomes", outcomes).add("presentation", presentation)
            .add("patch", patch(previous == null ? null : previous.view(), current));
        String keyframe = revision % Format4Json.KEYFRAME_INTERVAL == 0
            ? codec.encode(codec.validateKeyframe(new JsonObject().add("formatVersion", 4).add("view", current))) : null;
        Encoded encoded = new Encoded(codec.encode(codec.validateRecord(record)), keyframe);
        return new Captured(new Baseline(current, at), encoded);
    }

    JsonObject patch(JsonObject previous, JsonObject current) {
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

    private JsonObject accepted(JsonObject decision, LogText logText) {
        JsonObject result = publicRecord.decision(decision);
        if (result.get("logPresentation") instanceof JsonObject log && log.get("action") instanceof JsonObject action) {
            String label = action.getString("label", "");
            action.remove("label");
            if (!label.isEmpty()) {
                JsonValue player = action.get("playerId");
                String actor = player != null && player.isString() ? player.asString() : null;
                String target = action.get("target") instanceof JsonObject selection ? selection.getString("playerId", null) : null;
                action.add("description", logText.actionParts(label, actor, target));
            }
            JsonObject source = decision.get("logPresentation").asObject().get("action").asObject();
            JsonValue rerollSource = source.get("rerollSource");
            if (rerollSource != null) action.add("rerollSource", rerollSource);
        }
        return result;
    }

    private void normalizeOutcomes(JsonObject outcome, JsonObject view, MatchSides sides, LogText logText) {
        if (outcome.get("reportList") instanceof JsonObject list) for (JsonValue value : list.get("reports").asArray()) {
            JsonObject report = value.asObject();
            String side = sides.publicSide(report.getString("coach", null));
            if (side != null) report.add("side", side);
            codec.omittedReportFields().forEach(report::remove);
            for (String field : codec.teamFields()) if (report.get(field) != null)
                report.set(field, sides.publicTeamId(report.get(field), codec));
            for (String field : codec.teamListFields()) if (report.get(field) instanceof JsonArray oldIds) {
                JsonArray ids = new JsonArray();
                for (JsonValue id : oldIds) {
                    JsonValue normalized = sides.publicTeamId(id, codec);
                    if (!normalized.isNull()) ids.add(normalized);
                }
                report.set(field, ids);
            }
        }
        if (outcome.get("matchAnnouncements") instanceof JsonObject list) for (JsonValue value : list.get("events").asArray()) {
            JsonObject event = value.asObject();
            JsonValue reason = event.get("reason");
            if ("turnover".equals(event.getString("kind", null)) && reason != null && reason.isString())
                event.add("cause", logText.parts(reason.asString()));
            event.remove("reason").remove("headline");
            if (event.get("weather") instanceof JsonObject weather) weather.remove("headline").remove("reason");
            if (event.get("scorer") instanceof JsonObject scorer) {
                String side = event.getString("team", "");
                int number = scorer.getInt("number", -1);
                for (JsonValue entry : view.get("players").asArray()) {
                    JsonObject player = entry.asObject();
                    if (side.equals(player.getString("role", "")) && number == player.getInt("number", -2)) {
                        event.add("scorerId", player.get("id"));
                        break;
                    }
                }
            }
            event.remove("scorer");
        }
    }

    /** Keeps native wording. A name shared by several players need not identify a participant. */
    private static final class LogText {
        private final JsonArray players;

        LogText(JsonArray players) { this.players = players; }

        JsonArray actionParts(String text, String actor, String target) {
            Map<String, List<String>> participants = new LinkedHashMap<>();
            for (JsonValue value : players) {
                JsonObject player = value.asObject();
                String id = player.get("id").asString();
                if (!(id.equals(actor) || id.equals(target))) continue;
                String name = player.getString("name", "");
                if (name.isEmpty()) continue;
                if (id.equals(target)) participants.put(name, List.of(id));
                else participants.putIfAbsent(name, List.of(id));
            }
            return participants.isEmpty() ? parts(text) : parts(text, participants);
        }

        JsonArray parts(String text) {
            Map<String, List<String>> ids = new LinkedHashMap<>();
            for (JsonValue value : players) {
                JsonObject player = value.asObject();
                String name = player.getString("name", "");
                if (!name.isEmpty()) ids.computeIfAbsent(name, ignored -> new ArrayList<>()).add(player.get("id").asString());
            }
            return parts(text, ids);
        }

        private JsonArray parts(String text, Map<String, List<String>> ids) {
            if (ids.isEmpty()) return new JsonArray().add(text);
            String alternatives = ids.keySet().stream()
                .sorted((left, right) -> Integer.compare(right.length(), left.length()))
                .map(Pattern::quote).collect(Collectors.joining("|"));
            Pattern names = Pattern.compile("(?<![\\p{L}\\p{N}])(?:" + alternatives + ")(?![\\p{L}\\p{N}])");
            JsonArray parts = new JsonArray();
            var match = names.matcher(text);
            int start = 0;
            while (match.find()) {
                if (match.start() > start) parts.add(text.substring(start, match.start()));
                List<String> matches = ids.get(match.group());
                if (matches.size() == 1) parts.add(new JsonObject().add("playerId", matches.getFirst()));
                else {
                    JsonArray candidates = new JsonArray();
                    matches.forEach(candidates::add);
                    parts.add(new JsonObject().add("sameNamePlayerIds", candidates));
                }
                start = match.end();
            }
            if (start < text.length()) parts.add(text.substring(start));
            return parts;
        }
    }
}
