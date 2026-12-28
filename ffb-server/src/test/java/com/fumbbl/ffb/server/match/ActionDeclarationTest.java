package com.fumbbl.ffb.server.match;

import com.fumbbl.ffb.FactoryType;
import com.fumbbl.ffb.FieldCoordinate;
import com.fumbbl.ffb.PlayerState;
import com.fumbbl.ffb.factory.SkillFactory;
import com.fumbbl.ffb.kickoff.bb2025.KickoffResult;
import com.fumbbl.ffb.model.Game;
import com.fumbbl.ffb.model.Player;
import com.fumbbl.ffb.model.RosterPlayer;
import com.fumbbl.ffb.util.UtilBox;

import com.eclipsesource.json.JsonArray;
import com.eclipsesource.json.JsonObject;
import com.eclipsesource.json.JsonValue;
import org.junit.jupiter.api.Test;

import static com.fumbbl.ffb.server.match.MatchTurnFixture.blockStarted;
import static com.fumbbl.ffb.server.match.MatchTurnFixture.forceBlockRolls;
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

class ActionDeclarationTest {
    @Test void passAndHandOffCanBeDeclaredBeforeTheLooseBallIsPickedUp() throws Exception {
        MatchTurnFixture fixture = new MatchTurnFixture();
        JsonObject ready = fixture.advanceToTurn();
        String role = ready.getString("actor", null);
        Game game = nativeState(fixture.session).getGame();
        Player<?> passer = game.getActingTeam().getPlayers()[0];
        Player<?> next = game.getActingTeam().getPlayers()[1];
        Player<?> opponent = game.getOtherTeam(game.getActingTeam()).getPlayers()[0];
        UtilBox.putAllPlayersIntoBox(game);
        place(game, passer, 7, 7, PlayerState.STANDING);
        place(game, next, 4, 4, PlayerState.STANDING);
        place(game, opponent, 16, 7, PlayerState.STANDING);
        game.getFieldModel().setBallCoordinate(new FieldCoordinate(5, 5));
        game.getFieldModel().setBallMoving(false);
        ready = fixture.session.reply("load", "ACCEPTED", false, role).get("state").asObject();

        JsonObject pass = offered(ready, "declarePass", passer.getId());
        assertTrue(pass != null, ready.toString());
        assertTrue(offered(ready, "declareHandOff", passer.getId()) != null, ready.toString());
        JsonObject accepted = fixture.session.apply(role, fixture.request("action", "pass-before-pickup", ready)
            .add("actionId", pass.getString("id", null)));
        assertEquals("ACCEPTED", accepted.getString("code", null));
        JsonObject active = accepted.get("state").asObject();
        assertTrue(active.getString("activePlayerAction", "").length() > 0, active.toString());
        assertTrue(menuHas(active, passer.getId(), "declarePass", true), active.toString());
        game.getTurnData().setPassUsed(false);
        JsonObject reserved = fixture.session.reply("load", "ACCEPTED", false, role).get("state").asObject();
        assertTrue(menuHas(reserved, passer.getId(), "declarePass", true), reserved.toString());
        assertTrue(menuHas(reserved, next.getId(), "declarePass", true), reserved.toString());
        assertFalse(hasAction(reserved, "declarePass"));
        assertThrows(MatchService.Failure.class, () -> fixture.session.apply(role,
            fixture.request("action", "reserved-pass-rejected", reserved).add("actionId", reserved.getInt("revision", -1)
                + ":declarePass-" + next.getId())));
    }

