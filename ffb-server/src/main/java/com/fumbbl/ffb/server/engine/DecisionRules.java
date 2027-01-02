package com.fumbbl.ffb.server.engine;

import com.fumbbl.ffb.ApothecaryType;
import com.fumbbl.ffb.FieldCoordinate;
import com.fumbbl.ffb.PlayerState;
import com.fumbbl.ffb.SeriousInjury;
import com.fumbbl.ffb.TurnMode;
import com.fumbbl.ffb.net.commands.ClientCommand;
import com.fumbbl.ffb.server.GameState;
import com.fumbbl.ffb.server.step.KickoffAdjustmentBudget;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

import com.eclipsesource.json.JsonArray;
import com.eclipsesource.json.JsonObject;
import com.eclipsesource.json.JsonValue;

/** Match-local authority for a native pause. Re-read after every dispatch, including continuations. */
public interface DecisionRules {
    interface Factory {
        DecisionRules bind(GameState state);
    }

    interface InjuryLabels {
        String injury(PlayerState state, SeriousInjury injury);
        String treatment(ApothecaryType type);
    }

    record Pending(String actor, String kind) { }
    record Prompt(String kind, List<String> options) { }
    record Stage(Set<String> selection, boolean exhausted, int moved) { }
    record TurnEnd(Boolean endingHome, boolean finishingHalf) { }

    Pending pending();
    Prompt prompt();
    Dispatch choose(String option);
    Dispatch confirmSetup();
    Dispatch declareMovement(String role, int revision, JsonObject plan, Supplier<List<Action>> offers);
    Dispatch followRoute(String role, int revision, JsonObject route);
    TurnEnd turnEnd();
    Reaction reaction();
    Movement movement();
    Setup setup();
    StagingRules staging();

    List<Action> actions(Set<String> selections, KickoffAdjustmentBudget budget, Stage stage, boolean ordered);
    List<Action> menu();
    Action select(List<Action> offered, String id);

    /** The command can be observed for presentation. Only its originating session can settle it. */
    interface Dispatch {
        ClientCommand command();
        Action action();
        boolean answersTurnEnd();
        void execute(Supplier<List<Action>> offers);
    }

    record Selection(Dispatch dispatch, String togglePlayer) { }
    Selection validate(Action action, List<String> players);
    void concede(String role);
    void finishPeriod(boolean normalHome, TurnMode mode);
    JsonObject kickoffConfirmation(ClientCommand command, String role, JsonObject previous);

    interface Reaction {
        void refresh(GameState state, List<Action> actions, int revision, long now);
        Action decline(GameState state, List<Action> actions);
        boolean due(long now);
        boolean pending();
        String actor();
        long expiresAt();
        String id();
        boolean normalHome();
        JsonObject publicJson(long now);
        JsonObject checkpoint();
        void restoreSnapshot(JsonObject saved, GameState state);
    }

    record Assignment(int jersey, int depth, int column) { }

    interface Setup {
        boolean pending();
        boolean allowsFormations();
        List<String> errors(int swarmers);
        void place(String role, JsonObject request);
        void deploy(boolean home, Map<String, Integer> jerseys, List<Assignment> formation,
                    boolean complete, boolean quiet);
    }

    record Move(int declaredRevision, String playerId, FieldCoordinate origin) { }
    record Plan(JsonObject details, FieldCoordinate blitzEndpoint, boolean active) { }

    interface Movement {
        JsonObject budget();
        JsonObject adjacent(List<Action> offered);
        JsonObject range(int revision, String playerId);
        JsonObject route(String role, int revision, JsonArray points, List<Action> offered);
        Plan preview(String role, int revision, String playerId, String kind, String targetPlayerId,
                     JsonObject targetSquare, JsonArray points, Supplier<List<Action>> offers);
        Move pending();
        JsonValue routeCheckpoint();
        JsonObject activationCheckpoint();
        void restore(JsonValue route, JsonValue activation, int revision);
    }
}
