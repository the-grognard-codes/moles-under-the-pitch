package com.fumbbl.ffb.server.match;

import com.eclipsesource.json.JsonArray;
import com.eclipsesource.json.JsonObject;
import com.eclipsesource.json.JsonValue;

import java.util.Arrays;

/** Administrative closure of an incompatible engine; the retained native checkpoint is never interpreted or changed. */
final class RetainedConcession {
    private final JsonObject payload;
    private final MatchDocument document;

    RetainedConcession(RecoveryRepository.Record record, MatchDocument document) {
        this.document = document;
        try {
            JsonObject envelope = JsonObject.readFrom(record.json);
            payload = envelope.get("payload").asObject();
            JsonObject frozen = new MatchJson().frozenIdentity(document);
            if (envelope.size() != 2 || !new JsonDigest().sha256(payload).equals(envelope.getString("sha256", null))
                || !document.matchId.equals(payload.getString("matchId", null))
                || !canonical(frozen).equals(canonical(payload.get("frozen").asObject())))
                throw new IllegalArgumentException();
        } catch (RuntimeException invalid) { throw new MatchService.Failure("RECOVERY_CORRUPT"); }
    }

    boolean closed() { return payload.get("concession") != null; }

    boolean unsupported() {
        int version = payload.getInt("recoveryVersion", -1);
        String runtime = payload.getString("runtimeVersion", "");
        return version != SetupSession.STAGED_RECOVERY_VERSION || !SetupSession.STAGED_RUNTIME.equals(runtime)
            || !CompletedMatch.ENGINE_VERSION.equals(payload.getString("engineVersion", null))
            || payload.getInt("replayVersion", -1) != 2;
    }

    JsonObject view(String role) {
        JsonObject view;
        if (closed()) {
            view = new ArtifactMatchHistory(completed()).finalState();
        } else view = JsonObject.readFrom(payload.get("homeView").toString());
        return new PublicMatchView().recorded(view, role);
    }

    boolean close(String role, JsonObject request, long now) {
        if (closed()) return true;
        boolean accepted = false;
        for (JsonValue value : payload.get("history").asArray()) {
            JsonObject prior = value.asObject();
            if (!(role + "\n" + request.getString("requestId", "")).equals(prior.getString("key", null))) continue;
            if (!canonical(request).equals(prior.getString("fingerprint", null))) throw new MatchService.Failure("REQUEST_ID_REUSED");
            accepted = "ACCEPTED".equals(prior.getString("code", null)) && payload.getBoolean("pendingTerminal", false);
            if (!accepted) throw new MatchService.Failure("REQUEST_ID_REUSED");
        }
        int revision = payload.getInt("revision", -1);
        if (!accepted && request.getInt("expectedRevision", -1) != revision) throw new MatchService.Failure("STALE_REVISION");
        JsonArray events = JsonArray.readFrom(payload.get("eventsJson").asString());
        if (revision < 0 || revision > 8192 || !accepted && revision == 8192 || events.size() != revision + 1)
            throw new MatchService.Failure("RECOVERY_CORRUPT");
        JsonObject terminal = view("home");
        if (!accepted) {
          terminal.set("phase", "FULL_TIME").set("revision", revision + 1)
            .set("activePlayerId", JsonValue.NULL).set("homeScore", "home".equals(role) ? 0 : Math.max(2, view("home").getInt("homeScore", 0)))
            .set("awayScore", "away".equals(role) ? 0 : Math.max(2, view("home").getInt("awayScore", 0)));
          if (terminal.get("decisionKind") != null) terminal.set("decisionKind", "none");
          for (String field : Arrays.asList("passing", "blockPreview", "kickoff", "driveTracker", "playerActionMenu", "kickPreview", "activePlayerAction")) terminal.remove(field);
          for (JsonValue player : terminal.get("players").asArray()) player.asObject().remove("limitedAction");
          events.add(new JsonObject().add("revision", revision + 1).add("kind", "FULL_TIME").add("state", terminal));
        }
        boolean transcript = payload.get("transcript") != null;
        boolean chat = transcript && payload.get("chat") != null;
        JsonObject result = new JsonObject().add("formatVersion", chat ? 3 : transcript ? 2 : 1)
            .add("engineVersion", CompletedMatch.ENGINE_VERSION).add("ruleset", document.home.team.ruleset)
            .add("catalogVersion", document.home.team.catalogVersion).add("presetId", document.home.team.presetId)
            .add("presetVersion", document.home.team.presetVersion).add("matchId", document.matchId)
            .add("homeScore", terminal.get("homeScore")).add("awayScore", terminal.get("awayScore"))
            .add("finalRevision", accepted ? revision : revision + 1).add("events", events);
        if (transcript) {
            MatchTranscript history = new MatchTranscript(payload.get("transcript").asObject());
            if (!accepted) history.append(revision + 1, "FULL_TIME", role, Math.max(now, history.lastTime()), request, new JsonArray(), terminal, history.nativeCursor());
            result.add("transcript", history.json());
        }
        if (chat) result.add("chat", payload.get("chat"));
        CompletedMatch completed = new CompletedMatch(result, document);
        payload.add("concession", new JsonObject().add("role", role).add("request", canonical(request)).add("completion", JsonObject.readFrom(completed.json())));
        return accepted;
    }

    MatchRowSummary summary() {
        JsonObject completion = payload.get("concession").asObject().get("completion").asObject();
        JsonArray events = completion.get("events").asArray();
        JsonObject terminal = events.get(events.size() - 1).asObject().get("state").asObject();
        var computer = new ComputerOpponentService(null).member(document);
        return new MatchRowSummary(document.matchId, completion.get("finalRevision").asInt(), new LobbyScoreboard().scoreboard(terminal),
            computer == null ? null : computer.role, terminal.get("actor").asString(), null, true, false, null, -1);
    }

    boolean duplicate(String role, JsonObject request) {
        JsonObject closure = payload.get("concession").asObject();
        JsonObject original = JsonObject.readFrom(closure.getString("request", ""));
        if (role.equals(closure.getString("role", null)) && request.get("requestId").equals(original.get("requestId"))) {
            if (!canonical(request).equals(canonical(original))) throw new MatchService.Failure("REQUEST_ID_REUSED");
            return true;
        }
        throw new MatchService.Failure("MATCH_COMPLETED");
    }

    CompletedMatch completed() { return new CompletedMatch(payload.get("concession").asObject().get("completion").asObject(), document); }
    String artifact() { return new JsonObject().add("payload", payload).add("sha256", new JsonDigest().sha256(payload)).toString(); }
    private String canonical(JsonObject value) { return new CompletedMatch(value).json(); }
}