    @Test void playerActionMenuMarksSpentDeclarationsAndKeepsThemOutOfExecutableActions() throws Exception {
        MatchTurnFixture fixture = new MatchTurnFixture();
        JsonObject ready = fixture.advanceToTurn();
        String role = ready.getString("actor", null);
        Game game = nativeState(fixture.session).getGame();
        Player<?> player = game.getActingTeam().getPlayers()[0];
        Player<?> opponent = game.getOtherTeam(game.getActingTeam()).getPlayers()[0];
        UtilBox.putAllPlayersIntoBox(game);
        place(game, player, 7, 7, PlayerState.STANDING);
        place(game, opponent, 15, 7, PlayerState.STANDING);
        game.getFieldModel().setBallCoordinate(new FieldCoordinate(5, 5));
        game.getFieldModel().setBallMoving(false);
        game.getTurnData().setBlitzUsed(true);
        game.getTurnData().setPassUsed(true);
        game.getTurnData().setHandOverUsed(true);
        game.getTurnData().setFoulUsed(true);
        ready = fixture.session.reply("load", "ACCEPTED", false, role).get("state").asObject();

        assertTrue(menuHas(ready, player.getId(), "blitz", true), ready.toString());
        assertTrue(menuHas(ready, player.getId(), "declarePass", true), ready.toString());
        assertTrue(menuHas(ready, player.getId(), "declareHandOff", true), ready.toString());
        assertTrue(menuHas(ready, player.getId(), "declareFoul", true), ready.toString());
        assertTrue(menuHas(ready, player.getId(), "selectBlock", false), ready.toString());
        assertFalse(hasAction(ready, "blitz"));
        assertFalse(hasAction(ready, "declarePass"));
        assertFalse(hasAction(ready, "declareHandOff"));
        assertFalse(hasAction(ready, "declareFoul"));
        JsonObject spentState = ready;
        assertThrows(MatchService.Failure.class, () -> fixture.session.apply(role,
            fixture.request("action", "spent-pass-rejected", spentState).add("actionId", spentState.getInt("revision", -1)
                + ":declarePass-" + player.getId())));
    }

    @Test void anotherPlayerCanDeclareWithoutExplicitlyEndingTheCurrentActivation() {
        MatchTurnFixture fixture = new MatchTurnFixture();
        JsonObject ready = fixture.advanceToTurn();
        String role = ready.getString("actor", null);
        JsonObject first = null, second = null;
        for (JsonValue value : ready.get("actions").asArray()) {
            JsonObject action = value.asObject();
            if (!"select".equals(action.getString("kind", null))) continue;
            if (first == null) first = action;
            else { second = action; break; }
        }
        assertTrue(first != null && second != null);
        JsonObject active = fixture.session.apply(role, fixture.request("action", "first-player", ready)
            .add("actionId", first.get("id"))).get("state").asObject();
        String nextId = second.getString("sourcePlayerId", null);
        assertTrue(active.get("actions").asArray().values().stream().anyMatch(value ->
            "select".equals(value.asObject().getString("kind", null))
                && nextId.equals(value.asObject().getString("sourcePlayerId", null))),
            "The next player must be offered without an explicit End player action");
        String firstId = active.getString("activePlayerId", null);
        JsonObject next = perform(fixture, active, "select", nextId);
        assertEquals(nextId, next.getString("activePlayerId", null));
        assertFalse(next.get("actions").asArray().values().stream().anyMatch(value ->
            firstId.equals(value.asObject().getString("sourcePlayerId", null))));
    }

