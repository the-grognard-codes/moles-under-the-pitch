package com.fumbbl.ffb.server.match;

import com.fumbbl.ffb.BlockDiceCategory;
import com.fumbbl.ffb.DiceCategory;
import com.fumbbl.ffb.FactoryManager;
import com.fumbbl.ffb.FactoryType;
import com.fumbbl.ffb.FieldCoordinate;
import com.fumbbl.ffb.PlayerState;
import com.fumbbl.ffb.factory.INamedObjectFactory;
import com.fumbbl.ffb.kickoff.bb2025.KickoffResult;
import com.fumbbl.ffb.model.Game;
import com.fumbbl.ffb.model.Player;
import com.fumbbl.ffb.server.DebugLog;
import com.fumbbl.ffb.server.FantasyFootballServer;
import com.fumbbl.ffb.server.GameState;
import com.fumbbl.ffb.server.net.ServerCommunication;
import com.fumbbl.ffb.server.team.bb2025.RosterCatalog;
import com.fumbbl.ffb.server.team.bb2025.TeamDraft;

import com.eclipsesource.json.JsonArray;
import com.eclipsesource.json.JsonObject;
import com.eclipsesource.json.JsonValue;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

final class MatchTurnFixture {
    final FantasyFootballServer server = mock(FantasyFootballServer.class);
    final MatchDocument document;
    final CompactSessionFixture session;

    MatchTurnFixture() {
        this(0);
    }

    MatchTurnFixture(int rerolls) {
        this(rerolls, false);
    }

    MatchTurnFixture(int rerolls, boolean captureNative) {
        this(rerolls, captureNative, false);
    }

    MatchTurnFixture(int rerolls, boolean captureNative, boolean computer) {
        this(rerolls, captureNative, computer ? "away" : null);
    }

    MatchTurnFixture(int rerolls, boolean captureNative, String computerRole) {
        this(rerolls, captureNative, computerRole, "00000000-0000-0000-0000-000000000021");
    }

    MatchTurnFixture(int rerolls, boolean captureNative, String computerRole, String matchId) {
        RosterCatalog catalog = new RosterCatalog();
        List<TeamDraft.Player> players = new ArrayList<>();
        for (int slot = 1; slot <= 11; slot++)
            players.add(computerRole == null
                ? new TeamDraft.Player("player" + slot, slot, "lineman", Collections.emptyList())
                : new TeamDraft.Player("player" + slot, slot, slot, "Player " + slot, "lineman", Collections.emptyList()));
        Map<String, Integer> resources = new LinkedHashMap<>();
        for (String resource : catalog.getResources().keySet()) resources.put(resource, 0);
        resources.put("rerolls", rerolls);
        TeamDraft draft = new TeamDraft(RosterCatalog.VERSION, "BB2025", "human", RosterCatalog.PRESET,
            "player1", players, resources);
        FrozenTeam home = new FrozenTeam("00000000-0000-0000-0000-000000000011", 1, "home", draft, 550000 + 50000 * rerolls, 0, catalog);
        FrozenTeam away = new FrozenTeam("00000000-0000-0000-0000-000000000012", 1, "away", draft, 550000 + 50000 * rerolls, 0, catalog);
        ComputerOpponentService opponents = new ComputerOpponentService(null);
        if ("away".equals(computerRole))
            away = away.copyForMatch(opponents.cloneTeamId(matchId), "away", opponents.teamName(ComputerOpponentService.BUGMAN_ID));
        if ("home".equals(computerRole))
            home = home.copyForMatch(opponents.cloneTeamId(matchId), "home", opponents.teamName(ComputerOpponentService.BUGMAN_ID));
        if (computerRole != null) {
            if (home.teamName.isEmpty()) home = home.copyForMatch(home.sourceTeamId, "home", "Home");
            if (away.teamName.isEmpty()) away = away.copyForMatch(away.sourceTeamId, "away", "Away");
        }
        MatchDocument prepared = new MatchDocument(matchId, 3, "away", MatchDocument.Lifecycle.ACTIVATED,
            new MatchDocument.Member("home", "home", home), new MatchDocument.Member("away", "away", away));
        document = computerRole != null ? prepared.withComputer(opponents.identity(matchId, ComputerOpponentService.BUGMAN_ID)) : prepared;
        FactoryManager manager = new FactoryManager();
        when(server.getFactoryManager()).thenReturn(manager);
        when(server.getFactorySource()).thenReturn(server);
        when(server.forContext(any())).thenReturn(server);
        Map<FactoryType.Factory, INamedObjectFactory> factories = manager.getFactoriesForContext(FactoryType.FactoryContext.APPLICATION, server);
        when(server.getFactory(any())).thenAnswer(invocation -> factories.get(invocation.getArgument(0)));
        when(server.getDebugLog()).thenReturn(mock(DebugLog.class));
        ServerCommunication communication = captureNative ? new ServerCommunication(server) : mock(ServerCommunication.class);
        when(server.getCommunication()).thenReturn(communication);
        session = new CompactSessionFixture(server, document, -2, true, true);
    }

