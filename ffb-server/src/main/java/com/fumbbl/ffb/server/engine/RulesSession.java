package com.fumbbl.ffb.server.engine;

import com.fumbbl.ffb.FactoryManager;
import com.fumbbl.ffb.FactoryType;
import com.fumbbl.ffb.engine.PlaySettings;
import com.fumbbl.ffb.engine.RulesSelection;
import com.fumbbl.ffb.server.DebugLog;
import com.fumbbl.ffb.server.GameState;
import com.fumbbl.ffb.server.factory.SequenceGeneratorFactory;
import com.fumbbl.ffb.server.step.generator.SequenceGenerator;
import com.fumbbl.ffb.server.step.generator.StartGame;
import com.fumbbl.ffb.server.util.UtilSkillBehaviours;

import java.util.Objects;

/** A match-local binding. Restoring a continuation never pushes a new sequence. */
public record RulesSession(RulesSelection selection, PlaySettings settings, FactoryManager factories,
                           DecisionRules.Factory decisions, PhaseRules.Factory phases) {
    @FunctionalInterface
    public interface Factory {
        RulesSession open(RulesSelection selection, PlaySettings settings);
    }

    public RulesSession {
        Objects.requireNonNull(selection);
        Objects.requireNonNull(settings);
        Objects.requireNonNull(factories);
        Objects.requireNonNull(decisions);
        Objects.requireNonNull(phases);
    }

    public void initialize(GameState state, DebugLog log) {
        var game = state.getGame();
        settings.apply(selection.ruleset(), game.getOptions());
        game.initializeRules();
        state.initRulesDependentMembers();
        bind(state, log);
    }

    public void bind(GameState state, DebugLog log) {
        var game = state.getGame();
        if (game.getRules().getFactoryManager() != factories)
            throw new IllegalArgumentException("Mismatched native factories");
        settings.verify(selection.ruleset(), game.getOptions());
        UtilSkillBehaviours.registerBehaviours(game, log);
    }

    public void pushOpening(GameState state) {
        SequenceGeneratorFactory factory = state.getGame().getFactory(FactoryType.Factory.SEQUENCE_GENERATOR);
        ((StartGame) factory.forName(SequenceGenerator.Type.StartGame.name()))
            .pushSequence(new SequenceGenerator.SequenceParams(state));
    }
}