    @Test void movementBlitzAndFoulSequenceCommitsOnlyOnConfirmation() throws Exception {
        MatchTurnFixture fixture = new MatchTurnFixture();
        JsonObject ready = fixture.advanceToTurn();
        String role = ready.getString("actor", null);
        Game game = nativeState(fixture.session).getGame();
        Player<?>[] own = game.getActingTeam().getPlayers();
        Player<?>[] opponents = game.getOtherTeam(game.getActingTeam()).getPlayers();
        // This sequence uses six-MA linemen; random kickoff stat penalties are outside its setup.
        for (Player<?> player : own)
            game.getFieldModel().removeSkillEnhancements(player, KickoffResult.DODGY_SNACK.getName());
        UtilBox.putAllPlayersIntoBox(game);
        place(game, own[0], 4, 2, PlayerState.STANDING);
        place(game, own[1], 4, 5, PlayerState.STANDING);
        place(game, own[2], 10, 8, PlayerState.STANDING);
        place(game, own[3], 10, 12, PlayerState.STANDING);
        place(game, opponents[0], 12, 8, PlayerState.STANDING);
        place(game, opponents[1], 12, 12, PlayerState.PRONE);
        game.getFieldModel().setBallCoordinate(new FieldCoordinate(1, 14));
        game.getFieldModel().setBallMoving(true);
        ready = fixture.session.reply("load", "ACCEPTED", false, role).get("state").asObject();
        JsonObject afterA = movement(fixture, ready, own[0].getId(), "move", null, points(9, 2));
        assertEquals(1, normalRemaining(fixture, afterA, own[0].getId()));
        JsonObject afterB = movement(fixture, afterA, own[1].getId(), "move", null, points(8, 5));
        assertEquals(2, normalRemaining(fixture, afterB, own[1].getId()));
        assertFalse(game.getFieldModel().getPlayerState(own[0]).isActive());
        forceBlockRolls(fixture.session);
        forceGeneralRolls(fixture.session, 6, 6, 6, 6);
        JsonObject blitz = movement(fixture, afterB, own[2].getId(), "blitz", opponents[0].getId(), new JsonArray());
        assertTrue(blockStarted(blitz, opponents[0].getId()));
        assertFalse(game.getFieldModel().getPlayerState(own[1]).isActive());
        assertTrue(game.getTurnData().isBlitzUsed());
        assertFalse(hasAction(blitz, "select"), "A block decision cannot be bypassed by switching players");
        // Resolve the pinned push result, including the native push and follow-up decisions.
        for (int decision = 0; decision < 8 && !hasAction(blitz, "move"); decision++) {
            JsonObject chosen = null;
            for (JsonValue value : blitz.get("actions").asArray()) {
                JsonObject action = value.asObject();
                String kind = action.getString("kind", "");
                if ("blockDie".equals(kind) || "push".equals(kind) || "followUp".equals(kind)
                    || "reroll".equals(kind) && action.getString("id", "").endsWith(":none")) {
                    chosen = action; break;
                }
            }
            assertTrue(chosen != null, blitz.get("actions").toString());
            blitz = fixture.session.apply(chosen.getString("actor", null), fixture.request("action", "block-" + decision, blitz)
                .add("actionId", chosen.get("id"))).get("state").asObject();
        }
        assertTrue(hasAction(blitz, "move"));
        JsonObject step = blitz.get("actions").asArray().values().stream()
            .map(JsonValue::asObject).filter(action -> "move".equals(action.getString("kind", null))).findFirst().get();
        JsonObject target = step.get("target").asObject();
        JsonObject continued = movement(fixture, blitz, own[2].getId(), "move", null,
            points(target.getInt("x", -1), target.getInt("y", -1)));
        assertEquals(3, normalRemaining(fixture, continued, own[2].getId()));
        forceGeneralRolls(fixture.session, 2, 3);
        JsonObject foul = movement(fixture, continued, own[3].getId(), "foul", opponents[1].getId(), new JsonArray());
        assertEquals(1, game.getGameResult().getPlayerResult(own[3]).getFouls(),
            "Fouler: " + fixture.player(foul, own[3].getId())
                + "; native step: " + nativeState(fixture.session).getCurrentStep().getId());
        assertFalse(game.getFieldModel().getPlayerState(own[2]).isActive());
        assertFalse(game.getFieldModel().getPlayerState(own[3]).isActive());
        assertEquals(continued.getInt("revision", -1) + 1, foul.getInt("revision", -1));
    }

    @Test void unperformedLimitedDeclarationsRemainSpentAfterSwitchingAndRecovery() throws Exception {
        for (String kind : new String[] { "declarePass", "declareHandOff", "blitz", "declareFoul", "declareThrowTeamMate", "declareKickTeamMate", "declareBomb" }) {
            MatchTurnFixture fixture = new MatchTurnFixture();
            JsonObject ready = fixture.advanceToTurn();
            String role = ready.getString("actor", null);
            Game game = nativeState(fixture.session).getGame();
            Player<?> first = game.getActingTeam().getPlayers()[0];
            Player<?> next = game.getActingTeam().getPlayers()[1];
            Player<?> opponent = game.getOtherTeam(game.getActingTeam()).getPlayers()[0];
            UtilBox.putAllPlayersIntoBox(game);
            place(game, first, 7, 7, PlayerState.STANDING);
            place(game, next, 4, 4, PlayerState.STANDING);
            place(game, opponent, 10, 7, "declareFoul".equals(kind) ? PlayerState.PRONE : PlayerState.STANDING);
            SkillFactory skills = game.getFactory(FactoryType.Factory.SKILL);
            ((RosterPlayer) first).addSkill(skills.forName("Throw Team-Mate"));
            ((RosterPlayer) first).addSkill(skills.forName("Kick Team-Mate"));
            ((RosterPlayer) first).addSkill(skills.forName("Bombardier"));
            ((RosterPlayer) next).addSkill(skills.forName("Right Stuff"));
            game.getFieldModel().setBallCoordinate(new FieldCoordinate(5, 5));
            game.getFieldModel().setBallMoving(true);
            ready = fixture.session.reply("load", "ACCEPTED", false, role).get("state").asObject();
            JsonObject declared = perform(fixture, ready, kind, first.getId());
            assertFalse(hasAction(declared, kind), kind + " is spent on declaration");
            JsonObject switched = movement(fixture, declared, next.getId(), "move", null, points(4, 5));
            assertEquals(JsonValue.valueOf(next.getId()), switched.get("activePlayerId"), kind + ": " + switched.get("actions"));
            assertFalse(game.getFieldModel().getPlayerState(first).isActive(), kind);
            assertFalse(hasAction(switched, kind), kind + " must not be refunded");
            CompactSessionFixture recovered = fixture.session.restart();
            assertFalse(hasAction(recovered.reply("load", "ACCEPTED", false, role).get("state").asObject(), kind));
        }
    }

