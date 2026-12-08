package com.fumbbl.ffb.server.match;

import com.fumbbl.ffb.server.match.bb2025.MatchSplashRules;

import com.eclipsesource.json.JsonArray;
import com.eclipsesource.json.JsonObject;
import com.eclipsesource.json.JsonValue;

import java.sql.SQLException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Adapts committed public records to the negotiated coach protocol for both delivery and repair. */
final class CompactCoachTranscript {
    private final Map<String, String> names = new HashMap<>();
    private final String home;
    private final String away;
    private final JsonObject catalogue = new MatchSplashRules().replayCatalogue();

    CompactCoachTranscript(MatchDocument document) {
        home = document.home.team.teamName.isEmpty() ? "Home" : document.home.team.teamName;
        away = document.away.team.teamName.isEmpty() ? "Away" : document.away.team.teamName;
        for (var team : List.of(document.home.team, document.away.team)) for (var player : team.players)
            names.put(team.sourceTeamId + ":" + player.id, player.playerName.isEmpty() ? player.id : player.playerName);
    }

    private String name(String id) {
        String source = id;
        while (!names.containsKey(source) && source.matches(".+R[1-9][0-9]*$"))
            source = source.substring(0, source.lastIndexOf('R'));
        if (names.containsKey(source)) return names.get(source);
        if (source.matches(".*Riotous(0|[1-9][0-9]*)$"))
            return "RiotousRookie #" + source.substring(source.lastIndexOf("Riotous") + 7);
        return id;
    }

    CoachChange change(JsonObject source, JsonObject view) {
        var state = board(view);
        var patch = source.get("patch").asObject();
        patch.set("players", namedPlayers(patch));
        var removed = new JsonArray();
        for (var section : patch.get("removeSections").asArray()) {
            if ("ball".equals(section.asString())) patch.get("sections").asObject().add("ball", JsonValue.NULL);
            else removed.add(section);
        }
        patch.set("removeSections", removed);
        return new CoachChange(record(source, state).remove("state").add("patch", patch), state);
    }

    private JsonArray namedPlayers(JsonObject view) {
        JsonArray roster = new JsonArray();
        for (var entry : view.get("players").asArray()) {
            var player = entry.asObject();
            roster.add(new JsonObject(player).add("name", name(player.get("id").asString())));
        }
        return roster;
    }

    private JsonObject board(JsonObject view) {
        var state = new JsonObject(view).set("players", namedPlayers(view)).add("projectionVersion", 4)
            .add("homeTeamName", home).add("awayTeamName", away)
            .add("callerRole", "home").add("actions", new JsonArray()).add("prompt", JsonValue.NULL);
        if (state.get("ball") == null) state.add("ball", JsonValue.NULL);
        return state;
    }

    private JsonObject record(JsonObject record, JsonObject state) {
        int revision = record.get("revision").asInt();
        var decision = record.get("decision");
        if (decision instanceof JsonObject accepted && accepted.get("logPresentation") instanceof JsonObject log
            && log.get("action") instanceof JsonObject action) {
            String label = words(action.get("description"));
            if (label.isEmpty()) {
                JsonValue reroll = action.get("rerollSource");
                String kind = action.getString("kind", "");
                if (reroll != null && reroll.isString()) label = "Reroll with " + reroll.asString();
                else if ("endAction".equals(kind)) label = "End player action";
                else {
                    String words = kind.replaceAll("([a-z])([A-Z])", "$1 $2").toLowerCase(java.util.Locale.ROOT);
                    label = Character.toUpperCase(words.charAt(0)) + words.substring(1);
                }
            }
            action.remove("description").remove("rerollSource").add("label", label);
        }
        for (var entry : record.get("outcomes").asArray()) {
            if (entry.asObject().get("matchAnnouncements") instanceof JsonObject announcements)
                for (var event : announcements.get("events").asArray()) announcement(event.asObject(), state);
        }
        return new JsonObject().add("index", revision).add("revision", revision).add("at", record.get("at"))
            .add("kind", record.get("kind")).add("actor", record.get("actor") instanceof JsonObject actor ? actor.get("side").asString() : "system")
            .add("decision", decision).add("native", record.get("outcomes")).add("presentation", record.get("presentation"))
            .add("state", state);
    }

