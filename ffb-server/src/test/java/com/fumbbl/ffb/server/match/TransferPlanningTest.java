package com.fumbbl.ffb.server.match;

import com.fumbbl.ffb.FieldCoordinate;
import com.fumbbl.ffb.PlayerAction;
import com.fumbbl.ffb.PlayerState;
import com.fumbbl.ffb.model.Game;
import com.fumbbl.ffb.model.Player;
import com.fumbbl.ffb.util.UtilBox;
import com.fumbbl.ffb.util.UtilPlayer;

import com.eclipsesource.json.JsonArray;
import com.eclipsesource.json.JsonObject;
import com.eclipsesource.json.JsonValue;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.List;

import static com.fumbbl.ffb.server.match.MatchTurnFixture.chooseReroll;
import static com.fumbbl.ffb.server.match.MatchTurnFixture.forceGeneralRolls;
import static com.fumbbl.ffb.server.match.MatchTurnFixture.hasAction;
import static com.fumbbl.ffb.server.match.MatchTurnFixture.nativeState;
import static com.fumbbl.ffb.server.match.MatchTurnFixture.offered;
import static com.fumbbl.ffb.server.match.MatchTurnFixture.place;
import static com.fumbbl.ffb.server.match.MatchTurnFixture.points;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TransferPlanningTest {
    @Test void declaredPassingGuidanceIsSharedWithBothCoachesSpectatorAndReplay() throws Exception {
        BallFixture ball = new BallFixture(false, 12, 8, 0);
        JsonObject ready = ball.ready();
        JsonObject declaration = offered(ready, "declarePass", ball.source.getId());
        CompactSessionFixture session = ball.fixture.session;
        JsonObject actor = session.apply(ball.role, ball.fixture.request("action", "public-pass", ready)
            .add("actionId", declaration.get("id"))).get("state").asObject();
        int revision = actor.getInt("revision", -1);
        String waitingRole = "home".equals(ball.role) ? "away" : "home";
        JsonObject waiting = session.reply("waiting", "ACCEPTED", false, waitingRole).get("state").asObject();
        JsonObject spectator = session.spectatorView();
        JsonObject replay = session.transcriptPage(revision, 1).get("records").asArray().get(0).asObject().get("state").asObject();

        assertFalse(actor.get("actions").asArray().isEmpty());
        assertFalse(actor.get("passing").asObject().get("ranges").asArray().isEmpty());
        CanonicalJson canonical = new CanonicalJson();
        for (JsonObject observer : List.of(waiting, spectator, replay)) {
            for (String field : List.of("actor", "decisionKind", "players", "ballState", "phase", "passing"))
                assertEquals(canonical.encode(actor.get(field), 65536), canonical.encode(observer.get(field), 65536), field);
            assertTrue(observer.get("actions").asArray().isEmpty());
            assertTrue(observer.get("prompt").isNull());
            for (String privateField : List.of("playerActionMenu", "movementForecast", "blockPreview", "threats", "savedFormations", "computer"))
                assertFalse(observer.names().contains(privateField), privateField);
        }
        JsonObject inspected = session.movementRange(waitingRole, revision, ball.source.getId());
        assertEquals(ball.source.getId(), inspected.getString("playerId", null));
        assertFalse(inspected.get("full").asArray().isEmpty());
    }

    @Test void explicitlyDeclaredPassMovesThenThrowsToTheReviewedSquare() throws Exception {
        JsonArray journeys = new JsonArray();
        for (int mode = 0; mode < 3; mode++) {
            boolean moving = mode == 1;
            BallFixture ball = new BallFixture(false, 12, 8, 0);
            JsonObject ready = ball.ready();
            JsonObject declaration = offered(ready, "declarePass", ball.source.getId());
            JsonObject active = ball.fixture.session.apply(ball.role, ball.fixture.request("action", "square-pass-declare", ready)
                .add("actionId", declaration.get("id"))).get("state").asObject();
            if (mode == 2) {
                ball.game.getActingPlayer().setPlayerAction(PlayerAction.PASS);
                ball.game.getActingPlayer().setCurrentMove(ball.source.getMovementWithModifiers() + 2);
                active = ball.ready();
            }
            JsonObject targetSquare = new JsonObject().add("x", 12).add("y", 8);
            JsonArray waypoints = moving ? points(8, 7) : new JsonArray();
            String checkpoint = ball.fixture.session.snapshot();
            JsonObject plan = ball.fixture.session.movementPreview(ball.role, active.getInt("revision", -1),
                ball.source.getId(), "pass", null, targetSquare, waypoints);
            assertEquals(checkpoint, ball.fixture.session.snapshot(), "Preview is read only");
            assertEquals(targetSquare, plan.get("targetSquare"));
            if (mode == 2) assertEquals(0, plan.get("range").asObject().getInt("remaining", -1));
            forceGeneralRolls(ball.fixture.session, 6, 6, 6, 6, 6, 6);
            JsonObject request = ball.fixture.request("movement", "square-pass-commit", active)
                .add("playerId", ball.source.getId()).add("kind", "pass").add("targetPlayerId", JsonValue.NULL)
                .add("targetSquare", targetSquare).add("waypoints", waypoints);
            JsonObject accepted = ball.fixture.session.apply(ball.role, request);
            assertEquals("ACCEPTED", accepted.getString("code", null));
            assertTrue(UtilPlayer.hasBall(ball.game, ball.target), "The reviewed square receives the pass");
            assertEquals(new FieldCoordinate(moving ? 8 : 7, 7), ball.game.getFieldModel().getPlayerCoordinate(ball.source));
            assertTrue(ball.fixture.session.apply(ball.role, request).getBoolean("duplicate", false));
            journeys.add(new JsonObject().add("mode", mode).add("ready", active).add("plan", plan)
                .add("request", request).add("accepted", accepted.get("state")));
        }
        String output = System.getProperty("squarePass.fixture");
        if (output != null) Files.write(Paths.get(output), journeys.toString().getBytes(StandardCharsets.UTF_8));
    }

    @Test void squarePassAllowsEmptyOpponentAndFriendlySquaresWithoutChangingRecipientShortcuts() throws Exception {
        for (String occupant : new String[] { "empty", "opponent", "friendly" }) {
            BallFixture ball = new BallFixture(false, 12, 8, 0);
            Player<?> catcher = ball.target;
            if (!"friendly".equals(occupant)) place(ball.game, ball.target, 15, 12, PlayerState.STANDING);
            if ("opponent".equals(occupant)) {
                catcher = ball.game.getOtherTeam(ball.game.getActingTeam()).getPlayers()[0];
                place(ball.game, catcher, 12, 8, PlayerState.STANDING);
            }
            JsonObject ready = ball.ready();
            JsonObject active = ball.fixture.session.apply(ball.role, ball.fixture.request("action", "declare-square-" + occupant, ready)
                .add("actionId", offered(ready, "declarePass", ball.source.getId()).get("id"))).get("state").asObject();
            JsonObject square = new JsonObject().add("x", 12).add("y", 8);
            ball.fixture.session.movementPreview(ball.role, active.getInt("revision", -1), ball.source.getId(), "pass", null, square, points(8, 7));
            forceGeneralRolls(ball.fixture.session, 6, 6, 6, 6, 6, 6);
            ball.fixture.session.apply(ball.role, ball.fixture.request("movement", "throw-square-" + occupant, active)
                .add("playerId", ball.source.getId()).add("kind", "pass").add("targetPlayerId", JsonValue.NULL)
                .add("targetSquare", square).add("waypoints", points(8, 7)));
            assertFalse(UtilPlayer.hasBall(ball.game, ball.source), occupant + " receives a native throw");
            if (!"empty".equals(occupant)) assertTrue(UtilPlayer.hasBall(ball.game, catcher), occupant + " catches normally");
        }
    }

    @Test void squarePassCannotAcquireAnUndeclaredActionOrBypassAnInvalidNativeTarget() throws Exception {
        BallFixture ball = new BallFixture(false, 12, 8, 0);
        JsonObject ready = ball.ready();
        JsonObject square = new JsonObject().add("x", 12).add("y", 8);
        assertThrows(MatchService.Failure.class, () -> ball.fixture.session.movementPreview(ball.role, ready.getInt("revision", -1),
            ball.source.getId(), "pass", null, square, points(8, 7)));
        JsonObject active = ball.fixture.session.apply(ball.role, ball.fixture.request("action", "declare-square", ready)
            .add("actionId", offered(ready, "declarePass", ball.source.getId()).get("id"))).get("state").asObject();
        String checkpoint = ball.fixture.session.snapshot();
        for (JsonObject invalid : new JsonObject[] { new JsonObject().add("x", 26).add("y", 8),
            new JsonObject().add("x", 25).add("y", 14), new JsonObject().add("x", 7).add("y", 7) })
            assertThrows(MatchService.Failure.class, () -> ball.fixture.session.movementPreview(ball.role, active.getInt("revision", -1),
                ball.source.getId(), "pass", null, invalid, new JsonArray()));
        assertThrows(MatchService.Failure.class, () -> ball.fixture.session.movementPreview(ball.role, active.getInt("revision", -1),
            ball.source.getId(), "pass", ball.target.getId(), square, new JsonArray()));
        assertThrows(MatchService.Failure.class, () -> ball.fixture.session.movementPreview(ball.role, active.getInt("revision", -1),
            ball.source.getId(), "handOff", null, square, new JsonArray()));
        assertEquals(checkpoint, ball.fixture.session.snapshot());
    }

    @Test void squarePassResumesAfterADodgeRerollAndRecovery() throws Exception {
        BallFixture ball = new BallFixture(false, 12, 8, 1);
        place(ball.game, ball.game.getOtherTeam(ball.game.getActingTeam()).getPlayers()[0], 6, 7, PlayerState.STANDING);
        JsonObject ready = ball.ready();
        JsonObject active = ball.fixture.session.apply(ball.role, ball.fixture.request("action", "declare-square-dodge", ready)
            .add("actionId", offered(ready, "declarePass", ball.source.getId()).get("id"))).get("state").asObject();
        forceGeneralRolls(ball.fixture.session, 1, 6, 6, 6, 6, 6);
        JsonObject request = ball.fixture.request("movement", "square-dodge", active)
            .add("playerId", ball.source.getId()).add("kind", "pass").add("targetPlayerId", JsonValue.NULL)
            .add("targetSquare", new JsonObject().add("x", 12).add("y", 8)).add("waypoints", points(8, 7));
        JsonObject paused = ball.fixture.session.apply(ball.role, request).get("state").asObject();
        assertTrue(hasAction(paused, "reroll"));
        assertEquals(com.fumbbl.ffb.server.step.StepId.MOVE_DODGE, nativeState(ball.fixture.session).getCurrentStep().getId(),
            "The confirmed route pauses at its failed dodge");
        assertEquals(1, nativeState(ball.fixture.session).getCurrentStep().toJsonValue().getInt("dodgeRoll", -1));
        String checkpoint = ball.fixture.session.snapshot();
        assertEquals(new JsonObject().add("x", 12).add("y", 8), JsonObject.readFrom(checkpoint)
            .get("pendingRoute").asObject().get("targetSquare"));
        CompactSessionFixture restored = ball.fixture.session.restore(checkpoint);
        assertTrue(restored.apply(ball.role, request).getBoolean("duplicate", false));
        forceGeneralRolls(restored, 6, 6, 6, 6, 6, 6);
        chooseReroll(restored, ball.role, paused, "team");
        Game resumed = nativeState(restored).getGame();
        assertTrue(UtilPlayer.hasBall(resumed, resumed.getPlayerById(ball.target.getId())));
        assertTrue(JsonObject.readFrom(restored.snapshot()).get("pendingRoute").isNull());
    }

    @Test void squarePassWaitsForPickupAndCancelsWhenItsRerollIsDeclined() throws Exception {
        BallFixture ball = new BallFixture(true, 12, 8, 1);
        JsonObject ready = ball.ready();
        JsonObject active = ball.fixture.session.apply(ball.role, ball.fixture.request("action", "declare-square-pickup", ready)
            .add("actionId", offered(ready, "declarePass", ball.source.getId()).get("id"))).get("state").asObject();
        forceGeneralRolls(ball.fixture.session, 1, 6, 6, 6, 6, 6);
        JsonObject request = ball.fixture.request("movement", "square-pickup", active)
            .add("playerId", ball.source.getId()).add("kind", "pass").add("targetPlayerId", JsonValue.NULL)
            .add("targetSquare", new JsonObject().add("x", 12).add("y", 8)).add("waypoints", points(8, 7));
        JsonObject paused = ball.fixture.session.apply(ball.role, request).get("state").asObject();
        assertTrue(hasAction(paused, "reroll"));
        assertEquals(com.fumbbl.ffb.server.step.StepId.PICK_UP, nativeState(ball.fixture.session).getCurrentStep().getId());
        String checkpoint = ball.fixture.session.snapshot();
        CompactSessionFixture declined = ball.fixture.session.restore(checkpoint);
        chooseReroll(declined, ball.role, paused, "none");
        Game failed = nativeState(declined).getGame();
        assertFalse(UtilPlayer.hasBall(failed, failed.getPlayerById(ball.target.getId())));
        assertTrue(JsonObject.readFrom(declined.snapshot()).get("pendingRoute").isNull());
        CompactSessionFixture restored = ball.fixture.session.restore(checkpoint);
        assertTrue(restored.apply(ball.role, request).getBoolean("duplicate", false));
        forceGeneralRolls(restored, 6, 6, 6, 6, 6, 6);
        chooseReroll(restored, ball.role, paused, "team");
        Game resumed = nativeState(restored).getGame();
        assertTrue(UtilPlayer.hasBall(resumed, resumed.getPlayerById(ball.target.getId())));
        assertTrue(JsonObject.readFrom(restored.snapshot()).get("pendingRoute").isNull());
    }

    @Test void plannedTransfersValidateTheEndpointWithoutChangingTheGameAndExecuteOnce() throws Exception {
        JsonArray journeys = new JsonArray();
        for (String kind : new String[] {"pass", "handOff"}) for (boolean loose : new boolean[] {false, true})
            for (boolean moving : new boolean[] {false, true}) {
            if (loose && !moving) continue;
            BallFixture ball = new BallFixture(loose, "pass".equals(kind) ? 12 : moving ? 9 : 8, moving ? 7 : 8, 0);
            JsonObject ready = ball.ready();
            String checkpoint = ball.fixture.session.snapshot();
            String nativeBefore = nativeState(ball.fixture.session).toJsonValue(true, 0).toString();
            JsonArray waypoints = moving ? points(8, 7) : new JsonArray();
            JsonObject plan = ball.fixture.session.movementPreview(ball.role, ready.getInt("revision", -1),
                ball.source.getId(), kind, ball.target.getId(), waypoints);
            assertEquals(checkpoint, ball.fixture.session.snapshot());
            assertEquals(nativeBefore, nativeState(ball.fixture.session).toJsonValue(true, 0).toString());
            FieldCoordinate endpoint = new FieldCoordinate(moving ? 8 : 7, 7);
            String alternateKind = endpoint.isAdjacent(ball.game.getFieldModel().getPlayerCoordinate(ball.alternate)) ? "handOff" : "pass";
            JsonObject alternatePlan = ball.fixture.session.movementPreview(ball.role, ready.getInt("revision", -1),
                ball.source.getId(), alternateKind, ball.alternate.getId(), waypoints);
            forceGeneralRolls(ball.fixture.session, 6, 6, 6, 6, 6, 6);
            JsonObject request = ball.request(ready, kind, waypoints);
            JsonObject accepted = ball.fixture.session.apply(ball.role, request);
            assertTrue(UtilPlayer.hasBall(ball.game, ball.target), accepted.toString());
            assertTrue(ball.fixture.session.apply(ball.role, request).getBoolean("duplicate", false));
            CompactSessionFixture restored = ball.fixture.session.restart();
            assertTrue(restored.apply(ball.role, request).getBoolean("duplicate", false));
            assertTrue(JsonObject.readFrom(restored.snapshot()).get("pendingRoute").isNull());
            journeys.add(new JsonObject().add("kind", kind).add("loose", loose).add("moving", moving).add("sourceId", ball.source.getId())
                .add("targetId", ball.target.getId()).add("alternateId", ball.alternate.getId()).add("ready", ready)
                .add("plan", plan).add("alternatePlan", alternatePlan).add("movePlan",
                    new JsonObject().add("planVersion", 1).add("kind", "move").add("targetPlayerId", JsonValue.NULL)
                        .add("waypoints", waypoints).add("route", plan.get("route")))
                .add("accepted", accepted.get("state")));
        }
        String output = System.getProperty("transfer.fixture");
        if (output != null) Files.write(Paths.get(output), journeys.toString().getBytes(StandardCharsets.UTF_8));
    }

    @Test void stationaryTransfersDoNotInventMovement() throws Exception {
        for (String kind : new String[] {"pass", "handOff"}) {
            BallFixture ball = new BallFixture(false, "pass".equals(kind) ? 12 : 8, 8, 0);
            JsonObject ready = ball.ready();
            JsonObject plan = ball.fixture.session.movementPreview(ball.role, ready.getInt("revision", -1),
                ball.source.getId(), kind, ball.target.getId(), new JsonArray());
            assertTrue(plan.get("route").asObject().get("steps").asArray().isEmpty());
            forceGeneralRolls(ball.fixture.session, 6, 6, 6, 6);
            ball.fixture.session.apply(ball.role, ball.request(ready, kind, new JsonArray()));
            assertEquals(new FieldCoordinate(7, 7), ball.game.getFieldModel().getPlayerCoordinate(ball.source));
            assertTrue(UtilPlayer.hasBall(ball.game, ball.target));
        }
    }

    @Test void intermediateGeneratedSquaresCanPickUpTheBallAndFailureCausesTheNormalTurnover() throws Exception {
        for (boolean success : new boolean[] {false, true}) {
            BallFixture ball = new BallFixture(true, 10, 7, 0);
            // Force ordinary pathfinding through the one open square in this column.
            // Two nearby blockers still permit a longer, safer route around the loose ball.
            int row = 0;
            for (Player<?> blocker : ball.game.getPlayers()) {
                if (blocker == ball.source || blocker == ball.target) continue;
                if (row == 7) row++;
                if (row >= 15) break;
                place(ball.game, blocker, 8, row++, PlayerState.PRONE);
            }
            JsonObject ready = ball.ready();
            JsonObject plan = ball.fixture.session.movementPreview(ball.role, ready.getInt("revision", -1),
                ball.source.getId(), "handOff", ball.target.getId(), points(9, 7));
            assertEquals(2, plan.get("route").asObject().get("steps").asArray().size());
            assertEquals(8, plan.get("route").asObject().get("steps").asArray().get(0).asObject().getInt("x", -1));
            forceGeneralRolls(ball.fixture.session, success ? 6 : 1, 6, 6, 6, 6, 6);
            JsonObject after = ball.fixture.session.apply(ball.role, ball.request(ready, "handOff", points(9, 7))).get("state").asObject();
            // The captain can still offer Pro when the team has no rerolls.
            if (!success && hasAction(after, "reroll")) after = chooseReroll(ball.fixture.session, ball.role, after, "none");
            assertEquals(success, UtilPlayer.hasBall(ball.game, ball.target));
            if (!success) assertFalse(ball.role.equals(after.getString("actor", null)), "Failed pickup turns over normally: " + after);
            assertTrue(JsonObject.readFrom(ball.fixture.session.snapshot()).get("pendingRoute").isNull());
        }
    }

    @Test void explicitPassStillAllowsAnAdjacentReceiverAndCannotAcquireAnImpliedTransfer() throws Exception {
        BallFixture ball = new BallFixture(false, 8, 8, 0);
        JsonObject ready = ball.ready();
        JsonObject declaration = offered(ready, "declarePass", ball.source.getId());
        JsonObject active = ball.fixture.session.apply(ball.role, ball.fixture.request("action", "explicit-pass", ready)
            .add("actionId", declaration.get("id"))).get("state").asObject();
        assertThrows(MatchService.Failure.class, () -> ball.fixture.session.movementPreview(ball.role,
            active.getInt("revision", -1), ball.source.getId(), "handOff", ball.target.getId(), new JsonArray()));
        JsonObject pass = null;
        for (JsonValue value : active.get("actions").asArray()) {
            JsonObject action = value.asObject();
            if ("pass".equals(action.getString("kind", null)) && action.get("target").isObject()
                && action.get("target").asObject().getInt("x", -1) == 8
                && action.get("target").asObject().getInt("y", -1) == 8) pass = action;
        }
        assertTrue(pass != null);
        forceGeneralRolls(ball.fixture.session, 6, 6, 6, 6);
        ball.fixture.session.apply(ball.role, ball.fixture.request("action", "adjacent-pass", active).add("actionId", pass.get("id")));
        assertTrue(UtilPlayer.hasBall(ball.game, ball.target));
    }

    @Test void invalidImpliedTransfersRejectWithoutDeclaringOrChangingTheRoute() throws Exception {
        BallFixture ball = new BallFixture(true, 9, 7, 0);
        JsonObject ready = ball.ready();
        String checkpoint = ball.fixture.session.snapshot();
        assertThrows(MatchService.Failure.class, () -> ball.fixture.session.movementPreview(ball.role,
            ready.getInt("revision", -1), ball.source.getId(), "handOff", ball.target.getId(), points(7, 8)));
        assertThrows(MatchService.Failure.class, () -> ball.fixture.session.movementPreview(ball.role,
            ready.getInt("revision", -1), ball.source.getId(), "pass", ball.target.getId(), points(8, 7)));
        assertThrows(MatchService.Failure.class, () -> ball.fixture.session.movementPreview(ball.role,
            ready.getInt("revision", -1), ball.source.getId(), "handOff", ball.source.getId(), points(8, 7)));
        assertEquals(checkpoint, ball.fixture.session.snapshot());
        ball.game.getTurnData().setHandOverUsed(true);
        assertThrows(MatchService.Failure.class, () -> ball.fixture.session.movementPreview(ball.role,
            ready.getInt("revision", -1), ball.source.getId(), "handOff", ball.target.getId(), points(8, 7)));
        ball.game.getTurnData().setHandOverUsed(false);
        ball.game.getFieldModel().setPlayerState(ball.target, new PlayerState(PlayerState.PRONE));
        assertThrows(MatchService.Failure.class, () -> ball.fixture.session.movementPreview(ball.role,
            ready.getInt("revision", -1), ball.source.getId(), "handOff", ball.target.getId(), points(8, 7)));
        place(ball.game, ball.target, 25, 14, PlayerState.STANDING);
        assertThrows(MatchService.Failure.class, () -> ball.fixture.session.movementPreview(ball.role,
            ready.getInt("revision", -1), ball.source.getId(), "pass", ball.target.getId(), points(8, 7)));
    }

    @Test void pickupRerollResumesConfirmedTransferAcrossRecoveryAndDeclineCancelsIt() throws Exception {
        for (String kind : new String[] {"pass", "handOff"}) {
            BallFixture ball = new BallFixture(true, "pass".equals(kind) ? 12 : 9, 7, 1);
            JsonObject ready = ball.ready();
            forceGeneralRolls(ball.fixture.session, 1, 6, 6, 6, 6, 6, 6);
            JsonObject request = ball.request(ready, kind, points(8, 7));
            JsonObject paused = ball.fixture.session.apply(ball.role, request).get("state").asObject();
            assertTrue(hasAction(paused, "reroll"), paused.toString());
            String checkpoint = ball.fixture.session.snapshot();
            CompactSessionFixture declined = ball.fixture.session.restore(checkpoint);
            chooseReroll(declined, ball.role, paused, "none");
            assertTrue(JsonObject.readFrom(declined.snapshot()).get("pendingRoute").isNull());
            assertFalse(UtilPlayer.hasBall(nativeState(declined).getGame(),
                nativeState(declined).getGame().getPlayerById(ball.target.getId())));
            CompactSessionFixture resumed = ball.fixture.session.restore(checkpoint);
            assertTrue(resumed.apply(ball.role, request).getBoolean("duplicate", false));
            chooseReroll(resumed, ball.role, paused, "team");
            Game game = nativeState(resumed).getGame();
            assertTrue(UtilPlayer.hasBall(game, game.getPlayerById(ball.target.getId())));
            assertTrue(JsonObject.readFrom(resumed.snapshot()).get("pendingRoute").isNull());
        }
    }

    @Test void anInvalidatedRecipientOrDisplacedMoverCancelsTheConfirmedTransfer() throws Exception {
        for (boolean displaced : new boolean[] {false, true}) {
            BallFixture ball = new BallFixture(true, 10, 7, 1);
            JsonObject ready = ball.ready();
            forceGeneralRolls(ball.fixture.session, 1, 6, 6, 6, 6, 6);
            JsonArray path = points(8, 7).add(new JsonObject().add("x", 9).add("y", 7));
            JsonObject paused = ball.fixture.session.apply(ball.role, ball.request(ready, "handOff", path)).get("state").asObject();
            assertTrue(hasAction(paused, "reroll"), paused.toString());
            if (displaced) ball.game.getFieldModel().setPlayerCoordinate(ball.source, new FieldCoordinate(6, 7));
            else ball.game.getFieldModel().setPlayerState(ball.target, new PlayerState(PlayerState.PRONE));
            chooseReroll(ball.fixture.session, ball.role, paused, "team");
            assertFalse(UtilPlayer.hasBall(ball.game, ball.target));
            assertTrue(JsonObject.readFrom(ball.fixture.session.snapshot()).get("pendingRoute").isNull());
        }
    }

    private final class BallFixture {
        final MatchTurnFixture fixture;
        final Game game;
        final Player<?> source, target, alternate;
        final String role;

        BallFixture(boolean loose, int targetX, int targetY, int rerolls) throws Exception {
            fixture = new MatchTurnFixture(rerolls);
            role = fixture.advanceToTurn().getString("actor", null);
            game = nativeState(fixture.session).getGame();
            source = game.getActingTeam().getPlayers()[0];
            target = game.getActingTeam().getPlayers()[1];
            alternate = game.getActingTeam().getPlayers()[2];
            UtilBox.putAllPlayersIntoBox(game);
            place(game, source, 7, 7, PlayerState.STANDING);
            place(game, target, targetX, targetY, PlayerState.STANDING);
            place(game, alternate, targetX >= 12 ? 9 : 12, targetX >= 12 ? 8 : 9, PlayerState.STANDING);
            game.getTurnData().setPassUsed(false);
            game.getTurnData().setHandOverUsed(false);
            game.getFieldModel().setBallCoordinate(new FieldCoordinate(loose ? 8 : 7, 7));
            game.getFieldModel().setBallMoving(loose);
            game.getFieldModel().setBallInPlay(true);
        }

        JsonObject ready() { return fixture.session.reply("load", "ACCEPTED", false, role).get("state").asObject(); }

        JsonObject request(JsonObject ready, String kind, JsonArray points) {
            return fixture.request("movement", "planned-transfer", ready).add("playerId", source.getId())
                .add("kind", kind).add("targetPlayerId", target.getId()).add("waypoints", points);
        }
    }
}