    @Test void activeCheckpointRestoresTentativeSwitchingAndReservesItsDeclaration() throws Exception {
        MatchTurnFixture fixture = new MatchTurnFixture();
        JsonObject ready = fixture.advanceToTurn();
        String role = ready.getString("actor", null);
        JsonObject offered = ready.get("actions").asArray().values().stream().map(JsonValue::asObject)
            .filter(action -> "declarePass".equals(action.getString("kind", null))).findFirst().get();
        JsonObject active = perform(fixture, ready, "declarePass", offered.getString("sourcePlayerId", null));
        var snapshot = JsonObject.readFrom(fixture.session.snapshot());
        var unsupported = new JsonObject(snapshot).remove("activationVersion");
        assertThrows(IllegalArgumentException.class, () -> fixture.session.restore(unsupported.toString()));
        var restored = fixture.session.restore(snapshot.toString());
        JsonObject recovered = restored.reply("load", "ACCEPTED", false, role).get("state").asObject();
        assertEquals(active.get("activePlayerId"), recovered.get("activePlayerId"));
        assertTrue(hasAction(recovered, "select"), "Restored checkpoints keep tentative player switching");
        assertFalse(hasAction(recovered, "declarePass"), "The active declaration still reserves its limited action");
    }

    private JsonObject perform(MatchTurnFixture fixture, JsonObject view, String kind, String playerId) {
        JsonObject action = view.get("actions").asArray().values().stream().map(JsonValue::asObject)
            .filter(value -> kind.equals(value.getString("kind", null)) && playerId.equals(value.getString("sourcePlayerId", null)))
            .findFirst().orElseThrow(() -> new AssertionError("Missing " + kind + " for " + playerId + ": " + view.get("actions")));
        return fixture.session.apply(view.getString("actor", null), fixture.request("action", "declare-" + view.getInt("revision", -1), view)
            .add("actionId", action.get("id"))).get("state").asObject();
    }

    private JsonObject movement(MatchTurnFixture fixture, JsonObject view, String playerId, String kind, String target, JsonArray waypoints) {
        String role = view.getString("actor", null);
        String checkpoint = fixture.session.snapshot();
        JsonObject plan = fixture.session.movementPreview(role, view.getInt("revision", -1), playerId, kind, target, waypoints);
        assertEquals(checkpoint, fixture.session.snapshot(), "Planning another player must preserve the active player and dice");
        JsonObject request = fixture.request("movement", "movement-" + view.getInt("revision", -1), view)
            .add("playerId", playerId).add("kind", kind).add("targetPlayerId", target == null ? JsonValue.NULL : JsonValue.valueOf(target))
            .add("waypoints", plan.get("waypoints"));
        JsonObject accepted = fixture.session.apply(role, request);
        assertEquals("ACCEPTED", accepted.getString("code", null));
        assertTrue(fixture.session.apply(role, request).getBoolean("duplicate", false), "Switch and movement retry only once");
        return accepted.get("state").asObject();
    }

    private int normalRemaining(MatchTurnFixture fixture, JsonObject view, String playerId) {
        return fixture.session.movementRange(view.getString("actor", null), view.getInt("revision", -1), playerId)
            .getInt("normalRemaining", -1);
    }

    private boolean menuHas(JsonObject state, String playerId, String kind, boolean spent) {
        JsonArray menu = state.get("playerActionMenu").asArray();
        for (JsonValue value : menu) {
            JsonObject action = value.asObject();
            if (playerId.equals(action.getString("playerId", null)) && kind.equals(action.getString("kind", null))
                && spent == action.getBoolean("spent", false)) return true;
        }
        return false;
    }
}
