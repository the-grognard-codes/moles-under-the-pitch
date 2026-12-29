package com.fumbbl.ffb.server.match;

import com.fumbbl.ffb.kickoff.bb2025.KickoffResult;
import com.fumbbl.ffb.model.Game;
import com.fumbbl.ffb.model.Player;
import com.fumbbl.ffb.server.GameState;

import com.eclipsesource.json.JsonArray;
import com.eclipsesource.json.JsonObject;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ModifierRecoveryTest {
    @Test void dodgySnackModifiersRecoverFromEitherStoredOrderWithoutChangingEffects() throws Exception {
        MatchTurnFixture fixture = new MatchTurnFixture();
        Field stateField = SetupSession.class.getDeclaredField("state");
        stateField.setAccessible(true);
        Game game = ((GameState) stateField.get(fixture.session.engine())).getGame();
        Player<?> player = game.getTeamHome().getPlayers()[0];
        String source = KickoffResult.DODGY_SNACK.getName();
        game.getFieldModel().addEnhancements(player, source);
        assertEquals(player.getMovement() - 1, player.getMovementWithModifiers(game));
        assertEquals(player.getArmour() - 1, player.getArmourWithModifiers(game));

        String checkpoint = fixture.session.snapshot();
        for (boolean reverse : new boolean[] {false, true}) {
            JsonObject checkpointCopy = JsonObject.readFrom(checkpoint);
            JsonObject modifiers = checkpointCopy.get("native").asObject().get("game").asObject()
                .get("teamHome").asObject().get("playerArray").asArray().get(0).asObject()
                .get("temporaryModifiersMap").asObject();
            JsonArray stored = modifiers.get(source).asArray();
            assertEquals(2, stored.size());
            if (reverse) modifiers.set(source, new JsonArray().add(stored.get(1)).add(stored.get(0)));
            CompactSessionFixture recovered = fixture.session.restore(checkpointCopy.toString());
            Game restoredGame = ((GameState) stateField.get(recovered.engine())).getGame();
            Player<?> restored = restoredGame.getPlayerById(player.getId());
            assertEquals(player.getMovementWithModifiers(game), restored.getMovementWithModifiers(restoredGame));
            assertEquals(player.getArmourWithModifiers(game), restored.getArmourWithModifiers(restoredGame));
            assertEquals(checkpoint, recovered.snapshot());
        }
    }
}
