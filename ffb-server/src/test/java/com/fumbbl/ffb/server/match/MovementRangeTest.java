package com.fumbbl.ffb.server.match;

import com.fumbbl.ffb.FieldCoordinate;
import com.fumbbl.ffb.PlayerAction;
import com.fumbbl.ffb.PlayerState;
import com.fumbbl.ffb.kickoff.bb2025.KickoffResult;
import com.fumbbl.ffb.model.ActingPlayer;
import com.fumbbl.ffb.model.Game;
import com.fumbbl.ffb.model.Player;
import com.fumbbl.ffb.server.GameState;
import com.fumbbl.ffb.util.UtilBox;

import com.eclipsesource.json.JsonArray;
import com.eclipsesource.json.JsonObject;
import com.eclipsesource.json.JsonValue;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;

import static com.fumbbl.ffb.server.match.MatchTurnFixture.blockStarted;
import static com.fumbbl.ffb.server.match.MatchTurnFixture.forceBlockRolls;
import static com.fumbbl.ffb.server.match.MatchTurnFixture.nativeState;
import static com.fumbbl.ffb.server.match.MatchTurnFixture.offered;
import static com.fumbbl.ffb.server.match.MatchTurnFixture.place;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MovementRangeTest {
    @Test void activeStandingUpActionKeepsProneRangeAndSpentStandingBudget() throws Exception {
        MatchTurnFixture fixture = new MatchTurnFixture();
        JsonObject view = fixture.advanceToTurn();
        String role = view.getString("actor", null);
        String otherRole = "home".equals(role) ? "away" : "home";
        int revision = view.getInt("revision", -1);
        String playerId = null;
        for (JsonValue value : view.get("actions").asArray()) {
            JsonObject action = value.asObject();
            if ("select".equals(action.getString("kind", null))) {
                playerId = action.get("target").asObject().getString("playerId", null); break;
            }
        }
        Field stateField = SetupSession.class.getDeclaredField("state");
        stateField.setAccessible(true);
        Game game = ((GameState) stateField.get(fixture.session.engine())).getGame();
        Player<?> player = game.getPlayerById(playerId);
        game.getFieldModel().removeSkillEnhancements(player, KickoffResult.DODGY_SNACK.getName());
        assertEquals(6, player.getMovementWithModifiers(game), "Standing-up budget uses an unmodified lineman");
        game.getFieldModel().setPlayerState(player, new PlayerState(PlayerState.PRONE).changeActive(true));
        game.getActingPlayer().setPlayerId(playerId);
        game.getActingPlayer().setPlayerAction(PlayerAction.STAND_UP);
        String checkpoint = fixture.session.snapshot();
        JsonObject prone = fixture.session.movementRange(otherRole, revision, playerId);
        assertEquals(3, prone.getInt("normalRemaining", -1));
        assertEquals(5, prone.getInt("remaining", -1));
        assertEquals(prone.toString(), fixture.session.movementRange(role, revision, playerId).toString());
        assertEquals(checkpoint, fixture.session.snapshot());

        game.getFieldModel().setPlayerState(player, new PlayerState(PlayerState.STANDING).changeActive(true));
        game.getActingPlayer().setCurrentMove(3);
        JsonObject stood = fixture.session.movementRange(role, revision, playerId);
        assertEquals(3, stood.getInt("normalRemaining", -1));
        assertEquals(5, stood.getInt("remaining", -1));
    }

    @Test void activeAndInactiveTeamEligibilityUsesMatchTurnForEitherViewer() throws Exception {
        MatchTurnFixture fixture = new MatchTurnFixture();
        JsonObject view = fixture.advanceToTurn();
        String activeRole = view.getString("actor", null);
        String otherRole = "home".equals(activeRole) ? "away" : "home";
        int revision = view.getInt("revision", -1);
        String activeId = null, inactiveId = null;
        for (JsonValue value : view.get("players").asArray()) {
            JsonObject player = value.asObject();
            if (!"pitch".equals(player.getString("offPitch", null))) continue;
            if (activeRole.equals(player.getString("role", null)) && activeId == null)
                activeId = player.getString("id", null);
            if (otherRole.equals(player.getString("role", null)) && inactiveId == null)
                inactiveId = player.getString("id", null);
        }
        Field stateField = SetupSession.class.getDeclaredField("state");
        stateField.setAccessible(true);
        Game game = ((GameState) stateField.get(fixture.session.engine())).getGame();
        Player<?> active = game.getPlayerById(activeId), inactive = game.getPlayerById(inactiveId);
        game.getFieldModel().setPlayerState(active, new PlayerState(PlayerState.STANDING));
        game.getFieldModel().setPlayerState(inactive, new PlayerState(PlayerState.STANDING));
        String checkpoint = fixture.session.snapshot();
        JsonObject finished = fixture.session.movementRange(otherRole, revision, activeId);
        JsonObject forecast = fixture.session.movementRange(activeRole, revision, inactiveId);
        assertEquals(0, finished.get("full").asArray().size());
        assertTrue(forecast.get("full").asArray().size() > 0);
        assertEquals(forecast.toString(), fixture.session.movementRange(otherRole, revision, inactiveId).toString());
        assertEquals(checkpoint, fixture.session.snapshot());

        game.getFieldModel().setPlayerState(inactive, new PlayerState(PlayerState.STANDING).changeRooted(true));
        assertEquals(0, fixture.session.movementRange(activeRole, revision, inactiveId).get("full").asArray().size());
        game.getFieldModel().setPlayerState(inactive, new PlayerState(PlayerState.STUNNED));
        assertEquals(0, fixture.session.movementRange(otherRole, revision, inactiveId).get("full").asArray().size());
    }

    @Test void activePassMoverCanContinueWithACommittedMovementRoute() {
        MatchTurnFixture fixture = new MatchTurnFixture();
        JsonObject ready = fixture.advanceToTurn();
        String role = ready.getString("actor", null);
        JsonObject declaration = null;
        for (JsonValue value : ready.get("actions").asArray()) {
            if ("declarePass".equals(value.asObject().getString("kind", null))) {
                declaration = value.asObject(); break;
            }
        }
        assertTrue(declaration != null, ready.toString());
        String playerId = declaration.get("target").asObject().getString("playerId", null);
        JsonObject active = fixture.session.apply(role, fixture.request("action", "declare-pass", ready)
            .add("actionId", declaration.get("id"))).get("state").asObject();
        JsonObject offered = null;
        for (JsonValue value : active.get("actions").asArray()) {
            if ("move".equals(value.asObject().getString("kind", null))) {
                offered = value.asObject(); break;
            }
        }
        assertTrue(offered != null, active.toString());
        JsonObject destination = offered.get("target").asObject();
        JsonArray waypoints = new JsonArray().add(new JsonObject().add("x", destination.getInt("x", -1))
            .add("y", destination.getInt("y", -1)));
        JsonObject range = fixture.session.movementRange(role, active.getInt("revision", -1), playerId);
        assertTrue(range.getInt("remaining", -1) > 0);
        fixture.session.movementPreview(role, active.getInt("revision", -1), playerId, "move", null, waypoints);
        JsonObject accepted = fixture.session.apply(role, fixture.request("movement", "pass-move", active)
            .add("playerId", playerId).add("kind", "move").add("targetPlayerId", JsonValue.NULL)
            .add("waypoints", waypoints));
        assertEquals("ACCEPTED", accepted.getString("code", null));
        JsonObject moved = fixture.player(accepted.get("state").asObject(), playerId);
        assertEquals(destination.getInt("x", -1), moved.getInt("x", -1));
        assertEquals(destination.getInt("y", -1), moved.getInt("y", -1));
    }

    @Test void rangeReadsAreImmutableAndOneMovementDecisionDeclaresAndMovesWithDurableRetry() throws Exception {
        MatchTurnFixture fixture = new MatchTurnFixture();
        JsonObject state = fixture.advanceToTurn();
        String role = state.getString("actor", null);
        Game rangeGame = nativeState(fixture.session).getGame();
        Player<?> rangeOpponent = rangeGame.getOtherTeam(rangeGame.getActingTeam()).getPlayers()[0];
        // Range and retry assertions need movable players, regardless of kickoff casualties or positions.
        UtilBox.putAllPlayersIntoBox(rangeGame);
        place(rangeGame, rangeGame.getActingTeam().getPlayers()[0], 7, 7, PlayerState.STANDING);
        place(rangeGame, rangeOpponent, 20, 7, PlayerState.STANDING);
        rangeGame.getFieldModel().setBallCoordinate(new FieldCoordinate(1, 14));
        rangeGame.getFieldModel().setBallMoving(true);
        state = fixture.session.reply("load", "ACCEPTED", false, role).get("state").asObject();
        JsonObject selectable = null;
        JsonObject destination = null;
        int revision = state.getInt("revision", -1);
        for (JsonValue value : state.get("actions").asArray()) {
            JsonObject action = value.asObject();
            if (!"select".equals(action.getString("kind", null))) continue;
            String candidateId = action.get("target").asObject().getString("playerId", null);
            JsonObject candidateSource = fixture.player(state, candidateId);
            JsonObject candidateRange = fixture.session.movementRange(role, revision, candidateId);
            for (JsonValue squareValue : candidateRange.get("normal").asArray()) {
                JsonObject square = squareValue.asObject();
                if (Math.abs(square.getInt("x", -1) - candidateSource.getInt("x", -1)) > 1
                    || Math.abs(square.getInt("y", -1) - candidateSource.getInt("y", -1)) > 1) continue;
                JsonArray candidate = new JsonArray().add(new JsonObject().add("x", square.getInt("x", -1))
                    .add("y", square.getInt("y", -1)));
                JsonObject proposal = fixture.session.movementPreview(role, revision, candidateId, "move", null, candidate);
                if (safe(proposal.get("route").asObject().get("steps").asArray())) {
                    selectable = action; destination = square; break;
                }
            }
            if (selectable != null) break;
        }
        assertTrue(selectable != null, state.toString());
        String playerId = selectable.get("target").asObject().getString("playerId", null);
        assertTrue(playerId != null, selectable.toString());
        String checkpoint = fixture.session.snapshot();
        JsonObject own = fixture.session.movementRange(role, revision, playerId);
        JsonObject opponent = null;
        for (JsonValue value : state.get("players").asArray()) {
            JsonObject player = value.asObject();
            if (!role.equals(player.getString("role", null)) && "pitch".equals(player.getString("offPitch", null))) {
                opponent = player; break;
            }
        }
        assertTrue(opponent != null, state.toString());
        JsonObject other = fixture.session.movementRange(role, revision, opponent.getString("id", null));
        String offTurnRole = "home".equals(role) ? "away" : "home";
        JsonObject offTurnOwn = fixture.session.movementRange(offTurnRole, revision, opponent.getString("id", null));
        JsonObject offTurnActive = fixture.session.movementRange(offTurnRole, revision, playerId);
        assertEquals(2, own.getInt("rangeVersion", -1));
        assertEquals(2, other.getInt("rangeVersion", -1));
        assertEquals(other.getInt("remaining", -1), offTurnOwn.getInt("remaining", -1));
        assertEquals(other.get("normal").toString(), offTurnOwn.get("normal").toString());
        assertEquals(other.get("full").toString(), offTurnOwn.get("full").toString());
        assertEquals(own.toString(), offTurnActive.toString());
        assertTrue(offTurnOwn.get("full").asArray().size() > 0);
        assertEquals(checkpoint, fixture.session.snapshot());
        assertEquals(revision, fixture.session.spectatorView().getInt("revision", -1));

        assertTrue(destination != null, own.toString());
        JsonArray waypoints = new JsonArray().add(new JsonObject().add("x", destination.getInt("x", -1))
            .add("y", destination.getInt("y", -1)));
        JsonObject plan = fixture.session.movementPreview(role, revision, playerId, "move", null, waypoints);
        assertEquals(checkpoint, fixture.session.snapshot());
        assertEquals(1, plan.getInt("planVersion", -1));
        JsonObject request = fixture.request("movement", "move-once", state)
            .add("playerId", playerId).add("kind", "move").add("targetPlayerId", JsonValue.NULL)
            .add("waypoints", waypoints);
        JsonObject accepted = fixture.session.apply(role, request);
        assertEquals("ACCEPTED", accepted.getString("code", null));
        assertTrue(accepted.get("state").asObject().getInt("revision", -1) > revision);
        JsonObject moved = fixture.player(accepted.get("state").asObject(), playerId);
        assertEquals(destination.getInt("x", -1), moved.getInt("x", -1));
        assertEquals(destination.getInt("y", -1), moved.getInt("y", -1));
        JsonObject acceptedState = accepted.get("state").asObject();
        JsonObject postMoveRange = fixture.session.movementRange(role, acceptedState.getInt("revision", -1), playerId);
        assertEquals(destination.getInt("x", -1), postMoveRange.get("from").asObject().getInt("x", -1));
        assertEquals(destination.getInt("y", -1), postMoveRange.get("from").asObject().getInt("y", -1));
        assertEquals(own.getInt("remaining", -1) - 1, postMoveRange.getInt("remaining", -1));
        Field stateField = SetupSession.class.getDeclaredField("state");
        stateField.setAccessible(true);
        ActingPlayer nativeActor = ((GameState) stateField.get(fixture.session.engine())).getGame().getActingPlayer();
        nativeActor.setHeldInPlace(true);
        assertEquals(0, fixture.session.movementRange(offTurnRole, acceptedState.getInt("revision", -1), playerId)
            .get("full").asArray().size());
        nativeActor.setHeldInPlace(false);
        nativeActor.setJumping(true);
        assertTrue(fixture.session.movementRange(role, acceptedState.getInt("revision", -1), playerId)
            .get("full").asArray().size() > 0);
        nativeActor.setJumping(false);
        String opponentId = opponent.getString("id", null);
        assertThrows(MatchService.Failure.class, () -> fixture.session.movementPreview(role,
            acceptedState.getInt("revision", -1), playerId, "blitz", opponentId, new JsonArray()));
        assertTrue(fixture.session.apply(role, request).getBoolean("duplicate", false));
        CompactSessionFixture recovered = fixture.session.restart();
        assertTrue(recovered.apply(role, request).getBoolean("duplicate", false));

        MatchTurnFixture blitz = new MatchTurnFixture();
        JsonObject blitzReady = blitz.advanceToTurn();
        String blitzRole = blitzReady.getString("actor", null);
        JsonObject blitzPlan = null;
        String blitzPlayerId = null, targetId = null;
        for (JsonValue candidate : blitzReady.get("actions").asArray()) {
            JsonObject action = candidate.asObject();
            if (!"blitz".equals(action.getString("kind", null))) continue;
            String sourceId = action.get("target").asObject().getString("playerId", null);
            for (JsonValue entry : blitzReady.get("players").asArray()) {
                JsonObject player = entry.asObject();
                if (blitzRole.equals(player.getString("role", null)) || !"pitch".equals(player.getString("offPitch", null))) continue;
                try {
                    JsonObject proposal = blitz.session.movementPreview(blitzRole, blitzReady.getInt("revision", -1),
                        sourceId, "blitz", player.getString("id", null), new JsonArray());
                    if (blitzPlan == null || proposal.get("route").asObject().get("steps").asArray().size()
                        < blitzPlan.get("route").asObject().get("steps").asArray().size()) {
                        blitzPlan = proposal; blitzPlayerId = sourceId; targetId = player.getString("id", null);
                    }
                } catch (MatchService.Failure unavailable) { /* Another target may have a legal approach. */ }
            }
        }
        assertTrue(blitzPlan != null, blitzReady.toString());
        JsonObject blitzRequest = blitz.request("movement", "blitz-once", blitzReady)
            .add("playerId", blitzPlayerId).add("kind", "blitz").add("targetPlayerId", targetId)
            .add("waypoints", blitzPlan.get("waypoints"));
        forceBlockRolls(blitz.session);
        JsonObject blitzAccepted = blitz.session.apply(blitzRole, blitzRequest);
        assertEquals("ACCEPTED", blitzAccepted.getString("code", null));
        assertTrue(blitz.session.apply(blitzRole, blitzRequest).getBoolean("duplicate", false));
        CompactSessionFixture recoveredBlitz = blitz.session.restart();
        assertTrue(recoveredBlitz.apply(blitzRole, blitzRequest).getBoolean("duplicate", false));
        assertTrue(blockStarted(blitzAccepted.get("state").asObject(), targetId), blitzAccepted.toString());

        MatchTurnFixture distant = new MatchTurnFixture();
        JsonObject distantReady = distant.advanceToTurn();
        String distantRole = distantReady.getString("actor", null);
        JsonObject distantPlan = null;
        String distantPlayerId = null, distantTargetId = null;
        for (JsonValue candidate : distantReady.get("actions").asArray()) {
            JsonObject action = candidate.asObject();
            if (!"blitz".equals(action.getString("kind", null))) continue;
            String sourceId = action.get("target").asObject().getString("playerId", null);
            for (JsonValue entry : distantReady.get("players").asArray()) {
                JsonObject defender = entry.asObject();
                if (distantRole.equals(defender.getString("role", null)) || !"pitch".equals(defender.getString("offPitch", null))) continue;
                try {
                    JsonObject proposal = distant.session.movementPreview(distantRole, distantReady.getInt("revision", -1),
                        sourceId, "blitz", defender.getString("id", null), new JsonArray());
                    JsonArray steps = proposal.get("route").asObject().get("steps").asArray();
                    if (steps.size() != 2 || !safe(steps)) continue;
                    distantPlan = proposal; distantPlayerId = sourceId; distantTargetId = defender.getString("id", null);
                    break;
                } catch (MatchService.Failure unavailable) { /* Try another target. */ }
            }
            if (distantPlan != null) break;
        }
        assertTrue(distantPlan != null, distantReady.toString());
        JsonArray approachSteps = distantPlan.get("route").asObject().get("steps").asArray();
        JsonArray overlongApproach = new JsonArray();
        for (int index = 0; index < 4; index++) for (JsonValue step : approachSteps) {
            JsonObject square = step.asObject();
            overlongApproach.add(new JsonObject().add("x", square.getInt("x", -1)).add("y", square.getInt("y", -1)));
        }
        String beforeInvalid = distant.session.snapshot();
        String invalidMoverId = distantPlayerId, invalidTargetId = distantTargetId;
        assertEquals("NO_ROUTE", assertThrows(MatchService.Failure.class,
            () -> distant.session.movementPreview(distantRole, distantReady.getInt("revision", -1),
                invalidMoverId, "blitz", invalidTargetId, overlongApproach)).code);
        assertEquals(beforeInvalid, distant.session.snapshot());
        JsonObject distantRequest = distant.request("movement", "distant-blitz", distantReady)
            .add("playerId", distantPlayerId).add("kind", "blitz").add("targetPlayerId", distantTargetId)
            .add("waypoints", distantPlan.get("waypoints"));
        forceBlockRolls(distant.session);
        JsonObject distantAccepted = distant.session.apply(distantRole, distantRequest);
        assertEquals("ACCEPTED", distantAccepted.getString("code", null));
        assertTrue(blockStarted(distantAccepted.get("state").asObject(), distantTargetId), distantAccepted.toString());

        MatchTurnFixture distantMove = new MatchTurnFixture();
        JsonObject distantMoveReady = distantMove.advanceToTurn();
        String distantMoveRole = distantMoveReady.getString("actor", null);
        JsonObject distantMovePlan = null;
        String distantMoverId = null;
        for (JsonValue candidate : distantMoveReady.get("actions").asArray()) {
            JsonObject action = candidate.asObject();
            if (!"select".equals(action.getString("kind", null))) continue;
            String sourceId = action.get("target").asObject().getString("playerId", null);
            JsonObject range = distantMove.session.movementRange(distantMoveRole,
                distantMoveReady.getInt("revision", -1), sourceId);
            for (JsonValue value : range.get("full").asArray()) {
                JsonObject square = value.asObject();
                JsonArray waypoint = new JsonArray().add(new JsonObject().add("x", square.getInt("x", -1))
                    .add("y", square.getInt("y", -1)));
                try {
                    JsonObject proposal = distantMove.session.movementPreview(distantMoveRole,
                        distantMoveReady.getInt("revision", -1), sourceId, "move", null, waypoint);
                    JsonArray steps = proposal.get("route").asObject().get("steps").asArray();
                    if (steps.size() < 3 || steps.size() > 4 || !safe(steps)) continue;
                    distantMovePlan = proposal; distantMoverId = sourceId; break;
                } catch (MatchService.Failure unavailable) { /* Try another destination. */ }
            }
            if (distantMovePlan != null) break;
        }
        assertTrue(distantMovePlan != null, distantMoveReady.toString());
        JsonObject distantMoveRequest = distantMove.request("movement", "distant-move", distantMoveReady)
            .add("playerId", distantMoverId).add("kind", "move").add("targetPlayerId", JsonValue.NULL)
            .add("waypoints", distantMovePlan.get("waypoints"));
        JsonObject distantMoveAccepted = distantMove.session.apply(distantMoveRole, distantMoveRequest);
        JsonArray distantSteps = distantMovePlan.get("route").asObject().get("steps").asArray();
        JsonObject last = distantSteps.get(distantSteps.size() - 1).asObject();
        JsonObject distantMoved = distantMove.player(distantMoveAccepted.get("state").asObject(), distantMoverId);
        assertEquals(last.getInt("x", -1), distantMoved.getInt("x", -1));
        assertEquals(last.getInt("y", -1), distantMoved.getInt("y", -1));
        JsonObject postDistantMoveRange = distantMove.session.movementRange(distantMoveRole,
            distantMoveAccepted.get("state").asObject().getInt("revision", -1), distantMoverId);
        assertEquals(distantSteps.size(), distantMovePlan.get("route").asObject().getInt("remaining", -1)
            - postDistantMoveRange.getInt("remaining", -1));

        String fixturePath = System.getProperty("movement.fixture");
        if (fixturePath != null) {
            JsonObject export = new JsonObject()
                .add("meta", new JsonObject().add("matchId", fixture.document.matchId).add("role", role)
                    .add("playerId", playerId).add("opponentId", opponent.getString("id", null))
                    .add("blitzRole", blitzRole).add("blitzPlayerId", blitzPlayerId).add("blitzTargetId", targetId)
                    .add("distantMoveRole", distantMoveRole).add("distantMoverId", distantMoverId)
                    .add("distantBlitzRole", distantRole).add("distantBlitzPlayerId", distantPlayerId)
                    .add("distantBlitzTargetId", distantTargetId))
                .add("readyState", state).add("blitzReadyState", blitzReady)
                .add("ownRange", response("movementRange", "own-range", "range", own, fixture.document.matchId))
                .add("opponentRange", response("movementRange", "opponent-range", "range", other, fixture.document.matchId))
                .add("postMoveRange", response("movementRange", "post-move-range", "range", postMoveRange, fixture.document.matchId))
                .add("movePlan", response("movementPreview", "move-plan", "plan", plan, fixture.document.matchId))
                .add("moveAcceptedState", accepted.get("state"))
                .add("blitzPlan", response("movementPreview", "blitz-plan", "plan", blitzPlan, blitz.document.matchId))
                .add("blitzAcceptedState", blitzAccepted.get("state"))
                .add("distantMoveReadyState", distantMoveReady)
                .add("distantMovePlan", response("movementPreview", "distant-move-plan", "plan", distantMovePlan, distantMove.document.matchId))
                .add("distantMoveAcceptedState", distantMoveAccepted.get("state"))
                .add("postDistantMoveRange", response("movementRange", "post-distant-move-range", "range", postDistantMoveRange, distantMove.document.matchId))
                .add("distantBlitzReadyState", distantReady)
                .add("distantBlitzPlan", response("movementPreview", "distant-blitz-plan", "plan", distantPlan, distant.document.matchId))
                .add("distantBlitzAcceptedState", distantAccepted.get("state"));
            try { Files.write(Paths.get(fixturePath), export.toString().getBytes(StandardCharsets.UTF_8)); }
            catch (java.io.IOException failure) { throw new AssertionError(failure); }
        }
    }

    private JsonObject response(String type, String requestId, String key, JsonObject value, String matchId) {
        return new JsonObject().add("version", 2).add("type", type).add("requestId", requestId).add("code", "ACCEPTED")
            .add("matchId", matchId).add(key, value);
    }

    private boolean safe(JsonArray steps) {
        for (JsonValue value : steps) {
            JsonObject step = value.asObject();
            if (step.getInt("dodge", -1) > 0 || step.getInt("rush", -1) > 0
                || step.get("reactions").asArray().size() > 0) return false;
        }
        return true;
    }
}