    JsonObject request(String operation, String id, JsonObject state) {
        return new JsonObject().add("version", 1).add("type", "setup").add("operation", operation)
            .add("requestId", id).add("matchId", document.matchId).add("expectedRevision", state.getInt("revision", -1));
    }

    JsonObject advanceToTurn() {
        return advanceToTurn("receive");
    }

    JsonObject advanceToTurn(String receiveOption) {
        return advanceToTurn(receiveOption, view -> view.get("actions").asArray().get(0).asObject());
    }

    static JsonObject actingView(CompactSessionFixture session, JsonObject state) {
        String actor = state.getString("actor", null);
        return actor.equals(state.getString("callerRole", null)) ? state
            : session.reply("load", "ACCEPTED", false, actor).get("state").asObject();
    }

    static JsonObject requireRegularEndTurn(JsonObject view) {
        JsonArray actions = view.get("actions").asArray();
        String turnMode = view.getString("turnMode", null);
        if ("REGULAR".equals(turnMode)) {
            for (JsonValue value : actions) {
                JsonObject action = value.asObject();
                if ("endTurn".equals(action.getString("kind", null))) return action;
            }
        }
        List<String> kinds = actions.values().stream().map(value -> value.asObject().getString("kind", null))
            .distinct().toList();
        throw new AssertionError("Expected an endTurn offer in a regular team turn"
            + ", actor=" + view.getString("actor", null) + ", callerRole=" + view.getString("callerRole", null)
            + ", phase=" + view.getString("phase", null) + ", turnMode=" + turnMode
            + ", decisionKind=" + view.getString("decisionKind", null) + ", actionKinds=" + kinds);
    }

    JsonObject advanceToTurn(String receiveOption, Function<JsonObject, JsonObject> selectAction) {
        JsonObject view = session.reply("load", "ACCEPTED", false, "home").get("state").asObject();
        for (int index = 0; index < 100; index++) {
            view = actingView(session, view);
            JsonObject endTurn = null;
            for (JsonValue item : view.get("actions").asArray())
                if ("endTurn".equals(item.asObject().getString("kind", null))) endTurn = item.asObject();
            if ("REGULAR".equals(view.getString("turnMode", null)) && endTurn != null)
                return session.reply("load", "ACCEPTED", false, view.getString("actor", null)).get("state").asObject();
            JsonObject request = request("action", "advance-" + index, view);
            if ("SETUP".equals(view.getString("phase", null))) request.set("operation", "confirm");
            else if (!view.get("prompt").isNull()) {
                JsonObject prompt = view.get("prompt").asObject();
                request.set("operation", "choice").add("promptId", prompt.get("id"))
                    .add("optionId", "coin".equals(prompt.getString("kind", null)) ? "heads" : receiveOption);
            } else {
                assertTrue(view.get("actions").asArray().size() > 0, view.toString());
                JsonObject action = endTurn == null ? selectAction.apply(view) : endTurn;
                request.add("actionId", action.get("id"));
            }
            view = session.apply(view.getString("actor", null), request).get("state").asObject();
        }
        throw new AssertionError("Did not reach a regular turn: " + view);
    }

    JsonObject player(JsonObject state, String playerId) {
        for (JsonValue value : state.get("players").asArray()) {
            JsonObject player = value.asObject();
            if (playerId.equals(player.getString("id", null))) return player;
        }
        throw new AssertionError("Missing player " + playerId);
    }

