package com.fumbbl.ffb.server.match;

import com.fumbbl.ffb.FieldCoordinate;
import com.fumbbl.ffb.PlayerState;
import com.fumbbl.ffb.TurnMode;
import com.fumbbl.ffb.model.Game;
import com.fumbbl.ffb.model.Player;
import com.fumbbl.ffb.server.GameState;
import com.fumbbl.ffb.util.UtilBox;

import com.eclipsesource.json.JsonArray;
import com.eclipsesource.json.JsonObject;
import org.junit.jupiter.api.Test;

import static com.fumbbl.ffb.server.match.MatchTurnFixture.chooseReroll;
import static com.fumbbl.ffb.server.match.MatchTurnFixture.clearBlockPreviewKickoffEffects;
import static com.fumbbl.ffb.server.match.MatchTurnFixture.forceGeneralRolls;
import static com.fumbbl.ffb.server.match.MatchTurnFixture.hasAction;
import static com.fumbbl.ffb.server.match.MatchTurnFixture.nativeState;
import static com.fumbbl.ffb.server.match.MatchTurnFixture.place;
import static com.fumbbl.ffb.server.match.MatchTurnFixture.points;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BlitzActionTest {
    @Test void homeCanEndKickoffBlitzWithoutReachableTarget() throws Exception {
        blitzTargetSelection(TurnMode.BLITZ, true, false);
    }

    @Test void awayCanEndKickoffBlitzWithoutReachableTarget() throws Exception {
        blitzTargetSelection(TurnMode.BLITZ, false, false);
    }

    @Test void kickoffBlitzWithReachableTargetContinuesIntoMovement() throws Exception {
        blitzTargetSelection(TurnMode.BLITZ, true, true);
    }

    @Test void lastActivePlayerCanEndRegularBlitzWithoutReachableTarget() throws Exception {
        blitzTargetSelection(TurnMode.REGULAR, false, false);
    }

    private void blitzTargetSelection(TurnMode mode, boolean home, boolean reachable) throws Exception {
        MatchTurnFixture fixture = new MatchTurnFixture();
        fixture.advanceToTurn();
        Game game = nativeState(fixture.session).getGame();
        game.setHomePlaying(home);
        game.setTurnMode(mode);
        game.getTurnData().setBlitzUsed(false);
        Player<?> blitzer = game.getActingTeam().getPlayers()[0];
        Player<?> opponent = game.getOtherTeam(game.getActingTeam()).getPlayers()[0];
        UtilBox.putAllPlayersIntoBox(game);
        place(game, blitzer, home ? 10 : 15, 7, PlayerState.STANDING);
        place(game, opponent, reachable ? 13 : home ? 24 : 1, 7, PlayerState.STANDING);
        game.getFieldModel().setBallCoordinate(new FieldCoordinate(7, 2));
        String role = home ? "home" : "away";
        JsonObject ready = fixture.session.reply("load", "ACCEPTED", false, role).get("state").asObject();
        JsonObject selecting = fixture.session.apply(role, fixture.request("action", "declare-blitz", ready)
            .add("actionId", ready.getInt("revision", -1) + ":blitz-" + blitzer.getId())).get("state").asObject();
        assertEquals("SELECT_BLITZ_TARGET", selecting.getString("turnMode", null));
        assertEquals(reachable, hasAction(selecting, "blitzTarget"));
        assertEquals(!reachable, hasAction(selecting, "endAction"));
        String action = reachable ? "target-" + opponent.getId() : "end-action";
        JsonObject after = fixture.session.apply(role, fixture.request("action", "resolve-blitz", selecting)
            .add("actionId", selecting.getInt("revision", -1) + ":" + action)).get("state").asObject();
        assertEquals(mode.name(), after.getString("turnMode", null));
        assertTrue(game.getTurnData().isBlitzUsed());
        if (reachable) {
            assertEquals(opponent.getId(), game.getFieldModel().getTargetSelectionState().getSelectedPlayerId());
            assertTrue(hasAction(after, "move"));
        } else {
            assertFalse(game.getFieldModel().getPlayerState(blitzer).isActive());
            assertTrue(hasAction(after, "endTurn"));
        }
    }

    @Test void pausedBlitzRetainsSelectedTargetAcrossRecoveryAndStopsAfterDeclinedReroll() throws Exception {
        MatchTurnFixture fixture = new MatchTurnFixture(1);
        JsonObject ready = fixture.advanceToTurn();
        String role = ready.getString("actor", null);
        GameState state = nativeState(fixture.session);
        Game game = state.getGame();
        Player<?> blitzer = game.getActingTeam().getPlayers()[1];
        Player<?> target = game.getOtherTeam(game.getActingTeam()).getPlayers()[1];
        clearBlockPreviewKickoffEffects(state);
        UtilBox.putAllPlayersIntoBox(game);
        place(game, blitzer, 4, 7, PlayerState.STANDING);
        place(game, target, 12, 7, PlayerState.STANDING);
        game.getFieldModel().setBallCoordinate(new FieldCoordinate(1, 14));
        game.getFieldModel().setBallMoving(true);
        String playerId = blitzer.getId(), targetId = target.getId();
        // The blitzer must rush to reach the square adjacent to the target.
        JsonArray waypoints = points(11, 7);
        JsonObject plan = fixture.session.movementPreview(role, ready.getInt("revision", -1), playerId, "blitz", targetId, waypoints);
        assertTrue(plan.get("route").asObject().get("steps").asArray().values().stream()
            .anyMatch(step -> step.asObject().getInt("rush", -1) > 0), plan.toString());
        forceGeneralRolls(fixture.session, 1, 6, 6, 6, 6, 6);
        JsonObject request = fixture.request("movement", "prompted-blitz", ready)
            .add("playerId", playerId).add("kind", "blitz").add("targetPlayerId", targetId)
            .add("waypoints", plan.get("waypoints"));
        JsonObject paused = fixture.session.apply(role, request).get("state").asObject();
        assertTrue(hasAction(paused, "reroll"), paused.toString());
        JsonObject saved = JsonObject.readFrom(fixture.session.snapshot());
        assertTrue(saved.get("pendingRoute").asObject().getBoolean("targetSelected", false));
        assertTrue(fixture.session.apply(role, request).getBoolean("duplicate", false));
        String checkpoint = fixture.session.snapshot();
        CompactSessionFixture declined = fixture.session.restore(checkpoint);
        JsonObject decline = chooseReroll(declined, role, paused, "none");
        assertTrue(!hasAction(decline, "blockDie"), decline.toString());
        assertTrue(JsonObject.readFrom(declined.snapshot()).get("pendingRoute").isNull());
        CompactSessionFixture resumed = fixture.session.restore(checkpoint);
        assertTrue(resumed.apply(role, request).getBoolean("duplicate", false));
        JsonObject continued = chooseReroll(resumed, role, paused, "team");
        assertTrue(hasAction(continued, "blockDie") || continued.get("actions").asArray().toString().contains("block-reroll"),
            continued.toString());
        assertEquals("Blocked", fixture.player(continued, targetId).getString("status", null));
        assertTrue(JsonObject.readFrom(resumed.snapshot()).get("pendingRoute").isNull());
        assertTrue(resumed.apply(role, request).getBoolean("duplicate", false));
    }
}
