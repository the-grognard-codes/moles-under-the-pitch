package com.fumbbl.ffb.server.match;

import com.eclipsesource.json.JsonArray;
import com.eclipsesource.json.JsonObject;
import com.eclipsesource.json.JsonValue;

import java.util.HashMap;
import java.util.List;

/** Administrative closure from the independently versioned public projection and frozen identities. */
final class CompactRetainedConcession {
    private final JsonObject snapshot;
    private final MatchProvenance provenance;
    private final Format4Records format = new Format4Records();
    private final Format4Records.Baseline before;
    private final MatchDocument document;
    private final JsonObject board;

    CompactRetainedConcession(CompactMatchStore.State state, MatchDocument document, MatchRulesResolver resolver) {
        this.document = document;
        snapshot = new MatchJson().parse(state.snapshot(), CompactMatchWrite.SNAPSHOT_LIMIT, 96);
        try {
            // Checkpoint 3 predates the explicit record version and frozen provenance.
            if (snapshot.get("snapshotVersion").asInt() == 3 || snapshot.get("recordVersion").asInt() != MatchRecordHistory.VERSION)
                throw new MatchService.Failure("RECOVERY_UNSUPPORTED");
            provenance = new MatchProvenance(snapshot).writtenHere();
        } catch (MatchService.Failure failure) {
            throw failure;
        } catch (RuntimeException invalid) {
            throw new MatchService.Failure("RECOVERY_CORRUPT");
        }
        provenance.requireBinding(resolver.recordedDefinition(document), document);
        var canonical = new CanonicalJson();
        if (!canonical.encode(new MatchJson().frozenIdentity(document), CompactMatchWrite.SNAPSHOT_LIMIT)
            .equals(canonical.encode(snapshot.get("frozen"), CompactMatchWrite.SNAPSHOT_LIMIT)))
            throw new MatchService.Failure("RECOVERY_CORRUPT");
        before = format.restoreBaseline(snapshot.get("recordedView").asObject(), document.matchId,
            state.revision(), snapshot.get("lastRecordTime"));
        if (state.terminal() != "FULL_TIME".equals(before.view().getString("phase", null)))
            throw new MatchService.Failure("RECOVERY_CORRUPT");
        board = JsonObject.readFrom(before.view().toString()).add("projectionVersion", 4);
        if (board.get("ball") == null) board.add("ball", JsonValue.NULL);
        var names = new HashMap<String, String>();
        for (var member : List.of(document.home, document.away)) {
            FrozenTeam team = member.team;
            String fallback = "home".equals(member.role) ? "Home" : "Away";
            board.add(member.role + "TeamName", team.teamName.isEmpty() ? fallback : team.teamName);
            for (var player : team.players)
                names.put(team.sourceTeamId + ":" + player.id, player.playerName.isEmpty() ? player.id : player.playerName);
        }
        for (var entry : board.get("players").asArray()) {
            var player = entry.asObject();
            String id = player.get("id").asString();
            player.add("name", names.getOrDefault(id, id));
        }
    }

    void requireUnexpired(long now) {
        if (snapshot.get("failed").asBoolean()) throw new MatchService.Failure("RECOVERY_CORRUPT");
        if (snapshot.get("saveResumeEnabled").asBoolean()) {
            var retention = new SetupSession.SaveResumeState(snapshot.get("saveResume").asObject());
            var reaction = snapshot.get("reactiveDecision");
            long deadline = reaction == null ? -1 : reaction.asObject().get("expiresAt").asLong();
            if (retention.expired(document.computer != null, now, deadline))
                throw new MatchService.Failure("MATCH_ABANDONED");
        } else if (!snapshot.get("saveResume").isNull()) throw new MatchService.Failure("RECOVERY_CORRUPT");
    }

    JsonObject view(String role, int watermark) {
        return new PublicMatchView().recorded(board, role).add("chatWatermark", watermark);
    }

    CompactMatchWrite.Capture close(String role, JsonObject request, long now) {
        int revision = Math.incrementExact(before.view().get("revision").asInt());
        board.set("phase", "FULL_TIME").set("revision", revision).set("decisionKind", "none")
            .set("homeScore", "home".equals(role) ? 0 : Math.max(2, board.getInt("homeScore", 0)))
            .set("awayScore", "away".equals(role) ? 0 : Math.max(2, board.getInt("awayScore", 0)))
            .set("activePlayerId", JsonValue.NULL);
        for (String field : List.of("activePlayerAction", "blockContext", "passing", "kickPreview", "kickoff", "driveTracker"))
            board.remove(field);
        for (var entry : board.get("players").asArray()) entry.asObject().remove("limitedAction");
        var sides = new Format4Records.MatchSides(document.matchId,
            new Format4Records.NativeSide(document.home.team.sourceTeamId, document.home.owner),
            new Format4Records.NativeSide(document.away.team.sourceTeamId, document.away.owner));
        var captured = format.capture(before, board, now, "FULL_TIME", role, request, new JsonArray(), sides, new JsonArray());
        snapshot.set("retainedConcession", true).set("revision", revision).set("recordedView", captured.baseline().view())
            .set("lastRecordTime", captured.baseline().at());
        return new CompactMatchWrite.Capture(revision, 0, "[]", captured.encoded(), null);
    }

    MatchProvenance provenance() { return provenance; }

    String snapshot(CompactMatchWrite.History history) {
        snapshot.set("writerBuild", provenance.writerBuild()).set("historyBoundary", history.json());
        return new CanonicalJson().encode(snapshot, CompactMatchWrite.SNAPSHOT_LIMIT, 96,
            () -> new MatchService.Failure("RECOVERY_LIMIT"));
    }

    MatchRowSummary summary() {
        var computer = new ComputerOpponentService(null).member(document);
        return new MatchRowSummary(document.matchId, board.getInt("revision", -1), new LobbyScoreboard().scoreboard(board),
            computer == null ? null : computer.role, board.getString("actor", null), null, true, false, null, -1);
    }
}