    static GameState nativeState(CompactSessionFixture session) throws Exception {
        Field field = SetupSession.class.getDeclaredField("state");
        field.setAccessible(true);
        return (GameState) field.get(session.engine());
    }

    static void place(Game game, Player<?> player, int x, int y, int base) {
        game.getFieldModel().setPlayerCoordinate(player, new FieldCoordinate(x, y));
        game.getFieldModel().setPlayerState(player, new PlayerState(base).changeActive(true));
    }

    static JsonArray points(int x, int y) { return new JsonArray().add(new JsonObject().add("x", x).add("y", y)); }

    static JsonObject chooseReroll(CompactSessionFixture session, String role, JsonObject paused, String choice) {
        String actionId = null;
        for (JsonValue value : paused.get("actions").asArray()) {
            JsonObject action = value.asObject();
            if ("reroll".equals(action.getString("kind", null)) && action.getString("id", "").endsWith(":" + choice)) {
                actionId = action.getString("id", null); break;
            }
        }
        assertTrue(actionId != null, paused.toString());
        JsonObject decision = new JsonObject().add("version", 1).add("type", "setup").add("operation", "action")
            .add("requestId", "reroll-" + choice).add("matchId", paused.getString("matchId", null))
            .add("expectedRevision", paused.getInt("revision", -1)).add("actionId", actionId);
        return session.apply(role, decision).get("state").asObject();
    }

    static void forceGeneralRolls(CompactSessionFixture session, int... values) throws Exception {
        Field field = SetupSession.class.getDeclaredField("state");
        field.setAccessible(true);
        GameState state = (GameState) field.get(session.engine());
        List<DiceCategory> rolls = new ArrayList<>();
        for (int value : values) {
            DiceCategory roll = new DiceCategory();
            roll.parseCommand(Integer.toString(value), state.getGame(), state.getGame().getTeamHome());
            rolls.add(roll);
        }
        state.getDiceRoller().getTestRolls().put("General", rolls);
    }

    static void forceBlockRolls(CompactSessionFixture session) throws Exception {
        Field field = SetupSession.class.getDeclaredField("state");
        field.setAccessible(true);
        GameState state = (GameState) field.get(session.engine());
        List<DiceCategory> rolls = new ArrayList<>();
        for (int index = 0; index < 6; index++) {
            BlockDiceCategory roll = new BlockDiceCategory();
            roll.parseCommand("push", state.getGame(), state.getGame().getTeamHome());
            rolls.add(roll);
        }
        state.getDiceRoller().getTestRolls().put("Block", rolls);
    }

    static boolean hasAction(JsonObject state, String kind) {
        for (JsonValue value : state.get("actions").asArray())
            if (kind.equals(value.asObject().getString("kind", null))) return true;
        return false;
    }

    static JsonObject offered(JsonObject state, String kind, String playerId) {
        for (JsonValue value : state.get("actions").asArray()) {
            JsonObject action = value.asObject();
            if (kind.equals(action.getString("kind", null)) && playerId.equals(action.getString("sourcePlayerId", null))) return action;
        }
        return null;
    }

    static void clearBlockPreviewKickoffEffects(GameState state) {
        Game game = state.getGame();
        // These fixtures count on-pitch assists only, independently of random kickoff bonuses.
        state.removeAdditionalAssist(game.getTeamHome().getId());
        state.removeAdditionalAssist(game.getTeamAway().getId());
        game.getTurnDataHome().setCheeringFansBlockAssist(0);
        game.getTurnDataAway().setCheeringFansBlockAssist(0);
        for (Player<?> player : game.getPlayers())
            game.getFieldModel().removeSkillEnhancements(player, KickoffResult.DODGY_SNACK.getName());
    }

    static boolean blockStarted(JsonObject state, String defenderId) {
        for (JsonValue value : state.get("players").asArray()) {
            JsonObject player = value.asObject();
            if (defenderId.equals(player.getString("id", null)))
                return "Blocked".equals(player.getString("status", null))
                    && (hasAction(state, "blockDie") || state.get("actions").asArray().toString().contains("block-reroll"));
        }
        return false;
    }
}
