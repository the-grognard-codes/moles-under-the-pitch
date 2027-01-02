package com.fumbbl.ffb.server.match;

import com.fumbbl.ffb.FieldCoordinate;
import com.fumbbl.ffb.PlayerState;
import com.fumbbl.ffb.model.RosterPlayer;
import com.fumbbl.ffb.util.UtilBox;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

import com.eclipsesource.json.JsonObject;

/** Run on each server test classpath in its own JVM. Only synthetic inputs and checkpoints. */
public final class DecisionComparison {
    public static void main(String[] args) throws Exception {
        var clock = new EngineComparison();
        clock.install("decisions");
        clock.begin(new JsonObject().add("operation", "create").add("seed", 43).add("clockMs", 1_700_000_000_000L));
        var comparison = new DecisionComparison();
        var evidence = new JsonObject().add("block", comparison.block());
        var fixture = new MatchTurnFixture(1, true);
        ReactiveDecisionFixture.pendingStandFirm(fixture);
        var session = fixture.session;
        session.expireReactiveDecision(EngineComparison.now());
        String saved = session.snapshot();
        var reaction = JsonObject.readFrom(saved).get("reactiveDecision").asObject();
        var restored = session.restore(saved);
        evidence.add("pending", comparison.views(session)).add("restored", comparison.views(restored))
            .add("reaction", reaction);
        long deadline = reaction.get("expiresAt").asLong();
        clock.begin(new JsonObject().add("clockMs", deadline));
        evidence.add("expired", comparison.expire(session, deadline))
            .add("resumed", comparison.expire(restored, deadline));
        Files.writeString(Path.of(args[0]), evidence.toString(), StandardOpenOption.CREATE_NEW);
    }

    private JsonObject block() throws Exception {
        var fixture = new MatchTurnFixture(1, true);
        var session = fixture.session;
        var turn = fixture.advanceToTurn();
        var state = MatchTurnFixture.nativeState(session);
        var game = state.getGame();
        var actor = turn.getString("actor", null);
        var attacker = (RosterPlayer) game.getActingTeam().getPlayers()[0];
        var opponents = game.getOtherTeam(game.getActingTeam()).getPlayers();
        UtilBox.putAllPlayersIntoBox(game);
        MatchTurnFixture.place(game, attacker, 7, 7, PlayerState.STANDING);
        MatchTurnFixture.place(game, opponents[0], 8, 7, PlayerState.STANDING);
        MatchTurnFixture.place(game, opponents[1], 7, 6, PlayerState.STANDING);
        game.getFieldModel().setBallCoordinate(new FieldCoordinate(1, 14));
        game.getFieldModel().setBallMoving(true);
        MatchTurnFixture.clearBlockPreviewKickoffEffects(state);
        attacker.addSkill(game.getRules().getSkillFactory().forName("Multiple Block"));
        attacker.setStrength(6);
        var current = session.reply("load", "ACCEPTED", false, actor).get("state").asObject();
        var declare = MatchTurnFixture.offered(current, "declareMultipleBlock", attacker.getId());
        var declared = session.apply(actor, fixture.request("action", "declare", current)
            .add("actionId", declare.get("id"))).get("state").asObject();
        var choices = declared.get("blockPreview").asObject().get("multiple").asArray();
        if (choices.size() != 2) throw new AssertionError("Expected both ordered pairs");
        var result = new JsonObject().add("choices", choices).add("offered", views(session));
        MatchTurnFixture.forceBlockRolls(session);
        var saved = session.snapshot();
        for (int index = 0; index < choices.size(); index++) {
            var branch = session.restore(saved);
            branch.apply(actor, fixture.request("action", "pair", declared)
                .add("actionId", choices.get(index).asObject().get("actionId")));
            result.add("pair" + index, settled(branch));
        }
        return result;
    }

    private JsonObject expire(CompactSessionFixture session, long deadline) {
        if (!session.expireReactiveDecision(deadline)) throw new AssertionError("Expected timeout");
        return settled(session);
    }

    private JsonObject settled(CompactSessionFixture session) {
        return views(session).add("outcomes", session.nativeOutcomes(session.revision()))
            .add("dice", JsonObject.readFrom(session.snapshot()).get("dice"));
    }

    private JsonObject views(CompactSessionFixture session) {
        return new JsonObject().add("home", session.reply("load", "ACCEPTED", false, "home").get("state"))
            .add("away", session.reply("load", "ACCEPTED", false, "away").get("state"))
            .add("spectator", session.spectatorView());
    }
}
