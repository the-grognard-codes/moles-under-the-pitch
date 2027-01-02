package com.fumbbl.ffb.server.engine.bb2025;

import com.fumbbl.ffb.FactoryType;
import com.fumbbl.ffb.PlayerChoiceMode;
import com.fumbbl.ffb.TurnMode;
import com.fumbbl.ffb.mechanics.GameMechanic;
import com.fumbbl.ffb.mechanics.Mechanic;
import com.fumbbl.ffb.model.Game;
import com.fumbbl.ffb.model.Team;
import com.fumbbl.ffb.net.commands.ClientCommand;
import com.fumbbl.ffb.net.commands.ClientCommandCoinChoice;
import com.fumbbl.ffb.net.commands.ClientCommandPlayerChoice;
import com.fumbbl.ffb.net.commands.ClientCommandReceiveChoice;
import com.fumbbl.ffb.net.commands.ClientCommandUseSkill;
import com.fumbbl.ffb.server.GameState;
import com.fumbbl.ffb.server.engine.Action;
import com.fumbbl.ffb.server.engine.DecisionRejected;
import com.fumbbl.ffb.server.engine.DecisionRules;
import com.fumbbl.ffb.server.engine.StagingRules;
import com.fumbbl.ffb.server.factory.SequenceGeneratorFactory;
import com.fumbbl.ffb.server.match.bb2025.DecisionPeriodEnd;
import com.fumbbl.ffb.server.net.ReceivedCommand;
import com.fumbbl.ffb.server.step.KickoffAdjustmentBudget;
import com.fumbbl.ffb.server.step.StepId;
import com.fumbbl.ffb.server.step.bb2025.StepEndTurn;
import com.fumbbl.ffb.server.step.generator.EndGame;
import com.fumbbl.ffb.server.step.generator.SequenceGenerator;

import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;

import com.eclipsesource.json.JsonArray;
import com.eclipsesource.json.JsonObject;

/** Resolves one native pause at a time. The application supplies the revision and commit boundary. */
public final class Bb2025Decisions implements DecisionRules {
    private final GameState state;
    private final InjuryLabels labels;
    private final ReactiveDecision reaction = new ReactiveDecision();
    private final ReactiveSkillActions reactions = new ReactiveSkillActions();
    private final Bb2025Movement movement;
    private final Bb2025Setup setup;

    public Bb2025Decisions(GameState state, InjuryLabels labels) {
        this.state = state;
        this.labels = labels;
        movement = new Bb2025Movement(state);
        setup = new Bb2025Setup(state);
    }

    public Reaction reaction() { return reaction; }
    public Movement movement() { return movement; }
    public Setup setup() { return setup; }
    public StagingRules staging() { return Bb2025Staging.current(state, setup); }
    public Pending pending() { return new DecisionOwner().read(state); }

    public Prompt prompt() {
        if (state.getCurrentStep() == null) return null;
        return switch (state.getCurrentStep().getId()) {
            case COIN_CHOICE -> new Prompt("coin", List.of("heads", "tails"));
            case RECEIVE_CHOICE -> new Prompt("receive", List.of("receive", "kick"));
            default -> null;
        };
    }

    public Dispatch choose(String option) {
        Prompt prompt = prompt();
        if (prompt == null || option == null || !prompt.options().contains(option))
            throw new DecisionRejected("INVALID_OPTION");
        ClientCommand command = state.getCurrentStep().getId() == StepId.COIN_CHOICE
            ? new ClientCommandCoinChoice("heads".equals(option)) : new ClientCommandReceiveChoice("receive".equals(option));
        return new Prepared(pending().actor(), command, null);
    }

    public Dispatch confirmSetup() {
        return new Prepared(pending().actor(), setup.confirm(), null);
    }

    public Dispatch declareMovement(String role, int revision, JsonObject plan, Supplier<List<Action>> offers) {
        Action declaration = movement.declare(role, revision, plan, offers);
        return new Prepared(role, declaration == null ? null : declaration.command, declaration);
    }

    public Dispatch followRoute(String role, int revision, JsonObject route) {
        movement.follow(role, revision, route);
        return new Prepared(role, null, null);
    }

    public TurnEnd turnEnd() {
        return state.getCurrentStep() instanceof StepEndTurn step
            ? new TurnEnd(step.getHomeTurnEndingBeforeStarOfTheShow(), step.isFinishingHalfAfterTouchdown())
            : new TurnEnd(null, false);
    }

