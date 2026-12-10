package com.fumbbl.ffb.server.match;

import com.eclipsesource.json.JsonObject;
import com.eclipsesource.json.JsonValue;

import java.sql.SQLException;
import java.util.Arrays;
import java.util.HashSet;

/** Participant-only result, turn index and legacy single-event reads. */
public final class MatchResultJson {
    public JsonObject handle(MatchService matches, String owner, JsonObject request) {
        return handle(matches, null, owner, request);
    }

    public JsonObject handle(MatchService matches, SetupApplication setup, String owner, JsonObject request) {
        String id = request.getString("requestId", null);
        try {
            if (owner == null) throw new MatchService.Failure("AUTHENTICATION_REQUIRED");
            if (matches == null) throw new MatchService.Failure("PERSISTENCE_FAILED");
            boolean replay = "replay".equals(request.getString("operation", null));
            boolean includeHistory = request.get("includeHistory") != null;
            String[] fields = replay
                ? new String[] { "version", "type", "requestId", "operation", "matchId", "index" }
                : includeHistory ? new String[] { "version", "type", "requestId", "operation", "matchId", "includeHistory" }
                : new String[] { "version", "type", "requestId", "operation", "matchId" };
            if (request.size() != fields.length || !new HashSet<>(request.names()).equals(new HashSet<>(Arrays.asList(fields)))
                || request.getInt("version", -1) != 1 || !"matchResult".equals(request.getString("type", null))
                || id == null || !id.matches("[A-Za-z0-9_-]{1,100}")
                || (includeHistory && !request.get("includeHistory").equals(JsonValue.TRUE))
                || (!replay && !"load".equals(request.getString("operation", null)))) throw new IllegalArgumentException();
            String matchId = request.get("matchId").asString();
            if (setup != null && (!replay || setup.compactOnly())) {
                JsonObject compact = setup.compactResult(owner, matchId);
                if (compact != null) {
                    if (replay) throw new MatchService.Failure("REPLAY_UNSUPPORTED");
                    JsonObject reply = response(id, "ACCEPTED", compact.get("result"), JsonValue.NULL);
                    return includeHistory ? reply.add("history", compact.get("history")) : reply;
                }
            }
            MatchHistory history = matches.resultHistory(owner, matchId);
            JsonValue event = JsonValue.NULL;
            if (replay) {
                JsonObject entry = history.replayEvent(request.get("index").asInt());
                event = new PublicMatchFields().scalars(entry, "revision", "kind")
                    .add("state", new PublicMatchView().recorded(entry.get("state").asObject(), "home"));
            }
            JsonObject metadata = history.resultMetadata();
            JsonObject result = response(id, "ACCEPTED", metadata, event);
            if (includeHistory && metadata.getInt("formatVersion", 1) >= 2) {
                MatchTurnIndex turns = new MatchTurnIndex();
                history.turnIndex().forEach(turns::add);
                JsonObject start = history.keyframeAtOrBefore(0).state();
                result.add("history", new JsonObject().add("turns", turns.json())
                    .add("homeName", start.getString("homeTeamName", ""))
                    .add("awayName", start.getString("awayTeamName", "")));
            }
            return result;
        } catch (MatchService.Failure failure) { return response(id, failure.code, JsonValue.NULL, JsonValue.NULL); }
        catch (SQLException failure) {
            new MatchPersistenceLog().rejected("result-load", request.getString("matchId", null), id, failure);
            return response(id, "PERSISTENCE_FAILED", JsonValue.NULL, JsonValue.NULL);
        }
        catch (RuntimeException failure) { return response(id, "INVALID_REQUEST", JsonValue.NULL, JsonValue.NULL); }
    }

    private JsonObject response(String id, String code, JsonValue result, JsonValue event) {
        return new JsonObject().add("version", 1).add("type", "matchResult").add("requestId", id)
            .add("code", code).add("result", result).add("event", event);
    }
}
