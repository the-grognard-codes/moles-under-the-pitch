package com.fumbbl.ffb.server.match;

import com.fumbbl.ffb.PlayerAction;
import com.fumbbl.ffb.PlayerState;
import com.fumbbl.ffb.TurnMode;
import com.fumbbl.ffb.model.Game;
import com.fumbbl.ffb.model.Player;
import com.fumbbl.ffb.util.UtilBox;

import com.eclipsesource.json.JsonObject;
import org.junit.jupiter.api.Test;

import static com.fumbbl.ffb.server.match.MatchTurnFixture.nativeState;
import static com.fumbbl.ffb.server.match.MatchTurnFixture.place;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ThreatGuidanceTest {
    @Test void liveThreatGuidanceOnlyDecoratesCurrentCoachPlayState() {
        MatchTurnFixture fixture = new MatchTurnFixture();
        JsonObject view = fixture.advanceToTurn();
        String role = view.getString("actor", null);
        String checkpoint = fixture.session.snapshot();
        assertTrue(view.get("threats") == null);
        JsonObject live = fixture.session.decorateSaveResumeState(JsonObject.readFrom(view.toString()));
        assertEquals(1, live.get("threats").asObject().getInt("version", -1));
        assertTrue(live.get("threats").asObject().get("eligiblePlayerIds").asArray().size() > 0);

        JsonObject stale = JsonObject.readFrom(view.toString());
        stale.set("revision", view.getInt("revision", -1) - 1);
        assertTrue(fixture.session.decorateSaveResumeState(stale).get("threats") == null);
        JsonObject spectator = JsonObject.readFrom(view.toString());
        spectator.set("callerRole", "spectator");
        assertTrue(fixture.session.decorateSaveResumeState(spectator).get("threats") == null);
        JsonObject reaction = JsonObject.readFrom(view.toString());
        reaction.set("actor", "home".equals(role) ? "away" : "home");
        assertTrue(fixture.session.decorateSaveResumeState(reaction).get("threats") == null);
        JsonObject legacy = JsonObject.readFrom(view.toString());
        legacy.set("projectionVersion", 3);
        assertTrue(fixture.session.decorateSaveResumeState(legacy).get("threats") == null);
        JsonObject setup = JsonObject.readFrom(view.toString());
        setup.set("phase", "SETUP");
        assertTrue(fixture.session.decorateSaveResumeState(setup).get("threats") == null);
        assertEquals(checkpoint, fixture.session.snapshot());
        assertTrue(fixture.session.reply("load", "ACCEPTED", false, role).get("state").asObject().get("threats") == null);

        JsonObject proposed = fixture.session.saveResume(role, fixture.request("saveRequest", "pause", view), 1000);
        String proposalId = fixture.session.decorateSaveResume(proposed).get("state").asObject()
            .get("saveResume").asObject().getString("proposalId", null);
        fixture.session.saveResume("home".equals(role) ? "away" : "home",
            fixture.request("saveAccept", "pause-accept", view).add("proposalId", proposalId), 1001);
        assertTrue(fixture.session.decorateSaveResumeState(JsonObject.readFrom(view.toString())).get("threats") == null);
    }

    @Test void specialTurnForecastsAreBoundedAndOtherModesGiveNoGuidance() throws Exception {
        MatchTurnFixture fixture = new MatchTurnFixture();
        JsonObject view = fixture.advanceToTurn();
        String role = view.getString("actor", null);
        String otherRole = "home".equals(role) ? "away" : "home";
        int revision = view.getInt("revision", -1);
        Game game = nativeState(fixture.session).getGame();
        Player<?> activePlayer = game.getActingTeam().getPlayers()[0];
        Player<?> inactivePlayer = game.getOtherTeam(game.getActingTeam()).getPlayers()[0];
        // This tests turn-mode allowances, independently of random kickoff injuries.
        UtilBox.putAllPlayersIntoBox(game);
        place(game, activePlayer, 7, 7, PlayerState.STANDING);
        place(game, inactivePlayer, 20, 7, PlayerState.STANDING);
        String activeId = activePlayer.getId(), inactiveId = inactivePlayer.getId();
        JsonObject regularInactive = fixture.session.movementRange(role, revision, inactiveId);
        assertTrue(regularInactive.getInt("remaining", -1) > 2);
        game.getActingPlayer().setPlayerId(activeId);
        game.getActingPlayer().setPlayerAction(PlayerAction.MOVE);
        game.getActingPlayer().setCurrentMove(1);
        for (TurnMode mode : new TurnMode[] { TurnMode.KICKOFF_RETURN, TurnMode.PASS_BLOCK }) {
            game.setTurnMode(mode);
            String checkpoint = fixture.session.snapshot();
            JsonObject active = fixture.session.movementRange(otherRole, revision, activeId);
            JsonObject inactive = fixture.session.movementRange(role, revision, inactiveId);
            assertEquals(2, active.getInt("remaining", -1));
            assertEquals(2, active.getInt("normalRemaining", -1));
            assertEquals(active.get("normal").toString(), active.get("full").toString());
            assertEquals(regularInactive.getInt("remaining", -1), inactive.getInt("remaining", -1));
            assertEquals(regularInactive.getInt("normalRemaining", -1), inactive.getInt("normalRemaining", -1));
            assertEquals(checkpoint, fixture.session.snapshot());
            game.getActingPlayer().setPlayerAction(PlayerAction.STAND_UP);
            assertEquals(0, fixture.session.movementRange(role, revision, activeId).get("full").asArray().size());
            game.getActingPlayer().setPlayerAction(PlayerAction.MOVE);
        }
        game.setTurnMode(TurnMode.SETUP);
        assertEquals(0, fixture.session.movementRange(role, revision, activeId).get("full").asArray().size());
        assertEquals(0, fixture.session.movementRange(otherRole, revision, inactiveId).get("full").asArray().size());
    }
}