    public List<Action> actions(Set<String> selections, KickoffAdjustmentBudget budget, Stage stage, boolean ordered) {
        if (state.getGame().getFinished() != null) return List.of();
        List<Action> result = reactions.actions(state, selections);
        if (result.isEmpty()) {
            result = stage == null ? new KickoffActions(state, selections).actions(budget)
                : new KickoffActions(state, stage.selection()).stagedActions(budget, stage.exhausted(), stage.moved());
        }
        if (result.isEmpty()) result = new CorePromptActions(state, labels).actions();
        if (result.isEmpty()) result = new CoreTurnActions(state, true).actions();
        if (ordered) result.sort(Comparator.comparing(action -> action.role + "\n" + action.id));
        return result;
    }

    public List<Action> menu() {
        return new CoreTurnActions(state, true).playerActionMenu();
    }

    public Action select(List<Action> offered, String id) {
        for (Action option : offered) if (option.id.equals(id)) return option;
        throw new DecisionRejected("INVALID_OPTION");
    }

    public Selection validate(Action action, List<String> players) {
        ClientCommand command = action.command;
        if (players != null) {
            if (!"event-confirm".equals(action.id)) throw new DecisionRejected("INVALID_OPTION");
            command = new KickoffActions(state).confirmSelection(action.role, players);
        }
        if (command == null) {
            if (!"reactiveSkill".equals(action.kind) || !action.id.startsWith("event-pick:"))
                throw new DecisionRejected("INVALID_OPTION");
            return new Selection(null, action.targetPlayerId);
        }
        return new Selection(new Prepared(action.role, command, action), null);
    }

    private final class Prepared implements Dispatch {
        private final String role;
        private final ClientCommand command;
        private final Action action;
        private boolean consumed;

        Prepared(String role, ClientCommand command, Action action) {
            this.role = role;
            this.command = command;
            this.action = action;
        }

        public ClientCommand command() { return command; }
        public Action action() { return action; }
        public boolean answersTurnEnd() { return command instanceof ClientCommandUseSkill; }

        public void execute(Supplier<List<Action>> offers) {
            if (consumed) throw new IllegalStateException("Decision already dispatched");
            consumed = true;
            if (action != null && (action.kind.startsWith("reaction") || action.kind.startsWith("reactive")
                || "onTheBall".equals(action.kind))) {
                state.handleCommand(new ReceivedCommand(command, "home".equals(role)));
                ClientCommand continuation = reactions.continuation(state, action, labels);
                if (continuation != null) state.handleCommand(new ReceivedCommand(continuation, "home".equals(role)));
            } else if (command != null) movement.activate(role, command);
            movement.resume(offers);
        }
    }

    public JsonObject kickoffConfirmation(ClientCommand command, String role, JsonObject previous) {
        Game game = state.getGame();
        if (game.getTurnMode() == TurnMode.KICKOFF || game.getTurnMode() == TurnMode.REGULAR
            || game.getTurnMode() == TurnMode.TOUCHBACK || game.getTurnMode() == TurnMode.SETUP
            || game.getFinished() != null) return null;
        if (command instanceof ClientCommandPlayerChoice choice
            && (choice.getPlayerChoiceMode() == PlayerChoiceMode.CHARGE
                || choice.getPlayerChoiceMode() == PlayerChoiceMode.SOLID_DEFENCE
                || choice.getPlayerChoiceMode() == PlayerChoiceMode.QUICK_SNAP)) {
            JsonArray ids = new JsonArray();
            for (String player : choice.getPlayerIds()) ids.add(player);
            return new JsonObject().add("event", choice.getPlayerChoiceMode().name()).add("actor", role).add("playerIds", ids);
        }
        return previous;
    }

    public void finishPeriod(boolean normalHome, TurnMode mode) {
        movement.clear();
        new DecisionPeriodEnd().finish(state, normalHome, mode);
    }

    public void concede(String role) {
        movement.clear();
        Game game = state.getGame();
        Team conceding = "home".equals(role) ? game.getTeamHome() : game.getTeamAway();
        GameMechanic mechanic = (GameMechanic) game.getFactory(FactoryType.Factory.MECHANIC)
            .forName(Mechanic.Type.GAME.name());
        game.setConcededLegally(mechanic.isLegalConcession(game, conceding));
        if ("home".equals(role)) game.getGameResult().getTeamResultHome().setConceded(true);
        else game.getGameResult().getTeamResultAway().setConceded(true);
        state.getStepStack().clear();
        SequenceGeneratorFactory factory = game.getFactory(FactoryType.Factory.SEQUENCE_GENERATOR);
        ((EndGame) factory.forName(SequenceGenerator.Type.EndGame.name())).pushSequence(new EndGame.SequenceParams(state, true));
        state.startNextStep();
        if (game.getFinished() == null) throw new IllegalStateException("Concession did not reach full time");
    }
}
