package com.fumbbl.ffb.server.match;

import com.fumbbl.ffb.ReRollSources;
import com.fumbbl.ffb.server.CoachParityVerifier;

import com.eclipsesource.json.JsonArray;
import com.eclipsesource.json.JsonObject;
import com.eclipsesource.json.JsonValue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class CompactCoachTranscriptTest {
    @Test
    void coachAndReplayPresentTheSameTextForRareFormat4RecordFacts(@TempDir Path scratch) throws Exception {
        try (var fixture = new BogrukEngineFixture("Human", "Orc", 43, true, BogrukEngineFixture.Mode.FORMAT4)) {
            var capture = fixture.session.engine().compactCapture();
            var codec = new Format4Json();
            var keyframe = codec.readKeyframe(capture.keyframe());
            var start = keyframe.get("view").asObject();
            var names = new JsonObject();
            for (var entry : fixture.session.engine().spectatorView().get("players").asArray()) {
                var player = entry.asObject();
                names.add(player.get("id").asString(), player.get("name"));
            }

            var roster = start.get("players").asArray();
            var player = roster.get(0).asObject();
            String raised = player.getString("id", null) + "R3R12";
            String rookie = fixture.document.home.team.sourceTeamId + "Riotous0";
            var players = new JsonArray(roster)
                .add(new JsonObject(player).set("id", raised).set("slot", 12).set("number", 12)
                    .set("offPitch", "pitch").set("x", 15).set("y", 7))
                .add(new JsonObject(player).set("id", rookie).set("slot", 13).set("number", 13)
                    .set("offPitch", "reserve").set("x", JsonValue.NULL).set("y", JsonValue.NULL));

            var kickoff = new JsonObject(start).set("revision", 1);
            var turnover = new JsonObject(kickoff).set("revision", 2).set("players", players);
            var reroll = new JsonObject(turnover).set("revision", 3);
            var touchdown = new JsonObject(reroll).set("revision", 4).set("homeScore", 1);
            var fullTime = new JsonObject(touchdown).set("revision", 5).set("phase", "FULL_TIME").set("decisionKind", "none");
            var rain = new JsonObject().add("code", "POURING_RAIN");
            var description = new JsonArray().add("Throw ").add(new JsonObject().add("playerId", raised))
                .add(" past ").add(new JsonObject().add("playerId", rookie));
            var cause = new JsonArray().add(new JsonObject().add("sameNamePlayerIds", new JsonArray().add("unknown").add(raised)))
                .add(" failed to land.");

            var records = new JsonArray().add(codec.readRecord(capture.record()).set("at", 0))
                .add(record("ACTION", start, kickoff, action("kick"),
                    event("kickoff").add("code", "WEATHER_CHANGE").add("weather", rain),
                    event("weather").add("code", "POURING_RAIN")))
                .add(record("ACTION", kickoff, turnover, action("throwTeamMate").add("description", description),
                    event("turnover").add("cause", cause)))
                .add(record("ACTION", turnover, reroll, action("reroll").add("rerollSource", ReRollSources.TEAM_RE_ROLL.getName()),
                    event("turnover")))
                .add(record("TOUCHDOWN", reroll, touchdown, action("endAction"),
                    event("touchdown").add("scorerId", raised), event("halfTime")))
                .add(record("FULL_TIME", touchdown, fullTime, action("endTurn"), event("fullTime").add("code", "WIN")));

            var history = mock(MatchRecordHistory.class);
            var rawPage = new JsonObject().add("total", records.size()).add("records", records).toString();
            when(history.recordPage(0, records.size())).thenAnswer(call -> JsonObject.readFrom(rawPage));
            when(history.keyframeAtOrBefore(0)).thenReturn(new MatchRecordHistory.Keyframe(0, start));
            var selection = fixture.server.rulesResolver().selection(fixture.document);
            var splash = fixture.server.presentation().bind(selection).splash();
            var coach = new CompactCoachTranscript(fixture.document, splash).page(history, 0, records.size(), () -> {});
            var replayNames = new JsonObject().add("homeName", fixture.document.home.team.teamName)
                .add("awayName", fixture.document.away.team.teamName).add("players", names)
                .add("announcements", splash.replayCatalogue()).add("turns", new JsonArray());
            var replay = new JsonObject().add("label", "Format-4 wording cases").add("history", replayNames)
                .add("records", records).add("keyframes", new JsonArray().add(keyframe)).add("coachRecords", coach.get("records"));
            new CoachParityVerifier().verify(new JsonObject().add("replay", replay), scratch);
        }
    }

    private JsonObject record(String kind, JsonObject before, JsonObject view, JsonObject action, JsonObject... announcements) {
        String matchId = view.getString("matchId", null);
        int revision = view.getInt("revision", -1);
        var decision = new JsonObject().add("operation", "action").add("logPresentation",
            new JsonObject().add("version", 1).add("action", action).add("movement", JsonValue.NULL));
        var events = new JsonArray();
        for (var event : announcements) events.add(event);
        var outcome = new JsonObject().add("commandNr", revision)
            .add("matchAnnouncements", new JsonObject().add("version", 1).add("events", events));
        return new JsonObject().add("formatVersion", 4).add("matchId", matchId).add("revision", revision).add("kind", kind)
            .add("actor", new JsonObject().add("side", "home").add("teamId", matchId + ":home")).add("at", revision)
            .add("decision", decision).add("outcomes", new JsonArray().add(outcome)).add("presentation", new JsonArray())
            .add("patch", new MatchViewPatch().between(before, view));
    }

    private JsonObject action(String kind) {
        return new JsonObject().add("kind", kind).add("playerId", JsonValue.NULL).add("target", JsonValue.NULL);
    }

    private JsonObject event(String kind) {
        return new JsonObject().add("kind", kind).add("team", "home");
    }
}