    private String words(JsonValue description) {
        StringBuilder result = new StringBuilder();
        if (description instanceof JsonArray parts) for (var part : parts) {
            if (part.isString()) result.append(part.asString());
            else if (part.asObject().get("playerId") != null) result.append(name(part.asObject().get("playerId").asString()));
            else {
                var candidates = part.asObject().get("sameNamePlayerIds").asArray();
                String resolved = candidates.get(0).asString();
                for (var candidate : candidates) {
                    String id = candidate.asString();
                    if (!id.equals(name(id))) {
                        resolved = name(id);
                        break;
                    }
                }
                result.append(resolved);
            }
        }
        return result.toString();
    }

    private void announcement(JsonObject event, JsonObject state) {
        String kind = event.get("kind").asString();
        String score = home + " " + state.get("homeScore") + " – " + state.get("awayScore") + " " + away;
        event.set("reason", JsonValue.NULL);
        if (event.get("team") == null) event.add("team", state.get("actor"));
        if (event.get("turn") == null) event.add("turn", state.get("turn"));
        if (event.get("half") == null) event.add("half", state.get("half"));
        switch (kind) {
            case "turnover" -> {
                String reason = words(event.get("cause"));
                event.remove("cause").set("reason", reason.isEmpty() ? "A rules-triggered turnover ended the turn." : reason);
            }
            case "touchdown", "halfTime" -> {
                event.set("reason", score);
                if (event.get("scorerId") != null) {
                    for (var player : state.get("players").asArray()) if (player.asObject().get("id").equals(event.get("scorerId")))
                        event.add("scorer", new JsonObject().add("name", player.asObject().get("name")).add("number", player.asObject().get("number")));
                    event.remove("scorerId");
                }
            }
            case "fullTime" -> {
                String code = event.get("code").asString();
                String winner = "DRAW".equals(code) ? "DRAW" : ("home".equals(event.get("team").asString()) ? home : away) + " wins";
                event.add("headline", "CONCEDED".equals(code) ? "MATCH CONCEDED" : "END OF MATCH").set("reason", score + " — " + winner);
            }
            case "kickoff", "weather" -> {
                describe(event, kind);
                if ("kickoff".equals(kind) && event.get("teamSpecific") == null) event.add("teamSpecific", false);
                if (event.get("weather") instanceof JsonObject weather) describe(weather, "weather");
            }
            default -> { }
        }
    }

    private void describe(JsonObject event, String kind) {
        var details = catalogue.get(kind).asObject().get(event.get("code").asString()).asObject();
        event.set("headline", details.get("headline")).set("reason", details.get("reason"));
    }

    JsonObject page(MatchRecordHistory history, int from, int limit, SetupApplication.HistoryReadAccess access) throws SQLException {
        // The requested record owns its outcomes, even when it coincides with the keyframe.
        access.check();
        var wanted = history.recordPage(from, limit);
        var records = new JsonArray();
        if (!wanted.get("records").asArray().isEmpty()) {
            access.check();
            var frame = history.keyframeAtOrBefore(from);
            JsonObject view = frame.state();
            var patches = new MatchViewPatch();
            for (int cursor = frame.revision() + 1; cursor < from;) {
                access.check();
                var page = history.recordPage(cursor, Math.min(8, from - cursor));
                for (var item : page.get("records").asArray()) view = patches.apply(view, item.asObject());
                cursor = page.get("next").asInt();
            }
            long bytes = 0;
            for (var item : wanted.get("records").asArray()) {
                var source = item.asObject();
                if (source.get("revision").asInt() != frame.revision()) view = patches.apply(view, source);
                var entry = record(source, board(view));
                bytes += new Utf8Size().bytes(entry.toString());
                if (!records.isEmpty() && bytes > 512 * 1024) break;
                records.add(entry);
            }
        }
        access.check();
        return new JsonObject().add("formatVersion", 2).add("from", from).add("next", from + records.size())
            .add("total", wanted.get("total")).add("records", records);
    }
}
